"""Live Moscow inputs for the canonical Region Pack builder."""

import gzip
import hashlib
import json
import math
import os
import shutil
import struct
import subprocess
import tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.request import Request, urlopen

import h3
from mapbox_vector_tile.Mapbox import vector_tile_pb2
import osmium
import valhalla
from pmtiles.tile import Compression, TileType, zxy_to_tileid
from pmtiles.writer import write
from valhalla.baldr import GraphId
from valhalla.baldr.utils import GraphUtils

from region_pack_builder.epoch import DEFAULT_GRAPH_LUA_PATH, sha256_file
from region_pack_builder.routing_tar import CanonicalTile


def download(url, path):
    if not path.is_file():
        path.parent.mkdir(parents=True, exist_ok=True)
        request = Request(
            url,
            headers={
                "User-Agent": "TraVerse-MoscowPack/1 (github.com/iiiivaska/TraVerse)"
            },
        )
        with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as tmp:
            try:
                with urlopen(request, timeout=90) as response:
                    shutil.copyfileobj(response, tmp)
                tmp.close()
                try:
                    os.link(tmp.name, path)
                except FileExistsError:
                    pass
            finally:
                Path(tmp.name).unlink(missing_ok=True)
    return path


def xyz(lat, lon, zoom):
    scale = 2**zoom
    return (
        int((lon + 180) / 360 * scale),
        int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * scale),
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
    excluded = {
        "poi",
        "housenumber",
        "boundary",
        "aeroway",
        "aerodrome_label",
        "mountain_peak",
    }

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

    with write(out) as writer, ThreadPoolExecutor(max_workers=4) as pool:
        for tile_id, payload in pool.map(fetch, sorted(tiles)):
            writer.write_tile(tile_id, payload)
        header = dict(
            zip(
                ("min_lon_e7", "min_lat_e7", "max_lon_e7", "max_lat_e7"),
                [round(v * 1e7) for v in config["bbox"]],
            )
        )
        header.update(
            center_lon_e7=376177000,
            center_lat_e7=557517000,
            center_zoom=13,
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


def clip_roads(source, box, dest):
    west, south, east, north = box
    selected = set()
    extracted = dest.with_name("referenced.osm.pbf")
    with osmium.BackReferenceWriter(
        extracted, ref_src=source, remove_tags=False
    ) as writer:
        for obj in osmium.FileProcessor(source).with_locations():
            if obj.is_way() and "highway" in obj.tags:
                if any(
                    n.location.valid()
                    and west <= n.lon <= east
                    and south <= n.lat <= north
                    for n in obj.nodes
                ):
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


def graph_cells(cfg, tiles, bbox, dem):
    graph = GraphUtils(cfg)
    cells = set()
    west, south, east, north = bbox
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
                    if west <= lon <= east and south <= lat <= north:
                        cells.add(h3.latlng_to_cell(lat, lon, 10))
    grid = gzip.decompress(dem.read_bytes())
    side = math.isqrt(len(grid) // 2)
    if side not in (1201, 3601) or len(grid) != side * side * 2:
        raise ValueError("Invalid N55E037 SRTM grid")
    records = []
    for cell in sorted(cells):
        lat, lon = h3.cell_to_latlng(cell)
        if west < lon < east and south < lat < north:
            row, col = round((56 - lat) * (side - 1)), round((lon - 37) * (side - 1))
            (height,) = struct.unpack_from(">h", grid, 2 * (row * side + col))
            records.append({"h3_index": cell, "elevation_m": height})
    print(f"{edge_count} directed graph edges, {len(records)} rideable H3 cells")
    return records


def prepare(config, cache, work):
    source = download(config["osm_source"], cache / "Moscow.osm.pbf")
    with osmium.io.Reader(source) as reader:
        timestamp = reader.header().get("osmosis_replication_timestamp")
    cropped = work / "roads.osm.pbf"
    clip_roads(source, config["bbox"], cropped)
    cfg = build_graph(cropped, work)
    dem = download(config["dem_source"], cache / "N55E037.hgt.gz")
    records = graph_cells(cfg, work / "tiles", config["bbox"], dem)
    (work / "hex.json").write_text(json.dumps(records))
    basemap(config, cache, work / "basemap.pmtiles")
    return timestamp, sha256_file(source)
