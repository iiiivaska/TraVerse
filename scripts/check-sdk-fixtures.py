#!/usr/bin/env python3
"""Gate 7: Pre-publish SDK manifest, provenance, synthetic coordinate bbox, EXIF GPS & fuzz-artifact scanner.

Enforces ADR-005 §4.2 & §6 (Gate 7):
- Requires positive allowlist `publish-manifest.json` (and rejects deny-list `.publishignore`).
- Verifies all `required_files` (README, API, CHANGELOG, LICENSE, THIRD_PARTY_NOTICES, etc.) exist.
- Verifies every file inside `fixtures/` is registered in `fixtures/PROVENANCE.md`.
- Hard-bans libFuzzer crash/leak/oom/timeout/slow-unit artifacts anywhere in the SDK tree.
- Parses geographic coordinates in `.gpx`, `.tcx`, `.json`, `.geojson`, `.fit`, and bounded
  `.zip` archives (fail-closed on unsupported/opaque archive formats) and asserts every
  `(lat, lon)` pair lies strictly within the SDK's allowlisted `synthetic_bboxes`.
- Inspects JPEG/PNG/TIFF/WebP images for GPS EXIF / XMP tags (`0x8825` GPSInfoIFDPointer,
  `GPSLatitude`/`GPSLongitude`) and fails closed on unaudited camera container formats (HEIC/HEIF/AVIF).
"""

from __future__ import annotations

import argparse
import fnmatch
import io
import json
import re
import struct
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Sequence, Tuple

LAYER0_SDKS = (
    "ride-recording-core",
    "offline-routing-core",
    "map-fog-engine",
    "design-system",
)

IGNORED_DIRS = {".git", ".build", "build", ".gradle", ".cxx", ".swiftpm", "__pycache__"}

FORBIDDEN_FUZZ_PATTERNS = (
    "crash-*",
    "leak-*",
    "oom-*",
    "timeout-*",
    "slow-unit-*",
    "*.crash",
)

IMAGE_SUFFIXES = {".jpg", ".jpeg", ".png", ".tif", ".tiff", ".webp"}
UNAUDITED_IMAGE_SUFFIXES = {".heic", ".heif", ".avif"}
UNAUDITED_ARCHIVE_SUFFIXES = {".tar", ".gz", ".tgz", ".bz2", ".xz", ".7z", ".rar"}

TIFF_GPS_IFD_TAG = 0x8825
XMP_GPS_RE = re.compile(rb"exif:GPS(?:Latitude|Longitude|Position|Altitude)", re.IGNORECASE)

# Zip bomb / recursion limits for scanning .zip fixtures
MAX_ZIP_ENTRIES = 256
MAX_ZIP_ENTRY_BYTES = 10 * 1024 * 1024  # 10 MiB per entry
MAX_ZIP_TOTAL_BYTES = 32 * 1024 * 1024  # 32 MiB total decompressed per archive
MAX_ZIP_DEPTH = 3

# Clean-room FIT global message coordinate field pairs (field_def_num_lat, field_def_num_lon)
# carrying sint32 (base_type 0x85) values in semicircles (degrees = value * 180 / 2^31).
FIT_COORD_FIELD_PAIRS: Dict[int, Tuple[Tuple[int, int], ...]] = {
    18: ((2, 3), (29, 30), (31, 32), (38, 39)),  # Session
    19: ((3, 4), (5, 6)),                        # Lap
    20: ((0, 1),),                               # Record
    29: ((1, 2),),                               # Location
    32: ((2, 3),),                               # CoursePoint
    142: ((3, 4), (5, 6), (25, 26), (27, 28)),   # SegmentLap
    150: ((1, 2),),                              # SegmentPoint
    160: ((1, 2),),                              # GPSMetadata
}
FIT_SINT32_INVALID = 0x7FFFFFFF
FIT_SEMICIRCLES_TO_DEGREES = 180.0 / float(1 << 31)


def _iter_sdk_files(sdk_dir: Path) -> Iterable[Path]:
    for path in sorted(sdk_dir.rglob("*")):
        if not path.is_file() or path.is_symlink():
            continue
        rel_parts = path.relative_to(sdk_dir).parts
        if any(part in IGNORED_DIRS for part in rel_parts):
            continue
        yield path


def _point_in_bboxes(lat: float, lon: float, bboxes: Sequence[Dict[str, Any]]) -> bool:
    for box in bboxes:
        if (
            float(box["min_lat"]) <= lat <= float(box["max_lat"])
            and float(box["min_lon"]) <= lon <= float(box["max_lon"])
        ):
            return True
    return False


def _extract_gpx_coords_bytes(raw: bytes) -> Tuple[List[Tuple[float, float]], Optional[str]]:
    coords: List[Tuple[float, float]] = []
    try:
        root = ET.fromstring(raw)
    except ET.ParseError as exc:
        return [], f"Invalid GPX XML: {exc}"
    for elem in root.iter():
        lat_raw = elem.attrib.get("lat")
        lon_raw = elem.attrib.get("lon")
        if lat_raw is not None and lon_raw is not None:
            try:
                coords.append((float(lat_raw), float(lon_raw)))
            except ValueError:
                return [], f"Non-numeric GPX coordinate lat={lat_raw!r} lon={lon_raw!r}"
    return coords, None


def _extract_tcx_coords_bytes(raw: bytes) -> Tuple[List[Tuple[float, float]], Optional[str]]:
    coords: List[Tuple[float, float]] = []
    try:
        root = ET.fromstring(raw)
    except ET.ParseError as exc:
        return [], f"Invalid TCX XML: {exc}"
    for elem in root.iter():
        lat_text: Optional[str] = None
        lon_text: Optional[str] = None
        for child in elem:
            tag = child.tag.split("}")[-1]
            if tag == "LatitudeDegrees" and child.text:
                lat_text = child.text.strip()
            elif tag == "LongitudeDegrees" and child.text:
                lon_text = child.text.strip()
        if lat_text is not None and lon_text is not None:
            try:
                coords.append((float(lat_text), float(lon_text)))
            except ValueError:
                return [], f"Non-numeric TCX coordinate lat={lat_text!r} lon={lon_text!r}"
    return coords, None


def _is_number(val: Any) -> bool:
    return isinstance(val, (int, float)) and not isinstance(val, bool)


def _walk_json_coords(obj: Any, out: List[Tuple[float, float]]) -> None:
    if isinstance(obj, dict):
        lower = {str(k).lower(): v for k, v in obj.items()}
        lat_val = lower.get("lat") if "lat" in lower else lower.get("latitude")
        lon_val = None
        for lon_key in ("lon", "lng", "longitude"):
            if lon_key in lower:
                lon_val = lower[lon_key]
                break
        if _is_number(lat_val) and _is_number(lon_val):
            out.append((float(lat_val), float(lon_val)))

        if all(k in lower and _is_number(lower[k]) for k in ("min_lat", "max_lat", "min_lon", "max_lon")):
            out.append((float(lower["min_lat"]), float(lower["min_lon"])))
            out.append((float(lower["max_lat"]), float(lower["max_lon"])))

        if "coordinates" in lower:
            _walk_geojson_coordinates(lower["coordinates"], out)

        for v in obj.values():
            _walk_json_coords(v, out)
    elif isinstance(obj, list):
        for item in obj:
            _walk_json_coords(item, out)


def _walk_geojson_coordinates(node: Any, out: List[Tuple[float, float]]) -> None:
    if isinstance(node, list) and len(node) >= 2 and _is_number(node[0]) and _is_number(node[1]):
        # GeoJSON order is [lon, lat]
        out.append((float(node[1]), float(node[0])))
    elif isinstance(node, list):
        for item in node:
            _walk_geojson_coordinates(item, out)


def _extract_json_coords_bytes(raw: bytes) -> Tuple[List[Tuple[float, float]], Optional[str]]:
    try:
        data = json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        return [], f"Invalid JSON: {exc}"
    coords: List[Tuple[float, float]] = []
    _walk_json_coords(data, coords)
    return coords, None


def _extract_fit_coords_bytes(data: bytes) -> Tuple[List[Tuple[float, float]], Optional[str]]:
    """Clean-room binary FIT coordinate extractor (fail-closed on malformed/opaque FIT)."""
    if len(data) < 12:
        return [], f"Invalid FIT file: too short ({len(data)} bytes)"

    coords: List[Tuple[float, float]] = []
    pos = 0
    total_len = len(data)

    while pos < total_len:
        if pos + 12 > total_len:
            return [], f"Truncated FIT header at offset {pos}"
        header_size = data[pos]
        if header_size < 12 or pos + header_size > total_len:
            return [], f"Invalid FIT header_size={header_size} at offset {pos}"
        if data[pos + 8 : pos + 12] != b".FIT":
            return [], f"Invalid FIT magic at offset {pos} (expected '.FIT')"

        (data_size,) = struct.unpack_from("<I", data, pos + 4)
        data_start = pos + header_size
        data_end = data_start + data_size
        if data_end > total_len:
            return [], f"Truncated FIT data section (need {data_end} bytes, have {total_len})"

        defs: Dict[int, Tuple[str, int, List[Tuple[int, int, int]], int]] = {}
        cur = data_start

        while cur < data_end:
            record_header = data[cur]
            cur += 1

            is_compressed_ts = bool(record_header & 0x80)
            is_definition = (not is_compressed_ts) and bool(record_header & 0x40)

            if is_definition:
                has_dev_data = bool(record_header & 0x20)
                local_type = record_header & 0x0F
                if cur + 5 > data_end:
                    return [], f"Truncated FIT definition message at offset {cur}"
                arch = data[cur + 1]
                endian = ">" if arch == 1 else "<"
                (global_msg_num,) = struct.unpack_from(f"{endian}H", data, cur + 2)
                num_fields = data[cur + 4]
                cur += 5

                if cur + num_fields * 3 > data_end:
                    return [], f"Truncated FIT field definitions at offset {cur}"
                fields: List[Tuple[int, int, int]] = []
                for _ in range(num_fields):
                    f_num, f_size, f_base = data[cur], data[cur + 1], data[cur + 2]
                    fields.append((f_num, f_size, f_base))
                    cur += 3

                dev_bytes = 0
                if has_dev_data:
                    if cur + 1 > data_end:
                        return [], f"Truncated FIT developer field count at offset {cur}"
                    num_dev = data[cur]
                    cur += 1
                    if cur + num_dev * 3 > data_end:
                        return [], f"Truncated FIT developer field definitions at offset {cur}"
                    for _ in range(num_dev):
                        dev_bytes += data[cur + 1]
                        cur += 3
                    if dev_bytes > 0:
                        return [], (
                            "FIT file contains opaque developer data fields which cannot be "
                            "audited for GPS coordinates; remove developer fields before publishing"
                        )

                defs[local_type] = (endian, global_msg_num, fields, dev_bytes)
            else:
                local_type = ((record_header >> 5) & 0x03) if is_compressed_ts else (record_header & 0x0F)
                defn = defs.get(local_type)
                if defn is None:
                    return [], f"FIT data record references undefined local message type {local_type} at offset {cur}"
                endian, global_msg_num, fields, dev_bytes = defn

                sint32_fields: Dict[int, int] = {}
                for f_num, f_size, f_base in fields:
                    if cur + f_size > data_end:
                        return [], f"Truncated FIT data field at offset {cur}"
                    if f_size == 4 and (f_base & 0x1F) == 0x05:
                        (raw_val,) = struct.unpack_from(f"{endian}i", data, cur)
                        if raw_val != FIT_SINT32_INVALID:
                            sint32_fields[f_num] = raw_val
                    cur += f_size

                if cur + dev_bytes > data_end:
                    return [], f"Truncated FIT developer payload at offset {cur}"
                cur += dev_bytes

                pair_defs = FIT_COORD_FIELD_PAIRS.get(global_msg_num)
                if pair_defs:
                    for lat_f, lon_f in pair_defs:
                        has_lat = lat_f in sint32_fields
                        has_lon = lon_f in sint32_fields
                        if has_lat != has_lon:
                            return [], (
                                f"FIT msg {global_msg_num} contains partial coordinate pair "
                                f"(fields {lat_f}/{lon_f})"
                            )
                        if has_lat and has_lon:
                            lat_deg = sint32_fields[lat_f] * FIT_SEMICIRCLES_TO_DEGREES
                            lon_deg = sint32_fields[lon_f] * FIT_SEMICIRCLES_TO_DEGREES
                            if not (-90.0 <= lat_deg <= 90.0 and -180.0 <= lon_deg <= 180.0):
                                return [], f"FIT coordinate out of WGS84 range: ({lat_deg}, {lon_deg})"
                            coords.append((lat_deg, lon_deg))

        pos = data_end + 2 if (data_end + 2 <= total_len) else data_end

    return coords, None


def _tiff_has_gps_ifd(tiff_bytes: bytes) -> bool:
    if len(tiff_bytes) < 8:
        return False
    byte_order = tiff_bytes[:2]
    if byte_order == b"II":
        endian = "<"
    elif byte_order == b"MM":
        endian = ">"
    else:
        return False

    magic, ifd0_offset = struct.unpack_from(f"{endian}HI", tiff_bytes, 2)
    if magic != 42 or ifd0_offset + 2 > len(tiff_bytes):
        return False

    (entry_count,) = struct.unpack_from(f"{endian}H", tiff_bytes, ifd0_offset)
    entry_base = ifd0_offset + 2
    for idx in range(entry_count):
        pos = entry_base + idx * 12
        if pos + 12 > len(tiff_bytes):
            break
        (tag_id,) = struct.unpack_from(f"{endian}H", tiff_bytes, pos)
        if tag_id == TIFF_GPS_IFD_TAG:
            return True
    return False


def _image_has_gps_metadata(data: bytes) -> bool:
    if XMP_GPS_RE.search(data):
        return True

    # JPEG APP1 Exif segment parsing
    if data.startswith(b"\xff\xd8"):
        pos = 2
        n = len(data)
        while pos + 4 <= n:
            if data[pos] != 0xFF:
                break
            marker = data[pos + 1]
            if marker in (0xD9, 0xDA):  # EOI / SOS
                break
            seg_len = struct.unpack_from(">H", data, pos + 2)[0]
            if seg_len < 2 or pos + 2 + seg_len > n:
                break
            seg_body = data[pos + 4 : pos + 2 + seg_len]
            if marker == 0xE1 and seg_body.startswith(b"Exif\x00\x00"):
                if _tiff_has_gps_ifd(seg_body[6:]):
                    return True
            pos += 2 + seg_len

    # PNG eXIf chunk parsing
    if data.startswith(b"\x89PNG\r\n\x1a\n"):
        pos = 8
        n = len(data)
        while pos + 12 <= n:
            chunk_len = struct.unpack_from(">I", data, pos)[0]
            chunk_type = data[pos + 4 : pos + 8]
            chunk_data = data[pos + 8 : pos + 8 + chunk_len]
            if chunk_type == b"eXIf" and _tiff_has_gps_ifd(chunk_data):
                return True
            pos += 12 + chunk_len

    # WebP RIFF container EXIF chunk parsing
    if len(data) >= 12 and data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        pos = 12
        n = len(data)
        while pos + 8 <= n:
            fourcc = data[pos : pos + 4]
            (chunk_size,) = struct.unpack_from("<I", data, pos + 4)
            chunk_start = pos + 8
            chunk_end = chunk_start + chunk_size
            if chunk_end > n:
                break
            if fourcc == b"EXIF":
                exif_payload = data[chunk_start:chunk_end]
                if exif_payload.startswith(b"Exif\x00\x00"):
                    exif_payload = exif_payload[6:]
                if _tiff_has_gps_ifd(exif_payload):
                    return True
            # RIFF chunks are padded to an even byte boundary
            pos = chunk_end + (chunk_size & 1)

    # Raw TIFF
    if data[:2] in (b"II", b"MM") and _tiff_has_gps_ifd(data):
        return True

    return False


def _inspect_payload(
    sdk_label: str,
    rel: str,
    raw: bytes,
    bboxes: Sequence[Dict[str, Any]],
    depth: int = 0,
) -> List[str]:
    """Audit raw bytes of a file or archive entry for coordinates, EXIF GPS, and nested zips."""
    errors: List[str] = []
    name = Path(rel).name
    suffix = Path(rel).suffix.lower()

    for pat in FORBIDDEN_FUZZ_PATTERNS:
        if fnmatch.fnmatch(name, pat):
            errors.append(
                f"[{sdk_label}] {rel}: Forbidden libFuzzer crash/artifact file matching '{pat}'"
            )

    coords: List[Tuple[float, float]] = []
    parse_err: Optional[str] = None

    if suffix == ".gpx":
        coords, parse_err = _extract_gpx_coords_bytes(raw)
    elif suffix == ".tcx":
        coords, parse_err = _extract_tcx_coords_bytes(raw)
    elif suffix in {".json", ".geojson"}:
        coords, parse_err = _extract_json_coords_bytes(raw)
    elif suffix == ".fit":
        coords, parse_err = _extract_fit_coords_bytes(raw)
    elif suffix in IMAGE_SUFFIXES:
        if _image_has_gps_metadata(raw):
            errors.append(f"[{sdk_label}] {rel}: Image contains forbidden GPS EXIF/XMP metadata")
    elif suffix in UNAUDITED_IMAGE_SUFFIXES:
        errors.append(
            f"[{sdk_label}] {rel}: Unsupported camera image format '{suffix}' cannot be audited for GPS EXIF"
        )
    elif suffix == ".zip":
        errors.extend(_inspect_zip_bytes(sdk_label, rel, raw, bboxes, depth=depth + 1))
    elif suffix in UNAUDITED_ARCHIVE_SUFFIXES:
        errors.append(
            f"[{sdk_label}] {rel}: Unsupported compressed archive format '{suffix}' is prohibited in published SDKs"
        )

    if parse_err:
        errors.append(f"[{sdk_label}] {rel}: {parse_err}")

    for lat, lon in coords:
        if not bboxes or not _point_in_bboxes(lat, lon, bboxes):
            errors.append(
                f"[{sdk_label}] {rel}: Coordinate ({lat}, {lon}) falls outside allowlisted synthetic_bboxes"
            )

    return errors


def _inspect_zip_bytes(
    sdk_label: str,
    rel: str,
    raw: bytes,
    bboxes: Sequence[Dict[str, Any]],
    depth: int,
) -> List[str]:
    if depth > MAX_ZIP_DEPTH:
        return [f"[{sdk_label}] {rel}: ZIP nesting exceeds maximum depth {MAX_ZIP_DEPTH}"]

    errors: List[str] = []
    try:
        zf = zipfile.ZipFile(io.BytesIO(raw), "r")
    except zipfile.BadZipFile as exc:
        return [f"[{sdk_label}] {rel}: Invalid ZIP archive ({exc})"]

    with zf:
        infos = zf.infolist()
        if len(infos) > MAX_ZIP_ENTRIES:
            return [f"[{sdk_label}] {rel}: ZIP contains {len(infos)} entries (limit {MAX_ZIP_ENTRIES})"]

        total_read = 0
        for info in infos:
            if info.is_dir():
                continue
            entry_name = info.filename
            if entry_name.startswith("/") or ".." in Path(entry_name).parts:
                errors.append(f"[{sdk_label}] {rel}!{entry_name}: Unsafe path traversal inside ZIP archive")
                continue
            if info.flag_bits & 0x1:
                errors.append(f"[{sdk_label}] {rel}!{entry_name}: Encrypted ZIP entry cannot be audited")
                continue
            if info.file_size > MAX_ZIP_ENTRY_BYTES:
                errors.append(
                    f"[{sdk_label}] {rel}!{entry_name}: ZIP entry exceeds size limit ({info.file_size} B)"
                )
                continue

            try:
                with zf.open(info, "r") as member:
                    entry_bytes = member.read(MAX_ZIP_ENTRY_BYTES + 1)
            except (RuntimeError, zipfile.BadZipFile, OSError) as exc:
                errors.append(f"[{sdk_label}] {rel}!{entry_name}: Failed reading ZIP entry ({exc})")
                continue

            if len(entry_bytes) > MAX_ZIP_ENTRY_BYTES:
                errors.append(
                    f"[{sdk_label}] {rel}!{entry_name}: Decompressed ZIP entry exceeds {MAX_ZIP_ENTRY_BYTES} B limit"
                )
                continue

            total_read += len(entry_bytes)
            if total_read > MAX_ZIP_TOTAL_BYTES:
                errors.append(
                    f"[{sdk_label}] {rel}: Total decompressed ZIP size exceeds {MAX_ZIP_TOTAL_BYTES} B limit"
                )
                break

            errors.extend(
                _inspect_payload(sdk_label, f"{rel}!{entry_name}", entry_bytes, bboxes, depth=depth)
            )

    return errors


def check_sdk_dir(sdk_dir: Path) -> List[str]:
    errors: List[str] = []
    sdk_label = sdk_dir.name

    if not sdk_dir.is_dir():
        return [f"[{sdk_label}] SDK directory does not exist: {sdk_dir}"]

    # 1. Reject deny-list .publishignore (ADR-005 §4.2)
    if (sdk_dir / ".publishignore").exists():
        errors.append(
            f"[{sdk_label}] Forbidden '.publishignore' found; use positive allowlist 'publish-manifest.json' only"
        )

    # 2. Validate publish-manifest.json
    manifest_path = sdk_dir / "publish-manifest.json"
    if not manifest_path.is_file():
        return errors + [f"[{sdk_label}] Missing required positive allowlist: publish-manifest.json"]

    try:
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        return errors + [f"[{sdk_label}] Invalid publish-manifest.json: {exc}"]

    if not isinstance(manifest, dict):
        return errors + [f"[{sdk_label}] publish-manifest.json root must be an object"]

    includes = manifest.get("include")
    if not isinstance(includes, list) or not includes:
        errors.append(f"[{sdk_label}] publish-manifest.json must declare a non-empty 'include' list")
    else:
        for item in includes:
            if not isinstance(item, str) or ".." in Path(item).parts or item.startswith("/"):
                errors.append(f"[{sdk_label}] Invalid path in publish-manifest.json include: {item!r}")

    required_files = manifest.get("required_files", [])
    if not isinstance(required_files, list):
        errors.append(f"[{sdk_label}] publish-manifest.json 'required_files' must be a list")
    else:
        for req in required_files:
            if not (sdk_dir / req).exists():
                errors.append(f"[{sdk_label}] Missing required SDK file declared in manifest: {req}")

    bboxes = manifest.get("synthetic_bboxes", [])
    if not isinstance(bboxes, list):
        errors.append(f"[{sdk_label}] publish-manifest.json 'synthetic_bboxes' must be a list")
        bboxes = []

    # 3. Validate fixtures/PROVENANCE.md registry
    fixtures_dir = sdk_dir / "fixtures"
    provenance_text = ""
    if fixtures_dir.is_dir():
        prov_path = fixtures_dir / "PROVENANCE.md"
        if not prov_path.is_file():
            errors.append(f"[{sdk_label}] fixtures/ directory exists but fixtures/PROVENANCE.md is missing")
        else:
            provenance_text = prov_path.read_text(encoding="utf-8", errors="replace")

        for fpath in _iter_sdk_files(fixtures_dir):
            if fpath.name == "PROVENANCE.md":
                continue
            rel_fixture = fpath.relative_to(fixtures_dir).as_posix()
            if fpath.name not in provenance_text and rel_fixture not in provenance_text:
                errors.append(
                    f"[{sdk_label}] Unregistered fixture '{rel_fixture}' is not documented in fixtures/PROVENANCE.md"
                )

    # 4. Walk all SDK files for fuzz artifacts, coordinate leaks, archives, and GPS EXIF
    for path in _iter_sdk_files(sdk_dir):
        rel = path.relative_to(sdk_dir).as_posix()
        if rel == "publish-manifest.json":
            continue

        suffix = path.suffix.lower()
        if suffix == ".fit" and not rel.startswith("fixtures/"):
            errors.append(f"[{sdk_label}] {rel}: Binary .fit file outside fixtures/ is prohibited")

        try:
            raw = path.read_bytes()
        except OSError as exc:
            errors.append(f"[{sdk_label}] {rel}: Failed reading file ({exc})")
            continue

        errors.extend(_inspect_payload(sdk_label, rel, raw, bboxes, depth=0))

    return errors


def check_workspace(root: Path) -> List[str]:
    errors: List[str] = []
    checked = 0
    for sdk_name in LAYER0_SDKS:
        sdk_dir = root / "packages" / sdk_name
        if sdk_name == "design-system":
            # Dynamic handling: if Track 1B (#46) is absent or has no publish-manifest.json yet, skip cleanly.
            if not (sdk_dir / "publish-manifest.json").is_file():
                continue
        if not sdk_dir.is_dir():
            errors.append(f"Expected Layer-0 SDK directory missing: packages/{sdk_name}")
            continue
        checked += 1
        errors.extend(check_sdk_dir(sdk_dir))

    if checked == 0:
        errors.append(f"No Layer-0 SDKs found under {root / 'packages'}")
    return errors


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Gate 7: TraVerse SDK fixture provenance, synthetic bbox, EXIF GPS & fuzz-artifact checker"
    )
    parser.add_argument("--root", default=".", help="Monorepo root directory (default: current directory)")
    parser.add_argument("--sdk-dir", default=None, help="Audit a single SDK or staged publish directory")
    args = parser.parse_args()

    if args.sdk_dir:
        target = Path(args.sdk_dir).resolve()
        errors = check_sdk_dir(target)
        label = f"SDK ({target})"
    else:
        target = Path(args.root).resolve()
        errors = check_workspace(target)
        label = f"workspace ({target})"

    if errors:
        print(f"SDK FIXTURES & MANIFEST CHECK FAILED for {label}:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print(f"SDK fixtures & manifest check: PASS ({label})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
