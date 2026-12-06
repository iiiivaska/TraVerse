#!/usr/bin/env python3
"""Unit tests for multipack_assembler.py (runs locally without Docker)."""
from __future__ import annotations

import hashlib
import tarfile
import tempfile
import unittest
from pathlib import Path

from multipack_assembler import (
    INDEX_BIN_SIZE,
    INDEX_FILE,
    TAR_BLOCK_SIZE,
    CanonicalTile,
    EpochMismatchError,
    assemble_combined_tar,
    build_negative_tar_cases,
    decode_index_bin,
    evaluate_c1_pack_a_only_gate,
    evaluate_c3_sigbus_gate,
    slice_tiles_by_seam,
    tile_for_lat_lon,
    write_pack_tar_from_dir,
)


def _create_fake_tile_dir(root: Path, tiles: dict[CanonicalTile, bytes]) -> Path:
    for ct, data in tiles.items():
        fp = root / ct.rel_path
        fp.parent.mkdir(parents=True, exist_ok=True)
        fp.write_bytes(data)
    return root


class TestMultipackAssembler(unittest.TestCase):
    def test_canonical_tile_roundtrip_and_packed_graph_id(self):
        # Verified directly against real Berlin tiles.tar index.bin from valhalla_build_extract
        cases = [
            ("0/003/198.gph", 0, 3198, 25584),
            ("1/051/313.gph", 1, 51313, 410505),
            ("2/000/820/133.gph", 2, 820133, 6561066),
            ("2/000/821/573.gph", 2, 821573, 6572586),
        ]
        for rel, lvl, tid, expected_packed in cases:
            ct = CanonicalTile.from_rel_path(rel)
            self.assertEqual(ct.level, lvl)
            self.assertEqual(ct.tile_id, tid)
            self.assertEqual(ct.rel_path, rel)
            self.assertEqual(ct.packed_graph_id, expected_packed)
        with self.assertRaises(ValueError):
            CanonicalTile.from_rel_path("0/000/-1.gph")

    def test_tile_bbox_and_ancestors(self):
        # Central Berlin (52.52, 13.405) -> L2 821573, L1 51313, L0 3198
        l2 = tile_for_lat_lon(52.52, 13.405, 2)
        self.assertEqual(l2, CanonicalTile(2, 821573))
        self.assertEqual(l2.ancestor(1), CanonicalTile(1, 51313))
        self.assertEqual(l2.ancestor(0), CanonicalTile(0, 3198))

    def test_slice_dedup_and_unified_index_offsets(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            l0 = CanonicalTile(0, 3198)
            l1 = CanonicalTile(1, 51313)
            l2_s = CanonicalTile(2, 820133)  # lat 52.25..52.50
            l2_n = CanonicalTile(2, 821573)  # lat 52.50..52.75

            payloads = {
                l0: b"L0" * 700,      # 1400 B (not multiple of 512)
                l1: b"L1" * 1024,     # 2048 B (exact multiple of 512)
                l2_s: b"SOUTH" * 333, # 1665 B
                l2_n: b"NORTH" * 444, # 2220 B
            }
            tile_dir = _create_fake_tile_dir(tmp_path / "tiles", payloads)
            pack_a_tiles, pack_b_tiles = slice_tiles_by_seam(
                list(payloads.keys()), axis="lat", seam=52.50, include_covering_ancestors=True
            )
            self.assertEqual(set(pack_a_tiles), {l0, l1, l2_s})
            self.assertEqual(set(pack_b_tiles), {l0, l1, l2_n})

            pack_a_tar = tmp_path / "pack_a.tar"
            pack_b_tar = tmp_path / "pack_b.tar"
            # Give pack_a an old index.bin to verify assembler strips it cleanly
            write_pack_tar_from_dir(tile_dir, pack_a_tiles, pack_a_tar, include_index=True)
            write_pack_tar_from_dir(tile_dir, pack_b_tiles, pack_b_tar, include_index=True)

            out_dir = tmp_path / "mounted"
            meta = assemble_combined_tar([pack_a_tar, pack_b_tar], out_dir, include_index=True)

            self.assertEqual(meta["tile_count"], 4)
            self.assertEqual(meta["dedup_shared_tiles"], 2)  # L0 + L1 deduplicated
            self.assertTrue(meta["aligned_512"])
            self.assertEqual(meta["tar_bytes"] % TAR_BLOCK_SIZE, 0)

            combined = Path(meta["combined_tar"])
            pointer = (out_dir / "active_version").read_text(encoding="utf-8").strip()
            self.assertEqual(pointer, combined.name)

            # Verify every index.bin entry points to exact raw payload bytes inside combined.tar!
            entries = decode_index_bin(combined)
            self.assertEqual(len(entries), 4)
            raw_tar = combined.read_bytes()
            by_packed = {ct.packed_graph_id: data for ct, data in payloads.items()}
            for offset, packed_tid, size in entries:
                self.assertEqual(raw_tar[offset : offset + size], by_packed[packed_tid])

            # Verify tarfile reads exact members with zero duplicate names and no stale index.bin
            with tarfile.open(combined, "r") as tf:
                names = [m.name for m in tf.getmembers()]
            self.assertEqual(names[0], INDEX_FILE)
            self.assertEqual(len(names), 5)  # index.bin + 4 tiles

    def test_epoch_mismatch_rejected_on_shared_ancestor(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            l0 = CanonicalTile(0, 3198)
            l2_s = CanonicalTile(2, 820133)
            l2_n = CanonicalTile(2, 821573)

            dir_a = _create_fake_tile_dir(tmp_path / "a", {l0: b"EPOCH_1", l2_s: b"S"})
            dir_b = _create_fake_tile_dir(tmp_path / "b", {l0: b"EPOCH_2", l2_n: b"N"})
            tar_a = tmp_path / "pack_a.tar"
            tar_b = tmp_path / "pack_b.tar"
            write_pack_tar_from_dir(dir_a, [l0, l2_s], tar_a)
            write_pack_tar_from_dir(dir_b, [l0, l2_n], tar_b)

            with self.assertRaises(EpochMismatchError):
                assemble_combined_tar([tar_a, tar_b], tmp_path / "out", verify_shared_tile_sha256=True)

    def test_negative_tar_cases_generation(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            l2_s = CanonicalTile(2, 820133)
            l2_n = CanonicalTile(2, 821573)
            tile_dir = _create_fake_tile_dir(tmp_path / "tiles", {l2_s: b"S" * 1000, l2_n: b"N" * 1000})
            tar_a = tmp_path / "a.tar"
            tar_b = tmp_path / "b.tar"
            write_pack_tar_from_dir(tile_dir, [l2_s], tar_a, include_index=True)
            write_pack_tar_from_dir(tile_dir, [l2_n], tar_b, include_index=True)

            neg = build_negative_tar_cases(tar_a, tar_b, tmp_path / "neg")
            self.assertNotEqual(neg["unaligned_tail"].stat().st_size % TAR_BLOCK_SIZE, 0)
            self.assertEqual(len(decode_index_bin(neg["naive_cat_with_index"])), 1)
            self.assertTrue(neg["corrupt_header_checksum"].is_file())

    def test_c1_gate_rejects_shared_l0_l1_leakage_and_bad_controls(self):
        base = {
            "georgia_lon44_disjoint_all_levels_pack_a_only": [
                {"name": "west_to_east_with_cutoff500", "status": "error", "error_code": 171},
                {"name": "offroute_past_seam_2_5km_with_cutoff500", "status": "error", "error_code": 171},
                {"name": "both_in_pack_b_with_cutoff500", "status": "error", "error_code": 171},
                {"name": "west_to_east_NO_cutoff_control", "status": "routed", "end_snap_m": 9754.0},
                {"name": "strictly_inside_pack_a_near_seam", "status": "routed"},
            ],
            "berlin_lat52_50_shared_l0_l1_pack_a_only_leakage_audit": [
                {"name": "mitte", "status": "error", "error_code": 171},
                {"name": "pankow", "status": "error", "error_code": 171},
            ],
            "georgia_lon45_shared_l0_only_pack_a_only_leakage_audit": [
                {"name": "rustavi", "status": "error", "error_code": 171},
                {"name": "sartichala", "status": "error", "error_code": 171},
            ],
        }
        self.assertTrue(evaluate_c1_pack_a_only_gate(base))

        # Regression: Berlin L0/L1 snap leak MUST fail the gate
        leaked_berlin = {
            **base,
            "berlin_lat52_50_shared_l0_l1_pack_a_only_leakage_audit": [
                {"name": "mitte", "status": "leaked_via_shared_l0_l1", "length_km": 4.3},
                {"name": "pankow", "status": "error", "error_code": 171},
            ],
        }
        self.assertFalse(evaluate_c1_pack_a_only_gate(leaked_berlin))

        # Regression: Georgia lon=45 L0 snap leak MUST fail the gate
        leaked_g45 = {
            **base,
            "georgia_lon45_shared_l0_only_pack_a_only_leakage_audit": [
                {"name": "rustavi", "status": "leaked_via_shared_l0", "length_km": 29.9},
            ],
        }
        self.assertFalse(evaluate_c1_pack_a_only_gate(leaked_g45))

        # Regression: both_in_pack_b routing unexpectedly MUST fail the gate
        bad_g44 = {
            **base,
            "georgia_lon44_disjoint_all_levels_pack_a_only": [
                {"name": "west_to_east_with_cutoff500", "status": "error", "error_code": 171},
                {"name": "offroute_past_seam_2_5km_with_cutoff500", "status": "error", "error_code": 171},
                {"name": "both_in_pack_b_with_cutoff500", "status": "routed"},
                {"name": "strictly_inside_pack_a_near_seam", "status": "routed"},
            ],
        }
        self.assertFalse(evaluate_c1_pack_a_only_gate(bad_g44))

        # Regression: broken positive intra-pack control MUST fail the gate
        broken_ctrl = {
            **base,
            "georgia_lon44_disjoint_all_levels_pack_a_only": [
                {"name": "west_to_east_with_cutoff500", "status": "error", "error_code": 171},
                {"name": "offroute_past_seam_2_5km_with_cutoff500", "status": "error", "error_code": 171},
                {"name": "both_in_pack_b_with_cutoff500", "status": "error", "error_code": 171},
                {"name": "strictly_inside_pack_a_near_seam", "status": "error", "error_code": 171},
            ],
        }
        self.assertFalse(evaluate_c1_pack_a_only_gate(broken_ctrl))

    def test_c3_gate_requires_pinned_v1_isolation_171(self):
        base = {
            "in_place_truncate_negative": {"exit_code": -7, "signal_name": "SIGBUS", "sigbus_reproduced": True},
            "versioned_atomic_swap_positive": {
                "v1_unlinked_while_pinned": True,
                "same_process_dual_actor_isolated": True,
                "pinned_v1_routes_ok": "10/10",
                "new_v2_cross_border_routes_ok": "10/10",
                "v1_cross_border_still_rejected_code": 171,
                "sigbus_count": 0,
            },
        }
        self.assertTrue(evaluate_c3_sigbus_gate(base))

        # Regression: if pinned Actor v1 stops rejecting Pack B with 171, C3 gate MUST fail
        leaked_v1 = {
            **base,
            "versioned_atomic_swap_positive": {
                **base["versioned_atomic_swap_positive"],
                "v1_cross_border_still_rejected_code": None,
            },
        }
        self.assertFalse(evaluate_c3_sigbus_gate(leaked_v1))

        # Regression: if dual-actor isolation flag is False, C3 gate MUST fail
        not_isolated = {
            **base,
            "versioned_atomic_swap_positive": {
                **base["versioned_atomic_swap_positive"],
                "same_process_dual_actor_isolated": False,
            },
        }
        self.assertFalse(evaluate_c3_sigbus_gate(not_isolated))


if __name__ == "__main__":
    unittest.main()
