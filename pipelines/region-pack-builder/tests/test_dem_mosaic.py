from __future__ import annotations

import gzip
import json
import shutil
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

from region_pack_builder.catalog import default_display_name
from region_pack_builder.dem import (
    DemError,
    SrtmDemMosaic,
    SrtmTile,
    load_skadi_dem_mosaic,
    osm_source_cache_path,
    parse_skadi_tile_name,
    resolve_dem_sources,
    skadi_tile_name,
    skadi_tile_rel_path,
    skadi_tile_url,
    srtm_tiles_for_bbox,
)
from region_pack_builder.routing_tar import CanonicalTile, owned_l2_tiles_for_bbox


def _make_grid(side: int, values: list[int], *, compressed: bool = True) -> bytes:
    assert len(values) == side * side
    raw = struct.pack(f">{len(values)}h", *values)
    return gzip.compress(raw, mtime=0) if compressed else raw


def _load_yaml(path: Path) -> Any:
    try:
        import yaml  # type: ignore[import-untyped]

        with path.open("r", encoding="utf-8") as fh:
            return yaml.safe_load(fh)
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


class TestSkadiDemNamingAndResolution(unittest.TestCase):
    def test_skadi_tile_names_across_all_four_hemispheres_and_zero_axes(self) -> None:
        self.assertEqual(skadi_tile_name(55, 37), "N55E037")
        self.assertEqual(skadi_tile_name(59, 29), "N59E029")
        self.assertEqual(skadi_tile_name(60, 30), "N60E030")
        self.assertEqual(skadi_tile_name(0, 0), "N00E000")
        self.assertEqual(skadi_tile_name(-1, -1), "S01W001")
        self.assertEqual(skadi_tile_name(-1, 0), "S01E000")
        self.assertEqual(skadi_tile_name(0, -1), "N00W001")
        self.assertEqual(skadi_tile_name(-34, -59), "S34W059")
        self.assertEqual(skadi_tile_name(37, -123), "N37W123")
        self.assertEqual(skadi_tile_rel_path(-34, -59), "S34/S34W059.hgt.gz")
        self.assertEqual(
            skadi_tile_url("https://s3.amazonaws.com/elevation-tiles-prod/skadi/", 60, 29),
            "https://s3.amazonaws.com/elevation-tiles-prod/skadi/N60/N60E029.hgt.gz",
        )

    def test_parse_skadi_tile_name_handles_urls_paths_and_rejects_invalid(self) -> None:
        self.assertEqual(
            parse_skadi_tile_name("https://s3.amazonaws.com/elevation-tiles-prod/skadi/N55/N55E037.hgt.gz"),
            (55, 37),
        )
        self.assertEqual(parse_skadi_tile_name("S35W059.hgt"), (-35, -59))
        self.assertEqual(parse_skadi_tile_name("N00E000"), (0, 0))
        for bad in ("", "S00E000.hgt.gz", "N10W000.hgt.gz", "N91E000.hgt.gz", "N10E180.hgt.gz", "not-a-tile.gz"):
            with self.assertRaises(DemError, msg=f"Expected rejection for {bad!r}"):
                parse_skadi_tile_name(bad)

    def test_srtm_tiles_for_bbox_single_moscow_four_spb_and_negative_hemispheres(self) -> None:
        # Single-tile Moscow
        moscow = srtm_tiles_for_bbox([37.32, 55.57, 37.88, 55.92])
        self.assertEqual([skadi_tile_name(lat, lon) for lat, lon in moscow], ["N55E037"])

        # 4-tile Saint Petersburg crossing 30°E and 60°N
        spb = srtm_tiles_for_bbox([29.62, 59.78, 30.63, 60.13])
        self.assertEqual(
            [skadi_tile_name(lat, lon) for lat, lon in spb],
            ["N59E029", "N59E030", "N60E029", "N60E030"],
        )

        # Exact integer upper boundary does not pull extraneous neighbor tiles
        exact_unit = srtm_tiles_for_bbox([29.0, 59.0, 30.0, 60.0])
        self.assertEqual([skadi_tile_name(lat, lon) for lat, lon in exact_unit], ["N59E029"])

        # Equator + Prime Meridian 4-way crossing
        origin_cross = srtm_tiles_for_bbox([-0.4, -0.3, 0.4, 0.3])
        self.assertEqual(
            [skadi_tile_name(lat, lon) for lat, lon in origin_cross],
            ["S01W001", "S01E000", "N00W001", "N00E000"],
        )

        # Southern & Western hemisphere crossing -34°S and -58°W
        south_west = srtm_tiles_for_bbox([-58.5, -34.5, -57.5, -33.5])
        self.assertEqual(
            [skadi_tile_name(lat, lon) for lat, lon in south_west],
            ["S35W059", "S35W058", "S34W059", "S34W058"],
        )

    def test_resolve_dem_sources_backward_compat_and_multi_tile_base_url(self) -> None:
        moscow_cfg = json.loads((_PIPELINE_ROOT / "config/moscow.json").read_text(encoding="utf-8"))
        moscow_sources = resolve_dem_sources(moscow_cfg)
        self.assertEqual(len(moscow_sources), 1)
        self.assertEqual(moscow_sources[0][:2], (55, 37))
        self.assertTrue(moscow_sources[0][2].endswith("N55/N55E037.hgt.gz"))

        spb_cfg = json.loads((_PIPELINE_ROOT / "config/saint-petersburg.json").read_text(encoding="utf-8"))
        spb_sources = resolve_dem_sources(spb_cfg)
        self.assertEqual(
            [(lat, lon, rel) for lat, lon, _, rel in spb_sources],
            [
                (59, 29, "N59/N59E029.hgt.gz"),
                (59, 30, "N59/N59E030.hgt.gz"),
                (60, 29, "N60/N60E029.hgt.gz"),
                (60, 30, "N60/N60E030.hgt.gz"),
            ],
        )

        with self.assertRaises(DemError):
            resolve_dem_sources({"bbox": [29.62, 59.78, 30.63, 60.13]})


class TestSrtmDemMosaicSampling(unittest.TestCase):
    def test_four_tile_spb_mosaic_samples_all_quadrants_and_exact_seams(self) -> None:
        # 3x3 custom synthetic grids with distinct elevations per quadrant:
        # N59E029 -> 10m, N59E030 -> 20m, N60E029 -> 30m, N60E030 -> 40m
        t_sw = SrtmTile.from_bytes(59, 29, _make_grid(3, [10] * 9), allow_custom_side=True)
        t_se = SrtmTile.from_bytes(59, 30, _make_grid(3, [20] * 9), allow_custom_side=True)
        t_nw = SrtmTile.from_bytes(60, 29, _make_grid(3, [30] * 9), allow_custom_side=True)
        t_ne = SrtmTile.from_bytes(60, 30, _make_grid(3, [40] * 9), allow_custom_side=True)
        mosaic = SrtmDemMosaic([t_sw, t_se, t_nw, t_ne])

        self.assertEqual(mosaic.tile_names, ["N59E029", "N59E030", "N60E029", "N60E030"])
        self.assertEqual(mosaic.sample(59.8845, 29.9086), 10)  # Peterhof (SW)
        self.assertEqual(mosaic.sample(59.9390, 30.3158), 20)  # Palace Square (SE)
        self.assertEqual(mosaic.sample(60.0500, 29.9500), 30)  # Gulf north of Kronstadt (NW)
        self.assertEqual(mosaic.sample(60.0670, 30.3350), 40)  # Parnas (NE)

        # Exact integer boundary lookups: 60.0°N, 30.0°E, and 4-way corner (60.0, 30.0)
        self.assertEqual(mosaic.sample(60.0, 29.5), 30)
        self.assertEqual(mosaic.sample(59.5, 30.0), 20)
        self.assertEqual(mosaic.sample(60.0, 30.0), 40)
        # Upper edge of a single-tile mosaic falls back cleanly to tile's row 0 / col last
        single = SrtmDemMosaic([t_sw])
        self.assertEqual(single.sample(60.0, 29.5), 10)
        self.assertEqual(single.sample(59.5, 30.0), 10)
        self.assertEqual(single.sample(60.0, 30.0), 10)

    def test_negative_hemisphere_row_col_orientation_is_exact(self) -> None:
        # Tile S35W059 covers lat in [-35, -34], lon in [-59, -58].
        # Row 0 = north edge (-34.0), Row 2 = south edge (-35.0).
        # Col 0 = west edge (-59.0), Col 2 = east edge (-58.0).
        grid = _make_grid(
            3,
            [
                100, 110, 120,  # lat = -34.0
                200, 210, 220,  # lat = -34.5
                300, 310, 320,  # lat = -35.0
            ],
        )
        tile = SrtmTile.from_bytes(-35, -59, grid, allow_custom_side=True)
        mosaic = SrtmDemMosaic([tile])

        self.assertEqual(mosaic.sample(-34.0, -59.0), 100)  # NW corner
        self.assertEqual(mosaic.sample(-34.0, -58.0), 120)  # NE corner
        self.assertEqual(mosaic.sample(-34.5, -58.5), 210)  # Center
        self.assertEqual(mosaic.sample(-35.0, -59.0), 300)  # SW corner
        self.assertEqual(mosaic.sample(-35.0, -58.0), 320)  # SE corner

    def test_void_repair_crosses_tile_seam_into_neighbor(self) -> None:
        # N59E029 is all voids (-32768), N60E029 has valid 77m along its southern edge.
        void_tile = SrtmTile.from_bytes(59, 29, _make_grid(3, [-32768] * 9), allow_custom_side=True)
        valid_north = SrtmTile.from_bytes(60, 29, _make_grid(3, [77] * 9), allow_custom_side=True)
        mosaic = SrtmDemMosaic([void_tile, valid_north])
        # Sampling near top edge of N59E029 repairs across the 60°N seam from N60E029
        self.assertEqual(mosaic.sample(59.99, 29.5), 77)

    def test_load_skadi_dem_mosaic_caches_and_loads_all_four_spb_tiles(self) -> None:
        spb_cfg = json.loads((_PIPELINE_ROOT / "config/saint-petersburg.json").read_text(encoding="utf-8"))
        fetched_urls: list[str] = []
        elev_by_name = {"N59E029": 12, "N59E030": 18, "N60E029": 25, "N60E030": 42}

        with tempfile.TemporaryDirectory() as tmp:
            cache = Path(tmp) / "cache"

            def fake_download(url: str, dest: Path) -> Path:
                fetched_urls.append(url)
                dest.parent.mkdir(parents=True, exist_ok=True)
                stem = dest.name.split(".")[0]
                dest.write_bytes(_make_grid(3, [elev_by_name[stem]] * 9))
                return dest

            mosaic = load_skadi_dem_mosaic(spb_cfg, cache, fake_download, allow_custom_side=True)
            self.assertEqual(len(fetched_urls), 4)
            self.assertEqual(mosaic.tile_names, ["N59E029", "N59E030", "N60E029", "N60E030"])
            self.assertEqual(mosaic.sample(59.88, 29.90), 12)
            self.assertEqual(mosaic.sample(59.94, 30.31), 18)
            self.assertEqual(mosaic.sample(60.05, 29.95), 25)
            self.assertEqual(mosaic.sample(60.08, 30.35), 42)

    def test_rejects_missing_tile_non_finite_and_invalid_side(self) -> None:
        t = SrtmTile.from_bytes(55, 37, _make_grid(3, [150] * 9), allow_custom_side=True)
        mosaic = SrtmDemMosaic([t])
        with self.assertRaises(DemError):
            mosaic.sample(59.93, 30.31)
        with self.assertRaises(DemError):
            mosaic.sample(float("nan"), 37.5)
        with self.assertRaises(DemError):
            SrtmTile.from_bytes(55, 37, _make_grid(3, [150] * 9), allow_custom_side=False)


class TestSaintPetersburgConfigAndWorkflow(unittest.TestCase):
    def test_saint_petersburg_config_owns_exact_ten_l2_tiles_and_geofabrik_source(self) -> None:
        cfg_path = _PIPELINE_ROOT / "config/saint-petersburg.json"
        cfg = json.loads(cfg_path.read_text(encoding="utf-8"))
        self.assertEqual(cfg["pack_id"], "ru-spe-saint-petersburg")
        self.assertEqual(cfg["display_name"], "Санкт-Петербург")
        self.assertEqual(cfg["bbox"], [29.62, 59.78, 30.63, 60.13])
        self.assertIn("northwestern-fed-district-latest.osm.pbf", cfg["osm_source"])
        self.assertIn("skadi", cfg["dem_base_url"])

        owned = owned_l2_tiles_for_bbox(cfg["bbox"])
        expected_l2 = [863398, 863399, 863400, 863401, 863402, 864838, 864839, 864840, 864841, 864842]
        self.assertEqual(owned, expected_l2)
        self.assertEqual(len(owned), 10)

        # Verify Intersecting L2 (10) == Owned L2 (10)
        import math
        from region_pack_builder.routing_tar import TILE_COLS, TILE_SIZES_DEG

        west, south, east, north = cfg["bbox"]
        sz = TILE_SIZES_DEG[2]
        cols = TILE_COLS[2]
        intersecting = [
            row * cols + col
            for row in range(math.floor((south + 90.0) / sz), math.ceil((north + 90.0) / sz))
            for col in range(math.floor((west + 180.0) / sz), math.ceil((east + 180.0) / sz))
        ]
        self.assertEqual(intersecting, owned)

        l1_ancestors = sorted({CanonicalTile(2, tid).ancestor(1).rel_path for tid in owned})
        l0_ancestors = sorted({CanonicalTile(2, tid).ancestor(0).rel_path for tid in owned})
        self.assertEqual(l1_ancestors, ["1/053/849.gph", "1/053/850.gph", "1/054/209.gph", "1/054/210.gph"])
        self.assertEqual(l0_ancestors, ["0/003/382.gph"])

        # All checkpoints lie strictly inside the pack bbox
        checkpoints = cfg["checkpoints_lat_lon"]
        self.assertGreaterEqual(len(checkpoints), 2)
        for name, (lat, lon) in checkpoints.items():
            self.assertTrue(west < lon < east and south < lat < north, f"Checkpoint {name} outside bbox")

        self.assertEqual(default_display_name("ru-spe-saint-petersburg"), "Санкт-Петербург")

        # OSM source cache paths never collide between Moscow and Saint Petersburg
        moscow_cfg = json.loads((_PIPELINE_ROOT / "config/moscow.json").read_text(encoding="utf-8"))
        with tempfile.TemporaryDirectory() as tmp:
            cache = Path(tmp)
            p_mow = osm_source_cache_path(moscow_cfg["osm_source"], cache)
            p_spb = osm_source_cache_path(cfg["osm_source"], cache)
            self.assertNotEqual(p_mow, p_spb)
            self.assertTrue(p_spb.name.endswith("northwestern-fed-district-latest.osm.pbf"))

    def test_publish_workflow_includes_saint_petersburg_and_preserves_security_guards(self) -> None:
        wf_path = _REPO_ROOT / ".github/workflows/region-pack-publish-r2.yml"
        doc = _load_yaml(wf_path)
        on_block = doc.get("on") or doc.get(True) or doc.get("true")
        cfg_input = on_block["workflow_dispatch"]["inputs"]["config_file"]
        self.assertEqual(cfg_input["type"], "string")
        self.assertEqual(cfg_input["default"], "pipelines/region-pack-builder/config/moscow.json")
        for rel in (
            "pipelines/region-pack-builder/config/moscow.json",
            "pipelines/region-pack-builder/config/moscow-center.json",
            "pipelines/region-pack-builder/config/saint-petersburg.json",
        ):
            self.assertTrue((_REPO_ROOT / rel).is_file())

        self.assertEqual(doc["concurrency"]["group"], "region-pack-publish-r2")
        self.assertIs(doc["concurrency"]["cancel-in-progress"], False)

        raw = wf_path.read_text(encoding="utf-8")
        self.assertIn("validate_strict_pack_id", raw)
        self.assertIn("is_symlink()", raw)
        self.assertIn("relative_to(config_root)", raw)
        self.assertIn("checkpoints_lat_lon", raw)


if __name__ == "__main__":
    unittest.main()
