#!/usr/bin/env python3
"""
Deterministic Valhalla multi-pack tile-grid slicer and on-device tar assembler for TraVerse
(ADR-002 §2.3, Pre-Code Gate #35).

Key invariants enforced by this module:
  1. Canonical Valhalla GraphId & tile-grid geometry (Level 0 = 4 deg, Level 1 = 1 deg,
     Level 2 = 0.25 deg over [-180, -90, 180, 90]).
  2. Pack tarballs are written as clean 512-byte-aligned POSIX ustar archives (`USTAR_FORMAT`).
  3. On-device multi-pack assembly (`assemble_combined_tar`):
     - Reads any number of installed pack `.tar` (or `.tar.zst` via external zstd stream) archives;
     - Strips any embedded `index.bin` and trailing 1024-byte EOF blocks so Valhalla's
       `midgard::tar` / `load_tiles` NEVER short-circuits on Pack A's index;
     - Deduplicates shared Level 0 / Level 1 ancestor tiles by canonical `GraphId` with mandatory
       SHA-256 byte-equality verification (rejecting cross-epoch / mismatched-build merges!);
     - Prepends ONE unified `index.bin` (`<QII`: 64-bit byte offset, 32-bit packed GraphId
       `(tile_id << 3) | level`, 32-bit byte size) as member #0 for O(1) page-fault startup;
     - Writes to a versioned filename `active_tiles_<sha256[:12]>.tar.tmp`, fsyncs, atomically
       renames to `active_tiles_<sha256[:12]>.tar`, and atomically swaps `active_version` so
       any live `Ride` holding an `mmap` FD on a previous version NEVER receives `SIGBUS`.
"""
from __future__ import annotations

import hashlib
import io
import math
import os
import struct
import subprocess
import tarfile
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, Sequence

TAR_BLOCK_SIZE = 512
INDEX_FILE = "index.bin"
INDEX_BIN_FORMAT = "<QII"  # uint64_t offset, uint32_t tile_id (packed GraphId), uint32_t size
INDEX_BIN_SIZE = struct.calcsize(INDEX_BIN_FORMAT)

TILE_SIZES_DEG: dict[int, float] = {
    0: 4.0,
    1: 1.0,
    2: 0.25,
}


class EpochMismatchError(ValueError):
    """Raised when two installed packs provide different bytes for the same canonical tile ID."""


@dataclass(frozen=True, order=True)
class CanonicalTile:
    level: int
    tile_id: int

    @property
    def packed_graph_id(self) -> int:
        # Valhalla GraphId base: low 3 bits = level, next 22 bits = tileid
        return (self.tile_id << 3) | (self.level & 0x7)

    @property
    def rel_path(self) -> str:
        if self.level == 0:
            s = f"{self.tile_id:06d}"
            return f"0/{s[:3]}/{s[3:]}.gph"
        if self.level == 1:
            s = f"{self.tile_id:06d}"
            return f"1/{s[:3]}/{s[3:]}.gph"
        if self.level == 2:
            s = f"{self.tile_id:09d}"
            return f"2/{s[:3]}/{s[3:6]}/{s[6:]}.gph"
        raise ValueError(f"Unsupported Valhalla hierarchy level: {self.level}")

    @property
    def bbox(self) -> tuple[float, float, float, float]:
        """Returns (min_lat, min_lon, max_lat, max_lon)."""
        sz = TILE_SIZES_DEG[self.level]
        ncols = int(round(360.0 / sz))
        row = self.tile_id // ncols
        col = self.tile_id % ncols
        min_lon = -180.0 + col * sz
        min_lat = -90.0 + row * sz
        return (min_lat, min_lon, min_lat + sz, min_lon + sz)

    @property
    def center(self) -> tuple[float, float]:
        min_lat, min_lon, max_lat, max_lon = self.bbox
        return ((min_lat + max_lat) / 2.0, (min_lon + max_lon) / 2.0)

    def ancestor(self, target_level: int) -> "CanonicalTile":
        """Returns the covering parent tile at target_level (0 or 1) for this tile."""
        if target_level >= self.level:
            raise ValueError(f"target_level {target_level} must be < {self.level}")
        lat, lon = self.center
        return tile_for_lat_lon(lat, lon, target_level)

    @classmethod
    def from_rel_path(cls, rel_path: str) -> "CanonicalTile":
        norm = rel_path.replace("\\", "/").lstrip("./")
        if not norm.endswith(".gph"):
            raise ValueError(f"Not a .gph tile path: {rel_path}")
        parts = norm[:-4].split("/")
        if len(parts) < 2:
            raise ValueError(f"Invalid Valhalla tile path: {rel_path}")
        level = int(parts[0])
        if level not in TILE_SIZES_DEG:
            raise ValueError(f"Unsupported level {level} in {rel_path}")
        tile_id = int("".join(parts[1:]))
        if tile_id < 0:
            raise ValueError(f"Negative tile_id in {rel_path}")
        return cls(level=level, tile_id=tile_id)


def tile_for_lat_lon(lat: float, lon: float, level: int) -> CanonicalTile:
    sz = TILE_SIZES_DEG[level]
    ncols = int(round(360.0 / sz))
    col = int(math.floor((lon + 180.0) / sz))
    row = int(math.floor((lat + 90.0) / sz))
    return CanonicalTile(level=level, tile_id=row * ncols + col)


def _ustar_info(name: str, size: int) -> tarfile.TarInfo:
    info = tarfile.TarInfo(name=name)
    info.size = size
    info.mode = 0o644
    info.mtime = 0
    info.uid = 0
    info.gid = 0
    info.uname = ""
    info.gname = ""
    info.type = tarfile.REGTYPE
    return info


def _pad_to_512(size: int) -> int:
    rem = size % TAR_BLOCK_SIZE
    return 0 if rem == 0 else (TAR_BLOCK_SIZE - rem)


def write_pack_tar_from_dir(
    tile_dir: Path,
    tiles: Sequence[CanonicalTile],
    out_tar: Path,
    include_index: bool = False,
) -> dict:
    """
    Writes a clean POSIX ustar pack tarball containing the specified canonical tiles
    from `tile_dir`. Individual R2 packs default to `include_index=False` (index-less ustar)
    so on-device assembly builds one unified `index.bin` at byte 0; setting `include_index=True`
    reproduces `valhalla_build_extract` output for standalone packs or negative-case testing.
    """
    sorted_tiles = sorted(set(tiles))
    out_tar.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = out_tar.with_suffix(out_tar.suffix + ".tmp")

    # Resolve file sizes up front so index.bin offsets are exact in a single sequential pass!
    tile_records: list[tuple[CanonicalTile, Path, int]] = []
    for ct in sorted_tiles:
        fp = tile_dir / ct.rel_path
        if not fp.is_file():
            raise FileNotFoundError(f"Missing tile file {fp}")
        tile_records.append((ct, fp, fp.stat().st_size))

    index_bytes = b""
    if include_index:
        index_size = len(tile_records) * INDEX_BIN_SIZE
        # Header (512) + padded index.bin payload
        cur_offset = TAR_BLOCK_SIZE + index_size + _pad_to_512(index_size)
        buf = bytearray()
        for ct, _fp, sz in tile_records:
            data_offset = cur_offset + TAR_BLOCK_SIZE  # 512-byte USTAR header precedes data
            buf.extend(struct.pack(INDEX_BIN_FORMAT, data_offset, ct.packed_graph_id, sz))
            cur_offset = data_offset + sz + _pad_to_512(sz)
        index_bytes = bytes(buf)

    with tarfile.open(tmp_path, mode="w", format=tarfile.USTAR_FORMAT) as tf:
        if include_index:
            tf.addfile(_ustar_info(INDEX_FILE, len(index_bytes)), io.BytesIO(index_bytes))
        for ct, fp, sz in tile_records:
            with open(fp, "rb") as src:
                tf.addfile(_ustar_info(ct.rel_path, sz), src)

    with open(tmp_path, "rb") as f:
        os.fsync(f.fileno())
    os.replace(tmp_path, out_tar)
    return {
        "tar_path": str(out_tar),
        "tile_count": len(tile_records),
        "tar_bytes": out_tar.stat().st_size,
        "include_index": include_index,
        "tiles_by_level": {
            lvl: sum(1 for ct, _, _ in tile_records if ct.level == lvl) for lvl in (0, 1, 2)
        },
    }


def list_all_tiles_in_dir(tile_dir: Path) -> list[CanonicalTile]:
    out: list[CanonicalTile] = []
    for p in tile_dir.rglob("*.gph"):
        rel = p.relative_to(tile_dir).as_posix()
        out.append(CanonicalTile.from_rel_path(rel))
    return sorted(out)


def slice_tiles_by_seam(
    all_tiles: Sequence[CanonicalTile],
    axis: str,
    seam: float,
    include_covering_ancestors: bool = True,
) -> tuple[list[CanonicalTile], list[CanonicalTile]]:
    """
    Splits `all_tiles` into Pack A (low side: center < seam) and Pack B (high side: center >= seam).

    - Level 2 tiles are ALWAYS strictly disjoint between Pack A and Pack B.
    - When `axis`/`seam` aligns with a Level 1 (1.0 deg) boundary, Level 1 tiles are ALSO strictly
      disjoint; when aligned with a Level 0 (4.0 deg) boundary, Level 0 tiles are ALSO strictly
      disjoint.
    - When `include_covering_ancestors=True` (production default), each pack receives all covering
      Level 0 and Level 1 ancestor tiles needed by its Level 2 tiles (so either pack is 100%
      standalone if installed alone, and any shared ancestor is byte-identical from the unified
      build and deduplicated by canonical GraphId during on-device assembly).
    """
    existing = set(all_tiles)
    pack_a: set[CanonicalTile] = set()
    pack_b: set[CanonicalTile] = set()

    for ct in all_tiles:
        if ct.level != 2:
            continue
        lat, lon = ct.center
        coord = lon if axis == "lon" else lat
        target = pack_a if coord < seam else pack_b
        target.add(ct)
        if include_covering_ancestors:
            for anc_lvl in (1, 0):
                anc = ct.ancestor(anc_lvl)
                if anc in existing:
                    target.add(anc)

    return sorted(pack_a), sorted(pack_b)


def _iter_pack_tile_members(pack_path: Path):
    """
    Yields (CanonicalTile, bytes_payload) from a `.tar` or `.tar.zst` pack archive,
    ignoring any embedded `index.bin` or non-.gph entries.
    """
    if pack_path.name.endswith(".tar.zst"):
        proc = subprocess.Popen(
            ["zstd", "-dc", str(pack_path)],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
        )
        assert proc.stdout is not None
        try:
            with tarfile.open(fileobj=proc.stdout, mode="r|*") as tf:
                for member in tf:
                    if not member.isfile() or member.name == INDEX_FILE or not member.name.endswith(".gph"):
                        continue
                    ct = CanonicalTile.from_rel_path(member.name)
                    fobj = tf.extractfile(member)
                    assert fobj is not None
                    yield ct, fobj.read()
        finally:
            proc.stdout.close()
            rc = proc.wait()
            if rc != 0:
                err = proc.stderr.read().decode("utf-8", errors="replace") if proc.stderr else ""
                raise RuntimeError(f"zstd decompression failed for {pack_path}: {err}")
    else:
        with tarfile.open(pack_path, mode="r:*") as tf:
            for member in tf.getmembers():
                if not member.isfile() or member.name == INDEX_FILE or not member.name.endswith(".gph"):
                    continue
                ct = CanonicalTile.from_rel_path(member.name)
                fobj = tf.extractfile(member)
                assert fobj is not None
                yield ct, fobj.read()


def _fsync_dir(dir_path: Path) -> None:
    fd = os.open(str(dir_path), os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def atomic_write_pointer(pointer_path: Path, target_filename: str) -> None:
    """Atomically swaps the `active_version` pointer file (fsync temp + rename + fsync dir)."""
    pointer_path.parent.mkdir(parents=True, exist_ok=True)
    tmp = pointer_path.with_suffix(".tmp")
    with open(tmp, "wb") as f:
        f.write((target_filename + "\n").encode("utf-8"))
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, pointer_path)
    _fsync_dir(pointer_path.parent)


def assemble_combined_tar(
    pack_paths: Sequence[Path],
    out_dir: Path,
    *,
    include_index: bool = True,
    verify_shared_tile_sha256: bool = True,
    pointer_name: str = "active_version",
    fixed_output_name: str | None = None,
) -> dict:
    """
    Deterministically assembles N installed Region Pack `.tar` / `.tar.zst` archives into ONE
    immutable, versioned, 512-byte-aligned `active_tiles_<hash>.tar` suitable for Valhalla's
    `mjolnir.tile_extract` (`mmap`).

    Uses two-pass / offset-computed streaming:
      1. Inspects all input pack members (deduplicating shared Level 0/1 tiles by canonical GraphId
         and verifying SHA-256 byte identity when `verify_shared_tile_sha256=True`).
      2. Computes the deterministic content hash (`version_tag`) and exact 64-bit byte offsets
         for the unified `index.bin`.
      3. Writes `<out_dir>/active_tiles_<version_tag>.tar.tmp` with `index.bin` as member #0
         followed by sorted POSIX ustar `.gph` members and standard 1024-byte EOF trailer,
         `fsync`s, atomically renames to `<out_dir>/active_tiles_<version_tag>.tar`, and atomically
         swaps `<out_dir>/<pointer_name>`.
    """
    out_dir.mkdir(parents=True, exist_ok=True)

    # Catalog unique tiles: CanonicalTile -> (source_pack_path, member_name, size, sha256)
    # For fast uncompressed .tar inputs, avoid holding all tile payloads in RAM simultaneously!
    # Keep metadata + exact byte range (for raw .tar) or in-memory bytes (for .tar.zst).
    catalog: dict[CanonicalTile, dict] = {}
    dedup_count = 0

    for pack_path in pack_paths:
        if pack_path.name.endswith(".tar.zst"):
            for ct, payload in _iter_pack_tile_members(pack_path):
                digest = hashlib.sha256(payload).hexdigest()
                if ct in catalog:
                    if verify_shared_tile_sha256 and catalog[ct]["sha256"] != digest:
                        raise EpochMismatchError(
                            f"Shared tile {ct.rel_path} SHA-256 mismatch across packs "
                            f"({catalog[ct]['sha256'][:12]} vs {digest[:12]})"
                        )
                    dedup_count += 1
                    continue
                catalog[ct] = {
                    "size": len(payload),
                    "sha256": digest,
                    "payload": payload,
                }
        else:
            with tarfile.open(pack_path, mode="r:*") as tf:
                for member in tf.getmembers():
                    if not member.isfile() or member.name == INDEX_FILE or not member.name.endswith(".gph"):
                        continue
                    ct = CanonicalTile.from_rel_path(member.name)
                    if verify_shared_tile_sha256 or ct in catalog:
                        h = hashlib.sha256()
                        fobj = tf.extractfile(member)
                        assert fobj is not None
                        while True:
                            chunk = fobj.read(256 * 1024)
                            if not chunk:
                                break
                            h.update(chunk)
                        digest = h.hexdigest()
                    else:
                        digest = ""

                    if ct in catalog:
                        if verify_shared_tile_sha256 and catalog[ct]["sha256"] != digest:
                            raise EpochMismatchError(
                                f"Shared tile {ct.rel_path} SHA-256 mismatch across packs "
                                f"({catalog[ct]['sha256'][:12]} vs {digest[:12]})"
                            )
                        dedup_count += 1
                        continue
                    catalog[ct] = {
                        "size": member.size,
                        "sha256": digest,
                        "pack_path": pack_path,
                        "offset_data": member.offset_data,
                    }

    if not catalog:
        raise ValueError("No valid .gph tiles found in input packs")

    sorted_tiles = sorted(catalog.keys())

    # Compute deterministic content version tag from sorted (packed_graph_id, size, sha256)
    ver_hasher = hashlib.sha256()
    for ct in sorted_tiles:
        rec = catalog[ct]
        ver_hasher.update(f"{ct.packed_graph_id}:{rec['size']}:{rec['sha256']}\n".encode("ascii"))
    version_tag = ver_hasher.hexdigest()[:12]

    out_name = fixed_output_name or f"active_tiles_{version_tag}.tar"
    out_path = out_dir / out_name
    tmp_path = out_dir / f".{out_name}.tmp.{os.getpid()}"

    # Build unified index.bin in memory with exact 64-bit byte offsets
    index_bytes = b""
    if include_index:
        index_size = len(sorted_tiles) * INDEX_BIN_SIZE
        cur_offset = TAR_BLOCK_SIZE + index_size + _pad_to_512(index_size)
        buf = bytearray()
        for ct in sorted_tiles:
            sz = catalog[ct]["size"]
            data_offset = cur_offset + TAR_BLOCK_SIZE  # 512-byte USTAR header precedes tile data
            buf.extend(struct.pack(INDEX_BIN_FORMAT, data_offset, ct.packed_graph_id, sz))
            cur_offset = data_offset + sz + _pad_to_512(sz)
        index_bytes = bytes(buf)

    # Stream directly into versioned .tar.tmp using zero-extra-RAM chunked copy for .tar inputs
    open_files: dict[Path, io.BufferedReader] = {}
    try:
        with open(tmp_path, "wb") as out_f:
            if include_index:
                hdr = _ustar_info(INDEX_FILE, len(index_bytes)).tobuf(tarfile.USTAR_FORMAT)
                out_f.write(hdr)
                out_f.write(index_bytes)
                pad = _pad_to_512(len(index_bytes))
                if pad:
                    out_f.write(b"\x00" * pad)

            for ct in sorted_tiles:
                rec = catalog[ct]
                sz = rec["size"]
                hdr = _ustar_info(ct.rel_path, sz).tobuf(tarfile.USTAR_FORMAT)
                out_f.write(hdr)
                if "payload" in rec:
                    out_f.write(rec["payload"])
                else:
                    src_path: Path = rec["pack_path"]
                    if src_path not in open_files:
                        open_files[src_path] = open(src_path, "rb")
                    src_f = open_files[src_path]
                    src_f.seek(rec["offset_data"])
                    remaining = sz
                    while remaining > 0:
                        chunk = src_f.read(min(1024 * 1024, remaining))
                        if not chunk:
                            raise EOFError(f"Unexpected EOF reading {ct.rel_path} from {src_path}")
                        out_f.write(chunk)
                        remaining -= len(chunk)
                pad = _pad_to_512(sz)
                if pad:
                    out_f.write(b"\x00" * pad)

            # Standard POSIX tar 1024-byte (2 x 512B) zero EOF trailer
            out_f.write(b"\x00" * (2 * TAR_BLOCK_SIZE))
            out_f.flush()
            os.fsync(out_f.fileno())
    finally:
        for f in open_files.values():
            f.close()

    os.replace(tmp_path, out_path)
    _fsync_dir(out_dir)
    if pointer_name:
        atomic_write_pointer(out_dir / pointer_name, out_name)

    return {
        "combined_tar": str(out_path),
        "version_tag": version_tag,
        "tile_count": len(sorted_tiles),
        "dedup_shared_tiles": dedup_count,
        "tar_bytes": out_path.stat().st_size,
        "aligned_512": (out_path.stat().st_size % TAR_BLOCK_SIZE) == 0,
        "include_index": include_index,
        "tiles_by_level": {
            lvl: sum(1 for ct in sorted_tiles if ct.level == lvl) for lvl in (0, 1, 2)
        },
    }


def decode_index_bin(tar_path: Path) -> list[tuple[int, int, int]]:
    """Reads and decodes member #0 (`index.bin`) from a combined Valhalla tile tar."""
    with tarfile.open(tar_path, "r:*") as tf:
        m0 = tf.next()
        if m0 is None or m0.name != INDEX_FILE:
            raise ValueError(f"Expected first member {INDEX_FILE!r}, got {m0.name if m0 else None!r}")
        fobj = tf.extractfile(m0)
        assert fobj is not None
        raw = fobj.read()
    if len(raw) % INDEX_BIN_SIZE != 0:
        raise ValueError(f"index.bin length {len(raw)} not divisible by {INDEX_BIN_SIZE}")
    return list(struct.iter_unpack(INDEX_BIN_FORMAT, raw))


def build_negative_tar_cases(pack_a_indexed: Path, pack_b_indexed: Path, out_dir: Path) -> dict[str, Path]:
    """
    Generates three malformed/naive tar files to empirically test Hypothesis 3 against live Valhalla:
      1. `naive_cat_with_index.tar`: raw byte concatenation of two `valhalla_build_extract` tars
         (keeps Pack A's `index.bin` at byte 0 -> Valhalla stops scanning and drops Pack B!).
      2. `unaligned_tail.tar`: valid tar with 137 extra non-512B trailing bytes -> `midgard::tar`
         rejects the entire archive (`invalid archive size ... with header size 512`).
      3. `corrupt_header_checksum.tar`: valid index-less tar with one tile's 512-byte ustar header
         checksum corrupted -> `midgard::tar` increments `corrupt_blocks` and drops that tile.
    """
    out_dir.mkdir(parents=True, exist_ok=True)
    naive_cat = out_dir / "naive_cat_with_index.tar"
    with open(naive_cat, "wb") as out_f:
        for p in (pack_a_indexed, pack_b_indexed):
            with open(p, "rb") as in_f:
                while True:
                    chunk = in_f.read(1024 * 1024)
                    if not chunk:
                        break
                    out_f.write(chunk)

    unaligned = out_dir / "unaligned_tail.tar"
    with open(pack_a_indexed, "rb") as in_f, open(unaligned, "wb") as out_f:
        out_f.write(in_f.read())
        out_f.write(b"X" * 137)

    # Build an index-less combined tar, then corrupt the checksum of the last .gph tile's header
    corrupt_dir = out_dir / "_corrupt_tmp"
    meta = assemble_combined_tar(
        [pack_a_indexed, pack_b_indexed],
        corrupt_dir,
        include_index=False,
        pointer_name="",
        fixed_output_name="corrupt_header_checksum.tar",
    )
    corrupt_tar = out_dir / "corrupt_header_checksum.tar"
    raw = bytearray(Path(meta["combined_tar"]).read_bytes())
    # Locate the last tile header offset via tarfile
    last_hdr_offset = 0
    last_name = ""
    with tarfile.open(meta["combined_tar"], "r") as tf:
        for m in tf.getmembers():
            if m.name.endswith(".gph"):
                last_hdr_offset = m.offset
                last_name = m.name
    # Flip bytes inside the checksum field (bytes 148..156 of 512-byte ustar header)
    raw[last_hdr_offset + 148 : last_hdr_offset + 154] = b"999999"
    corrupt_tar.write_bytes(bytes(raw))
    Path(meta["combined_tar"]).unlink(missing_ok=True)

    return {
        "naive_cat_with_index": naive_cat,
        "unaligned_tail": unaligned,
        "corrupt_header_checksum": corrupt_tar,
        "corrupted_tile_name": last_name,
    }


def evaluate_c1_pack_a_only_gate(c1_results: dict) -> bool:
    """
    Evaluates the Experiment C1 gate across ALL three Pack-A-only seam topologies:
      1. Georgia lon=44.0 (disjoint L0/L1/L2): all negative cutoff-500 probes must return error 171
         and the positive intra-Pack-A control must route cleanly.
      2. Berlin lat=52.50 (shared L0+L1): every probe into un-installed Pack B must return error 171
         with zero L0/L1 snap leakage.
      3. Georgia lon=45.0 (shared L0): every probe into un-installed Pack B must return error 171
         with zero L0 snap leakage.
    """
    g44_list = c1_results.get("georgia_lon44_disjoint_all_levels_pack_a_only") or []
    g44_by_name = {entry.get("name"): entry for entry in g44_list}
    required_g44_negatives = (
        "west_to_east_with_cutoff500",
        "offroute_past_seam_2_5km_with_cutoff500",
        "both_in_pack_b_with_cutoff500",
    )
    for name in required_g44_negatives:
        entry = g44_by_name.get(name)
        if not entry or entry.get("status") != "error" or entry.get("error_code") != 171:
            return False

    intra_ctrl = g44_by_name.get("strictly_inside_pack_a_near_seam")
    if not intra_ctrl or intra_ctrl.get("status") != "routed":
        return False

    for audit_key in (
        "berlin_lat52_50_shared_l0_l1_pack_a_only_leakage_audit",
        "georgia_lon45_shared_l0_only_pack_a_only_leakage_audit",
    ):
        probes = c1_results.get(audit_key) or []
        if not probes:
            return False
        if not all(p.get("status") == "error" and p.get("error_code") == 171 for p in probes):
            return False

    return True


def evaluate_c3_sigbus_gate(c3_results: dict) -> bool:
    """
    Evaluates the Experiment C3 mmap/SIGBUS safety and active-Ride FD pinning gate:
      - Negative test MUST reproduce real OS SIGBUS on in-place truncate.
      - Positive test MUST keep pinned Actor v1 isolated on Pack A (10/10 intra-pack routes OK
        AND cross-border route still rejected with error 171) while Actor v2 serves 10/10
        cross-border routes in the same process with 0 SIGBUS.
    """
    neg = c3_results.get("in_place_truncate_negative") or {}
    pos = c3_results.get("versioned_atomic_swap_positive") or {}
    return bool(
        neg.get("sigbus_reproduced") is True
        and pos.get("v1_unlinked_while_pinned") is True
        and pos.get("same_process_dual_actor_isolated") is True
        and pos.get("pinned_v1_routes_ok") == "10/10"
        and pos.get("new_v2_cross_border_routes_ok") == "10/10"
        and pos.get("v1_cross_border_still_rejected_code") == 171
        and pos.get("sigbus_count") == 0
    )
