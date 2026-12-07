from __future__ import annotations

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

_PIPELINE_ROOT = Path(__file__).resolve().parents[1]
if str(_PIPELINE_ROOT) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_ROOT))

CLI_SCRIPT = _PIPELINE_ROOT / "cli.py"
DEFAULT_GRAPH_LUA = _PIPELINE_ROOT / "config" / "graph.lua"
DEFAULT_EPOCH_CONFIG = _PIPELINE_ROOT / "config" / "epoch_config.example.json"


def _run_cli(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        [sys.executable, str(CLI_SCRIPT), *args],
        capture_output=True,
        text=True,
        check=False,
    )


class TestRegionPackBuilderCLI(unittest.TestCase):
    def test_cli_end_to_end_build_validate_and_verify_epoch(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            pack_a = Path(tmp) / "pack_a"
            pack_b = Path(tmp) / "pack_b"
            pack_b_bad = Path(tmp) / "pack_b_bad"

            r_a = _run_cli(
                "build",
                "--synthetic-fixture",
                "--pack-id", "eu-de-berlin-south",
                "--pack-version", "2026.12.01",
                "--bbox", "13.0,52.25,13.75,52.5",
                "--seam-side", "south",
                "--epoch-config", str(DEFAULT_EPOCH_CONFIG),
                "--graph-lua", str(DEFAULT_GRAPH_LUA),
                "--output-dir", str(pack_a),
            )
            self.assertEqual(r_a.returncode, 0, r_a.stderr)

            r_b = _run_cli(
                "build",
                "--synthetic-fixture",
                "--pack-id", "eu-de-berlin-north",
                "--pack-version", "2026.12.01",
                "--bbox", "13.0,52.5,13.75,52.75",
                "--seam-side", "north",
                "--epoch-config", str(DEFAULT_EPOCH_CONFIG),
                "--graph-lua", str(DEFAULT_GRAPH_LUA),
                "--output-dir", str(pack_b),
            )
            self.assertEqual(r_b.returncode, 0, r_b.stderr)

            r_val_a = _run_cli("validate", "--pack-dir", str(pack_a))
            self.assertEqual(r_val_a.returncode, 0, r_val_a.stderr)
            self.assertEqual(json.loads(r_val_a.stdout)["status"], "PASS")

            r_val_b = _run_cli("validate", "--pack-dir", str(pack_b))
            self.assertEqual(r_val_b.returncode, 0, r_val_b.stderr)

            r_ve_ok = _run_cli("verify-epoch", "--pack-dirs", str(pack_a), str(pack_b))
            self.assertEqual(r_ve_ok.returncode, 0, r_ve_ok.stderr)
            ve_payload = json.loads(r_ve_ok.stdout)
            self.assertEqual(ve_payload["status"], "PASS")

            r_b_bad = _run_cli(
                "build",
                "--synthetic-fixture",
                "--pack-id", "eu-de-berlin-north",
                "--pack-version", "2026.12.01",
                "--bbox", "13.0,52.5,13.75,52.75",
                "--seam-side", "north",
                "--mutate-shared-l1-byte",
                "--epoch-config", str(DEFAULT_EPOCH_CONFIG),
                "--graph-lua", str(DEFAULT_GRAPH_LUA),
                "--output-dir", str(pack_b_bad),
            )
            self.assertEqual(r_b_bad.returncode, 0, r_b_bad.stderr)

            r_ve_fail = _run_cli("verify-epoch", "--pack-dirs", str(pack_a), str(pack_b_bad))
            self.assertNotEqual(r_ve_fail.returncode, 0)
            self.assertIn("1/051/313.gph", r_ve_fail.stderr)

    def test_cli_valhalla_config_and_invalid_bbox_rejection(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cfg_out = Path(tmp) / "valhalla.json"
            r_cfg = _run_cli(
                "valhalla-config",
                "--tile-dir", "/data/tiles",
                "--tile-extract", "/data/tiles.tar",
                "--output", str(cfg_out),
            )
            self.assertEqual(r_cfg.returncode, 0, r_cfg.stderr)
            parsed = json.loads(cfg_out.read_text(encoding="utf-8"))
            self.assertTrue(parsed["mjolnir"]["include_bicycle"])
            self.assertFalse(parsed["mjolnir"]["include_driving"])

            r_bad_bbox = _run_cli(
                "build",
                "--synthetic-fixture",
                "--pack-id", "bad-bbox",
                "--pack-version", "2026.12.01",
                "--bbox", "13.0,52.75,13.75,52.25",
                "--output-dir", str(Path(tmp) / "bad_out"),
            )
            self.assertNotEqual(r_bad_bbox.returncode, 0)
            self.assertIn("bbox", r_bad_bbox.stderr.lower())

    def test_cli_build_from_explicit_tiles_basemap_and_hex_json(self) -> None:
        from region_pack_builder.basemap import write_synthetic_pmtiles_v3
        from region_pack_builder.epoch import BBox
        from region_pack_builder.hex_index import make_synthetic_h3_res10_index
        from region_pack_builder.routing_tar import tile_for_lat_lon

        bbox = BBox.from_values(13.25, 52.25, 13.5, 52.5)
        l2 = tile_for_lat_lon(52.35, 13.35, 2)
        l1 = l2.ancestor(1)
        l0 = l2.ancestor(0)

        with tempfile.TemporaryDirectory() as tmp:
            tiles_dir = Path(tmp) / "tiles"
            for ct, data in ((l0, b"L0-DATA"), (l1, b"L1-DATA"), (l2, b"L2-DATA")):
                fp = tiles_dir / ct.rel_path
                fp.parent.mkdir(parents=True, exist_ok=True)
                fp.write_bytes(data * 32)

            bm_src = Path(tmp) / "input.pmtiles"
            write_synthetic_pmtiles_v3(bm_src, bbox, pack_id="eu-de-berlin-real")

            hex_json = Path(tmp) / "hexes.json"
            hex_json.write_text(
                json.dumps(
                    {
                        "hexes": [
                            {"h3_index": hex(make_synthetic_h3_res10_index(15, 1))[2:], "elevation_m": 42},
                            {"h3_index": hex(make_synthetic_h3_res10_index(15, 2))[2:], "elevation_m": 58},
                        ]
                    }
                ),
                encoding="utf-8",
            )

            out_dir = Path(tmp) / "pack_real"
            vcfg_out = Path(tmp) / "valhalla_out.json"
            res = _run_cli(
                "build",
                "--pack-id", "eu-de-berlin-real",
                "--pack-version", "2026.12.01",
                "--bbox", bbox.as_csv(),
                "--tiles-dir", str(tiles_dir),
                "--basemap-pmtiles", str(bm_src),
                "--hex-input-json", str(hex_json),
                "--valhalla-config-out", str(vcfg_out),
                "--output-dir", str(out_dir),
            )
            self.assertEqual(res.returncode, 0, res.stderr)
            self.assertTrue(vcfg_out.is_file())

            r_val = _run_cli("validate", "--pack-dir", str(out_dir))
            self.assertEqual(r_val.returncode, 0, r_val.stderr)
            self.assertEqual(json.loads(r_val.stdout)["status"], "PASS")

            out_explicit = Path(tmp) / "pack_explicit_l2"
            res_exp = _run_cli(
                "build",
                "--pack-id", "eu-de-berlin-explicit",
                "--pack-version", "2026.12.01",
                "--bbox", bbox.as_csv(),
                "--tiles-dir", str(tiles_dir),
                "--owned-l2-tiles", str(l2.tile_id),
                "--basemap-pmtiles", str(bm_src),
                "--hex-input-json", str(hex_json),
                "--output-dir", str(out_explicit),
            )
            self.assertEqual(res_exp.returncode, 0, res_exp.stderr)
            self.assertEqual(_run_cli("validate", "--pack-dir", str(out_explicit)).returncode, 0)



if __name__ == "__main__":
    unittest.main()
