from __future__ import annotations

import hashlib
import json
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
BUILD_SCRIPT = REPO_ROOT / "scripts" / "build-android-valhalla-sdk.sh"


def _current_cache_key() -> str:
    return subprocess.run(
        [str(BUILD_SCRIPT), "--print-cache-key"],
        capture_output=True,
        text=True,
        check=True,
    ).stdout.strip()


def _write_valid_mock_sdk(sdk_dir: Path, cache_key: str | None = None) -> dict[str, object]:
    files = {
        "lib/libvalhalla.a": b"!<arch>\nmock-valhalla",
        "lib/libprotobuf-lite.a": b"!<arch>\nmock-protobuf-lite",
        "lib/liblz4.a": b"!<arch>\nmock-lz4",
        "lib/cmake/Valhalla/ValhallaConfig.cmake": b"set(Valhalla_FOUND TRUE)\n",
        "lib/cmake/Valhalla/ValhallaConfigVersion.cmake": b'set(PACKAGE_VERSION "3.9.3")\n',
        "include/valhalla/tyr/actor.h": b"#pragma once\n",
        "include/valhalla/valhalla.h": b"#pragma once\n",
        "include/valhalla/exceptions.h": b"#pragma once\n",
        "include/valhalla/midgard/logging.h": b"#pragma once\n",
        "include/boost/property_tree/json_parser.hpp": b"#pragma once\n",
    }
    archives: dict[str, dict[str, object]] = {}
    for rel, payload in files.items():
        path = sdk_dir / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(payload)
        if rel.endswith(".a"):
            archives[rel] = {
                "bytes": len(payload),
                "sha256": hashlib.sha256(payload).hexdigest(),
            }

    manifest: dict[str, object] = {
        "schema_version": 1,
        "cache_key": cache_key if cache_key is not None else _current_cache_key(),
        "valhalla_version": "3.9.3",
        "android_ndk_version": "28.0.13004108",
        "android_abi": "arm64-v8a",
        "android_stl": "c++_static",
        "visibility": "hidden",
        "embedded_tzdb": True,
        "archives": archives,
    }
    (sdk_dir / "SDK_MANIFEST.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    return manifest


class TestAndroidValhallaSdkScript(unittest.TestCase):
    def test_print_cache_key_is_deterministic_and_structured(self) -> None:
        first = subprocess.run(
            [str(BUILD_SCRIPT), "--print-cache-key"],
            capture_output=True,
            text=True,
            check=True,
        ).stdout.strip()
        second = subprocess.run(
            [str(BUILD_SCRIPT), "--print-cache-key"],
            capture_output=True,
            text=True,
            check=True,
        ).stdout.strip()
        self.assertEqual(first, second)
        self.assertRegex(first, r"^android-valhalla-sdk-v1-3\.9\.3-ndk28-arm64-v8a-[0-9a-f]{16}$")

    def test_verify_only_passes_for_valid_sdk_tree(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "sdk"
            _write_valid_mock_sdk(sdk_dir)
            proc = subprocess.run(
                [str(BUILD_SCRIPT), "--verify-only", "--output-dir", str(sdk_dir)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 0, proc.stderr)
            self.assertIn("Android Valhalla SDK verified", proc.stdout)

    def test_verify_only_rejects_wrong_stl_or_corrupt_archive_sha(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_bad_stl = Path(td) / "sdk-bad-stl"
            manifest = _write_valid_mock_sdk(sdk_bad_stl)
            manifest["android_stl"] = "c++_shared"
            (sdk_bad_stl / "SDK_MANIFEST.json").write_text(json.dumps(manifest), encoding="utf-8")
            proc_stl = subprocess.run(
                [str(BUILD_SCRIPT), "--verify-only", "--output-dir", str(sdk_bad_stl)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(proc_stl.returncode, 0)
            self.assertIn("android_stl", proc_stl.stderr)

            sdk_corrupt = Path(td) / "sdk-corrupt"
            _write_valid_mock_sdk(sdk_corrupt)
            (sdk_corrupt / "lib/libvalhalla.a").write_bytes(b"corrupted-bytes")
            proc_sha = subprocess.run(
                [str(BUILD_SCRIPT), "--verify-only", "--output-dir", str(sdk_corrupt)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(proc_sha.returncode, 0)
            self.assertIn("SHA-256 mismatch", proc_sha.stderr)

    def test_verify_only_rejects_missing_cmake_config(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "sdk-missing-cmake"
            _write_valid_mock_sdk(sdk_dir)
            (sdk_dir / "lib/cmake/Valhalla/ValhallaConfig.cmake").unlink()
            proc = subprocess.run(
                [str(BUILD_SCRIPT), "--verify-only", "--output-dir", str(sdk_dir)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(proc.returncode, 0)
            self.assertIn("ValhallaConfig.cmake", proc.stderr)

    def test_verify_only_rejects_stale_cache_key(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "sdk-stale-key"
            _write_valid_mock_sdk(sdk_dir, cache_key="android-valhalla-sdk-v1-3.9.3-ndk28-arm64-v8a-0000000000000000")
            proc = subprocess.run(
                [str(BUILD_SCRIPT), "--verify-only", "--output-dir", str(sdk_dir)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(proc.returncode, 0)
            self.assertIn("cache_key", proc.stderr)


if __name__ == "__main__":
    unittest.main()
