"""Live inputs for the canonical Region Pack builder (pre-2014 borders, .poly, Planetiler)."""

from __future__ import annotations

import gzip
import hashlib
import http.client
import json
import math
import os
import re
import shutil
import subprocess
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Callable
from urllib.error import HTTPError, URLError
from urllib.parse import urljoin
from urllib.request import HTTPRedirectHandler, Request, build_opener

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
    EXCLUDED_BASEMAP_LAYERS,
    PolyClipper,
    Pre2014BorderError,
    _iter_pmtiles_tile_entries,
    config_requires_planetiler,
    resolve_poly_clipper,
    validate_download_redirect_url,
    validate_osm_source_url,
    validate_pack_config,
    validate_poly_url,
)
from region_pack_builder.routing_tar import CanonicalTile

DEFAULT_PLANETILER_JAR = Path.home() / ".cache/traverse-pack-builder/bin/planetiler.jar"
PLANETILER_VERSION = "v0.12.0"
PLANETILER_DOWNLOAD_URL = (
    f"https://github.com/onthegomap/planetiler/releases/download/{PLANETILER_VERSION}/planetiler.jar"
)
PLANETILER_SHA256 = "ac28bc89eeca0067519fcb98996a6b4ed662e1c0cd3afdb2952e7174c19f6352"
SUPPORTED_BASEMAP_SOURCES = ("openfreemap", "planetiler")
_JAVA_VERSION_RE = re.compile(r'version\s+"(\d+)(?:\.(\d+))?')


class _SafeRedirectHandler(HTTPRedirectHandler):
    def __init__(self, url_validator: Callable[[str], str] | None = None) -> None:
        super().__init__()
        self._url_validator = url_validator

    def redirect_request(self, req, fp, code, msg, headers, newurl):  # type: ignore[override]
        resolved = urljoin(req.full_url, newurl)
        validate_download_redirect_url(
            req.full_url, resolved, url_validator=self._url_validator
        )
        return super().redirect_request(req, fp, code, msg, headers, resolved)


def download(url, path, *, retries=3, url_validator: Callable[[str], str] | None = None):
    if not path.is_file():
        if url_validator is not None:
            url_validator(url)
        path.parent.mkdir(parents=True, exist_ok=True)
        request = Request(
            url,
            headers={
                "User-Agent": "TraVerse-RegionPackBuilder/2 (github.com/iiiivaska/TraVerse)"
            },
        )
        opener = build_opener(_SafeRedirectHandler(url_validator=url_validator))
        last_exc = None
        for attempt in range(retries):
            with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as tmp:
                tmp_path = Path(tmp.name)
                try:
                    with opener.open(request, timeout=90) as response:
                        shutil.copyfileobj(response, tmp)
                    tmp.close()
                    try:
                        os.link(tmp.name, path)
                    except FileExistsError:
                        pass
                    return path
                except Pre2014BorderError:
                    raise
                except HTTPError as exc:
                    last_exc = exc
                    if 400 <= exc.code < 500 and exc.code != 429:
                        raise
                except (URLError, TimeoutError, http.client.HTTPException, OSError) as exc:
                    last_exc = exc
                finally:
                    tmp_path.unlink(missing_ok=True)
            if attempt + 1 < retries:
                time.sleep(1.5 * (attempt + 1))
        assert last_exc is not None
        raise last_exc
    return path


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


def _is_working_java(java_path: Path, *, min_major: int = 21) -> bool:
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
    """Locate a working Java 21+ binary, checking TraVerse cache and Homebrew before PATH."""
    candidates: list[Path] = []
    if explicit:
        candidates.append(Path(explicit).expanduser())
    env_java = os.environ.get("TRAVERSE_JAVA_BIN")
    if env_java:
        candidates.append(Path(env_java).expanduser())

    home = Path.home()
    candidates.extend(
        [
            home / ".cache/traverse/tooling/jdk-21/Contents/Home/bin/java",
            home / ".cache/traverse/tooling/jdk-21/bin/java",
            Path("/opt/homebrew/opt/openjdk@21/bin/java"),
            Path("/usr/local/opt/openjdk@21/bin/java"),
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
        "Java 21 runtime not found for --basemap-source planetiler. "
        "Install with `brew install openjdk@21`, set JAVA_HOME, or pass --java-bin."
    )


def discover_planetiler_jar(
    cache: Path,
    explicit: str | Path | None = None,
) -> Path:
    candidates: list[Path] = []
    if explicit:
        candidates.append(Path(explicit).expanduser())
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
        "--nodemap-type=sparsearray",
        "--storage=ram",
        f"--exclude-layers={excluded_csv}",
    ]


def strip_excluded_layers_pmtiles(
    raw_pmtiles: Path,
    out_pmtiles: Path,
    config: dict,
    *,
    excluded_layers: frozenset[str] = EXCLUDED_BASEMAP_LAYERS,
) -> Path:
    """Post-filter PMTiles v3 to guarantee the 6 excluded layers are absent and metadata matches TraVerse."""
    reader = PMTilesV3Reader(raw_pmtiles)
    raw_meta = reader.read_metadata()
    west, south, east, north = config["bbox"]

    tiles_to_write: dict[int, bytes] = {}
    for base_tile_id, offset, length, run_length in _iter_pmtiles_tile_entries(reader):
        start = reader.tile_data_offset + offset
        end = start + length
        raw_payload = _decompress_internal(reader._data[start:end], reader.tile_compression)
        if not raw_payload or not raw_payload.startswith(b"\x1a"):
            stripped_payload = gzip.compress(raw_payload, mtime=0)
        else:
            tile = vector_tile_pb2.tile.FromString(raw_payload)
            for layer in list(tile.layers):
                if layer.name in excluded_layers:
                    tile.layers.remove(layer)
            stripped_payload = gzip.compress(tile.SerializeToString(), mtime=0)
        for delta in range(run_length):
            tiles_to_write[base_tile_id + delta] = stripped_payload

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
    return strip_excluded_layers_pmtiles(raw_out, out, config)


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
            template.format(z=z, x=x, y=y), cache / cache_key / rel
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


def graph_cells(cfg, tiles, bbox, dem, *, clipper: PolyClipper | None = None):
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
        if active_clipper.contains_lon_lat(lon, lat, strict_bbox=True):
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
    source = download(
        config["osm_source"],
        osm_source_cache_path(config["osm_source"], cache),
        url_validator=lambda u: validate_osm_source_url(u, pack_id=pack_id),
    )
    with osmium.io.Reader(source) as reader:
        timestamp = reader.header().get("osmosis_replication_timestamp")
    clipper = resolve_poly_clipper(
        config,
        cache,
        lambda u, p: download(u, p, url_validator=lambda target: validate_poly_url(target, pack_id=pack_id)),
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
    records = graph_cells(cfg, work / "tiles", config["bbox"], dem_mosaic, clipper=clipper)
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
