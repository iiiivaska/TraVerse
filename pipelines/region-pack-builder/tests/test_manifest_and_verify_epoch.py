from __future__ import annotations

import sys
import tempfile
import unittest
from pathlib import Path

_PIPELINE_ROOT = str(Path(__file__).resolve().parents[1])
if _PIPELINE_ROOT not in sys.path:
    sys.path.insert(0, _PIPELINE_ROOT)

from region_pack_builder.epoch import BBox, DEFAULT_EPOCH_CONFIG_PATH, DEFAULT_GRAPH_LUA_PATH, EpochConfig
from region_pack_builder.manifest import ManifestError, validate_region_pack, verify_epoch_packs
from region_pack_builder.pipeline import build_synthetic_region_pack


class TestManifestAndVerifyEpoch(unittest.TestCase):
    def _epoch_config(self) -> EpochConfig:
        return EpochConfig.from_json_file(DEFAULT_EPOCH_CONFIG_PATH)

    def test_two_runs_produce_bit_for_bit_identical_pack_artifacts(self) -> None:
        cfg = self._epoch_config()
        bbox = BBox.from_values(13.0, 52.25, 13.75, 52.5)
        with tempfile.TemporaryDirectory() as tmp:
            out_a = Path(tmp) / "run_a"
            out_b = Path(tmp) / "run_b"
            build_synthetic_region_pack(
                pack_id="eu-de-berlin-south",
                pack_version="2026.12.01",
                bbox=bbox,
                output_dir=out_a,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="south",
            )
            build_synthetic_region_pack(
                pack_id="eu-de-berlin-south",
                pack_version="2026.12.01",
                bbox=bbox,
                output_dir=out_b,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="south",
            )

            for fname in ("routing.tar", "routing.tar.zst", "basemap.pmtiles", "hex_index.bin.zst", "manifest.json"):
                self.assertEqual((out_a / fname).read_bytes(), (out_b / fname).read_bytes(), fname)

            report = validate_region_pack(out_a)
            self.assertEqual(report["status"], "PASS")
            self.assertEqual(report["pack_id"], "eu-de-berlin-south")

    def test_verify_epoch_passes_on_matching_border_packs_and_fails_on_lua_or_l1_drift(self) -> None:
        cfg = self._epoch_config()
        bbox_south = BBox.from_values(13.0, 52.25, 13.75, 52.5)
        bbox_north = BBox.from_values(13.0, 52.5, 13.75, 52.75)

        with tempfile.TemporaryDirectory() as tmp:
            pack_a = Path(tmp) / "pack_a"
            pack_b = Path(tmp) / "pack_b"
            build_synthetic_region_pack(
                pack_id="eu-de-berlin-south",
                pack_version="2026.12.01",
                bbox=bbox_south,
                output_dir=pack_a,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="south",
            )
            build_synthetic_region_pack(
                pack_id="eu-de-berlin-north",
                pack_version="2026.12.01",
                bbox=bbox_north,
                output_dir=pack_b,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="north",
            )

            ok = verify_epoch_packs([pack_a, pack_b])
            self.assertEqual(ok["status"], "PASS")
            self.assertGreaterEqual(ok["shared_ancestor_count"], 2)

            lua_alt = Path(tmp) / "graph_alt.lua"
            lua_alt.write_text(DEFAULT_GRAPH_LUA_PATH.read_text(encoding="utf-8") + "\n-- mutated\n", encoding="utf-8")
            pack_b_lua = Path(tmp) / "pack_b_lua"
            build_synthetic_region_pack(
                pack_id="eu-de-berlin-north",
                pack_version="2026.12.01",
                bbox=bbox_north,
                output_dir=pack_b_lua,
                epoch_config=cfg,
                graph_lua_path=lua_alt,
                seam_side="north",
            )
            with self.assertRaises(ManifestError) as ctx_lua:
                verify_epoch_packs([pack_a, pack_b_lua])
            self.assertIn("graph_epoch_id", str(ctx_lua.exception))

            pack_b_tampered = Path(tmp) / "pack_b_tampered"
            build_synthetic_region_pack(
                pack_id="eu-de-berlin-north",
                pack_version="2026.12.01",
                bbox=bbox_north,
                output_dir=pack_b_tampered,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="north",
                mutate_shared_l1_byte=True,
            )
            with self.assertRaises(ManifestError) as ctx_l1:
                verify_epoch_packs([pack_a, pack_b_tampered])
            self.assertIn("1/051/313.gph", str(ctx_l1.exception))

    def test_verify_epoch_rejects_overlapping_owned_l2_tiles(self) -> None:
        cfg = self._epoch_config()
        bbox = BBox.from_values(13.0, 52.25, 13.75, 52.5)
        with tempfile.TemporaryDirectory() as tmp:
            p1 = Path(tmp) / "p1"
            p2 = Path(tmp) / "p2"
            build_synthetic_region_pack(
                pack_id="eu-de-berlin-dup-1",
                pack_version="2026.12.01",
                bbox=bbox,
                output_dir=p1,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="south",
            )
            build_synthetic_region_pack(
                pack_id="eu-de-berlin-dup-2",
                pack_version="2026.12.01",
                bbox=bbox,
                output_dir=p2,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="south",
            )
            with self.assertRaises(ManifestError) as ctx:
                verify_epoch_packs([p1, p2])
            self.assertIn("owned_l2_tile_ids", str(ctx.exception))

    def test_validate_rejects_corrupt_manifest_and_tampered_artifact(self) -> None:
        cfg = self._epoch_config()
        bbox = BBox.from_values(13.0, 52.25, 13.75, 52.5)
        with tempfile.TemporaryDirectory() as tmp:
            pack = Path(tmp) / "pack"
            build_synthetic_region_pack(
                pack_id="eu-de-berlin-south",
                pack_version="2026.12.01",
                bbox=bbox,
                output_dir=pack,
                epoch_config=cfg,
                graph_lua_path=DEFAULT_GRAPH_LUA_PATH,
                seam_side="south",
            )

            manifest_path = pack / "manifest.json"
            original_manifest = manifest_path.read_text(encoding="utf-8")
            manifest_path.write_text("{invalid json", encoding="utf-8")
            with self.assertRaises(ManifestError):
                validate_region_pack(pack)

            manifest_path.write_text(original_manifest, encoding="utf-8")
            basemap = pack / "basemap.pmtiles"
            bm_bytes = bytearray(basemap.read_bytes())
            bm_bytes[-1] ^= 0x01
            basemap.write_bytes(bytes(bm_bytes))
            with self.assertRaises(ManifestError):
                validate_region_pack(pack)


if __name__ == "__main__":
    unittest.main()
