from __future__ import annotations

import hashlib
import json
import shutil
import tempfile
from pathlib import Path
from typing import Any, Callable, Sequence

from region_pack_builder.areas_index import (
    AREAS_INDEX_FILENAME,
    AreaRecord,
    AreasIndexSummary,
    filter_area_records_by_subject,
    load_area_records_from_json,
    pack_areas_index,
)
from region_pack_builder.basemap import (
    extract_basemap_pmtiles,
    validate_pmtiles_v3,
    write_synthetic_pmtiles_v3,
)
from region_pack_builder.bicycle_index import LUA_SHA, pack_index
from region_pack_builder.codec import compress_file
from region_pack_builder.epoch import (
    BBox,
    DEFAULT_GRAPH_LUA_PATH,
    EpochConfig,
    compute_graph_epoch_id,
    generate_valhalla_config,
    parse_hex_denominator_version,
)
from region_pack_builder.hex_index import (
    HexRecord,
    filter_hex_records_by_subject,
    load_hex_records_from_json,
    make_synthetic_h3_res10_index,
    pack_hex_index,
)
from region_pack_builder.manifest import build_manifest_dict, write_manifest_json
from region_pack_builder.routing_tar import (
    CanonicalTile,
    build_routing_tar,
    select_tiles_for_bbox,
    tile_for_lat_lon,
)


def compute_pack_content_version(
    *,
    graph_digest: str,
    basemap_sha256: str,
    hex_input_sha256: str,
    osm_snapshot_sha256: str,
    graph_lua_sha256: str,
    hex_denominator_version: int | str,
    areas_input_sha256: str | None = None,
) -> str:
    # INVARIANT (PR #418 / immutable CDN): any change to normalized hex_denominator_version or
    # optional areas_index input must deterministically bump content_version / pack_version.
    normalized_denom = parse_hex_denominator_version(hex_denominator_version)
    payload = {
        "graph_digest": graph_digest,
        "basemap_sha256": basemap_sha256,
        "hex_input_sha256": hex_input_sha256,
        "osm_snapshot_sha256": osm_snapshot_sha256,
        "graph_lua_sha256": graph_lua_sha256,
        "hex_denominator_version": normalized_denom,
        "areas_input_sha256": areas_input_sha256 or "",
    }
    encoded = json.dumps(payload, sort_keys=True, separators=(",", ":"), ensure_ascii=True).encode("utf-8")
    return hashlib.sha256(encoded).hexdigest()[:12]


def build_region_pack(
    *,
    pack_id: str,
    pack_version: str,
    bbox: BBox,
    output_dir: Path,
    epoch_config: EpochConfig,
    tiles_dir: Path,
    graph_lua_path: Path = DEFAULT_GRAPH_LUA_PATH,
    owned_l2_tile_ids: Sequence[int] | None = None,
    basemap_pmtiles_path: Path | None = None,
    source_planet_pmtiles: Path | None = None,
    hex_records: Sequence[HexRecord] | None = None,
    hex_input_json: Path | None = None,
    area_records: Sequence[AreaRecord] | None = None,
    areas_input_json: Path | None = None,
    min_zoom: int = 7,
    max_zoom: int = 14,
    synthetic_basemap: bool = False,
    compression_level: int = 15,
    codec_prefer: str = "auto",
    valhalla_config_out: Path | None = None,
    bicycle_source_pbf: Path | None = None,
    require_covering_ancestors: bool = False,
    subject_clipper: Any | None = None,
    cell_to_latlng: Callable[[int], tuple[float, float]] | None = None,
) -> dict[str, Any]:
    graph_epoch_id, epoch_fp, graph_lua_sha = compute_graph_epoch_id(epoch_config, graph_lua_path)
    output_dir.mkdir(parents=True, exist_ok=True)

    routing_tar_path = output_dir / "routing.tar"
    selected_tiles = select_tiles_for_bbox(
        tiles_dir,
        bbox,
        owned_l2_tile_ids=owned_l2_tile_ids,
        require_covering_ancestors=require_covering_ancestors,
    )
    routing_summary = build_routing_tar(
        tiles_dir,
        routing_tar_path,
        tiles=selected_tiles,
        require_covering_ancestors=require_covering_ancestors,
    )

    routing_zst_path = output_dir / "routing.tar.zst"
    zst_bytes, zst_sha, zst_codec = compress_file(
        routing_tar_path,
        routing_zst_path,
        level=compression_level,
        prefer=codec_prefer,
    )
    routing_zst_meta = {
        "filename": routing_zst_path.name,
        "bytes": zst_bytes,
        "sha256": zst_sha,
        "uncompressed_bytes": routing_summary.tar_bytes,
        "uncompressed_sha256": routing_summary.tar_sha256,
        "compression_codec": zst_codec,
    }

    basemap_out_path = output_dir / "basemap.pmtiles"
    if synthetic_basemap:
        basemap_info = write_synthetic_pmtiles_v3(
            basemap_out_path,
            bbox,
            pack_id=pack_id,
            min_zoom=min_zoom,
            max_zoom=max_zoom,
        )
    elif basemap_pmtiles_path is not None:
        if basemap_pmtiles_path.resolve() != basemap_out_path.resolve():
            shutil.copyfile(basemap_pmtiles_path, basemap_out_path)
        basemap_info = validate_pmtiles_v3(basemap_out_path, expected_bbox=bbox)
    elif source_planet_pmtiles is not None:
        extract_res = extract_basemap_pmtiles(
            source_planet_pmtiles,
            basemap_out_path,
            bbox,
            max_zoom=max_zoom,
            dry_run=False,
        )
        basemap_info = extract_res["info"]
    else:
        raise ValueError("Provide basemap_pmtiles_path, source_planet_pmtiles, or synthetic_basemap=True")

    if hex_records is None:
        if hex_input_json is None:
            raise ValueError("Provide hex_records or hex_input_json")
        records = load_hex_records_from_json(hex_input_json)
    else:
        records = list(hex_records)

    if subject_clipper is not None:
        records = filter_hex_records_by_subject(
            records,
            subject_clipper,
            cell_to_latlng=cell_to_latlng,
        )

    hex_out_path = output_dir / "hex_index.bin.zst"
    hex_summary = pack_hex_index(
        records,
        hex_out_path,
        compression_level=compression_level,
        codec_prefer=codec_prefer,
    )

    areas_summary: AreasIndexSummary | None = None
    if area_records is not None and areas_input_json is not None:
        raise ValueError("Provide either area_records or areas_input_json, not both")
    if area_records is not None or areas_input_json is not None:
        resolved_areas = list(area_records) if area_records is not None else load_area_records_from_json(areas_input_json)  # type: ignore[arg-type]
        if subject_clipper is not None:
            resolved_areas = filter_area_records_by_subject(
                resolved_areas,
                subject_clipper,
                cell_to_latlng=cell_to_latlng,
            )
        areas_summary = pack_areas_index(
            resolved_areas,
            output_dir / AREAS_INDEX_FILENAME,
            pack_id=pack_id,
            hex_denominator_version=epoch_config.hex_denominator_version,
            tvhx_uncompressed_sha256=hex_summary.uncompressed_sha256,
            eligible_hex_ids={rec.h3_index for rec in records},
            compression_level=compression_level,
            codec_prefer=codec_prefer,
        )

    tvba_sha = None
    if bicycle_source_pbf is not None:
        if graph_lua_sha != LUA_SHA or epoch_config.valhalla_version != "3.9.3":
            raise ValueError("Unsupported bicycle graph version or rules")
        body = pack_index(bicycle_source_pbf, epoch_config.osm_snapshot_sha256, routing_summary)
        tvba_sha = hashlib.sha256(body).hexdigest()
        with tempfile.TemporaryDirectory(dir=output_dir) as tmp:
            staged = Path(tmp) / "routing.tar.tvba"
            staged.write_bytes(body)
            staged.replace(output_dir / staged.name)

    manifest = build_manifest_dict(
        pack_id=pack_id,
        pack_version=pack_version,
        epoch_config=epoch_config,
        graph_epoch_id=graph_epoch_id,
        epoch_fingerprint_sha256=epoch_fp,
        graph_lua_sha256=graph_lua_sha,
        bbox=bbox,
        routing_summary=routing_summary,
        basemap_info=basemap_info,
        hex_summary=hex_summary,
        areas_summary=areas_summary,
        routing_zst_meta=routing_zst_meta,
        routing_tvba_sha256=tvba_sha,
    )
    manifest_path = write_manifest_json(manifest, output_dir / "manifest.json")

    if valhalla_config_out is not None:
        vcfg = generate_valhalla_config(
            tile_dir=str(tiles_dir.resolve()),
            tile_extract=str(routing_tar_path.resolve()),
            graph_lua_path=graph_lua_path,
        )
        valhalla_config_out.parent.mkdir(parents=True, exist_ok=True)
        valhalla_config_out.write_text(json.dumps(vcfg, indent=2, sort_keys=True) + "\n", encoding="utf-8")

    result: dict[str, Any] = {
        "status": "OK",
        "pack_id": pack_id,
        "graph_epoch_id": graph_epoch_id,
        "output_dir": str(output_dir),
        "manifest_path": str(manifest_path),
        "routing_tar_bytes": routing_summary.tar_bytes,
        "routing_tar_zst_bytes": zst_bytes,
        "tile_count": routing_summary.tile_count,
        "hex_count": hex_summary.hex_count,
    }
    if areas_summary is not None:
        result["area_count"] = areas_summary.area_count
    return result


def _enumerate_l2_tiles_in_bbox(bbox: BBox) -> list[CanonicalTile]:
    eps = min(1e-6, (bbox.max_lat - bbox.min_lat) * 0.25, (bbox.max_lon - bbox.min_lon) * 0.25)
    sw = tile_for_lat_lon(bbox.min_lat + eps, bbox.min_lon + eps, 2)
    ne = tile_for_lat_lon(bbox.max_lat - eps, bbox.max_lon - eps, 2)
    ncols = 1440
    min_row, min_col = divmod(sw.tile_id, ncols)
    max_row, max_col = divmod(ne.tile_id, ncols)
    tiles: list[CanonicalTile] = []
    for r in range(min_row, max_row + 1):
        for c in range(min_col, max_col + 1):
            ct = CanonicalTile(level=2, tile_id=r * ncols + c)
            c_lat, c_lon = ct.center
            lat_ok = (bbox.min_lat <= c_lat < bbox.max_lat) or (bbox.max_lat == 90.0 and c_lat == 90.0)
            lon_ok = (bbox.min_lon <= c_lon < bbox.max_lon) or (bbox.max_lon == 180.0 and c_lon == 180.0)
            if lat_ok and lon_ok:
                tiles.append(ct)
    return sorted(tiles)


def _deterministic_tile_payload(epoch_fingerprint_sha256: str, ct: CanonicalTile) -> bytes:
    seed = f"TVGPH:{epoch_fingerprint_sha256}:{ct.rel_path}".encode("ascii")
    block = hashlib.sha256(seed).digest()
    return b"TVTILEv1" + block * 16


def build_synthetic_region_pack(
    *,
    pack_id: str,
    pack_version: str,
    bbox: BBox,
    output_dir: Path,
    epoch_config: EpochConfig,
    graph_lua_path: Path = DEFAULT_GRAPH_LUA_PATH,
    seam_side: str = "full",
    mutate_shared_l1_byte: bool = False,
    compression_level: int = 15,
    codec_prefer: str = "auto",
) -> dict[str, Any]:
    _epoch_id, epoch_fp, _lua_sha = compute_graph_epoch_id(epoch_config, graph_lua_path)

    l2_tiles = _enumerate_l2_tiles_in_bbox(bbox)
    if not l2_tiles:
        raise ValueError(
            f"Synthetic bbox {bbox.as_csv()} contains no canonical Level 2 tile center; "
            f"align bbox to 0.25-deg grid"
        )

    all_tiles: set[CanonicalTile] = set(l2_tiles)
    for l2 in l2_tiles:
        all_tiles.add(l2.ancestor(1))
        all_tiles.add(l2.ancestor(0))

    with tempfile.TemporaryDirectory(prefix="rpb-synth-") as tmp:
        tiles_dir = Path(tmp) / "tiles"
        mutated_one_l1 = False
        for ct in sorted(all_tiles):
            payload = bytearray(_deterministic_tile_payload(epoch_fp, ct))
            if mutate_shared_l1_byte and ct.level == 1 and not mutated_one_l1:
                payload[-1] ^= 0x01
                mutated_one_l1 = True
            fp = tiles_dir / ct.rel_path
            fp.parent.mkdir(parents=True, exist_ok=True)
            fp.write_bytes(bytes(payload))

        base_cell = int(hashlib.sha256(f"{pack_id}:{seam_side}".encode("utf-8")).hexdigest()[:4], 16) % 120
        hex_records = [
            HexRecord(
                h3_index=make_synthetic_h3_res10_index(base_cell=base_cell, seq=i + 1),
                elevation_m=35 + (i * 7) % 120,
                surface_class=1 if i % 3 != 0 else 2,
                rideable_flags=3 if i % 2 == 0 else 1,
            )
            for i in range(16)
        ]

        return build_region_pack(
            pack_id=pack_id,
            pack_version=pack_version,
            bbox=bbox,
            output_dir=output_dir,
            epoch_config=epoch_config,
            tiles_dir=tiles_dir,
            graph_lua_path=graph_lua_path,
            hex_records=hex_records,
            synthetic_basemap=True,
            compression_level=compression_level,
            codec_prefer=codec_prefer,
        )
