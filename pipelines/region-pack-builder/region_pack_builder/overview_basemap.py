from __future__ import annotations

import gzip
import hashlib
import http.client
import json
import os
import shutil
import struct
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Mapping, Sequence
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

from region_pack_builder.basemap import (
    PMTILES_HEADER_FMT,
    PMTILES_HEADER_SIZE,
    PMTILES_MAGIC,
    PMTILES_SPEC_VERSION,
    PMTilesError,
    validate_pmtiles_v3,
)
from region_pack_builder.epoch import sha256_file

MAX_OVERVIEW_PMTILES_BYTES = 2_621_440  # 2.5 MiB hard ceiling (Gate 3 / v1.1-A)
OVERVIEW_MIN_ZOOM = 0
OVERVIEW_MAX_ZOOM = 6
OVERVIEW_TOTAL_TILES = sum(4**z for z in range(OVERVIEW_MIN_ZOOM, OVERVIEW_MAX_ZOOM + 1))  # 5,461
OVERVIEW_BOUNDS = (-180.0, -85.0511287, 180.0, 85.0511287)
OVERVIEW_ATTRIBUTION = "OpenFreeMap © OpenMapTiles © OpenStreetMap contributors"
DEFAULT_OVERVIEW_TILEJSON = "https://tiles.openfreemap.org/planet"

OVERVIEW_INCLUDED_LAYERS: tuple[str, ...] = (
    "water",
    "waterway",
    "landcover",
    "landuse",
    "park",
    "boundary",
    "transportation",
    "place",
)
OVERVIEW_INCLUDED_LAYER_SET = frozenset(OVERVIEW_INCLUDED_LAYERS)
OVERVIEW_FORBIDDEN_LAYERS = frozenset(
    {
        "poi",
        "housenumber",
        "building",
        "aeroway",
        "aerodrome_label",
        "mountain_peak",
        "transportation_name",
        "water_name",
    }
)
OVERVIEW_POLYGON_MIN_ZOOM_ABOVE_Z2 = frozenset({"landcover", "landuse", "park"})
OVERVIEW_TRANSPORTATION_CLASSES = frozenset({"motorway", "trunk", "primary"})
OVERVIEW_PLACE_CLASSES = frozenset({"continent", "country", "state", "province", "city", "town"})

OVERVIEW_LAYER_ALLOWED_KEYS: dict[str, frozenset[str]] = {
    "water": frozenset({"class", "intermittent"}),
    "waterway": frozenset({"class", "intermittent"}),
    "landcover": frozenset({"class"}),
    "landuse": frozenset({"class"}),
    "park": frozenset({"class"}),
    "boundary": frozenset({"admin_level", "disputed"}),
    "transportation": frozenset({"class"}),
    "place": frozenset({"name", "name:ru", "name:en", "class", "rank"}),
}
OVERVIEW_POLYGON_ONLY_LAYERS = frozenset({"water", "landcover", "landuse", "park"})

# Per-zoom geometry simplification & feature density profile calibrated to keep global z0..z6 in ~1.7-2.2 MiB
# (strictly <= 2.5 MiB) while preserving continents, coastlines, lakes, rivers, borders, highways, and major cities.
# Tuple: (coord_shift, dp_epsilon, min_poly_span, min_line_span)
OVERVIEW_ZOOM_GEOM_PROFILE: dict[int, tuple[int, float, int, int]] = {
    0: (3, 1.0, 2, 2),
    1: (3, 1.0, 2, 2),
    2: (3, 1.2, 4, 3),
    3: (3, 1.5, 6, 4),
    4: (4, 1.8, 8, 5),
    5: (4, 2.2, 12, 8),
    6: (4, 3.0, 18, 12),
}
OVERVIEW_LAYER_MIN_POLY_SPAN: dict[tuple[int, str], int] = {
    (4, "park"): 24,
    (5, "park"): 36,
    (6, "park"): 48,
    (5, "landcover"): 24,
    (6, "landcover"): 32,
    (6, "landuse"): 18,
    (5, "water"): 14,
    (6, "water"): 22,
}
OVERVIEW_MAX_ADMIN_LEVEL_BY_ZOOM: dict[int, int] = {0: 2, 1: 2, 2: 2, 3: 2, 4: 2, 5: 2, 6: 4}
OVERVIEW_ROAD_CLASSES_BY_ZOOM: dict[int, frozenset[str]] = {
    0: frozenset(),
    1: frozenset(),
    2: frozenset(),
    3: frozenset(),
    4: frozenset({"motorway"}),
    5: frozenset({"motorway", "trunk"}),
    6: frozenset({"motorway", "trunk", "primary"}),
}
OVERVIEW_MAX_CITY_RANK_BY_ZOOM: dict[int, int] = {0: -1, 1: 1, 2: 1, 3: 2, 4: 2, 5: 3, 6: 4}
OVERVIEW_MAX_STATE_RANK_BY_ZOOM: dict[int, int] = {0: -1, 1: -1, 2: -1, 3: -1, 4: -1, 5: -1, 6: 1}
OVERVIEW_MAX_COUNTRY_RANK_BY_ZOOM: dict[int, int] = {0: 1, 1: 2, 2: 2, 3: 2, 4: 3, 5: 3, 6: 3}

DEFAULT_SAMPLE_TILES: tuple[tuple[int, int, int], ...] = (
    (0, 0, 0),   # World
    (2, 2, 1),   # Eurasia
    (4, 9, 5),   # Eastern Europe
    (6, 38, 20), # Moscow
    (6, 37, 18), # Saint Petersburg
    (6, 18, 24), # New York
    (6, 56, 25), # Tokyo
    (6, 0, 32),  # Pacific Ocean
)

_LAND_SAMPLE_TILES = frozenset({(0, 0, 0), (2, 2, 1), (4, 9, 5), (6, 38, 20), (6, 37, 18), (6, 18, 24), (6, 56, 25)})
_E7_SCALE = 10_000_000.0
_PMTILES_COMPRESSION_NONE = 1
_PMTILES_COMPRESSION_GZIP = 2
_PMTILES_TILE_TYPE_MVT = 1


class OverviewBasemapError(ValueError):
    pass


@dataclass(frozen=True)
class OverviewVerificationResult:
    path: Path
    size_bytes: int
    max_bytes: int
    sha256: str
    min_zoom: int
    max_zoom: int
    bounds: tuple[float, float, float, float]
    num_addressed_tiles: int
    num_tile_contents: int
    vector_layers: tuple[str, ...]
    attribution: str
    sample_tile_layers: dict[str, dict[str, int]]


def _encode_varint(value: int) -> bytes:
    if value < 0:
        raise OverviewBasemapError(f"Varint must be non-negative, got {value}")
    out = bytearray()
    while True:
        byte = value & 0x7F
        value >>= 7
        if value:
            out.append(byte | 0x80)
        else:
            out.append(byte)
            return bytes(out)


def _decode_varint(buf: bytes, pos: int) -> tuple[int, int]:
    result = 0
    shift = 0
    buf_len = len(buf)
    while True:
        if pos >= buf_len:
            raise OverviewBasemapError("Truncated varint in binary stream")
        b = buf[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if (b & 0x80) == 0:
            return result, pos
        shift += 7
        if shift > 63:
            raise OverviewBasemapError("Varint overflow (> 64 bits)")


def _hilbert_rotate(n: int, x: int, y: int, rx: int, ry: int) -> tuple[int, int]:
    if ry == 0:
        if rx == 1:
            x = n - 1 - x
            y = n - 1 - y
        return y, x
    return x, y


def zxy_to_tileid(z: int, x: int, y: int) -> int:
    """PMTiles v3 Hilbert curve ZXY -> tile_id mapping (pure Python stdlib)."""
    if z < 0 or z > 26:
        raise OverviewBasemapError(f"Zoom {z} out of PMTiles Hilbert range [0, 26]")
    dim = 1 << z
    if x < 0 or x >= dim or y < 0 or y >= dim:
        raise OverviewBasemapError(f"Tile ({z}/{x}/{y}) out of range [0, {dim - 1}]")
    acc = ((1 << (2 * z)) - 1) // 3
    tx, ty = x, y
    d = 0
    s = dim >> 1
    while s > 0:
        rx = 1 if (tx & s) > 0 else 0
        ry = 1 if (ty & s) > 0 else 0
        d += s * s * ((3 * rx) ^ ry)
        tx, ty = _hilbert_rotate(s, tx, ty, rx, ry)
        s >>= 1
    return acc + d


def _decompress_internal(raw: bytes, compression: int) -> bytes:
    if compression == _PMTILES_COMPRESSION_NONE:
        return raw
    if compression == _PMTILES_COMPRESSION_GZIP:
        try:
            return gzip.decompress(raw)
        except OSError as exc:
            raise OverviewBasemapError(f"Failed to gzip-decompress PMTiles section: {exc}") from exc
    raise OverviewBasemapError(f"Unsupported PMTiles compression enum: {compression}")


def decode_pmtiles_directory(raw: bytes) -> list[tuple[int, int, int, int]]:
    """Decode a PMTiles v3 directory into `(tile_id, offset, length, run_length)` entries."""
    pos = 0
    count, pos = _decode_varint(raw, pos)
    tile_ids: list[int] = []
    last_id = 0
    for _ in range(count):
        delta, pos = _decode_varint(raw, pos)
        last_id += delta
        tile_ids.append(last_id)
    run_lengths: list[int] = []
    for _ in range(count):
        rl, pos = _decode_varint(raw, pos)
        run_lengths.append(rl)
    lengths: list[int] = []
    for _ in range(count):
        ln, pos = _decode_varint(raw, pos)
        lengths.append(ln)
    entries: list[tuple[int, int, int, int]] = []
    prev_offset = 0
    prev_length = 0
    for idx in range(count):
        tmp, pos = _decode_varint(raw, pos)
        if idx > 0 and tmp == 0:
            offset = prev_offset + prev_length
        else:
            if tmp == 0:
                raise OverviewBasemapError("Invalid zero offset for first PMTiles directory entry")
            offset = tmp - 1
        length = lengths[idx]
        entries.append((tile_ids[idx], offset, length, run_lengths[idx]))
        prev_offset = offset
        prev_length = length
    if pos != len(raw):
        raise OverviewBasemapError(f"Trailing bytes in PMTiles directory: {len(raw) - pos}")
    return entries


def _find_in_directory(
    entries: Sequence[tuple[int, int, int, int]], tile_id: int
) -> tuple[int, int, int, int] | None:
    lo = 0
    hi = len(entries) - 1
    while lo <= hi:
        mid = (lo + hi) // 2
        entry_id = entries[mid][0]
        if tile_id < entry_id:
            hi = mid - 1
        elif tile_id > entry_id:
            lo = mid + 1
        else:
            return entries[mid]
    if hi >= 0:
        cand = entries[hi]
        # Leaf directory pointer (run_length == 0) or matching run [entry_id, entry_id + run_length)
        if cand[3] == 0 or tile_id < cand[0] + cand[3]:
            return cand
    return None


def _skip_protobuf_field(buf: bytes, pos: int, wire_type: int) -> int:
    if wire_type == 0:  # varint
        _, pos = _decode_varint(buf, pos)
        return pos
    if wire_type == 1:  # 64-bit
        if pos + 8 > len(buf):
            raise OverviewBasemapError("Truncated 64-bit protobuf field in MVT")
        return pos + 8
    if wire_type == 2:  # length-delimited
        length, pos = _decode_varint(buf, pos)
        if pos + length > len(buf):
            raise OverviewBasemapError("Truncated length-delimited protobuf field in MVT")
        return pos + length
    if wire_type == 5:  # 32-bit
        if pos + 4 > len(buf):
            raise OverviewBasemapError("Truncated 32-bit protobuf field in MVT")
        return pos + 4
    raise OverviewBasemapError(f"Unsupported protobuf wire type {wire_type} in MVT")


def inspect_mvt_layers(mvt_bytes: bytes) -> dict[str, int]:
    """Parse raw (uncompressed) MVT v2 protobuf into `{layer_name: feature_count}` using stdlib only."""
    layers: dict[str, int] = {}
    pos = 0
    end = len(mvt_bytes)
    while pos < end:
        key, pos = _decode_varint(mvt_bytes, pos)
        field_num = key >> 3
        wire_type = key & 0x7
        if field_num == 3 and wire_type == 2:
            layer_len, pos = _decode_varint(mvt_bytes, pos)
            if pos + layer_len > end:
                raise OverviewBasemapError("Truncated MVT Layer message")
            layer_buf = mvt_bytes[pos : pos + layer_len]
            pos += layer_len
            lpos = 0
            lend = len(layer_buf)
            layer_name: str | None = None
            feature_count = 0
            while lpos < lend:
                lkey, lpos = _decode_varint(layer_buf, lpos)
                lfield = lkey >> 3
                lwire = lkey & 0x7
                if lfield == 1 and lwire == 2:
                    nlen, lpos = _decode_varint(layer_buf, lpos)
                    if lpos + nlen > lend:
                        raise OverviewBasemapError("Truncated MVT Layer.name")
                    layer_name = layer_buf[lpos : lpos + nlen].decode("utf-8")
                    lpos += nlen
                elif lfield == 2 and lwire == 2:
                    flen, lpos = _decode_varint(layer_buf, lpos)
                    if lpos + flen > lend:
                        raise OverviewBasemapError("Truncated MVT Layer.feature")
                    feature_count += 1
                    lpos += flen
                else:
                    lpos = _skip_protobuf_field(layer_buf, lpos, lwire)
            if not layer_name:
                raise OverviewBasemapError("MVT Layer missing required name field")
            layers[layer_name] = layers.get(layer_name, 0) + feature_count
        else:
            pos = _skip_protobuf_field(mvt_bytes, pos, wire_type)
    return layers


class PMTilesV3Reader:
    """Minimal stdlib PMTiles v3 reader supporting root/leaf directories and JSON metadata."""

    def __init__(self, path: Path) -> None:
        self.path = path
        self.info = validate_pmtiles_v3(path)
        self._data = path.read_bytes()
        unpacked = struct.unpack_from(PMTILES_HEADER_FMT, self._data, 0)
        self.root_dir_offset = unpacked[2]
        self.root_dir_length = unpacked[3]
        self.json_meta_offset = unpacked[4]
        self.json_meta_length = unpacked[5]
        self.leaf_dirs_offset = unpacked[6]
        self.leaf_dirs_length = unpacked[7]
        self.tile_data_offset = unpacked[8]
        self.tile_data_length = unpacked[9]
        self.num_addressed_tiles = unpacked[10]
        self.num_tile_entries = unpacked[11]
        self.num_tile_contents = unpacked[12]
        self.internal_compression = unpacked[14]
        self.tile_compression = unpacked[15]
        self.tile_type = unpacked[16]

        raw_root = self._data[self.root_dir_offset : self.root_dir_offset + self.root_dir_length]
        self._root_entries = decode_pmtiles_directory(
            _decompress_internal(raw_root, self.internal_compression)
        )
        self._leaf_cache: dict[tuple[int, int], list[tuple[int, int, int, int]]] = {}

    def read_metadata(self) -> dict[str, Any]:
        if self.json_meta_length == 0:
            return {}
        raw_meta = self._data[self.json_meta_offset : self.json_meta_offset + self.json_meta_length]
        decoded = _decompress_internal(raw_meta, self.internal_compression)
        try:
            obj = json.loads(decoded.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            raise OverviewBasemapError(f"Invalid PMTiles JSON metadata: {exc}") from exc
        if not isinstance(obj, dict):
            raise OverviewBasemapError("PMTiles JSON metadata must be a JSON object")
        return obj

    def get_tile(self, z: int, x: int, y: int) -> bytes | None:
        tile_id = zxy_to_tileid(z, x, y)
        entries = self._root_entries
        for _depth in range(4):
            match = _find_in_directory(entries, tile_id)
            if match is None:
                return None
            _entry_id, offset, length, run_length = match
            if run_length > 0:
                start = self.tile_data_offset + offset
                end = start + length
                if end > self.tile_data_offset + self.tile_data_length:
                    raise OverviewBasemapError(f"Tile ({z}/{x}/{y}) slice [{start}, {end}) out of bounds")
                payload = self._data[start:end]
                return _decompress_internal(payload, self.tile_compression)
            # Leaf directory lookup
            leaf_key = (offset, length)
            if leaf_key not in self._leaf_cache:
                lstart = self.leaf_dirs_offset + offset
                lend = lstart + length
                if lend > self.leaf_dirs_offset + self.leaf_dirs_length:
                    raise OverviewBasemapError(f"Leaf directory slice [{lstart}, {lend}) out of bounds")
                raw_leaf = self._data[lstart:lend]
                self._leaf_cache[leaf_key] = decode_pmtiles_directory(
                    _decompress_internal(raw_leaf, self.internal_compression)
                )
            entries = self._leaf_cache[leaf_key]
        raise OverviewBasemapError(f"PMTiles leaf directory nesting exceeded depth 4 for ({z}/{x}/{y})")


def verify_world_overview_pmtiles(
    path: Path,
    *,
    max_bytes: int = MAX_OVERVIEW_PMTILES_BYTES,
    sample_tiles: Sequence[tuple[int, int, int]] = DEFAULT_SAMPLE_TILES,
) -> OverviewVerificationResult:
    try:
        reader = PMTilesV3Reader(path)
    except PMTilesError as exc:
        raise OverviewBasemapError(str(exc)) from exc

    info = reader.info
    if info.size_bytes <= 0 or info.size_bytes > max_bytes:
        raise OverviewBasemapError(
            f"Overview PMTiles size {info.size_bytes} bytes exceeds hard ceiling {max_bytes} bytes (2.5 MiB)"
        )
    if info.min_zoom != OVERVIEW_MIN_ZOOM or info.max_zoom != OVERVIEW_MAX_ZOOM:
        raise OverviewBasemapError(
            f"Overview PMTiles zoom range [{info.min_zoom}, {info.max_zoom}] != [{OVERVIEW_MIN_ZOOM}, {OVERVIEW_MAX_ZOOM}]"
        )
    if info.tile_type != _PMTILES_TILE_TYPE_MVT:
        raise OverviewBasemapError(f"Overview PMTiles tile_type={info.tile_type}, expected MVT (1)")
    if info.tile_compression != _PMTILES_COMPRESSION_GZIP:
        raise OverviewBasemapError(f"Overview PMTiles tile_compression={info.tile_compression}, expected GZIP (2)")

    bbox = info.bbox
    if bbox.min_lon > -179.9 or bbox.max_lon < 179.9 or bbox.min_lat > -85.0 or bbox.max_lat < 85.0:
        raise OverviewBasemapError(
            f"Overview PMTiles bounds {bbox.as_csv()} do not cover global Web Mercator extent"
        )
    if info.num_addressed_tiles != OVERVIEW_TOTAL_TILES:
        raise OverviewBasemapError(
            f"Overview PMTiles num_addressed_tiles={info.num_addressed_tiles}, expected {OVERVIEW_TOTAL_TILES} (all z0..z6)"
        )

    metadata = reader.read_metadata()
    attribution = str(metadata.get("attribution") or "")
    if "© OpenStreetMap contributors" not in attribution:
        raise OverviewBasemapError(
            f"Overview PMTiles metadata attribution must credit '© OpenStreetMap contributors', got {attribution!r}"
        )

    raw_layers = metadata.get("vector_layers")
    if not isinstance(raw_layers, list) or not raw_layers:
        raise OverviewBasemapError("Overview PMTiles metadata missing non-empty vector_layers list")
    layer_ids: list[str] = []
    for entry in raw_layers:
        if not isinstance(entry, dict) or not isinstance(entry.get("id"), str):
            raise OverviewBasemapError(f"Invalid vector_layers entry in PMTiles metadata: {entry!r}")
        lid = entry["id"]
        if lid in OVERVIEW_FORBIDDEN_LAYERS:
            raise OverviewBasemapError(f"Forbidden stripped layer declared in overview metadata: {lid!r}")
        if lid not in OVERVIEW_INCLUDED_LAYER_SET:
            raise OverviewBasemapError(f"Unexpected non-overview layer declared in metadata: {lid!r}")
        layer_ids.append(lid)

    missing_core = [lid for lid in ("water", "boundary", "place") if lid not in layer_ids]
    if missing_core:
        raise OverviewBasemapError(f"Overview PMTiles metadata missing core layers: {missing_core}")

    checked_samples: dict[str, dict[str, int]] = {}
    for z, x, y in sample_tiles:
        tile_bytes = reader.get_tile(z, x, y)
        if tile_bytes is None:
            raise OverviewBasemapError(f"Sample tile {z}/{x}/{y} missing from overview archive")
        tile_layers = inspect_mvt_layers(tile_bytes)
        bad_layers = sorted(set(tile_layers) - OVERVIEW_INCLUDED_LAYER_SET)
        if bad_layers:
            raise OverviewBasemapError(f"Sample tile {z}/{x}/{y} contains forbidden/unexpected layers: {bad_layers}")
        if (z, x, y) in _LAND_SAMPLE_TILES and sum(tile_layers.values()) == 0:
            raise OverviewBasemapError(f"Land sample tile {z}/{x}/{y} has zero vector features")
        checked_samples[f"{z}/{x}/{y}"] = tile_layers

    return OverviewVerificationResult(
        path=path,
        size_bytes=info.size_bytes,
        max_bytes=max_bytes,
        sha256=info.sha256,
        min_zoom=info.min_zoom,
        max_zoom=info.max_zoom,
        bounds=(bbox.min_lon, bbox.min_lat, bbox.max_lon, bbox.max_lat),
        num_addressed_tiles=info.num_addressed_tiles,
        num_tile_contents=reader.num_tile_contents,
        vector_layers=tuple(layer_ids),
        attribution=attribution,
        sample_tile_layers=checked_samples,
    )


def _pb_varint_field(field_num: int, val: int) -> bytes:
    return _encode_varint((field_num << 3) | 0) + _encode_varint(val)


def _pb_bytes_field(field_num: int, payload: bytes) -> bytes:
    return _encode_varint((field_num << 3) | 2) + _encode_varint(len(payload)) + payload


def _encode_synthetic_mvt_tile(layer_names: Sequence[str] = OVERVIEW_INCLUDED_LAYERS) -> bytes:
    """Encode a minimal, spec-valid MVT v2 protobuf containing one point feature per layer."""
    out = bytearray()
    # Feature: id=1 (field 1 varint), type=POINT=1 (field 3 varint), geometry=[9, 0, 0] (MoveTo(0,0), field 4 packed)
    geom = _encode_varint(9) + _encode_varint(0) + _encode_varint(0)
    feature = _pb_varint_field(1, 1) + _pb_varint_field(3, 1) + _pb_bytes_field(4, geom)
    for name in layer_names:
        layer = (
            _pb_varint_field(15, 2)
            + _pb_bytes_field(1, name.encode("utf-8"))
            + _pb_bytes_field(2, feature)
            + _pb_varint_field(5, 4096)
        )
        out.extend(_pb_bytes_field(3, layer))
    return bytes(out)


def write_offline_fixture_overview_pmtiles(
    out_path: Path,
    *,
    layer_names: Sequence[str] = OVERVIEW_INCLUDED_LAYERS,
    max_zoom: int = OVERVIEW_MAX_ZOOM,
    attribution: str = OVERVIEW_ATTRIBUTION,
    bounds: tuple[float, float, float, float] = OVERVIEW_BOUNDS,
    extra_padding_bytes: int = 0,
) -> OverviewVerificationResult | Path:
    """Write a deterministic offline-fixture PMTiles v3 global z0..max_zoom archive using stdlib only."""
    total_tiles = sum(4**z for z in range(0, max_zoom + 1))
    mvt_raw = _encode_synthetic_mvt_tile(layer_names)
    tile_payload = gzip.compress(mvt_raw, mtime=0)
    if extra_padding_bytes > 0:
        # Append deterministic incompressible-like padding as an extra unreferenced tail inside tile_data
        # only when tests explicitly request an oversized fixture.
        tile_data = tile_payload + os.urandom(extra_padding_bytes)
    else:
        tile_data = tile_payload

    # Single run covering [0, total_tiles) pointing to offset=0, length=len(tile_payload)
    root_dir_raw = (
        _encode_varint(1)
        + _encode_varint(0)
        + _encode_varint(total_tiles)
        + _encode_varint(len(tile_payload))
        + _encode_varint(1)
    )
    root_dir_gz = gzip.compress(root_dir_raw, mtime=0)

    metadata = {
        "name": "traverse-world-overview-z0-z6",
        "description": "TraVerse global z0-z6 overview basemap (offline fixture)",
        "format": "pbf",
        "attribution": attribution,
        "vector_layers": [
            {"id": lid, "minzoom": 0, "maxzoom": max_zoom, "fields": {}} for lid in layer_names
        ],
    }
    meta_gz = gzip.compress(
        json.dumps(metadata, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8"),
        mtime=0,
    )

    root_dir_offset = PMTILES_HEADER_SIZE
    json_meta_offset = root_dir_offset + len(root_dir_gz)
    leaf_dirs_offset = json_meta_offset + len(meta_gz)
    tile_data_offset = leaf_dirs_offset

    header = struct.pack(
        PMTILES_HEADER_FMT,
        PMTILES_MAGIC,
        PMTILES_SPEC_VERSION,
        root_dir_offset,
        len(root_dir_gz),
        json_meta_offset,
        len(meta_gz),
        leaf_dirs_offset,
        0,
        tile_data_offset,
        len(tile_data),
        total_tiles,
        1,
        1,
        1,
        _PMTILES_COMPRESSION_GZIP,
        _PMTILES_COMPRESSION_GZIP,
        _PMTILES_TILE_TYPE_MVT,
        0,
        max_zoom,
        int(round(bounds[0] * _E7_SCALE)),
        int(round(bounds[1] * _E7_SCALE)),
        int(round(bounds[2] * _E7_SCALE)),
        int(round(bounds[3] * _E7_SCALE)),
        2,
        0,
        round(20.0 * _E7_SCALE),
    )

    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = out_path.with_suffix(out_path.suffix + ".tmp")
    with open(tmp_path, "wb") as f:
        f.write(header)
        f.write(root_dir_gz)
        f.write(meta_gz)
        f.write(tile_data)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp_path, out_path)
    return out_path


def _extract_pb_value(val_msg: Any) -> Any:
    if val_msg.HasField("string_value"):
        return val_msg.string_value
    if val_msg.HasField("int_value"):
        return val_msg.int_value
    if val_msg.HasField("sint_value"):
        return val_msg.sint_value
    if val_msg.HasField("uint_value"):
        return val_msg.uint_value
    if val_msg.HasField("double_value"):
        return val_msg.double_value
    if val_msg.HasField("float_value"):
        return val_msg.float_value
    if val_msg.HasField("bool_value"):
        return val_msg.bool_value
    return None


def _value_dedup_key(val_msg: Any) -> tuple[str, Any]:
    if val_msg.HasField("string_value"):
        return ("s", val_msg.string_value)
    if val_msg.HasField("int_value"):
        return ("i", val_msg.int_value)
    if val_msg.HasField("sint_value"):
        return ("si", val_msg.sint_value)
    if val_msg.HasField("uint_value"):
        return ("u", val_msg.uint_value)
    if val_msg.HasField("double_value"):
        return ("d", val_msg.double_value)
    if val_msg.HasField("float_value"):
        return ("f", val_msg.float_value)
    if val_msg.HasField("bool_value"):
        return ("b", val_msg.bool_value)
    return ("none", None)


def _zigzag_decode(n: int) -> int:
    return (n >> 1) ^ -(n & 1)


def _zigzag_encode(n: int) -> int:
    return (n << 1) ^ (n >> 31)


def _dp_simplify_points(pts: Sequence[tuple[int, int]], eps_sq: float) -> list[tuple[int, int]]:
    """Iterative Ramer-Douglas-Peucker simplification on integer MVT tile coordinates."""
    if len(pts) <= 2 or eps_sq <= 0.0:
        return list(pts)
    keep = [False] * len(pts)
    keep[0] = True
    keep[-1] = True
    stack = [(0, len(pts) - 1)]
    while stack:
        s, e = stack.pop()
        x1, y1 = pts[s]
        x2, y2 = pts[e]
        dx = x2 - x1
        dy = y2 - y1
        len_sq = dx * dx + dy * dy
        max_d2 = -1.0
        best_idx = -1
        for i in range(s + 1, e):
            px, py = pts[i]
            if len_sq == 0:
                d2 = float((px - x1) ** 2 + (py - y1) ** 2)
            else:
                num = (px - x1) * dy - (py - y1) * dx
                d2 = (num * num) / len_sq
            if d2 > max_d2:
                max_d2 = d2
                best_idx = i
        if max_d2 > eps_sq and best_idx != -1:
            keep[best_idx] = True
            stack.append((s, best_idx))
            stack.append((best_idx, e))
    return [p for p, k in zip(pts, keep) if k]


def _simplify_mvt_geometry(
    geom: Sequence[int],
    geom_type: int,
    *,
    shift: int,
    dp_eps: float,
    min_poly_span: int,
    min_line_span: int,
) -> list[int]:
    """Decode MVT geometry, quantize by `>> shift`, simplify with DP, prune sub-pixel shapes, and re-encode."""
    if not geom:
        return []
    parts: list[tuple[list[tuple[int, int]], bool]] = []
    idx = 0
    n = len(geom)
    cx = cy = 0
    cur: list[tuple[int, int]] = []
    while idx < n:
        cint = geom[idx]
        idx += 1
        cmd = cint & 0x7
        cnt = cint >> 3
        if cmd == 1:  # MoveTo
            if cur:
                parts.append((cur, False))
                cur = []
            for _ in range(cnt):
                if idx + 1 >= n:
                    return []
                cx += _zigzag_decode(geom[idx])
                cy += _zigzag_decode(geom[idx + 1])
                idx += 2
                cur.append((cx >> shift, cy >> shift))
        elif cmd == 2:  # LineTo
            for _ in range(cnt):
                if idx + 1 >= n:
                    return []
                cx += _zigzag_decode(geom[idx])
                cy += _zigzag_decode(geom[idx + 1])
                idx += 2
                pt = (cx >> shift, cy >> shift)
                if not cur or pt != cur[-1]:
                    cur.append(pt)
        elif cmd == 7:  # ClosePath
            if cur:
                parts.append((cur, True))
                cur = []
        else:
            return []
    if cur:
        parts.append((cur, False))

    eps_sq = dp_eps * dp_eps
    kept_parts: list[tuple[list[tuple[int, int]], bool]] = []
    for pts, closed in parts:
        if geom_type == 1:  # POINT
            if pts:
                kept_parts.append((pts, False))
            continue
        xs = [p[0] for p in pts]
        ys = [p[1] for p in pts]
        span = max(max(xs) - min(xs), max(ys) - min(ys))
        if geom_type == 3:  # POLYGON
            if span < min_poly_span or len(pts) < 3:
                continue
            if len(pts) > 4 and dp_eps > 0.0:
                p0 = pts[0]
                far_i = max(
                    range(1, len(pts)),
                    key=lambda i: (pts[i][0] - p0[0]) ** 2 + (pts[i][1] - p0[1]) ** 2,
                )
                s1 = _dp_simplify_points(pts[: far_i + 1], eps_sq)
                s2 = _dp_simplify_points(pts[far_i:] + [p0], eps_sq)
                pts = s1[:-1] + s2[:-1]
            dedup: list[tuple[int, int]] = []
            for p in pts:
                if not dedup or p != dedup[-1]:
                    dedup.append(p)
            if len(dedup) > 1 and dedup[-1] == dedup[0]:
                dedup.pop()
            if len(dedup) < 3:
                continue
            area2 = 0
            for i in range(len(dedup)):
                x1, y1 = dedup[i]
                x2, y2 = dedup[(i + 1) % len(dedup)]
                area2 += x1 * y2 - x2 * y1
            if area2 == 0:
                continue
            kept_parts.append((dedup, True))
        elif geom_type == 2:  # LINESTRING
            if span < min_line_span or len(pts) < 2:
                continue
            if len(pts) > 2 and dp_eps > 0.0:
                pts = _dp_simplify_points(pts, eps_sq)
            dedup_line: list[tuple[int, int]] = []
            for p in pts:
                if not dedup_line or p != dedup_line[-1]:
                    dedup_line.append(p)
            if len(dedup_line) < 2:
                continue
            kept_parts.append((dedup_line, False))

    if not kept_parts:
        return []

    out: list[int] = []
    px = py = 0
    for pts, closed in kept_parts:
        if geom_type == 1:
            out.append((len(pts) << 3) | 1)
            for x, y in pts:
                out.append(_zigzag_encode(x - px))
                out.append(_zigzag_encode(y - py))
                px, py = x, y
        else:
            x0, y0 = pts[0]
            out.append((1 << 3) | 1)
            out.append(_zigzag_encode(x0 - px))
            out.append(_zigzag_encode(y0 - py))
            px, py = x0, y0
            rest = pts[1:]
            out.append((len(rest) << 3) | 2)
            for x, y in rest:
                out.append(_zigzag_encode(x - px))
                out.append(_zigzag_encode(y - py))
                px, py = x, y
            if closed:
                out.append((1 << 3) | 7)
    return out


def filter_mvt_tile_for_overview(
    raw_mvt: bytes,
    zoom: int,
    *,
    quantize_shift: int | None = None,
    max_place_rank_z5_z6: int | None = None,
    keep_parks_at_z6: bool = True,
) -> bytes:
    """Filter and simplify an OpenMapTiles MVT protobuf tile for the global z0-z6 overview basemap.

    Strips non-overview layers, filters features by class/admin_level/rank/zoom, drops point label
    centroids on polygon fill layers, simplifies/quantizes geometry, strips non-allowlisted tag keys
    (removing 50+ unused `name:*` locale tags), and compacts per-layer `keys`/`values` string tables.
    """
    from mapbox_vector_tile.Mapbox import vector_tile_pb2

    src_tile = vector_tile_pb2.tile.FromString(raw_mvt)
    dst_tile = vector_tile_pb2.tile()
    prof_shift, dp_eps, min_poly, min_line = OVERVIEW_ZOOM_GEOM_PROFILE.get(zoom, (4, 1.5, 6, 4))
    use_shift = prof_shift if quantize_shift is None else quantize_shift

    for src_layer in src_tile.layers:
        lname = src_layer.name
        if lname not in OVERVIEW_INCLUDED_LAYER_SET:
            continue
        if lname in OVERVIEW_POLYGON_MIN_ZOOM_ABOVE_Z2 and zoom <= 2:
            continue
        if lname == "park" and zoom >= 6 and not keep_parks_at_z6:
            continue

        allowed_keys = OVERVIEW_LAYER_ALLOWED_KEYS[lname]
        src_keys = list(src_layer.keys)
        src_vals = list(src_layer.values)

        new_keys: list[str] = []
        key_to_idx: dict[str, int] = {}
        new_vals: list[Any] = []
        val_to_idx: dict[tuple[str, Any], int] = {}
        kept_features: list[tuple[int, list[int], list[int]]] = []

        src_extent = src_layer.extent or 4096
        eff_shift = use_shift if (use_shift > 0 and src_extent >= (128 << use_shift)) else 0
        layer_min_poly = OVERVIEW_LAYER_MIN_POLY_SPAN.get((zoom, lname), min_poly)

        for feat in src_layer.features:
            if lname in OVERVIEW_POLYGON_ONLY_LAYERS and feat.type != 3:
                continue

            raw_tags = feat.tags
            attrs: dict[str, tuple[Any, Any]] = {}
            for i in range(0, len(raw_tags) - 1, 2):
                k_idx = raw_tags[i]
                v_idx = raw_tags[i + 1]
                if k_idx < len(src_keys) and v_idx < len(src_vals):
                    k = src_keys[k_idx]
                    v_msg = src_vals[v_idx]
                    attrs[k] = (_extract_pb_value(v_msg), v_msg)

            if lname == "boundary":
                admin_level = attrs.get("admin_level", (None, None))[0]
                maritime = attrs.get("maritime", (0, None))[0]
                if maritime == 1:
                    continue
                max_al = OVERVIEW_MAX_ADMIN_LEVEL_BY_ZOOM.get(zoom, 4)
                if admin_level is not None and admin_level > max_al:
                    continue
            elif lname == "transportation":
                cls = attrs.get("class", (None, None))[0]
                allowed_roads = OVERVIEW_ROAD_CLASSES_BY_ZOOM.get(zoom, OVERVIEW_TRANSPORTATION_CLASSES)
                if cls not in allowed_roads:
                    continue
            elif lname == "place":
                cls = attrs.get("class", (None, None))[0]
                if cls not in OVERVIEW_PLACE_CLASSES:
                    continue
                rk_raw = attrs.get("rank", (None, None))[0]
                rk = rk_raw if isinstance(rk_raw, (int, float)) else 99
                if cls == "country":
                    max_crk = OVERVIEW_MAX_COUNTRY_RANK_BY_ZOOM.get(zoom, 4)
                    if rk > max_crk:
                        continue
                elif cls in ("state", "province"):
                    max_srk = OVERVIEW_MAX_STATE_RANK_BY_ZOOM.get(zoom, -1)
                    if max_srk < 0 or rk > max_srk:
                        continue
                elif cls in ("city", "town"):
                    if cls == "town":
                        continue
                    max_rk = (
                        max_place_rank_z5_z6
                        if (max_place_rank_z5_z6 is not None and zoom >= 5)
                        else OVERVIEW_MAX_CITY_RANK_BY_ZOOM.get(zoom, 4)
                    )
                    if max_rk < 0 or rk > max_rk:
                        continue

            new_geom = _simplify_mvt_geometry(
                feat.geometry,
                feat.type,
                shift=eff_shift,
                dp_eps=dp_eps,
                min_poly_span=layer_min_poly,
                min_line_span=min_line,
            )
            if not new_geom:
                continue

            remapped_attrs: list[tuple[str, Any]] = []
            base_name_val = attrs.get("name", (None, None))[0] if lname == "place" else None
            for k in sorted(allowed_keys):
                if k in attrs:
                    if lname == "place" and k == "name:en" and base_name_val is not None and attrs[k][0] == base_name_val:
                        continue
                    remapped_attrs.append((k, attrs[k][1]))
                elif lname == "place" and k == "name:en" and "name_en" in attrs:
                    if base_name_val is None or attrs["name_en"][0] != base_name_val:
                        remapped_attrs.append(("name:en", attrs["name_en"][1]))

            new_tags: list[int] = []
            for k, v_msg in remapped_attrs:
                ki = key_to_idx.get(k)
                if ki is None:
                    ki = len(new_keys)
                    key_to_idx[k] = ki
                    new_keys.append(k)
                vkey = _value_dedup_key(v_msg)
                vi = val_to_idx.get(vkey)
                if vi is None:
                    vi = len(new_vals)
                    val_to_idx[vkey] = vi
                    new_vals.append(v_msg)
                new_tags.append(ki)
                new_tags.append(vi)

            kept_features.append((feat.type, new_tags, new_geom))

        if not kept_features:
            continue

        dst_layer = dst_tile.layers.add()
        dst_layer.version = src_layer.version or 2
        dst_layer.name = lname
        dst_layer.extent = src_extent >> eff_shift
        dst_layer.keys.extend(new_keys)
        for v_msg in new_vals:
            dst_layer.values.add().CopyFrom(v_msg)
        for ftype, new_tags, new_geom in kept_features:
            dst_feat = dst_layer.features.add()
            dst_feat.type = ftype
            dst_feat.tags.extend(new_tags)
            dst_feat.geometry.extend(new_geom)

    return dst_tile.SerializeToString()


def _download_cached(url: str, path: Path, *, retries: int = 4) -> Path:
    if path.is_file():
        return path
    path.parent.mkdir(parents=True, exist_ok=True)
    request = Request(
        url,
        headers={"User-Agent": "TraVerse-WorldOverview/1 (github.com/iiiivaska/TraVerse)"},
    )
    last_exc: Exception | None = None
    for attempt in range(retries):
        with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as tmp:
            tmp_path = Path(tmp.name)
            try:
                with urlopen(request, timeout=60) as resp:
                    shutil.copyfileobj(resp, tmp)
                tmp.close()
                try:
                    os.link(tmp.name, path)
                except FileExistsError:
                    pass
                return path
            except HTTPError as exc:
                last_exc = exc
                if 400 <= exc.code < 500 and exc.code != 429:
                    raise
            except (URLError, TimeoutError, http.client.HTTPException, OSError) as exc:
                last_exc = exc
            finally:
                tmp_path.unlink(missing_ok=True)
        if attempt + 1 < retries:
            time.sleep(1.0 * (attempt + 1))
    assert last_exc is not None
    raise last_exc


def build_live_world_overview_pmtiles(
    out_path: Path,
    *,
    cache_dir: Path,
    tilejson_url: str = DEFAULT_OVERVIEW_TILEJSON,
    max_bytes: int = MAX_OVERVIEW_PMTILES_BYTES,
    quantize_shift: int | None = None,
    z5_z6_quantize_shift: int | None = None,
    max_place_rank_z5_z6: int | None = None,
    keep_parks_at_z6: bool = True,
    workers: int = 16,
    manifest_out: Path | None = None,
) -> OverviewVerificationResult:
    """Fetch OpenFreeMap z0..z6 tiles, strip/compact layers, write PMTiles v3, and verify <= 2.5 MiB."""
    from pmtiles.tile import Compression, TileType
    from pmtiles.writer import write

    tilejson_path = _download_cached(tilejson_url, cache_dir / "tilejson.json")
    tilejson = json.loads(tilejson_path.read_text(encoding="utf-8"))
    template = tilejson["tiles"][0]
    cache_key = hashlib.sha256(template.encode("utf-8")).hexdigest()[:16]

    tile_specs: list[tuple[int, int, int, int]] = []
    for z in range(OVERVIEW_MIN_ZOOM, OVERVIEW_MAX_ZOOM + 1):
        dim = 1 << z
        for x in range(dim):
            for y in range(dim):
                tile_specs.append((zxy_to_tileid(z, x, y), z, x, y))
    tile_specs.sort(key=lambda item: item[0])

    def fetch_and_filter(item: tuple[int, int, int, int]) -> tuple[int, bytes]:
        tile_id, z, x, y = item
        rel = f"{z}/{x}/{y}.pbf"
        raw_path = _download_cached(template.format(z=z, x=x, y=y), cache_dir / cache_key / rel)
        raw = raw_path.read_bytes()
        if raw.startswith(b"\x1f\x8b"):
            raw = gzip.decompress(raw)
        shift = z5_z6_quantize_shift if (z5_z6_quantize_shift is not None and z >= 5) else quantize_shift
        filtered = filter_mvt_tile_for_overview(
            raw,
            z,
            quantize_shift=shift,
            max_place_rank_z5_z6=max_place_rank_z5_z6,
            keep_parks_at_z6=keep_parks_at_z6,
        )
        return tile_id, gzip.compress(filtered, compresslevel=9, mtime=0)

    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_out = out_path.with_suffix(out_path.suffix + ".tmp")

    vector_layers_meta = [
        {
            "id": l["id"],
            "minzoom": max(OVERVIEW_MIN_ZOOM, 3 if l["id"] in OVERVIEW_POLYGON_MIN_ZOOM_ABOVE_Z2 else 0),
            "maxzoom": OVERVIEW_MAX_ZOOM,
            "fields": {
                k: v
                for k, v in (l.get("fields") or {}).items()
                if k in OVERVIEW_LAYER_ALLOWED_KEYS.get(l["id"], frozenset())
            },
        }
        for l in tilejson.get("vector_layers", [])
        if l.get("id") in OVERVIEW_INCLUDED_LAYER_SET
    ]

    try:
        with write(tmp_out) as writer, ThreadPoolExecutor(max_workers=workers) as pool:
            for tile_id, payload in pool.map(fetch_and_filter, tile_specs):
                writer.write_tile(tile_id, payload)
            header = {
                "min_lon_e7": int(round(OVERVIEW_BOUNDS[0] * _E7_SCALE)),
                "min_lat_e7": int(round(OVERVIEW_BOUNDS[1] * _E7_SCALE)),
                "max_lon_e7": int(round(OVERVIEW_BOUNDS[2] * _E7_SCALE)),
                "max_lat_e7": int(round(OVERVIEW_BOUNDS[3] * _E7_SCALE)),
                "center_lon_e7": 0,
                "center_lat_e7": int(round(20.0 * _E7_SCALE)),
                "center_zoom": 2,
                "tile_type": TileType.MVT,
                "tile_compression": Compression.GZIP,
            }
            writer.finalize(
                header,
                {
                    "name": "traverse-world-overview-z0-z6",
                    "description": "TraVerse global z0-z6 overview vector basemap",
                    "format": "pbf",
                    "attribution": OVERVIEW_ATTRIBUTION,
                    "source": template,
                    "vector_layers": vector_layers_meta,
                },
            )
        result = verify_world_overview_pmtiles(tmp_out, max_bytes=max_bytes)
        os.replace(tmp_out, out_path)
    except Exception:
        tmp_out.unlink(missing_ok=True)
        raise

    # Re-verify at final path so result.path matches out_path
    final_result = verify_world_overview_pmtiles(out_path, max_bytes=max_bytes)
    if manifest_out is not None:
        manifest_payload = {
            "schema_version": 1,
            "asset": out_path.name,
            "size_bytes": final_result.size_bytes,
            "max_bytes": final_result.max_bytes,
            "sha256": final_result.sha256,
            "min_zoom": final_result.min_zoom,
            "max_zoom": final_result.max_zoom,
            "bounds": list(final_result.bounds),
            "num_addressed_tiles": final_result.num_addressed_tiles,
            "num_tile_contents": final_result.num_tile_contents,
            "vector_layers": list(final_result.vector_layers),
            "source_tilejson": tilejson_url,
            "source_tiles_template": template,
            "attribution": final_result.attribution,
            "license": "ODbL-1.0 (OpenStreetMap data) / BSD-3-Clause & CC-BY-4.0 (OpenMapTiles schema) / OpenFreeMap",
        }
        manifest_out.parent.mkdir(parents=True, exist_ok=True)
        manifest_out.write_text(
            json.dumps(manifest_payload, indent=2, ensure_ascii=False) + "\n",
            encoding="utf-8",
        )
    return final_result
