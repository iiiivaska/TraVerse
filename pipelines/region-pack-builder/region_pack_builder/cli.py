from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Sequence

from region_pack_builder.basemap import PMTilesError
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
from region_pack_builder.pipeline import build_region_pack, build_synthetic_region_pack
from region_pack_builder.routing_tar import RoutingTarError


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
    p_build.add_argument("--owned-l2-tiles", default=None, help="Optional comma-separated explicit owned Level 2 tile IDs")
    p_build.add_argument("--basemap-pmtiles", default=None, help="Pre-extracted basemap.pmtiles file")
    p_build.add_argument("--planet-pmtiles", default=None, help="Source planet.pmtiles for pmtiles extract")
    p_build.add_argument("--hex-input-json", default=None, help="JSON list of H3 Res 10 records with DEM elevation_m")
    p_build.add_argument("--synthetic-fixture", action="store_true", help="Generate deterministic synthetic pack fixtures")
    p_build.add_argument("--seam-side", default="full", choices=("full", "south", "north", "west", "east"))
    p_build.add_argument("--mutate-shared-l1-byte", action="store_true", help="Test helper: flip 1 byte in a shared L1 tile")
    p_build.add_argument("--codec", default="auto", choices=("auto", "zstd", "zlib-fallback"))
    p_build.add_argument("--valhalla-config-out", default=None, help="Optional path to emit valhalla.json")

    p_val = sub.add_parser("validate", help="Validate a single Region Pack directory")
    p_val.add_argument("--pack-dir", required=True, help="Region Pack directory containing manifest.json")

    p_epoch = sub.add_parser("verify-epoch", help="Cross-verify 2+ Region Packs for unified epoch & shared L0/L1 SHA-256")
    p_epoch.add_argument("--pack-dirs", nargs="+", required=True, help="Two or more Region Pack directories")

    p_vcfg = sub.add_parser("valhalla-config", help="Generate canonical cycling Valhalla JSON config")
    p_vcfg.add_argument("--tile-dir", required=True, help="Valhalla tile_dir path")
    p_vcfg.add_argument("--tile-extract", required=True, help="Valhalla tile_extract tar path")
    p_vcfg.add_argument("--graph-lua", default=str(DEFAULT_GRAPH_LUA_PATH), help="Path to canonical cycling graph.lua")
    p_vcfg.add_argument("--concurrency", type=int, default=8)
    p_vcfg.add_argument("--elevation-dir", default="")
    p_vcfg.add_argument("--output", default=None, help="Write JSON to file instead of stdout")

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
                    graph_lua_path=graph_lua,
                    owned_l2_tile_ids=owned_l2,
                    basemap_pmtiles_path=Path(args.basemap_pmtiles) if args.basemap_pmtiles else None,
                    source_planet_pmtiles=Path(args.planet_pmtiles) if args.planet_pmtiles else None,
                    hex_input_json=Path(args.hex_input_json) if args.hex_input_json else None,
                    codec_prefer=args.codec,
                    valhalla_config_out=Path(args.valhalla_config_out) if args.valhalla_config_out else None,
                )
            sys.stdout.write(json.dumps(res, indent=2, sort_keys=True) + "\n")
            return 0

        if args.command == "validate":
            report = validate_region_pack(Path(args.pack_dir))
            printable = {k: v for k, v in report.items() if k != "manifest"}
            sys.stdout.write(json.dumps(printable, indent=2, sort_keys=True) + "\n")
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

        parser.error(f"Unknown command: {args.command}")
        return 2
    except (EpochConfigError, RoutingTarError, PMTilesError, HexIndexError, ManifestError, ValueError) as exc:
        sys.stderr.write(f"ERROR: {exc}\n")
        return 1
