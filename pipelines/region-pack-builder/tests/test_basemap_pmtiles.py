from __future__ import annotations

import struct
import sys
import tempfile
import unittest
from pathlib import Path

_PIPELINE_ROOT = str(Path(__file__).resolve().parents[1])
if _PIPELINE_ROOT not in sys.path:
    sys.path.insert(0, _PIPELINE_ROOT)

from region_pack_builder.basemap import (
    PMTILES_HEADER_SIZE,
    PMTilesError,
    build_pmtiles_extract_command,
    extract_basemap_pmtiles,
    validate_pmtiles_v3,
    write_synthetic_pmtiles_v3,
)
from region_pack_builder.epoch import BBox


class TestBasemapPMTiles(unittest.TestCase):
    def test_synthetic_pmtiles_v3_is_deterministic_and_passes_validation(self) -> None:
        bbox = BBox.from_values(13.0, 52.25, 13.75, 52.5)
        with tempfile.TemporaryDirectory() as tmp:
            p1 = Path(tmp) / "a.pmtiles"
            p2 = Path(tmp) / "b.pmtiles"
            info1 = write_synthetic_pmtiles_v3(p1, bbox, pack_id="eu-de-berlin-south", min_zoom=7, max_zoom=14)
            info2 = write_synthetic_pmtiles_v3(p2, bbox, pack_id="eu-de-berlin-south", min_zoom=7, max_zoom=14)

            self.assertEqual(p1.read_bytes(), p2.read_bytes())
            self.assertEqual(info1.sha256, info2.sha256)
            self.assertEqual(info1.spec_version, 3)
            self.assertEqual(info1.min_zoom, 7)
            self.assertEqual(info1.max_zoom, 14)

            validated = validate_pmtiles_v3(p1, expected_bbox=bbox)
            self.assertEqual(validated.sha256, info1.sha256)
            self.assertEqual(validated.size_bytes, p1.stat().st_size)
            self.assertGreaterEqual(validated.size_bytes, PMTILES_HEADER_SIZE)

    def test_validator_rejects_truncated_wrong_version_bad_magic_and_out_of_bounds_sections(self) -> None:
        bbox = BBox.from_values(13.0, 52.25, 13.75, 52.5)
        with tempfile.TemporaryDirectory() as tmp:
            good = Path(tmp) / "good.pmtiles"
            write_synthetic_pmtiles_v3(good, bbox, pack_id="eu-de-berlin-south")
            good_bytes = good.read_bytes()

            truncated = Path(tmp) / "truncated.pmtiles"
            truncated.write_bytes(good_bytes[:80])
            with self.assertRaises(PMTilesError):
                validate_pmtiles_v3(truncated)

            wrong_magic = Path(tmp) / "wrong_magic.pmtiles"
            wrong_magic.write_bytes(b"BADMAGI" + good_bytes[7:])
            with self.assertRaises(PMTilesError):
                validate_pmtiles_v3(wrong_magic)

            wrong_ver = Path(tmp) / "wrong_ver.pmtiles"
            wrong_ver.write_bytes(good_bytes[:7] + b"\x02" + good_bytes[8:])
            with self.assertRaises(PMTilesError):
                validate_pmtiles_v3(wrong_ver)

            truncated_body = Path(tmp) / "truncated_body.pmtiles"
            truncated_body.write_bytes(good_bytes[:-5])
            with self.assertRaises(PMTilesError):
                validate_pmtiles_v3(truncated_body)

            bad_zoom = Path(tmp) / "bad_zoom.pmtiles"
            mut_zoom = bytearray(good_bytes)
            mut_zoom[100] = 15
            mut_zoom[101] = 10
            bad_zoom.write_bytes(bytes(mut_zoom))
            with self.assertRaises(PMTilesError):
                validate_pmtiles_v3(bad_zoom)

            bad_bbox = Path(tmp) / "bad_bbox.pmtiles"
            mut_bbox = bytearray(good_bytes)
            struct.pack_into("<4i", mut_bbox, 102, 140000000, 525000000, 130000000, 522500000)
            bad_bbox.write_bytes(bytes(mut_bbox))
            with self.assertRaises(PMTilesError):
                validate_pmtiles_v3(bad_bbox)

            disjoint_bbox = BBox.from_values(44.0, 41.5, 45.0, 42.0)
            with self.assertRaises(PMTilesError):
                validate_pmtiles_v3(good, expected_bbox=disjoint_bbox)

    def test_extract_command_and_dry_run_mode(self) -> None:
        bbox = BBox.from_values(13.0, 52.25, 13.75, 52.5)
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "planet.pmtiles"
            out = Path(tmp) / "basemap.pmtiles"
            cmd = build_pmtiles_extract_command(src, out, bbox, max_zoom=14)
            self.assertEqual(cmd[0], "pmtiles")
            self.assertEqual(cmd[1], "extract")
            self.assertIn("--bbox=13.0,52.25,13.75,52.5", cmd)
            self.assertIn("--maxzoom=14", cmd)

            plan = extract_basemap_pmtiles(src, out, bbox, dry_run=True, max_zoom=14)
            self.assertEqual(plan["dry_run"], True)
            self.assertEqual(plan["command"], cmd)
            self.assertFalse(out.exists())


if __name__ == "__main__":
    unittest.main()
