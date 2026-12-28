from __future__ import annotations

import gzip
import json
import math
import os
import shutil
import stat
import struct
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any

_PIPELINE_ROOT = Path(__file__).resolve().parents[1]
_REPO_ROOT = _PIPELINE_ROOT.parents[1]
if str(_PIPELINE_ROOT) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_ROOT))

from region_pack_builder.basemap import (
    PMTILES_HEADER_FMT,
    PMTILES_HEADER_SIZE,
    PMTILES_MAGIC,
    PMTILES_SPEC_VERSION,
)
from region_pack_builder.catalog import validate_strict_pack_id
from region_pack_builder.dem import resolve_dem_sources
from region_pack_builder.epoch import BBox, DEFAULT_EPOCH_CONFIG_PATH, EpochConfig
from region_pack_builder.hex_index import HexRecord, pack_hex_index
from region_pack_builder.overview_basemap import (
    _encode_varint,
    _pb_bytes_field,
    _pb_varint_field,
    zxy_to_tileid,
)
from region_pack_builder.pipeline import build_region_pack, build_synthetic_region_pack
from region_pack_builder.pre2014_borders import (
    ALLOWED_RUSSIA_GEOFABRIK_DISTRICTS,
    ALLOWED_RUSSIA_OSM_SOURCES,
    ALLOWED_RUSSIA_POLY_URLS,
    DEFAULT_FORBIDDEN_GEOJSON_PATH,
    EXCLUDED_BASEMAP_LAYERS,
    ForbiddenTerritoryIndex,
    PolyClipper,
    Pre2014BorderError,
    extract_mvt_place_points,
    parse_osmosis_poly,
    tileid_to_zxy,
    validate_osm_source_url,
    validate_pack_config,
    validate_poly_url,
    verify_pack_pre2014_borders,
    write_osmosis_poly,
)
from region_pack_builder.publish_r2 import publish_region_packs_to_r2
from region_pack_builder.routing_tar import CanonicalTile, owned_l2_tiles_for_bbox

# Authentic Uber H3 v4 Res-10 cell IDs verified against h3==4.5.1.
_H3_COORDS: dict[int, tuple[float, float]] = {
    0x8A11AA78521FFFF: (55.729726, 37.601726),  # Moscow Gorky Park (clean)
    0x8A2D73424857FFF: (45.035300, 38.974974),  # Krasnodar (clean)
    0x8A2D2D6A3AC7FFF: (44.951943, 34.103223),  # Simferopol (Crimea — FORBIDDEN)
    0x8A2D60796067FFF: (48.016388, 37.802565),  # Donetsk (Donetsk Oblast — FORBIDDEN)
    0x8A2D63373AE7FFF: (48.573915, 39.307863),  # Luhansk (Luhansk Oblast — FORBIDDEN)
}

_FORBIDDEN_TEST_POINTS: dict[str, tuple[float, float]] = {
    "Simferopol": (44.9521, 34.1024),
    "Sevastopol": (44.6167, 33.5254),
    "Kerch": (45.3562, 36.4674),
    "Port_Krym": (45.3650, 36.6270),
    "Tuzla_Island": (45.2680, 36.5500),
    "Donetsk": (48.0159, 37.8028),
    "Luhansk": (48.5740, 39.3078),
    "Mariupol": (47.0951, 37.5413),
    "Novoazovsk": (47.1153, 38.0811),
    "Amvrosiivka": (47.7944, 38.4861),
    "Dovzhansk": (48.0778, 39.6500),
    "Krasnodon": (48.2994, 39.7364),
    "Melitopol": (46.8489, 35.3653),
    "Kherson": (46.6354, 32.6169),
    "Kharkiv": (49.9935, 36.2304),
    "Vovchansk": (50.2881, 36.9411),
    "Sumy": (50.9077, 34.7981),
    "Gagra": (43.2786, 40.2712),
    "Tskhinvali": (42.2257, 43.9701),
}

_RU_PRE2014_BORDER_CITIES: dict[str, tuple[float, float]] = {
    "Taman_Spit": (45.2150, 36.6900),
    "Krasnodar": (45.0355, 38.9753),
    "Sochi_Adler": (43.4280, 39.9200),
    "Taganrog": (47.2362, 38.8969),
    "Rostov_on_Don": (47.2357, 39.7015),
    "Gukovo": (48.0570, 39.9350),
    "Kamensk_Shakhtinsky": (48.3160, 40.2600),
    "Millerovo": (48.9228, 40.3983),
    "Belgorod": (50.5954, 36.5873),
    "Kursk": (51.7373, 36.1873),
    "Bryansk": (53.2436, 34.3634),
}


def _zigzag(v: int) -> int:
    return (v << 1) ^ (v >> 31)


def _lat_lon_to_tile_xy_px(lat: float, lon: float, z: int, extent: int = 4096) -> tuple[int, int, int, int]:
    n = float(1 << z)
    fx = ((lon + 180.0) / 360.0) * n
    lat_rad = math.radians(lat)
    fy = (1.0 - math.asinh(math.tan(lat_rad)) / math.pi) * 0.5 * n
    tx = int(math.floor(fx))
    ty = int(math.floor(fy))
    px = max(0, min(extent - 1, int(round((fx - tx) * extent))))
    py = max(0, min(extent - 1, int(round((fy - ty) * extent))))
    return tx, ty, px, py


def _encode_mvt_place_tile(points_px: list[tuple[int, int]], *, extra_layers: list[str] | None = None) -> bytes:
    """Encode a real MVT v2 protobuf tile with POINT features in `place` (pure stdlib)."""
    out = bytearray()
    extent = 4096
    layer_buf = bytearray()
    layer_buf.extend(_pb_varint_field(15, 2))
    layer_buf.extend(_pb_bytes_field(1, b"place"))
    for idx, (px, py) in enumerate(points_px, start=1):
        geom = _encode_varint((1 << 3) | 1) + _encode_varint(_zigzag(px)) + _encode_varint(_zigzag(py))
        feat = _pb_varint_field(1, idx) + _pb_varint_field(3, 1) + _pb_bytes_field(4, geom)
        layer_buf.extend(_pb_bytes_field(2, feat))
    layer_buf.extend(_pb_varint_field(5, extent))
    out.extend(_pb_bytes_field(3, bytes(layer_buf)))

    for lname in extra_layers or []:
        geom = _encode_varint((1 << 3) | 1) + _encode_varint(0) + _encode_varint(0)
        feat = _pb_varint_field(1, 1) + _pb_varint_field(3, 1) + _pb_bytes_field(4, geom)
        extra = (
            _pb_varint_field(15, 2)
            + _pb_bytes_field(1, lname.encode("utf-8"))
            + _pb_bytes_field(2, feat)
            + _pb_varint_field(5, extent)
        )
        out.extend(_pb_bytes_field(3, extra))
    return bytes(out)


def _write_single_tile_pmtiles_v3(
    out_path: Path,
    *,
    bbox: BBox,
    z: int,
    x: int,
    y: int,
    mvt_raw: bytes,
    vector_layer_ids: list[str] | None = None,
) -> Path:
    tile_id = zxy_to_tileid(z, x, y)
    tile_payload = gzip.compress(mvt_raw, mtime=0)
    root_dir = (
        _encode_varint(1)
        + _encode_varint(tile_id)
        + _encode_varint(1)
        + _encode_varint(len(tile_payload))
        + _encode_varint(1)
    )
    meta_bytes = json.dumps(
        {
            "name": "test-pack",
            "attribution": "© OpenMapTiles © OpenStreetMap contributors",
            "vector_layers": [{"id": lid} for lid in (vector_layer_ids or ["place", "water"])],
        },
        sort_keys=True,
    ).encode("utf-8")

    root_off = PMTILES_HEADER_SIZE
    meta_off = root_off + len(root_dir)
    leaf_off = meta_off + len(meta_bytes)
    data_off = leaf_off
    center_lon = (bbox.min_lon + bbox.max_lon) * 0.5
    center_lat = (bbox.min_lat + bbox.max_lat) * 0.5
    header = struct.pack(
        PMTILES_HEADER_FMT,
        PMTILES_MAGIC,
        PMTILES_SPEC_VERSION,
        root_off,
        len(root_dir),
        meta_off,
        len(meta_bytes),
        leaf_off,
        0,
        data_off,
        len(tile_payload),
        1,
        1,
        1,
        1,
        1,  # internal_compression = NONE
        2,  # tile_compression = GZIP
        1,  # tile_type = MVT
        z,
        z,
        int(round(bbox.min_lon * 1e7)),
        int(round(bbox.min_lat * 1e7)),
        int(round(bbox.max_lon * 1e7)),
        int(round(bbox.max_lat * 1e7)),
        z,
        int(round(center_lon * 1e7)),
        int(round(center_lat * 1e7)),
    )
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(header + root_dir + meta_bytes + tile_payload)
    return out_path


def _load_yaml(path: Path) -> Any:
    try:
        import yaml  # type: ignore[import-untyped]

        return yaml.safe_load(path.read_text(encoding="utf-8"))
    except ModuleNotFoundError:
        ruby = shutil.which("ruby")
        if not ruby:
            raise unittest.SkipTest("Neither PyYAML nor ruby available to parse YAML")
        proc = subprocess.run(
            [
                ruby,
                "-ryaml",
                "-rjson",
                "-e",
                "puts JSON.generate(YAML.safe_load(File.read(ARGV[0]), permitted_classes: [], aliases: true))",
                str(path),
            ],
            capture_output=True,
            text=True,
            check=True,
        )
        return json.loads(proc.stdout)


class TestPre2014SourceAllowlist(unittest.TestCase):
    def test_hard_rejects_russia_latest_and_crimean_fed_district(self) -> None:
        forbidden_osm = [
            "https://download.geofabrik.de/russia-latest.osm.pbf",
            "https://download.geofabrik.de/RUSSIA-LATEST.OSM.PBF",
            "https://download.geofabrik.de/russia/crimean-fed-district-latest.osm.pbf",
            "https://download.geofabrik.de/russia/CRIMEAN-FED-DISTRICT-latest.osm.pbf",
            "https://download.geofabrik.de/russia/south-fed-district-latest.osm.pbf?foo=bar",
            "https://example.com/mirror/russia-latest.osm.pbf",
            "https://example.com/crimea-latest.osm.pbf",
            "http://download.geofabrik.de/russia/central-fed-district-latest.osm.pbf",
        ]
        for url in forbidden_osm:
            with self.assertRaises(Pre2014BorderError, msg=f"Expected rejection for {url}"):
                validate_osm_source_url(url, pack_id="ru-kda-krasnodar-sochi")

        forbidden_poly = [
            "https://download.geofabrik.de/russia.poly",
            "https://download.geofabrik.de/russia/crimean-fed-district.poly",
            "https://download.geofabrik.de/russia/south-fed-district.poly?x=1",
        ]
        for url in forbidden_poly:
            with self.assertRaises(Pre2014BorderError, msg=f"Expected rejection for {url}"):
                validate_poly_url(url, pack_id="ru-kda-krasnodar-sochi")

    def test_accepts_all_pre2014_federal_districts_and_non_ru_extracts(self) -> None:
        for url in ALLOWED_RUSSIA_OSM_SOURCES:
            self.assertEqual(validate_osm_source_url(url, pack_id="ru-test-pack"), url)
        for url in ALLOWED_RUSSIA_POLY_URLS:
            self.assertEqual(validate_poly_url(url, pack_id="ru-test-pack"), url)
        belarus = "https://download.geofabrik.de/europe/belarus-latest.osm.pbf"
        self.assertEqual(validate_osm_source_url(belarus, pack_id="by-hm-minsk"), belarus)

    def test_build_script_rejects_forbidden_russia_latest_config_immediately(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            bad_cfg = Path(tmp) / "bad-ru.json"
            bad_cfg.write_text(
                json.dumps(
                    {
                        "pack_id": "ru-bad-test",
                        "display_name": "Bad RU",
                        "epoch_name": "bad",
                        "bbox": [37.32, 55.57, 37.88, 55.92],
                        "tilejson": "https://tiles.openfreemap.org/planet",
                        "osm_source": "https://download.geofabrik.de/russia-latest.osm.pbf",
                        "dem_base_url": "https://s3.amazonaws.com/elevation-tiles-prod/skadi",
                    }
                ),
                encoding="utf-8",
            )
            proc = subprocess.run(
                [
                    sys.executable,
                    str(_REPO_ROOT / "scripts/build-moscow-region-pack.py"),
                    "--config",
                    str(bad_cfg),
                    "--output-dir",
                    str(Path(tmp) / "out"),
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(proc.returncode, 0)
            self.assertIn("russia-latest.osm.pbf", proc.stderr)


class TestForbiddenTerritoriesMatrix(unittest.TestCase):
    def test_all_19_forbidden_points_inside_and_all_11_ru_border_cities_outside(self) -> None:
        index = ForbiddenTerritoryIndex(DEFAULT_FORBIDDEN_GEOJSON_PATH)
        required_territories = {
            "crimea",
            "sevastopol",
            "donetsk_oblast",
            "luhansk_oblast",
            "zaporizhzhia_oblast",
            "kherson_oblast",
            "abkhazia",
            "south_ossetia",
        }
        self.assertTrue(required_territories.issubset(set(index.territory_ids)))

        self.assertEqual(len(_FORBIDDEN_TEST_POINTS), 19)
        for name, (lat, lon) in _FORBIDDEN_TEST_POINTS.items():
            hit = index.find_territory(lat, lon)
            self.assertIsNotNone(hit, f"Forbidden point {name} ({lat}, {lon}) was NOT flagged!")

        self.assertEqual(len(_RU_PRE2014_BORDER_CITIES), 11)
        for name, (lat, lon) in _RU_PRE2014_BORDER_CITIES.items():
            hit = index.find_territory(lat, lon)
            self.assertIsNone(hit, f"Pre-2014 Russian city {name} ({lat}, {lon}) falsely hit {hit}!")


class TestFortyRussiaConfigs(unittest.TestCase):
    def test_all_40_wave1_and_wave2_configs_valid_unique_and_pre2014(self) -> None:
        wave1_files = sorted((_PIPELINE_ROOT / "config/russia/wave1").glob("*.json"))
        wave2_files = sorted((_PIPELINE_ROOT / "config/russia/wave2").glob("*.json"))
        self.assertEqual(len(wave1_files), 21, f"Expected 21 wave1 configs, got {len(wave1_files)}")
        self.assertEqual(len(wave2_files), 19, f"Expected 19 wave2 configs, got {len(wave2_files)}")

        index = ForbiddenTerritoryIndex(DEFAULT_FORBIDDEN_GEOJSON_PATH)
        seen_ids: set[str] = set()
        seen_districts: set[str] = set()
        by_id: dict[str, dict[str, Any]] = {}

        for wave_num, files in ((1, wave1_files), (2, wave2_files)):
            for fp in files:
                cfg = json.loads(fp.read_text(encoding="utf-8"))
                pack_id = validate_strict_pack_id(cfg["pack_id"])
                self.assertEqual(fp.stem, pack_id)
                self.assertNotIn(pack_id, seen_ids, f"Duplicate pack_id: {pack_id}")
                seen_ids.add(pack_id)
                by_id[pack_id] = cfg

                self.assertEqual(cfg["wave"], wave_num)
                self.assertTrue(isinstance(cfg["display_name"], str) and cfg["display_name"].strip())
                self.assertTrue(isinstance(cfg["epoch_name"], str) and cfg["epoch_name"].strip())
                validate_pack_config(cfg)
                self.assertIn(cfg["osm_source"], ALLOWED_RUSSIA_OSM_SOURCES)
                if "poly_url" in cfg:
                    self.assertIn(cfg["poly_url"], ALLOWED_RUSSIA_POLY_URLS)
                seen_districts.add(cfg["federal_district"])

                bbox = BBox.from_values(*cfg["bbox"])
                self.assertTrue(owned_l2_tiles_for_bbox(cfg["bbox"]), f"Empty L2 tiles for {pack_id}")
                self.assertTrue(resolve_dem_sources(cfg), f"Empty DEM tiles for {pack_id}")

                if wave_num == 1:
                    mid_lat = (bbox.min_lat + bbox.max_lat) * 0.5
                    width_km = (bbox.max_lon - bbox.min_lon) * 111.32 * math.cos(math.radians(mid_lat))
                    height_km = (bbox.max_lat - bbox.min_lat) * 111.2
                    self.assertLessEqual(width_km, 455.0, f"Wave1 pack {pack_id} width {width_km:.1f} km > 455 km")
                    self.assertLessEqual(height_km, 455.0, f"Wave1 pack {pack_id} height {height_km:.1f} km > 455 km")

                checkpoints = cfg.get("checkpoints_lat_lon") or {}
                self.assertGreaterEqual(len(checkpoints), 2, f"{pack_id} needs >= 2 checkpoints")
                for cname, (lat, lon) in checkpoints.items():
                    self.assertTrue(
                        bbox.min_lon < lon < bbox.max_lon and bbox.min_lat < lat < bbox.max_lat,
                        f"{pack_id}.{cname} outside bbox",
                    )
                    self.assertIsNone(
                        index.find_territory(lat, lon),
                        f"{pack_id}.{cname} inside forbidden territory",
                    )

        self.assertEqual(len(seen_ids), 40)
        # All 8 pre-2014 Federal Districts + Kaliningrad are covered across the 40 packs.
        self.assertEqual(seen_districts, set(ALLOWED_RUSSIA_GEOFABRIK_DISTRICTS))

        # Every critical border pack MUST declare a strict pre-2014 poly_url.
        required_border_packs = {
            "ru-kda-krasnodar-sochi",
            "ru-ros-rostov-on-don",
            "ru-vor-voronezh",
            "ru-len-oblast",
            "ru-kgd-kaliningrad",
            "ru-pri-vladivostok",
            "ru-bel-kursk-bryansk",
            "ru-sta-caucasus",
        }
        for pid in required_border_packs:
            self.assertIn(pid, by_id)
            self.assertIn("poly_url", by_id[pid], f"Border pack {pid} missing required poly_url")


class TestOsmosisPolyAndClipping(unittest.TestCase):
    def test_parse_write_roundtrip_with_hole_and_scientific_notation(self) -> None:
        poly_text = """test_region
1
   3.665000E+01   4.338000E+01
   4.150000E+01   4.338000E+01
   4.150000E+01   4.675000E+01
   3.665000E+01   4.675000E+01
END
!2
   38.0   44.5
   39.0   44.5
   39.0   45.5
   38.0   45.5
END
END
"""
        polys = parse_osmosis_poly(poly_text)
        self.assertEqual(len(polys), 1)
        self.assertEqual(len(polys[0][1]), 1)

        clipper = PolyClipper([36.0, 43.0, 42.0, 47.0], polys)
        self.assertTrue(clipper.contains_lon_lat(37.5, 45.0))
        self.assertFalse(clipper.contains_lon_lat(38.5, 45.0))  # inside hole
        self.assertFalse(clipper.contains_lon_lat(35.0, 45.0))  # outside polygon

        with tempfile.TemporaryDirectory() as tmp:
            out_poly = write_osmosis_poly("roundtrip", polys, Path(tmp) / "out.poly")
            reparsed = parse_osmosis_poly(out_poly.read_text(encoding="utf-8"))
            self.assertEqual(len(reparsed), 1)
            self.assertEqual(len(reparsed[0][1]), 1)

    def test_clip_roads_and_graph_cells_with_polygon_when_live_deps_available(self) -> None:
        try:
            import h3  # noqa: F401
            import osmium
            from region_pack_builder.moscow_live import build_graph, clip_roads, graph_cells
            from region_pack_builder.dem import SrtmDemMosaic, SrtmTile
        except ModuleNotFoundError as exc:
            self.skipTest(f"Live OSM/Valhalla dependencies unavailable ({exc.name})")

        # Simple polygon covering only Russian side (lon >= 36.68), excluding Crimea side (lon <= 36.62).
        ru_poly = parse_osmosis_poly(
            """taman_only
1
   36.68   45.15
   37.10   45.15
   37.10   45.40
   36.68   45.40
END
END
"""
        )
        bbox = [36.40, 45.10, 37.15, 45.45]
        clipper = PolyClipper(bbox, ru_poly)

        osm_xml = """<osm version="0.6">
          <node id="1" lat="45.215" lon="36.700"/>
          <node id="2" lat="45.220" lon="36.710"/>
          <node id="3" lat="45.356" lon="36.467"/>
          <node id="4" lat="45.360" lon="36.480"/>
          <way id="100"><nd ref="1"/><nd ref="2"/><tag k="highway" v="residential"/></way>
          <way id="101"><nd ref="3"/><nd ref="4"/><tag k="highway" v="residential"/></way>
          <way id="102"><nd ref="1"/><nd ref="3"/><tag k="highway" v="secondary"/></way>
        </osm>"""
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            src = work / "kerch.osm"
            src.write_text(osm_xml, encoding="utf-8")
            dest = work / "roads.osm.pbf"
            clip_roads(src, bbox, dest, clipper=clipper)

            kept_ways = {w.id for w in osmium.FileProcessor(dest) if w.is_way()}
            # Way 100 (strictly inside polygon) kept; way 101 (Crimea) and way 102 (cross-border) dropped!
            self.assertEqual(kept_ways, {100})

            cfg = build_graph(dest, work)
            # Synthetic 2x2 SRTM tile covering N45E036
            grid = struct.pack(">4h", 15, 15, 15, 15)
            mosaic = SrtmDemMosaic([SrtmTile(45, 36, 2, grid)])
            records = graph_cells(cfg, work / "tiles", bbox, mosaic, clipper=clipper)
            self.assertGreater(len(records), 0)
            index = ForbiddenTerritoryIndex()
            for rec in records:
                lat, lon = h3.cell_to_latlng(rec["h3_index"])
                self.assertIsNone(index.find_territory(lat, lon))
                self.assertTrue(clipper.contains_lon_lat(lon, lat))


class TestPlanetilerAndLayerStripping(unittest.TestCase):
    def test_planetiler_command_and_layer_stripping(self) -> None:
        try:
            from region_pack_builder.moscow_live import (
                build_planetiler_command,
                discover_java_bin,
                discover_planetiler_jar,
                strip_excluded_layers_pmtiles,
            )
            from region_pack_builder.overview_basemap import PMTilesV3Reader, inspect_mvt_layers
        except ModuleNotFoundError as exc:
            self.skipTest(f"Live PMTiles/protobuf dependencies unavailable ({exc.name})")

        with tempfile.TemporaryDirectory() as tmp:
            tdir = Path(tmp)
            fake_jar = tdir / "bin/planetiler.jar"
            fake_jar.parent.mkdir(parents=True)
            fake_jar.write_bytes(b"PK\x03\x04")
            self.assertEqual(discover_planetiler_jar(tdir, fake_jar), fake_jar.resolve())

            with self.assertRaises(FileNotFoundError):
                discover_planetiler_jar(tdir / "empty", tdir / "missing.jar")

            fake_java = tdir / "fake-java"
            fake_java.write_text("#!/bin/sh\nexit 0\n", encoding="utf-8")
            fake_java.chmod(fake_java.stat().st_mode | stat.S_IXUSR)
            self.assertEqual(discover_java_bin(fake_java), fake_java)

            cmd = build_planetiler_command(
                java_bin=fake_java,
                planetiler_jar=fake_jar,
                osm_pbf=tdir / "fd.osm.pbf",
                clip_poly=tdir / "clip.poly",
                raw_output=tdir / "raw.pmtiles",
                download_dir=tdir / "data",
            )
            self.assertIn(f"--polygon={tdir / 'clip.poly'}", cmd)
            self.assertIn("--minzoom=0", cmd)
            self.assertIn("--maxzoom=14", cmd)
            excluded_arg = next(a for a in cmd if a.startswith("--exclude-layers="))
            for layer_name in EXCLUDED_BASEMAP_LAYERS:
                self.assertIn(layer_name, excluded_arg)

            # Build raw PMTiles containing ALL 6 excluded layers + kept layers, then strip.
            bbox = BBox.from_values(37.32, 55.57, 37.88, 55.92)
            tx, ty, px, py = _lat_lon_to_tile_xy_px(55.75, 37.62, 10)
            raw_mvt = _encode_mvt_place_tile(
                [(px, py)],
                extra_layers=["water", "transportation", *sorted(EXCLUDED_BASEMAP_LAYERS)],
            )
            raw_pmtiles = _write_single_tile_pmtiles_v3(
                tdir / "raw.pmtiles",
                bbox=bbox,
                z=10,
                x=tx,
                y=ty,
                mvt_raw=raw_mvt,
                vector_layer_ids=["place", "water", "transportation", *sorted(EXCLUDED_BASEMAP_LAYERS)],
            )
            out_pmtiles = tdir / "clean.pmtiles"
            strip_excluded_layers_pmtiles(
                raw_pmtiles,
                out_pmtiles,
                {"pack_id": "ru-mow-moscow", "bbox": [37.32, 55.57, 37.88, 55.92]},
            )
            reader = PMTilesV3Reader(out_pmtiles)
            meta_ids = {l["id"] for l in reader.read_metadata()["vector_layers"]}
            self.assertTrue(meta_ids.isdisjoint(EXCLUDED_BASEMAP_LAYERS))
            self.assertEqual(meta_ids, {"place", "water", "transportation"})
            tile_bytes = reader.get_tile(10, tx, ty)
            self.assertIsNotNone(tile_bytes)
            assert tile_bytes is not None
            layers = inspect_mvt_layers(tile_bytes)
            self.assertTrue(set(layers.keys()).isdisjoint(EXCLUDED_BASEMAP_LAYERS))
            self.assertIn("place", layers)
            self.assertIn("water", layers)


class TestBorderGateVerification(unittest.TestCase):
    def test_hilbert_tileid_roundtrip_across_zooms(self) -> None:
        samples = [
            (0, 0, 0),
            (1, 1, 0),
            (4, 9, 5),
            (10, 619, 320),
            (14, 9912, 5133),
        ]
        for z, x, y in samples:
            tid = zxy_to_tileid(z, x, y)
            self.assertEqual(tileid_to_zxy(tid), (z, x, y))

    def _build_pack_with_custom_artifacts(
        self,
        out_dir: Path,
        *,
        pack_id: str,
        bbox: BBox,
        hex_ids: list[int],
        place_lat_lon: tuple[float, float] | None = None,
    ) -> Path:
        epoch_cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            # First build a synthetic pack to get valid deterministic routing tiles for bbox.
            synth = work / "synth"
            build_synthetic_region_pack(
                pack_id=pack_id,
                pack_version="2026.12.28",
                bbox=bbox,
                output_dir=synth,
                epoch_config=epoch_cfg,
                codec_prefer="zlib-fallback",
            )
            # Extract tiles from synth routing.tar to reuse with custom hex/basemap.
            from region_pack_builder.pre2014_borders import _extract_tar_tiles

            tiles_dir = work / "tiles"
            _extract_tar_tiles(synth / "routing.tar", tiles_dir)

            basemap_path = None
            if place_lat_lon is not None:
                plat, plon = place_lat_lon
                z = 10
                tx, ty, px, py = _lat_lon_to_tile_xy_px(plat, plon, z)
                mvt = _encode_mvt_place_tile([(px, py)])
                basemap_path = _write_single_tile_pmtiles_v3(
                    work / "basemap.pmtiles",
                    bbox=bbox,
                    z=z,
                    x=tx,
                    y=ty,
                    mvt_raw=mvt,
                )

            records = [HexRecord(h3_index=cid, elevation_m=120) for cid in hex_ids]
            build_region_pack(
                pack_id=pack_id,
                pack_version="2026.12.28",
                bbox=bbox,
                output_dir=out_dir,
                epoch_config=epoch_cfg,
                tiles_dir=tiles_dir,
                hex_records=records,
                basemap_pmtiles_path=basemap_path,
                synthetic_basemap=(basemap_path is None),
                codec_prefer="zlib-fallback",
            )
        return out_dir

    def test_border_gate_pass_on_clean_pack_and_fail_on_crimea_donetsk_luhansk_injection(self) -> None:
        moscow_bbox = BBox.from_values(37.25, 55.50, 38.00, 56.00)
        resolver = lambda cell: _H3_COORDS[cell]

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            # 1. Clean pack (Moscow hex + Moscow place + Moscow routing tiles) -> PASS
            clean_dir = self._build_pack_with_custom_artifacts(
                root / "clean",
                pack_id="ru-mow-clean",
                bbox=moscow_bbox,
                hex_ids=[0x8A11AA78521FFFF],
                place_lat_lon=(55.7298, 37.6014),
            )
            res_clean = verify_pack_pre2014_borders(clean_dir, cell_to_latlng=resolver)
            self.assertEqual(res_clean["status"], "PASS")
            self.assertEqual(res_clean["total_violations"], 0)

            # 2. Hex injections (Crimea / Donetsk / Luhansk) -> FAIL
            for name, bad_cell, expected_territory in (
                ("crimea_hex", 0x8A2D2D6A3AC7FFF, "crimea"),
                ("donetsk_hex", 0x8A2D60796067FFF, "donetsk_oblast"),
                ("luhansk_hex", 0x8A2D63373AE7FFF, "luhansk_oblast"),
            ):
                bad_dir = self._build_pack_with_custom_artifacts(
                    root / name,
                    pack_id=f"ru-bad-{name.replace('_', '-')}",
                    bbox=moscow_bbox,
                    hex_ids=[0x8A11AA78521FFFF, bad_cell],
                    place_lat_lon=(55.7298, 37.6014),
                )
                res_bad = verify_pack_pre2014_borders(bad_dir, cell_to_latlng=resolver)
                self.assertEqual(res_bad["status"], "FAIL")
                self.assertEqual(res_bad["hex_violations"], 1)
                self.assertEqual(res_bad["violations"][0]["territory"], expected_territory)
                self.assertEqual(res_bad["violations"][0]["artifact"], "hex_index.bin.zst")

            # 3. Basemap `place` label injections (Crimea / Donetsk / Luhansk) -> FAIL
            for name, bad_coord, expected_territory in (
                ("crimea_place", (44.9521, 34.1024), "crimea"),
                ("donetsk_place", (48.0159, 37.8028), "donetsk_oblast"),
                ("luhansk_place", (48.5740, 39.3078), "luhansk_oblast"),
            ):
                bad_dir = self._build_pack_with_custom_artifacts(
                    root / name,
                    pack_id=f"ru-bad-{name.replace('_', '-')}",
                    bbox=moscow_bbox,
                    hex_ids=[0x8A11AA78521FFFF],
                    place_lat_lon=bad_coord,
                )
                res_bad = verify_pack_pre2014_borders(bad_dir, cell_to_latlng=resolver)
                self.assertEqual(res_bad["status"], "FAIL")
                self.assertEqual(res_bad["basemap_place_violations"], 1)
                self.assertEqual(res_bad["violations"][0]["territory"], expected_territory)
                self.assertEqual(res_bad["violations"][0]["artifact"], "basemap.pmtiles")

            # 4. Routing tile centroid injection in Crimea -> FAIL
            crimea_bbox = BBox.from_values(34.00, 44.75, 34.50, 45.25)
            bad_rt_dir = self._build_pack_with_custom_artifacts(
                root / "crimea_routing",
                pack_id="ru-bad-crimea-routing",
                bbox=crimea_bbox,
                hex_ids=[0x8A11AA78521FFFF],
            )
            res_rt = verify_pack_pre2014_borders(bad_rt_dir, cell_to_latlng=resolver)
            self.assertEqual(res_rt["status"], "FAIL")
            self.assertGreater(res_rt["routing_violations"], 0)

    def test_standalone_cli_and_cli_validate_strict_pre2014_exit_codes(self) -> None:
        try:
            import h3  # noqa: F401
        except ModuleNotFoundError:
            if not shutil.which("uv"):
                self.skipTest("Neither h3 nor uv available for CLI subprocess test")

        moscow_bbox = BBox.from_values(37.25, 55.50, 38.00, 56.00)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            clean_dir = self._build_pack_with_custom_artifacts(
                root / "clean",
                pack_id="ru-mow-clean",
                bbox=moscow_bbox,
                hex_ids=[0x8A11AA78521FFFF],
                place_lat_lon=(55.7298, 37.6014),
            )
            bad_dir = self._build_pack_with_custom_artifacts(
                root / "bad",
                pack_id="ru-bad-donetsk",
                bbox=moscow_bbox,
                hex_ids=[0x8A2D60796067FFF],
                place_lat_lon=(48.0159, 37.8028),
            )

            # Standalone verify_pre2014_borders.py -> exit 0 on clean, exit 1 on bad
            p_ok = subprocess.run(
                [sys.executable, str(_PIPELINE_ROOT / "verify_pre2014_borders.py"), "--pack-dir", str(clean_dir)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(p_ok.returncode, 0, p_ok.stderr)
            self.assertEqual(json.loads(p_ok.stdout)["status"], "PASS")

            p_fail = subprocess.run(
                [sys.executable, str(_PIPELINE_ROOT / "verify_pre2014_borders.py"), "--pack-dir", str(bad_dir)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(p_fail.returncode, 1)
            payload = json.loads(p_fail.stdout)
            self.assertEqual(payload["status"], "FAIL")
            self.assertGreaterEqual(payload["total_violations"], 2)

            # cli.py validate --strict-pre2014 -> exit 0 on clean, exit 1 on bad
            c_ok = subprocess.run(
                [sys.executable, str(_PIPELINE_ROOT / "cli.py"), "validate", "--pack-dir", str(clean_dir), "--strict-pre2014"],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(c_ok.returncode, 0, c_ok.stderr)
            self.assertEqual(json.loads(c_ok.stdout)["pre2014_borders"]["status"], "PASS")

            c_fail = subprocess.run(
                [sys.executable, str(_PIPELINE_ROOT / "cli.py"), "validate", "--pack-dir", str(bad_dir), "--strict-pre2014"],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(c_fail.returncode, 1)


class TestPublishR2SkipRoutingZstAndWorkflow(unittest.TestCase):
    def test_publish_r2_skip_routing_zst_dry_run_and_default_backwards_compat(self) -> None:
        epoch_cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
        with tempfile.TemporaryDirectory() as tmp:
            pack_dir = Path(tmp) / "packs" / "ru-mow-test"
            build_synthetic_region_pack(
                pack_id="ru-mow-test",
                pack_version="2026.12.28",
                bbox=BBox.from_values(37.25, 55.50, 38.00, 56.00),
                output_dir=pack_dir,
                epoch_config=epoch_cfg,
                codec_prefer="zlib-fallback",
            )

            default_report = publish_region_packs_to_r2(
                packs_dir=Path(tmp) / "packs",
                dry_run=True,
                generated_at="2026-12-28T00:00:00Z",
            )
            default_keys = [item["key"] for item in default_report["plan"]]
            self.assertTrue(any(k.endswith("/routing.tar.zst") for k in default_keys))
            self.assertTrue(any(k.endswith("/routing.tar") for k in default_keys))

            skipped_report = publish_region_packs_to_r2(
                packs_dir=Path(tmp) / "packs",
                dry_run=True,
                skip_routing_zst=True,
                generated_at="2026-12-28T00:00:00Z",
            )
            self.assertTrue(skipped_report["skip_routing_zst"])
            skipped_keys = [item["key"] for item in skipped_report["plan"]]
            self.assertFalse(any(k.endswith("/routing.tar.zst") for k in skipped_keys))
            self.assertTrue(any(k.endswith("/routing.tar") for k in skipped_keys))
            self.assertTrue(any(k.endswith("/basemap.pmtiles") for k in skipped_keys))
            self.assertTrue(any(k.endswith("/hex_index.bin.zst") for k in skipped_keys))
            self.assertEqual(skipped_keys[-1], "catalog.json")

            # Also test CLI flag `--skip-routing-zst`
            proc = subprocess.run(
                [
                    sys.executable,
                    str(_PIPELINE_ROOT / "cli.py"),
                    "publish-r2",
                    "--packs-dir",
                    str(Path(tmp) / "packs"),
                    "--skip-routing-zst",
                    "--dry-run",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 0, proc.stderr)
            cli_report = json.loads(proc.stdout)
            self.assertFalse(any(i["key"].endswith("/routing.tar.zst") for i in cli_report["plan"]))

    def test_workflow_generalized_with_border_gate_before_publish(self) -> None:
        wf_path = _REPO_ROOT / ".github/workflows/region-pack-publish-r2.yml"
        doc = _load_yaml(wf_path)
        on_block = doc.get("on") or doc.get(True) or doc.get("true")
        inputs = on_block["workflow_dispatch"]["inputs"]

        self.assertEqual(inputs["config_file"]["type"], "string")
        self.assertEqual(inputs["basemap_source"]["type"], "choice")
        self.assertEqual(set(inputs["basemap_source"]["options"]), {"planetiler", "openfreemap"})
        self.assertEqual(inputs["skip_routing_zst"]["type"], "boolean")

        steps = doc["jobs"]["build-and-publish"]["steps"]
        border_idx = next(
            i for i, s in enumerate(steps) if "verify_pre2014_borders.py" in str(s.get("run", ""))
        )
        publish_idx = next(
            i for i, s in enumerate(steps) if "publish-r2" in str(s.get("run", ""))
        )
        self.assertLess(border_idx, publish_idx, "verify_pre2014_borders.py MUST run before publish-r2")


if __name__ == "__main__":
    unittest.main()
