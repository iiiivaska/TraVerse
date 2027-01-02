#!/usr/bin/env python3
"""Build and validate a Moscow Region Pack from config (default: moscow-center)."""

import argparse
import fcntl
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path
from importlib.metadata import PackageNotFoundError, version

ROOT = Path(__file__).resolve().parents[1]
PIPELINE = ROOT / "pipelines/region-pack-builder"
sys.path.insert(0, str(PIPELINE))
from region_pack_builder.epoch import (
    DEFAULT_GRAPH_LUA_PATH,
    parse_hex_denominator_version,
    sha256_file,
)
from region_pack_builder.pipeline import compute_pack_content_version
from region_pack_builder.pre2014_borders import (
    Pre2014BorderError,
    config_requires_planetiler,
    validate_pack_config,
)
from region_pack_builder.routing_tar import CanonicalTile, owned_l2_tiles_for_bbox

FIXTURE = PIPELINE / "tests/fixtures/moscow/inputs.zip"
DEFAULT_CONFIG = PIPELINE / "config/moscow-center.json"
OUTPUT_ROOT = ROOT / "build/test-packs"
OUTPUT = OUTPUT_ROOT / "ru-mow-moscow-center"


def live_preparer():
    requirements = PIPELINE / "requirements-moscow-live.txt"
    try:
        for pin in requirements.read_text().splitlines():
            package, expected = pin.split("==")
            if version(package) != expected:
                raise ImportError(f"Live build requires {pin}")
        from region_pack_builder.moscow_live import prepare
    except (PackageNotFoundError, ImportError) as exc:
        uv = shutil.which("uv")
        if not uv or os.environ.get("TRAVERSE_MOSCOW_ENV"):
            raise SystemExit(
                f"Live inputs need Python 3.12+ and requirements-moscow-live.txt ({exc})"
            )
        os.execve(
            uv,
            [
                uv,
                "run",
                "--no-project",
                "--python",
                "3.12",
                "--with-requirements",
                str(requirements),
                "python",
                *sys.argv,
            ],
            dict(os.environ, TRAVERSE_MOSCOW_ENV="1"),
        )
    return prepare


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group()
    source.add_argument("--source", choices=["live"], default="live")
    source.add_argument("--offline-fixture", action="store_true")
    parser.add_argument(
        "--config",
        type=Path,
        default=DEFAULT_CONFIG,
        help="Path to pack JSON config (default: pipelines/region-pack-builder/config/moscow-center.json)",
    )
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=None,
        help="Destination pack directory (default: build/test-packs/<pack_id>)",
    )
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=OUTPUT_ROOT / ".moscow-cache",
    )
    parser.add_argument(
        "--basemap-source",
        choices=("openfreemap", "planetiler"),
        default="openfreemap",
        help="Vector basemap backend (default: openfreemap; use planetiler for bulk pre-2014 regional builds)",
    )
    parser.add_argument(
        "--planetiler-jar",
        type=Path,
        default=None,
        help="Optional path to planetiler.jar (default: ~/.cache/traverse-pack-builder/bin/planetiler.jar)",
    )
    parser.add_argument(
        "--java-bin",
        type=Path,
        default=None,
        help="Optional path to Java 25+ binary for --basemap-source planetiler",
    )
    parser.add_argument(
        "--areas-input-json",
        type=Path,
        default=None,
        help="Optional JSON file of district/park area records for artifacts.areas_index_json_zst",
    )
    parser.add_argument(
        "--strict-pre2014",
        action="store_true",
        help="Run cli.py validate --strict-pre2014 (including intermediate clipped roads.osm.pbf in live mode)",
    )
    args = parser.parse_args()
    config_path = args.config.resolve()
    config = json.loads(config_path.read_text(encoding="utf-8"))
    validate_pack_config(config)
    if not args.offline_fixture and args.basemap_source == "openfreemap":
        needs_planetiler, reason = config_requires_planetiler(config)
        if needs_planetiler:
            raise Pre2014BorderError(
                f"Pack {config.get('pack_id')!r} requires --basemap-source planetiler ({reason}); "
                "openfreemap bbox-only extraction is forbidden on .poly-clipped or border-adjacent packs"
            )
    prepare = None if args.offline_fixture else live_preparer()
    output = (args.output_dir if args.output_dir is not None else OUTPUT_ROOT / config["pack_id"]).resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent, prefix=".moscow-build-") as tmp:
        work = Path(tmp)
        if args.offline_fixture:
            if "fixture_osm_sha256" not in config or "fixture_graph_lua_sha256" not in config:
                raise ValueError(
                    f"--offline-fixture requires fixture SHA-256 keys in config: {config_path}"
                )
            with zipfile.ZipFile(FIXTURE) as archive:
                archive.extractall(work)
            timestamp, fingerprint = (
                "2026-12-05T00:00:00Z",
                config["fixture_osm_sha256"],
            )
            mode = "fixture"
            if (
                sha256_file(DEFAULT_GRAPH_LUA_PATH)
                != config["fixture_graph_lua_sha256"]
            ):
                raise ValueError(
                    "Rebuild Moscow fixture tiles for the current graph.lua"
                )
        else:
            timestamp, fingerprint = prepare(
                config,
                args.cache_dir.resolve(),
                work,
                basemap_source=args.basemap_source,
                planetiler_jar=args.planetiler_jar,
                java_bin=args.java_bin,
                config_base_dir=config_path.parent,
            )
            mode = "live"
        tiles = sorted((work / "tiles").rglob("*.gph"))
        graph_digest = hashlib.sha256(
            "".join(sha256_file(tile) for tile in tiles).encode()
        ).hexdigest()
        hex_denominator_version = parse_hex_denominator_version(
            config.get("hex_denominator_version", timestamp[:10])
        )
        areas_input_path = (
            args.areas_input_json.resolve()
            if args.areas_input_json is not None
            else (work / "areas.json" if (work / "areas.json").is_file() else None)
        )
        areas_input_sha256 = sha256_file(areas_input_path) if areas_input_path is not None else None
        content_version = compute_pack_content_version(
            graph_digest=graph_digest,
            basemap_sha256=sha256_file(work / "basemap.pmtiles"),
            hex_input_sha256=sha256_file(work / "hex.json"),
            osm_snapshot_sha256=fingerprint,
            graph_lua_sha256=sha256_file(DEFAULT_GRAPH_LUA_PATH),
            hex_denominator_version=hex_denominator_version,
            areas_input_sha256=areas_input_sha256,
        )
        epoch = {
            "epoch_name": f"{config['epoch_name']}-{mode}",
            "osm_snapshot_timestamp": timestamp,
            "osm_snapshot_sha256": fingerprint,
            "valhalla_version": "3.9.3",
            "valhalla_graph_schema_version": "3.9",
            "h3_library_version": "4.5.1",
            "hex_denominator_version": hex_denominator_version,
            "build_params": {
                "bbox": config["bbox"],
                "tiles_sha256": graph_digest,
                "use_elevation": False,
                "concurrency": 1,
                "shortcuts": False,
            },
        }
        (work / "epoch.json").write_text(json.dumps(epoch))
        available_l2 = [
            ct.tile_id
            for tile in tiles
            if (ct := CanonicalTile.from_rel_path(tile.relative_to(work / "tiles").as_posix())).level == 2
        ]
        owned = owned_l2_tiles_for_bbox(
            config["bbox"],
            available_l2_tile_ids=available_l2,
            allow_intersecting_fallback=True,
        )
        bundle = work / "bundle"
        cli = [sys.executable, str(PIPELINE / "cli.py")]
        subprocess.run(
            cli
            + [
                "build",
                "--pack-id",
                config["pack_id"],
                "--pack-version",
                f"{timestamp[:10]}.{mode}.{content_version}",
                "--bbox",
                ",".join(map(str, config["bbox"])),
                "--epoch-config",
                work / "epoch.json",
                "--tiles-dir",
                work / "tiles",
                "--owned-l2-tiles",
                ",".join(map(str, owned)),
                "--basemap-pmtiles",
                work / "basemap.pmtiles",
                "--hex-input-json",
                work / "hex.json",
                "--output-dir",
                bundle,
            ]
            + (["--areas-input-json", str(areas_input_path)] if areas_input_path is not None else [])
            + ([] if args.offline_fixture else ["--codec", "zstd"]),
            check=True,
        )
        validate_cmd = cli + ["validate", "--pack-dir", bundle]
        if args.strict_pre2014:
            validate_cmd.append("--strict-pre2014")
            if not args.offline_fixture and (work / "roads.osm.pbf").is_file():
                validate_cmd.extend(["--roads-pbf", str(work / "roads.osm.pbf")])
        subprocess.run(validate_cmd, check=True)
        output.mkdir(exist_ok=True)
        fd = os.open(output, os.O_RDONLY)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX)
            for artifact in sorted(
                bundle.iterdir(), key=lambda p: p.name == "manifest.json"
            ):
                os.replace(artifact, output / artifact.name)
        finally:
            os.close(fd)
        print(output)


if __name__ == "__main__":
    main()
