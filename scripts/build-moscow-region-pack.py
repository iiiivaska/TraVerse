#!/usr/bin/env python3
"""Build and validate the Moscow-center test Region Pack."""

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
from region_pack_builder.epoch import DEFAULT_GRAPH_LUA_PATH, sha256_file
from region_pack_builder.routing_tar import CanonicalTile, owned_l2_tiles_for_bbox

FIXTURE = PIPELINE / "tests/fixtures/moscow/inputs.zip"
OUTPUT = ROOT / "build/test-packs/ru-mow-moscow-center"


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
    parser.add_argument("--output-dir", type=Path, default=OUTPUT)
    parser.add_argument(
        "--cache-dir", type=Path, default=OUTPUT.parent / ".moscow-cache"
    )
    args = parser.parse_args()
    config = json.loads((PIPELINE / "config/moscow-center.json").read_text())
    prepare = None if args.offline_fixture else live_preparer()
    output = args.output_dir.resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent, prefix=".moscow-build-") as tmp:
        work = Path(tmp)
        if args.offline_fixture:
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
            timestamp, fingerprint = prepare(config, args.cache_dir.resolve(), work)
            mode = "live"
        tiles = sorted((work / "tiles").rglob("*.gph"))
        graph_digest = hashlib.sha256(
            "".join(sha256_file(tile) for tile in tiles).encode()
        ).hexdigest()
        inputs = [
            graph_digest,
            sha256_file(work / "basemap.pmtiles"),
            sha256_file(work / "hex.json"),
            fingerprint,
            sha256_file(DEFAULT_GRAPH_LUA_PATH),
        ]
        content_version = hashlib.sha256("".join(inputs).encode()).hexdigest()[:12]
        epoch = {
            "epoch_name": f"{config['epoch_name']}-{mode}",
            "osm_snapshot_timestamp": timestamp,
            "osm_snapshot_sha256": fingerprint,
            "valhalla_version": "3.9.3",
            "valhalla_graph_schema_version": "3.9",
            "h3_library_version": "4.5.1",
            "hex_denominator_version": "1",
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
            + ([] if args.offline_fixture else ["--codec", "zstd"]),
            check=True,
        )
        subprocess.run(cli + ["validate", "--pack-dir", bundle], check=True)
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
