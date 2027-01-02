from __future__ import annotations

import hashlib
import json
import os
import re
from dataclasses import dataclass
from pathlib import Path
from typing import AbstractSet, Any, Callable, Mapping, Sequence

from region_pack_builder.codec import CodecError, compress_bytes, decompress_bytes
from region_pack_builder.epoch import (
    EpochConfigError,
    parse_hex_denominator_version,
    validate_hex_denominator_version_int,
)
from region_pack_builder.hex_index import (
    H3_TARGET_RESOLUTION,
    HexIndexError,
    is_valid_h3_res10_index,
    parse_h3_index,
)

AREAS_INDEX_SCHEMA_VERSION = 1
AREAS_INDEX_FILENAME = "areas_index.json.zst"
MAX_AREAS_INDEX_UNCOMPRESSED_BYTES = 64 * 1024 * 1024
ALLOWED_AREA_KINDS = frozenset({"DISTRICT", "PARK"})
ALLOWED_AREA_COVERAGES = frozenset({"COMPLETE", "PARTIAL"})

_SAFE_PACK_ID_RE = re.compile(r"\A[a-z0-9][a-z0-9._-]{1,95}\Z")
_SAFE_AREA_ID_RE = re.compile(r"\A[a-z0-9][a-z0-9._:-]{1,127}\Z")
_HEX64_RE = re.compile(r"\A[0-9a-f]{64}\Z")


class AreasIndexError(ValueError):
    pass


def _validate_area_id(raw: Any) -> str:
    if not isinstance(raw, str) or not _SAFE_AREA_ID_RE.match(raw) or ".." in raw:
        raise AreasIndexError(f"Invalid area_id: {raw!r}")
    return raw


def _validate_non_empty_name(raw: Any, field_name: str) -> str:
    if not isinstance(raw, str) or not raw.strip() or raw != raw.strip():
        raise AreasIndexError(f"Field '{field_name}' must be a trimmed non-empty string, got {raw!r}")
    return raw


def _validate_hex64(raw: Any, field_name: str) -> str:
    if not isinstance(raw, str) or not _HEX64_RE.match(raw):
        raise AreasIndexError(f"Invalid SHA-256 hex digest for '{field_name}': {raw!r}")
    return raw


def _reject_duplicate_json_keys(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    out = dict(pairs)
    if len(out) != len(pairs):
        raise AreasIndexError("Duplicate JSON key in areas_index payload")
    return out


def encode_h3_deltas(hex_ids: Sequence[int]) -> list[int]:
    if not hex_ids:
        raise AreasIndexError("Area h3_indices must be non-empty")
    validated: list[int] = []
    for raw in hex_ids:
        if not is_valid_h3_res10_index(raw):
            raise AreasIndexError(f"Invalid H3 Res 10 index in area: {raw!r}")
        validated.append(raw)
    ordered = sorted(validated)
    deltas = [ordered[0]]
    for idx in range(1, len(ordered)):
        delta = ordered[idx] - ordered[idx - 1]
        if delta <= 0:
            raise AreasIndexError(f"Duplicate H3 Res 10 index in area: {ordered[idx]:#x}")
        deltas.append(delta)
    return deltas


def decode_h3_deltas(raw_deltas: Any, *, field_name: str = "h3_deltas") -> list[int]:
    if not isinstance(raw_deltas, list) or not raw_deltas:
        raise AreasIndexError(f"Field '{field_name}' must be a non-empty list of integers")
    first = raw_deltas[0]
    if isinstance(first, bool) or not isinstance(first, int) or not is_valid_h3_res10_index(first):
        raise AreasIndexError(f"Invalid initial H3 Res 10 index in '{field_name}[0]': {first!r}")
    decoded = [first]
    curr = first
    for idx in range(1, len(raw_deltas)):
        delta = raw_deltas[idx]
        if isinstance(delta, bool) or not isinstance(delta, int) or delta <= 0:
            raise AreasIndexError(
                f"Invalid H3 delta at '{field_name}[{idx}]': expected positive integer, got {delta!r}"
            )
        curr += delta
        if not is_valid_h3_res10_index(curr):
            raise AreasIndexError(
                f"Decoded H3 index at '{field_name}[{idx}]' is not a valid Res 10 cell: {curr:#x}"
            )
        decoded.append(curr)
    return decoded


@dataclass(frozen=True)
class AreaRecord:
    area_id: str
    kind: str
    name_ru: str
    name_en: str
    geometry_version: int
    coverage: str
    h3_indices: tuple[int, ...]

    def __post_init__(self) -> None:
        _validate_area_id(self.area_id)
        if not isinstance(self.kind, str) or self.kind not in ALLOWED_AREA_KINDS:
            raise AreasIndexError(
                f"Invalid area kind for '{self.area_id}': {self.kind!r} (expected one of {sorted(ALLOWED_AREA_KINDS)})"
            )
        _validate_non_empty_name(self.name_ru, f"areas[{self.area_id}].name_ru")
        _validate_non_empty_name(self.name_en, f"areas[{self.area_id}].name_en")
        try:
            validate_hex_denominator_version_int(
                self.geometry_version, f"areas[{self.area_id}].geometry_version"
            )
        except EpochConfigError as exc:
            raise AreasIndexError(str(exc)) from exc
        if not isinstance(self.coverage, str) or self.coverage not in ALLOWED_AREA_COVERAGES:
            raise AreasIndexError(
                f"Invalid area coverage for '{self.area_id}': {self.coverage!r} "
                f"(expected one of {sorted(ALLOWED_AREA_COVERAGES)})"
            )
        if not isinstance(self.h3_indices, tuple) or not self.h3_indices:
            raise AreasIndexError(f"Area '{self.area_id}' must contain >= 1 H3 Res 10 index")
        prev = -1
        for cell in self.h3_indices:
            if not is_valid_h3_res10_index(cell):
                raise AreasIndexError(f"Invalid H3 Res 10 index in area '{self.area_id}': {cell!r}")
            if cell <= prev:
                raise AreasIndexError(
                    f"Area '{self.area_id}' h3_indices must be strictly ascending without duplicates"
                )
            prev = cell

    @property
    def hex_count(self) -> int:
        return len(self.h3_indices)

    @classmethod
    def from_dict(cls, raw: Mapping[str, Any], *, allow_legacy_version_str: bool = False) -> "AreaRecord":
        if not isinstance(raw, Mapping):
            raise AreasIndexError("Area entry must be a JSON object")
        area_id = _validate_area_id(raw.get("area_id"))
        raw_geom = raw.get("geometry_version")
        try:
            if allow_legacy_version_str:
                geometry_version = parse_hex_denominator_version(raw_geom, f"areas[{area_id}].geometry_version")
            else:
                geometry_version = validate_hex_denominator_version_int(raw_geom, f"areas[{area_id}].geometry_version")
        except EpochConfigError as exc:
            raise AreasIndexError(str(exc)) from exc

        has_deltas = "h3_deltas" in raw
        has_indices = "h3_indices" in raw
        if has_deltas and has_indices:
            raise AreasIndexError(f"Area '{area_id}' must provide either 'h3_deltas' or 'h3_indices', not both")
        if has_deltas:
            cells = decode_h3_deltas(raw["h3_deltas"], field_name=f"areas[{area_id}].h3_deltas")
        elif has_indices:
            raw_indices = raw["h3_indices"]
            if not isinstance(raw_indices, list) or not raw_indices:
                raise AreasIndexError(f"Area '{area_id}' field 'h3_indices' must be a non-empty list")
            try:
                parsed = [parse_h3_index(item) for item in raw_indices]
            except HexIndexError as exc:
                raise AreasIndexError(f"Area '{area_id}' has invalid H3 index: {exc}") from exc
            ordered = sorted(parsed)
            for idx in range(1, len(ordered)):
                if ordered[idx] == ordered[idx - 1]:
                    raise AreasIndexError(f"Duplicate H3 Res 10 index in area '{area_id}': {ordered[idx]:#x}")
            cells = ordered
        else:
            raise AreasIndexError(f"Area '{area_id}' missing required 'h3_deltas' or 'h3_indices'")

        if "hex_count" in raw:
            raw_count = raw["hex_count"]
            if isinstance(raw_count, bool) or not isinstance(raw_count, int) or raw_count != len(cells):
                raise AreasIndexError(
                    f"Area '{area_id}' hex_count {raw_count!r} does not match decoded count {len(cells)}"
                )

        return cls(
            area_id=area_id,
            kind=raw.get("kind"),  # type: ignore[arg-type]
            name_ru=raw.get("name_ru"),  # type: ignore[arg-type]
            name_en=raw.get("name_en"),  # type: ignore[arg-type]
            geometry_version=geometry_version,
            coverage=raw.get("coverage"),  # type: ignore[arg-type]
            h3_indices=tuple(cells),
        )

    def to_wire_dict(self) -> dict[str, Any]:
        return {
            "area_id": self.area_id,
            "kind": self.kind,
            "name_ru": self.name_ru,
            "name_en": self.name_en,
            "geometry_version": self.geometry_version,
            "coverage": self.coverage,
            "hex_count": self.hex_count,
            "h3_deltas": encode_h3_deltas(self.h3_indices),
        }


@dataclass(frozen=True)
class AreasIndexSummary:
    path: Path
    schema_version: int
    pack_id: str
    h3_resolution: int
    hex_denominator_version: int
    tvhx_uncompressed_sha256: str
    area_count: int
    total_area_hex_memberships: int
    uncompressed_bytes: int
    uncompressed_sha256: str
    compressed_bytes: int
    compressed_sha256: str
    compression_codec: str

    def to_manifest_artifact_dict(self) -> dict[str, Any]:
        return {
            "filename": self.path.name,
            "bytes": self.compressed_bytes,
            "sha256": self.compressed_sha256,
            "uncompressed_bytes": self.uncompressed_bytes,
            "uncompressed_sha256": self.uncompressed_sha256,
            "compression_codec": self.compression_codec,
            "schema_version": self.schema_version,
            "h3_resolution": self.h3_resolution,
            "hex_denominator_version": self.hex_denominator_version,
            "tvhx_uncompressed_sha256": self.tvhx_uncompressed_sha256,
            "area_count": self.area_count,
        }


def filter_area_records_by_subject(
    areas: Sequence[AreaRecord],
    subject_clipper: Any,
    *,
    cell_to_latlng: Callable[[int], tuple[float, float]] | None = None,
) -> list[AreaRecord]:
    """Clip AreaRecord H3 memberships strictly to `subject_clipper` (ADR-0008 §3)."""
    if subject_clipper is None:
        return list(areas)
    filtered: list[AreaRecord] = []
    for area in areas:
        kept = tuple(
            subject_clipper.filter_h3_indices(
                area.h3_indices,
                cell_to_latlng=cell_to_latlng,
            )
        )
        if not kept:
            continue
        coverage = area.coverage if len(kept) == len(area.h3_indices) else "PARTIAL"
        filtered.append(
            AreaRecord(
                area_id=area.area_id,
                kind=area.kind,
                name_ru=area.name_ru,
                name_en=area.name_en,
                geometry_version=area.geometry_version,
                coverage=coverage,
                h3_indices=kept,
            )
        )
    return filtered


def load_area_records_from_json(path: Path) -> list[AreaRecord]:
    try:
        raw = json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=_reject_duplicate_json_keys)
    except (OSError, json.JSONDecodeError) as exc:
        raise AreasIndexError(f"Failed to load area records from {path}: {exc}") from exc
    entries = raw.get("areas") if isinstance(raw, Mapping) else raw
    if not isinstance(entries, list) or not entries:
        raise AreasIndexError("Areas input JSON must provide a non-empty list of area records")
    return [AreaRecord.from_dict(item, allow_legacy_version_str=True) for item in entries]


def pack_areas_index(
    areas: Sequence[AreaRecord],
    out_path: Path,
    *,
    pack_id: str,
    hex_denominator_version: int,
    tvhx_uncompressed_sha256: str,
    eligible_hex_ids: AbstractSet[int] | None = None,
    compression_level: int = 15,
    codec_prefer: str = "auto",
) -> AreasIndexSummary:
    if not isinstance(pack_id, str) or not _SAFE_PACK_ID_RE.match(pack_id):
        raise AreasIndexError(f"Invalid pack_id for areas_index: {pack_id!r}")
    try:
        denom_ver = validate_hex_denominator_version_int(hex_denominator_version, "hex_denominator_version")
    except EpochConfigError as exc:
        raise AreasIndexError(str(exc)) from exc
    tvhx_sha = _validate_hex64(tvhx_uncompressed_sha256, "tvhx_uncompressed_sha256")
    if not areas:
        raise AreasIndexError("Cannot pack empty areas_index (omit optional artifact when no areas exist)")

    sorted_areas = sorted(areas, key=lambda a: a.area_id)
    for idx in range(1, len(sorted_areas)):
        if sorted_areas[idx].area_id == sorted_areas[idx - 1].area_id:
            raise AreasIndexError(f"Duplicate area_id in areas_index: {sorted_areas[idx].area_id!r}")

    total_memberships = 0
    for area in sorted_areas:
        if eligible_hex_ids is not None:
            for cell in area.h3_indices:
                if cell not in eligible_hex_ids:
                    raise AreasIndexError(
                        f"Area '{area.area_id}' references H3 cell {cell:#x} not present in pack TVHX universe"
                    )
        total_memberships += area.hex_count

    payload = {
        "schema_version": AREAS_INDEX_SCHEMA_VERSION,
        "pack_id": pack_id,
        "h3_resolution": H3_TARGET_RESOLUTION,
        "hex_denominator_version": denom_ver,
        "tvhx_uncompressed_sha256": tvhx_sha,
        "areas": [area.to_wire_dict() for area in sorted_areas],
    }
    uncompressed = json.dumps(payload, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    try:
        compressed, codec_name = compress_bytes(uncompressed, level=compression_level, prefer=codec_prefer)
    except CodecError as exc:
        raise AreasIndexError(f"Failed to compress areas_index: {exc}") from exc

    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = out_path.with_suffix(out_path.suffix + ".tmp")
    with open(tmp_path, "wb") as f:
        f.write(compressed)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp_path, out_path)

    return AreasIndexSummary(
        path=out_path,
        schema_version=AREAS_INDEX_SCHEMA_VERSION,
        pack_id=pack_id,
        h3_resolution=H3_TARGET_RESOLUTION,
        hex_denominator_version=denom_ver,
        tvhx_uncompressed_sha256=tvhx_sha,
        area_count=len(sorted_areas),
        total_area_hex_memberships=total_memberships,
        uncompressed_bytes=len(uncompressed),
        uncompressed_sha256=hashlib.sha256(uncompressed).hexdigest(),
        compressed_bytes=len(compressed),
        compressed_sha256=hashlib.sha256(compressed).hexdigest(),
        compression_codec=codec_name,
    )


def validate_areas_index(
    path: Path,
    *,
    expected_pack_id: str | None = None,
    expected_hex_denominator_version: int | None = None,
    expected_tvhx_uncompressed_sha256: str | None = None,
    eligible_hex_ids: AbstractSet[int] | None = None,
    max_uncompressed_bytes: int = MAX_AREAS_INDEX_UNCOMPRESSED_BYTES,
) -> AreasIndexSummary:
    if not path.is_file() or path.is_symlink():
        raise AreasIndexError(f"areas_index.json.zst must be a regular file: {path}")

    compressed = path.read_bytes()
    try:
        raw_bytes, codec_name = decompress_bytes(compressed, max_uncompressed_bytes=max_uncompressed_bytes)
    except CodecError as exc:
        raise AreasIndexError(f"Failed to decompress {path}: {exc}") from exc

    try:
        data = json.loads(raw_bytes.decode("utf-8"), object_pairs_hook=_reject_duplicate_json_keys)
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise AreasIndexError(f"Corrupt JSON in {path}: {exc}") from exc
    if not isinstance(data, dict):
        raise AreasIndexError("areas_index payload root must be a JSON object")

    schema_version = data.get("schema_version")
    if isinstance(schema_version, bool) or not isinstance(schema_version, int) or schema_version != AREAS_INDEX_SCHEMA_VERSION:
        raise AreasIndexError(f"Unsupported areas_index schema_version: {schema_version!r}")

    pack_id = data.get("pack_id")
    if not isinstance(pack_id, str) or not _SAFE_PACK_ID_RE.match(pack_id):
        raise AreasIndexError(f"Invalid pack_id in areas_index: {pack_id!r}")
    if expected_pack_id is not None and pack_id != expected_pack_id:
        raise AreasIndexError(f"areas_index pack_id {pack_id!r} != expected {expected_pack_id!r}")

    h3_res = data.get("h3_resolution")
    if isinstance(h3_res, bool) or not isinstance(h3_res, int) or h3_res != H3_TARGET_RESOLUTION:
        raise AreasIndexError(f"Unsupported areas_index h3_resolution: {h3_res!r} (expected {H3_TARGET_RESOLUTION})")

    try:
        denom_ver = validate_hex_denominator_version_int(
            data.get("hex_denominator_version"), "areas_index.hex_denominator_version"
        )
    except EpochConfigError as exc:
        raise AreasIndexError(str(exc)) from exc
    if expected_hex_denominator_version is not None and denom_ver != expected_hex_denominator_version:
        raise AreasIndexError(
            f"areas_index hex_denominator_version {denom_ver} != expected {expected_hex_denominator_version}"
        )

    tvhx_sha = _validate_hex64(data.get("tvhx_uncompressed_sha256"), "areas_index.tvhx_uncompressed_sha256")
    if expected_tvhx_uncompressed_sha256 is not None and tvhx_sha != expected_tvhx_uncompressed_sha256:
        raise AreasIndexError(
            f"areas_index tvhx_uncompressed_sha256 {tvhx_sha[:12]} != expected {expected_tvhx_uncompressed_sha256[:12]}"
        )

    raw_areas = data.get("areas")
    if not isinstance(raw_areas, list) or not raw_areas:
        raise AreasIndexError("areas_index 'areas' must be a non-empty JSON array")

    prev_area_id: str | None = None
    total_memberships = 0
    for idx, entry in enumerate(raw_areas):
        if not isinstance(entry, Mapping):
            raise AreasIndexError(f"areas[{idx}] must be a JSON object")
        if "h3_deltas" not in entry:
            raise AreasIndexError(f"areas[{idx}] missing required 'h3_deltas'")
        if "h3_indices" in entry:
            raise AreasIndexError(f"areas[{idx}] must use wire field 'h3_deltas', not 'h3_indices'")
        rec = AreaRecord.from_dict(entry, allow_legacy_version_str=False)
        if prev_area_id is not None and rec.area_id <= prev_area_id:
            raise AreasIndexError(
                f"areas_index areas must be strictly sorted by area_id without duplicates: "
                f"{rec.area_id!r} after {prev_area_id!r}"
            )
        prev_area_id = rec.area_id
        if eligible_hex_ids is not None:
            for cell in rec.h3_indices:
                if cell not in eligible_hex_ids:
                    raise AreasIndexError(
                        f"Area '{rec.area_id}' references H3 cell {cell:#x} not present in pack TVHX universe"
                    )
        total_memberships += rec.hex_count

    return AreasIndexSummary(
        path=path,
        schema_version=schema_version,
        pack_id=pack_id,
        h3_resolution=h3_res,
        hex_denominator_version=denom_ver,
        tvhx_uncompressed_sha256=tvhx_sha,
        area_count=len(raw_areas),
        total_area_hex_memberships=total_memberships,
        uncompressed_bytes=len(raw_bytes),
        uncompressed_sha256=hashlib.sha256(raw_bytes).hexdigest(),
        compressed_bytes=len(compressed),
        compressed_sha256=hashlib.sha256(compressed).hexdigest(),
        compression_codec=codec_name,
    )
