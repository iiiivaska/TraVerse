from __future__ import annotations

import json
import struct
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPT = REPO_ROOT / "scripts" / "check-sdk-fixtures.py"


def _write(base: Path, rel: str, content: str) -> None:
    p = base / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _make_valid_sdk(sdk_dir: Path) -> None:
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
            "fixtures/",
        ],
        "required_files": [
            "README.md",
            "API.md",
            "CHANGELOG.md",
            "LICENSE",
            "THIRD_PARTY_NOTICES.md",
            "fixtures/PROVENANCE.md",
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
    _write(sdk_dir, "publish-manifest.json", json.dumps(manifest, indent=2))
    for name in ("README.md", "API.md", "CHANGELOG.md", "LICENSE", "THIRD_PARTY_NOTICES.md"):
        _write(sdk_dir, name, f"# {name}\n")
    _write(
        sdk_dir,
        "fixtures/PROVENANCE.md",
        "# Provenance\n| `synthetic.gpx` | Procedural | Berlin Tiergarten |\n",
    )
    _write(
        sdk_dir,
        "fixtures/synthetic.gpx",
        '<?xml version="1.0"?><gpx><trk><trkseg><trkpt lat="52.5150" lon="13.3550"/></trkseg></trk></gpx>\n',
    )


def _make_jpeg_with_gps_exif() -> bytes:
    """Create a minimal JPEG containing an Exif APP1 TIFF IFD with GPSInfo tag 0x8825."""
    # Little-endian TIFF header + IFD0 with 1 entry: tag 0x8825 (GPSInfoIFDPointer)
    tiff = bytearray()
    tiff.extend(b"II")
    tiff.extend(struct.pack("<HI", 42, 8))  # magic 42, offset to IFD0 = 8
    tiff.extend(struct.pack("<H", 1))       # 1 directory entry
    tiff.extend(struct.pack("<HHII", 0x8825, 4, 1, 26))  # GPSInfo tag
    tiff.extend(struct.pack("<I", 0))       # next IFD offset = 0

    payload = b"Exif\x00\x00" + bytes(tiff)
    app1 = b"\xff\xe1" + struct.pack(">H", len(payload) + 2) + payload
    return b"\xff\xd8" + app1 + b"\xff\xd9"


class TestCheckSdkFixtures(unittest.TestCase):
    def _run_sdk(self, sdk_dir: Path) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(SCRIPT), "--sdk-dir", str(sdk_dir)],
            capture_output=True,
            text=True,
            check=False,
        )

    def test_valid_sdk_passes(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "ride-recording-core"
            _make_valid_sdk(sdk_dir)
            res = self._run_sdk(sdk_dir)
            self.assertEqual(res.returncode, 0, msg=res.stdout + res.stderr)

    def test_hypothesis_4_gpx_outside_synthetic_bbox_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "ride-recording-core"
            _make_valid_sdk(sdk_dir)
            _write(
                sdk_dir,
                "fixtures/synthetic.gpx",
                '<?xml version="1.0"?><gpx><trk><trkseg><trkpt lat="55.7558" lon="37.6173"/></trkseg></trk></gpx>\n',
            )
            res = self._run_sdk(sdk_dir)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("55.7558", res.stderr + res.stdout)

    def test_hypothesis_4_libfuzzer_crash_artifact_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "ride-recording-core"
            _make_valid_sdk(sdk_dir)
            _write(sdk_dir, "fixtures/crash-deadbeef", "raw fuzz payload")
            res = self._run_sdk(sdk_dir)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("crash-deadbeef", res.stderr + res.stdout)

    def test_unregistered_fixture_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "ride-recording-core"
            _make_valid_sdk(sdk_dir)
            _write(
                sdk_dir,
                "fixtures/unlisted.json",
                json.dumps({"lat": 52.515, "lon": 13.355}),
            )
            res = self._run_sdk(sdk_dir)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("PROVENANCE.md", res.stderr + res.stdout)

    def test_jpeg_gps_exif_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "ride-recording-core"
            _make_valid_sdk(sdk_dir)
            img = sdk_dir / "fixtures" / "photo.jpg"
            img.write_bytes(_make_jpeg_with_gps_exif())
            _write(
                sdk_dir,
                "fixtures/PROVENANCE.md",
                "# Provenance\n| `synthetic.gpx` | ok |\n| `photo.jpg` | ok |\n",
            )
            res = self._run_sdk(sdk_dir)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("GPS EXIF", res.stderr + res.stdout)

    def test_publishignore_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "ride-recording-core"
            _make_valid_sdk(sdk_dir)
            _write(sdk_dir, ".publishignore", "secret.txt\n")
            res = self._run_sdk(sdk_dir)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn(".publishignore", res.stderr + res.stdout)

    def test_real_repo_passes(self) -> None:
        res = subprocess.run(
            [sys.executable, str(SCRIPT), "--root", str(REPO_ROOT)],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(res.returncode, 0, msg=res.stdout + res.stderr)


if __name__ == "__main__":
    unittest.main()
