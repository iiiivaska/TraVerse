from __future__ import annotations

import gzip
import hashlib
import io
import os
import struct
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
    VALHALLA_COUNTS_WORD_OFFSET,
    VALHALLA_DIRECTED_EDGE_SIZE,
    VALHALLA_HEADER_SIZE,
    VALHALLA_INVALID_GRAPH_ID,
    VALHALLA_NODE_INFO_SIZE,
    VALHALLA_NODE_TRANSITION_SIZE,
    VALHALLA_TILE_SIZE_OFFSET,
    VALHALLA_TRANSITION_WORD_OFFSET,
    VALHALLA_VERSION_OFFSET,
    CanonicalTile,
    RoutingTarError,
    build_routing_tar,
    build_ustar_header,
    owned_l2_tiles_for_bbox,
    select_tiles_for_bbox,
    tile_for_lat_lon,
    validate_routing_tar,
)


def _pack_graph_id(ct: CanonicalTile, node_index: int = 0) -> int:
    return ct.packed_graph_id | ((node_index & 0x1FFFFF) << 25)


def _make_valhalla_graph_tile(
    ct: CanonicalTile,
    *,
    transitions: list[tuple[CanonicalTile, int, bool]] | None = None,
    nodecount: int | None = None,
    directededgecount: int = 0,
    version: bytes = b"3.9.3",
    header_graph_id: int | None = None,
    tile_size_override: int | None = None,
    raw_transitions: list[int] | None = None,
) -> bytes:
    tr_words: list[int] = []
    if transitions:
        for target_ct, target_node_id, up in transitions:
            endnode = _pack_graph_id(target_ct, target_node_id)
            tr_words.append(endnode | ((1 if up else 0) << 46))
    if raw_transitions:
        tr_words.extend(raw_transitions)

    tc = len(tr_words)
    nc = max(1, tc) if nodecount is None else nodecount
    body_size = (
        nc * VALHALLA_NODE_INFO_SIZE
        + tc * VALHALLA_NODE_TRANSITION_SIZE
        + directededgecount * VALHALLA_DIRECTED_EDGE_SIZE
    )
    total_size = VALHALLA_HEADER_SIZE + body_size
    buf = bytearray(total_size)

    gid = ct.packed_graph_id if header_graph_id is None else header_graph_id
    struct.pack_into("<Q", buf, 0, gid)
    buf[VALHALLA_VERSION_OFFSET : VALHALLA_VERSION_OFFSET + len(version)] = version
    counts_word = (nc & 0x1FFFFF) | ((directededgecount & 0x1FFFFF) << 21)
    struct.pack_into("<Q", buf, VALHALLA_COUNTS_WORD_OFFSET, counts_word)
    struct.pack_into("<I", buf, VALHALLA_TRANSITION_WORD_OFFSET, tc & 0x3FFFFF)
    struct.pack_into("<I", buf, VALHALLA_TILE_SIZE_OFFSET, total_size if tile_size_override is None else tile_size_override)

    tr_offset = VALHALLA_HEADER_SIZE + nc * VALHALLA_NODE_INFO_SIZE
    for idx, word in enumerate(tr_words):
        struct.pack_into("<Q", buf, tr_offset + idx * VALHALLA_NODE_TRANSITION_SIZE, word)
    return bytes(buf)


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

    def test_sparse_edge_l0_and_l1_ancestors_succeed_by_default_and_reject_orphan_or_l2_empty_archives(self) -> None:
        def _ustar_member(member_name: str, data: bytes) -> bytes:
            pad_len = (512 - (len(data) % 512)) % 512
            return build_ustar_header(member_name, len(data)) + data + (b"\x00" * pad_len)

        yar_bbox = BBox.from_values(38.0, 56.75, 40.25, 58.5)
        l2_city = CanonicalTile.from_rel_path("2/000/850/479.gph")
        l2_ne_sliver = CanonicalTile.from_rel_path("2/000/853/360.gph")
        l2_se_corner = CanonicalTile.from_rel_path("2/000/846/160.gph")
        self.assertEqual(l2_ne_sliver.ancestor(0).rel_path, "0/003/385.gph")
        self.assertEqual(l2_se_corner.ancestor(1).rel_path, "1/052/780.gph")

        present_tiles = {
            l2_city: b"YAR-CITY-L2" * 32,
            l2_city.ancestor(1): b"YAR-CITY-L1" * 32,
            l2_city.ancestor(0): b"YAR-CITY-L0" * 32,
            l2_ne_sliver: b"YAR-NE-SLIVER-L2" * 32,
            l2_ne_sliver.ancestor(1): b"YAR-NE-SLIVER-L1" * 32,
            l2_se_corner: b"YAR-SE-CORNER-L2" * 32,
        }
        owned_ids = [l2_se_corner.tile_id, l2_city.tile_id, l2_ne_sliver.tile_id]

        with tempfile.TemporaryDirectory() as tmp:
            tiles_dir = Path(tmp) / "yar_tiles"
            _create_tile_tree(tiles_dir, present_tiles)

            selected = select_tiles_for_bbox(tiles_dir, yar_bbox, owned_l2_tile_ids=owned_ids)
            self.assertEqual(selected, sorted(present_tiles.keys()))

            with self.assertRaises(RoutingTarError):
                select_tiles_for_bbox(
                    tiles_dir,
                    yar_bbox,
                    owned_l2_tile_ids=owned_ids,
                    require_covering_ancestors=True,
                )

            tar_path = Path(tmp) / "yar_routing.tar"
            built = build_routing_tar(tiles_dir, tar_path, tiles=selected)
            self.assertEqual(built.tiles_by_level, {"0": 1, "1": 2, "2": 3})
            self.assertEqual(built.owned_l2_tile_ids, sorted(owned_ids))
            self.assertEqual(
                built.ancestor_l0_l1_tile_ids,
                ["0/003/294", "1/053/139", "1/053/500"],
            )

            validated = validate_routing_tar(tar_path)
            self.assertEqual(validated.tar_sha256, built.tar_sha256)
            self.assertEqual(validated.tiles_by_level, {"0": 1, "1": 2, "2": 3})

            with self.assertRaises(RoutingTarError):
                validate_routing_tar(tar_path, require_covering_ancestors=True)

            no_l2_dir = Path(tmp) / "no_l2"
            _create_tile_tree(
                no_l2_dir,
                {
                    l2_city.ancestor(0): b"ONLY-L0" * 32,
                    l2_city.ancestor(1): b"ONLY-L1" * 32,
                },
            )
            with self.assertRaises(RoutingTarError):
                build_routing_tar(no_l2_dir, Path(tmp) / "no_l2.tar")

            no_l2_raw = Path(tmp) / "no_l2_raw.tar"
            no_l2_raw.write_bytes(_ustar_member("0/003/294.gph", b"ONLY-L0" * 32) + (b"\x00" * 1024))
            with self.assertRaises(RoutingTarError):
                validate_routing_tar(no_l2_raw)

            foreign_l0 = CanonicalTile.from_rel_path("0/003/198.gph")
            orphan_dir = Path(tmp) / "with_orphan_l0"
            _create_tile_tree(orphan_dir, {**present_tiles, foreign_l0: b"FOREIGN-BERLIN-L0" * 32})
            with self.assertRaises(RoutingTarError):
                build_routing_tar(orphan_dir, Path(tmp) / "orphan.tar")

            orphan_raw = Path(tmp) / "orphan_raw.tar"
            orphan_raw.write_bytes(
                _ustar_member("0/003/198.gph", b"FOREIGN-L0" * 32)
                + _ustar_member("2/000/850/479.gph", b"YAR-CITY-L2" * 32)
                + (b"\x00" * 1024)
            )
            with self.assertRaises(RoutingTarError):
                validate_routing_tar(orphan_raw)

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


class TestValhallaGraphTileUpTransitionIntegrity(unittest.TestCase):
    def test_yaroslavl_sparse_l0_passes_when_no_up_transition_targets_missing_l0(self) -> None:
        yar_bbox = BBox.from_values(38.0, 56.75, 40.25, 58.5)
        l2_sliver = CanonicalTile.from_rel_path("2/000/853/360.gph")
        l2_north = CanonicalTile.from_rel_path("2/000/854/800.gph")
        l2_outside = CanonicalTile.from_rel_path("2/000/853/361.gph")
        l1_ne = l2_sliver.ancestor(1)
        self.assertEqual(l1_ne.rel_path, "1/053/500.gph")
        self.assertEqual(l2_sliver.ancestor(0).rel_path, "0/003/385.gph")

        tiles = {
            l2_sliver: _make_valhalla_graph_tile(
                l2_sliver,
                transitions=[(l1_ne, 0, True), (l1_ne, 1, True)],
                directededgecount=2,
            ),
            l2_north: _make_valhalla_graph_tile(
                l2_north,
                transitions=[(l1_ne, 2, True)],
                directededgecount=1,
            ),
            # L1 has only downward (up=0) transitions, including to an out-of-bbox L2, and zero up=1 to absent L0.
            l1_ne: _make_valhalla_graph_tile(
                l1_ne,
                transitions=[(l2_sliver, 0, False), (l2_north, 0, False), (l2_outside, 0, False)],
                directededgecount=2,
            ),
        }

        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "tiles"
            _create_tile_tree(src, tiles)
            tar_path = Path(tmp) / "yar_routing.tar"

            selected = select_tiles_for_bbox(
                src,
                yar_bbox,
                owned_l2_tile_ids=[l2_sliver.tile_id, l2_north.tile_id],
                require_covering_ancestors=True,
            )
            self.assertEqual(selected, sorted(tiles.keys()))

            built = build_routing_tar(src, tar_path, tiles=selected, require_covering_ancestors=True)
            self.assertEqual(built.tiles_by_level, {"0": 0, "1": 1, "2": 2})

            validated_strict = validate_routing_tar(tar_path, require_covering_ancestors=True)
            self.assertEqual(validated_strict.tar_sha256, built.tar_sha256)
            validated_default = validate_routing_tar(tar_path, require_covering_ancestors=False)
            self.assertEqual(validated_default.tar_sha256, built.tar_sha256)

    def test_missing_up_transition_target_l0_or_l1_raises_routing_tar_error(self) -> None:
        yar_bbox = BBox.from_values(38.0, 56.75, 40.25, 58.5)
        l2_sliver = CanonicalTile.from_rel_path("2/000/853/360.gph")
        l1_ne = l2_sliver.ancestor(1)
        l0_missing = l2_sliver.ancestor(0)

        def _write_raw_tar(path: Path, members: dict[CanonicalTile, bytes]) -> None:
            with open(path, "wb") as f:
                for ct in sorted(members):
                    data = members[ct]
                    pad = (512 - (len(data) % 512)) % 512
                    f.write(build_ustar_header(ct.rel_path, len(data)))
                    f.write(data)
                    if pad:
                        f.write(b"\x00" * pad)
                f.write(b"\x00" * 1024)

        with tempfile.TemporaryDirectory() as tmp:
            # Case 1: L1 has up=1 pointing to missing L0 0/003/385.gph
            tiles_missing_l0 = {
                l2_sliver: _make_valhalla_graph_tile(l2_sliver, transitions=[(l1_ne, 0, True)]),
                l1_ne: _make_valhalla_graph_tile(l1_ne, transitions=[(l0_missing, 0, True)]),
            }
            src_l0 = Path(tmp) / "missing_l0"
            _create_tile_tree(src_l0, tiles_missing_l0)
            tar_l0 = Path(tmp) / "missing_l0.tar"
            _write_raw_tar(tar_l0, tiles_missing_l0)

            for strict in (False, True):
                with self.assertRaises(RoutingTarError) as ctx_sel:
                    select_tiles_for_bbox(
                        src_l0,
                        yar_bbox,
                        owned_l2_tile_ids=[l2_sliver.tile_id],
                        require_covering_ancestors=strict,
                    )
                self.assertIn("0/003/385.gph", str(ctx_sel.exception))
                self.assertIn("1/053/500.gph", str(ctx_sel.exception))

                with self.assertRaises(RoutingTarError) as ctx_build:
                    build_routing_tar(src_l0, Path(tmp) / f"out_l0_{strict}.tar", require_covering_ancestors=strict)
                self.assertIn("0/003/385.gph", str(ctx_build.exception))

                with self.assertRaises(RoutingTarError) as ctx_val:
                    validate_routing_tar(tar_l0, require_covering_ancestors=strict)
                self.assertIn("0/003/385.gph", str(ctx_val.exception))

            # Case 2: L2 has up=1 pointing to missing L1 1/053/500.gph
            tiles_missing_l1 = {
                l2_sliver: _make_valhalla_graph_tile(l2_sliver, transitions=[(l1_ne, 0, True)]),
            }
            src_l1 = Path(tmp) / "missing_l1"
            _create_tile_tree(src_l1, tiles_missing_l1)
            tar_l1 = Path(tmp) / "missing_l1.tar"
            _write_raw_tar(tar_l1, tiles_missing_l1)

            for strict in (False, True):
                with self.assertRaises(RoutingTarError) as ctx_build_l1:
                    build_routing_tar(src_l1, Path(tmp) / f"out_l1_{strict}.tar", require_covering_ancestors=strict)
                self.assertIn("1/053/500.gph", str(ctx_build_l1.exception))
                self.assertIn("2/000/853/360.gph", str(ctx_build_l1.exception))

                with self.assertRaises(RoutingTarError) as ctx_val_l1:
                    validate_routing_tar(tar_l1, require_covering_ancestors=strict)
                self.assertIn("1/053/500.gph", str(ctx_val_l1.exception))

    def test_corrupted_or_truncated_valhalla_graph_tile_rejected(self) -> None:
        l2 = CanonicalTile.from_rel_path("2/000/853/360.gph")
        l1 = l2.ancestor(1)
        valid_l1 = _make_valhalla_graph_tile(l1)
        valid_l2 = _make_valhalla_graph_tile(l2, transitions=[(l1, 0, True)], directededgecount=1)

        def _assert_rejected(tiles: dict[CanonicalTile, bytes], expected_substr: str) -> None:
            with tempfile.TemporaryDirectory() as tmp:
                src = Path(tmp) / "src"
                _create_tile_tree(src, tiles)
                with self.assertRaises(RoutingTarError) as ctx_build:
                    build_routing_tar(src, Path(tmp) / "out.tar", require_covering_ancestors=True)
                self.assertIn(expected_substr, str(ctx_build.exception))

                raw_tar = Path(tmp) / "raw.tar"
                with open(raw_tar, "wb") as f:
                    for ct in sorted(tiles):
                        data = tiles[ct]
                        pad = (512 - (len(data) % 512)) % 512
                        f.write(build_ustar_header(ct.rel_path, len(data)))
                        f.write(data)
                        if pad:
                            f.write(b"\x00" * pad)
                    f.write(b"\x00" * 1024)
                with self.assertRaises(RoutingTarError) as ctx_val:
                    validate_routing_tar(raw_tar, require_covering_ancestors=True)
                self.assertIn(expected_substr, str(ctx_val.exception))

        # 1. Truncated below 272-byte header
        _assert_rejected({l2: valid_l2[:120], l1: valid_l1}, "Truncated Valhalla GraphTile")

        # 2. Truncated body (tile_size_ != payload length)
        _assert_rejected({l2: valid_l2[:-8], l1: valid_l1}, "tile_size_")

        # 3. transitioncount overflows tile_size_
        bad_tc = bytearray(valid_l2)
        struct.pack_into("<I", bad_tc, VALHALLA_TRANSITION_WORD_OFFSET, 9999)
        _assert_rejected({l2: bytes(bad_tc), l1: valid_l1}, "transitions table")

        # 4. nodecount overflows tile_size_
        bad_nc = bytearray(valid_l2)
        struct.pack_into("<Q", bad_nc, VALHALLA_COUNTS_WORD_OFFSET, 9999)
        _assert_rejected({l2: bytes(bad_nc), l1: valid_l1}, "nodes table")

        # 5. directededgecount overflows tile_size_
        bad_dec = bytearray(valid_l2)
        struct.pack_into("<Q", bad_dec, VALHALLA_COUNTS_WORD_OFFSET, 1 | (9999 << 21))
        _assert_rejected({l2: bytes(bad_dec), l1: valid_l1}, "directededges table")

        # 6. Mismatched header graphid_
        bad_gid = _make_valhalla_graph_tile(l2, header_graph_id=l1.packed_graph_id)
        _assert_rejected({l2: bad_gid, l1: valid_l1}, "header graphid")

        # 7. Invalid GraphId in up=1 NodeTransition
        bad_tr = _make_valhalla_graph_tile(l2, raw_transitions=[VALHALLA_INVALID_GRAPH_ID | (1 << 46)])
        _assert_rejected({l2: bad_tr, l1: valid_l1}, "invalid GraphId")

        # 8. Corrupted non-Valhalla garbage tile mixed into a Valhalla archive
        _assert_rejected({l2: valid_l2, l1: b"CORRUPTED"}, "Truncated Valhalla GraphTile")

    def _assert_archive_rejected_in_both_modes(
        self,
        tiles: dict[CanonicalTile, bytes],
        expected_substr: str,
    ) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src"
            _create_tile_tree(src, tiles)
            raw_tar = Path(tmp) / "raw.tar"
            with open(raw_tar, "wb") as f:
                for ct in sorted(tiles):
                    data = tiles[ct]
                    pad = (512 - (len(data) % 512)) % 512
                    f.write(build_ustar_header(ct.rel_path, len(data)))
                    f.write(data)
                    if pad:
                        f.write(b"\x00" * pad)
                f.write(b"\x00" * 1024)

            for strict in (False, True):
                with self.assertRaises(RoutingTarError) as ctx_build:
                    build_routing_tar(
                        src,
                        Path(tmp) / f"out_{strict}.tar",
                        require_covering_ancestors=strict,
                    )
                self.assertIn(expected_substr, str(ctx_build.exception))

                with self.assertRaises(RoutingTarError) as ctx_val:
                    validate_routing_tar(raw_tar, require_covering_ancestors=strict)
                self.assertIn(expected_substr, str(ctx_val.exception))

    def test_all_gzip_compressed_tiles_rejected_fail_closed(self) -> None:
        l2 = CanonicalTile.from_rel_path("2/000/853/360.gph")
        l1 = l2.ancestor(1)
        l0 = l2.ancestor(0)
        gz_tiles = {
            l2: gzip.compress(_make_valhalla_graph_tile(l2, transitions=[(l1, 0, True)])),
            l1: gzip.compress(_make_valhalla_graph_tile(l1)),
            l0: gzip.compress(_make_valhalla_graph_tile(l0)),
        }
        self._assert_archive_rejected_in_both_modes(gz_tiles, "Gzip-compressed")

    def test_all_zero_tiles_rejected_fail_closed(self) -> None:
        l2 = CanonicalTile.from_rel_path("2/000/853/360.gph")
        l1 = l2.ancestor(1)
        zero_tiles = {
            l2: b"\x00" * 512,
            l1: b"\x00" * 512,
        }
        self._assert_archive_rejected_in_both_modes(zero_tiles, "All-zero")

    def test_single_short_truncated_l2_tile_rejected_fail_closed(self) -> None:
        l2 = CanonicalTile.from_rel_path("2/000/853/360.gph")
        valid_l2 = _make_valhalla_graph_tile(l2)
        self._assert_archive_rejected_in_both_modes({l2: b"\x00\x01\x02"}, "Truncated .gph tile")
        self._assert_archive_rejected_in_both_modes({l2: valid_l2[:4]}, "Truncated .gph tile")

    def test_unknown_binary_garbage_tiles_rejected_fail_closed(self) -> None:
        l2 = CanonicalTile.from_rel_path("2/000/853/360.gph")
        self._assert_archive_rejected_in_both_modes({l2: b"\xde\xad\xbe\xef" * 128}, "header graphid")


if __name__ == "__main__":
    unittest.main()
