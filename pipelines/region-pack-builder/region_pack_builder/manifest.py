from __future__ import annotations

import hashlib
import json
import os
import re
from pathlib import Path
from typing import Any, Mapping, Sequence

from region_pack_builder.areas_index import (
    AREAS_INDEX_SCHEMA_VERSION,
    AreasIndexError,
    AreasIndexSummary,
    MAX_AREAS_INDEX_UNCOMPRESSED_BYTES,
    validate_areas_index,
)
from region_pack_builder.basemap import PMTilesError, PMTilesInfo, validate_pmtiles_v3
from region_pack_builder.bicycle_index import HEADER, LUA_SHA, MAX_BYTES, NODE, TURN, WAY
from region_pack_builder.codec import CodecError, decompress_bytes
from region_pack_builder.epoch import (
    BBox,
    EpochConfig,
    EpochConfigError,
    parse_hex_denominator_version,
    sha256_file,
    validate_hex_denominator_version_int,
)
from region_pack_builder.hex_index import (
    H3_TARGET_RESOLUTION,
    HexIndexError,
    HexIndexSummary,
    validate_hex_index,
    validate_hex_index_with_cells,
)
from region_pack_builder.routing_tar import RoutingTarError, RoutingTarSummary, validate_routing_tar

MANIFEST_SCHEMA_VERSION = 1
_SAFE_PACK_ID_RE = re.compile(r"^[a-z0-9][a-z0-9._-]{1,95}$")
_SAFE_FILENAME_RE = re.compile(r"^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$")
_HEX64_RE = re.compile(r"^[0-9a-f]{64}$")


class ManifestError(ValueError):
    pass


def _validate_filename(raw: Any, field_name: str) -> str:
    if not isinstance(raw, str) or not _SAFE_FILENAME_RE.match(raw) or ".." in raw:
        raise ManifestError(f"Unsafe or invalid artifact filename for '{field_name}': {raw!r}")
    return raw


def _validate_hex64(raw: Any, field_name: str) -> str:
    if not isinstance(raw, str) or not _HEX64_RE.match(raw):
        raise ManifestError(f"Invalid SHA-256 hex digest for '{field_name}': {raw!r}")
    return raw


def _validate_non_empty_str(raw: Any, field_name: str) -> str:
    if not isinstance(raw, str) or not raw.strip():
        raise ManifestError(f"Field '{field_name}' must be a non-empty string")
    return raw


def _validate_int(raw: Any, field_name: str, *, minimum: int = 0) -> int:
    if isinstance(raw, bool) or not isinstance(raw, int) or raw < minimum:
        raise ManifestError(f"Field '{field_name}' must be an integer >= {minimum}, got {raw!r}")
    return raw


def _tvba_artifact(summary: RoutingTarSummary, source: str, lua: str, version: str, expected: str) -> dict[str, Any]:
    path = summary.tar_path.with_name("routing.tar.tvba")
    if version != "3.9.3" or lua != LUA_SHA or summary.tar_path.name != "routing.tar":
        raise ManifestError("Unsupported routing_tvba graph")
    source = _validate_hex64(source, "routing_tvba.osm_snapshot_sha256")
    if source == "0" * 64 or path.is_symlink() or not path.is_file() or not 160 <= path.stat().st_size <= MAX_BYTES:
        raise ManifestError("Missing or invalid routing_tvba source or file")
    with path.open("rb") as stream:
        body = stream.read(MAX_BYTES + 1)
    actual = hashlib.sha256(body).hexdigest()
    if actual != _validate_hex64(expected, "routing_tvba.sha256"):
        raise ManifestError("routing_tvba digest mismatch")
    if not 160 <= len(body) <= MAX_BYTES:
        raise ManifestError("Invalid routing_tvba size")
    header = body[:160]
    magic, builder, rules, ways, nodes, turns, profiles = HEADER.unpack_from(header)
    size = 160 + ways * WAY.size + nodes * NODE.size + turns * TURN.size
    if ((magic, builder, rules, profiles) != (b"TVBA0001", 30903, 1, 0x1E) or not ways or not nodes
            or len(body) != size
            or header[32:].hex() != lua + source + summary.tar_sha256 + summary.tile_catalog_sha256):
        raise ManifestError("routing_tvba does not match the source, rules or routing graph")
    return {"filename": path.name, "bytes": size, "sha256": actual, "osm_snapshot_sha256": source}


def build_manifest_dict(
    *,
    pack_id: str,
    pack_version: str,
    epoch_config: EpochConfig,
    graph_epoch_id: str,
    epoch_fingerprint_sha256: str,
    graph_lua_sha256: str,
    bbox: BBox,
    routing_summary: RoutingTarSummary,
    basemap_info: PMTilesInfo,
    hex_summary: HexIndexSummary,
    areas_summary: AreasIndexSummary | None = None,
    routing_zst_meta: Mapping[str, Any] | None = None,
    routing_tvba_sha256: str | None = None,
    overview_zooms: tuple[int, int] = (0, 6),
) -> dict[str, Any]:
    if not _SAFE_PACK_ID_RE.match(pack_id):
        raise ManifestError(f"Invalid pack_id: {pack_id!r}")
    _validate_non_empty_str(pack_version, "pack_version")
    _validate_non_empty_str(graph_epoch_id, "graph_epoch_id")
    _validate_hex64(epoch_fingerprint_sha256, "epoch_fingerprint_sha256")
    _validate_hex64(graph_lua_sha256, "graph_lua_sha256")

    artifacts: dict[str, Any] = {
        "routing_tar": {
            "filename": routing_summary.tar_path.name,
            "bytes": routing_summary.tar_bytes,
            "sha256": routing_summary.tar_sha256,
        },
        "basemap_pmtiles": {
            "filename": basemap_info.path.name,
            "bytes": basemap_info.size_bytes,
            "sha256": basemap_info.sha256,
            "min_zoom": basemap_info.min_zoom,
            "max_zoom": basemap_info.max_zoom,
        },
        "hex_index_bin_zst": {
            "filename": hex_summary.path.name,
            "bytes": hex_summary.compressed_bytes,
            "sha256": hex_summary.compressed_sha256,
            "uncompressed_bytes": hex_summary.uncompressed_bytes,
            "uncompressed_sha256": hex_summary.uncompressed_sha256,
            "compression_codec": hex_summary.compression_codec,
            "format_version": hex_summary.format_version,
            "h3_resolution": hex_summary.h3_resolution,
            "hex_count": hex_summary.hex_count,
            "dem_min_elevation_m": hex_summary.dem_min_elevation_m,
            "dem_max_elevation_m": hex_summary.dem_max_elevation_m,
            "dem_mean_elevation_cm": hex_summary.dem_mean_elevation_cm,
            "payload_crc32": hex_summary.payload_crc32,
        },
    }
    if areas_summary is not None:
        if areas_summary.pack_id != pack_id:
            raise ManifestError(
                f"areas_index pack_id {areas_summary.pack_id!r} does not match manifest pack_id {pack_id!r}"
            )
        if areas_summary.hex_denominator_version != epoch_config.hex_denominator_version:
            raise ManifestError(
                f"areas_index hex_denominator_version {areas_summary.hex_denominator_version} "
                f"does not match epoch_config {epoch_config.hex_denominator_version}"
            )
        if areas_summary.tvhx_uncompressed_sha256 != hex_summary.uncompressed_sha256:
            raise ManifestError(
                "areas_index tvhx_uncompressed_sha256 does not match hex_index.bin.zst uncompressed_sha256"
            )
        artifacts["areas_index_json_zst"] = areas_summary.to_manifest_artifact_dict()
    if routing_tvba_sha256 is not None:
        artifacts["routing_tvba"] = _tvba_artifact(
            routing_summary, epoch_config.osm_snapshot_sha256, graph_lua_sha256,
            epoch_config.valhalla_version, routing_tvba_sha256,
        )
        artifacts["routing_tvba"]["epoch_fingerprint_sha256"] = epoch_fingerprint_sha256
    if routing_zst_meta is not None:
        artifacts["routing_tar_zst"] = dict(routing_zst_meta)

    return {
        "schema_version": MANIFEST_SCHEMA_VERSION,
        "pack_id": pack_id,
        "pack_version": pack_version,
        "graph_epoch_id": graph_epoch_id,
        "epoch_fingerprint_sha256": epoch_fingerprint_sha256,
        "osm_timestamp": epoch_config.osm_snapshot_timestamp,
        "valhalla_version": epoch_config.valhalla_version,
        "valhalla_graph_schema_version": epoch_config.valhalla_graph_schema_version,
        "graph_lua_sha256": graph_lua_sha256,
        "h3_library_version": epoch_config.h3_library_version,
        "hex_denominator_version": epoch_config.hex_denominator_version,
        "min_compatible_abi_version": epoch_config.min_compatible_abi_version,
        "bbox": bbox.as_dict(),
        "overview_basemap": {
            "min_zoom": overview_zooms[0],
            "max_zoom": overview_zooms[1],
        },
        "owned_l2_tile_ids": list(routing_summary.owned_l2_tile_ids),
        "ancestor_l0_l1_tile_ids": list(routing_summary.ancestor_l0_l1_tile_ids),
        "ancestor_sha256": dict(sorted(routing_summary.ancestor_sha256.items())),
        "tiles_by_level": dict(sorted(routing_summary.tiles_by_level.items())),
        "artifacts": artifacts,
    }


def write_manifest_json(manifest: Mapping[str, Any], out_path: Path) -> Path:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = out_path.with_suffix(out_path.suffix + ".tmp")
    text = json.dumps(manifest, sort_keys=True, indent=2, ensure_ascii=False) + "\n"
    with open(tmp_path, "wb") as f:
        f.write(text.encode("utf-8"))
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp_path, out_path)
    return out_path


def _load_manifest_json(manifest_path: Path) -> dict[str, Any]:
    if not manifest_path.is_file() or manifest_path.is_symlink():
        raise ManifestError(f"Missing manifest.json at {manifest_path}")
    try:
        data = json.loads(manifest_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise ManifestError(f"Corrupt manifest.json at {manifest_path}: {exc}") from exc
    if not isinstance(data, dict):
        raise ManifestError("manifest.json root must be a JSON object")
    return data


def validate_region_pack(pack_dir: Path, *, require_covering_ancestors: bool = False) -> dict[str, Any]:
    if not pack_dir.is_dir():
        raise ManifestError(f"Pack directory does not exist: {pack_dir}")

    manifest = _load_manifest_json(pack_dir / "manifest.json")

    schema_version = _validate_int(manifest.get("schema_version"), "schema_version", minimum=1)
    if schema_version != MANIFEST_SCHEMA_VERSION:
        raise ManifestError(f"Unsupported manifest schema_version: {schema_version}")

    pack_id = _validate_non_empty_str(manifest.get("pack_id"), "pack_id")
    if not _SAFE_PACK_ID_RE.match(pack_id):
        raise ManifestError(f"Invalid pack_id in manifest: {pack_id!r}")
    _validate_non_empty_str(manifest.get("pack_version"), "pack_version")
    graph_epoch_id = _validate_non_empty_str(manifest.get("graph_epoch_id"), "graph_epoch_id")
    epoch_fp = _validate_hex64(manifest.get("epoch_fingerprint_sha256"), "epoch_fingerprint_sha256")
    graph_lua_sha = _validate_hex64(manifest.get("graph_lua_sha256"), "graph_lua_sha256")
    _validate_non_empty_str(manifest.get("osm_timestamp"), "osm_timestamp")
    _validate_non_empty_str(manifest.get("valhalla_version"), "valhalla_version")
    _validate_non_empty_str(manifest.get("valhalla_graph_schema_version"), "valhalla_graph_schema_version")
    _validate_non_empty_str(manifest.get("h3_library_version"), "h3_library_version")
    try:
        hex_denominator_version = parse_hex_denominator_version(
            manifest.get("hex_denominator_version"), "hex_denominator_version"
        )
    except EpochConfigError as exc:
        raise ManifestError(str(exc)) from exc
    _validate_int(manifest.get("min_compatible_abi_version"), "min_compatible_abi_version", minimum=1)

    try:
        bbox = BBox.from_dict(manifest.get("bbox"))  # type: ignore[arg-type]
    except EpochConfigError as exc:
        raise ManifestError(f"Invalid manifest bbox: {exc}") from exc

    artifacts = manifest.get("artifacts")
    if not isinstance(artifacts, Mapping):
        raise ManifestError("manifest.json missing 'artifacts' object")

    for req_art in ("routing_tar", "basemap_pmtiles", "hex_index_bin_zst"):
        if req_art not in artifacts or not isinstance(artifacts[req_art], Mapping):
            raise ManifestError(f"manifest.json missing required artifact section '{req_art}'")

    rt_meta = artifacts["routing_tar"]
    rt_name = _validate_filename(rt_meta.get("filename"), "routing_tar.filename")
    rt_expected_bytes = _validate_int(rt_meta.get("bytes"), "routing_tar.bytes", minimum=1024)
    rt_expected_sha = _validate_hex64(rt_meta.get("sha256"), "routing_tar.sha256")
    rt_path = pack_dir / rt_name
    try:
        rt_summary = validate_routing_tar(rt_path, require_covering_ancestors=require_covering_ancestors)
    except RoutingTarError as exc:
        raise ManifestError(f"routing.tar validation failed: {exc}") from exc
    if rt_summary.tar_bytes != rt_expected_bytes or rt_summary.tar_sha256 != rt_expected_sha:
        raise ManifestError(
            f"routing.tar digest/size mismatch vs manifest: expected {rt_expected_sha[:12]} ({rt_expected_bytes}B), "
            f"got {rt_summary.tar_sha256[:12]} ({rt_summary.tar_bytes}B)"
        )
    if manifest.get("owned_l2_tile_ids") != rt_summary.owned_l2_tile_ids:
        raise ManifestError("manifest owned_l2_tile_ids does not match routing.tar contents")
    if manifest.get("ancestor_l0_l1_tile_ids") != rt_summary.ancestor_l0_l1_tile_ids:
        raise ManifestError("manifest ancestor_l0_l1_tile_ids does not match routing.tar contents")
    if manifest.get("ancestor_sha256") != rt_summary.ancestor_sha256:
        raise ManifestError("manifest ancestor_sha256 does not match actual routing.tar L0/L1 tile bytes")
    if manifest.get("tiles_by_level") != rt_summary.tiles_by_level:
        raise ManifestError("manifest tiles_by_level does not match routing.tar contents")

    if "routing_tvba" in artifacts:
        meta = artifacts["routing_tvba"]
        if not isinstance(meta, Mapping) or meta.get("filename") != "routing.tar.tvba":
            raise ManifestError("Invalid routing_tvba artifact")
        if meta.get("epoch_fingerprint_sha256") != epoch_fp:
            raise ManifestError("routing_tvba epoch mismatch")
        verified = _tvba_artifact(
            rt_summary, meta.get("osm_snapshot_sha256"), graph_lua_sha, manifest["valhalla_version"], meta.get("sha256"),
        )
        if _validate_int(meta.get("bytes"), "routing_tvba.bytes", minimum=160) != verified["bytes"]:
            raise ManifestError("routing_tvba size mismatch")

    if "routing_tar_zst" in artifacts:
        rtz_meta = artifacts["routing_tar_zst"]
        if not isinstance(rtz_meta, Mapping):
            raise ManifestError("manifest routing_tar_zst must be an object")
        rtz_name = _validate_filename(rtz_meta.get("filename"), "routing_tar_zst.filename")
        rtz_expected_bytes = _validate_int(rtz_meta.get("bytes"), "routing_tar_zst.bytes", minimum=1)
        rtz_expected_sha = _validate_hex64(rtz_meta.get("sha256"), "routing_tar_zst.sha256")
        rtz_uncomp_bytes = _validate_int(rtz_meta.get("uncompressed_bytes"), "routing_tar_zst.uncompressed_bytes", minimum=1024)
        rtz_uncomp_sha = _validate_hex64(rtz_meta.get("uncompressed_sha256"), "routing_tar_zst.uncompressed_sha256")
        rtz_path = pack_dir / rtz_name
        if not rtz_path.is_file() or rtz_path.is_symlink():
            raise ManifestError(f"Missing routing.tar.zst artifact: {rtz_path}")
        if rtz_path.stat().st_size != rtz_expected_bytes or sha256_file(rtz_path) != rtz_expected_sha:
            raise ManifestError("routing.tar.zst digest/size mismatch vs manifest")
        try:
            raw_tar, _codec = decompress_bytes(rtz_path.read_bytes())
        except CodecError as exc:
            raise ManifestError(f"Failed to decompress routing.tar.zst: {exc}") from exc
        if len(raw_tar) != rtz_uncomp_bytes or hashlib.sha256(raw_tar).hexdigest() != rtz_uncomp_sha:
            raise ManifestError("Decompressed routing.tar.zst does not match manifest uncompressed digest/size")
        if rtz_uncomp_sha != rt_summary.tar_sha256:
            raise ManifestError("Decompressed routing.tar.zst diverges from routing.tar")

    bm_meta = artifacts["basemap_pmtiles"]
    bm_name = _validate_filename(bm_meta.get("filename"), "basemap_pmtiles.filename")
    bm_expected_bytes = _validate_int(bm_meta.get("bytes"), "basemap_pmtiles.bytes", minimum=127)
    bm_expected_sha = _validate_hex64(bm_meta.get("sha256"), "basemap_pmtiles.sha256")
    bm_path = pack_dir / bm_name
    try:
        bm_info = validate_pmtiles_v3(bm_path, expected_bbox=bbox)
    except PMTilesError as exc:
        raise ManifestError(f"basemap.pmtiles validation failed: {exc}") from exc
    if bm_info.size_bytes != bm_expected_bytes or bm_info.sha256 != bm_expected_sha:
        raise ManifestError("basemap.pmtiles digest/size mismatch vs manifest")
    if bm_meta.get("min_zoom") != bm_info.min_zoom or bm_meta.get("max_zoom") != bm_info.max_zoom:
        raise ManifestError("basemap.pmtiles zoom range mismatch vs manifest")

    hx_meta = artifacts["hex_index_bin_zst"]
    hx_name = _validate_filename(hx_meta.get("filename"), "hex_index_bin_zst.filename")
    hx_expected_bytes = _validate_int(hx_meta.get("bytes"), "hex_index_bin_zst.bytes", minimum=1)
    hx_expected_sha = _validate_hex64(hx_meta.get("sha256"), "hex_index_bin_zst.sha256")
    hx_expected_uncomp_sha = _validate_hex64(hx_meta.get("uncompressed_sha256"), "hex_index_bin_zst.uncompressed_sha256")
    hx_path = pack_dir / hx_name
    has_areas_index = "areas_index_json_zst" in artifacts
    eligible_hex_ids: set[int] | None = None
    try:
        if has_areas_index:
            hx_summary, eligible_hex_ids = validate_hex_index_with_cells(hx_path)
        else:
            hx_summary = validate_hex_index(hx_path)
    except HexIndexError as exc:
        raise ManifestError(f"hex_index.bin.zst validation failed: {exc}") from exc
    if hx_summary.compressed_bytes != hx_expected_bytes or hx_summary.compressed_sha256 != hx_expected_sha:
        raise ManifestError("hex_index.bin.zst compressed digest/size mismatch vs manifest")
    if hx_summary.uncompressed_sha256 != hx_expected_uncomp_sha:
        raise ManifestError("hex_index.bin.zst uncompressed digest mismatch vs manifest")
    if hx_meta.get("hex_count") != hx_summary.hex_count or hx_meta.get("payload_crc32") != hx_summary.payload_crc32:
        raise ManifestError("hex_index.bin.zst metadata mismatch vs manifest")

    areas_summary: AreasIndexSummary | None = None
    if has_areas_index:
        ai_meta = artifacts["areas_index_json_zst"]
        if not isinstance(ai_meta, Mapping):
            raise ManifestError("manifest areas_index_json_zst must be an object")
        ai_name = _validate_filename(ai_meta.get("filename"), "areas_index_json_zst.filename")
        ai_expected_bytes = _validate_int(ai_meta.get("bytes"), "areas_index_json_zst.bytes", minimum=1)
        ai_expected_sha = _validate_hex64(ai_meta.get("sha256"), "areas_index_json_zst.sha256")
        ai_expected_uncomp_bytes = _validate_int(
            ai_meta.get("uncompressed_bytes"), "areas_index_json_zst.uncompressed_bytes", minimum=2
        )
        if ai_expected_uncomp_bytes > MAX_AREAS_INDEX_UNCOMPRESSED_BYTES:
            raise ManifestError(
                f"areas_index_json_zst uncompressed_bytes {ai_expected_uncomp_bytes} exceeds max limit "
                f"({MAX_AREAS_INDEX_UNCOMPRESSED_BYTES} bytes)"
            )
        ai_expected_uncomp_sha = _validate_hex64(
            ai_meta.get("uncompressed_sha256"), "areas_index_json_zst.uncompressed_sha256"
        )
        ai_schema_ver = _validate_int(
            ai_meta.get("schema_version"), "areas_index_json_zst.schema_version", minimum=1
        )
        if ai_schema_ver != AREAS_INDEX_SCHEMA_VERSION:
            raise ManifestError(f"Unsupported areas_index_json_zst schema_version: {ai_schema_ver}")
        ai_h3_res = _validate_int(ai_meta.get("h3_resolution"), "areas_index_json_zst.h3_resolution", minimum=0)
        if ai_h3_res != H3_TARGET_RESOLUTION:
            raise ManifestError(
                f"Unsupported areas_index_json_zst h3_resolution: {ai_h3_res} (expected {H3_TARGET_RESOLUTION})"
            )
        try:
            ai_denom_ver = validate_hex_denominator_version_int(
                ai_meta.get("hex_denominator_version"), "areas_index_json_zst.hex_denominator_version"
            )
        except EpochConfigError as exc:
            raise ManifestError(str(exc)) from exc
        if ai_denom_ver != hex_denominator_version:
            raise ManifestError(
                f"areas_index_json_zst hex_denominator_version {ai_denom_ver} != manifest {hex_denominator_version}"
            )
        ai_tvhx_sha = _validate_hex64(
            ai_meta.get("tvhx_uncompressed_sha256"), "areas_index_json_zst.tvhx_uncompressed_sha256"
        )
        if ai_tvhx_sha != hx_summary.uncompressed_sha256:
            raise ManifestError(
                "areas_index_json_zst tvhx_uncompressed_sha256 does not match hex_index.bin.zst uncompressed_sha256"
            )
        ai_expected_area_count = _validate_int(
            ai_meta.get("area_count"), "areas_index_json_zst.area_count", minimum=1
        )
        ai_path = pack_dir / ai_name
        if not ai_path.is_file() or ai_path.is_symlink():
            raise ManifestError(f"Missing areas_index.json.zst artifact: {ai_path}")
        if ai_path.stat().st_size != ai_expected_bytes or sha256_file(ai_path) != ai_expected_sha:
            raise ManifestError("areas_index.json.zst compressed digest/size mismatch vs manifest")
        try:
            areas_summary = validate_areas_index(
                ai_path,
                expected_pack_id=pack_id,
                expected_hex_denominator_version=hex_denominator_version,
                expected_tvhx_uncompressed_sha256=hx_summary.uncompressed_sha256,
                eligible_hex_ids=eligible_hex_ids,
                max_uncompressed_bytes=min(MAX_AREAS_INDEX_UNCOMPRESSED_BYTES, ai_expected_uncomp_bytes),
            )
        except AreasIndexError as exc:
            raise ManifestError(f"areas_index.json.zst validation failed: {exc}") from exc
        if areas_summary.compressed_bytes != ai_expected_bytes or areas_summary.compressed_sha256 != ai_expected_sha:
            raise ManifestError("areas_index.json.zst compressed digest/size mismatch vs manifest")
        if (
            areas_summary.uncompressed_bytes != ai_expected_uncomp_bytes
            or areas_summary.uncompressed_sha256 != ai_expected_uncomp_sha
        ):
            raise ManifestError("areas_index.json.zst uncompressed digest/size mismatch vs manifest")
        if areas_summary.area_count != ai_expected_area_count:
            raise ManifestError("areas_index.json.zst area_count mismatch vs manifest")
        if "compression_codec" in ai_meta and ai_meta.get("compression_codec") != areas_summary.compression_codec:
            raise ManifestError("areas_index.json.zst compression_codec mismatch vs manifest")

    report: dict[str, Any] = {
        "status": "PASS",
        "pack_id": pack_id,
        "graph_epoch_id": graph_epoch_id,
        "epoch_fingerprint_sha256": epoch_fp,
        "graph_lua_sha256": graph_lua_sha,
        "hex_denominator_version": hex_denominator_version,
        "tile_count": rt_summary.tile_count,
        "owned_l2_tile_ids": rt_summary.owned_l2_tile_ids,
        "ancestor_sha256": rt_summary.ancestor_sha256,
        "hex_count": hx_summary.hex_count,
        "manifest": manifest,
    }
    if areas_summary is not None:
        report["area_count"] = areas_summary.area_count
    return report


def verify_epoch_packs(pack_dirs: Sequence[Path]) -> dict[str, Any]:
    if len(pack_dirs) < 2:
        raise ManifestError("verify-epoch requires at least 2 Region Pack directories")

    validated: list[dict[str, Any]] = []
    seen_pack_ids: set[str] = set()
    for pdir in pack_dirs:
        report = validate_region_pack(pdir)
        pid = report["pack_id"]
        if pid in seen_pack_ids:
            raise ManifestError(f"Duplicate pack_id in verify-epoch input: {pid!r}")
        seen_pack_ids.add(pid)
        validated.append(report)

    ref = validated[0]
    ref_manifest = ref["manifest"]
    epoch_fields = (
        "graph_epoch_id",
        "epoch_fingerprint_sha256",
        "graph_lua_sha256",
        "valhalla_graph_schema_version",
        "osm_timestamp",
        "h3_library_version",
    )

    mismatches: list[str] = []
    for item in validated[1:]:
        cand_manifest = item["manifest"]
        for field in epoch_fields:
            if cand_manifest.get(field) != ref_manifest.get(field):
                mismatches.append(
                    f"{field} mismatch between '{ref['pack_id']}' ({ref_manifest.get(field)!r}) "
                    f"and '{item['pack_id']}' ({cand_manifest.get(field)!r})"
                )
        if item["hex_denominator_version"] != ref["hex_denominator_version"]:
            mismatches.append(
                f"hex_denominator_version mismatch between '{ref['pack_id']}' ({ref['hex_denominator_version']!r}) "
                f"and '{item['pack_id']}' ({item['hex_denominator_version']!r})"
            )

    l2_owners: dict[int, str] = {}
    for item in validated:
        pid = item["pack_id"]
        for l2_id in item["owned_l2_tile_ids"]:
            if l2_id in l2_owners:
                mismatches.append(
                    f"Overlapping owned_l2_tile_ids tile {l2_id} claimed by both '{l2_owners[l2_id]}' and '{pid}'"
                )
            else:
                l2_owners[l2_id] = pid

    # INVARIANT (#35): shared L0/L1 ancestor tiles must match byte-for-byte across all packs in an epoch
    ancestor_digests: dict[str, tuple[str, str]] = {}
    shared_ancestors: set[str] = set()
    for item in validated:
        pid = item["pack_id"]
        for rel_path, digest in sorted(item["ancestor_sha256"].items()):
            if rel_path in ancestor_digests:
                prev_pid, prev_digest = ancestor_digests[rel_path]
                shared_ancestors.add(rel_path)
                if prev_digest != digest:
                    mismatches.append(
                        f"Shared L0/L1 tile SHA-256 mismatch on '{rel_path}': "
                        f"'{prev_pid}'={prev_digest[:12]} vs '{pid}'={digest[:12]}"
                    )
            else:
                ancestor_digests[rel_path] = (pid, digest)

    if mismatches:
        raise ManifestError("Epoch verification failed:\n- " + "\n- ".join(mismatches))

    return {
        "status": "PASS",
        "graph_epoch_id": ref["graph_epoch_id"],
        "graph_lua_sha256": ref["graph_lua_sha256"],
        "pack_ids": [item["pack_id"] for item in validated],
        "total_unique_l2_tiles": len(l2_owners),
        "shared_ancestor_count": len(shared_ancestors),
        "shared_ancestors": sorted(shared_ancestors),
    }
