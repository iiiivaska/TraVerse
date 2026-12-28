#!/usr/bin/env python3
"""Post-build zero-leak pre-2014 Russia border verification gate."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Sequence

_PIPELINE_ROOT = str(Path(__file__).resolve().parent)
if _PIPELINE_ROOT not in sys.path:
    sys.path.insert(0, _PIPELINE_ROOT)

from region_pack_builder.catalog import CatalogError, discover_pack_dirs
from region_pack_builder.pre2014_borders import (
    DEFAULT_FORBIDDEN_GEOJSON_PATH,
    Pre2014BorderError,
    verify_pack_pre2014_borders,
)


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="verify_pre2014_borders",
        description=(
            "Verify built Region Packs contain zero H3 hexes, routing graph edges/tiles, "
            "or basemap place labels inside post-2014 forbidden territories."
        ),
    )
    target = parser.add_mutually_exclusive_group(required=True)
    target.add_argument("--pack-dir", type=Path, help="Single built Region Pack directory")
    target.add_argument(
        "--packs-dir",
        type=Path,
        help="Directory containing one or more built Region Pack subdirectories",
    )
    parser.add_argument(
        "--forbidden-geojson",
        type=Path,
        default=DEFAULT_FORBIDDEN_GEOJSON_PATH,
        help="Path to canonical forbidden territories GeoJSON",
    )
    parser.add_argument(
        "--roads-pbf",
        type=Path,
        default=None,
        help="Optional intermediate clipped roads.osm.pbf (only valid with --pack-dir)",
    )
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    parser = _build_parser()
    args = parser.parse_args(argv)

    try:
        if args.pack_dir is not None:
            pack_dirs = [args.pack_dir]
        else:
            if args.roads_pbf is not None:
                raise Pre2014BorderError("--roads-pbf can only be used with --pack-dir")
            pack_dirs = discover_pack_dirs(args.packs_dir)

        results = [
            verify_pack_pre2014_borders(
                pack_dir,
                forbidden_geojson=args.forbidden_geojson,
                roads_pbf=args.roads_pbf,
            )
            for pack_dir in pack_dirs
        ]
    except (Pre2014BorderError, CatalogError, OSError, ValueError) as exc:
        sys.stderr.write(f"ERROR: {exc}\n")
        return 1

    total_violations = sum(int(r["total_violations"]) for r in results)
    report = {
        "status": "PASS" if total_violations == 0 else "FAIL",
        "packs_checked": len(results),
        "total_violations": total_violations,
        "results": results,
    }
    sys.stdout.write(json.dumps(report, indent=2, sort_keys=True, ensure_ascii=False) + "\n")
    if total_violations > 0:
        offenders = [
            f"{r['pack_id']} (violations={r['total_violations']})"
            for r in results
            if r["total_violations"] > 0
        ]
        sys.stderr.write(
            f"FAIL: Pre-2014 border gate rejected {len(offenders)} pack(s): {', '.join(offenders)}\n"
        )
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
