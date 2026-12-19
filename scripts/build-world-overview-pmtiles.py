#!/usr/bin/env python3
"""Build and verify TraVerse's bundled global z0-z6 overview PMTiles basemap (<= 2.5 MiB)."""

from __future__ import annotations

import argparse
import json
import os
import shutil
import sys
from importlib.metadata import PackageNotFoundError, version
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PIPELINE = ROOT / "pipelines/region-pack-builder"
if str(PIPELINE) not in sys.path:
    sys.path.insert(0, str(PIPELINE))

from region_pack_builder.overview_basemap import (
    DEFAULT_OVERVIEW_TILEJSON,
    MAX_OVERVIEW_PMTILES_BYTES,
    OverviewBasemapError,
    build_live_world_overview_pmtiles,
    verify_world_overview_pmtiles,
    write_offline_fixture_overview_pmtiles,
)

DEFAULT_OUTPUT = ROOT / "assets/basemap/world-overview-z0-z6.pmtiles"
DEFAULT_MANIFEST = ROOT / "assets/basemap/world-overview-z0-z6.manifest.json"
DEFAULT_CACHE = ROOT / "build/test-packs/.overview-cache"
LIVE_REQUIRED_PINS = (
    "mapbox-vector-tile==2.2.0",
    "pmtiles==3.8.1",
)


def _ensure_live_deps() -> None:
    try:
        for pin in LIVE_REQUIRED_PINS:
            pkg, expected = pin.split("==")
            if version(pkg) != expected:
                raise ImportError(f"Live overview build requires {pin}")
    except (PackageNotFoundError, ImportError) as exc:
        uv = shutil.which("uv")
        if not uv or os.environ.get("TRAVERSE_OVERVIEW_ENV"):
            raise SystemExit(
                f"Live overview build needs Python 3.12+ and {', '.join(LIVE_REQUIRED_PINS)} ({exc})"
            )
        cmd = [uv, "run", "--no-project", "--python", "3.12"]
        for pin in LIVE_REQUIRED_PINS:
            cmd.extend(["--with", pin])
        cmd.extend(["python", *sys.argv])
        os.execve(uv, cmd, dict(os.environ, TRAVERSE_OVERVIEW_ENV="1"))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument(
        "--verify",
        action="store_true",
        help="Verify an existing world-overview-z0-z6.pmtiles archive (pure stdlib, no network)",
    )
    mode.add_argument(
        "--offline-fixture",
        action="store_true",
        help="Build a deterministic offline-fixture z0-z6 PMTiles v3 archive for CI tests",
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=DEFAULT_OUTPUT,
        help=f"Output or target PMTiles path (default: {DEFAULT_OUTPUT.relative_to(ROOT)})",
    )
    parser.add_argument(
        "--manifest-out",
        type=Path,
        default=None,
        help="Optional JSON manifest output path (defaults to assets/basemap/world-overview-z0-z6.manifest.json for live default build)",
    )
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=DEFAULT_CACHE,
        help="Tile download cache directory for live builds",
    )
    parser.add_argument(
        "--tilejson-url",
        default=DEFAULT_OVERVIEW_TILEJSON,
        help=f"OpenFreeMap TileJSON endpoint (default: {DEFAULT_OVERVIEW_TILEJSON})",
    )
    parser.add_argument(
        "--max-bytes",
        type=int,
        default=MAX_OVERVIEW_PMTILES_BYTES,
        help=f"Hard archive size ceiling in bytes (default: {MAX_OVERVIEW_PMTILES_BYTES} = 2.5 MiB)",
    )
    parser.add_argument(
        "--quantize-shift",
        type=int,
        default=None,
        help="Optional uniform bit-shift coordinate quantization override (defaults to calibrated per-zoom profile)",
    )
    parser.add_argument(
        "--z5-z6-quantize-shift",
        type=int,
        default=None,
        help="Optional bit-shift coordinate quantization applied only to z5..z6 tiles",
    )
    parser.add_argument(
        "--max-place-rank-z5-z6",
        type=int,
        default=None,
        help="Optional maximum OpenMapTiles place rank for city/town labels at z5..z6",
    )
    parser.add_argument(
        "--drop-z6-parks",
        action="store_true",
        help="Drop park polygons at z6 if needed to stay well inside the 2.5 MiB ceiling",
    )
    parser.add_argument(
        "--workers",
        type=int,
        default=16,
        help="Concurrent tile fetch workers for live builds (default: 16)",
    )
    parser.add_argument(
        "--json",
        action="store_true",
        help="Emit machine-readable JSON verification summary",
    )
    args = parser.parse_args(argv)

    target = args.output.resolve()

    try:
        if args.verify:
            result = verify_world_overview_pmtiles(target, max_bytes=args.max_bytes)
        elif args.offline_fixture:
            write_offline_fixture_overview_pmtiles(target)
            result = verify_world_overview_pmtiles(target, max_bytes=args.max_bytes)
        else:
            _ensure_live_deps()
            manifest_path = args.manifest_out
            if manifest_path is None and target == DEFAULT_OUTPUT.resolve():
                manifest_path = DEFAULT_MANIFEST
            result = build_live_world_overview_pmtiles(
                target,
                cache_dir=args.cache_dir.resolve(),
                tilejson_url=args.tilejson_url,
                max_bytes=args.max_bytes,
                quantize_shift=args.quantize_shift,
                z5_z6_quantize_shift=args.z5_z6_quantize_shift,
                max_place_rank_z5_z6=args.max_place_rank_z5_z6,
                keep_parks_at_z6=not args.drop_z6_parks,
                workers=args.workers,
                manifest_out=manifest_path.resolve() if manifest_path is not None else None,
            )
    except OverviewBasemapError as exc:
        print(f"WORLD OVERVIEW PMTILES ERROR: {exc}", file=sys.stderr)
        return 1

    payload = {
        "path": str(result.path),
        "size_bytes": result.size_bytes,
        "size_mib": round(result.size_bytes / (1024 * 1024), 3),
        "max_bytes": result.max_bytes,
        "sha256": result.sha256,
        "min_zoom": result.min_zoom,
        "max_zoom": result.max_zoom,
        "bounds": list(result.bounds),
        "num_addressed_tiles": result.num_addressed_tiles,
        "num_tile_contents": result.num_tile_contents,
        "vector_layers": list(result.vector_layers),
        "attribution": result.attribution,
        "sample_tiles_verified": len(result.sample_tile_layers),
    }
    if args.json:
        print(json.dumps(payload, indent=2, ensure_ascii=False))
    else:
        print(
            f"world-overview PMTiles PASS: {result.path.name} "
            f"({result.size_bytes:,} B / {payload['size_mib']:.3f} MiB <= {result.max_bytes:,} B, "
            f"z{result.min_zoom}..z{result.max_zoom}, "
            f"addressed={result.num_addressed_tiles}, unique={result.num_tile_contents}, "
            f"layers={','.join(result.vector_layers)})"
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
