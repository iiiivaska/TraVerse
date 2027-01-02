"""Live inputs for the canonical Region Pack builder (pre-2014 borders, .poly, Planetiler)."""

from __future__ import annotations

import errno
import gzip
import hashlib
import http.client
import json
import math
import os
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Callable, Sequence
from urllib.error import HTTPError, URLError
from urllib.parse import urljoin
from urllib.request import HTTPHandler, HTTPRedirectHandler, HTTPSHandler, Request, build_opener

import h3
from mapbox_vector_tile.Mapbox import vector_tile_pb2
import osmium
import valhalla
from pmtiles.tile import Compression, TileType, zxy_to_tileid
from pmtiles.writer import write
from valhalla.baldr import GraphId
from valhalla.baldr.utils import GraphUtils

from region_pack_builder.dem import (
    SrtmDemMosaic,
    SrtmTile,
    load_skadi_dem_mosaic,
    osm_source_cache_path,
)
from region_pack_builder.epoch import DEFAULT_GRAPH_LUA_PATH, sha256_file
from region_pack_builder.overview_basemap import PMTilesV3Reader, _decompress_internal
from region_pack_builder.pre2014_borders import (
    DEFAULT_FORBIDDEN_GEOJSON_PATH,
    EXCLUDED_BASEMAP_LAYERS,
    ForbiddenTerritoryIndex,
    PolyClipper,
    Pre2014BorderError,
    SubjectBoundaryClipper,
    SubjectBoundaryPartition,
    _iter_pmtiles_tile_entries,
    _shapely_geom_to_rings,
    _tile_bounds_lon_lat,
    _tile_pixel_to_lat_lon,
    config_requires_planetiler,
    resolve_osm_mirror_url,
    resolve_poly_clipper,
    resolve_subject_boundary_clipper,
    tileid_to_zxy,
    validate_download_redirect_url,
    validate_osm_source_url,
    validate_pack_config,
    validate_poly_url,
    validate_subject_iso_code,
)
from region_pack_builder.routing_tar import CanonicalTile

DEFAULT_PLANETILER_JAR = Path.home() / ".cache/traverse-pack-builder/bin/planetiler.jar"
PLANETILER_VERSION = "v0.12.0"
PLANETILER_MIN_JAVA_MAJOR = 25
PLANETILER_DOWNLOAD_URL = (
    f"https://github.com/onthegomap/planetiler/releases/download/{PLANETILER_VERSION}/planetiler.jar"
)
PLANETILER_SHA256 = "ac28bc89eeca0067519fcb98996a6b4ed662e1c0cd3afdb2952e7174c19f6352"
SUPPORTED_BASEMAP_SOURCES = ("openfreemap", "planetiler")
_JAVA_VERSION_RE = re.compile(r'version\s+"(\d+)(?:\.(\d+))?')


def _prefer_ipv4_enabled() -> bool:
    raw = os.environ.get("TRAVERSE_PREFER_IPV4", "1").strip().lower()
    return raw not in ("0", "false", "no", "off")


def _create_connection_ipv4_first(
    address: tuple[str, int],
    timeout: float | object | None = socket._GLOBAL_DEFAULT_TIMEOUT,
    source_address: tuple[str, int] | None = None,
    *,
    prefer_ipv4: bool | None = None,
) -> socket.socket:
    """Connect preferring AF_INET over AF_INET6 and surfacing every per-address error on failure."""
    host, port = address
    addrinfos = socket.getaddrinfo(host, port, 0, socket.SOCK_STREAM)
    if not addrinfos:
        raise OSError(f"getaddrinfo returned an empty list for {host}:{port}")

    use_ipv4_first = _prefer_ipv4_enabled() if prefer_ipv4 is None else prefer_ipv4
    if use_ipv4_first:
        ordered = [ai for ai in addrinfos if ai[0] == socket.AF_INET] + [
            ai for ai in addrinfos if ai[0] != socket.AF_INET
        ]
    else:
        ordered = list(addrinfos)

    errors: list[tuple[int, str, OSError]] = []
    for af, socktype, proto, _canonname, sa in ordered:
        sock = None
        try:
            sock = socket.socket(af, socktype, proto)
            if timeout is not socket._GLOBAL_DEFAULT_TIMEOUT:
                sock.settimeout(timeout)  # type: ignore[arg-type]
            if source_address:
                sock.bind(source_address)
            sock.connect(sa)
            return sock
        except OSError as exc:
            if sock is not None:
                try:
                    sock.close()
                except OSError:
                    pass
            errors.append((af, str(sa[0]), exc))

    # INVARIANT (GitHub Actions Azure IPv6): Python 3.12 socket.create_connection raises only
    # exceptions[0] (often IPv6 ENETUNREACH), hiding real IPv4 failures; surface every attempt.
    details: list[str] = []
    seen_details: set[str] = set()
    for af, ip, exc in errors:
        fam = "IPv4" if af == socket.AF_INET else ("IPv6" if af == socket.AF_INET6 else f"AF({af})")
        entry = f"{fam} {ip}: {exc}"
        if entry not in seen_details:
            seen_details.add(entry)
            details.append(entry)

    primary_exc = next((exc for af, _ip, exc in errors if af == socket.AF_INET), errors[0][2])
    summary = f"Failed to connect to {host}:{port} ({len(errors)} address(es) tried): {'; '.join(details)}"
    if primary_exc.errno is not None:
        raise OSError(primary_exc.errno, summary) from primary_exc
    raise OSError(summary) from primary_exc


class _IPv4PreferredHTTPConnection(http.client.HTTPConnection):
    def connect(self) -> None:
        self.sock = _create_connection_ipv4_first(
            (self.host, self.port),
            self.timeout,
            self.source_address,
        )
        try:
            self.sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        except OSError as exc:
            if exc.errno != errno.ENOPROTOOPT:
                raise
        if self._tunnel_host:
            self._tunnel()


class _IPv4PreferredHTTPSConnection(http.client.HTTPSConnection):
    def connect(self) -> None:
        sock = _create_connection_ipv4_first(
            (self.host, self.port),
            self.timeout,
            self.source_address,
        )
        try:
            sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        except OSError as exc:
            if exc.errno != errno.ENOPROTOOPT:
                sock.close()
                raise
        try:
            self.sock = sock
            if self._tunnel_host:
                self._tunnel()
                server_hostname = self._tunnel_host
            else:
                server_hostname = self.host
            self.sock = self._context.wrap_socket(
                self.sock,
                server_hostname=server_hostname,
            )
        except Exception:
            if self.sock is not None:
                try:
                    self.sock.close()
                except OSError:
                    pass
                self.sock = None
            raise


class _IPv4PreferredHTTPHandler(HTTPHandler):
    def http_open(self, req):  # type: ignore[override]
        return self.do_open(_IPv4PreferredHTTPConnection, req)


class _IPv4PreferredHTTPSHandler(HTTPSHandler):
    def https_open(self, req):  # type: ignore[override]
        return self.do_open(
            _IPv4PreferredHTTPSConnection,
            req,
            context=self._context,
        )


class _SafeRedirectHandler(HTTPRedirectHandler):
    # Geofabrik Russia extracts redirect at most 2 hops (301 subdir -> 307 dated snapshot).
    max_redirections = 2

    def __init__(self, url_validator: Callable[[str], str] | None = None) -> None:
        super().__init__()
        self._url_validator = url_validator

    def redirect_request(self, req, fp, code, msg, headers, newurl):  # type: ignore[override]
        resolved = urljoin(req.full_url, newurl)
        validate_download_redirect_url(
            req.full_url, resolved, url_validator=self._url_validator
        )
        return super().redirect_request(req, fp, code, msg, headers, resolved)


def download(
    url,
    path,
    *,
    retries=3,
    url_validator: Callable[[str], str] | None = None,
    fallback_urls: Sequence[str] = (),
    quiet: bool = False,
):
    if path.is_file():
        if not quiet:
            size_mib = path.stat().st_size / (1024 * 1024)
            print(f"[download] cache hit: {path} ({size_mib:.1f} MiB)", flush=True)
        return path

    candidates: list[str] = [url]
    for fb in fallback_urls:
        if fb and fb not in candidates:
            candidates.append(fb)

    if url_validator is not None:
        for candidate in candidates:
            url_validator(candidate)

    path.parent.mkdir(parents=True, exist_ok=True)
    opener = build_opener(
        _IPv4PreferredHTTPHandler(),
        _IPv4PreferredHTTPSHandler(),
        _SafeRedirectHandler(url_validator=url_validator),
    )
    last_exc: Exception | None = None
    for idx, candidate_url in enumerate(candidates):
        if idx > 0 and not quiet:
            print(
                f"[download] primary failed; falling back to mirror {candidate_url}",
                file=sys.stderr,
                flush=True,
            )
        for attempt in range(retries):
            # Fresh Request per attempt so HTTPRedirectHandler.redirect_dict resets between retries.
            request = Request(
                candidate_url,
                headers={
                    "User-Agent": "TraVerse-RegionPackBuilder/2 (github.com/iiiivaska/TraVerse)"
                },
            )
            if not quiet:
                print(
                    f"Downloading {candidate_url} -> {path} (attempt {attempt + 1}/{retries})...",
                    flush=True,
                )
            started = time.monotonic()
            with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as tmp:
                tmp_path = Path(tmp.name)
                try:
                    with opener.open(request, timeout=90) as response:
                        headers = getattr(response, "headers", None)
                        if headers is not None and hasattr(headers, "get_all"):
                            raw_lengths = headers.get_all("Content-Length") or []
                        elif headers is not None and headers.get("Content-Length") is not None:
                            raw_lengths = [headers.get("Content-Length")]
                        else:
                            raw_lengths = []
                        is_chunked = bool(getattr(response, "chunked", False))
                        shutil.copyfileobj(response, tmp)
                    tmp.close()
                    # INVARIANT (RFC 9112 §6.3 / Python http.client): HTTPResponse.read(amt) never auto-decompresses
                    # Content-Encoding and returns b"" without IncompleteRead on premature TCP EOF.
                    if raw_lengths and not is_chunked:
                        parsed_lengths: set[int] = set()
                        for raw_length in raw_lengths:
                            token = str(raw_length).strip()
                            if not (token.isascii() and token.isdigit()):
                                raise OSError(
                                    f"Invalid Content-Length {raw_length!r} from {candidate_url}"
                                )
                            parsed_lengths.add(int(token))
                        if len(parsed_lengths) != 1:
                            raise OSError(
                                f"Conflicting Content-Length headers {raw_lengths!r} from {candidate_url}"
                            )
                        expected_bytes = next(iter(parsed_lengths))
                        actual_bytes = tmp_path.stat().st_size
                        if actual_bytes != expected_bytes:
                            raise OSError(
                                f"Incomplete download from {candidate_url}: "
                                f"got {actual_bytes} bytes, expected {expected_bytes}"
                            )
                    try:
                        os.link(tmp.name, path)
                    except FileExistsError:
                        pass
                    if not quiet:
                        elapsed = time.monotonic() - started
                        size_mib = path.stat().st_size / (1024 * 1024)
                        print(
                            f"Downloaded {candidate_url} -> {path} ({size_mib:.1f} MiB in {elapsed:.1f}s)",
                            flush=True,
                        )
                    return path
                except Pre2014BorderError:
                    raise
                except HTTPError as exc:
                    last_exc = exc
                    if not quiet:
                        print(
                            f"[download] HTTP {exc.code} for {candidate_url} (attempt {attempt + 1}/{retries}): {exc}",
                            file=sys.stderr,
                            flush=True,
                        )
                    if (300 <= exc.code < 400) or (400 <= exc.code < 500 and exc.code != 429):
                        if idx + 1 < len(candidates):
                            break
                        raise
                except (URLError, TimeoutError, http.client.HTTPException, OSError) as exc:
                    last_exc = exc
                    if not quiet:
                        print(
                            f"[download] attempt {attempt + 1}/{retries} failed for {candidate_url}: {exc}",
                            file=sys.stderr,
                            flush=True,
                        )
                finally:
                    tmp_path.unlink(missing_ok=True)
            if attempt + 1 < retries:
                time.sleep(1.5 * (attempt + 1))
    assert last_exc is not None
    raise last_exc


def xyz(lat, lon, zoom):
    scale = 2**zoom
    return (
        int((lon + 180) / 360 * scale),
        int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * scale),
    )


def _parse_java_major_version(version_output: str) -> int | None:
    match = _JAVA_VERSION_RE.search(version_output)
    if not match:
        return None
    major = int(match.group(1))
    if major == 1 and match.group(2):
        return int(match.group(2))
    return major


def _is_working_java(java_path: Path, *, min_major: int = PLANETILER_MIN_JAVA_MAJOR) -> bool:
    if not java_path.is_file() or not os.access(java_path, os.X_OK):
        return False
    try:
        proc = subprocess.run(
            [str(java_path), "-version"],
            capture_output=True,
            text=True,
            timeout=10,
            check=False,
        )
    except OSError:
        return False
    if proc.returncode != 0:
        return False
    combined = f"{proc.stdout}\n{proc.stderr}"
    major = _parse_java_major_version(combined)
    return major is not None and major >= min_major


def discover_java_bin(explicit: str | Path | None = None) -> Path:
    """Locate a working Java 25+ binary (required by Planetiler v0.12.0)."""
    candidates: list[Path] = []
    if explicit:
        candidates.append(Path(explicit).expanduser())
    env_java = os.environ.get("TRAVERSE_JAVA_BIN")
    if env_java:
        candidates.append(Path(env_java).expanduser())

    home = Path.home()
    candidates.extend(
        [
            home / ".cache/traverse/tooling/jdk-25/Contents/Home/bin/java",
            home / ".cache/traverse/tooling/jdk-25/bin/java",
            Path("/opt/homebrew/opt/openjdk@25/bin/java"),
            Path("/opt/homebrew/opt/openjdk/bin/java"),
            Path("/usr/local/opt/openjdk@25/bin/java"),
            Path("/usr/local/opt/openjdk/bin/java"),
        ]
    )
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        candidates.append(Path(java_home).expanduser() / "bin/java")
    which_java = shutil.which("java")
    if which_java:
        candidates.append(Path(which_java))

    seen: set[Path] = set()
    for cand in candidates:
        resolved = cand.resolve() if cand.exists() else cand
        if resolved in seen:
            continue
        seen.add(resolved)
        if _is_working_java(cand):
            return cand

    raise RuntimeError(
        f"Java {PLANETILER_MIN_JAVA_MAJOR}+ runtime not found for --basemap-source planetiler "
        f"(Planetiler {PLANETILER_VERSION} requires Java {PLANETILER_MIN_JAVA_MAJOR}+). "
        "Install Temurin 25 (e.g. ~/.cache/traverse/tooling/jdk-25 or `brew install openjdk`), "
        "set JAVA_HOME, or pass --java-bin."
    )


def discover_planetiler_jar(
    cache: Path,
    explicit: str | Path | None = None,
) -> Path:
    if explicit:
        cand = Path(explicit).expanduser()
        if cand.is_file():
            return cand.resolve()
        raise FileNotFoundError(
            f"planetiler.jar not found at explicit path {cand}. "
            f"Download pinned {PLANETILER_VERSION} and verify SHA-256 via:\n"
            "  mkdir -p ~/.cache/traverse-pack-builder/bin && "
            f"curl -fSL -o ~/.cache/traverse-pack-builder/bin/planetiler.jar {PLANETILER_DOWNLOAD_URL} && "
            f"echo '{PLANETILER_SHA256}  '\"$HOME/.cache/traverse-pack-builder/bin/planetiler.jar\" | shasum -a 256 -c -"
        )
    candidates: list[Path] = []
    env_jar = os.environ.get("TRAVERSE_PLANETILER_JAR")
    if env_jar:
        candidates.append(Path(env_jar).expanduser())
    candidates.extend(
        [
            DEFAULT_PLANETILER_JAR,
            cache / "bin/planetiler.jar",
        ]
    )
    for cand in candidates:
        if cand.is_file():
            return cand.resolve()

    raise FileNotFoundError(
        f"planetiler.jar not found (checked {', '.join(str(c) for c in candidates)}). "
        f"Download pinned {PLANETILER_VERSION} and verify SHA-256 via:\n"
        "  mkdir -p ~/.cache/traverse-pack-builder/bin && "
        f"curl -fSL -o ~/.cache/traverse-pack-builder/bin/planetiler.jar {PLANETILER_DOWNLOAD_URL} && "
        f"echo '{PLANETILER_SHA256}  '\"$HOME/.cache/traverse-pack-builder/bin/planetiler.jar\" | shasum -a 256 -c -"
    )


def build_planetiler_command(
    *,
    java_bin: Path,
    planetiler_jar: Path,
    osm_pbf: Path,
    clip_poly: Path,
    raw_output: Path,
    download_dir: Path,
    max_heap: str | None = None,
) -> list[str]:
    heap = max_heap or os.environ.get("PLANETILER_JAVA_XMX", "6g")
    excluded_csv = ",".join(sorted(EXCLUDED_BASEMAP_LAYERS))
    return [
        str(java_bin),
        f"-Xmx{heap}",
        "-jar",
        str(planetiler_jar),
        f"--osm-path={osm_pbf}",
        f"--output={raw_output}",
        f"--polygon={clip_poly}",
        "--minzoom=0",
        "--maxzoom=14",
        "--download",
        f"--download-dir={download_dir}",
        "--force",
        "--nodemap-type=compact",
        "--storage=ram",
        f"--exclude-layers={excluded_csv}",
    ]


def _feature_hits_forbidden_territory(
    feature,
    z: int,
    x: int,
    y: int,
    extent: int,
    forbidden_index: ForbiddenTerritoryIndex,
) -> bool:
    geom = feature.geometry
    g_len = len(geom)
    idx = 0
    cx = 0
    cy = 0
    while idx < g_len:
        cmd_int = geom[idx]
        idx += 1
        cmd_id = cmd_int & 0x7
        cmd_count = cmd_int >> 3
        if cmd_id in (1, 2):
            for _ in range(cmd_count):
                if idx + 1 >= g_len:
                    return False
                raw_dx = geom[idx]
                raw_dy = geom[idx + 1]
                idx += 2
                cx += (raw_dx >> 1) ^ -(raw_dx & 1)
                cy += (raw_dy >> 1) ^ -(raw_dy & 1)
                lat, lon = _tile_pixel_to_lat_lon(z, x, y, cx, cy, extent)
                if forbidden_index.find_territory(lat, lon) is not None:
                    return True
        elif cmd_id == 7:
            continue
        else:
            break
    return False


def _compact_mvt_layer(layer, kept_features: Sequence) -> None:
    """Rebuild layer.features, layer.keys, and layer.values strictly from kept_features."""
    orig_keys = list(layer.keys)
    orig_values = []
    for val in layer.values:
        val_copy = type(val)()
        val_copy.CopyFrom(val)
        orig_values.append(val_copy)

    key_remap: dict[int, int] = {}
    val_remap: dict[int, int] = {}
    new_keys: list[str] = []
    new_values: list = []
    compacted_features: list = []

    for feat in kept_features:
        feat_copy = type(feat)()
        feat_copy.CopyFrom(feat)
        old_tags = list(feat_copy.tags)
        new_tags: list[int] = []
        for i in range(0, len(old_tags) - 1, 2):
            old_k = old_tags[i]
            old_v = old_tags[i + 1]
            if old_k >= len(orig_keys) or old_v >= len(orig_values):
                continue
            new_k = key_remap.get(old_k)
            if new_k is None:
                new_k = len(new_keys)
                key_remap[old_k] = new_k
                new_keys.append(orig_keys[old_k])
            new_v = val_remap.get(old_v)
            if new_v is None:
                new_v = len(new_values)
                val_remap[old_v] = new_v
                new_values.append(orig_values[old_v])
            new_tags.append(new_k)
            new_tags.append(new_v)
        del feat_copy.tags[:]
        feat_copy.tags.extend(new_tags)
        compacted_features.append(feat_copy)

    del layer.features[:]
    layer.features.extend(compacted_features)
    del layer.keys[:]
    layer.keys.extend(new_keys)
    del layer.values[:]
    layer.values.extend(new_values)


def strip_excluded_layers_pmtiles(
    raw_pmtiles: Path,
    out_pmtiles: Path,
    config: dict,
    *,
    excluded_layers: frozenset[str] = EXCLUDED_BASEMAP_LAYERS,
    forbidden_index: ForbiddenTerritoryIndex | None = None,
) -> Path:
    """Post-filter PMTiles v3: strip 6 excluded layers and any forbidden-territory place labels."""
    reader = PMTilesV3Reader(raw_pmtiles)
    raw_meta = reader.read_metadata()
    west, south, east, north = config["bbox"]

    active_forbidden = forbidden_index
    if (
        active_forbidden is None
        and str(config.get("pack_id", "")).startswith("ru-")
        and DEFAULT_FORBIDDEN_GEOJSON_PATH.is_file()
    ):
        active_forbidden = ForbiddenTerritoryIndex(DEFAULT_FORBIDDEN_GEOJSON_PATH)

    tiles_to_write: dict[int, bytes] = {}
    stripped_place_features = 0
    stripped_place_tiles = 0

    for base_tile_id, offset, length, run_length in _iter_pmtiles_tile_entries(reader):
        start = reader.tile_data_offset + offset
        end = start + length
        raw_payload = _decompress_internal(reader._data[start:end], reader.tile_compression)
        if not raw_payload or not raw_payload.startswith(b"\x1a"):
            stripped_payload = gzip.compress(raw_payload, mtime=0)
            for delta in range(run_length):
                tiles_to_write[base_tile_id + delta] = stripped_payload
            continue

        base_tile = vector_tile_pb2.tile.FromString(raw_payload)
        for layer in list(base_tile.layers):
            if layer.name in excluded_layers:
                base_tile.layers.remove(layer)
        if not base_tile.layers:
            continue

        has_place = any(layer.name == "place" for layer in base_tile.layers)
        if active_forbidden is None or not has_place:
            stripped_payload = gzip.compress(base_tile.SerializeToString(), mtime=0)
            for delta in range(run_length):
                tiles_to_write[base_tile_id + delta] = stripped_payload
            continue

        default_payload: bytes | None = None
        for delta in range(run_length):
            tid = base_tile_id + delta
            z, x, y = tileid_to_zxy(tid)
            tw, ts, te, tn = _tile_bounds_lon_lat(z, x, y)
            # INVARIANT (Pre-2014 borders): Planetiler emits low-zoom and buffered place labels
            # beyond --polygon; scrub forbidden-territory place features using a 50% tile margin.
            pad_x = max(0.1, (te - tw) * 0.50)
            pad_y = max(0.1, (tn - ts) * 0.50)
            if not active_forbidden.intersects_bbox(tw - pad_x, ts - pad_y, te + pad_x, tn + pad_y):
                if default_payload is None:
                    default_payload = gzip.compress(base_tile.SerializeToString(), mtime=0)
                tiles_to_write[tid] = default_payload
                continue

            tile_copy = vector_tile_pb2.tile()
            tile_copy.CopyFrom(base_tile)
            removed_here = 0
            for layer in list(tile_copy.layers):
                if layer.name != "place":
                    continue
                extent = layer.extent if layer.extent > 0 else 4096
                kept = [
                    feat
                    for feat in layer.features
                    if not _feature_hits_forbidden_territory(
                        feat, z, x, y, extent, active_forbidden
                    )
                ]
                if len(kept) != len(layer.features):
                    removed_here += len(layer.features) - len(kept)
                    if not kept:
                        tile_copy.layers.remove(layer)
                    else:
                        _compact_mvt_layer(layer, kept)

            if removed_here > 0:
                stripped_place_features += removed_here
                stripped_place_tiles += 1
                if tile_copy.layers:
                    tiles_to_write[tid] = gzip.compress(tile_copy.SerializeToString(), mtime=0)
            else:
                if default_payload is None:
                    default_payload = gzip.compress(base_tile.SerializeToString(), mtime=0)
                tiles_to_write[tid] = default_payload

    if stripped_place_features > 0:
        print(
            f"[planetiler] stripped {stripped_place_features} forbidden-territory place feature(s) "
            f"across {stripped_place_tiles} tile(s)",
            flush=True,
        )

    out_pmtiles.parent.mkdir(parents=True, exist_ok=True)
    with write(out_pmtiles) as writer:
        for tile_id in sorted(tiles_to_write):
            writer.write_tile(tile_id, tiles_to_write[tile_id])

        header = dict(
            zip(
                ("min_lon_e7", "min_lat_e7", "max_lon_e7", "max_lat_e7"),
                [round(v * 1e7) for v in config["bbox"]],
            )
        )
        center = config.get("center")
        if center is not None:
            center_lon, center_lat = center
        else:
            center_lon, center_lat = (west + east) * 0.5, (south + north) * 0.5
        requested_center_zoom = int(config.get("center_zoom", 13))
        clamped_center_zoom = max(
            reader.info.min_zoom, min(reader.info.max_zoom, requested_center_zoom)
        )
        header.update(
            center_lon_e7=round(center_lon * 1e7),
            center_lat_e7=round(center_lat * 1e7),
            center_zoom=clamped_center_zoom,
            tile_type=TileType.MVT,
            tile_compression=Compression.GZIP,
        )
        raw_layers = raw_meta.get("vector_layers") or []
        filtered_layers = [
            layer
            for layer in raw_layers
            if isinstance(layer, dict) and layer.get("id") not in excluded_layers
        ]
        writer.finalize(
            header,
            {
                "name": config["pack_id"],
                "attribution": "Planetiler © OpenMapTiles © OpenStreetMap contributors",
                "source": "planetiler",
                "vector_layers": filtered_layers,
            },
        )
    return out_pmtiles


def basemap_planetiler(
    config: dict,
    source_pbf: Path,
    clipper: PolyClipper,
    cache: Path,
    work: Path,
    out: Path,
    *,
    planetiler_jar: str | Path | None = None,
    java_bin: str | Path | None = None,
) -> Path:
    java = discover_java_bin(java_bin)
    jar = discover_planetiler_jar(cache, planetiler_jar)
    clip_poly = clipper.write_clip_poly(work / "clip.poly", name=config["pack_id"])
    raw_out = work / "planetiler-raw.pmtiles"
    download_dir = cache / "planetiler-data"
    download_dir.mkdir(parents=True, exist_ok=True)
    cmd = build_planetiler_command(
        java_bin=java,
        planetiler_jar=jar,
        osm_pbf=source_pbf,
        clip_poly=clip_poly,
        raw_output=raw_out,
        download_dir=download_dir,
    )
    subprocess.run(cmd, cwd=work, check=True)
    return strip_excluded_layers_pmtiles(
        raw_out,
        out,
        config,
        forbidden_index=clipper._forbidden_index,
    )


def basemap(config, cache, out):
    west, south, east, north = config["bbox"]
    tiles = []
    for z in range(15):
        left, top = xyz(north, west, z)
        right, bottom = xyz(south, east, z)
        for x in range(left, right + 1):
            for y in range(top, bottom + 1):
                tiles.append((zxy_to_tileid(z, x, y), f"{z}/{x}/{y}.pbf"))

    tilejson = json.loads(
        download(config["tilejson"], cache / "tilejson.json").read_bytes()
    )
    template = tilejson["tiles"][0]
    cache_key = hashlib.sha256(template.encode()).hexdigest()[:16]
    excluded = EXCLUDED_BASEMAP_LAYERS

    def fetch(item):
        tile_id, rel = item
        z, x, y = rel.removesuffix(".pbf").split("/")
        data = download(
            template.format(z=z, x=x, y=y), cache / cache_key / rel, quiet=True
        ).read_bytes()
        if data.startswith(b"\x1f\x8b"):
            data = gzip.decompress(data)
        if not data.startswith(b"\x1a"):
            raise ValueError(f"Expected an MVT layer at {rel}")
        tile = vector_tile_pb2.tile.FromString(data)
        for layer in list(tile.layers):
            if layer.name in excluded:
                tile.layers.remove(layer)
        return tile_id, gzip.compress(tile.SerializeToString(), mtime=0)

    with write(out) as writer, ThreadPoolExecutor(max_workers=8) as pool:
        for tile_id, payload in pool.map(fetch, sorted(tiles)):
            writer.write_tile(tile_id, payload)
        header = dict(
            zip(
                ("min_lon_e7", "min_lat_e7", "max_lon_e7", "max_lat_e7"),
                [round(v * 1e7) for v in config["bbox"]],
            )
        )
        center = config.get("center")
        if center is not None:
            center_lon, center_lat = center
        else:
            center_lon, center_lat = (west + east) * 0.5, (south + north) * 0.5
        requested_center_zoom = int(config.get("center_zoom", 13))
        clamped_center_zoom = max(0, min(14, requested_center_zoom))
        header.update(
            center_lon_e7=round(center_lon * 1e7),
            center_lat_e7=round(center_lat * 1e7),
            center_zoom=clamped_center_zoom,
            tile_type=TileType.MVT,
            tile_compression=Compression.GZIP,
        )
        writer.finalize(
            header,
            {
                "name": config["pack_id"],
                "attribution": "OpenFreeMap © OpenMapTiles © OpenStreetMap contributors",
                "source": template,
                "vector_layers": [
                    l for l in tilejson["vector_layers"] if l["id"] not in excluded
                ],
            },
        )


def clip_roads(source, box, dest, *, allow_sidepath_footways=False, clipper: PolyClipper | None = None):
    active_clipper = clipper if clipper is not None else PolyClipper(box)
    use_strict_all_nodes = active_clipper.has_polygon
    selected = set()
    extracted = dest.with_name("referenced.osm.pbf")
    with osmium.BackReferenceWriter(
        extracted, ref_src=source, remove_tags=False
    ) as writer:
        for obj in osmium.FileProcessor(source).with_locations():
            if obj.is_way() and "highway" in obj.tags:
                if use_strict_all_nodes:
                    # INVARIANT (Pre-2014 borders): require every valid node of a way to lie inside
                    # the pre-2014 polygon so zero cross-border road vertices leak into Valhalla.
                    valid_nodes = [n for n in obj.nodes if n.location.valid()]
                    keep = bool(valid_nodes) and all(
                        active_clipper.contains_lon_lat(n.lon, n.lat) for n in valid_nodes
                    )
                else:
                    keep = any(
                        n.location.valid()
                        and active_clipper.contains_lon_lat(n.lon, n.lat)
                        for n in obj.nodes
                    )
                if keep:
                    writer.add_way(obj)
                    selected.add(obj.id)
            elif obj.is_relation() and obj.tags.get("type") in ("restriction", "route"):
                if all(m.ref in selected for m in obj.members if m.type == "w") and any(
                    m.type == "w" for m in obj.members
                ):
                    writer.add_relation(obj)

    with osmium.SimpleWriter(dest) as writer:
        for obj in osmium.FileProcessor(extracted):
            # Valhalla 3.9.3 assigns one node type in unordered Lua tag order.
            if (
                obj.is_node()
                and obj.tags.get("amenity") == "parking"
                and obj.tags.get("barrier")
                in ("gate", "lift_gate", "swing_gate", "yes")
            ):
                tags = dict(obj.tags)
                del tags["amenity"]
                writer.add(obj.replace(tags=tags))
            # INVARIANT (Belarus OSM / ПДД РБ п. 148): carriageways carry bicycle=use_sidepath while
            # parallel sidewalks/crossings omit bicycle=yes; opt-in keeps the cycling graph connected
            # without reopening motorways, trunks, steps, or explicit bicycle=no/private ways.
            elif (
                allow_sidepath_footways
                and obj.is_way()
                and obj.tags.get("highway") in ("footway", "pedestrian")
                and "bicycle" not in obj.tags
                and obj.tags.get("access") not in ("no", "private")
                and obj.tags.get("foot") not in ("no", "private")
                and obj.tags.get("indoor") != "yes"
            ):
                tags = dict(obj.tags)
                tags["bicycle"] = "yes"
                writer.add(obj.replace(tags=tags))
            else:
                writer.add(obj)


def build_graph(pbf, work):
    tiles = work / "tiles"
    tiles.mkdir()
    cfg = valhalla.get_config(tile_extract="", tile_dir=tiles)
    cfg["mjolnir"].update(
        concurrency=1,
        include_bicycle=True,
        include_driving=False,
        include_pedestrian=False,
        include_driveways=False,
        shortcuts=False,
        graph_lua_name=str(DEFAULT_GRAPH_LUA_PATH),
    )
    cfg_path = work / "valhalla.json"
    cfg_path.write_text(json.dumps(cfg))
    subprocess.run(
        [valhalla.PYVALHALLA_DIR / "bin/valhalla_build_tiles", "-c", cfg_path, pbf],
        cwd=work,
        check=True,
    )
    return cfg


def extract_admin4_subject_polygons_from_pbf(pbf_path: Path) -> SubjectBoundaryPartition:
    """Extract all complete admin_level=4 ISO3166-2 subject polygons from an OSM PBF extract.

    Incomplete neighbor relations clipped at an extract edge (e.g. outer RU-MOS in BBBike
    Moscow.osm.pbf) are skipped cleanly; missing target subjects still fail closed in
    `SubjectBoundaryPartition.clipper_for()`.
    """
    from shapely import from_wkb

    wkb_factory = osmium.geom.WKBFactory()
    by_iso: dict[str, list] = {}
    for obj in osmium.FileProcessor(pbf_path).with_areas():
        if not obj.is_area():
            continue
        tags = obj.tags
        if tags.get("boundary") != "administrative" or tags.get("admin_level") != "4":
            continue
        raw_iso = tags.get("ISO3166-2")
        if not raw_iso:
            continue
        try:
            iso = validate_subject_iso_code(raw_iso)
            wkb_hex = wkb_factory.create_multipolygon(obj)
            geom = from_wkb(bytes.fromhex(wkb_hex))
        except (Pre2014BorderError, RuntimeError, ValueError, Exception):
            continue
        if geom.is_empty:
            continue
        if not geom.is_valid:
            geom = geom.buffer(0)
        rings = _shapely_geom_to_rings(geom)
        if rings:
            by_iso.setdefault(iso, []).extend(rings)
    if not by_iso:
        raise Pre2014BorderError(
            f"No admin_level=4 ISO3166-2 subject polygons found in OSM PBF: {pbf_path}"
        )
    return SubjectBoundaryPartition(by_iso)


def graph_cells(
    cfg,
    tiles,
    bbox,
    dem,
    *,
    clipper: PolyClipper | None = None,
    subject_clipper: SubjectBoundaryClipper | None = None,
):
    active_clipper = clipper if clipper is not None else PolyClipper(bbox)
    graph = GraphUtils(cfg)
    cells = set()
    edge_count = 0
    for path in sorted(tiles.rglob("*.gph")):
        tile = CanonicalTile.from_rel_path(path.relative_to(tiles).as_posix())
        count = graph.get_graph_tile_header(
            GraphId(tile.tile_id, tile.level, 0)
        ).directededgecount
        edge_count += count
        for i in range(count):
            shape = graph.get_edge_shape(GraphId(tile.tile_id, tile.level, i))
            for (x, y), (x2, y2) in zip(shape, shape[1:]):
                steps = max(
                    1, math.ceil(math.hypot((x2 - x) * 63000, (y2 - y) * 111200) / 15)
                )
                for k in range(steps + 1):
                    lon, lat = x + (x2 - x) * k / steps, y + (y2 - y) * k / steps
                    if active_clipper.contains_lon_lat(lon, lat):
                        cells.add(h3.latlng_to_cell(lat, lon, 10))
    mosaic = dem if isinstance(dem, SrtmDemMosaic) else SrtmDemMosaic([SrtmTile.from_file(Path(dem))])
    records = []
    for cell in sorted(cells):
        lat, lon = h3.cell_to_latlng(cell)
        if not active_clipper.contains_lon_lat(lon, lat, strict_bbox=True):
            continue
        # INVARIANT (ADR-002 §2.3 / ADR-0008 §3): each H3 Res 10 cell belongs to strictly one subject.
        if subject_clipper is not None and not subject_clipper.owns_lon_lat(lon, lat):
            continue
        height = mosaic.sample(lat, lon)
        records.append({"h3_index": cell, "elevation_m": height})
    print(f"{edge_count} directed graph edges, {len(records)} rideable H3 cells (DEM tiles: {', '.join(mosaic.tile_names)})")
    return records


def prepare(
    config,
    cache,
    work,
    *,
    basemap_source: str = "openfreemap",
    planetiler_jar: str | Path | None = None,
    java_bin: str | Path | None = None,
    config_base_dir: Path | None = None,
    subject_partition: SubjectBoundaryPartition | None = None,
    subject_boundaries_geojson: Path | None = None,
    subject_poly_dir: Path | None = None,
):
    if basemap_source not in SUPPORTED_BASEMAP_SOURCES:
        raise ValueError(
            f"Unsupported basemap_source {basemap_source!r}; expected one of {SUPPORTED_BASEMAP_SOURCES}"
        )
    validate_pack_config(config)
    pack_id = str(config.get("pack_id", ""))
    needs_planetiler, reason = config_requires_planetiler(config)
    if basemap_source == "openfreemap" and needs_planetiler:
        raise Pre2014BorderError(
            f"Pack {pack_id!r} requires --basemap-source planetiler ({reason}); "
            "openfreemap bbox-only extraction is forbidden on .poly-clipped or border-adjacent packs"
        )
    mirror_base_url = os.environ.get("TRAVERSE_OSM_MIRROR_BASE_URL", "").strip() or None
    osm_mirror_url = resolve_osm_mirror_url(
        config["osm_source"], mirror_base_url, pack_id=pack_id, kind="osm"
    )
    source = download(
        config["osm_source"],
        osm_source_cache_path(config["osm_source"], cache),
        url_validator=lambda u: validate_osm_source_url(
            u, pack_id=pack_id, mirror_base_url=mirror_base_url
        ),
        fallback_urls=(osm_mirror_url,) if osm_mirror_url else (),
    )
    with osmium.io.Reader(source) as reader:
        timestamp = reader.header().get("osmosis_replication_timestamp")

    def _download_poly(target_url: str, dest: Path) -> Path:
        poly_mirror = resolve_osm_mirror_url(
            target_url, mirror_base_url, pack_id=pack_id, kind="poly"
        )
        return download(
            target_url,
            dest,
            url_validator=lambda target: validate_poly_url(
                target, pack_id=pack_id, mirror_base_url=mirror_base_url
            ),
            fallback_urls=(poly_mirror,) if poly_mirror else (),
        )

    clipper = resolve_poly_clipper(
        config,
        cache,
        _download_poly,
        config_base_dir=config_base_dir,
    )
    subject_clipper = resolve_subject_boundary_clipper(
        config,
        subject_partition=subject_partition,
        subject_boundaries_geojson=subject_boundaries_geojson,
        subject_poly_dir=subject_poly_dir,
        osm_source_pbf=source,
        admin4_extractor=extract_admin4_subject_polygons_from_pbf,
        config_base_dir=config_base_dir,
    )
    cropped = work / "roads.osm.pbf"
    clip_roads(
        source,
        config["bbox"],
        cropped,
        allow_sidepath_footways=bool(config.get("allow_sidepath_footways", False)),
        clipper=clipper,
    )
    cfg = build_graph(cropped, work)
    dem_mosaic = load_skadi_dem_mosaic(config, cache, download)
    records = graph_cells(
        cfg,
        work / "tiles",
        config["bbox"],
        dem_mosaic,
        clipper=clipper,
        subject_clipper=subject_clipper,
    )
    (work / "hex.json").write_text(json.dumps(records))
    if basemap_source == "planetiler":
        basemap_planetiler(
            config,
            source,
            clipper,
            cache,
            work,
            work / "basemap.pmtiles",
            planetiler_jar=planetiler_jar,
            java_bin=java_bin,
        )
    else:
        basemap(config, cache, work / "basemap.pmtiles")
    return timestamp, sha256_file(source)
