from __future__ import annotations

import hashlib
import json
import math
import os
import struct
import zlib
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Callable, Mapping, Sequence

from region_pack_builder.codec import CodecError, compress_bytes, decompress_bytes

HEX_INDEX_MAGIC = b"TVHX"
HEX_INDEX_FORMAT_VERSION = 1
H3_TARGET_RESOLUTION = 10
FLAG_HAS_DEM_ELEVATION = 0x01

HEX_HEADER_FMT = "<4sHBBIhhiI"
HEX_HEADER_SIZE = struct.calcsize(HEX_HEADER_FMT)
HEX_RECORD_FMT = "<QhBB"
HEX_RECORD_SIZE = struct.calcsize(HEX_RECORD_FMT)

MIN_DEM_ELEVATION_M = -500
MAX_DEM_ELEVATION_M = 9000


def sample_srtm_elevation(grid: bytes, side: int, lat: float, lon: float, origin_lat=55, origin_lon=37) -> int:
    last = side - 1
    row = min(last, max(0, round((origin_lat + 1 - lat) * last)))
    col = min(last, max(0, round((lon - origin_lon) * last)))

    def elevation(r, c):
        return struct.unpack_from(">h", grid, 2 * (r * side + c))[0]

    height = elevation(row, col)
    if MIN_DEM_ELEVATION_M <= height <= MAX_DEM_ELEVATION_M:
        return height
    candidates = []
    for r in range(max(0, row - 5), min(last, row + 5) + 1):
        for c in range(max(0, col - 5), min(last, col + 5) + 1):
            height = elevation(r, c)
            if MIN_DEM_ELEVATION_M <= height <= MAX_DEM_ELEVATION_M:
                candidates.append(((r - row) ** 2 + (c - col) ** 2, height))
    return min(candidates, default=(0, 0))[1]


class HexIndexError(ValueError):
    pass


def is_valid_h3_res10_index(cell: int) -> bool:
    if isinstance(cell, bool) or not isinstance(cell, int):
        return False
    if cell <= 0 or cell > 0xFFFFFFFFFFFFFFFF:
        return False
    # INVARIANT: Uber H3 v4 64-bit cell layout (mode=1 at bits 59..62, res=10 at 52..55, base_cell 0..121)
    if (cell >> 63) & 1 != 0:
        return False
    mode = (cell >> 59) & 0xF
    reserved = (cell >> 56) & 0x7
    res = (cell >> 52) & 0xF
    base_cell = (cell >> 45) & 0x7F
    if mode != 1 or reserved != 0 or res != H3_TARGET_RESOLUTION or base_cell >= 122:
        return False
    for digit_idx in range(1, 16):
        shift = (15 - digit_idx) * 3
        digit = (cell >> shift) & 0x7
        if digit_idx <= H3_TARGET_RESOLUTION:
            if digit > 6:
                return False
        else:
            if digit != 7:
                return False
    return True


def make_synthetic_h3_res10_index(base_cell: int, seq: int) -> int:
    if base_cell < 0 or base_cell >= 122:
        raise HexIndexError(f"base_cell out of [0, 121]: {base_cell}")
    if seq < 0:
        raise HexIndexError("seq must be non-negative")
    cell = (1 << 59) | (H3_TARGET_RESOLUTION << 52) | (base_cell << 45) | 0x7FFF
    rem = seq
    for digit_idx in range(10, 0, -1):
        digit = rem % 7
        rem //= 7
        shift = (15 - digit_idx) * 3
        cell |= digit << shift
    if rem != 0:
        raise HexIndexError(f"seq {seq} overflows 10 base-7 H3 resolution digits")
    return cell


def parse_h3_index(raw: Any) -> int:
    if isinstance(raw, bool):
        raise HexIndexError("h3_index must be int or hex string, not bool")
    if isinstance(raw, int):
        val = raw
    elif isinstance(raw, str):
        text = raw.strip().lower()
        if text.startswith("0x"):
            text = text[2:]
        try:
            val = int(text, 16)
        except ValueError as exc:
            raise HexIndexError(f"Invalid hex h3_index string: {raw!r}") from exc
    else:
        raise HexIndexError(f"Invalid h3_index type: {type(raw).__name__}")
    if not is_valid_h3_res10_index(val):
        raise HexIndexError(f"Invalid H3 Res 10 index: {raw!r}")
    return val


@dataclass(frozen=True)
class HexRecord:
    h3_index: int
    elevation_m: int
    surface_class: int = 1
    rideable_flags: int = 1

    def __post_init__(self) -> None:
        if not is_valid_h3_res10_index(self.h3_index):
            raise HexIndexError(f"Invalid H3 Res 10 index: {self.h3_index:#x}")
        if isinstance(self.elevation_m, bool) or not isinstance(self.elevation_m, int):
            raise HexIndexError(f"Missing or non-integer DEM elevation_m: {self.elevation_m!r}")
        if self.elevation_m < MIN_DEM_ELEVATION_M or self.elevation_m > MAX_DEM_ELEVATION_M:
            raise HexIndexError(
                f"DEM elevation_m {self.elevation_m} out of range [{MIN_DEM_ELEVATION_M}, {MAX_DEM_ELEVATION_M}]"
            )
        if isinstance(self.surface_class, bool) or not isinstance(self.surface_class, int) or not (0 <= self.surface_class <= 255):
            raise HexIndexError(f"Invalid surface_class: {self.surface_class!r}")
        if isinstance(self.rideable_flags, bool) or not isinstance(self.rideable_flags, int) or not (0 <= self.rideable_flags <= 255):
            raise HexIndexError(f"Invalid rideable_flags: {self.rideable_flags!r}")

    @classmethod
    def from_dict(cls, raw: Mapping[str, Any]) -> "HexRecord":
        if not isinstance(raw, Mapping):
            raise HexIndexError("Hex record entry must be an object")
        if "h3_index" not in raw:
            raise HexIndexError("Hex record missing required field 'h3_index'")
        if "elevation_m" not in raw or raw["elevation_m"] is None:
            raise HexIndexError("Hex record missing required DEM field 'elevation_m'")
        elev = raw["elevation_m"]
        if isinstance(elev, bool) or not isinstance(elev, (int, float)) or not math.isfinite(float(elev)):
            raise HexIndexError(f"Invalid DEM elevation_m value: {elev!r}")
        surface_class = raw.get("surface_class", 1)
        rideable_flags = raw.get("rideable_flags", 1)
        if isinstance(surface_class, bool) or not isinstance(surface_class, int):
            raise HexIndexError(f"Invalid surface_class value: {surface_class!r}")
        if isinstance(rideable_flags, bool) or not isinstance(rideable_flags, int):
            raise HexIndexError(f"Invalid rideable_flags value: {rideable_flags!r}")
        return cls(
            h3_index=parse_h3_index(raw["h3_index"]),
            elevation_m=int(round(float(elev))),
            surface_class=surface_class,
            rideable_flags=rideable_flags,
        )


def filter_hex_records_by_subject(
    records: Sequence[HexRecord],
    subject_clipper: Any,
    *,
    cell_to_latlng: Callable[[int], tuple[float, float]] | None = None,
) -> list[HexRecord]:
    """Filter HexRecord items strictly to cells owned by `subject_clipper` (ADR-002 §2.3)."""
    if subject_clipper is None:
        return list(records)
    owned_ids = set(
        subject_clipper.filter_h3_indices(
            (r.h3_index for r in records),
            cell_to_latlng=cell_to_latlng,
        )
    )
    filtered = [r for r in records if r.h3_index in owned_ids]
    if not filtered:
        iso = getattr(subject_clipper, "subject_iso_code", "unknown")
        raise HexIndexError(
            f"Subject boundary filter for {iso!r} removed all {len(records)} hex records"
        )
    return filtered


@dataclass(frozen=True)
class HexIndexSummary:
    path: Path
    format_version: int
    h3_resolution: int
    hex_count: int
    dem_min_elevation_m: int
    dem_max_elevation_m: int
    dem_mean_elevation_cm: int
    payload_crc32: str
    uncompressed_bytes: int
    uncompressed_sha256: str
    compressed_bytes: int
    compressed_sha256: str
    compression_codec: str


def load_hex_records_from_json(path: Path) -> list[HexRecord]:
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise HexIndexError(f"Failed to load hex records from {path}: {exc}") from exc
    entries = raw.get("hexes") if isinstance(raw, Mapping) else raw
    if not isinstance(entries, list) or not entries:
        raise HexIndexError("Hex input JSON must provide a non-empty list of records")
    return [HexRecord.from_dict(item) for item in entries]


def pack_hex_index(
    records: Sequence[HexRecord],
    out_path: Path,
    *,
    compression_level: int = 15,
    codec_prefer: str = "auto",
) -> HexIndexSummary:
    if not records:
        raise HexIndexError("Cannot pack empty hex_index (must contain >= 1 rideable H3 Res 10 Hex)")

    sorted_records = sorted(records, key=lambda r: r.h3_index)
    for i in range(1, len(sorted_records)):
        if sorted_records[i].h3_index == sorted_records[i - 1].h3_index:
            raise HexIndexError(f"Duplicate H3 Res 10 index in hex_index: {sorted_records[i].h3_index:#x}")

    payload = bytearray()
    min_elev = sorted_records[0].elevation_m
    max_elev = sorted_records[0].elevation_m
    sum_elev = 0
    for rec in sorted_records:
        payload.extend(
            struct.pack(
                HEX_RECORD_FMT,
                rec.h3_index,
                rec.elevation_m,
                rec.surface_class,
                rec.rideable_flags,
            )
        )
        if rec.elevation_m < min_elev:
            min_elev = rec.elevation_m
        if rec.elevation_m > max_elev:
            max_elev = rec.elevation_m
        sum_elev += rec.elevation_m

    mean_elev_cm = int(round((sum_elev * 100.0) / len(sorted_records)))
    crc32_val = zlib.crc32(payload) & 0xFFFFFFFF

    header = struct.pack(
        HEX_HEADER_FMT,
        HEX_INDEX_MAGIC,
        HEX_INDEX_FORMAT_VERSION,
        H3_TARGET_RESOLUTION,
        FLAG_HAS_DEM_ELEVATION,
        len(sorted_records),
        min_elev,
        max_elev,
        mean_elev_cm,
        crc32_val,
    )
    uncompressed = header + bytes(payload)
    try:
        compressed, codec_name = compress_bytes(uncompressed, level=compression_level, prefer=codec_prefer)
    except CodecError as exc:
        raise HexIndexError(f"Failed to compress hex_index: {exc}") from exc

    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = out_path.with_suffix(out_path.suffix + ".tmp")
    with open(tmp_path, "wb") as f:
        f.write(compressed)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp_path, out_path)

    return HexIndexSummary(
        path=out_path,
        format_version=HEX_INDEX_FORMAT_VERSION,
        h3_resolution=H3_TARGET_RESOLUTION,
        hex_count=len(sorted_records),
        dem_min_elevation_m=min_elev,
        dem_max_elevation_m=max_elev,
        dem_mean_elevation_cm=mean_elev_cm,
        payload_crc32=f"{crc32_val:08x}",
        uncompressed_bytes=len(uncompressed),
        uncompressed_sha256=hashlib.sha256(uncompressed).hexdigest(),
        compressed_bytes=len(compressed),
        compressed_sha256=hashlib.sha256(compressed).hexdigest(),
        compression_codec=codec_name,
    )


def _validate_hex_index_impl(path: Path, *, collect_cells: bool) -> tuple[HexIndexSummary, set[int] | None]:
    if not path.is_file() or path.is_symlink():
        raise HexIndexError(f"hex_index.bin.zst must be a regular file: {path}")

    compressed = path.read_bytes()
    try:
        raw, codec_name = decompress_bytes(compressed)
    except CodecError as exc:
        raise HexIndexError(f"Failed to decompress {path}: {exc}") from exc

    if len(raw) < HEX_HEADER_SIZE:
        raise HexIndexError(f"Truncated hex_index binary: {len(raw)} bytes < {HEX_HEADER_SIZE}")

    (
        magic,
        format_version,
        h3_resolution,
        flags,
        record_count,
        dem_min,
        dem_max,
        dem_mean_cm,
        expected_crc32,
    ) = struct.unpack(HEX_HEADER_FMT, raw[:HEX_HEADER_SIZE])

    if magic != HEX_INDEX_MAGIC:
        raise HexIndexError(f"Invalid hex_index magic: {magic!r}")
    if format_version != HEX_INDEX_FORMAT_VERSION:
        raise HexIndexError(f"Unsupported hex_index format_version: {format_version}")
    if h3_resolution != H3_TARGET_RESOLUTION:
        raise HexIndexError(f"Unsupported H3 resolution: {h3_resolution} (expected {H3_TARGET_RESOLUTION})")
    if (flags & FLAG_HAS_DEM_ELEVATION) == 0:
        raise HexIndexError("hex_index missing required DEM elevation flag")
    if record_count == 0:
        raise HexIndexError("hex_index record_count must be > 0")

    payload = raw[HEX_HEADER_SIZE:]
    expected_payload_len = record_count * HEX_RECORD_SIZE
    if len(payload) != expected_payload_len:
        raise HexIndexError(
            f"hex_index payload length {len(payload)} != expected {expected_payload_len}"
        )

    actual_crc32 = zlib.crc32(payload) & 0xFFFFFFFF
    if actual_crc32 != expected_crc32:
        raise HexIndexError(
            f"hex_index CRC32 mismatch: expected {expected_crc32:08x}, computed {actual_crc32:08x}"
        )

    prev_cell = -1
    actual_min = MAX_DEM_ELEVATION_M + 1
    actual_max = MIN_DEM_ELEVATION_M - 1
    sum_elev = 0
    cells: set[int] | None = set() if collect_cells else None
    for idx in range(record_count):
        offset = idx * HEX_RECORD_SIZE
        h3_cell, elev_m, _surface, _rflags = struct.unpack_from(HEX_RECORD_FMT, payload, offset)
        if not is_valid_h3_res10_index(h3_cell):
            raise HexIndexError(f"Invalid H3 Res 10 index at record {idx}: {h3_cell:#x}")
        if h3_cell <= prev_cell:
            raise HexIndexError(f"Unsorted or duplicate H3 index at record {idx}: {h3_cell:#x}")
        if elev_m < MIN_DEM_ELEVATION_M or elev_m > MAX_DEM_ELEVATION_M:
            raise HexIndexError(f"DEM elevation out of range at record {idx}: {elev_m}")
        prev_cell = h3_cell
        if cells is not None:
            cells.add(h3_cell)
        if elev_m < actual_min:
            actual_min = elev_m
        if elev_m > actual_max:
            actual_max = elev_m
        sum_elev += elev_m

    actual_mean_cm = int(round((sum_elev * 100.0) / record_count))
    if actual_min != dem_min or actual_max != dem_max or actual_mean_cm != dem_mean_cm:
        raise HexIndexError("hex_index header DEM summary does not match decoded records")

    summary = HexIndexSummary(
        path=path,
        format_version=format_version,
        h3_resolution=h3_resolution,
        hex_count=record_count,
        dem_min_elevation_m=dem_min,
        dem_max_elevation_m=dem_max,
        dem_mean_elevation_cm=dem_mean_cm,
        payload_crc32=f"{actual_crc32:08x}",
        uncompressed_bytes=len(raw),
        uncompressed_sha256=hashlib.sha256(raw).hexdigest(),
        compressed_bytes=len(compressed),
        compressed_sha256=hashlib.sha256(compressed).hexdigest(),
        compression_codec=codec_name,
    )
    return summary, cells


def validate_hex_index(path: Path) -> HexIndexSummary:
    summary, _cells = _validate_hex_index_impl(path, collect_cells=False)
    return summary


def validate_hex_index_with_cells(path: Path) -> tuple[HexIndexSummary, set[int]]:
    summary, cells = _validate_hex_index_impl(path, collect_cells=True)
    assert cells is not None
    return summary, cells


def read_hex_index_cells(path: Path) -> set[int]:
    _summary, cells = validate_hex_index_with_cells(path)
    return cells
