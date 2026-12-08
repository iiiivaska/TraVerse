from __future__ import annotations

import hashlib
import io
import os
import sys
import tarfile
import tempfile
import unittest
from pathlib import Path

_PIPELINE_ROOT = str(Path(__file__).resolve().parents[1])
if _PIPELINE_ROOT not in sys.path:
    sys.path.insert(0, _PIPELINE_ROOT)

from region_pack_builder.epoch import BBox
from region_pack_builder.routing_tar import (
    CanonicalTile,
    RoutingTarError,
    build_routing_tar,
    build_ustar_header,
    owned_l2_tiles_for_bbox,
    select_tiles_for_bbox,
    tile_for_lat_lon,
    validate_routing_tar,
)


def _create_tile_tree(root: Path, tiles: dict[CanonicalTile, bytes], *, mtime: int | None = None) -> None:
    for ct, payload in tiles.items():
        fp = root / ct.rel_path
        fp.parent.mkdir(parents=True, exist_ok=True)
        fp.write_bytes(payload)
        if mtime is not None:
            os.utime(fp, (mtime, mtime))


class TestCanonicalTileMath(unittest.TestCase):
    def test_berlin_tile_ids_and_ancestors_match_valhalla_hierarchy(self) -> None:
        l2 = tile_for_lat_lon(52.45, 13.4, 2)
        l1 = l2.ancestor(1)
        l0 = l2.ancestor(0)
        self.assertEqual(l2.level, 2)
        self.assertEqual(l1.level, 1)
        self.assertEqual(l0.level, 0)
        self.assertEqual(l0.rel_path, "0/003/198.gph")
        self.assertEqual(l1.rel_path, "1/051/313.gph")
        self.assertEqual(l2.packed_graph_id, (l2.tile_id << 3) | 2)
        self.assertEqual(CanonicalTile.from_rel_path(l2.rel_path), l2)
        self.assertEqual(CanonicalTile.from_rel_path(l1.rel_path), l1)
        self.assertEqual(CanonicalTile.from_rel_path(l0.rel_path), l0)


class TestRoutingTarBuilderAndValidator(unittest.TestCase):
    def _sample_tiles(self) -> dict[CanonicalTile, bytes]:
        l2_a = tile_for_lat_lon(52.35, 13.35, 2)
        l2_b = tile_for_lat_lon(52.35, 13.60, 2)
        l1 = l2_a.ancestor(1)
        l0 = l2_a.ancestor(0)
        return {
            l2_b: b"TILE-L2-B-" + b"\x02" * 600,
            l0: b"TILE-L0-" + b"\x00" * 512,
            l2_a: b"TILE-L2-A-" + b"\x01" * 700,
            l1: b"TILE-L1-" + b"\x03" * 550,
        }

    def test_bit_for_bit_determinism_independent_of_mtime_and_creation_order(self) -> None:
        tiles = self._sample_tiles()
        with tempfile.TemporaryDirectory() as tmp:
            dir_a = Path(tmp) / "src_a"
            dir_b = Path(tmp) / "src_b"
            _create_tile_tree(dir_a, tiles, mtime=1700000000)
            _create_tile_tree(dir_b, dict(reversed(list(tiles.items()))), mtime=1790000000)

            out_a = Path(tmp) / "a.tar"
            out_b = Path(tmp) / "b.tar"
            res_a = build_routing_tar(dir_a, out_a)
            res_b = build_routing_tar(dir_b, out_b)

            bytes_a = out_a.read_bytes()
            bytes_b = out_b.read_bytes()
            self.assertEqual(bytes_a, bytes_b)
            self.assertEqual(res_a.tar_sha256, res_b.tar_sha256)
            self.assertEqual(len(bytes_a) % 512, 0)
            self.assertEqual(res_a.tiles_by_level, {"0": 1, "1": 1, "2": 2})
            self.assertEqual(len(res_a.owned_l2_tile_ids), 2)
            self.assertEqual(len(res_a.ancestor_l0_l1_tile_ids), 2)
            self.assertEqual(
                res_a.ancestor_sha256["1/051/313.gph"],
                hashlib.sha256(tiles[CanonicalTile.from_rel_path("1/051/313.gph")]).hexdigest(),
            )

            validated = validate_routing_tar(out_a)
            self.assertEqual(validated.tar_sha256, res_a.tar_sha256)
            self.assertEqual(validated.ancestor_sha256, res_a.ancestor_sha256)

    def test_builder_rejects_index_bin_and_symlinks_in_source_dir(self) -> None:
        tiles = self._sample_tiles()
        with tempfile.TemporaryDirectory() as tmp:
            src_idx = Path(tmp) / "with_index"
            _create_tile_tree(src_idx, tiles)
            (src_idx / "index.bin").write_bytes(b"\x00" * 16)
            with self.assertRaises(RoutingTarError):
                build_routing_tar(src_idx, Path(tmp) / "out1.tar")

            src_sym = Path(tmp) / "with_symlink"
            _create_tile_tree(src_sym, tiles)
            outside = Path(tmp) / "secret.gph"
            outside.write_bytes(b"outside-data")
            sym_target = src_sym / "2" / "000" / "000" / "001.gph"
            sym_target.parent.mkdir(parents=True, exist_ok=True)
            os.symlink(outside, sym_target)
            with self.assertRaises(RoutingTarError):
                build_routing_tar(src_sym, Path(tmp) / "out2.tar")

    def test_validator_rejects_index_bin_traversal_symlink_bad_checksum_and_unaligned_tar(self) -> None:
        tiles = self._sample_tiles()
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src"
            _create_tile_tree(src, tiles)
            good_tar = Path(tmp) / "good.tar"
            build_routing_tar(src, good_tar)

            bad_index = Path(tmp) / "has_index.tar"
            with open(bad_index, "wb") as f:
                f.write(build_ustar_header("index.bin", 16))
                f.write(b"\x00" * 512)
                f.write(good_tar.read_bytes())
            with self.assertRaises(RoutingTarError):
                validate_routing_tar(bad_index)

            bad_traversal = Path(tmp) / "traversal.tar"
            with open(bad_traversal, "wb") as f:
                f.write(build_ustar_header("../0/003/198.gph", 10))
                f.write(b"1234567890" + b"\x00" * 502)
                f.write(b"\x00" * 1024)
            with self.assertRaises(RoutingTarError):
                validate_routing_tar(bad_traversal)

            bad_abs = Path(tmp) / "abs.tar"
            with open(bad_abs, "wb") as f:
                f.write(build_ustar_header("/0/003/198.gph", 10))
                f.write(b"1234567890" + b"\x00" * 502)
                f.write(b"\x00" * 1024)
            with self.assertRaises(RoutingTarError):
                validate_routing_tar(bad_abs)

            bad_symlink = Path(tmp) / "symlink.tar"
            with tarfile.open(bad_symlink, "w", format=tarfile.USTAR_FORMAT) as tf:
                info = tarfile.TarInfo("0/003/198.gph")
                info.type = tarfile.SYMTYPE
                info.linkname = "/etc/passwd"
                info.mtime = 0
                info.uid = 0
                info.gid = 0
                tf.addfile(info)
            with self.assertRaises(RoutingTarError):
                validate_routing_tar(bad_symlink)

            bad_unaligned = Path(tmp) / "unaligned.tar"
            bad_unaligned.write_bytes(good_tar.read_bytes() + b"X" * 13)
            with self.assertRaises(RoutingTarError):
                validate_routing_tar(bad_unaligned)

            bad_chksum = Path(tmp) / "bad_chksum.tar"
            raw = bytearray(good_tar.read_bytes())
            raw[148:154] = b"999999"
            bad_chksum.write_bytes(bytes(raw))
            with self.assertRaises(RoutingTarError):
                validate_routing_tar(bad_chksum)

            bad_mtime = Path(tmp) / "bad_mtime.tar"
            with tarfile.open(bad_mtime, "w", format=tarfile.USTAR_FORMAT) as tf:
                info = tarfile.TarInfo("0/003/198.gph")
                payload = b"hello-tile"
                info.size = len(payload)
                info.mtime = 12345
                info.uid = 0
                info.gid = 0
                tf.addfile(info, io.BytesIO(payload))
            with self.assertRaises(RoutingTarError):
                validate_routing_tar(bad_mtime)

    def test_validator_rejects_missing_covering_ancestors(self) -> None:
        l2 = tile_for_lat_lon(52.35, 13.35, 2)
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src"
            _create_tile_tree(src, {l2: b"ONLY-L2-PAYLOAD"})
            out = Path(tmp) / "no_ancestors.tar"
            with self.assertRaises(RoutingTarError):
                build_routing_tar(src, out, require_covering_ancestors=True)

    def test_select_tiles_for_bbox_rejects_narrow_subtile_bbox_without_l2_center(self) -> None:
        l2 = tile_for_lat_lon(52.375, 13.125, 2)
        tiles = {
            l2: b"L2-PAYLOAD",
            l2.ancestor(1): b"L1-PAYLOAD",
            l2.ancestor(0): b"L0-PAYLOAD",
        }
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "unified"
            _create_tile_tree(src, tiles)

            narrow_without_center = BBox.from_values(13.0, 52.25, 13.1, 52.5)
            with self.assertRaises(RoutingTarError):
                select_tiles_for_bbox(src, narrow_without_center)

            adjacent_with_center = BBox.from_values(13.1, 52.25, 13.25, 52.5)
            selected = select_tiles_for_bbox(src, adjacent_with_center)
            self.assertIn(l2, selected)

    def test_owned_l2_tiles_for_bbox_enforces_center_ownership_on_adjacent_non_aligned_bboxes(self) -> None:
        # Split along lon=37.60 and lat=55.65 (both non-aligned to 0.25-deg Valhalla tile seams)
        west = (37.20, 55.40, 37.60, 56.10)
        east = (37.60, 55.40, 38.05, 56.10)
        whole = (37.20, 55.40, 38.05, 56.10)

        west_ids = owned_l2_tiles_for_bbox(west)
        east_ids = owned_l2_tiles_for_bbox(east)
        whole_ids = owned_l2_tiles_for_bbox(whole)

        self.assertTrue(west_ids)
        self.assertTrue(east_ids)
        self.assertEqual(set(west_ids) & set(east_ids), set())
        self.assertEqual(sorted(set(west_ids) | set(east_ids)), sorted(whole_ids))

        # Horizontal split along lat=55.65 (non-aligned)
        south = (37.20, 55.40, 38.05, 55.65)
        north = (37.20, 55.65, 38.05, 56.10)
        south_ids = owned_l2_tiles_for_bbox(south)
        north_ids = owned_l2_tiles_for_bbox(north)
        self.assertEqual(set(south_ids) & set(north_ids), set())
        self.assertEqual(sorted(set(south_ids) | set(north_ids)), sorted(whole_ids))

        # Narrow sub-tile bbox (Moscow center) has 0 L2 centers by strict rule, but falls back cleanly when opted in
        moscow = (37.52, 55.70, 37.68, 55.79)
        self.assertEqual(owned_l2_tiles_for_bbox(moscow), [])
        self.assertEqual(owned_l2_tiles_for_bbox(moscow, allow_intersecting_fallback=True), [838950, 840390])

    def test_owned_l2_and_select_tiles_safely_skip_empty_road_free_tiles(self) -> None:
        # 2x1 grid of L2 tiles: l2_road has roads; l2_empty is ocean/desert (absent from tile_dir)
        l2_road = tile_for_lat_lon(52.375, 13.375, 2)
        l2_empty = tile_for_lat_lon(52.375, 13.625, 2)
        bbox = BBox.from_values(13.25, 52.25, 13.75, 52.50)

        all_owned = owned_l2_tiles_for_bbox((13.25, 52.25, 13.75, 52.50))
        self.assertEqual(sorted(all_owned), sorted([l2_road.tile_id, l2_empty.tile_id]))

        filtered_owned = owned_l2_tiles_for_bbox(
            (13.25, 52.25, 13.75, 52.50),
            available_l2_tile_ids=[l2_road.tile_id],
        )
        self.assertEqual(filtered_owned, [l2_road.tile_id])

        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "tiles"
            _create_tile_tree(
                src,
                {
                    l2_road: b"ROAD-L2-DATA",
                    l2_road.ancestor(1): b"ANC-L1-DATA",
                    l2_road.ancestor(0): b"ANC-L0-DATA",
                },
            )
            # Without skip_empty_tiles, explicit missing L2 tile still raises
            with self.assertRaises(RoutingTarError):
                select_tiles_for_bbox(src, bbox, owned_l2_tile_ids=all_owned)

            # With skip_empty_tiles=True, empty road-free tile is skipped cleanly and ancestors are included
            selected = select_tiles_for_bbox(src, bbox, owned_l2_tile_ids=all_owned, skip_empty_tiles=True)
            self.assertEqual(selected, sorted([l2_road, l2_road.ancestor(1), l2_road.ancestor(0)]))

            # When ALL requested tiles are empty/absent, select_tiles_for_bbox still fails cleanly
            with self.assertRaises(RoutingTarError):
                select_tiles_for_bbox(src, bbox, owned_l2_tile_ids=[l2_empty.tile_id], skip_empty_tiles=True)


if __name__ == "__main__":
    unittest.main()
