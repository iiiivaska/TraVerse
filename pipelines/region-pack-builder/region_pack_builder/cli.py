from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Sequence

if __package__ in (None, ""):
    _PIPELINE_ROOT = str(Path(__file__).resolve().parents[1])
    if _PIPELINE_ROOT not in sys.path:
        sys.path.insert(0, _PIPELINE_ROOT)

from region_pack_builder.areas_index import AreasIndexError
from region_pack_builder.basemap import PMTilesError
from region_pack_builder.catalog import (
    CatalogError,
    build_catalog_from_packs_dir,
    parse_display_name_args,
    validate_catalog_file,
    validate_release_seq,
)
from region_pack_builder.epoch import (
    BBox,
    DEFAULT_EPOCH_CONFIG_PATH,
    DEFAULT_GRAPH_LUA_PATH,
    EpochConfig,
    EpochConfigError,
    generate_valhalla_config,
)
from region_pack_builder.hex_index import HexIndexError
from region_pack_builder.manifest import ManifestError, validate_region_pack, verify_epoch_packs
from region_pack_builder.local_release import initialize_local_publisher, publish_local_release, remove_local_release
from region_pack_builder.pipeline import build_region_pack, build_synthetic_region_pack
from region_pack_builder.pre2014_borders import (
    DEFAULT_FORBIDDEN_GEOJSON_PATH,
    Pre2014BorderError,
    verify_pack_pre2014_borders,
)
from region_pack_builder.publish_r2 import (
    DEFAULT_CATALOG_TTL_SECONDS,
    R2ConfigError,
    R2PublishError,
    publish_region_packs_to_r2,
)
from region_pack_builder.routing_tar import RoutingTarError


def _release_number(raw: str) -> int:
    return validate_release_seq(json.loads(raw))


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="region-pack-builder",
        description="Deterministic TraVerse Region Pack builder, validator, and epoch verifier",
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_build = sub.add_parser("build", help="Build a deterministic Region Pack")
    p_build.add_argument("--pack-id", required=True, help="Canonical Region Pack ID (e.g. eu-de-berlin-south)")
    p_build.add_argument("--pack-version", required=True, help="Pack version string (e.g. 2026.12.01)")
    p_build.add_argument("--bbox", required=True, help="min_lon,min_lat,max_lon,max_lat")
    p_build.add_argument("--output-dir", required=True, help="Destination pack directory")
    p_build.add_argument("--epoch-config", default=str(DEFAULT_EPOCH_CONFIG_PATH), help="Path to epoch_config.json")
    p_build.add_argument("--graph-lua", default=str(DEFAULT_GRAPH_LUA_PATH), help="Path to canonical cycling graph.lua")
    p_build.add_argument("--tiles-dir", default=None, help="Directory of unified Valhalla .gph tiles")
    p_build.add_argument("--bicycle-source-pbf", type=Path, help="Full pre-filter PBF pinned by epoch_config.osm_snapshot_sha256")
    p_build.add_argument("--owned-l2-tiles", default=None, help="Optional comma-separated explicit owned Level 2 tile IDs")
    p_build.add_argument("--basemap-pmtiles", default=None, help="Pre-extracted basemap.pmtiles file")
    p_build.add_argument("--planet-pmtiles", default=None, help="Source planet.pmtiles for pmtiles extract")
    p_build.add_argument("--hex-input-json", default=None, help="JSON list of H3 Res 10 records with DEM elevation_m")
    p_build.add_argument("--areas-input-json", default=None, help="Optional JSON list of district/park area records")
    p_build.add_argument("--synthetic-fixture", action="store_true", help="Generate deterministic synthetic pack fixtures")
    p_build.add_argument("--seam-side", default="full", choices=("full", "south", "north", "west", "east"))
    p_build.add_argument("--mutate-shared-l1-byte", action="store_true", help="Test helper: flip 1 byte in a shared L1 tile")
    p_build.add_argument("--codec", default="auto", choices=("auto", "zstd", "zlib-fallback"))
    p_build.add_argument("--valhalla-config-out", default=None, help="Optional path to emit valhalla.json")
    p_build.add_argument(
        "--require-covering-ancestors",
        action="store_true",
        help="Require every L2 tile to have both L1 and L0 covering ancestors present",
    )

    p_val = sub.add_parser("validate", help="Validate a single Region Pack directory")
    p_val.add_argument("--pack-dir", required=True, help="Region Pack directory containing manifest.json")
    p_val.add_argument(
        "--require-covering-ancestors",
        action="store_true",
        help="Require every L2 tile in routing.tar to have both L1 and L0 covering ancestors present",
    )
    p_val.add_argument(
        "--strict-pre2014",
        action="store_true",
        help="Also enforce the zero-leak pre-2014 Russia border gate across hexes, routing, and basemap places",
    )
    p_val.add_argument(
        "--forbidden-geojson",
        default=str(DEFAULT_FORBIDDEN_GEOJSON_PATH),
        help="Optional override path to forbidden_post2014_territories.geojson",
    )
    p_val.add_argument(
        "--roads-pbf",
        default=None,
        help="Optional intermediate clipped roads.osm.pbf to inspect under --strict-pre2014",
    )

    p_epoch = sub.add_parser("verify-epoch", help="Cross-verify 2+ Region Packs for unified epoch & shared L0/L1 SHA-256")
    p_epoch.add_argument("--pack-dirs", nargs="+", required=True, help="Two or more Region Pack directories")

    p_vcfg = sub.add_parser("valhalla-config", help="Generate canonical cycling Valhalla JSON config")
    p_vcfg.add_argument("--tile-dir", required=True, help="Valhalla tile_dir path")
    p_vcfg.add_argument("--tile-extract", required=True, help="Valhalla tile_extract tar path")
    p_vcfg.add_argument("--graph-lua", default=str(DEFAULT_GRAPH_LUA_PATH), help="Path to canonical cycling graph.lua")
    p_vcfg.add_argument("--concurrency", type=int, default=8)
    p_vcfg.add_argument("--elevation-dir", default="")
    p_vcfg.add_argument("--output", default=None, help="Write JSON to file instead of stdout")

    p_cat = sub.add_parser("catalog", help="Build or validate catalog.json for one or more Region Packs")
    p_cat.add_argument("--packs-dir", default=None, help="Directory containing one or more Region Pack folders")
    p_cat.add_argument("--output", default=None, help="Output catalog.json path (writes to stdout if omitted)")
    p_cat.add_argument("--path-prefix", default="packs", help="Relative CDN prefix for pack paths (default: packs)")
    p_cat.add_argument(
        "--display-name",
        action="append",
        default=[],
        help="Optional pack_id=Display Name override (repeatable)",
    )
    p_cat.add_argument("--generated-at", default=None, help="Optional UTC ISO-8601 timestamp override")
    p_cat.add_argument(
        "--merge-remote-catalog-url",
        default=None,
        help="Optional remote catalog.json URL whose non-overlapping packs are validated and preserved",
    )
    p_cat.add_argument("--validate-only", default=None, help="Validate an existing catalog.json file")

    local = sub.add_parser("local-release", help="Single-writer offline catalog prototype")
    local.add_argument("--state-dir", required=True, type=Path)
    local.add_argument("--origin", required=True)
    local.add_argument("--channel", required=True)
    actions = local.add_subparsers(dest="action", required=True)
    actions.add_parser("init", help="Create a new private authority directory once")
    publish = actions.add_parser("publish")
    publish.add_argument("--pack-dir", required=True, type=Path)
    publish.add_argument("--output", required=True, type=Path)
    publish.add_argument("--release-seq", required=True, type=_release_number)
    publish.add_argument("--generated-at")
    intent = publish.add_mutually_exclusive_group()
    intent.add_argument("--initial-sha256", help="Explicitly bind a new ID to its known manifest digest")
    intent.add_argument("--rollback-from-seq", type=_release_number)
    remove = actions.add_parser("remove")
    remove.add_argument("--pack-id", required=True)
    remove.add_argument("--expected-seq", required=True, type=_release_number)
    remove.add_argument("--output", required=True, type=Path)

    p_pub = sub.add_parser("publish-r2", help="Publish validated Region Packs and catalog.json to Cloudflare R2")
    p_pub.add_argument("--packs-dir", required=True, help="Directory containing one or more Region Pack folders")
    p_pub.add_argument("--bucket", default=None, help="Optional R2 bucket override (defaults to R2_BUCKET env var)")
    p_pub.add_argument("--path-prefix", default="packs", help="Relative R2 key prefix for packs (default: packs)")
    p_pub.add_argument("--catalog-key", default="catalog.json", help="R2 object key for catalog.json")
    p_pub.add_argument("--catalog-out", default=None, help="Optional local path to also write catalog.json")
    p_pub.add_argument(
        "--display-name",
        action="append",
        default=[],
        help="Optional pack_id=Display Name override (repeatable)",
    )
    p_pub.add_argument("--generated-at", default=None, help="Optional UTC ISO-8601 timestamp override")
    p_pub.add_argument(
        "--catalog-ttl",
        type=int,
        default=DEFAULT_CATALOG_TTL_SECONDS,
        help=f"Cache-Control max-age seconds for catalog.json (default: {DEFAULT_CATALOG_TTL_SECONDS})",
    )
    p_pub.add_argument(
        "--merge-remote-catalog-url",
        default=None,
        help="Optional remote catalog.json URL whose non-overlapping packs are validated and preserved",
    )
    p_pub.add_argument(
        "--skip-routing-zst",
        action="store_true",
        help="Skip uploading routing.tar.zst (~20%% R2 storage savings; clients download routing.tar)",
    )
    p_pub.add_argument("--dry-run", action="store_true", help="Validate and print ordered upload plan without network calls")

    return parser


def main(argv: Sequence[str] | None = None) -> int:
    parser = _build_parser()
    args = parser.parse_args(argv)

    try:
        if args.command == "build":
            bbox = BBox.parse_csv(args.bbox)
            epoch_cfg = EpochConfig.from_json_file(Path(args.epoch_config))
            graph_lua = Path(args.graph_lua)
            out_dir = Path(args.output_dir)

            if args.synthetic_fixture:
                if args.bicycle_source_pbf is not None:
                    raise ValueError("--bicycle-source-pbf requires a real tile source")
                if args.areas_input_json is not None:
                    raise ValueError("--areas-input-json requires a real tile source")
                res = build_synthetic_region_pack(
                    pack_id=args.pack_id,
                    pack_version=args.pack_version,
                    bbox=bbox,
                    output_dir=out_dir,
                    epoch_config=epoch_cfg,
                    graph_lua_path=graph_lua,
                    seam_side=args.seam_side,
                    mutate_shared_l1_byte=args.mutate_shared_l1_byte,
                    codec_prefer=args.codec,
                )
            else:
                if not args.tiles_dir:
                    raise ValueError("--tiles-dir is required unless --synthetic-fixture is set")
                owned_l2: list[int] | None = None
                if args.owned_l2_tiles:
                    try:
                        owned_l2 = [int(tok.strip()) for tok in args.owned_l2_tiles.split(",") if tok.strip()]
                    except ValueError as exc:
                        raise ValueError(f"Invalid --owned-l2-tiles list: {args.owned_l2_tiles!r}") from exc
                res = build_region_pack(
                    pack_id=args.pack_id,
                    pack_version=args.pack_version,
                    bbox=bbox,
                    output_dir=out_dir,
                    epoch_config=epoch_cfg,
                    tiles_dir=Path(args.tiles_dir),
                    bicycle_source_pbf=args.bicycle_source_pbf,
                    graph_lua_path=graph_lua,
                    owned_l2_tile_ids=owned_l2,
                    basemap_pmtiles_path=Path(args.basemap_pmtiles) if args.basemap_pmtiles else None,
                    source_planet_pmtiles=Path(args.planet_pmtiles) if args.planet_pmtiles else None,
                    hex_input_json=Path(args.hex_input_json) if args.hex_input_json else None,
                    areas_input_json=Path(args.areas_input_json) if args.areas_input_json else None,
                    codec_prefer=args.codec,
                    valhalla_config_out=Path(args.valhalla_config_out) if args.valhalla_config_out else None,
                    require_covering_ancestors=args.require_covering_ancestors,
                )
            sys.stdout.write(json.dumps(res, indent=2, sort_keys=True) + "\n")
            return 0

        if args.command == "validate":
            pack_dir = Path(args.pack_dir)
            report = validate_region_pack(
                pack_dir,
                require_covering_ancestors=args.require_covering_ancestors,
            )
            printable = {k: v for k, v in report.items() if k != "manifest"}
            if args.strict_pre2014:
                border_report = verify_pack_pre2014_borders(
                    pack_dir,
                    forbidden_geojson=Path(args.forbidden_geojson),
                    roads_pbf=Path(args.roads_pbf) if args.roads_pbf else None,
                )
                printable["pre2014_borders"] = border_report
                if border_report["total_violations"] > 0:
                    sys.stdout.write(json.dumps(printable, indent=2, sort_keys=True, ensure_ascii=False) + "\n")
                    raise Pre2014BorderError(
                        f"Pre-2014 border gate failed for {border_report['pack_id']!r}: "
                        f"{border_report['total_violations']} violation(s)"
                    )
            sys.stdout.write(json.dumps(printable, indent=2, sort_keys=True, ensure_ascii=False) + "\n")
            return 0

        if args.command == "verify-epoch":
            report = verify_epoch_packs([Path(p) for p in args.pack_dirs])
            sys.stdout.write(json.dumps(report, indent=2, sort_keys=True) + "\n")
            return 0

        if args.command == "valhalla-config":
            cfg = generate_valhalla_config(
                tile_dir=args.tile_dir,
                tile_extract=args.tile_extract,
                graph_lua_path=Path(args.graph_lua),
                concurrency=args.concurrency,
                elevation_dir=args.elevation_dir,
            )
            rendered = json.dumps(cfg, indent=2, sort_keys=True) + "\n"
            if args.output:
                out_path = Path(args.output)
                out_path.parent.mkdir(parents=True, exist_ok=True)
                out_path.write_text(rendered, encoding="utf-8")
            else:
                sys.stdout.write(rendered)
            return 0

        if args.command == "local-release":
            scope = dict(state_path=args.state_dir, origin=args.origin, channel=args.channel)
            if args.action == "init":
                initialize_local_publisher(**scope)
                return 0
            if args.action == "remove":
                catalog = remove_local_release(args.pack_id, output_path=args.output, expected_seq=args.expected_seq, **scope)
            else:
                catalog = publish_local_release(
                    args.pack_dir, output_path=args.output, release_seq=args.release_seq,
                    initial_sha256=args.initial_sha256, rollback_from_seq=args.rollback_from_seq,
                    generated_at=args.generated_at, **scope,
                )
            sys.stdout.write(json.dumps(catalog, indent=2, sort_keys=True, ensure_ascii=False) + "\n")
            return 0

        if args.command == "catalog":
            if args.validate_only:
                report = validate_catalog_file(Path(args.validate_only))
                sys.stdout.write(json.dumps(report, indent=2, sort_keys=True) + "\n")
                return 0
            if not args.packs_dir:
                raise ValueError("--packs-dir is required unless --validate-only is set")
            display_names = parse_display_name_args(args.display_name)
            catalog = build_catalog_from_packs_dir(
                Path(args.packs_dir),
                output_path=Path(args.output) if args.output else None,
                path_prefix=args.path_prefix,
                display_names=display_names,
                generated_at=args.generated_at,
                merge_remote_catalog_url=args.merge_remote_catalog_url,
            )
            sys.stdout.write(json.dumps(catalog, indent=2, sort_keys=True, ensure_ascii=False) + "\n")
            return 0

        if args.command == "publish-r2":
            display_names = parse_display_name_args(args.display_name)
            report = publish_region_packs_to_r2(
                packs_dir=Path(args.packs_dir),
                bucket=args.bucket,
                dry_run=args.dry_run,
                path_prefix=args.path_prefix,
                catalog_key=args.catalog_key,
                catalog_out=Path(args.catalog_out) if args.catalog_out else None,
                display_names=display_names,
                generated_at=args.generated_at,
                catalog_ttl_seconds=args.catalog_ttl,
                merge_remote_catalog_url=args.merge_remote_catalog_url,
                skip_routing_zst=args.skip_routing_zst,
            )
            sys.stdout.write(json.dumps(report, indent=2, sort_keys=True, ensure_ascii=False) + "\n")
            return 0

        parser.error(f"Unknown command: {args.command}")
        return 2
    except (
        AreasIndexError,
        EpochConfigError,
        RoutingTarError,
        PMTilesError,
        HexIndexError,
        ManifestError,
        CatalogError,
        Pre2014BorderError,
        R2ConfigError,
        R2PublishError,
        ValueError,
    ) as exc:
        sys.stderr.write(f"ERROR: {exc}\n")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
