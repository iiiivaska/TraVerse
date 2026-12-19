from __future__ import annotations

import json
import subprocess
import sys
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
PIPELINE_ROOT = REPO_ROOT / "pipelines/region-pack-builder"
if str(PIPELINE_ROOT) not in sys.path:
    sys.path.insert(0, str(PIPELINE_ROOT))

from region_pack_builder.overview_basemap import (
    MAX_OVERVIEW_PMTILES_BYTES,
    OVERVIEW_TOTAL_TILES,
    verify_world_overview_pmtiles,
)

ASSET_PATH = REPO_ROOT / "assets/basemap/world-overview-z0-z6.pmtiles"
MANIFEST_PATH = REPO_ROOT / "assets/basemap/world-overview-z0-z6.manifest.json"
NOTICE_PATH = REPO_ROOT / "assets/basemap/NOTICE.md"
BUILDER_SCRIPT = REPO_ROOT / "scripts/build-world-overview-pmtiles.py"


class TestBundledWorldOverviewPMTilesAsset(unittest.TestCase):
    def test_bundled_world_overview_asset_exists_valid_and_within_2_5_mib_ceiling(self) -> None:
        self.assertTrue(ASSET_PATH.is_file(), f"Missing bundled overview asset: {ASSET_PATH}")
        result = verify_world_overview_pmtiles(ASSET_PATH, max_bytes=MAX_OVERVIEW_PMTILES_BYTES)

        self.assertEqual(result.min_zoom, 0)
        self.assertEqual(result.max_zoom, 6)
        self.assertEqual(result.num_addressed_tiles, OVERVIEW_TOTAL_TILES)
        self.assertGreater(result.num_tile_contents, 100, "Expected real global multi-tile map content")
        self.assertGreater(result.size_bytes, 100_000, "Expected real global vector basemap, not an empty stub")
        self.assertLessEqual(
            result.size_bytes,
            MAX_OVERVIEW_PMTILES_BYTES,
            f"world-overview-z0-z6.pmtiles ({result.size_bytes} B) exceeds 2.5 MiB ceiling ({MAX_OVERVIEW_PMTILES_BYTES} B)",
        )
        self.assertIn("© OpenStreetMap contributors", result.attribution)

        # Spot-check real tiles across continents
        self.assertGreater(sum(result.sample_tile_layers["0/0/0"].values()), 0)
        self.assertGreater(sum(result.sample_tile_layers["6/38/20"].values()), 0)  # Moscow
        self.assertGreater(sum(result.sample_tile_layers["6/37/18"].values()), 0)  # Saint Petersburg
        self.assertGreater(sum(result.sample_tile_layers["6/18/24"].values()), 0)  # New York
        self.assertGreater(sum(result.sample_tile_layers["6/56/25"].values()), 0)  # Tokyo

    def test_cli_verify_mode_passes_on_bundled_asset(self) -> None:
        proc = subprocess.run(
            [sys.executable, str(BUILDER_SCRIPT), "--verify", "--output", str(ASSET_PATH)],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("PASS", proc.stdout)

    def test_manifest_and_license_notice_match_bundled_asset(self) -> None:
        self.assertTrue(MANIFEST_PATH.is_file(), f"Missing asset manifest: {MANIFEST_PATH}")
        self.assertTrue(NOTICE_PATH.is_file(), f"Missing attribution/license notice: {NOTICE_PATH}")

        result = verify_world_overview_pmtiles(ASSET_PATH, max_bytes=MAX_OVERVIEW_PMTILES_BYTES)
        manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
        self.assertEqual(manifest["asset"], "world-overview-z0-z6.pmtiles")
        self.assertEqual(manifest["size_bytes"], result.size_bytes)
        self.assertEqual(manifest["sha256"], result.sha256)
        self.assertEqual(manifest["max_bytes"], MAX_OVERVIEW_PMTILES_BYTES)
        self.assertEqual(manifest["min_zoom"], 0)
        self.assertEqual(manifest["max_zoom"], 6)
        self.assertEqual(manifest["num_addressed_tiles"], OVERVIEW_TOTAL_TILES)
        self.assertIn("© OpenStreetMap contributors", manifest["attribution"])

        notice_text = NOTICE_PATH.read_text(encoding="utf-8")
        self.assertIn("OpenStreetMap", notice_text)
        self.assertIn("ODbL", notice_text)
        self.assertIn("OpenMapTiles", notice_text)
        self.assertIn("OpenFreeMap", notice_text)


if __name__ == "__main__":
    unittest.main()
