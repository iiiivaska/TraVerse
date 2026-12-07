from __future__ import annotations

import hashlib
import json
import os
import shutil
import struct
import subprocess
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from region_pack_builder.epoch import BBox, EpochConfigError, sha256_file

PMTILES_MAGIC = b"PMTiles"
PMTILES_SPEC_VERSION = 3
PMTILES_HEADER_FMT = "<7sB11Q6B4iB2i"
PMTILES_HEADER_SIZE = struct.calcsize(PMTILES_HEADER_FMT)
_E7_SCALE = 10_000_000.0


class PMTilesError(ValueError):
    pass


@dataclass(frozen=True)
class PMTilesInfo:
    path: Path
    size_bytes: int
    sha256: str
    spec_version: int
    min_zoom: int
    max_zoom: int
    center_zoom: int
    bbox: BBox
    tile_type: int
    internal_compression: int
    tile_compression: int
    num_addressed_tiles: int


def _encode_varint(value: int) -> bytes:
    if value < 0:
        raise PMTilesError("Varint value must be non-negative")
    out = bytearray()
    while True:
        byte = value & 0x7F
        value >>= 7
        if value:
            out.append(byte | 0x80)
        else:
            out.append(byte)
            return bytes(out)


def _check_section(name: str, offset: int, length: int, file_size: int) -> None:
    if length == 0:
        return
    if offset < PMTILES_HEADER_SIZE:
        raise PMTilesError(f"PMTiles {name} offset {offset} overlaps 127-byte header")
    if offset + length > file_size:
        raise PMTilesError(
            f"PMTiles {name} [{offset}, {offset + length}) exceeds file size {file_size}"
        )


def validate_pmtiles_v3(path: Path, *, expected_bbox: BBox | None = None) -> PMTilesInfo:
    if not path.is_file() or path.is_symlink():
        raise PMTilesError(f"basemap.pmtiles must be a regular file: {path}")

    file_size = path.stat().st_size
    if file_size < PMTILES_HEADER_SIZE:
        raise PMTilesError(
            f"basemap.pmtiles truncated: {file_size} bytes < {PMTILES_HEADER_SIZE}-byte PMTiles v3 header"
        )

    with open(path, "rb") as f:
        header = f.read(PMTILES_HEADER_SIZE)

    (
        magic,
        spec_version,
        root_dir_offset,
        root_dir_length,
        json_meta_offset,
        json_meta_length,
        leaf_dirs_offset,
        leaf_dirs_length,
        tile_data_offset,
        tile_data_length,
        num_addressed_tiles,
        num_tile_entries,
        num_tile_contents,
        clustered,
        internal_compression,
        tile_compression,
        tile_type,
        min_zoom,
        max_zoom,
        min_lon_e7,
        min_lat_e7,
        max_lon_e7,
        max_lat_e7,
        center_zoom,
        center_lon_e7,
        center_lat_e7,
    ) = struct.unpack(PMTILES_HEADER_FMT, header)

    if magic != PMTILES_MAGIC:
        raise PMTilesError(f"Invalid PMTiles magic: {magic!r}")
    if spec_version != PMTILES_SPEC_VERSION:
        raise PMTilesError(f"Unsupported PMTiles spec version: {spec_version} (expected 3)")
    if root_dir_length == 0:
        raise PMTilesError("PMTiles root directory length must be > 0")
    if clustered not in (0, 1):
        raise PMTilesError(f"Invalid PMTiles clustered flag: {clustered}")
    if internal_compression not in (1, 2, 3, 4):
        raise PMTilesError(f"Invalid PMTiles internal_compression: {internal_compression}")
    if tile_compression not in (1, 2, 3, 4):
        raise PMTilesError(f"Invalid PMTiles tile_compression: {tile_compression}")
    if tile_type not in (1, 2, 3, 4, 5):
        raise PMTilesError(f"Invalid PMTiles tile_type: {tile_type}")
    if min_zoom > max_zoom or max_zoom > 24:
        raise PMTilesError(f"Invalid PMTiles zoom range: [{min_zoom}, {max_zoom}]")
    if center_zoom < min_zoom or center_zoom > max_zoom:
        raise PMTilesError(f"Invalid PMTiles center_zoom {center_zoom} outside [{min_zoom}, {max_zoom}]")
    if num_tile_contents > num_tile_entries and num_tile_entries > 0:
        raise PMTilesError("PMTiles num_tile_contents exceeds num_tile_entries")
    if num_addressed_tiles > 0 and tile_data_length == 0:
        raise PMTilesError("PMTiles declares addressed tiles with empty tile_data section")

    _check_section("root_dir", root_dir_offset, root_dir_length, file_size)
    _check_section("json_metadata", json_meta_offset, json_meta_length, file_size)
    _check_section("leaf_dirs", leaf_dirs_offset, leaf_dirs_length, file_size)
    _check_section("tile_data", tile_data_offset, tile_data_length, file_size)

    try:
        archive_bbox = BBox.from_values(
            min_lon_e7 / _E7_SCALE,
            min_lat_e7 / _E7_SCALE,
            max_lon_e7 / _E7_SCALE,
            max_lat_e7 / _E7_SCALE,
        )
    except EpochConfigError as exc:
        raise PMTilesError(f"Invalid bbox embedded in PMTiles header: {exc}") from exc

    center_lon = center_lon_e7 / _E7_SCALE
    center_lat = center_lat_e7 / _E7_SCALE
    if center_lon < -180.0 or center_lon > 180.0 or center_lat < -90.0 or center_lat > 90.0:
        raise PMTilesError(f"Invalid center coordinate in PMTiles header: ({center_lon}, {center_lat})")

    if expected_bbox is not None and not archive_bbox.intersects(expected_bbox):
        raise PMTilesError(
            f"PMTiles bbox {archive_bbox.as_csv()} does not intersect expected pack bbox {expected_bbox.as_csv()}"
        )

    return PMTilesInfo(
        path=path,
        size_bytes=file_size,
        sha256=sha256_file(path),
        spec_version=spec_version,
        min_zoom=min_zoom,
        max_zoom=max_zoom,
        center_zoom=center_zoom,
        bbox=archive_bbox,
        tile_type=tile_type,
        internal_compression=internal_compression,
        tile_compression=tile_compression,
        num_addressed_tiles=num_addressed_tiles,
    )


def write_synthetic_pmtiles_v3(
    out_path: Path,
    bbox: BBox,
    *,
    pack_id: str,
    min_zoom: int = 7,
    max_zoom: int = 14,
) -> PMTilesInfo:
    if min_zoom < 0 or min_zoom > max_zoom or max_zoom > 24:
        raise PMTilesError(f"Invalid zoom range [{min_zoom}, {max_zoom}]")

    metadata_bytes = json.dumps(
        {
            "name": pack_id,
            "attribution": "© OpenStreetMap contributors",
            "format": "pbf",
            "overview_zoom_range": [0, 6],
            "synthetic": True,
        },
        sort_keys=True,
        separators=(",", ":"),
        ensure_ascii=False,
    ).encode("utf-8")

    tile_payload = hashlib.sha256(f"{pack_id}:{bbox.as_csv()}:{min_zoom}:{max_zoom}".encode("utf-8")).digest()

    # INVARIANT (PMTiles v3): single-entry root dir encoding [count=1, id_delta=0, run=1, len, offset+1]
    root_dir = (
        _encode_varint(1)
        + _encode_varint(0)
        + _encode_varint(1)
        + _encode_varint(len(tile_payload))
        + _encode_varint(1)
    )

    root_dir_offset = PMTILES_HEADER_SIZE
    json_meta_offset = root_dir_offset + len(root_dir)
    leaf_dirs_offset = json_meta_offset + len(metadata_bytes)
    tile_data_offset = leaf_dirs_offset

    center_lon = (bbox.min_lon + bbox.max_lon) * 0.5
    center_lat = (bbox.min_lat + bbox.max_lat) * 0.5
    center_zoom = min_zoom

    header = struct.pack(
        PMTILES_HEADER_FMT,
        PMTILES_MAGIC,
        PMTILES_SPEC_VERSION,
        root_dir_offset,
        len(root_dir),
        json_meta_offset,
        len(metadata_bytes),
        leaf_dirs_offset,
        0,
        tile_data_offset,
        len(tile_payload),
        1,
        1,
        1,
        1,
        1,
        1,
        1,
        min_zoom,
        max_zoom,
        int(round(bbox.min_lon * _E7_SCALE)),
        int(round(bbox.min_lat * _E7_SCALE)),
        int(round(bbox.max_lon * _E7_SCALE)),
        int(round(bbox.max_lat * _E7_SCALE)),
        center_zoom,
        int(round(center_lon * _E7_SCALE)),
        int(round(center_lat * _E7_SCALE)),
    )

    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = out_path.with_suffix(out_path.suffix + ".tmp")
    with open(tmp_path, "wb") as f:
        f.write(header)
        f.write(root_dir)
        f.write(metadata_bytes)
        f.write(tile_payload)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp_path, out_path)
    return validate_pmtiles_v3(out_path, expected_bbox=bbox)


def build_pmtiles_extract_command(
    source_pmtiles: Path,
    out_path: Path,
    bbox: BBox,
    *,
    max_zoom: int = 14,
    pmtiles_bin: str = "pmtiles",
) -> list[str]:
    if isinstance(max_zoom, bool) or not isinstance(max_zoom, int) or max_zoom < 0 or max_zoom > 24:
        raise PMTilesError(f"Invalid max_zoom: {max_zoom!r}")
    return [
        pmtiles_bin,
        "extract",
        str(source_pmtiles),
        str(out_path),
        f"--bbox={bbox.as_csv()}",
        f"--maxzoom={max_zoom}",
    ]


def extract_basemap_pmtiles(
    source_pmtiles: Path,
    out_path: Path,
    bbox: BBox,
    *,
    max_zoom: int = 14,
    pmtiles_bin: str = "pmtiles",
    dry_run: bool = False,
) -> dict[str, Any]:
    cmd = build_pmtiles_extract_command(
        source_pmtiles,
        out_path,
        bbox,
        max_zoom=max_zoom,
        pmtiles_bin=pmtiles_bin,
    )
    if dry_run:
        return {"dry_run": True, "command": cmd, "out_path": str(out_path)}

    if shutil.which(pmtiles_bin) is None:
        raise PMTilesError(f"pmtiles CLI binary '{pmtiles_bin}' not found in PATH")
    if not source_pmtiles.is_file():
        raise PMTilesError(f"Source planet PMTiles does not exist: {source_pmtiles}")

    out_path.parent.mkdir(parents=True, exist_ok=True)
    proc = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=False)
    if proc.returncode != 0:
        err = proc.stderr.decode("utf-8", errors="replace").strip()
        raise PMTilesError(f"pmtiles extract failed (exit {proc.returncode}): {err}")

    info = validate_pmtiles_v3(out_path, expected_bbox=bbox)
    return {"dry_run": False, "command": cmd, "info": info}
