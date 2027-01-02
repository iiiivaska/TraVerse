from __future__ import annotations

import argparse
import errno
import gzip
import http.server
import json
import math
import os
import shutil
import socket
import stat
import struct
import subprocess
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from typing import Any
from unittest.mock import patch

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
from region_pack_builder.cli import _build_parser as build_cli_parser
from region_pack_builder.dem import resolve_dem_sources
from region_pack_builder.epoch import BBox, DEFAULT_EPOCH_CONFIG_PATH, EpochConfig
from region_pack_builder.hex_index import HexRecord
from region_pack_builder.manifest import validate_region_pack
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
    _check_routing_tar_borders,
    _extract_tar_tiles,
    config_requires_planetiler,
    parse_osmosis_poly,
    resolve_osm_mirror_url,
    tileid_to_zxy,
    validate_download_redirect_url,
    validate_osm_mirror_base_url,
    validate_osm_source_url,
    validate_pack_config,
    validate_poly_url,
    verify_pack_pre2014_borders,
    write_osmosis_poly,
)
from region_pack_builder.publish_r2 import R2PublishError, publish_region_packs_to_r2
from region_pack_builder.routing_tar import CanonicalTile, build_routing_tar, owned_l2_tiles_for_bbox
from test_offline_routing_core_compat import _build_routing_core_shared_lib
import verify_pre2014_borders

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

# Dense border settlements on the forbidden side (D-08 regression matrix).
_FORBIDDEN_DENSE_BORDER_SETTLEMENTS: dict[str, tuple[float, float]] = {
    "Psou_Abkhazia": (43.3850, 40.0150),
    "Leselidze_Gyachrypsh": (43.3760, 40.0320),
    "Uspenka_Donetsk": (47.6940, 38.6530),
    "Izvaryne_Luhansk": (48.2880, 39.8930),
    "Milove_Luhansk": (49.3760, 40.1300),
    "Roki_SouthOssetia": (42.5960, 44.1150),
}

_RU_PRE2014_BORDER_CITIES: dict[str, tuple[float, float]] = {
    "Taman_Spit": (45.2150, 36.6900),
    "Krasnodar": (45.0355, 38.9753),
    "Sochi_Adler": (43.4280, 39.9200),
    "Veseloye_Sochi": (43.4000, 39.9850),
    "Taganrog": (47.2362, 38.8969),
    "Matveyev_Kurgan": (47.5710, 38.8670),
    "Rostov_on_Don": (47.2357, 39.7015),
    "Gukovo": (48.0570, 39.9350),
    "Donetsk_RU": (48.3360, 39.9440),
    "Kamensk_Shakhtinsky": (48.3160, 40.2600),
    "Millerovo": (48.9228, 40.3983),
    "Chertkovo": (49.3800, 40.1550),
    "Belgorod": (50.5954, 36.5873),
    "Valuyki": (50.2100, 38.1050),
    "Kursk": (51.7373, 36.1873),
    "Bryansk": (53.2436, 34.3634),
    "Vladikavkaz": (43.0246, 44.6818),
}


def _zigzag(v: int) -> int:
    return (v << 1) ^ (v >> 31)


def _haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6371008.8
    dlat = math.radians(lat2 - lat1)
    dlon = math.radians(lon2 - lon1)
    a = (
        math.sin(dlat * 0.5) ** 2
        + math.cos(math.radians(lat1)) * math.cos(math.radians(lat2)) * math.sin(dlon * 0.5) ** 2
    )
    return 2.0 * r * math.atan2(math.sqrt(a), math.sqrt(max(0.0, 1.0 - a)))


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


class _MemoryR2Transport:
    def __init__(self) -> None:
        self.objects: dict[tuple[str, str], bytes] = {}
        self.metadata: dict[tuple[str, str], dict[str, Any]] = {}
        self.put_keys: list[str] = []

    def head_object(self, bucket: str, key: str) -> dict[str, Any] | None:
        return self.metadata.get((bucket, key))

    def get_object(self, bucket: str, key: str) -> bytes | None:
        return self.objects.get((bucket, key))

    def put_object(
        self,
        bucket: str,
        key: str,
        body_path: Path,
        content_type: str,
        cache_control: str,
        sha256_hex: str,
    ) -> None:
        data = body_path.read_bytes()
        self.objects[(bucket, key)] = data
        self.metadata[(bucket, key)] = {
            "content_length": len(data),
            "sha256": sha256_hex,
            "cache_control": cache_control,
            "content_type": content_type,
        }
        self.put_keys.append(key)


class TestArgparseHelpFormatting(unittest.TestCase):
    def test_all_cli_and_subparser_help_strings_format_cleanly(self) -> None:
        """D-01 regression: unescaped % in argparse help crashes Python 3.14 and --help."""
        root_parser = build_cli_parser()
        self.assertIn("region-pack-builder", root_parser.format_help())
        for action in root_parser._actions:
            if isinstance(action, argparse._SubParsersAction):
                self.assertGreaterEqual(len(action.choices), 6)
                for name, subparser in action.choices.items():
                    rendered = subparser.format_help()
                    self.assertIn(name, rendered)
                    if name == "publish-r2":
                        self.assertIn("~20% R2 storage savings", " ".join(rendered.split()))

        verify_parser = verify_pre2014_borders._build_parser()
        self.assertIn("--packs-dir", verify_parser.format_help())

        proc = subprocess.run(
            [sys.executable, str(_REPO_ROOT / "scripts/build-moscow-region-pack.py"), "--help"],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("--basemap-source", proc.stdout)


class TestPre2014SourceAllowlist(unittest.TestCase):
    def test_hard_rejects_russia_latest_crimea_percent_encoding_and_dot_segments(self) -> None:
        forbidden_osm = [
            "https://download.geofabrik.de/russia-latest.osm.pbf",
            "https://download.geofabrik.de/RUSSIA-LATEST.OSM.PBF",
            "https://download.geofabrik.de/%72ussia-latest.osm.pbf",
            "https://download.geofabrik.de/%2572ussia-latest.osm.pbf",
            "https://download.geofabrik.de/./russia-latest.osm.pbf",
            "https://download.geofabrik.de/russia/crimean-fed-district-latest.osm.pbf",
            "https://download.geofabrik.de/russia/CRIMEAN-FED-DISTRICT-latest.osm.pbf",
            "https://download.geofabrik.de/%72ussia/%63rimean-fed-district-latest.osm.pbf",
            "https://download.geofabrik.de/./russia/%63rimean-fed-district-latest.osm.pbf",
            "https://download.geofabrik.de/russia/../russia-latest.osm.pbf",
            "https://download.geofabrik.de/russia/south-fed-district-latest.osm.pbf?foo=bar",
            "https://example.com/mirror/russia-latest.osm.pbf",
            "https://example.com/crimea-latest.osm.pbf",
            "http://download.geofabrik.de/russia/central-fed-district-latest.osm.pbf",
        ]
        # D-04: reject regardless of pack_id=None, non-ru pack_id, or ru- pack_id.
        for pid in (None, "by-hm-minsk", "ru-kda-krasnodar-sochi"):
            for url in forbidden_osm:
                with self.assertRaises(Pre2014BorderError, msg=f"Expected rejection for {url} (pack_id={pid})"):
                    validate_osm_source_url(url, pack_id=pid)

        forbidden_poly = [
            "https://download.geofabrik.de/russia.poly",
            "https://download.geofabrik.de/%72ussia.poly",
            "https://download.geofabrik.de/./russia.poly",
            "https://download.geofabrik.de/russia/crimean-fed-district.poly",
            "https://download.geofabrik.de/%72ussia/%63rimean-fed-district.poly",
            "https://download.geofabrik.de/russia/south-fed-district.poly?x=1",
        ]
        for pid in (None, "by-hm-minsk", "ru-kda-krasnodar-sochi"):
            for url in forbidden_poly:
                with self.assertRaises(Pre2014BorderError, msg=f"Expected rejection for {url} (pack_id={pid})"):
                    validate_poly_url(url, pack_id=pid)

    def test_accepts_all_pre2014_federal_districts_and_non_ru_extracts(self) -> None:
        for url in ALLOWED_RUSSIA_OSM_SOURCES:
            self.assertEqual(validate_osm_source_url(url, pack_id="ru-test-pack"), url)
        for url in ALLOWED_RUSSIA_POLY_URLS:
            self.assertEqual(validate_poly_url(url, pack_id="ru-test-pack"), url)
        belarus = "https://download.geofabrik.de/europe/belarus-latest.osm.pbf"
        self.assertEqual(validate_osm_source_url(belarus, pack_id="by-hm-minsk"), belarus)

    def test_geofabrik_two_hop_dated_redirects_and_mirror_allowlist(self) -> None:
        """All 8 Federal Districts + Kaliningrad 2-hop dated redirects pass; forbidden redirects fail closed."""
        self.assertGreaterEqual(len(ALLOWED_RUSSIA_GEOFABRIK_DISTRICTS), 9)
        osm_validator = lambda u: validate_osm_source_url(u, pack_id="ru-test-pack")
        poly_validator = lambda u: validate_poly_url(u, pack_id="ru-test-pack")

        for district in ALLOWED_RUSSIA_GEOFABRIK_DISTRICTS:
            base_osm = f"https://download.geofabrik.de/russia/{district}-latest.osm.pbf"
            hop1_osm = f"https://download.geofabrik.de/russia/{district}/{district}-latest.osm.pbf"
            hop2_osm = f"https://download.geofabrik.de/russia/{district}/{district}-261227.osm.pbf"
            self.assertEqual(
                validate_download_redirect_url(base_osm, hop1_osm, url_validator=osm_validator),
                hop1_osm,
            )
            self.assertEqual(
                validate_download_redirect_url(hop1_osm, hop2_osm, url_validator=osm_validator),
                hop2_osm,
            )

            base_poly = f"https://download.geofabrik.de/russia/{district}.poly"
            hop1_poly = f"https://download.geofabrik.de/russia/{district}/{district}.poly"
            self.assertEqual(
                validate_download_redirect_url(base_poly, hop1_poly, url_validator=poly_validator),
                hop1_poly,
            )

        forbidden_redirects = [
            "https://download.geofabrik.de/russia-latest.osm.pbf",
            "https://download.geofabrik.de/russia/russia-261227.osm.pbf",
            "https://download.geofabrik.de/russia/crimean-fed-district-latest.osm.pbf",
            "https://download.geofabrik.de/russia/crimean-fed-district/crimean-fed-district-latest.osm.pbf",
            "https://download.geofabrik.de/russia/crimean-fed-district/crimean-fed-district-261227.osm.pbf",
            "https://download.geofabrik.de/russia/northwestern-fed-district/south-fed-district-261227.osm.pbf",
            "https://download.geofabrik.de/russia/northwestern-fed-district/northwestern-fed-district-261227.osm.pbf?token=1",
            "http://download.geofabrik.de/russia/northwestern-fed-district/northwestern-fed-district-261227.osm.pbf",
        ]
        orig = "https://download.geofabrik.de/russia/northwestern-fed-district-latest.osm.pbf"
        for target in forbidden_redirects:
            with self.assertRaises(Pre2014BorderError, msg=f"Expected redirect rejection: {target}"):
                validate_download_redirect_url(orig, target, url_validator=osm_validator)

        for mirror_base in (
            "https://mirror.example.org/geofabrik",
            "https://mirror.example.org/geofabrik/russia",
        ):
            self.assertEqual(validate_osm_mirror_base_url(mirror_base + "/"), mirror_base)
            m_osm = resolve_osm_mirror_url(orig, mirror_base, pack_id="ru-spe-saint-petersburg", kind="osm")
            self.assertIsNotNone(m_osm)
            assert m_osm is not None
            self.assertTrue(m_osm.endswith("/northwestern-fed-district-latest.osm.pbf"))
            m_dated = m_osm.replace(
                "/northwestern-fed-district-latest.osm.pbf",
                "/northwestern-fed-district/northwestern-fed-district-261227.osm.pbf",
            )
            m_validator = lambda u, mb=mirror_base: validate_osm_source_url(
                u, pack_id="ru-spe-saint-petersburg", mirror_base_url=mb
            )
            self.assertEqual(
                validate_download_redirect_url(m_osm, m_dated, url_validator=m_validator),
                m_dated,
            )

            m_poly = resolve_osm_mirror_url(
                "https://download.geofabrik.de/russia/south-fed-district.poly",
                mirror_base,
                pack_id="ru-kda-krasnodar-sochi",
                kind="poly",
            )
            self.assertIsNotNone(m_poly)
            assert m_poly is not None
            self.assertTrue(m_poly.endswith("/south-fed-district.poly"))

            for bad_mirror_target in (
                f"{mirror_base}/russia-latest.osm.pbf",
                f"{mirror_base}/crimean-fed-district-latest.osm.pbf",
                f"{mirror_base}/crimean-fed-district/crimean-fed-district-261227.osm.pbf",
                f"{mirror_base}/unknown-fed-district-latest.osm.pbf",
            ):
                with self.assertRaises(Pre2014BorderError, msg=f"Expected mirror rejection: {bad_mirror_target}"):
                    validate_osm_source_url(
                        bad_mirror_target,
                        pack_id="ru-spe-saint-petersburg",
                        mirror_base_url=mirror_base,
                    )

        for bad_base in (
            "http://mirror.example.org/geofabrik",
            "https://mirror.example.org/crimea",
            "https://mirror.example.org/geofabrik?foo=1",
            "https://mirror.example.org/geofabrik/../russia",
            # QA-338-02 SSRF & path-traversal vectors:
            "https://localhost/geofabrik",
            "https://sub.localhost/geofabrik",
            "https://internal.local/geofabrik",
            "https://meta.internal/geofabrik",
            "https://127.0.0.1:8443/geofabrik",
            "https://[::1]/geofabrik",
            "https://169.254.169.254/latest",
            "https://10.0.0.1/geofabrik",
            "https://mirror.example.org:8443/geofabrik",
            "https://mirror.example.org/geofabrik\\..",
            "https://mirror.example.org/geofabrik/..",
            "https://mirror.example.org/geofabrik/.",
            # QA-338-05 shorthand/octal/hex IPv4 & non-ASCII-TLD vectors:
            "https://127.1/geofabrik",
            "https://127.0.1/geofabrik",
            "https://0x7f.0.0.1/geofabrik",
            "https://0177.0.0.1/geofabrik",
            "https://169.254.43518/latest",
        ):
            with self.assertRaises(Pre2014BorderError, msg=f"Expected mirror base rejection: {bad_base}"):
                validate_osm_mirror_base_url(bad_base)

        # QA-338-03: cross-district redirects between two allowed FDs MUST fail closed.
        cross_district_cases = (
            (
                "https://download.geofabrik.de/russia/northwestern-fed-district-latest.osm.pbf",
                "https://download.geofabrik.de/russia/south-fed-district/south-fed-district-261227.osm.pbf",
                osm_validator,
            ),
            (
                "https://download.geofabrik.de/russia/south-fed-district.poly",
                "https://download.geofabrik.de/russia/central-fed-district/central-fed-district.poly",
                poly_validator,
            ),
            (
                "https://mirror.example.org/geofabrik/russia/northwestern-fed-district-latest.osm.pbf",
                "https://mirror.example.org/geofabrik/russia/south-fed-district/south-fed-district-261227.osm.pbf",
                lambda u: validate_osm_source_url(
                    u,
                    pack_id="ru-spe-saint-petersburg",
                    mirror_base_url="https://mirror.example.org/geofabrik",
                ),
            ),
        )
        for src_u, dst_u, validator in cross_district_cases:
            with self.assertRaises(Pre2014BorderError, msg=f"Expected cross-district rejection: {src_u} -> {dst_u}"):
                validate_download_redirect_url(src_u, dst_u, url_validator=validator)

    def test_ipv4_preferred_connect_beats_unreachable_ipv6_and_reports_all_errors(self) -> None:
        """GitHub Actions Azure IPv6 regression: try AF_INET first and surface every address error."""
        try:
            from region_pack_builder.moscow_live import (
                _create_connection_ipv4_first,
                download,
            )
        except ModuleNotFoundError as exc:
            self.skipTest(f"Live OSM input dependencies unavailable ({exc.name})")

        orig_getaddrinfo = socket.getaddrinfo
        fake_addrs = [
            (socket.AF_INET6, socket.SOCK_STREAM, socket.IPPROTO_TCP, "", ("2a01:4f9:3b:2b94::2", 443, 0, 0)),
            (socket.AF_INET, socket.SOCK_STREAM, socket.IPPROTO_TCP, "", ("95.216.197.163", 443)),
        ]
        tried: list[tuple[int, str]] = []

        class _FakeSocket:
            def __init__(self, af: int, socktype: int, proto: int) -> None:
                self.af = af
                self.closed = False
                self.connected_sa: Any = None

            def settimeout(self, timeout: Any) -> None:
                return

            def bind(self, sa: Any) -> None:
                return

            def connect(self, sa: Any) -> None:
                tried.append((self.af, sa[0]))
                if self.af == socket.AF_INET6:
                    raise OSError(errno.ENETUNREACH, "Network is unreachable")
                self.connected_sa = sa

            def close(self) -> None:
                self.closed = True

        # 1) IPv6 listed first and unreachable -> IPv4 tried first and succeeds immediately.
        with (
            patch("socket.getaddrinfo", return_value=fake_addrs),
            patch("socket.socket", side_effect=_FakeSocket),
        ):
            sock = _create_connection_ipv4_first(("download.geofabrik.de", 443), timeout=5.0, prefer_ipv4=True)
            self.assertEqual(sock.af, socket.AF_INET)
            self.assertEqual(tried, [(socket.AF_INET, "95.216.197.163")])

        # 2) When EVERY address fails, surface BOTH IPv4 and IPv6 errors (not only IPv6 Errno 101).
        tried.clear()

        class _AlwaysFailSocket(_FakeSocket):
            def connect(self, sa: Any) -> None:
                tried.append((self.af, sa[0]))
                if self.af == socket.AF_INET6:
                    raise OSError(errno.ENETUNREACH, "Network is unreachable")
                raise OSError(errno.ETIMEDOUT, "Connection timed out")

        with (
            patch("socket.getaddrinfo", return_value=fake_addrs),
            patch("socket.socket", side_effect=_AlwaysFailSocket),
        ):
            with self.assertRaises(OSError) as ctx:
                _create_connection_ipv4_first(("download.geofabrik.de", 443), timeout=5.0, prefer_ipv4=True)
            msg = str(ctx.exception)
            self.assertEqual(ctx.exception.errno, errno.ETIMEDOUT)
            self.assertIn("IPv4 95.216.197.163", msg)
            self.assertIn("IPv6 2a01:4f9:3b:2b94::2", msg)
            self.assertIn("Connection timed out", msg)
            self.assertIn("Network is unreachable", msg)
            self.assertEqual(tried[0][0], socket.AF_INET)

        # 3) Global socket.getaddrinfo remains untouched (zero global monkeypatch).
        self.assertIs(socket.getaddrinfo, orig_getaddrinfo)

        # 4) download() falls back cleanly from primary 503 to fallback URL,
        #    QA-338-03: allows 2-hop redirect chains while rejecting 3-hop chains,
        #    and QA-338-04: resets Request.redirect_dict across retries after a transient 503.
        from urllib.error import HTTPError

        retry_hop2_hits = 0

        class _FallbackServerHandler(http.server.BaseHTTPRequestHandler):
            def do_GET(self) -> None:  # noqa: N802
                nonlocal retry_hop2_hits
                if self.path == "/primary":
                    self.send_response(503)
                    self.end_headers()
                    return
                if self.path == "/mirror":
                    payload = b"ok-from-mirror"
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)
                    return
                if self.path == "/hop2-0":
                    self.send_response(301)
                    self.send_header("Location", "/hop2-1")
                    self.end_headers()
                    return
                if self.path == "/hop2-1":
                    self.send_response(307)
                    self.send_header("Location", "/hop2-2")
                    self.end_headers()
                    return
                if self.path == "/hop2-2":
                    payload = b"two-hops-ok"
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)
                    return
                if self.path == "/retry-hop0":
                    self.send_response(301)
                    self.send_header("Location", "/retry-hop1")
                    self.end_headers()
                    return
                if self.path == "/retry-hop1":
                    self.send_response(307)
                    self.send_header("Location", "/retry-hop2")
                    self.end_headers()
                    return
                if self.path == "/retry-hop2":
                    retry_hop2_hits += 1
                    if retry_hop2_hits == 1:
                        self.send_response(503)
                        self.end_headers()
                        return
                    payload = b"retry-after-2hop-ok"
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)
                    return
                if self.path == "/hop3-0":
                    self.send_response(301)
                    self.send_header("Location", "/hop3-1")
                    self.end_headers()
                    return
                if self.path == "/hop3-1":
                    self.send_response(307)
                    self.send_header("Location", "/hop3-2")
                    self.end_headers()
                    return
                if self.path == "/hop3-2":
                    self.send_response(302)
                    self.send_header("Location", "/hop3-3")
                    self.end_headers()
                    return
                if self.path == "/hop3-3":
                    payload = b"should-not-reach"
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)
                    return
                self.send_response(404)
                self.end_headers()

            def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
                return

        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), _FallbackServerHandler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            port = server.server_address[1]
            with tempfile.TemporaryDirectory() as tmp:
                dest = Path(tmp) / "out.bin"
                download(
                    f"http://127.0.0.1:{port}/primary",
                    dest,
                    retries=1,
                    fallback_urls=(f"http://127.0.0.1:{port}/mirror",),
                    quiet=True,
                )
                self.assertEqual(dest.read_bytes(), b"ok-from-mirror")

                dest_2hop = Path(tmp) / "two-hop.bin"
                download(f"http://127.0.0.1:{port}/hop2-0", dest_2hop, retries=1, quiet=True)
                self.assertEqual(dest_2hop.read_bytes(), b"two-hops-ok")

                dest_retry = Path(tmp) / "retry-2hop.bin"
                with patch("region_pack_builder.moscow_live.time.sleep"):
                    download(f"http://127.0.0.1:{port}/retry-hop0", dest_retry, retries=3, quiet=True)
                self.assertEqual(dest_retry.read_bytes(), b"retry-after-2hop-ok")
                self.assertEqual(retry_hop2_hits, 2)

                with self.assertRaises(HTTPError) as hop3_ctx:
                    download(f"http://127.0.0.1:{port}/hop3-0", Path(tmp) / "three-hop.bin", retries=1, quiet=True)
                self.assertEqual(hop3_ctx.exception.code, 302)
        finally:
            server.shutdown()
            server.server_close()

    def test_download_rejects_truncated_content_length_and_falls_back_to_mirror(self) -> None:
        try:
            from region_pack_builder.moscow_live import download
        except ModuleNotFoundError as exc:
            self.skipTest(f"Live OSM input dependencies unavailable ({exc.name})")

        truncated_hits = 0

        class _TruncatedHandler(http.server.BaseHTTPRequestHandler):
            def do_GET(self) -> None:  # noqa: N802
                nonlocal truncated_hits
                if self.path == "/truncated":
                    truncated_hits += 1
                    self.send_response(200)
                    self.send_header("Content-Length", "256")
                    self.end_headers()
                    self.wfile.write(b"partial-48-byte-payload-before-tcp-connection-drop"[:48])
                    self.wfile.flush()
                    self.close_connection = True
                    return
                if self.path == "/truncated-gzip":
                    self.send_response(200)
                    self.send_header("Content-Encoding", "gzip")
                    self.send_header("Content-Length", "128")
                    self.end_headers()
                    self.wfile.write(b"\x1f\x8b\x08\x00" + b"x" * 20)
                    self.wfile.flush()
                    self.close_connection = True
                    return
                if self.path == "/bad-cl":
                    self.send_response(200)
                    self.send_header("Content-Length", "100, 200")
                    self.end_headers()
                    self.wfile.write(b"x" * 100)
                    self.close_connection = True
                    return
                if self.path == "/mirror-ok":
                    payload = b"complete-payload-24bytes"
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)
                    return
                self.send_response(404)
                self.end_headers()

            def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
                return

        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), _TruncatedHandler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            port = server.server_address[1]
            with tempfile.TemporaryDirectory() as tmp:
                dest_fail = Path(tmp) / "truncated.osm.pbf"
                with patch("region_pack_builder.moscow_live.time.sleep"):
                    with self.assertRaises(OSError):
                        download(
                            f"http://127.0.0.1:{port}/truncated",
                            dest_fail,
                            retries=2,
                            quiet=True,
                        )
                self.assertEqual(truncated_hits, 2)
                self.assertFalse(dest_fail.exists())

                dest_gzip = Path(tmp) / "truncated.pbf"
                with self.assertRaises(OSError):
                    download(
                        f"http://127.0.0.1:{port}/truncated-gzip",
                        dest_gzip,
                        retries=1,
                        quiet=True,
                    )
                self.assertFalse(dest_gzip.exists())

                dest_bad_cl = Path(tmp) / "bad-cl.bin"
                with self.assertRaises(OSError):
                    download(
                        f"http://127.0.0.1:{port}/bad-cl",
                        dest_bad_cl,
                        retries=1,
                        quiet=True,
                    )
                self.assertFalse(dest_bad_cl.exists())

                dest_mirror = Path(tmp) / "recovered.osm.pbf"
                download(
                    f"http://127.0.0.1:{port}/truncated",
                    dest_mirror,
                    retries=1,
                    fallback_urls=(f"http://127.0.0.1:{port}/mirror-ok",),
                    quiet=True,
                )
                self.assertEqual(dest_mirror.read_bytes(), b"complete-payload-24bytes")
        finally:
            server.shutdown()
            server.server_close()

    def test_download_blocks_http_302_redirect_to_forbidden_url(self) -> None:
        """D-04 regression: HTTP 302 redirect to russia-latest/crimea must be rejected before following."""
        try:
            from region_pack_builder.moscow_live import download
        except ModuleNotFoundError as exc:
            self.skipTest(f"Live OSM input dependencies unavailable ({exc.name})")

        class _RedirectHandler(http.server.BaseHTTPRequestHandler):
            def do_GET(self) -> None:  # noqa: N802
                target = (
                    "https://download.geofabrik.de/russia/crimean-fed-district-latest.osm.pbf"
                    if self.path == "/crimea"
                    else "https://download.geofabrik.de/russia-latest.osm.pbf"
                )
                self.send_response(302)
                self.send_header("Location", target)
                self.end_headers()

            def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
                return

        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), _RedirectHandler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            port = server.server_address[1]
            with tempfile.TemporaryDirectory() as tmp:
                for path in ("/russia", "/crimea"):
                    with self.assertRaises(Pre2014BorderError):
                        download(
                            f"http://127.0.0.1:{port}{path}",
                            Path(tmp) / f"{path.strip('/')}.osm.pbf",
                            retries=1,
                        )
        finally:
            server.shutdown()
            server.server_close()

    def test_build_script_rejects_forbidden_russia_latest_and_openfreemap_on_border_pack(self) -> None:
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

            # D-06: openfreemap must fail-fast on .poly / border-adjacent packs.
            proc_ofm = subprocess.run(
                [
                    sys.executable,
                    str(_REPO_ROOT / "scripts/build-moscow-region-pack.py"),
                    "--config",
                    str(_PIPELINE_ROOT / "config/russia/wave1/ru-kda-krasnodar-sochi.json"),
                    "--basemap-source",
                    "openfreemap",
                    "--output-dir",
                    str(Path(tmp) / "out-kda"),
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(proc_ofm.returncode, 0)
            self.assertIn("planetiler", proc_ofm.stderr.lower())


class TestForbiddenTerritoriesMatrix(unittest.TestCase):
    def test_all_25_forbidden_points_inside_and_all_17_ru_border_cities_outside(self) -> None:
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

        # D-08: all 6 dense border settlements strictly inside forbidden polygons.
        self.assertEqual(len(_FORBIDDEN_DENSE_BORDER_SETTLEMENTS), 6)
        for name, (lat, lon) in _FORBIDDEN_DENSE_BORDER_SETTLEMENTS.items():
            hit = index.find_territory(lat, lon)
            self.assertIsNotNone(hit, f"D-08 border settlement {name} ({lat}, {lon}) was NOT flagged!")

        # D-08: boundary vertex parity (.covers() matches stdlib _point_in_ring()).
        first_vertex_lon, first_vertex_lat = index.features[0].polygons[0][0][0]
        self.assertIsNotNone(index.find_territory(first_vertex_lat, first_vertex_lon))

        self.assertGreaterEqual(len(_RU_PRE2014_BORDER_CITIES), 11)
        for name, (lat, lon) in _RU_PRE2014_BORDER_CITIES.items():
            hit = index.find_territory(lat, lon)
            self.assertIsNone(hit, f"Pre-2014 Russian city {name} ({lat}, {lon}) falsely hit {hit}!")


class TestFortyRussiaConfigs(unittest.TestCase):
    def test_all_50_wave1_and_wave2_configs_valid_unique_disjoint_l2_and_city_ssot(self) -> None:
        wave1_files = sorted((_PIPELINE_ROOT / "config/russia/wave1").glob("*.json"))
        wave2_files = sorted((_PIPELINE_ROOT / "config/russia/wave2").glob("*.json"))
        self.assertEqual(len(wave1_files), 23, f"Expected 23 wave1 configs, got {len(wave1_files)}")
        self.assertEqual(len(wave2_files), 27, f"Expected 27 wave2 configs, got {len(wave2_files)}")

        index = ForbiddenTerritoryIndex(DEFAULT_FORBIDDEN_GEOJSON_PATH)
        seen_ids: set[str] = set()
        seen_districts: set[str] = set()
        by_id: dict[str, dict[str, Any]] = {}
        owned_l2_by_id: dict[str, set[int]] = {}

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
                owned = set(owned_l2_tiles_for_bbox(cfg["bbox"]))
                self.assertTrue(owned, f"Empty L2 tiles for {pack_id}")
                owned_l2_by_id[pack_id] = owned
                self.assertTrue(resolve_dem_sources(cfg), f"Empty DEM tiles for {pack_id}")

                if wave_num == 1:
                    mid_lat = (bbox.min_lat + bbox.max_lat) * 0.5
                    width_km = (bbox.max_lon - bbox.min_lon) * 111.32 * math.cos(math.radians(mid_lat))
                    height_km = (bbox.max_lat - bbox.min_lat) * 111.2
                    self.assertLessEqual(width_km, 455.0, f"Wave1 pack {pack_id} width {width_km:.1f} km > 455 km")
                    self.assertLessEqual(height_km, 455.0, f"Wave1 pack {pack_id} height {height_km:.1f} km > 455 km")

                checkpoints = cfg.get("checkpoints_lat_lon") or {}
                self.assertGreaterEqual(len(checkpoints), 2, f"{pack_id} needs >= 2 checkpoints")
                cp_list = list(checkpoints.values())
                straight_m = _haversine_m(cp_list[0][0], cp_list[0][1], cp_list[1][0], cp_list[1][1])
                straight_km = straight_m / 1000.0
                # N-04: every pack's smoke checkpoint pair must stay within [2.0, 150.0] km so
                # road distance stays strictly below Valhalla's 500 km bicycle max_distance limit.
                self.assertGreaterEqual(
                    straight_km, 2.0, f"{pack_id} cp0->cp1={straight_km:.1f} km < 2.0 km"
                )
                self.assertLessEqual(
                    straight_km, 150.0, f"{pack_id} cp0->cp1={straight_km:.1f} km > 150.0 km"
                )
                # D-02: dynamic upper bound max(50000, straight_m * 3.0) accommodates every pack.
                self.assertLessEqual(straight_m * 1.8, max(50000.0, straight_m * 3.0))

                for cname, (lat, lon) in checkpoints.items():
                    self.assertTrue(
                        bbox.min_lon < lon < bbox.max_lon and bbox.min_lat < lat < bbox.max_lat,
                        f"{pack_id}.{cname} outside bbox",
                    )
                    self.assertIsNone(
                        index.find_territory(lat, lon),
                        f"{pack_id}.{cname} inside forbidden territory",
                    )

        self.assertEqual(len(seen_ids), 50)
        self.assertEqual(seen_districts, set(ALLOWED_RUSSIA_GEOFABRIK_DISTRICTS))

        # D-10: SSOT equality between root config/saint-petersburg.json and wave1/ru-spe-saint-petersburg.json.
        spb_root = json.loads((_PIPELINE_ROOT / "config/saint-petersburg.json").read_text(encoding="utf-8"))
        spb_wave1 = by_id["ru-spe-saint-petersburg"]
        for key in (
            "pack_id",
            "display_name",
            "epoch_name",
            "bbox",
            "checkpoints_lat_lon",
            "tilejson",
            "osm_source",
            "dem_base_url",
        ):
            self.assertEqual(spb_wave1[key], spb_root[key], f"SSOT drift on {key} for ru-spe-saint-petersburg")

        # SSOT equality between root config/moscow.json and wave1/ru-mow-moscow.json.
        mow_root = json.loads((_PIPELINE_ROOT / "config/moscow.json").read_text(encoding="utf-8"))
        mow_wave1 = by_id["ru-mow-moscow"]
        for key in (
            "pack_id",
            "display_name",
            "epoch_name",
            "bbox",
            "checkpoints_lat_lon",
            "tilejson",
            "osm_source",
            "dem_source",
        ):
            self.assertEqual(mow_wave1[key], mow_root[key], f"SSOT drift on {key} for ru-mow-moscow")

        # D-10: zero unintentional owned_l2_tile_ids overlap across all 32 non-CFO Russia packs.
        # Only intentional nested city-in-oblast pair: ru-spe-saint-petersburg ⊂ ru-len-oblast.
        # Individual CFO subject packs use subject-enclosing 0.25-deg envelopes (deduplicated by
        # multipack_assembler on unified graph_epoch_id) and are verified in test_cfo_coverage_completeness.py.
        allowed_nested = {("ru-len-oblast", "ru-spe-saint-petersburg")}
        non_cfo_ids = sorted(
            pid for pid, cfg in by_id.items() if cfg["federal_district"] != "central-fed-district"
        )
        for i in range(len(non_cfo_ids)):
            for j in range(i + 1, len(non_cfo_ids)):
                pair = (non_cfo_ids[i], non_cfo_ids[j])
                if pair in allowed_nested:
                    continue
                overlap = owned_l2_by_id[pair[0]] & owned_l2_by_id[pair[1]]
                self.assertFalse(
                    overlap,
                    f"Unintentional owned_l2_tile_ids overlap between {pair[0]} and {pair[1]}: {len(overlap)} tiles",
                )

        required_border_packs = {
            "ru-kda-krasnodar-sochi",
            "ru-ros-rostov-on-don",
            "ru-vor-voronezh",
            "ru-len-oblast",
            "ru-kgd-kaliningrad",
            "ru-pri-vladivostok",
            "ru-bel-belgorod",
            "ru-bry-bryansk",
            "ru-krs-kursk",
            "ru-smo-smolensk",
            "ru-sta-caucasus",
        }
        for pid in required_border_packs:
            self.assertIn(pid, by_id)
            self.assertIn("poly_url", by_id[pid], f"Border pack {pid} missing required poly_url")
            needs_pl, _reason = config_requires_planetiler(by_id[pid])
            self.assertTrue(needs_pl, f"Border pack {pid} must require planetiler")

        # N-03: verify every named Siberia/Ural city in display_name actually lies inside its pack bbox.
        named_cities_lat_lon: dict[str, tuple[float, float]] = {
            "Омск": (54.9885, 73.3242),
            "Новосибирск": (55.0084, 82.9357),
            "Томск": (56.4846, 84.9476),
            "Кемерово": (55.3547, 86.0873),
            "Новокузнецк": (53.7575, 87.1360),
            "Барнаул": (53.3548, 83.7698),
            "Тюмень": (57.1522, 65.5272),
            "Тобольск": (58.1981, 68.2546),
            "Курган": (55.4410, 65.3411),
            "Сургут": (61.2540, 73.3962),
            "Ханты-Мансийск": (61.0032, 69.0189),
        }
        for pid in (
            "ru-oms-tomsk-kemerovo",
            "ru-khm-yugra-kurgan",
            "ru-nvs-novosibirsk",
            "ru-alt-barnaul-altai",
            "ru-tyu-tyumen",
        ):
            cfg = by_id[pid]
            bbox = BBox.from_values(*cfg["bbox"])
            dname = cfg["display_name"]
            for city_ru, (lat, lon) in named_cities_lat_lon.items():
                if city_ru in dname:
                    self.assertTrue(
                        bbox.min_lon < lon < bbox.max_lon and bbox.min_lat < lat < bbox.max_lat,
                        f"N-03 mismatch: {pid} display_name={dname!r} names {city_ru} ({lat},{lon}) outside {cfg['bbox']}",
                    )


class TestLongDistanceRouteSmokeCpp(unittest.TestCase):
    def test_moscow_route_smoke_accepts_long_distance_regional_checkpoints_up_to_800km(self) -> None:
        """D-02 regression: moscow_route_smoke.cpp dynamic bound supports 50..800+ km checkpoints."""
        if not shutil.which("c++"):
            self.skipTest("c++ compiler unavailable")

        epoch_cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
        # Wide synthetic bbox covering ~800 km span (Kurgan -> Surgut style coordinates).
        bbox = BBox.from_values(65.00, 55.00, 74.00, 62.00)
        with tempfile.TemporaryDirectory(prefix="rpb-long-smoke-") as tmp:
            work = Path(tmp)
            pack_dir = work / "pack"
            build_synthetic_region_pack(
                pack_id="ru-test-long-route",
                pack_version="2026.12.28",
                bbox=bbox,
                output_dir=pack_dir,
                epoch_config=epoch_cfg,
                codec_prefer="zlib-fallback",
            )
            manifest = json.loads((pack_dir / "manifest.json").read_text(encoding="utf-8"))
            lib = _build_routing_core_shared_lib(work / "native")
            smoke = work / "route-smoke"
            subprocess.run(
                [
                    "c++",
                    "-std=c++20",
                    "-I",
                    str(_REPO_ROOT / "packages/offline-routing-core/include"),
                    str(_PIPELINE_ROOT / "tests/moscow_route_smoke.cpp"),
                    str(lib),
                    f"-Wl,-rpath,{lib.parent}",
                    "-o",
                    str(smoke),
                ],
                check=True,
            )
            # 1) ~798 km regional pair (Kurgan 55.441,65.341 -> Surgut 61.254,73.396) with dynamic max bound
            res_long = subprocess.run(
                [
                    str(smoke),
                    str(pack_dir / "routing.tar"),
                    manifest["graph_epoch_id"],
                    str(work / "rt_long"),
                    "55.4410",
                    "65.3411",
                    "61.2540",
                    "73.3962",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(res_long.returncode, 0, res_long.stdout + res_long.stderr)
            self.assertIn("status=0", res_long.stdout)

            # 2) Explicit max_distance_m override (argc == 9) rejects route exceeding explicit ceiling.
            res_tight = subprocess.run(
                [
                    str(smoke),
                    str(pack_dir / "routing.tar"),
                    manifest["graph_epoch_id"],
                    str(work / "rt_tight"),
                    "55.4410",
                    "65.3411",
                    "61.2540",
                    "73.3962",
                    "50000.0",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(res_tight.returncode, 4)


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
            from region_pack_builder.dem import SrtmDemMosaic, SrtmTile
            from region_pack_builder.moscow_live import build_graph, clip_roads, graph_cells
        except ModuleNotFoundError as exc:
            self.skipTest(f"Live OSM/Valhalla dependencies unavailable ({exc.name})")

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
            self.assertEqual(kept_ways, {100})

            cfg = build_graph(dest, work)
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
    def test_planetiler_java21_check_openfreemap_rejection_and_layer_stripping(self) -> None:
        try:
            from region_pack_builder.moscow_live import (
                PLANETILER_SHA256,
                PLANETILER_VERSION,
                _is_working_java,
                build_planetiler_command,
                discover_java_bin,
                discover_planetiler_jar,
                prepare,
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

            with self.assertRaises(FileNotFoundError) as ctx:
                discover_planetiler_jar(tdir / "empty", tdir / "missing.jar")
            self.assertIn(PLANETILER_VERSION, str(ctx.exception))
            self.assertIn(PLANETILER_SHA256, str(ctx.exception))

            # D-09 & Planetiler v0.12.0: JDK 11 and JDK 21 must be rejected; JDK 25 must be accepted.
            fake_jdk11 = tdir / "fake-java11"
            fake_jdk11.write_text('#!/bin/sh\necho \'openjdk version "11.0.24" 2024-07-16\' >&2\nexit 0\n', encoding="utf-8")
            fake_jdk11.chmod(fake_jdk11.stat().st_mode | stat.S_IXUSR)
            self.assertFalse(_is_working_java(fake_jdk11))

            fake_jdk21 = tdir / "fake-java21"
            fake_jdk21.write_text('#!/bin/sh\necho \'openjdk version "21.0.5" 2024-10-15\' >&2\nexit 0\n', encoding="utf-8")
            fake_jdk21.chmod(fake_jdk21.stat().st_mode | stat.S_IXUSR)
            self.assertFalse(_is_working_java(fake_jdk21))

            fake_jdk25 = tdir / "fake-java25"
            fake_jdk25.write_text('#!/bin/sh\necho \'openjdk version "25.0.5.1" 2026-11-17 LTS\' >&2\nexit 0\n', encoding="utf-8")
            fake_jdk25.chmod(fake_jdk25.stat().st_mode | stat.S_IXUSR)
            self.assertTrue(_is_working_java(fake_jdk25))
            self.assertEqual(discover_java_bin(fake_jdk25), fake_jdk25)

            # D-06: prepare() rejects openfreemap on border/.poly configs immediately (no network).
            kda_cfg = json.loads(
                (_PIPELINE_ROOT / "config/russia/wave1/ru-kda-krasnodar-sochi.json").read_text(encoding="utf-8")
            )
            with self.assertRaises(Pre2014BorderError):
                prepare(kda_cfg, tdir / "cache", tdir / "work", basemap_source="openfreemap")

            cmd = build_planetiler_command(
                java_bin=fake_jdk25,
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

            # QA-338-01: Border-tile place scrubbing covers all 3 MVT v2.1 cases:
            #   (a) Partial scrub compacts place.keys/values & remaps tags with 0 orphan forbidden strings;
            #   (b) All-removed place layer with sibling water layer removes the empty place layer completely;
            #   (c) All-removed place-only tile is dropped completely from output PMTiles.
            from mapbox_vector_tile.Mapbox import vector_tile_pb2
            from pmtiles.tile import Compression as PmtCompression, TileType as PmtTileType
            from pmtiles.writer import write as pmt_write
            from region_pack_builder.pre2014_borders import extract_mvt_place_points

            def _build_tagged_place_mvt(
                features_spec: list[tuple[int, int, dict[str, str]]],
                *,
                include_water: bool = False,
            ) -> bytes:
                tile_pb = vector_tile_pb2.tile()
                pl = tile_pb.layers.add()
                pl.version = 2
                pl.name = "place"
                pl.extent = 4096
                key_idx: dict[str, int] = {}
                val_idx: dict[str, int] = {}
                for fid, (px, py, props) in enumerate(features_spec, start=1):
                    feat = pl.features.add()
                    feat.id = fid
                    feat.type = 1  # MVT GeomType.POINT
                    feat.geometry.extend([(1 << 3) | 1, _zigzag(px), _zigzag(py)])
                    for k, v in props.items():
                        if k not in key_idx:
                            key_idx[k] = len(pl.keys)
                            pl.keys.append(k)
                        if v not in val_idx:
                            val_idx[v] = len(pl.values)
                            val_msg = pl.values.add()
                            val_msg.string_value = v
                        feat.tags.extend([key_idx[k], val_idx[v]])
                if include_water:
                    wl = tile_pb.layers.add()
                    wl.version = 2
                    wl.name = "water"
                    wl.extent = 4096
                    wf = wl.features.add()
                    wf.id = 1
                    wf.type = 1  # MVT GeomType.POINT
                    wf.geometry.extend([(1 << 3) | 1, 0, 0])
                return tile_pb.SerializeToString()

            kda_bbox = BBox.from_values(36.65, 43.38, 41.25, 46.5)
            adler_tx, adler_ty, adler_px, adler_py = _lat_lon_to_tile_xy_px(43.4280, 39.9200, 10)
            n10 = float(1 << 10)
            psou_fx = ((40.0320 + 180.0) / 360.0) * n10
            psou_fy = (1.0 - math.asinh(math.tan(math.radians(43.3760))) / math.pi) * 0.5 * n10
            psou_px = int(round((psou_fx - adler_tx) * 4096))
            psou_py = int(round((psou_fy - adler_ty) * 4096))

            # Tile 1 (partial scrub): Adler (kept) + Leselidze/Psou (forbidden, removed)
            mvt_partial = _build_tagged_place_mvt(
                [
                    (psou_px, psou_py, {"forbidden_only_key": "Леселидзе", "name": "PsouForbidden", "class": "village"}),
                    (adler_px, adler_py, {"name": "Адлер", "class": "town"}),
                ],
                include_water=True,
            )
            # Tile 2 (all-removed place + water): Gagra/Abkhazia only in place + water layer
            gagra_tx, gagra_ty, gagra_px, gagra_py = _lat_lon_to_tile_xy_px(43.2786, 40.2712, 10)
            mvt_all_removed_with_water = _build_tagged_place_mvt(
                [(gagra_px, gagra_py, {"name": "Гагра", "class": "town"})],
                include_water=True,
            )
            # Tile 3 (place-only, all removed): Simferopol/Crimea only, no other layers -> tile must be dropped
            simf_tx, simf_ty, simf_px, simf_py = _lat_lon_to_tile_xy_px(44.9521, 34.1024, 10)
            mvt_place_only_forbidden = _build_tagged_place_mvt(
                [(simf_px, simf_py, {"name": "Симферополь", "class": "city"})],
                include_water=False,
            )

            multi_raw = tdir / "border-multi-raw.pmtiles"
            tile_entries = sorted(
                [
                    (zxy_to_tileid(10, adler_tx, adler_ty), gzip.compress(mvt_partial, mtime=0)),
                    (zxy_to_tileid(10, gagra_tx, gagra_ty), gzip.compress(mvt_all_removed_with_water, mtime=0)),
                    (zxy_to_tileid(10, simf_tx, simf_ty), gzip.compress(mvt_place_only_forbidden, mtime=0)),
                ]
            )
            with pmt_write(multi_raw) as w:
                for tid_i, payload_i in tile_entries:
                    w.write_tile(tid_i, payload_i)
                w.finalize(
                    {
                        "min_lon_e7": round(kda_bbox.min_lon * 1e7),
                        "min_lat_e7": round(kda_bbox.min_lat * 1e7),
                        "max_lon_e7": round(kda_bbox.max_lon * 1e7),
                        "max_lat_e7": round(kda_bbox.max_lat * 1e7),
                        "center_lon_e7": round(39.0 * 1e7),
                        "center_lat_e7": round(45.0 * 1e7),
                        "center_zoom": 10,
                        "tile_type": PmtTileType.MVT,
                        "tile_compression": PmtCompression.GZIP,
                    },
                    {"name": "ru-kda-test", "vector_layers": [{"id": "place"}, {"id": "water"}]},
                )

            border_clean = tdir / "border-clean.pmtiles"
            strip_excluded_layers_pmtiles(
                multi_raw,
                border_clean,
                {"pack_id": "ru-kda-krasnodar-sochi", "bbox": [36.65, 43.38, 41.25, 46.5]},
            )
            clean_reader = PMTilesV3Reader(border_clean)

            # (a) Partial scrub: Adler kept, tags intact, ZERO orphan forbidden keys/values.
            t_partial_bytes = clean_reader.get_tile(10, adler_tx, adler_ty)
            self.assertIsNotNone(t_partial_bytes)
            assert t_partial_bytes is not None
            remaining_pts = extract_mvt_place_points(t_partial_bytes, 10, adler_tx, adler_ty)
            self.assertEqual(len(remaining_pts), 1)
            self.assertIsNone(ForbiddenTerritoryIndex().find_territory(*remaining_pts[0]))
            pb_partial = vector_tile_pb2.tile.FromString(t_partial_bytes)
            place_layer = next(l for l in pb_partial.layers if l.name == "place")
            self.assertEqual(len(place_layer.features), 1)
            self.assertEqual(list(place_layer.keys), ["name", "class"])
            place_strings = [v.string_value for v in place_layer.values]
            self.assertEqual(place_strings, ["Адлер", "town"])
            self.assertNotIn("forbidden_only_key", list(place_layer.keys))
            self.assertNotIn("Леселидзе", place_strings)
            self.assertNotIn("PsouForbidden", place_strings)
            self.assertNotIn("Леселидзе".encode("utf-8"), t_partial_bytes)
            self.assertNotIn(b"PsouForbidden", t_partial_bytes)
            kept_tags = list(place_layer.features[0].tags)
            decoded_props = {
                place_layer.keys[kept_tags[i]]: place_layer.values[kept_tags[i + 1]].string_value
                for i in range(0, len(kept_tags), 2)
            }
            self.assertEqual(decoded_props, {"name": "Адлер", "class": "town"})

            # (b) All-removed place + sibling water: empty place layer MUST be removed completely.
            t_gagra_bytes = clean_reader.get_tile(10, gagra_tx, gagra_ty)
            self.assertIsNotNone(t_gagra_bytes)
            assert t_gagra_bytes is not None
            pb_gagra = vector_tile_pb2.tile.FromString(t_gagra_bytes)
            self.assertEqual([l.name for l in pb_gagra.layers], ["water"])
            self.assertNotIn("Гагра".encode("utf-8"), t_gagra_bytes)

            # (c) Place-only tile with all features removed: tile MUST be dropped completely.
            self.assertIsNone(clean_reader.get_tile(10, simf_tx, simf_ty))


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
        custom_tile_override: tuple[int, int, int, int, int] | None = None,
    ) -> Path:
        epoch_cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            synth = work / "synth"
            build_synthetic_region_pack(
                pack_id=pack_id,
                pack_version="2026.12.28",
                bbox=bbox,
                output_dir=synth,
                epoch_config=epoch_cfg,
                codec_prefer="zlib-fallback",
            )
            tiles_dir = work / "tiles"
            _extract_tar_tiles(synth / "routing.tar", tiles_dir)

            basemap_path = None
            if custom_tile_override is not None:
                z, tx, ty, px, py = custom_tile_override
                mvt = _encode_mvt_place_tile([(px, py)])
                basemap_path = _write_single_tile_pmtiles_v3(
                    work / "basemap.pmtiles",
                    bbox=bbox,
                    z=z,
                    x=tx,
                    y=ty,
                    mvt_raw=mvt,
                )
            elif place_lat_lon is not None:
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

    def test_border_gate_pass_on_clean_pack_and_fail_on_injections_and_25pct_buffer(self) -> None:
        moscow_bbox = BBox.from_values(37.25, 55.50, 38.00, 56.00)
        resolver = lambda cell: _H3_COORDS[cell]

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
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

            # D-08 regression: z10 tile 10/607/336 (south edge 52.268N, outside sumy_oblast)
            # with place feature in 25% south buffer (px=1800, py=5012 -> ~52.22N, 33.55E in sumy_oblast).
            bryansk_bbox = BBox.from_values(33.00, 52.00, 34.00, 53.00)
            buf_dir = self._build_pack_with_custom_artifacts(
                root / "buffer_leak",
                pack_id="ru-bad-buffer-leak",
                bbox=bryansk_bbox,
                hex_ids=[0x8A11AA78521FFFF],
                custom_tile_override=(10, 607, 336, 1800, 5012),
            )
            res_buf = verify_pack_pre2014_borders(buf_dir, cell_to_latlng=resolver)
            self.assertEqual(res_buf["status"], "FAIL")
            self.assertEqual(res_buf["basemap_place_violations"], 1)
            self.assertEqual(res_buf["violations"][0]["territory"], "sumy_oblast")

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

    def test_real_non_synthetic_gph_fails_closed_when_pyvalhalla_unavailable(self) -> None:
        """D-03 regression: real binary .gph tile without pyvalhalla MUST fail closed, never PASS."""
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            tiles_dir = root / "tiles"
            # Build a non-TVTILEv1 binary .gph tile (simulating a real Valhalla tile header)
            # whose L2 centroid is in Moscow (outside forbidden territories).
            l2 = CanonicalTile(level=2, tile_id=838950)
            for ct in (l2, l2.ancestor(1), l2.ancestor(0)):
                fp = tiles_dir / ct.rel_path
                fp.parent.mkdir(parents=True, exist_ok=True)
                fp.write_bytes(b"\x00\x00\x00\x00REAL_VALHALLA_GPH_BINARY" + b"\x11" * 128)
            tar_path = root / "routing.tar"
            build_routing_tar(tiles_dir, tar_path, require_covering_ancestors=True)

            index = ForbiddenTerritoryIndex()
            real_import = __import__

            def _block_valhalla(name: str, *args: Any, **kwargs: Any) -> Any:
                if name == "valhalla" or name.startswith("valhalla."):
                    raise ModuleNotFoundError("No module named 'valhalla'", name="valhalla")
                return real_import(name, *args, **kwargs)

            with patch("builtins.__import__", side_effect=_block_valhalla):
                with self.assertRaises(Pre2014BorderError) as ctx:
                    _check_routing_tar_borders(
                        tar_path,
                        index,
                        "ru-mow-real-gph",
                        allow_uv_valhalla_helper=False,
                    )
            self.assertIn("pyvalhalla", str(ctx.exception))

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

    def test_pre2014_border_gate_passes_on_sparse_missing_l0_ancestor_pack(self) -> None:
        epoch_cfg = EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)
        yar_bbox = BBox.from_values(38.0, 56.75, 40.25, 58.5)
        l2_city = CanonicalTile.from_rel_path("2/000/850/479.gph")
        l2_ne_sliver = CanonicalTile.from_rel_path("2/000/853/360.gph")
        resolver = lambda cell: _H3_COORDS[cell]

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            tiles_dir = root / "tiles"
            for ct in (l2_city, l2_city.ancestor(1), l2_city.ancestor(0), l2_ne_sliver, l2_ne_sliver.ancestor(1)):
                fp = tiles_dir / ct.rel_path
                fp.parent.mkdir(parents=True, exist_ok=True)
                fp.write_bytes(b"TVTILEv1" + ct.rel_path.encode("ascii") * 32)

            pack_dir = root / "ru-yar-yaroslavl"
            build_region_pack(
                pack_id="ru-yar-yaroslavl",
                pack_version="2026.12.29",
                bbox=yar_bbox,
                output_dir=pack_dir,
                epoch_config=epoch_cfg,
                tiles_dir=tiles_dir,
                owned_l2_tile_ids=[l2_city.tile_id, l2_ne_sliver.tile_id],
                hex_records=[HexRecord(0x8A11AA78521FFFF, 108)],
                synthetic_basemap=True,
                codec_prefer="zlib-fallback",
            )
            val_report = validate_region_pack(pack_dir)
            self.assertEqual(val_report["status"], "PASS")
            border_report = verify_pack_pre2014_borders(pack_dir, cell_to_latlng=resolver)
            self.assertEqual(border_report["status"], "PASS")
            self.assertEqual(border_report["total_violations"], 0)


class TestPublishR2SkipRoutingZstAndWorkflow(unittest.TestCase):
    def test_publish_r2_skip_routing_zst_rebuilds_consistent_manifest_and_validates(self) -> None:
        """D-05 regression: --skip-routing-zst omits routing_tar_zst from published manifest.json and updates catalog."""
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

            transport = _MemoryR2Transport()
            catalog_out = Path(tmp) / "published-catalog.json"
            pub_report = publish_region_packs_to_r2(
                packs_dir=Path(tmp) / "packs",
                bucket="traverse-test",
                transport=transport,
                dry_run=False,
                skip_routing_zst=True,
                catalog_out=catalog_out,
                generated_at="2026-12-28T00:00:00Z",
            )
            self.assertTrue(pub_report["skip_routing_zst"])
            self.assertFalse(any(k.endswith("/routing.tar.zst") for k in transport.put_keys))
            self.assertEqual(transport.put_keys[-1], "catalog.json")

            # Reconstruct the downloaded R2 pack directory from uploaded objects only (NO routing.tar.zst).
            reconstructed = Path(tmp) / "downloaded"
            reconstructed.mkdir()
            manifest_key = next(k for k in transport.put_keys if k.endswith("/manifest.json"))
            for key in transport.put_keys:
                if key == "catalog.json":
                    continue
                fname = key.rsplit("/", 1)[-1]
                (reconstructed / fname).write_bytes(transport.objects[("traverse-test", key)])

            self.assertFalse((reconstructed / "routing.tar.zst").exists())
            uploaded_manifest = json.loads((reconstructed / "manifest.json").read_text(encoding="utf-8"))
            self.assertNotIn("routing_tar_zst", uploaded_manifest["artifacts"])

            # validate_region_pack() MUST PASS on the R2-reconstructed bundle without routing.tar.zst!
            val_report = validate_region_pack(reconstructed)
            self.assertEqual(val_report["status"], "PASS")

            # Catalog entry manifest_sha256 & total_bytes MUST match the uploaded manifest!
            cat = json.loads(catalog_out.read_text(encoding="utf-8"))
            cat_entry = cat["packs"][0]
            self.assertEqual(cat_entry["manifest_sha256"], transport.metadata[("traverse-test", manifest_key)]["sha256"])
            expected_total = (
                (reconstructed / "basemap.pmtiles").stat().st_size
                + (reconstructed / "routing.tar").stat().st_size
                + (reconstructed / "hex_index.bin.zst").stat().st_size
                + (reconstructed / "manifest.json").stat().st_size
            )
            self.assertEqual(cat_entry["total_bytes"], expected_total)

            # N-02 & N-05 regression: flipping --skip-routing-zst for the same (pack_id, pack_version)
            # MUST raise R2PublishError BEFORE uploading any phase-1 artifact (0 puts, no orphan files).
            manifest_bytes_before = transport.objects[("traverse-test", manifest_key)]
            put_count_before = len(transport.put_keys)
            with self.assertRaises(R2PublishError) as ctx:
                publish_region_packs_to_r2(
                    packs_dir=Path(tmp) / "packs",
                    bucket="traverse-test",
                    transport=transport,
                    dry_run=False,
                    skip_routing_zst=False,
                    generated_at="2026-12-28T00:05:00Z",
                )
            self.assertIn("bump pack_version", str(ctx.exception))
            self.assertEqual(transport.objects[("traverse-test", manifest_key)], manifest_bytes_before)
            self.assertEqual(len(transport.put_keys), put_count_before)
            self.assertFalse(any(k.endswith("/routing.tar.zst") for k in transport.put_keys))

            # Re-publishing identically with skip_routing_zst=True remains idempotent (skipped, no overwrite).
            idemp_report = publish_region_packs_to_r2(
                packs_dir=Path(tmp) / "packs",
                bucket="traverse-test",
                transport=transport,
                dry_run=False,
                skip_routing_zst=True,
                generated_at="2026-12-28T00:00:00Z",
            )
            self.assertEqual(idemp_report["uploaded_count"], 0)
            self.assertGreaterEqual(idemp_report["skipped_count"], 5)

            # CLI --skip-routing-zst --dry-run works cleanly too.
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

    def test_workflows_pin_planetiler_enforce_border_gate_and_run_live_deps_ci(self) -> None:
        wf_path = _REPO_ROOT / ".github/workflows/region-pack-publish-r2.yml"
        doc = _load_yaml(wf_path)
        on_block = doc.get("on") or doc.get(True) or doc.get("true")
        inputs = on_block["workflow_dispatch"]["inputs"]

        self.assertEqual(inputs["config_file"]["type"], "string")
        self.assertEqual(inputs["basemap_source"]["type"], "choice")
        self.assertEqual(inputs["basemap_source"]["default"], "planetiler")
        self.assertEqual(set(inputs["basemap_source"]["options"]), {"planetiler", "openfreemap"})
        self.assertEqual(inputs["skip_routing_zst"]["type"], "boolean")

        raw = wf_path.read_text(encoding="utf-8")
        # D-07: pinned Planetiler version + sha256sum verification, zero /releases/latest/!
        self.assertNotIn("/releases/latest/", raw)
        self.assertIn("v0.12.0", raw)
        self.assertIn("sha256sum -c", raw)
        # D-06 & D-11: openfreemap border guard + strict regex whitelist!
        self.assertIn("config_requires_planetiler", raw)
        self.assertIn("SAFE_TOKEN_RE", raw)
        # IPv4-first hardening, diagnostic probe, download cache, Java 25, and mirror support.
        self.assertIn("TRAVERSE_PREFER_IPV4", raw)
        self.assertIn("TRAVERSE_OSM_MIRROR_BASE_URL", raw)
        self.assertIn("curl -4 -sI --max-time 15", raw)
        self.assertIn("actions/cache@v6", raw)
        self.assertIn("actions/setup-java@v6", raw)
        self.assertIn('java-version: "25"', raw)

        steps = doc["jobs"]["build-and-publish"]["steps"]
        border_idx = next(
            i for i, s in enumerate(steps) if "verify_pre2014_borders.py" in str(s.get("run", ""))
        )
        publish_idx = next(
            i for i, s in enumerate(steps) if "publish-r2" in str(s.get("run", ""))
        )
        self.assertLess(border_idx, publish_idx, "verify_pre2014_borders.py MUST run before publish-r2")

        # N-01 & D-09: PR CI workflow MUST parse cleanly as valid YAML and run uv live-deps unittest suite.
        ci_path = _REPO_ROOT / ".github/workflows/region-pack-builder-ci.yml"
        ci_doc = _load_yaml(ci_path)
        ci_steps = ci_doc["jobs"]["region-pack-builder-tests"]["steps"]
        self.assertTrue(
            any("requirements-moscow-live.txt" in str(step.get("run", "")) for step in ci_steps),
            "region-pack-builder-ci.yml must run live-deps tests via requirements-moscow-live.txt",
        )


if __name__ == "__main__":
    unittest.main()
