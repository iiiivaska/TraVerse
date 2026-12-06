from __future__ import annotations

import json
import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPT = REPO_ROOT / "scripts" / "stage-sdk-publish.py"


def _write(base: Path, rel: str, content: str) -> None:
    p = base / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _make_mini_monorepo(root: Path) -> None:
    # Copy real scripts so stage-sdk-publish can invoke them inside the isolated root,
    # or stage-sdk-publish resolves scripts relative to its own __file__.
    sdk = root / "packages" / "ride-recording-core"
    manifest = {
        "schema_version": 1,
        "sdk": "ride-recording-core",
        "target_repo": "iiiivaska/traverse-ride-recording-core",
        "visibility": "private",
        "license": "Proprietary-Internal-OpenSourceReady",
        "include": [
            "README.md",
            "API.md",
            "CHANGELOG.md",
            "LICENSE",
            "THIRD_PARTY_NOTICES.md",
            "publish-manifest.json",
            "include/",
            "fixtures/",
        ],
        "required_files": [
            "README.md",
            "API.md",
            "CHANGELOG.md",
            "LICENSE",
            "THIRD_PARTY_NOTICES.md",
            "fixtures/PROVENANCE.md",
            "include/tv_rec_core.h",
        ],
        "synthetic_bboxes": [
            {
                "name": "berlin-tiergarten-synthetic",
                "min_lat": 52.500,
                "max_lat": 52.530,
                "min_lon": 13.330,
                "max_lon": 13.390,
            }
        ],
    }
    _write(sdk, "publish-manifest.json", json.dumps(manifest, indent=2))
    for name in ("README.md", "API.md", "CHANGELOG.md", "LICENSE", "THIRD_PARTY_NOTICES.md"):
        _write(sdk, name, f"# {name}\n")
    _write(sdk, "include/tv_rec_core.h", "#pragma once\n")
    _write(sdk, "fixtures/PROVENANCE.md", "| `ok.gpx` | synthetic |\n")
    _write(
        sdk,
        "fixtures/ok.gpx",
        '<?xml version="1.0"?><gpx><trk><trkseg><trkpt lat="52.5150" lon="13.3550"/></trkseg></trk></gpx>\n',
    )
    # Internal file NOT in allowlist — must NOT be copied into staged tree
    _write(sdk, "INTERNAL_DRAFT.md", "Not for publication\n")


class TestStageSdkPublish(unittest.TestCase):
    def test_stages_only_allowlisted_files_and_passes_checks(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "repo"
            out_dir = Path(td) / "staged"
            _make_mini_monorepo(root)

            res = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT),
                    "--root",
                    str(root),
                    "--sdk",
                    "ride-recording-core",
                    "--output-dir",
                    str(out_dir),
                    "--dry-run",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(res.returncode, 0, msg=res.stdout + res.stderr)
            staged_sdk = out_dir / "ride-recording-core"
            self.assertTrue((staged_sdk / "include" / "tv_rec_core.h").is_file())
            self.assertFalse((staged_sdk / "INTERNAL_DRAFT.md").exists())

    def test_blocks_publish_when_secret_in_included_file(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "repo"
            _make_mini_monorepo(root)
            fake_aws = "AKIA" + "9X7M2K4P8Q3R5T6W"
            _write(root / "packages" / "ride-recording-core", "README.md", f"Leak: {fake_aws}\n")

            res = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT),
                    "--root",
                    str(root),
                    "--sdk",
                    "ride-recording-core",
                    "--dry-run",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("check-secrets", res.stderr + res.stdout)

    def test_blocks_publish_when_bad_coordinate_or_fuzz_crash_staged(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "repo"
            _make_mini_monorepo(root)
            _write(root / "packages" / "ride-recording-core", "fixtures/crash-deadbeef", "boom")

            res = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT),
                    "--root",
                    str(root),
                    "--sdk",
                    "ride-recording-core",
                    "--dry-run",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("check-sdk-fixtures", res.stderr + res.stdout)

    def test_blocks_publish_when_fit_coordinate_outside_bbox(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "repo"
            _make_mini_monorepo(root)
            sdk = root / "packages" / "ride-recording-core"
            # Build minimal FIT with Record(20) coordinate (10.0, 20.0) outside allowlisted bbox
            records = bytearray()
            records.extend(struct.pack("<BBBHB", 0x40, 0x00, 0x00, 20, 2))
            records.extend(struct.pack("<BBB", 0, 4, 0x85))
            records.extend(struct.pack("<BBB", 1, 4, 0x85))
            scale = float(1 << 31) / 180.0
            records.extend(struct.pack("<Bii", 0x00, int(round(10.0 * scale)), int(round(20.0 * scale))))
            header = struct.pack("<BBHI4sH", 14, 0x20, 2100, len(records), b".FIT", 0)
            (sdk / "fixtures" / "private_ride.fit").write_bytes(header + bytes(records) + b"\x00\x00")
            _write(sdk, "fixtures/PROVENANCE.md", "| `ok.gpx` | synthetic |\n| `private_ride.fit` | synthetic |\n")

            res = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT),
                    "--root",
                    str(root),
                    "--sdk",
                    "ride-recording-core",
                    "--dry-run",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("check-sdk-fixtures", res.stderr + res.stdout)

    def test_blocks_publish_when_zip_contains_gpx_outside_bbox(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "repo"
            _make_mini_monorepo(root)
            sdk = root / "packages" / "ride-recording-core"
            with zipfile.ZipFile(sdk / "fixtures" / "import.zip", "w") as zf:
                zf.writestr(
                    "track.gpx",
                    '<?xml version="1.0"?><gpx><trk><trkseg><trkpt lat="10.0" lon="20.0"/></trkseg></trk></gpx>',
                )
            _write(sdk, "fixtures/PROVENANCE.md", "| `ok.gpx` | synthetic |\n| `import.zip` | synthetic |\n")

            res = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT),
                    "--root",
                    str(root),
                    "--sdk",
                    "ride-recording-core",
                    "--dry-run",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("check-sdk-fixtures", res.stderr + res.stdout)

    def test_blocks_publish_when_zip_contains_secret_or_env(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "repo"
            _make_mini_monorepo(root)
            sdk = root / "packages" / "ride-recording-core"
            fake_aws = "AKIA" + "9X7M2K4P8Q3R5T6W"
            with zipfile.ZipFile(sdk / "fixtures" / "import.zip", "w") as zf:
                zf.writestr(".env", f"AWS_ACCESS_KEY_ID={fake_aws}\n")
            _write(sdk, "fixtures/PROVENANCE.md", "| `ok.gpx` | synthetic |\n| `import.zip` | synthetic |\n")

            res = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT),
                    "--root",
                    str(root),
                    "--sdk",
                    "ride-recording-core",
                    "--dry-run",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("check-secrets", res.stderr + res.stdout)

            # Also verify secret inside an innocent filename within the ZIP is caught
            with zipfile.ZipFile(sdk / "fixtures" / "import.zip", "w") as zf:
                zf.writestr("notes.txt", f"token={fake_aws}\n")
            res2 = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT),
                    "--root",
                    str(root),
                    "--sdk",
                    "ride-recording-core",
                    "--dry-run",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(res2.returncode, 0)
            self.assertIn("check-secrets", res2.stderr + res2.stdout)

    def test_blocks_publish_when_webp_has_gps_exif(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "repo"
            _make_mini_monorepo(root)
            sdk = root / "packages" / "ride-recording-core"
            tiff = b"II" + struct.pack("<HI", 42, 8) + struct.pack("<H", 1) + struct.pack("<HHII", 0x8825, 4, 1, 26) + struct.pack("<I", 0)
            exif_chunk = b"EXIF" + struct.pack("<I", len(tiff)) + tiff
            riff_body = b"WEBP" + exif_chunk
            (sdk / "fixtures" / "photo.webp").write_bytes(b"RIFF" + struct.pack("<I", len(riff_body)) + riff_body)
            _write(sdk, "fixtures/PROVENANCE.md", "| `ok.gpx` | synthetic |\n| `photo.webp` | synthetic |\n")

            res = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT),
                    "--root",
                    str(root),
                    "--sdk",
                    "ride-recording-core",
                    "--dry-run",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("check-sdk-fixtures", res.stderr + res.stdout)

    def test_supports_glob_includes_excludes_and_camel_case_target_repo(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td) / "repo"
            out_dir = Path(td) / "staged"
            sdk = root / "packages" / "design-system"
            manifest = {
                "schemaVersion": "1.0.0",
                "sdk": "design-system",
                "targetRepo": "iiiivaska/traverse-design-system",
                "include": ["README.md", "publish-manifest.json", "tokens/**"],
                "exclude": ["**/*.pyc", "**/.DS_Store"],
            }
            _write(sdk, "publish-manifest.json", json.dumps(manifest, indent=2))
            _write(sdk, "README.md", "# Design System\n")
            _write(sdk, "tokens/metrics.json", '{"spacing": 8}\n')
            _write(sdk, "tokens/.DS_Store", "junk")

            res = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT),
                    "--root",
                    str(root),
                    "--sdk",
                    "design-system",
                    "--output-dir",
                    str(out_dir),
                    "--dry-run",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(res.returncode, 0, msg=res.stdout + res.stderr)
            self.assertIn("iiiivaska/traverse-design-system", res.stdout)
            self.assertTrue((out_dir / "design-system" / "tokens" / "metrics.json").is_file())
            self.assertFalse((out_dir / "design-system" / "tokens" / ".DS_Store").exists())

    def test_real_repo_all_dry_run_passes(self) -> None:
        res = subprocess.run(
            [sys.executable, str(SCRIPT), "--root", str(REPO_ROOT), "--all", "--dry-run"],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(res.returncode, 0, msg=res.stdout + res.stderr)
        self.assertIn("ride-recording-core", res.stdout)
        self.assertIn("offline-routing-core", res.stdout)
        self.assertIn("map-fog-engine", res.stdout)


if __name__ == "__main__":
    unittest.main()
