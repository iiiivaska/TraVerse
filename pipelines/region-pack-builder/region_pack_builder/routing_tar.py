from __future__ import annotations

import hashlib
import math
import os
import re
import struct
from dataclasses import dataclass
from pathlib import Path
from typing import Mapping, Sequence

from region_pack_builder.epoch import BBox

TAR_BLOCK_SIZE = 512
INDEX_FILE_NAME = "index.bin"
MAX_USTAR_FILE_SIZE = 0o77777777777

TILE_SIZES_DEG: dict[int, float] = {0: 4.0, 1: 1.0, 2: 0.25}
TILE_COLS: dict[int, int] = {0: 90, 1: 360, 2: 1440}
TILE_ROWS: dict[int, int] = {0: 45, 1: 180, 2: 720}

# INVARIANT (Valhalla 3.9.3 GraphTileHeader / NodeInfo / NodeTransition / DirectedEdge):
# sizeof(GraphTileHeader)=272, tile_size_@224, NodeInfo=32B, NodeTransition=8B, DirectedEdge=48B, DirectedEdgeExt=8B.
VALHALLA_HEADER_SIZE = 272
VALHALLA_VERSION_OFFSET = 16
VALHALLA_VERSION_SIZE = 16
VALHALLA_COUNTS_WORD_OFFSET = 40
VALHALLA_TRANSITION_WORD_OFFSET = 48
VALHALLA_TILE_SIZE_OFFSET = 224
VALHALLA_NODE_INFO_SIZE = 32
VALHALLA_NODE_TRANSITION_SIZE = 8
VALHALLA_DIRECTED_EDGE_SIZE = 48
VALHALLA_DIRECTED_EDGE_EXT_SIZE = 8
VALHALLA_GRAPH_ID_MASK = (1 << 46) - 1
VALHALLA_INVALID_GRAPH_ID = (1 << 46) - 1
_VALHALLA_VERSION_RE = re.compile(rb"^[0-9]+\.[0-9]+(?:\.[0-9]+)?(?:[-+][A-Za-z0-9._-]+)?$")
_GZIP_MAGIC = b"\x1f\x8b"
_SYNTHETIC_STUB_PREFIXES = (
    b"TVTILEv1",
    b"UNIFIED:",
    b"TILE-L",
    b"ONLY-L",
    b"YAR-",
    b"FOREIGN-",
    b"L0-",
    b"L1-",
    b"L2-",
    b"ROAD-L2-",
    b"ANC-L",
    b"\x00\x00\x00\x00REAL_VALHALLA_GPH_BINARY",
)


class RoutingTarError(ValueError):
    pass


@dataclass(frozen=True, order=True)
class CanonicalTile:
    level: int
    tile_id: int

    def __post_init__(self) -> None:
        if self.level not in TILE_COLS:
            raise RoutingTarError(f"Unsupported Valhalla hierarchy level: {self.level}")
        max_tiles = TILE_COLS[self.level] * TILE_ROWS[self.level]
        if self.tile_id < 0 or self.tile_id >= max_tiles:
            raise RoutingTarError(f"tile_id {self.tile_id} out of range for level {self.level} (max {max_tiles - 1})")

    @property
    def packed_graph_id(self) -> int:
        return (self.tile_id << 3) | (self.level & 0x7)

    @property
    def rel_path(self) -> str:
        if self.level in (0, 1):
            return f"{self.level}/{self.tile_id // 1000:03d}/{self.tile_id % 1000:03d}.gph"
        return f"2/{self.tile_id // 1000000:03d}/{(self.tile_id // 1000) % 1000:03d}/{self.tile_id % 1000:03d}.gph"

    @property
    def stem_id(self) -> str:
        return self.rel_path[:-4]

    @property
    def bbox(self) -> tuple[float, float, float, float]:
        sz = TILE_SIZES_DEG[self.level]
        ncols = TILE_COLS[self.level]
        row = self.tile_id // ncols
        col = self.tile_id % ncols
        min_lon = -180.0 + col * sz
        min_lat = -90.0 + row * sz
        return (min_lat, min_lon, min_lat + sz, min_lon + sz)

    @property
    def center(self) -> tuple[float, float]:
        min_lat, min_lon, max_lat, max_lon = self.bbox
        return ((min_lat + max_lat) * 0.5, (min_lon + max_lon) * 0.5)

    def ancestor(self, target_level: int) -> "CanonicalTile":
        if target_level >= self.level or target_level not in TILE_COLS:
            raise RoutingTarError(f"target_level {target_level} must be < {self.level}")
        lat, lon = self.center
        return tile_for_lat_lon(lat, lon, target_level)

    @classmethod
    def from_rel_path(cls, raw_path: str) -> "CanonicalTile":
        if not raw_path or raw_path.startswith(("/", "\\")) or ".." in raw_path.split("/") or ".." in raw_path.split("\\"):
            raise RoutingTarError(f"Forbidden non-canonical or traversal tile path: {raw_path!r}")
        if "\\" in raw_path or raw_path.startswith("./"):
            raise RoutingTarError(f"Non-canonical tile path separator/prefix: {raw_path!r}")
        if not raw_path.endswith(".gph"):
            raise RoutingTarError(f"Not a .gph tile path: {raw_path!r}")
        parts = raw_path[:-4].split("/")
        if len(parts) < 2 or len(parts[0]) != 1 or parts[0] not in ("0", "1", "2"):
            raise RoutingTarError(f"Invalid Valhalla tile path: {raw_path!r}")
        level = int(parts[0])
        expected_parts = 3 if level in (0, 1) else 4
        if len(parts) != expected_parts:
            raise RoutingTarError(f"Invalid Valhalla tile path depth for level {level}: {raw_path!r}")
        if any(len(seg) != 3 or not seg.isdigit() for seg in parts[1:]):
            raise RoutingTarError(f"Tile path segments must be 3 zero-padded digits: {raw_path!r}")
        tile_id = int("".join(parts[1:]))
        ct = cls(level=level, tile_id=tile_id)
        if ct.rel_path != raw_path:
            raise RoutingTarError(f"Non-canonical tile path {raw_path!r} != {ct.rel_path!r}")
        return ct


def tile_for_lat_lon(lat: float, lon: float, level: int) -> CanonicalTile:
    if not math.isfinite(lat) or not math.isfinite(lon):
        raise RoutingTarError("Coordinates must be finite")
    if lat < -90.0 or lat > 90.0 or lon < -180.0 or lon > 180.0:
        raise RoutingTarError(f"Coordinates out of WGS84 bounds: ({lat}, {lon})")
    if level not in TILE_COLS:
        raise RoutingTarError(f"Unsupported level: {level}")
    sz = TILE_SIZES_DEG[level]
    ncols = TILE_COLS[level]
    nrows = TILE_ROWS[level]
    col = max(0, min(ncols - 1, int(math.floor((lon + 180.0) / sz))))
    row = max(0, min(nrows - 1, int(math.floor((lat + 90.0) / sz))))
    return CanonicalTile(level=level, tile_id=row * ncols + col)


def owned_l2_tiles_for_bbox(
    bounds: Sequence[float],
    *,
    available_l2_tile_ids: Sequence[int] | set[int] | None = None,
    allow_intersecting_fallback: bool = False,
) -> list[int]:
    """Return Level 2 tile IDs owned by `bounds` under ADR-002 §2.3 half-open [min, max) center ownership.

    Adjacent non-aligned bboxes never share an owned L2 tile because each tile is owned strictly by the
    single bbox containing its center. When `available_l2_tile_ids` is supplied, empty (road-free) tiles
    absent from the built tile set are safely skipped.
    """
    bbox = BBox.from_values(*bounds)
    size = TILE_SIZES_DEG[2]
    cols = TILE_COLS[2]
    nrows = TILE_ROWS[2]
    row_lo = max(0, math.floor((bbox.min_lat + 90.0) / size))
    row_hi = min(nrows, math.ceil((bbox.max_lat + 90.0) / size))
    col_lo = max(0, math.floor((bbox.min_lon + 180.0) / size))
    col_hi = min(cols, math.ceil((bbox.max_lon + 180.0) / size))

    intersecting: list[int] = []
    owned: list[int] = []
    for row in range(row_lo, row_hi):
        c_lat = -90.0 + (row + 0.5) * size
        for col in range(col_lo, col_hi):
            tid = row * cols + col
            intersecting.append(tid)
            c_lon = -180.0 + (col + 0.5) * size
            if _bbox_contains_point_half_open(bbox, c_lat, c_lon):
                owned.append(tid)

    if not owned and allow_intersecting_fallback:
        owned = intersecting

    if available_l2_tile_ids is not None:
        avail_set = set(available_l2_tile_ids)
        owned = [tid for tid in owned if tid in avail_set]
    return owned


def _pad_to_512(size: int) -> int:
    rem = size % TAR_BLOCK_SIZE
    return 0 if rem == 0 else (TAR_BLOCK_SIZE - rem)


def _is_index_bin_path(raw_name: str) -> bool:
    norm = raw_name.replace("\\", "/").lstrip("/")
    while norm.startswith("./"):
        norm = norm[2:]
    base = norm.rsplit("/", 1)[-1].lower()
    return base == INDEX_FILE_NAME


def build_ustar_header(name: str, size: int) -> bytes:
    name_bytes = name.encode("ascii")
    if not name_bytes or len(name_bytes) >= 100:
        raise RoutingTarError(f"Invalid POSIX ustar member name: {name!r}")
    if size < 0 or size > MAX_USTAR_FILE_SIZE:
        raise RoutingTarError(f"Invalid POSIX ustar member size: {size}")

    # INVARIANT (#35 / offline-routing-core): deterministic POSIX ustar header with mtime=0, uid=0, gid=0
    block = bytearray(TAR_BLOCK_SIZE)
    block[0 : len(name_bytes)] = name_bytes
    block[100:108] = f"{0o644:07o}\x00".encode("ascii")
    block[108:116] = f"{0:07o}\x00".encode("ascii")
    block[116:124] = f"{0:07o}\x00".encode("ascii")
    block[124:136] = f"{size:011o}\x00".encode("ascii")
    block[136:148] = f"{0:011o}\x00".encode("ascii")
    block[148:156] = b"        "
    block[156:157] = b"0"
    block[257:263] = b"ustar\x00"
    block[263:265] = b"00"

    chksum = sum(block)
    block[148:156] = f"{chksum:06o}\x00 ".encode("ascii")
    return bytes(block)


def _parse_octal_field(field: bytes, label: str) -> int:
    stripped = field.strip(b"\x00 ")
    if not stripped:
        raise RoutingTarError(f"Empty octal field {label} in ustar header")
    if any(b < ord("0") or b > ord("7") for b in stripped):
        raise RoutingTarError(f"Invalid octal bytes in ustar {label}: {field!r}")
    return int(stripped.decode("ascii"), 8)


def _extract_cstr(field: bytes) -> str:
    nul = field.find(b"\x00")
    raw = field if nul < 0 else field[:nul]
    try:
        return raw.decode("ascii")
    except UnicodeDecodeError as exc:
        raise RoutingTarError(f"Non-ASCII ustar header field: {raw!r}") from exc


@dataclass(frozen=True)
class RoutingTarSummary:
    tar_path: Path
    tar_bytes: int
    tar_sha256: str
    tile_count: int
    owned_l2_tile_ids: list[int]
    ancestor_l0_l1_tile_ids: list[str]
    ancestor_sha256: dict[str, str]
    all_tile_sha256: dict[str, str]
    tiles_by_level: dict[str, int]
    tile_catalog_sha256: str


def _extract_valhalla_version_bytes(payload: bytes) -> bytes | None:
    if len(payload) < VALHALLA_VERSION_OFFSET + VALHALLA_VERSION_SIZE:
        return None
    raw_ver = payload[VALHALLA_VERSION_OFFSET : VALHALLA_VERSION_OFFSET + VALHALLA_VERSION_SIZE]
    nul = raw_ver.find(b"\x00")
    if nul <= 0 or any(b != 0 for b in raw_ver[nul:]):
        return None
    ver = raw_ver[:nul]
    return ver if _VALHALLA_VERSION_RE.match(ver) else None


def _is_known_synthetic_stub(payload: bytes) -> bool:
    return len(payload) >= 8 and payload.startswith(_SYNTHETIC_STUB_PREFIXES)


def _validate_raw_tile_payload_sanity(ct: CanonicalTile, payload: bytes) -> None:
    if len(payload) < 8:
        raise RoutingTarError(
            f"Truncated .gph tile {ct.rel_path}: payload size {len(payload)} < 8 bytes"
        )
    if payload.startswith(_GZIP_MAGIC):
        raise RoutingTarError(
            f"Gzip-compressed .gph tile is forbidden in routing.tar: {ct.rel_path}"
        )
    if not any(payload):
        raise RoutingTarError(
            f"All-zero .gph tile payload is forbidden in routing.tar: {ct.rel_path}"
        )


def _parse_valhalla_up_transitions(ct: CanonicalTile, payload: bytes) -> set[CanonicalTile]:
    tile_len = len(payload)
    if tile_len < VALHALLA_HEADER_SIZE:
        raise RoutingTarError(
            f"Truncated Valhalla GraphTile {ct.rel_path}: size {tile_len} < header size {VALHALLA_HEADER_SIZE}"
        )

    word0 = struct.unpack_from("<Q", payload, 0)[0]
    hdr_gid = word0 & VALHALLA_GRAPH_ID_MASK
    if hdr_gid != ct.packed_graph_id:
        hdr_level = hdr_gid & 0x7
        hdr_tile_id = (hdr_gid >> 3) & 0x3FFFFF
        hdr_node_id = (hdr_gid >> 25) & 0x1FFFFF
        raise RoutingTarError(
            f"Corrupted Valhalla GraphTile header graphid in {ct.rel_path}: "
            f"expected level={ct.level}, tile_id={ct.tile_id}, id=0; "
            f"got level={hdr_level}, tile_id={hdr_tile_id}, id={hdr_node_id}"
        )

    if _extract_valhalla_version_bytes(payload) is None:
        raise RoutingTarError(f"Corrupted Valhalla GraphTile version header in {ct.rel_path}")

    tile_size = struct.unpack_from("<I", payload, VALHALLA_TILE_SIZE_OFFSET)[0]
    if tile_size < VALHALLA_HEADER_SIZE or tile_size != tile_len:
        raise RoutingTarError(
            f"Corrupted or truncated Valhalla GraphTile {ct.rel_path}: "
            f"header tile_size_={tile_size} != actual payload size {tile_len}"
        )

    counts_word = struct.unpack_from("<Q", payload, VALHALLA_COUNTS_WORD_OFFSET)[0]
    nodecount = counts_word & 0x1FFFFF
    directededgecount = (counts_word >> 21) & 0x1FFFFF
    transitioncount = struct.unpack_from("<I", payload, VALHALLA_TRANSITION_WORD_OFFSET)[0] & 0x3FFFFF
    has_ext_directededge = bool((word0 >> 63) & 1)

    nodes_offset = VALHALLA_HEADER_SIZE
    transitions_offset = nodes_offset + nodecount * VALHALLA_NODE_INFO_SIZE
    transitions_end = transitions_offset + transitioncount * VALHALLA_NODE_TRANSITION_SIZE
    directededges_end = transitions_end + directededgecount * VALHALLA_DIRECTED_EDGE_SIZE
    if has_ext_directededge:
        directededges_end += directededgecount * VALHALLA_DIRECTED_EDGE_EXT_SIZE

    if transitions_offset > tile_size:
        raise RoutingTarError(
            f"Corrupted Valhalla GraphTile {ct.rel_path}: "
            f"nodes table (nodecount={nodecount}, end={transitions_offset}) exceeds tile_size_={tile_size}"
        )
    if transitions_end > tile_size:
        raise RoutingTarError(
            f"Corrupted Valhalla GraphTile {ct.rel_path}: "
            f"transitions table (transitioncount={transitioncount}, offset={transitions_offset}, "
            f"end={transitions_end}) exceeds tile_size_={tile_size}"
        )
    if directededges_end > tile_size:
        raise RoutingTarError(
            f"Corrupted Valhalla GraphTile {ct.rel_path}: "
            f"directededges table (directededgecount={directededgecount}, end={directededges_end}) "
            f"exceeds tile_size_={tile_size}"
        )

    up_targets: set[CanonicalTile] = set()
    for idx in range(transitioncount):
        raw_tr = struct.unpack_from("<Q", payload, transitions_offset + idx * VALHALLA_NODE_TRANSITION_SIZE)[0]
        if not ((raw_tr >> 46) & 1):
            continue
        endnode = raw_tr & VALHALLA_GRAPH_ID_MASK
        if endnode == VALHALLA_INVALID_GRAPH_ID:
            raise RoutingTarError(
                f"Corrupted Valhalla GraphTile {ct.rel_path}: up=1 NodeTransition[{idx}] has invalid GraphId"
            )
        target_level = endnode & 0x7
        target_tile_id = (endnode >> 3) & 0x3FFFFF
        if target_level not in TILE_COLS or target_level >= ct.level:
            raise RoutingTarError(
                f"Corrupted Valhalla GraphTile {ct.rel_path}: up=1 NodeTransition[{idx}] "
                f"targets invalid ancestor level {target_level} from level {ct.level}"
            )
        up_targets.add(CanonicalTile(level=target_level, tile_id=target_tile_id))

    return up_targets


def _check_tile_hierarchy(
    tiles: set[CanonicalTile],
    *,
    require_covering_ancestors: bool,
    tile_payloads: Mapping[CanonicalTile, bytes] | None = None,
) -> None:
    l2_tiles = [ct for ct in sorted(tiles) if ct.level == 2]
    if not l2_tiles:
        raise RoutingTarError("routing.tar must contain at least one Level 2 (.gph) tile")

    valid_ancestors = {l2.ancestor(1) for l2 in l2_tiles} | {l2.ancestor(0) for l2 in l2_tiles}
    orphans = [ct.rel_path for ct in sorted(tiles) if ct.level in (0, 1) and ct not in valid_ancestors]
    if orphans:
        raise RoutingTarError("Orphan non-covering L0/L1 ancestor tiles: " + ", ".join(orphans[:5]))

    all_synthetic_stubs = False
    if tile_payloads is not None:
        for ct in sorted(tiles):
            if ct not in tile_payloads:
                raise RoutingTarError(f"Missing payload for routing tile {ct.rel_path}")
            _validate_raw_tile_payload_sanity(ct, tile_payloads[ct])
        all_synthetic_stubs = all(_is_known_synthetic_stub(tile_payloads[ct]) for ct in sorted(tiles))

    if tile_payloads is not None and not all_synthetic_stubs:
        missing_up: list[str] = []
        for ct in sorted(tiles):
            up_targets = _parse_valhalla_up_transitions(ct, tile_payloads[ct])
            for target in sorted(up_targets):
                if target not in tiles:
                    missing_up.append(f"{target.rel_path} (referenced by up=1 in {ct.rel_path})")
        if missing_up:
            raise RoutingTarError(
                "Missing ancestor tiles referenced by Valhalla up=1 NodeTransition: "
                + ", ".join(missing_up[:5])
            )
    elif require_covering_ancestors:
        missing: list[str] = []
        for l2 in l2_tiles:
            for anc_level in (1, 0):
                anc = l2.ancestor(anc_level)
                if anc not in tiles:
                    missing.append(f"{anc.rel_path} (for {l2.rel_path})")
        if missing:
            raise RoutingTarError("Missing covering L0/L1 ancestor tiles: " + ", ".join(missing[:5]))


def _scan_tile_dir(tile_dir: Path) -> list[tuple[CanonicalTile, Path]]:
    if not tile_dir.is_dir() or tile_dir.is_symlink():
        raise RoutingTarError(f"Tile directory must be a real directory: {tile_dir}")

    resolved_root = tile_dir.resolve()
    discovered: dict[CanonicalTile, Path] = {}

    for root, dirs, files in os.walk(tile_dir, followlinks=False):
        dirs.sort()
        files.sort()
        root_path = Path(root)
        for d in dirs:
            dpath = root_path / d
            if dpath.is_symlink():
                raise RoutingTarError(f"Symlink directory forbidden in routing tile source: {dpath}")
        for fname in files:
            fpath = root_path / fname
            if fpath.is_symlink():
                raise RoutingTarError(f"Symlink file forbidden in routing tile source: {fpath}")
            rel = fpath.relative_to(tile_dir).as_posix()
            if _is_index_bin_path(rel):
                raise RoutingTarError(f"index.bin is forbidden in single-pack routing.tar (#35 invariant #2): {rel}")
            if not fpath.is_file():
                raise RoutingTarError(f"Non-regular file forbidden in routing tile source: {fpath}")
            try:
                fpath.resolve().relative_to(resolved_root)
            except ValueError as exc:
                raise RoutingTarError(f"Tile path escapes source root: {fpath}") from exc
            ct = CanonicalTile.from_rel_path(rel)
            if ct in discovered:
                raise RoutingTarError(f"Duplicate canonical tile in source directory: {rel}")
            discovered[ct] = fpath

    return sorted(discovered.items(), key=lambda item: item[0])


def _bbox_contains_point_half_open(bbox: BBox, lat: float, lon: float) -> bool:
    lat_ok = (bbox.min_lat <= lat < bbox.max_lat) or (bbox.max_lat == 90.0 and lat == 90.0)
    lon_ok = (bbox.min_lon <= lon < bbox.max_lon) or (bbox.max_lon == 180.0 and lon == 180.0)
    return lat_ok and lon_ok


def select_tiles_for_bbox(
    tile_dir: Path,
    bbox: BBox,
    *,
    owned_l2_tile_ids: Sequence[int] | None = None,
    skip_empty_tiles: bool = False,
    require_covering_ancestors: bool = False,
) -> list[CanonicalTile]:
    """Select owned L2 tiles and available L0/L1 ancestors for `bbox`.

    `require_covering_ancestors` semantics:
    - Real binary Valhalla `GraphTile` payloads: always fail-closed on header bounds and actual
      `NodeTransition` (`up=1`) referential integrity regardless of `require_covering_ancestors`;
      unreferenced absent geometric L0/L1 ancestors are allowed.
    - Synthetic test-stub payloads (e.g. `TVTILEv1`): `True` enforces strict geometric L0/L1
      ancestor presence; `False` permits sparse edge ancestors.
    """
    scanned = _scan_tile_dir(tile_dir)
    available_map = dict(scanned)
    available = set(available_map.keys())

    selected_l2: list[CanonicalTile] = []
    if owned_l2_tile_ids is not None:
        if not owned_l2_tile_ids:
            raise RoutingTarError("owned_l2_tile_ids must be non-empty when provided")
        for tid in sorted(set(owned_l2_tile_ids)):
            if isinstance(tid, bool) or not isinstance(tid, int):
                raise RoutingTarError(f"Invalid owned L2 tile ID: {tid!r}")
            ct = CanonicalTile(level=2, tile_id=tid)
            t_min_lat, t_min_lon, t_max_lat, t_max_lon = ct.bbox
            tile_box = BBox.from_values(t_min_lon, t_min_lat, t_max_lon, t_max_lat)
            if not tile_box.intersects(bbox):
                raise RoutingTarError(
                    f"Requested owned L2 tile {ct.rel_path} outside pack bbox {bbox.as_csv()}"
                )
            if ct not in available:
                if skip_empty_tiles:
                    continue
                raise RoutingTarError(f"Requested owned L2 tile missing from {tile_dir}: {ct.rel_path}")
            selected_l2.append(ct)
        if not selected_l2:
            raise RoutingTarError(
                f"All requested owned L2 tiles are empty/absent in {tile_dir} for bbox {bbox.as_csv()}"
            )
    else:
        # INVARIANT (ADR-002 §2.3): half-open [min, max) center ownership guarantees disjoint L2 packs on shared seams
        for ct in sorted(available):
            if ct.level != 2:
                continue
            c_lat, c_lon = ct.center
            if _bbox_contains_point_half_open(bbox, c_lat, c_lon):
                selected_l2.append(ct)
        if not selected_l2:
            raise RoutingTarError(
                f"No Level 2 tile center in {tile_dir} falls within half-open bbox {bbox.as_csv()}; "
                f"align bbox to canonical 0.25-deg tile grid or pass explicit owned_l2_tile_ids"
            )

    # INVARIANT (Valhalla mjolnir): valhalla_build_tiles omits L0/L1 .gph files when a 4-deg/1-deg cell has zero edges at that hierarchy level.
    selected: set[CanonicalTile] = set(selected_l2)
    for l2 in selected_l2:
        for anc_lvl in (1, 0):
            anc = l2.ancestor(anc_lvl)
            if anc in available:
                selected.add(anc)

    selected_payloads = {ct: available_map[ct].read_bytes() for ct in sorted(selected)}
    _check_tile_hierarchy(
        selected,
        require_covering_ancestors=require_covering_ancestors,
        tile_payloads=selected_payloads,
    )
    return sorted(selected)


def build_routing_tar(
    tile_dir: Path,
    out_tar: Path,
    *,
    tiles: Sequence[CanonicalTile] | None = None,
    require_covering_ancestors: bool = False,
) -> RoutingTarSummary:
    """Build a deterministic POSIX ustar `routing.tar` from canonical `.gph` tiles.

    `require_covering_ancestors` semantics:
    - Real binary Valhalla `GraphTile` payloads: always fail-closed on header bounds and actual
      `NodeTransition` (`up=1`) referential integrity regardless of `require_covering_ancestors`;
      unreferenced absent geometric L0/L1 ancestors are allowed.
    - Synthetic test-stub payloads (e.g. `TVTILEv1`): `True` enforces strict geometric L0/L1
      ancestor presence; `False` permits sparse edge ancestors.
    """
    if tiles is not None:
        if not tile_dir.is_dir() or tile_dir.is_symlink():
            raise RoutingTarError(f"Tile directory must be a real directory: {tile_dir}")
        resolved_root = tile_dir.resolve()
        records: list[tuple[CanonicalTile, Path]] = []
        for ct in sorted(set(tiles)):
            rel = ct.rel_path
            fp = tile_dir / rel
            cur = tile_dir
            for part in Path(rel).parts:
                cur = cur / part
                if cur.is_symlink():
                    raise RoutingTarError(f"Symlink forbidden in routing tile source: {cur}")
            if not fp.is_file():
                raise RoutingTarError(f"Missing tile file: {fp}")
            try:
                fp.resolve().relative_to(resolved_root)
            except ValueError as exc:
                raise RoutingTarError(f"Tile path escapes source root: {fp}") from exc
            records.append((ct, fp))
    else:
        records = _scan_tile_dir(tile_dir)

    if not records:
        raise RoutingTarError(f"No canonical .gph tiles found in {tile_dir}")

    tile_set = {ct for ct, _ in records}
    tile_payloads: dict[CanonicalTile, bytes] = {}
    for ct, fp in records:
        payload = fp.read_bytes()
        if not payload:
            raise RoutingTarError(f"Empty 0-byte tile is forbidden: {ct.rel_path}")
        tile_payloads[ct] = payload

    _check_tile_hierarchy(
        tile_set,
        require_covering_ancestors=require_covering_ancestors,
        tile_payloads=tile_payloads,
    )

    out_tar.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = out_tar.with_suffix(out_tar.suffix + ".tmp")

    tar_hasher = hashlib.sha256()
    catalog = hashlib.sha256()
    all_tile_sha256: dict[str, str] = {}
    ancestor_sha256: dict[str, str] = {}
    owned_l2: list[int] = []
    ancestor_ids: list[str] = []
    level_counts = {"0": 0, "1": 0, "2": 0}
    total_bytes = 0

    try:
        with open(tmp_path, "wb") as out_f:
            for ct, _fp in records:
                payload = tile_payloads[ct]
                header = build_ustar_header(ct.rel_path, len(payload))
                out_f.write(header)
                tar_hasher.update(header)
                out_f.write(payload)
                tar_hasher.update(payload)
                total_bytes += TAR_BLOCK_SIZE + len(payload)

                pad = _pad_to_512(len(payload))
                if pad:
                    zeros = b"\x00" * pad
                    out_f.write(zeros)
                    tar_hasher.update(zeros)
                    total_bytes += pad

                tile_digest = hashlib.sha256(payload).hexdigest()
                catalog.update(struct.pack("<II", ct.packed_graph_id, len(payload)))
                catalog.update(bytes.fromhex(tile_digest))
                all_tile_sha256[ct.rel_path] = tile_digest
                level_counts[str(ct.level)] += 1
                if ct.level == 2:
                    owned_l2.append(ct.tile_id)
                else:
                    ancestor_ids.append(ct.stem_id)
                    ancestor_sha256[ct.rel_path] = tile_digest

            eof_trailer = b"\x00" * (2 * TAR_BLOCK_SIZE)
            out_f.write(eof_trailer)
            tar_hasher.update(eof_trailer)
            total_bytes += len(eof_trailer)
            out_f.flush()
            os.fsync(out_f.fileno())
        os.replace(tmp_path, out_tar)
    except Exception:
        if tmp_path.exists():
            tmp_path.unlink()
        raise

    return RoutingTarSummary(
        tar_path=out_tar,
        tar_bytes=total_bytes,
        tar_sha256=tar_hasher.hexdigest(),
        tile_count=len(records),
        owned_l2_tile_ids=owned_l2,
        ancestor_l0_l1_tile_ids=ancestor_ids,
        ancestor_sha256=ancestor_sha256,
        all_tile_sha256=all_tile_sha256,
        tiles_by_level=level_counts,
        tile_catalog_sha256=catalog.hexdigest(),
    )


def validate_routing_tar(
    tar_path: Path,
    *,
    require_covering_ancestors: bool = False,
) -> RoutingTarSummary:
    """Validate POSIX ustar invariants and tile hierarchy of a `routing.tar` archive.

    `require_covering_ancestors` semantics:
    - Real binary Valhalla `GraphTile` payloads: always fail-closed on header bounds and actual
      `NodeTransition` (`up=1`) referential integrity regardless of `require_covering_ancestors`;
      unreferenced absent geometric L0/L1 ancestors are allowed.
    - Synthetic test-stub payloads (e.g. `TVTILEv1`): `True` enforces strict geometric L0/L1
      ancestor presence; `False` permits sparse edge ancestors.
    """
    if not tar_path.is_file() or tar_path.is_symlink():
        raise RoutingTarError(f"routing.tar must be a regular file: {tar_path}")

    raw = tar_path.read_bytes()
    file_size = len(raw)
    if file_size < 2 * TAR_BLOCK_SIZE or (file_size % TAR_BLOCK_SIZE) != 0:
        raise RoutingTarError(
            f"routing.tar size {file_size} must be >= 1024 and 512-byte aligned"
        )

    offset = 0
    seen_eof = False
    prev_tile: CanonicalTile | None = None
    seen_tiles: set[CanonicalTile] = set()
    tile_payloads: dict[CanonicalTile, bytes] = {}
    catalog = hashlib.sha256()
    all_tile_sha256: dict[str, str] = {}
    ancestor_sha256: dict[str, str] = {}
    owned_l2: list[int] = []
    ancestor_ids: list[str] = []
    level_counts = {"0": 0, "1": 0, "2": 0}

    while offset < file_size:
        hdr = raw[offset : offset + TAR_BLOCK_SIZE]
        if hdr == b"\x00" * TAR_BLOCK_SIZE:
            remaining = raw[offset:]
            if len(remaining) < 2 * TAR_BLOCK_SIZE:
                raise RoutingTarError("routing.tar missing 1024-byte zero EOF trailer")
            if any(b != 0 for b in remaining):
                raise RoutingTarError("Non-zero trailing bytes after tar EOF zero block")
            seen_eof = True
            break

        # INVARIANT (#35): strict POSIX ustar only (no PAX extended headers, no GNU extensions)
        if hdr[257:263] != b"ustar\x00" or hdr[263:265] != b"00":
            raise RoutingTarError(f"Non-POSIX ustar magic/version at offset {offset}: {hdr[257:265]!r}")

        expected_chk = _parse_octal_field(hdr[148:156], "checksum")
        computed_chk = sum(hdr[:148]) + (8 * ord(" ")) + sum(hdr[156:])
        if computed_chk != expected_chk:
            raise RoutingTarError(
                f"Invalid ustar header checksum at offset {offset}: expected {expected_chk}, computed {computed_chk}"
            )

        typeflag = hdr[156:157]
        if typeflag != b"0":
            raise RoutingTarError(
                f"Forbidden non-regular tar member typeflag {typeflag!r} at offset {offset}"
            )

        mode = _parse_octal_field(hdr[100:108], "mode")
        uid = _parse_octal_field(hdr[108:116], "uid")
        gid = _parse_octal_field(hdr[116:124], "gid")
        mtime = _parse_octal_field(hdr[136:148], "mtime")
        uname = _extract_cstr(hdr[265:297])
        gname = _extract_cstr(hdr[297:329])
        if mode != 0o644 or uid != 0 or gid != 0 or mtime != 0 or uname != "" or gname != "":
            raise RoutingTarError(
                f"Non-deterministic ustar metadata at offset {offset}: "
                f"mode={oct(mode)}, uid={uid}, gid={gid}, mtime={mtime}, uname={uname!r}, gname={gname!r}"
            )

        base_name = _extract_cstr(hdr[0:100])
        prefix = _extract_cstr(hdr[345:500])
        member_name = f"{prefix}/{base_name}" if prefix else base_name
        if not member_name:
            raise RoutingTarError(f"Empty ustar member name at offset {offset}")
        if _is_index_bin_path(member_name):
            raise RoutingTarError(f"index.bin is forbidden in single-pack routing.tar (#35 invariant #2): {member_name}")

        ct = CanonicalTile.from_rel_path(member_name)
        if ct in seen_tiles:
            raise RoutingTarError(f"Duplicate tile in routing.tar: {member_name}")
        if prev_tile is not None and ct < prev_tile:
            raise RoutingTarError(f"Unsorted tiles in routing.tar: {ct.rel_path} follows {prev_tile.rel_path}")
        prev_tile = ct
        seen_tiles.add(ct)

        size = _parse_octal_field(hdr[124:136], "size")
        if size == 0:
            raise RoutingTarError(f"Empty 0-byte tile payload in routing.tar: {member_name}")
        data_offset = offset + TAR_BLOCK_SIZE
        padded_size = size + _pad_to_512(size)
        if data_offset + padded_size > file_size:
            raise RoutingTarError(f"Truncated tile payload for {member_name}")

        payload = raw[data_offset : data_offset + size]
        tile_payloads[ct] = payload
        pad_slice = raw[data_offset + size : data_offset + padded_size]
        if any(b != 0 for b in pad_slice):
            raise RoutingTarError(f"Non-zero padding bytes after tile {member_name}")

        digest = hashlib.sha256(payload).hexdigest()
        catalog.update(struct.pack("<II", ct.packed_graph_id, size))
        catalog.update(bytes.fromhex(digest))
        all_tile_sha256[ct.rel_path] = digest
        level_counts[str(ct.level)] += 1
        if ct.level == 2:
            owned_l2.append(ct.tile_id)
        else:
            ancestor_ids.append(ct.stem_id)
            ancestor_sha256[ct.rel_path] = digest

        offset = data_offset + padded_size

    if not seen_eof:
        raise RoutingTarError("routing.tar missing standard 1024-byte zero EOF trailer")
    if not seen_tiles:
        raise RoutingTarError("routing.tar contains zero .gph tiles")
    _check_tile_hierarchy(
        seen_tiles,
        require_covering_ancestors=require_covering_ancestors,
        tile_payloads=tile_payloads,
    )

    return RoutingTarSummary(
        tar_path=tar_path,
        tar_bytes=file_size,
        tar_sha256=hashlib.sha256(raw).hexdigest(),
        tile_count=len(seen_tiles),
        owned_l2_tile_ids=owned_l2,
        ancestor_l0_l1_tile_ids=ancestor_ids,
        ancestor_sha256=ancestor_sha256,
        all_tile_sha256=all_tile_sha256,
        tiles_by_level=level_counts,
        tile_catalog_sha256=catalog.hexdigest(),
    )
