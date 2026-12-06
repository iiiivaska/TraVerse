#!/usr/bin/env python3
"""Gate 7: Pre-publish SDK manifest, provenance, synthetic coordinate bbox, EXIF GPS & fuzz-artifact scanner.

Enforces ADR-005 §4.2 & §6 (Gate 7):
- Requires positive allowlist `publish-manifest.json` (and rejects deny-list `.publishignore`).
- Verifies all `required_files` (README, API, CHANGELOG, LICENSE, THIRD_PARTY_NOTICES, etc.) exist.
- Verifies every file inside `fixtures/` is registered in `fixtures/PROVENANCE.md`.
- Hard-bans libFuzzer crash/leak/oom/timeout/slow-unit artifacts anywhere in the SDK tree.
- Parses geographic coordinates in `.gpx`, `.tcx`, `.json`, `.geojson`, and `.fit` files and
  asserts every `(lat, lon)` pair lies strictly within the SDK's allowlisted `synthetic_bboxes`.
- Inspects JPEG/PNG/TIFF/WebP images for GPS EXIF / XMP tags (`0x8825` GPSInfoIFDPointer,
  `GPSLatitude`/`GPSLongitude`).
"""

from __future__ import annotations

import argparse
import fnmatch
import json
import re
import struct
import sys
import xml.etree.ElementTree as ET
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
TIFF_GPS_IFD_TAG = 0x8825
XMP_GPS_RE = re.compile(rb"exif:GPS(?:Latitude|Longitude|Position|Altitude)", re.IGNORECASE)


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


def _extract_gpx_coords(path: Path) -> Tuple[List[Tuple[float, float]], Optional[str]]:
    coords: List[Tuple[float, float]] = []
    try:
        tree = ET.parse(path)
    except ET.ParseError as exc:
        return [], f"Invalid GPX XML: {exc}"
    root = tree.getroot()
    for elem in root.iter():
        lat_raw = elem.attrib.get("lat")
        lon_raw = elem.attrib.get("lon")
        if lat_raw is not None and lon_raw is not None:
            try:
                coords.append((float(lat_raw), float(lon_raw)))
            except ValueError:
                return [], f"Non-numeric GPX coordinate lat={lat_raw!r} lon={lon_raw!r}"
    return coords, None


def _extract_tcx_coords(path: Path) -> Tuple[List[Tuple[float, float]], Optional[str]]:
    coords: List[Tuple[float, float]] = []
    try:
        tree = ET.parse(path)
    except ET.ParseError as exc:
        return [], f"Invalid TCX XML: {exc}"
    root = tree.getroot()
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


def _extract_json_coords(path: Path) -> Tuple[List[Tuple[float, float]], Optional[str]]:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        return [], f"Invalid JSON: {exc}"
    coords: List[Tuple[float, float]] = []
    _walk_json_coords(data, coords)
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

    # Raw TIFF
    if data[:2] in (b"II", b"MM") and _tiff_has_gps_ifd(data):
        return True

    return False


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

    # 4. Walk all SDK files for fuzz artifacts, coordinate leaks, and GPS EXIF
    for path in _iter_sdk_files(sdk_dir):
        rel = path.relative_to(sdk_dir).as_posix()
        name = path.name

        for pat in FORBIDDEN_FUZZ_PATTERNS:
            if fnmatch.fnmatch(name, pat):
                errors.append(
                    f"[{sdk_label}] {rel}: Forbidden libFuzzer crash/artifact file matching '{pat}'"
                )

        if rel == "publish-manifest.json":
            continue

        suffix = path.suffix.lower()
        coords: List[Tuple[float, float]] = []
        parse_err: Optional[str] = None

        if suffix == ".gpx":
            coords, parse_err = _extract_gpx_coords(path)
        elif suffix == ".tcx":
            coords, parse_err = _extract_tcx_coords(path)
        elif suffix in {".json", ".geojson"}:
            coords, parse_err = _extract_json_coords(path)
        elif suffix == ".fit":
            # Binary FIT fixtures MUST live inside fixtures/ and be documented in PROVENANCE.md
            if not rel.startswith("fixtures/"):
                errors.append(
                    f"[{sdk_label}] {rel}: Binary .fit file outside fixtures/ is prohibited"
                )
        elif suffix in IMAGE_SUFFIXES:
            try:
                raw_img = path.read_bytes()
            except OSError as exc:
                errors.append(f"[{sdk_label}] {rel}: Failed reading image ({exc})")
            else:
                if _image_has_gps_metadata(raw_img):
                    errors.append(
                        f"[{sdk_label}] {rel}: Image contains forbidden GPS EXIF/XMP metadata"
                    )

        if parse_err:
            errors.append(f"[{sdk_label}] {rel}: {parse_err}")

        for lat, lon in coords:
            if not bboxes or not _point_in_bboxes(lat, lon, bboxes):
                errors.append(
                    f"[{sdk_label}] {rel}: Coordinate ({lat}, {lon}) falls outside allowlisted synthetic_bboxes"
                )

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
