from __future__ import annotations

import hashlib
import ipaddress
import json
import math
import os
import posixpath
import re
import shutil
import socket
import struct
import subprocess
import tempfile
import warnings
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Callable, Iterable, Mapping, Sequence
from urllib.parse import unquote, urlparse

from region_pack_builder.codec import CodecError, decompress_bytes
from region_pack_builder.epoch import BBox
from region_pack_builder.hex_index import (
    HEX_HEADER_FMT,
    HEX_HEADER_SIZE,
    HEX_RECORD_FMT,
    HEX_RECORD_SIZE,
    validate_hex_index,
)
from region_pack_builder.overview_basemap import (
    PMTilesV3Reader,
    _decode_varint,
    _decompress_internal,
    _hilbert_rotate,
    _skip_protobuf_field,
    decode_pmtiles_directory,
)
from region_pack_builder.routing_tar import CanonicalTile, TAR_BLOCK_SIZE, validate_routing_tar

DEFAULT_FORBIDDEN_GEOJSON_PATH = (
    Path(__file__).resolve().parents[1] / "config" / "forbidden_post2014_territories.geojson"
)

EXCLUDED_BASEMAP_LAYERS: frozenset[str] = frozenset(
    {
        "poi",
        "housenumber",
        "boundary",
        "aeroway",
        "aerodrome_label",
        "mountain_peak",
    }
)

# INVARIANT (Pre-2014 Russia Borders): strictly only the 8 pre-2014 Geofabrik Federal District
# extracts (+ Kaliningrad sub-extract + BBBike Moscow) are permitted for Russian packs.
# `russia-latest.osm.pbf` and `crimean-fed-district*` are unconditionally forbidden.
ALLOWED_RUSSIA_GEOFABRIK_DISTRICTS: tuple[str, ...] = (
    "central-fed-district",
    "northwestern-fed-district",
    "volga-fed-district",
    "ural-fed-district",
    "siberian-fed-district",
    "far-eastern-fed-district",
    "south-fed-district",
    "north-caucasus-fed-district",
    "kaliningrad",
)

ALLOWED_RUSSIA_OSM_SOURCES: frozenset[str] = frozenset(
    {
        *(
            f"https://download.geofabrik.de/russia/{district}-latest.osm.pbf"
            for district in ALLOWED_RUSSIA_GEOFABRIK_DISTRICTS
        ),
        "https://download.bbbike.org/osm/bbbike/Moscow/Moscow.osm.pbf",
    }
)

ALLOWED_RUSSIA_POLY_URLS: frozenset[str] = frozenset(
    f"https://download.geofabrik.de/russia/{district}.poly"
    for district in ALLOWED_RUSSIA_GEOFABRIK_DISTRICTS
)

_DISTRICT_ALT = "|".join(re.escape(d) for d in ALLOWED_RUSSIA_GEOFABRIK_DISTRICTS)
# Geofabrik serves canonical `-latest.osm.pbf` via 301 -> /<district>/<district>-latest.osm.pbf
# and 307 -> /<district>/<district>-YYMMDD.osm.pbf (and 301 -> /<district>/<district>.poly).
_ALLOWED_RUSSIA_GEOFABRIK_OSM_PATH_RE = re.compile(
    rf"^/russia/(?:(?P<d1>{_DISTRICT_ALT})|(?P<d2>{_DISTRICT_ALT})/(?P=d2))-(?:latest|\d{{6}}|\d{{8}})\.osm\.pbf$"
)
_ALLOWED_RUSSIA_GEOFABRIK_POLY_PATH_RE = re.compile(
    rf"^/russia/(?:(?P<d1>{_DISTRICT_ALT})|(?P<d2>{_DISTRICT_ALT})/(?P=d2))\.poly$"
)
_RUSSIA_DISTRICT_SUFFIX_RE = re.compile(
    rf"/(?:(?P<d1>{_DISTRICT_ALT})|(?P<d2>{_DISTRICT_ALT})/(?P=d2))"
    rf"(?:-(?:latest|\d{{6}}|\d{{8}})\.osm\.pbf|\.poly)$"
)

_FORBIDDEN_URL_TOKENS: tuple[str, ...] = (
    "russia-latest.osm.pbf",
    "russia-latest.",
    "russia-internal.osm.pbf",
    "/russia.poly",
    "crimean-fed-district",
    "crimea-latest",
    "/crimea.",
    "/crimea/",
)

_LOOPBACK_HOSTS = frozenset({"localhost", "127.0.0.1", "::1"})

Ring = list[tuple[float, float]]
PolygonRings = tuple[Ring, list[Ring]]


class Pre2014BorderError(ValueError):
    """Raised when a source URL, polygon, or built pack violates pre-2014 border rules."""


def _iterative_unquote(raw: str, *, max_passes: int = 5) -> str:
    cur = raw
    for _ in range(max_passes):
        nxt = unquote(cur)
        if nxt == cur:
            break
        cur = nxt
    return cur


def _canonicalize_url_path(raw_path: str) -> str:
    unquoted = _iterative_unquote(raw_path).replace("\\", "/")
    if not unquoted:
        return "/"
    norm = posixpath.normpath(unquoted)
    if not norm.startswith("/"):
        norm = "/" + norm
    if unquoted.endswith("/") and norm != "/":
        norm += "/"
    return norm


def _validate_https_url_base(
    raw_url: Any, field_name: str, *, allow_loopback_http: bool = False
) -> tuple[str, Any]:
    if not isinstance(raw_url, str) or not raw_url.strip():
        raise Pre2014BorderError(f"{field_name} must be a non-empty HTTPS URL")
    url = raw_url.strip()
    parsed = urlparse(url)
    host = (parsed.hostname or "").lower()
    if parsed.username or parsed.password:
        raise Pre2014BorderError(f"{field_name} must not embed credentials")
    if not host:
        raise Pre2014BorderError(f"{field_name} is missing a host: {url!r}")
    if parsed.scheme == "https":
        return url, parsed
    if allow_loopback_http and parsed.scheme == "http" and host in _LOOPBACK_HOSTS:
        return url, parsed
    raise Pre2014BorderError(f"{field_name} must use https://, got {url!r}")


def _check_forbidden_url_tokens(url: str, parsed: Any, field_name: str) -> str:
    norm_path = _canonicalize_url_path(parsed.path or "")
    decoded_query = _iterative_unquote(parsed.query or "")
    decoded_fragment = _iterative_unquote(parsed.fragment or "")
    candidates = (
        url.lower(),
        _iterative_unquote(url).lower(),
        norm_path.lower(),
        f"{norm_path.rstrip('/')}/".lower(),
        f"{norm_path}?{decoded_query}#{decoded_fragment}".lower(),
    )
    for hay in candidates:
        for token in _FORBIDDEN_URL_TOKENS:
            if token in hay:
                raise Pre2014BorderError(
                    f"Forbidden post-2014/Crimea {field_name} URL rejected ({token!r}): {url!r}"
                )
    return norm_path


def _has_unsafe_path_syntax(url: str, raw_path: str) -> bool:
    if "\\" in url or "\\" in raw_path or "%" in raw_path:
        return True
    return any(seg in (".", "..") for seg in raw_path.split("/"))


def _extract_russia_district_from_url(url: str) -> str | None:
    parsed = urlparse(url)
    match = _RUSSIA_DISTRICT_SUFFIX_RE.search(parsed.path or "")
    if not match:
        return None
    return match.group("d1") or match.group("d2")


def validate_osm_mirror_base_url(raw_url: Any) -> str:
    url, parsed = _validate_https_url_base(raw_url, "osm_mirror_base_url")
    _check_forbidden_url_tokens(url, parsed, "osm_mirror_base_url")
    if parsed.port not in (None, 443):
        raise Pre2014BorderError(
            f"osm_mirror_base_url must use standard HTTPS port 443: {url!r}"
        )
    host = (parsed.hostname or "").lower().rstrip(".")
    if (
        not host
        or host == "localhost"
        or host.endswith(".localhost")
        or host.endswith(".local")
        or host.endswith(".internal")
        or "." not in host
    ):
        raise Pre2014BorderError(
            f"osm_mirror_base_url host is forbidden (local/internal SSRF guard): {url!r}"
        )
    try:
        ipaddress.ip_address(host)
    except ValueError:
        pass
    else:
        raise Pre2014BorderError(
            f"osm_mirror_base_url must use a public DNS hostname, not an IP literal: {url!r}"
        )
    try:
        socket.inet_aton(host)
    except OSError:
        pass
    else:
        raise Pre2014BorderError(
            f"osm_mirror_base_url must use a public DNS hostname, not a shorthand/octal/hex IPv4 literal: {url!r}"
        )
    labels = host.split(".")
    if any(not lbl for lbl in labels) or not re.fullmatch(r"[a-z]{2,63}", labels[-1]):
        raise Pre2014BorderError(
            f"osm_mirror_base_url host must end with a valid ASCII TLD: {url!r}"
        )
    if _has_unsafe_path_syntax(url, parsed.path or ""):
        raise Pre2014BorderError(
            f"osm_mirror_base_url must not contain percent-encoding, backslashes, or dot-segments: {url!r}"
        )
    if parsed.query or parsed.fragment:
        raise Pre2014BorderError(
            f"osm_mirror_base_url must not contain query/fragment parameters: {url!r}"
        )
    return url.rstrip("/")


def _extract_mirror_geofabrik_path(parsed: Any, mirror_base_url: str) -> str | None:
    validated_base = validate_osm_mirror_base_url(mirror_base_url)
    m_parsed = urlparse(validated_base)
    if (
        parsed.scheme != m_parsed.scheme
        or (parsed.hostname or "").lower() != (m_parsed.hostname or "").lower()
        or (parsed.port or 443) != (m_parsed.port or 443)
    ):
        return None
    base_path = m_parsed.path.rstrip("/")
    req_path = parsed.path or ""
    if base_path:
        if not req_path.startswith(base_path + "/"):
            return None
        rel_path = req_path[len(base_path) :]
    else:
        rel_path = req_path
    if base_path.endswith("/russia") and not rel_path.startswith("/russia/"):
        rel_path = "/russia" + rel_path
    return rel_path


def _is_allowed_russia_geofabrik_url(
    parsed: Any,
    path_re: re.Pattern[str],
    *,
    mirror_base_url: str | None = None,
) -> bool:
    host = (parsed.hostname or "").lower()
    if host == "download.geofabrik.de" and parsed.port in (None, 443):
        if path_re.match(parsed.path or ""):
            return True
    if mirror_base_url:
        mirror_rel = _extract_mirror_geofabrik_path(parsed, mirror_base_url)
        if mirror_rel is not None and path_re.match(mirror_rel):
            return True
    return False


def validate_osm_source_url(
    raw_url: Any,
    *,
    pack_id: str | None = None,
    mirror_base_url: str | None = None,
) -> str:
    url, parsed = _validate_https_url_base(raw_url, "osm_source")
    norm_path = _check_forbidden_url_tokens(url, parsed, "osm_source")

    host = (parsed.hostname or "").lower()
    path_lower = norm_path.lower()
    is_russian_pack = isinstance(pack_id, str) and pack_id.startswith("ru-")
    is_geofabrik_russia = host == "download.geofabrik.de" and (
        path_lower.startswith("/russia/") or path_lower.startswith("/russia-")
    )
    mirror_rel = _extract_mirror_geofabrik_path(parsed, mirror_base_url) if mirror_base_url else None
    is_mirror_russia = mirror_rel is not None and (
        mirror_rel.lower().startswith("/russia/") or mirror_rel.lower().startswith("/russia-")
    )

    if is_russian_pack or is_geofabrik_russia or is_mirror_russia:
        if _has_unsafe_path_syntax(url, parsed.path or ""):
            raise Pre2014BorderError(
                f"Russian osm_source URL must not contain percent-encoding, backslashes, or dot-segments: {url!r}"
            )
        if parsed.query or parsed.fragment:
            raise Pre2014BorderError(
                f"Russian osm_source URL must not contain query/fragment parameters: {url!r}"
            )
        if url not in ALLOWED_RUSSIA_OSM_SOURCES and not _is_allowed_russia_geofabrik_url(
            parsed, _ALLOWED_RUSSIA_GEOFABRIK_OSM_PATH_RE, mirror_base_url=mirror_base_url
        ):
            raise Pre2014BorderError(
                f"Russian osm_source URL is not in the pre-2014 Federal District allowlist: {url!r}"
            )
    return url


def validate_poly_url(
    raw_url: Any,
    *,
    pack_id: str | None = None,
    mirror_base_url: str | None = None,
) -> str:
    url, parsed = _validate_https_url_base(raw_url, "poly_url")
    norm_path = _check_forbidden_url_tokens(url, parsed, "poly_url")

    host = (parsed.hostname or "").lower()
    path_lower = norm_path.lower()
    is_russian_pack = isinstance(pack_id, str) and pack_id.startswith("ru-")
    is_geofabrik_russia = host == "download.geofabrik.de" and (
        path_lower.startswith("/russia/") or path_lower == "/russia.poly" or path_lower.startswith("/russia-")
    )
    mirror_rel = _extract_mirror_geofabrik_path(parsed, mirror_base_url) if mirror_base_url else None
    is_mirror_russia = mirror_rel is not None and (
        mirror_rel.lower().startswith("/russia/")
        or mirror_rel.lower() == "/russia.poly"
        or mirror_rel.lower().startswith("/russia-")
    )

    if is_russian_pack or is_geofabrik_russia or is_mirror_russia:
        if _has_unsafe_path_syntax(url, parsed.path or ""):
            raise Pre2014BorderError(
                f"Russian poly_url must not contain percent-encoding, backslashes, or dot-segments: {url!r}"
            )
        if parsed.query or parsed.fragment:
            raise Pre2014BorderError(
                f"Russian poly_url must not contain query/fragment parameters: {url!r}"
            )
        if url not in ALLOWED_RUSSIA_POLY_URLS and not _is_allowed_russia_geofabrik_url(
            parsed, _ALLOWED_RUSSIA_GEOFABRIK_POLY_PATH_RE, mirror_base_url=mirror_base_url
        ):
            raise Pre2014BorderError(
                f"Russian poly_url is not in the pre-2014 Federal District allowlist: {url!r}"
            )
    return url


def resolve_osm_mirror_url(
    source_url: str,
    mirror_base_url: str | None,
    *,
    pack_id: str | None = None,
    kind: str = "osm",
) -> str | None:
    """Build a pre-2014-validated fallback mirror URL for a Geofabrik source or poly URL."""
    if not mirror_base_url or not mirror_base_url.strip():
        return None
    if kind not in ("osm", "poly"):
        raise ValueError(f"Unsupported mirror kind: {kind!r}")

    validated_base = validate_osm_mirror_base_url(mirror_base_url)
    validator = validate_osm_source_url if kind == "osm" else validate_poly_url
    validated_source = validator(source_url, pack_id=pack_id)
    src_parsed = urlparse(validated_source)
    if (src_parsed.hostname or "").lower() != "download.geofabrik.de":
        return None

    m_parsed = urlparse(validated_base)
    base_path = m_parsed.path.rstrip("/")
    src_path = src_parsed.path or ""
    if base_path.endswith("/russia"):
        if not src_path.startswith("/russia/"):
            return None
        mirror_url = validated_base + src_path[len("/russia") :]
    else:
        mirror_url = validated_base + src_path

    return validator(mirror_url, pack_id=pack_id, mirror_base_url=validated_base)


def validate_download_redirect_url(
    original_url: str,
    target_url: str,
    *,
    url_validator: Callable[[str], str] | None = None,
) -> str:
    """Validate an HTTP 30x redirect target against HTTPS downgrade and forbidden border rules."""
    orig_parsed = urlparse(original_url)
    allow_loopback = orig_parsed.scheme == "http" and (orig_parsed.hostname or "").lower() in _LOOPBACK_HOSTS
    url, parsed = _validate_https_url_base(target_url, "redirect_url", allow_loopback_http=allow_loopback)
    if orig_parsed.scheme == "https" and parsed.scheme != "https":
        raise Pre2014BorderError(
            f"Refusing insecure HTTP redirect downgrade from {original_url!r} to {url!r}"
        )
    _check_forbidden_url_tokens(url, parsed, "redirect_url")
    orig_district = _extract_russia_district_from_url(original_url)
    if orig_district is not None:
        target_district = _extract_russia_district_from_url(url)
        if target_district != orig_district:
            raise Pre2014BorderError(
                f"Cross-district redirect rejected: expected {orig_district!r}, got {target_district!r} ({url!r})"
            )
    if url_validator is not None:
        url_validator(url)
    return url


def validate_pack_config(config: Mapping[str, Any]) -> None:
    if not isinstance(config, Mapping):
        raise Pre2014BorderError("Pack config must be a JSON object")
    pack_id = config.get("pack_id")
    if not isinstance(pack_id, str) or not pack_id.strip():
        raise Pre2014BorderError("Pack config missing non-empty 'pack_id'")
    bbox_raw = config.get("bbox")
    if not isinstance(bbox_raw, (list, tuple)) or len(bbox_raw) != 4:
        raise Pre2014BorderError(f"Pack {pack_id!r} missing 4-element 'bbox'")
    BBox.from_values(*bbox_raw)

    if "osm_source" in config:
        validate_osm_source_url(config["osm_source"], pack_id=pack_id)
    if config.get("poly_url"):
        validate_poly_url(config["poly_url"], pack_id=pack_id)
    if config.get("poly_file") is not None:
        pf = config["poly_file"]
        if not isinstance(pf, str) or not pf.strip():
            raise Pre2014BorderError(f"Pack {pack_id!r} has invalid 'poly_file': {pf!r}")
    if config.get("subject_iso_code") is not None:
        own_iso = validate_subject_iso_code(config["subject_iso_code"], pack_id=pack_id)
    else:
        own_iso = None
    if config.get("include_subject_iso_codes_outside_bboxes") is not None:
        validate_include_subjects_outside_bboxes(
            config["include_subject_iso_codes_outside_bboxes"],
            own_subject_iso_code=own_iso,
            pack_id=pack_id,
        )
    for opt_path_field in ("subject_poly_file", "subject_boundaries_geojson", "subject_poly_dir"):
        if config.get(opt_path_field) is not None:
            raw_p = config[opt_path_field]
            if not isinstance(raw_p, str) or not raw_p.strip():
                raise Pre2014BorderError(
                    f"Pack {pack_id!r} has invalid '{opt_path_field}': {raw_p!r}"
                )


def config_requires_planetiler(
    config: Mapping[str, Any],
    *,
    forbidden_geojson: Path = DEFAULT_FORBIDDEN_GEOJSON_PATH,
) -> tuple[bool, str]:
    """Return `(True, reason)` when bbox-only OpenFreeMap extraction is unsafe for this pack."""
    if config.get("poly_url") or config.get("poly_file"):
        return True, "pack defines poly_url/poly_file polygon clipping"
    bbox_raw = config.get("bbox")
    if isinstance(bbox_raw, (list, tuple)) and len(bbox_raw) == 4:
        bbox = BBox.from_values(*bbox_raw)
        index = ForbiddenTerritoryIndex(forbidden_geojson)
        if index.intersects_bbox_exact(bbox.min_lon, bbox.min_lat, bbox.max_lon, bbox.max_lat):
            return True, "pack bbox intersects forbidden_post2014_territories.geojson"
    return False, ""


def poly_cache_path(poly_url: str, cache_dir: Path) -> Path:
    validated = validate_poly_url(poly_url)
    basename = Path(urlparse(validated).path).name or "clip.poly"
    digest = hashlib.sha256(validated.encode("utf-8")).hexdigest()[:12]
    return cache_dir / "polys" / f"{digest}-{basename}"


def _ring_bbox(ring: Sequence[tuple[float, float]]) -> tuple[float, float, float, float]:
    xs = [p[0] for p in ring]
    ys = [p[1] for p in ring]
    return (min(xs), min(ys), max(xs), max(ys))


def _point_on_ring_boundary(lon: float, lat: float, ring: Sequence[tuple[float, float]]) -> bool:
    n = len(ring)
    if n < 3:
        return False
    x1, y1 = ring[-1]
    for x2, y2 in ring:
        if (
            min(x1, x2) - 1e-12 <= lon <= max(x1, x2) + 1e-12
            and min(y1, y2) - 1e-12 <= lat <= max(y1, y2) + 1e-12
        ):
            dx = x2 - x1
            dy = y2 - y1
            cross = (lon - x1) * dy - (lat - y1) * dx
            if abs(cross) <= 1e-12 * max(1.0, abs(dx) + abs(dy)):
                return True
        x1, y1 = x2, y2
    return False


def _point_in_ring(lon: float, lat: float, ring: Sequence[tuple[float, float]]) -> bool:
    """Ray-casting point-in-ring test (returns True if strictly inside or on edge)."""
    n = len(ring)
    if n < 3:
        return False
    if _point_on_ring_boundary(lon, lat, ring):
        return True
    inside = False
    x1, y1 = ring[-1]
    for x2, y2 in ring:
        if (y1 > lat) != (y2 > lat):
            x_intersect = (x2 - x1) * (lat - y1) / (y2 - y1) + x1
            if lon < x_intersect:
                inside = not inside
        x1, y1 = x2, y2
    return inside


def _point_in_polygon_rings(lon: float, lat: float, poly: PolygonRings) -> bool:
    """Parity with Shapely Polygon.covers(): points on exterior or hole edges are covered."""
    exterior, holes = poly
    if not _point_in_ring(lon, lat, exterior):
        return False
    for hole in holes:
        if _point_in_ring(lon, lat, hole) and not _point_on_ring_boundary(lon, lat, hole):
            return False
    return True


def parse_osmosis_poly(text: str) -> list[PolygonRings]:
    """Parse standard Osmosis `.poly` format into `[(exterior_ring, [hole_rings]), ...]`."""
    raw_lines = [line.strip() for line in text.splitlines() if line.strip()]
    if len(raw_lines) < 5:
        raise Pre2014BorderError("Osmosis .poly input is truncated or empty")

    idx = 1  # Line 0 is polygon name
    outers: list[Ring] = []
    holes: list[Ring] = []

    while idx < len(raw_lines):
        header = raw_lines[idx]
        if header.upper() == "END":
            break
        is_hole = header.startswith("!")
        idx += 1
        pts: Ring = []
        while idx < len(raw_lines) and raw_lines[idx].upper() != "END":
            tokens = raw_lines[idx].split()
            if len(tokens) < 2:
                raise Pre2014BorderError(f"Malformed coordinate line in .poly: {raw_lines[idx]!r}")
            try:
                lon = float(tokens[0])
                lat = float(tokens[1])
            except ValueError as exc:
                raise Pre2014BorderError(
                    f"Non-numeric coordinate in .poly: {raw_lines[idx]!r}"
                ) from exc
            if not (math.isfinite(lon) and math.isfinite(lat)):
                raise Pre2014BorderError(f"Non-finite coordinate in .poly: ({lon}, {lat})")
            pts.append((lon, lat))
            idx += 1
        if idx >= len(raw_lines) or raw_lines[idx].upper() != "END":
            raise Pre2014BorderError(f"Unterminated section {header!r} in .poly")
        idx += 1  # consume section END

        if len(pts) < 3:
            raise Pre2014BorderError(f"Ring {header!r} in .poly has fewer than 3 points")
        if pts[0] != pts[-1]:
            pts.append(pts[0])
        if is_hole:
            holes.append(pts)
        else:
            outers.append(pts)

    if not outers:
        raise Pre2014BorderError("Osmosis .poly defines zero outer polygon rings")

    grouped: list[tuple[Ring, list[Ring]]] = [(ring, []) for ring in outers]
    outer_bboxes = [_ring_bbox(ring) for ring in outers]
    for hole in holes:
        sample_lon, sample_lat = hole[0]
        assigned = False
        for o_idx, (outer, hole_list) in enumerate(grouped):
            min_x, min_y, max_x, max_y = outer_bboxes[o_idx]
            if min_x <= sample_lon <= max_x and min_y <= sample_lat <= max_y:
                if _point_in_ring(sample_lon, sample_lat, outer):
                    hole_list.append(hole)
                    assigned = True
                    break
        if not assigned:
            grouped[0][1].append(hole)
    return grouped


def bbox_to_poly_rings(bbox: Sequence[float]) -> list[PolygonRings]:
    box = BBox.from_values(*bbox)
    ring: Ring = [
        (box.min_lon, box.min_lat),
        (box.max_lon, box.min_lat),
        (box.max_lon, box.max_lat),
        (box.min_lon, box.max_lat),
        (box.min_lon, box.min_lat),
    ]
    return [(ring, [])]


def write_osmosis_poly(
    name: str,
    polygons: Sequence[PolygonRings],
    out_path: Path,
) -> Path:
    if not polygons:
        raise Pre2014BorderError("Cannot write empty Osmosis .poly file")
    lines: list[str] = [name or "clip"]
    ring_idx = 1
    for exterior, holes in polygons:
        lines.append(str(ring_idx))
        ring_idx += 1
        pts = list(exterior)
        if pts[0] != pts[-1]:
            pts.append(pts[0])
        for lon, lat in pts:
            lines.append(f"   {lon:.7f}   {lat:.7f}")
        lines.append("END")
        for hole in holes:
            lines.append(f"!{ring_idx}")
            ring_idx += 1
            hpts = list(hole)
            if hpts[0] != hpts[-1]:
                hpts.append(hpts[0])
            for lon, lat in hpts:
                lines.append(f"   {lon:.7f}   {lat:.7f}")
            lines.append("END")
    lines.append("END")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return out_path


def _shapely_geom_to_rings(geom: Any) -> list[PolygonRings]:
    gtype = getattr(geom, "geom_type", "")
    if gtype == "Polygon":
        if geom.is_empty:
            return []
        ext = [(float(x), float(y)) for x, y in geom.exterior.coords]
        holes = [[(float(x), float(y)) for x, y in interior.coords] for interior in geom.interiors]
        return [(ext, holes)]
    if gtype in ("MultiPolygon", "GeometryCollection"):
        out: list[PolygonRings] = []
        for part in geom.geoms:
            out.extend(_shapely_geom_to_rings(part))
        return out
    return []


class PolyClipper:
    """Clips coordinates to `bbox` intersected with an optional Osmosis `.poly` geometry.

    Uses `shapely.prepared.prep` when Shapely is installed, with an exact pure-Python
    ray-casting fallback so unit tests run cleanly on Python 3.9+ stdlib.
    """

    def __init__(
        self,
        bbox: Sequence[float],
        polygons: Sequence[PolygonRings] | None = None,
        *,
        forbidden_index: "ForbiddenTerritoryIndex | None" = None,
    ) -> None:
        self.bbox = BBox.from_values(*bbox)
        self._source_polygons: list[PolygonRings] = list(polygons) if polygons else []
        self._forbidden_index = forbidden_index
        self._shapely_geom: Any = None
        self._shapely_prepared: Any = None
        self._shapely_point_cls: Any = None
        self._poly_bboxes: list[tuple[float, float, float, float]] = [
            _ring_bbox(ext) for ext, _holes in self._source_polygons
        ]
        self._clipped_polygons: list[PolygonRings] | None = None

        try:
            from shapely.geometry import Point, Polygon, box as shapely_box
            from shapely.ops import unary_union
            from shapely.prepared import prep

            bbox_geom = shapely_box(
                self.bbox.min_lon,
                self.bbox.min_lat,
                self.bbox.max_lon,
                self.bbox.max_lat,
            )
            if self._source_polygons:
                built_polys = []
                for ext, holes in self._source_polygons:
                    poly = Polygon(ext, holes)
                    if not poly.is_valid:
                        poly = poly.buffer(0)
                    if not poly.is_empty:
                        built_polys.append(poly)
                if not built_polys:
                    raise Pre2014BorderError("Polygon geometry is empty after validation")
                combined = unary_union(built_polys)
                clipped = combined.intersection(bbox_geom)
                if clipped.is_empty:
                    raise Pre2014BorderError(
                        f"Intersection of .poly and bbox {self.bbox.as_csv()} is empty"
                    )
            else:
                clipped = bbox_geom

            if self._forbidden_index is not None and self._forbidden_index._shapely_union is not None:
                clipped = clipped.difference(self._forbidden_index._shapely_union)
                if clipped.is_empty:
                    raise Pre2014BorderError(
                        f"Clipped geometry for bbox {self.bbox.as_csv()} is empty after excluding forbidden territories"
                    )

            self._shapely_geom = clipped
            self._clipped_polygons = _shapely_geom_to_rings(clipped)
            self._shapely_prepared = prep(self._shapely_geom)
            self._shapely_point_cls = Point
        except ModuleNotFoundError:
            # Pure-stdlib fallback when shapely is absent (e.g. stdlib-only CI unit tests).
            self._shapely_geom = None
            self._shapely_prepared = None
            self._clipped_polygons = (
                list(self._source_polygons)
                if self._source_polygons
                else bbox_to_poly_rings(
                    [self.bbox.min_lon, self.bbox.min_lat, self.bbox.max_lon, self.bbox.max_lat]
                )
            )

    @property
    def has_polygon(self) -> bool:
        return bool(self._source_polygons) or self._forbidden_index is not None

    def contains_lon_lat(self, lon: float, lat: float, *, strict_bbox: bool = False) -> bool:
        if strict_bbox:
            if not (
                self.bbox.min_lon < lon < self.bbox.max_lon
                and self.bbox.min_lat < lat < self.bbox.max_lat
            ):
                return False
        else:
            if not (
                self.bbox.min_lon <= lon <= self.bbox.max_lon
                and self.bbox.min_lat <= lat <= self.bbox.max_lat
            ):
                return False

        if self._forbidden_index is not None and self._forbidden_index.find_territory(lat, lon) is not None:
            return False

        if not self._source_polygons:
            return True

        if self._shapely_prepared is not None:
            return bool(self._shapely_prepared.covers(self._shapely_point_cls(lon, lat)))

        for idx, poly in enumerate(self._source_polygons):
            min_x, min_y, max_x, max_y = self._poly_bboxes[idx]
            if min_x <= lon <= max_x and min_y <= lat <= max_y:
                if _point_in_polygon_rings(lon, lat, poly):
                    return True
        return False

    def write_clip_poly(self, out_path: Path, *, name: str = "clip") -> Path:
        rings = self._clipped_polygons or bbox_to_poly_rings(
            [self.bbox.min_lon, self.bbox.min_lat, self.bbox.max_lon, self.bbox.max_lat]
        )
        return write_osmosis_poly(name, rings, out_path)


_SUBJECT_ISO_CODE_RE = re.compile(r"\A[A-Z]{2}-[A-Z0-9]{2,3}\Z")


def validate_subject_iso_code(raw: Any, *, pack_id: str | None = None) -> str:
    if not isinstance(raw, str) or not raw.strip():
        ctx = f" for pack {pack_id!r}" if pack_id else ""
        raise Pre2014BorderError(f"Invalid subject_iso_code{ctx}: {raw!r}")
    normalized = raw.strip().upper()
    if not _SUBJECT_ISO_CODE_RE.match(normalized):
        ctx = f" for pack {pack_id!r}" if pack_id else ""
        raise Pre2014BorderError(
            f"Invalid subject_iso_code{ctx}: {raw!r} (expected ISO 3166-2 like 'RU-KLU')"
        )
    return normalized


def validate_include_subjects_outside_bboxes(
    raw: Any,
    *,
    own_subject_iso_code: str | None = None,
    pack_id: str | None = None,
) -> dict[str, BBox]:
    ctx = f" for pack {pack_id!r}" if pack_id else ""
    if not isinstance(raw, Mapping) or not raw:
        raise Pre2014BorderError(
            f"include_subject_iso_codes_outside_bboxes{ctx} must be a non-empty mapping of ISO -> bbox"
        )
    parsed: dict[str, BBox] = {}
    for raw_iso, raw_bbox in raw.items():
        iso = validate_subject_iso_code(raw_iso, pack_id=pack_id)
        if own_subject_iso_code is not None and iso == own_subject_iso_code:
            raise Pre2014BorderError(
                f"include_subject_iso_codes_outside_bboxes{ctx} must not reference own subject {iso!r}"
            )
        if not isinstance(raw_bbox, (list, tuple)) or len(raw_bbox) != 4:
            raise Pre2014BorderError(
                f"include_subject_iso_codes_outside_bboxes[{iso!r}]{ctx} must be a 4-element bbox"
            )
        parsed[iso] = BBox.from_values(*raw_bbox)
    return parsed


def _geojson_geometry_to_rings(geom: Mapping[str, Any]) -> list[PolygonRings]:
    gtype = geom.get("type")
    coords = geom.get("coordinates")
    if gtype == "Polygon" and isinstance(coords, list) and coords:
        ext = [(float(pt[0]), float(pt[1])) for pt in coords[0]]
        holes = [[(float(pt[0]), float(pt[1])) for pt in ring] for ring in coords[1:]]
        return [(ext, holes)]
    if gtype == "MultiPolygon" and isinstance(coords, list) and coords:
        out: list[PolygonRings] = []
        for poly in coords:
            if isinstance(poly, list) and poly:
                ext = [(float(pt[0]), float(pt[1])) for pt in poly[0]]
                holes = [[(float(pt[0]), float(pt[1])) for pt in ring] for ring in poly[1:]]
                out.append((ext, holes))
        return out
    return []


@dataclass(frozen=True)
class _SubjectEntry:
    iso_code: str
    bbox: tuple[float, float, float, float]
    polygons: tuple[PolygonRings, ...]
    shapely_prepared: Any = None


class SubjectBoundaryPartition:
    """Disjoint H3 ownership partition over admin_level=4 federal subject polygons.

    INVARIANT (ADR-002 §2.3 & ADR-0008 §3): every coordinate belongs to at most one
    subject pack; points falling on an exact shared boundary edge resolve deterministically
    to the lexicographically smallest `subject_iso_code`.
    """

    def __init__(self, subject_polygons: Mapping[str, Sequence[PolygonRings]]) -> None:
        if not isinstance(subject_polygons, Mapping) or not subject_polygons:
            raise Pre2014BorderError("SubjectBoundaryPartition requires at least one subject polygon")

        shapely_point_cls: Any = None
        shapely_polygon_cls: Any = None
        shapely_union: Any = None
        shapely_prep: Any = None
        try:
            from shapely.geometry import Point, Polygon
            from shapely.ops import unary_union
            from shapely.prepared import prep

            shapely_point_cls = Point
            shapely_polygon_cls = Polygon
            shapely_union = unary_union
            shapely_prep = prep
        except ModuleNotFoundError:
            pass

        self._shapely_point_cls = shapely_point_cls
        entries: dict[str, _SubjectEntry] = {}
        for raw_iso, polys in sorted(subject_polygons.items()):
            iso = validate_subject_iso_code(raw_iso)
            poly_list = list(polys)
            if not poly_list:
                raise Pre2014BorderError(f"Subject polygon list for {iso!r} is empty")
            ring_boxes = [_ring_bbox(ext) for ext, _holes in poly_list]
            overall_bbox = (
                min(b[0] for b in ring_boxes),
                min(b[1] for b in ring_boxes),
                max(b[2] for b in ring_boxes),
                max(b[3] for b in ring_boxes),
            )
            prepared = None
            if shapely_polygon_cls is not None:
                built = []
                for ext, holes in poly_list:
                    poly = shapely_polygon_cls(ext, holes)
                    if not poly.is_valid:
                        poly = poly.buffer(0)
                    if not poly.is_empty:
                        built.append(poly)
                if not built:
                    raise Pre2014BorderError(f"Subject polygon for {iso!r} is empty after validation")
                prepared = shapely_prep(shapely_union(built))
            entries[iso] = _SubjectEntry(
                iso_code=iso,
                bbox=overall_bbox,
                polygons=tuple(poly_list),
                shapely_prepared=prepared,
            )

        self._entries: dict[str, _SubjectEntry] = entries
        self._ordered_entries: tuple[_SubjectEntry, ...] = tuple(entries[k] for k in sorted(entries))

    @property
    def subject_codes(self) -> frozenset[str]:
        return frozenset(self._entries.keys())

    def owner_subject_for_lon_lat(self, lon: float, lat: float) -> str | None:
        # Ordered lexicographically by iso_code: the first covering subject is deterministically min(matches).
        pt = self._shapely_point_cls(lon, lat) if self._shapely_point_cls is not None else None
        for entry in self._ordered_entries:
            min_x, min_y, max_x, max_y = entry.bbox
            if not (min_x <= lon <= max_x and min_y <= lat <= max_y):
                continue
            if entry.shapely_prepared is not None and pt is not None:
                if entry.shapely_prepared.covers(pt):
                    return entry.iso_code
            else:
                if any(_point_in_polygon_rings(lon, lat, poly) for poly in entry.polygons):
                    return entry.iso_code
        return None

    def clipper_for(
        self,
        subject_iso_code: str,
        *,
        include_subjects_outside_bboxes: Mapping[str, BBox] | None = None,
        pack_bbox: BBox | None = None,
    ) -> "SubjectBoundaryClipper":
        iso = validate_subject_iso_code(subject_iso_code)
        if iso not in self._entries:
            raise Pre2014BorderError(
                f"Subject polygon {iso!r} not found in subject boundary partition "
                f"(available: {sorted(self._entries)})"
            )
        return SubjectBoundaryClipper(
            self,
            iso,
            include_subjects_outside_bboxes=include_subjects_outside_bboxes,
            pack_bbox=pack_bbox,
        )

    @classmethod
    def from_geojson_dict(cls, raw: Mapping[str, Any]) -> "SubjectBoundaryPartition":
        if not isinstance(raw, Mapping) or raw.get("type") != "FeatureCollection":
            raise Pre2014BorderError("Subject boundaries GeoJSON must be a FeatureCollection")
        features = raw.get("features")
        if not isinstance(features, list) or not features:
            raise Pre2014BorderError("Subject boundaries GeoJSON contains no features")
        by_iso: dict[str, list[PolygonRings]] = {}
        for feat in features:
            if not isinstance(feat, Mapping):
                continue
            props = feat.get("properties") or {}
            geom = feat.get("geometry") or {}
            raw_iso = props.get("ISO3166-2") or props.get("subject_iso_code") or props.get("iso_code")
            if not raw_iso:
                continue
            iso = validate_subject_iso_code(raw_iso)
            rings = _geojson_geometry_to_rings(geom)
            if rings:
                by_iso.setdefault(iso, []).extend(rings)
        if not by_iso:
            raise Pre2014BorderError(
                "Subject boundaries GeoJSON contains no valid ISO3166-2 / subject_iso_code polygons"
            )
        return cls(by_iso)

    @classmethod
    def from_geojson_file(cls, path: Path) -> "SubjectBoundaryPartition":
        if not path.is_file():
            raise Pre2014BorderError(f"Missing subject boundaries GeoJSON: {path}")
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise Pre2014BorderError(f"Invalid subject boundaries GeoJSON at {path}: {exc}") from exc
        return cls.from_geojson_dict(raw)

    @classmethod
    def from_poly_dir(cls, poly_dir: Path) -> "SubjectBoundaryPartition":
        if not poly_dir.is_dir():
            raise Pre2014BorderError(f"Missing subject boundary .poly directory: {poly_dir}")
        by_iso: dict[str, list[PolygonRings]] = {}
        for fp in sorted(poly_dir.glob("*.poly")):
            iso = validate_subject_iso_code(fp.stem)
            by_iso[iso] = parse_osmosis_poly(fp.read_text(encoding="utf-8"))
        if not by_iso:
            raise Pre2014BorderError(f"No .poly files found in subject boundary directory: {poly_dir}")
        return cls(by_iso)


class SubjectBoundaryClipper:
    """Subject-scoped H3 ownership gate backed by a `SubjectBoundaryPartition`."""

    def __init__(
        self,
        partition: SubjectBoundaryPartition,
        subject_iso_code: str,
        *,
        include_subjects_outside_bboxes: Mapping[str, BBox] | None = None,
        pack_bbox: BBox | None = None,
    ) -> None:
        iso = validate_subject_iso_code(subject_iso_code)
        if iso not in partition.subject_codes:
            raise Pre2014BorderError(
                f"Subject polygon {iso!r} not found in subject boundary partition"
            )
        extra: dict[str, BBox] = {}
        if include_subjects_outside_bboxes:
            for raw_other, other_bbox in include_subjects_outside_bboxes.items():
                other_iso = validate_subject_iso_code(raw_other)
                if other_iso == iso:
                    raise Pre2014BorderError(
                        f"include_subjects_outside_bboxes must not reference own subject {iso!r}"
                    )
                if other_iso not in partition.subject_codes:
                    raise Pre2014BorderError(
                        f"Absorbed subject polygon {other_iso!r} not found in subject boundary partition"
                    )
                extra[other_iso] = other_bbox
        self.partition = partition
        self.subject_iso_code = iso
        self._include_subjects_outside_bboxes: dict[str, BBox] = extra
        self._pack_bbox: BBox | None = pack_bbox

    def owns_lon_lat(self, lon: float, lat: float) -> bool:
        if self._pack_bbox is not None:
            if not (
                self._pack_bbox.min_lon < lon < self._pack_bbox.max_lon
                and self._pack_bbox.min_lat < lat < self._pack_bbox.max_lat
            ):
                return False
        owner = self.partition.owner_subject_for_lon_lat(lon, lat)
        if owner == self.subject_iso_code:
            return True
        if owner is not None and owner in self._include_subjects_outside_bboxes:
            excl = self._include_subjects_outside_bboxes[owner]
            # Mirror graph_cells(strict_bbox=True): strictly inside `excl` belongs to `owner`'s city pack;
            # on or outside `excl` (e.g. TiNAO/Zelenograd outside MKAD) is absorbed with zero overlap/gap.
            if not (excl.min_lon < lon < excl.max_lon and excl.min_lat < lat < excl.max_lat):
                return True
        return False

    def filter_h3_indices(
        self,
        h3_indices: Iterable[int],
        *,
        cell_to_latlng: Callable[[int], tuple[float, float]] | None = None,
    ) -> list[int]:
        if cell_to_latlng is None:
            try:
                import h3 as _h3  # type: ignore[import-not-found]
            except ModuleNotFoundError as exc:
                raise Pre2014BorderError(
                    "Filtering H3 indices by subject boundary requires 'h3' or an explicit cell_to_latlng resolver"
                ) from exc
            resolver: Callable[[int], tuple[float, float]] = lambda c: _h3.cell_to_latlng(
                _h3.int_to_str(c) if isinstance(c, int) else c
            )
        else:
            resolver = cell_to_latlng
        kept: list[int] = []
        for cell in h3_indices:
            lat, lon = resolver(cell)
            if self.owns_lon_lat(lon, lat):
                kept.append(cell)
        return kept


def _resolve_relative_config_path(raw_path: str | Path, config_base_dir: Path | None) -> Path:
    p = Path(str(raw_path))
    if p.is_absolute():
        return p.resolve()
    candidate = (config_base_dir / p) if config_base_dir is not None else p
    if not candidate.is_file() and not candidate.is_dir():
        candidate = Path(__file__).resolve().parents[1] / p
    return candidate.resolve()


def resolve_subject_boundary_clipper(
    config: Mapping[str, Any],
    *,
    subject_partition: SubjectBoundaryPartition | None = None,
    subject_boundaries_geojson: Path | None = None,
    subject_poly_dir: Path | None = None,
    osm_source_pbf: Path | None = None,
    admin4_extractor: Callable[[Path], SubjectBoundaryPartition] | None = None,
    config_base_dir: Path | None = None,
) -> SubjectBoundaryClipper | None:
    """Resolve fail-closed subject H3 ownership clipper when `subject_iso_code` is configured."""
    raw_iso = config.get("subject_iso_code")
    if raw_iso is None:
        return None
    pack_id = str(config.get("pack_id", ""))
    iso = validate_subject_iso_code(raw_iso, pack_id=pack_id)
    pack_bbox = BBox.from_values(*config["bbox"]) if config.get("bbox") is not None else None
    include_outside: dict[str, BBox] | None = None
    if config.get("include_subject_iso_codes_outside_bboxes") is not None:
        include_outside = validate_include_subjects_outside_bboxes(
            config["include_subject_iso_codes_outside_bboxes"],
            own_subject_iso_code=iso,
            pack_id=pack_id,
        )

    if subject_partition is not None:
        return subject_partition.clipper_for(
            iso,
            include_subjects_outside_bboxes=include_outside,
            pack_bbox=pack_bbox,
        )

    geojson_arg = subject_boundaries_geojson or config.get("subject_boundaries_geojson")
    if geojson_arg is not None:
        gpath = _resolve_relative_config_path(geojson_arg, config_base_dir)
        return SubjectBoundaryPartition.from_geojson_file(gpath).clipper_for(
            iso,
            include_subjects_outside_bboxes=include_outside,
            pack_bbox=pack_bbox,
        )

    poly_dir_arg = subject_poly_dir or config.get("subject_poly_dir")
    if poly_dir_arg is not None:
        dpath = _resolve_relative_config_path(poly_dir_arg, config_base_dir)
        return SubjectBoundaryPartition.from_poly_dir(dpath).clipper_for(
            iso,
            include_subjects_outside_bboxes=include_outside,
            pack_bbox=pack_bbox,
        )

    if config.get("subject_poly_file"):
        if include_outside:
            raise Pre2014BorderError(
                f"Pack {pack_id!r} uses include_subject_iso_codes_outside_bboxes and requires a "
                "multi-subject partition (osm_source_pbf, subject_poly_dir, or subject_boundaries_geojson)"
            )
        spath = _resolve_relative_config_path(config["subject_poly_file"], config_base_dir)
        if not spath.is_file():
            raise Pre2014BorderError(
                f"Configured subject_poly_file for {pack_id!r} does not exist: {config['subject_poly_file']!r}"
            )
        warnings.warn(
            f"Pack {pack_id!r} uses single-subject subject_poly_file ({spath.name}) without neighboring "
            "subject polygons; cross-border edge tie-breaking requires a multi-subject PBF or subject_poly_dir.",
            UserWarning,
            stacklevel=2,
        )
        polygons = parse_osmosis_poly(spath.read_text(encoding="utf-8"))
        return SubjectBoundaryPartition({iso: polygons}).clipper_for(iso, pack_bbox=pack_bbox)

    if osm_source_pbf is not None:
        if admin4_extractor is None:
            raise Pre2014BorderError(
                f"Pack {pack_id!r} defines subject_iso_code={iso!r} with osm_source_pbf, "
                "but no admin_level=4 extractor was supplied"
            )
        partition = admin4_extractor(osm_source_pbf)
        return partition.clipper_for(
            iso,
            include_subjects_outside_bboxes=include_outside,
            pack_bbox=pack_bbox,
        )

    raise Pre2014BorderError(
        f"Pack {pack_id!r} defines subject_iso_code={iso!r}, but no subject boundary source "
        "(subject_partition, subject_boundaries_geojson, subject_poly_dir, subject_poly_file, "
        "or osm_source_pbf) was provided; refusing to silently skip subject H3 filtering"
    )


def resolve_poly_clipper(
    config: Mapping[str, Any],
    cache_dir: Path,
    downloader: Callable[[str, Path], Path] | None = None,
    *,
    config_base_dir: Path | None = None,
    forbidden_geojson: Path = DEFAULT_FORBIDDEN_GEOJSON_PATH,
) -> PolyClipper:
    validate_pack_config(config)
    pack_id = str(config.get("pack_id", ""))
    bbox = config["bbox"]
    poly_file = config.get("poly_file")
    poly_url = config.get("poly_url")

    forbidden_index: ForbiddenTerritoryIndex | None = None
    if pack_id.startswith("ru-") and forbidden_geojson.is_file():
        candidate_idx = ForbiddenTerritoryIndex(forbidden_geojson)
        b = BBox.from_values(*bbox)
        if candidate_idx.intersects_bbox_exact(b.min_lon, b.min_lat, b.max_lon, b.max_lat):
            forbidden_index = candidate_idx

    if poly_file:
        raw_path = Path(str(poly_file))
        if not raw_path.is_absolute():
            candidate = (config_base_dir / raw_path) if config_base_dir is not None else raw_path
            if not candidate.is_file():
                candidate = Path(__file__).resolve().parents[1] / raw_path
            poly_path = candidate.resolve()
        else:
            poly_path = raw_path.resolve()
        if not poly_path.is_file():
            raise Pre2014BorderError(f"Configured poly_file does not exist: {poly_file!r}")
        polygons = parse_osmosis_poly(poly_path.read_text(encoding="utf-8"))
        return PolyClipper(bbox, polygons, forbidden_index=forbidden_index)

    if poly_url:
        validated_url = validate_poly_url(poly_url, pack_id=pack_id)
        dest = poly_cache_path(validated_url, cache_dir)
        if not dest.is_file():
            if downloader is None:
                raise Pre2014BorderError(
                    f"poly_url {validated_url!r} is not cached at {dest} and no downloader was supplied"
                )
            downloader(validated_url, dest)
        polygons = parse_osmosis_poly(dest.read_text(encoding="utf-8"))
        return PolyClipper(bbox, polygons, forbidden_index=forbidden_index)

    return PolyClipper(bbox, None, forbidden_index=forbidden_index)


@dataclass(frozen=True)
class _ForbiddenFeature:
    territory_id: str
    name: str
    category: str
    bbox: tuple[float, float, float, float]
    polygons: tuple[PolygonRings, ...]
    shapely_geom: Any = None
    shapely_prepared: Any = None


class ForbiddenTerritoryIndex:
    """Spatial index over `forbidden_post2014_territories.geojson` (Shapely or pure stdlib)."""

    def __init__(self, geojson_path: Path = DEFAULT_FORBIDDEN_GEOJSON_PATH) -> None:
        if not geojson_path.is_file():
            raise Pre2014BorderError(f"Missing forbidden territories GeoJSON: {geojson_path}")
        try:
            raw = json.loads(geojson_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise Pre2014BorderError(f"Failed to parse {geojson_path}: {exc}") from exc
        if raw.get("type") != "FeatureCollection" or not isinstance(raw.get("features"), list):
            raise Pre2014BorderError(f"{geojson_path} must be a GeoJSON FeatureCollection")

        try:
            from shapely.geometry import Point, box as shapely_box, shape as shapely_shape
            from shapely.ops import unary_union
            from shapely.prepared import prep as shapely_prep
        except ModuleNotFoundError:
            Point = None  # type: ignore[assignment]
            shapely_box = None  # type: ignore[assignment]
            shapely_shape = None  # type: ignore[assignment]
            unary_union = None  # type: ignore[assignment]
            shapely_prep = None  # type: ignore[assignment]

        self._point_cls = Point
        self._box_fn = shapely_box
        features: list[_ForbiddenFeature] = []
        shapely_geoms: list[Any] = []
        min_x = 180.0
        min_y = 90.0
        max_x = -180.0
        max_y = -90.0

        for idx, feat in enumerate(raw["features"]):
            props = feat.get("properties") or {}
            tid = str(props.get("id") or f"territory_{idx}")
            name = str(props.get("name") or tid)
            category = str(props.get("category") or "post2014_excluded")
            geom = feat.get("geometry") or {}
            gtype = geom.get("type")
            coords = geom.get("coordinates")

            polys: list[PolygonRings] = []
            if gtype == "Polygon":
                ext = [(float(p[0]), float(p[1])) for p in coords[0]]
                holes = [[(float(p[0]), float(p[1])) for p in ring] for ring in coords[1:]]
                polys.append((ext, holes))
            elif gtype == "MultiPolygon":
                for part in coords:
                    ext = [(float(p[0]), float(p[1])) for p in part[0]]
                    holes = [[(float(p[0]), float(p[1])) for p in ring] for ring in part[1:]]
                    polys.append((ext, holes))
            else:
                raise Pre2014BorderError(
                    f"Unsupported geometry type {gtype!r} in {geojson_path} feature {tid!r}"
                )

            f_min_x = min(_ring_bbox(ext)[0] for ext, _ in polys)
            f_min_y = min(_ring_bbox(ext)[1] for ext, _ in polys)
            f_max_x = max(_ring_bbox(ext)[2] for ext, _ in polys)
            f_max_y = max(_ring_bbox(ext)[3] for ext, _ in polys)
            min_x = min(min_x, f_min_x)
            min_y = min(min_y, f_min_y)
            max_x = max(max_x, f_max_x)
            max_y = max(max_y, f_max_y)

            sgeom = None
            prepared = None
            if shapely_shape is not None and shapely_prep is not None:
                sgeom = shapely_shape(geom)
                if not sgeom.is_valid:
                    raise Pre2014BorderError(f"Invalid GeoJSON polygon for {tid!r} in {geojson_path}")
                shapely_geoms.append(sgeom)
                prepared = shapely_prep(sgeom)

            features.append(
                _ForbiddenFeature(
                    territory_id=tid,
                    name=name,
                    category=category,
                    bbox=(f_min_x, f_min_y, f_max_x, f_max_y),
                    polygons=tuple(polys),
                    shapely_geom=sgeom,
                    shapely_prepared=prepared,
                )
            )

        if not features:
            raise Pre2014BorderError(f"GeoJSON {geojson_path} contains zero features")

        self.path = geojson_path
        self.features = tuple(features)
        self.union_bbox = (min_x, min_y, max_x, max_y)
        self._shapely_union = unary_union(shapely_geoms) if (unary_union is not None and shapely_geoms) else None

    @property
    def territory_ids(self) -> tuple[str, ...]:
        return tuple(f.territory_id for f in self.features)

    def intersects_bbox(self, west: float, south: float, east: float, north: float) -> bool:
        u_w, u_s, u_e, u_n = self.union_bbox
        return not (east < u_w or west > u_e or north < u_s or south > u_n)

    def intersects_bbox_exact(self, west: float, south: float, east: float, north: float) -> bool:
        if not self.intersects_bbox(west, south, east, north):
            return False
        if self._box_fn is not None:
            rect = self._box_fn(west, south, east, north)
            for feat in self.features:
                if feat.shapely_prepared is not None and feat.shapely_prepared.intersects(rect):
                    return True
            return False
        # Pure-stdlib fallback: check per-feature bbox overlap + corner containment + vertex inclusion.
        for feat in self.features:
            fw, fs, fe, fn = feat.bbox
            if east < fw or west > fe or north < fs or south > fn:
                continue
            for poly in feat.polygons:
                ext, _holes = poly
                for lon, lat in ext:
                    if west <= lon <= east and south <= lat <= north:
                        return True
                for cx, cy in ((west, south), (east, south), (east, north), (west, north)):
                    if _point_in_polygon_rings(cx, cy, poly):
                        return True
        return False

    def find_territory(self, lat: float, lon: float) -> str | None:
        u_w, u_s, u_e, u_n = self.union_bbox
        if not (u_w <= lon <= u_e and u_s <= lat <= u_n):
            return None
        point = self._point_cls(lon, lat) if self._point_cls is not None else None
        for feat in self.features:
            fw, fs, fe, fn = feat.bbox
            if not (fw <= lon <= fe and fs <= lat <= fn):
                continue
            if feat.shapely_prepared is not None and point is not None:
                # Use covers() so boundary vertices/edges match stdlib _point_in_ring().
                if feat.shapely_prepared.covers(point):
                    return feat.territory_id
            else:
                for poly in feat.polygons:
                    if _point_in_polygon_rings(lon, lat, poly):
                        return feat.territory_id
        return None


def _redact_coord(lat: float, lon: float) -> str:
    """Coarsen coordinate to 0.01 deg (~1.1 km) for safe violation reporting."""
    ns = "N" if lat >= 0 else "S"
    ew = "E" if lon >= 0 else "W"
    return f"~{abs(lat):.2f}{ns}, {abs(lon):.2f}{ew}"


def tileid_to_zxy(tile_id: int) -> tuple[int, int, int]:
    """Inverse PMTiles v3 Hilbert curve `tile_id -> (z, x, y)` (pure Python stdlib)."""
    if tile_id < 0:
        raise Pre2014BorderError(f"tile_id must be non-negative, got {tile_id}")
    acc = 0
    for z in range(27):
        num_tiles = 1 << (2 * z)
        if tile_id < acc + num_tiles:
            pos = tile_id - acc
            dim = 1 << z
            x = 0
            y = 0
            s = 1
            t = pos
            while s < dim:
                rx = 1 & (t // 2)
                ry = 1 & (t ^ rx)
                x, y = _hilbert_rotate(s, x, y, rx, ry)
                x += s * rx
                y += s * ry
                t //= 4
                s *= 2
            return (z, x, y)
        acc += num_tiles
    raise Pre2014BorderError(f"tile_id exceeds PMTiles v3 zoom 26 range: {tile_id}")


def _tile_bounds_lon_lat(z: int, x: int, y: int) -> tuple[float, float, float, float]:
    n = float(1 << z)
    west = (x / n) * 360.0 - 180.0
    east = ((x + 1) / n) * 360.0 - 180.0
    north = math.degrees(math.atan(math.sinh(math.pi * (1.0 - 2.0 * y / n))))
    south = math.degrees(math.atan(math.sinh(math.pi * (1.0 - 2.0 * (y + 1) / n))))
    return (west, south, east, north)


def _tile_pixel_to_lat_lon(
    z: int, x: int, y: int, px: float, py: float, extent: int
) -> tuple[float, float]:
    n = float(1 << z)
    lon = ((x + px / extent) / n) * 360.0 - 180.0
    lat = math.degrees(math.atan(math.sinh(math.pi * (1.0 - 2.0 * (y + py / extent) / n))))
    return (lat, lon)


def _decode_zigzag(val: int) -> int:
    return (val >> 1) ^ -(val & 1)


def extract_mvt_place_points(
    mvt_bytes: bytes, z: int, x: int, y: int
) -> list[tuple[float, float]]:
    """Extract all `(lat, lon)` coordinates from the MVT v2 `place` layer using stdlib only."""
    points: list[tuple[float, float]] = []
    pos = 0
    end = len(mvt_bytes)
    while pos < end:
        key, pos = _decode_varint(mvt_bytes, pos)
        field_num = key >> 3
        wire_type = key & 0x7
        if field_num == 3 and wire_type == 2:
            layer_len, pos = _decode_varint(mvt_bytes, pos)
            if pos + layer_len > end:
                raise Pre2014BorderError("Truncated MVT Layer message")
            layer_buf = mvt_bytes[pos : pos + layer_len]
            pos += layer_len

            layer_name: str | None = None
            extent = 4096
            raw_features: list[bytes] = []
            lpos = 0
            lend = len(layer_buf)
            while lpos < lend:
                lkey, lpos = _decode_varint(layer_buf, lpos)
                lfield = lkey >> 3
                lwire = lkey & 0x7
                if lfield == 1 and lwire == 2:
                    nlen, lpos = _decode_varint(layer_buf, lpos)
                    layer_name = layer_buf[lpos : lpos + nlen].decode("utf-8")
                    lpos += nlen
                elif lfield == 2 and lwire == 2:
                    flen, lpos = _decode_varint(layer_buf, lpos)
                    raw_features.append(layer_buf[lpos : lpos + flen])
                    lpos += flen
                elif lfield == 5 and lwire == 0:
                    extent, lpos = _decode_varint(layer_buf, lpos)
                else:
                    lpos = _skip_protobuf_field(layer_buf, lpos, lwire)

            if layer_name != "place":
                continue
            if extent <= 0:
                extent = 4096

            for fbuf in raw_features:
                fpos = 0
                fend = len(fbuf)
                geom_bytes: bytes | None = None
                while fpos < fend:
                    fkey, fpos = _decode_varint(fbuf, fpos)
                    ffield = fkey >> 3
                    fwire = fkey & 0x7
                    if ffield == 4 and fwire == 2:
                        glen, fpos = _decode_varint(fbuf, fpos)
                        geom_bytes = fbuf[fpos : fpos + glen]
                        fpos += glen
                    else:
                        fpos = _skip_protobuf_field(fbuf, fpos, fwire)
                if not geom_bytes:
                    continue

                gpos = 0
                gend = len(geom_bytes)
                cx = 0
                cy = 0
                while gpos < gend:
                    cmd_int, gpos = _decode_varint(geom_bytes, gpos)
                    cmd_id = cmd_int & 0x7
                    cmd_count = cmd_int >> 3
                    if cmd_id in (1, 2):  # MoveTo or LineTo
                        for _ in range(cmd_count):
                            raw_dx, gpos = _decode_varint(geom_bytes, gpos)
                            raw_dy, gpos = _decode_varint(geom_bytes, gpos)
                            cx += _decode_zigzag(raw_dx)
                            cy += _decode_zigzag(raw_dy)
                            points.append(_tile_pixel_to_lat_lon(z, x, y, cx, cy, extent))
                    elif cmd_id == 7:  # ClosePath
                        continue
                    else:
                        break
        else:
            pos = _skip_protobuf_field(mvt_bytes, pos, wire_type)
    return points


def _iter_pmtiles_tile_entries(
    reader: PMTilesV3Reader,
) -> Iterable[tuple[int, int, int, int]]:
    """Yield `(tile_id, offset, length, run_length)` across root and leaf directories."""

    def _walk(entries: Sequence[tuple[int, int, int, int]], depth: int) -> Iterable[tuple[int, int, int, int]]:
        if depth > 4:
            raise Pre2014BorderError("PMTiles leaf directory nesting exceeded depth 4")
        for tile_id, offset, length, run_length in entries:
            if run_length == 0:
                lstart = reader.leaf_dirs_offset + offset
                lend = lstart + length
                raw_leaf = reader._data[lstart:lend]
                leaf_entries = decode_pmtiles_directory(
                    _decompress_internal(raw_leaf, reader.internal_compression)
                )
                yield from _walk(leaf_entries, depth + 1)
            else:
                yield (tile_id, offset, length, run_length)

    yield from _walk(reader._root_entries, 0)


def _decode_h3_cells_batch(
    cells: Sequence[int],
    *,
    cell_to_latlng: Callable[[int], tuple[float, float]] | None = None,
    allow_uv_h3_helper: bool = True,
) -> list[tuple[float, float]]:
    if not cells:
        return []
    if cell_to_latlng is not None:
        return [cell_to_latlng(c) for c in cells]

    try:
        import h3  # type: ignore[import-not-found]

        return [h3.cell_to_latlng(f"{c:x}") for c in cells]
    except ModuleNotFoundError:
        pass

    uv = shutil.which("uv") if allow_uv_h3_helper and not os.environ.get("TRAVERSE_NO_UV_FALLBACK") else None
    if uv:
        helper_code = (
            "import h3, sys\n"
            "for line in sys.stdin:\n"
            "    s = line.strip()\n"
            "    if not s: continue\n"
            "    lat, lon = h3.cell_to_latlng(s)\n"
            "    sys.stdout.write(f'{lat:.7f} {lon:.7f}\\n')\n"
        )
        payload = "\n".join(f"{c:x}" for c in cells) + "\n"
        proc = subprocess.run(
            [
                uv,
                "run",
                "--no-project",
                "--python",
                "3.12",
                "--with",
                "h3==4.5.1",
                "python",
                "-c",
                helper_code,
            ],
            input=payload,
            capture_output=True,
            text=True,
            check=False,
        )
        if proc.returncode == 0:
            coords: list[tuple[float, float]] = []
            for line in proc.stdout.splitlines():
                parts = line.split()
                if len(parts) == 2:
                    coords.append((float(parts[0]), float(parts[1])))
            if len(coords) == len(cells):
                return coords

    raise Pre2014BorderError(
        "h3 package is required to decode hex_index.bin.zst for strict pre-2014 border verification "
        "(run via `uv run --with-requirements pipelines/region-pack-builder/requirements-moscow-live.txt`)"
    )


def _read_hex_cells(hex_path: Path) -> list[int]:
    validate_hex_index(hex_path)
    raw, _codec = decompress_bytes(hex_path.read_bytes())
    header = struct.unpack(HEX_HEADER_FMT, raw[:HEX_HEADER_SIZE])
    record_count = header[4]
    payload = raw[HEX_HEADER_SIZE:]
    cells: list[int] = []
    for idx in range(record_count):
        h3_cell, _elev, _surface, _rflags = struct.unpack_from(
            HEX_RECORD_FMT, payload, idx * HEX_RECORD_SIZE
        )
        cells.append(h3_cell)
    return cells


def _extract_tar_tiles(tar_path: Path, dest_dir: Path) -> tuple[list[CanonicalTile], bool]:
    """Extract validated POSIX ustar .gph members; returns `(tiles, all_synthetic_stubs)`."""
    raw = tar_path.read_bytes()
    file_size = len(raw)
    offset = 0
    tiles: list[CanonicalTile] = []
    all_synthetic = True

    while offset < file_size:
        hdr = raw[offset : offset + TAR_BLOCK_SIZE]
        if hdr == b"\x00" * TAR_BLOCK_SIZE:
            break
        base_name = hdr[0:100].split(b"\x00", 1)[0].decode("ascii")
        prefix = hdr[345:500].split(b"\x00", 1)[0].decode("ascii")
        member = f"{prefix}/{base_name}" if prefix else base_name
        size = int(hdr[124:136].strip(b"\x00 ").decode("ascii"), 8)
        data_offset = offset + TAR_BLOCK_SIZE
        payload = raw[data_offset : data_offset + size]
        if not payload.startswith(b"TVTILEv1"):
            all_synthetic = False
        ct = CanonicalTile.from_rel_path(member)
        out_fp = dest_dir / ct.rel_path
        out_fp.parent.mkdir(parents=True, exist_ok=True)
        out_fp.write_bytes(payload)
        tiles.append(ct)
        rem = size % TAR_BLOCK_SIZE
        pad = 0 if rem == 0 else TAR_BLOCK_SIZE - rem
        offset = data_offset + size + pad
    return tiles, (bool(tiles) and all_synthetic)


def _check_routing_tar_borders(
    routing_tar_path: Path,
    index: ForbiddenTerritoryIndex,
    pack_id: str,
    *,
    max_samples: int = 10,
    allow_uv_valhalla_helper: bool = True,
) -> tuple[int, int, list[dict[str, Any]], str]:
    summary = validate_routing_tar(routing_tar_path)
    violations: list[dict[str, Any]] = []
    violation_count = 0
    checked = 0

    with tempfile.TemporaryDirectory(prefix="rpb-border-rt-") as tmp:
        tiles_dir = Path(tmp) / "tiles"
        tiles, all_synthetic = _extract_tar_tiles(routing_tar_path, tiles_dir)

        if all_synthetic:
            # Synthetic fixture stubs (TVTILEv1) have no Valhalla binary graph; verify L2 centroids.
            for l2_id in summary.owned_l2_tile_ids:
                ct = CanonicalTile(level=2, tile_id=l2_id)
                lat, lon = ct.center
                checked += 1
                territory = index.find_territory(lat, lon)
                if territory is not None:
                    violation_count += 1
                    if len(violations) < max_samples:
                        violations.append(
                            {
                                "pack_id": pack_id,
                                "artifact": "routing.tar",
                                "territory": territory,
                                "tile": ct.rel_path,
                                "coord_redacted": _redact_coord(lat, lon),
                            }
                        )
            return checked, violation_count, violations, "l2_tile_centroids"

        # INVARIANT (D-03): real binary Valhalla .gph tiles MUST be inspected at edge-coordinate
        # resolution via pyvalhalla — never silently fall back to l2_tile_centroids.
        try:
            import valhalla  # type: ignore[import-not-found]
            from valhalla.baldr import GraphId  # type: ignore[import-not-found]
            from valhalla.baldr.utils import GraphUtils  # type: ignore[import-not-found]

            has_valhalla = True
        except ModuleNotFoundError:
            has_valhalla = False

        if has_valhalla:
            cfg = valhalla.get_config(tile_extract="", tile_dir=tiles_dir)
            graph = GraphUtils(cfg)
            for ct in tiles:
                count = graph.get_graph_tile_header(
                    GraphId(ct.tile_id, ct.level, 0)
                ).directededgecount
                for i in range(count):
                    shape = graph.get_edge_shape(GraphId(ct.tile_id, ct.level, i))
                    for lon, lat in shape:
                        checked += 1
                        territory = index.find_territory(lat, lon)
                        if territory is not None:
                            violation_count += 1
                            if len(violations) < max_samples:
                                violations.append(
                                    {
                                        "pack_id": pack_id,
                                        "artifact": "routing.tar",
                                        "territory": territory,
                                        "tile": ct.rel_path,
                                        "coord_redacted": _redact_coord(lat, lon),
                                    }
                                )
            return checked, violation_count, violations, "valhalla_edge_coords"

    # Optional uv subprocess helper when pyvalhalla is absent in the current interpreter.
    uv = (
        shutil.which("uv")
        if allow_uv_valhalla_helper and not os.environ.get("TRAVERSE_NO_UV_FALLBACK")
        else None
    )
    if uv:
        pipeline_root = Path(__file__).resolve().parents[1]
        req_file = pipeline_root / "requirements-moscow-live.txt"
        helper_code = (
            "import json, sys\n"
            "from pathlib import Path\n"
            "sys.path.insert(0, sys.argv[1])\n"
            "from region_pack_builder.pre2014_borders import ForbiddenTerritoryIndex, _check_routing_tar_borders\n"
            "idx = ForbiddenTerritoryIndex(Path(sys.argv[3]))\n"
            "checked, vcount, viols, mode = _check_routing_tar_borders(\n"
            "    Path(sys.argv[2]), idx, sys.argv[4], max_samples=int(sys.argv[5]), allow_uv_valhalla_helper=False\n"
            ")\n"
            "print(json.dumps({'checked': checked, 'violation_count': vcount, 'violations': viols, 'mode': mode}))\n"
        )
        proc = subprocess.run(
            [
                uv,
                "run",
                "--no-project",
                "--python",
                "3.12",
                "--with-requirements",
                str(req_file),
                "python",
                "-c",
                helper_code,
                str(pipeline_root),
                str(routing_tar_path),
                str(index.path),
                pack_id,
                str(max_samples),
            ],
            capture_output=True,
            text=True,
            check=False,
        )
        if proc.returncode == 0 and proc.stdout.strip():
            data = json.loads(proc.stdout.strip().splitlines()[-1])
            return (
                int(data["checked"]),
                int(data["violation_count"]),
                list(data["violations"]),
                str(data["mode"]),
            )

    raise Pre2014BorderError(
        f"Real Valhalla .gph tiles in {routing_tar_path} require pyvalhalla==3.9.3 to inspect directed edge "
        "coordinates (fail-closed: refusing l2_tile_centroids fallback on non-synthetic tiles). "
        "Run via `uv run --no-project --python 3.12 --with-requirements "
        "pipelines/region-pack-builder/requirements-moscow-live.txt`."
    )


def _check_roads_pbf_borders(
    roads_pbf_path: Path,
    index: ForbiddenTerritoryIndex,
    pack_id: str,
    *,
    max_samples: int = 10,
) -> tuple[int, int, list[dict[str, Any]]]:
    try:
        import osmium  # type: ignore[import-not-found]
    except ModuleNotFoundError as exc:
        raise Pre2014BorderError(
            f"osmium package is required to inspect --roads-pbf ({roads_pbf_path})"
        ) from exc

    checked = 0
    violation_count = 0
    violations: list[dict[str, Any]] = []
    for obj in osmium.FileProcessor(roads_pbf_path).with_locations():
        if obj.is_way() and "highway" in obj.tags:
            for node in obj.nodes:
                if not node.location.valid():
                    continue
                checked += 1
                territory = index.find_territory(node.lat, node.lon)
                if territory is not None:
                    violation_count += 1
                    if len(violations) < max_samples:
                        violations.append(
                            {
                                "pack_id": pack_id,
                                "artifact": roads_pbf_path.name,
                                "territory": territory,
                                "coord_redacted": _redact_coord(node.lat, node.lon),
                            }
                        )
    return checked, violation_count, violations


def _check_basemap_places_borders(
    basemap_path: Path,
    index: ForbiddenTerritoryIndex,
    pack_id: str,
    *,
    max_samples: int = 10,
) -> tuple[int, int, int, list[dict[str, Any]]]:
    reader = PMTilesV3Reader(basemap_path)
    tiles_scanned = 0
    places_checked = 0
    violation_count = 0
    violations: list[dict[str, Any]] = []
    seen_payload_spans: set[tuple[int, int, int, int, int]] = set()

    for base_tile_id, offset, length, run_length in _iter_pmtiles_tile_entries(reader):
        for delta in range(run_length):
            tid = base_tile_id + delta
            z, x, y = tileid_to_zxy(tid)
            w, s, e, n = _tile_bounds_lon_lat(z, x, y)
            # INVARIANT (D-08): pad by 35% (>= 0.05 deg) so OpenMapTiles 25% place tile buffers are never skipped.
            pad_x = max(0.05, (e - w) * 0.35)
            pad_y = max(0.05, (n - s) * 0.35)
            if not index.intersects_bbox(w - pad_x, s - pad_y, e + pad_x, n + pad_y):
                continue

            span_key = (z, x, y, offset, length)
            if span_key in seen_payload_spans:
                continue
            seen_payload_spans.add(span_key)
            tiles_scanned += 1

            start = reader.tile_data_offset + offset
            end = start + length
            if end > reader.tile_data_offset + reader.tile_data_length:
                raise Pre2014BorderError(f"PMTiles tile {z}/{x}/{y} out of bounds")
            raw_tile = _decompress_internal(reader._data[start:end], reader.tile_compression)
            # Synthetic placeholder tiles (32-byte sha256 digest in write_synthetic_pmtiles_v3)
            # are not protobuf MVT payloads; only decode real MVT tiles.
            if not raw_tile or not raw_tile.startswith(b"\x1a"):
                continue

            for lat, lon in extract_mvt_place_points(raw_tile, z, x, y):
                places_checked += 1
                territory = index.find_territory(lat, lon)
                if territory is not None:
                    violation_count += 1
                    if len(violations) < max_samples:
                        violations.append(
                            {
                                "pack_id": pack_id,
                                "artifact": "basemap.pmtiles",
                                "territory": territory,
                                "tile": f"{z}/{x}/{y}",
                                "coord_redacted": _redact_coord(lat, lon),
                            }
                        )
    return tiles_scanned, places_checked, violation_count, violations


def verify_pack_pre2014_borders(
    pack_dir: Path,
    *,
    forbidden_geojson: Path = DEFAULT_FORBIDDEN_GEOJSON_PATH,
    roads_pbf: Path | None = None,
    cell_to_latlng: Callable[[int], tuple[float, float]] | None = None,
    allow_uv_h3_helper: bool = True,
    allow_uv_valhalla_helper: bool = True,
    max_violation_samples: int = 20,
) -> dict[str, Any]:
    """Run the 3-artifact post-build pre-2014 border gate on a single Region Pack directory."""
    if not pack_dir.is_dir():
        raise Pre2014BorderError(f"Pack directory does not exist: {pack_dir}")
    manifest_path = pack_dir / "manifest.json"
    if not manifest_path.is_file():
        raise Pre2014BorderError(f"Missing manifest.json in {pack_dir}")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    pack_id = str(manifest.get("pack_id") or pack_dir.name)

    index = ForbiddenTerritoryIndex(forbidden_geojson)
    artifacts = manifest.get("artifacts") or {}
    hex_path = pack_dir / str((artifacts.get("hex_index_bin_zst") or {}).get("filename", "hex_index.bin.zst"))
    routing_path = pack_dir / str((artifacts.get("routing_tar") or {}).get("filename", "routing.tar"))
    basemap_path = pack_dir / str((artifacts.get("basemap_pmtiles") or {}).get("filename", "basemap.pmtiles"))

    all_violations: list[dict[str, Any]] = []

    # 1. H3 Res-10 hex_index.bin.zst check
    cells = _read_hex_cells(hex_path)
    hex_coords = _decode_h3_cells_batch(
        cells,
        cell_to_latlng=cell_to_latlng,
        allow_uv_h3_helper=allow_uv_h3_helper,
    )
    hex_violation_count = 0
    for lat, lon in hex_coords:
        territory = index.find_territory(lat, lon)
        if territory is not None:
            hex_violation_count += 1
            if len(all_violations) < max_violation_samples:
                all_violations.append(
                    {
                        "pack_id": pack_id,
                        "artifact": "hex_index.bin.zst",
                        "territory": territory,
                        "coord_redacted": _redact_coord(lat, lon),
                    }
                )

    # 2. routing.tar (plus optional intermediate roads.osm.pbf) check
    routing_checked, routing_violation_count, routing_violations, routing_mode = _check_routing_tar_borders(
        routing_path,
        index,
        pack_id,
        max_samples=max_violation_samples,
        allow_uv_valhalla_helper=allow_uv_valhalla_helper,
    )
    all_violations.extend(routing_violations[: max(0, max_violation_samples - len(all_violations))])

    roads_checked = 0
    roads_violation_count = 0
    if roads_pbf is not None:
        roads_checked, roads_violation_count, roads_violations = _check_roads_pbf_borders(
            roads_pbf, index, pack_id, max_samples=max_violation_samples
        )
        all_violations.extend(roads_violations[: max(0, max_violation_samples - len(all_violations))])

    # 3. basemap.pmtiles `place` labels check
    tiles_scanned, places_checked, place_violation_count, place_violations = _check_basemap_places_borders(
        basemap_path, index, pack_id, max_samples=max_violation_samples
    )
    all_violations.extend(place_violations[: max(0, max_violation_samples - len(all_violations))])

    total_violations = (
        hex_violation_count
        + routing_violation_count
        + roads_violation_count
        + place_violation_count
    )
    return {
        "status": "PASS" if total_violations == 0 else "FAIL",
        "pack_id": pack_id,
        "pack_dir": str(pack_dir),
        "hex_checked": len(cells),
        "hex_violations": hex_violation_count,
        "routing_mode": routing_mode,
        "routing_checked": routing_checked,
        "routing_violations": routing_violation_count,
        "roads_pbf_checked": roads_checked,
        "roads_pbf_violations": roads_violation_count,
        "basemap_tiles_scanned": tiles_scanned,
        "basemap_places_checked": places_checked,
        "basemap_place_violations": place_violation_count,
        "total_violations": total_violations,
        "violations": all_violations,
    }
