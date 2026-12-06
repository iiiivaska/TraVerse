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


def _make_synthetic_fit(points: list[tuple[float, float]]) -> bytes:
    """Build a minimal valid binary FIT file with Record (global msg 20) lat/lon points."""
    # Definition message for local msg 0 -> global msg 20 (Record), little-endian, 2 sint32 fields:
    # field 0 = position_lat (sint32, base_type 0x85), field 1 = position_long (sint32, base_type 0x85)
    records = bytearray()
    records.extend(struct.pack("<BBBHB", 0x40, 0x00, 0x00, 20, 2))
    records.extend(struct.pack("<BBB", 0, 4, 0x85))  # field 0: position_lat
    records.extend(struct.pack("<BBB", 1, 4, 0x85))  # field 1: position_long

    scale = float(1 << 31) / 180.0
    for lat, lon in points:
        lat_semi = int(round(lat * scale))
        lon_semi = int(round(lon * scale))
        records.extend(struct.pack("<Bii", 0x00, lat_semi, lon_semi))

    header = struct.pack("<BBHI4sH", 14, 0x20, 2100, len(records), b".FIT", 0)
    crc = struct.pack("<H", 0)
    return header + bytes(records) + crc


def _make_tiff_with_gps_ifd() -> bytes:
    tiff = bytearray()
    tiff.extend(b"II")
    tiff.extend(struct.pack("<HI", 42, 8))  # magic 42, offset to IFD0 = 8
    tiff.extend(struct.pack("<H", 1))       # 1 directory entry
    tiff.extend(struct.pack("<HHII", 0x8825, 4, 1, 26))  # GPSInfo tag
    tiff.extend(struct.pack("<I", 0))       # next IFD offset = 0
    return bytes(tiff)


def _make_jpeg_with_gps_exif() -> bytes:
    """Create a minimal JPEG containing an Exif APP1 TIFF IFD with GPSInfo tag 0x8825."""
    payload = b"Exif\x00\x00" + _make_tiff_with_gps_ifd()
    app1 = b"\xff\xe1" + struct.pack(">H", len(payload) + 2) + payload
    return b"\xff\xd8" + app1 + b"\xff\xd9"


def _make_webp_with_gps_exif() -> bytes:
    """Create a minimal RIFF/WEBP container carrying an EXIF chunk with GPSInfo tag 0x8825."""
    exif_chunk_data = _make_tiff_with_gps_ifd()
    exif_chunk = b"EXIF" + struct.pack("<I", len(exif_chunk_data)) + exif_chunk_data
    if len(exif_chunk_data) % 2 == 1:
        exif_chunk += b"\x00"
    riff_body = b"WEBP" + exif_chunk
    return b"RIFF" + struct.pack("<I", len(riff_body)) + riff_body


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

    def test_webp_gps_exif_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "ride-recording-core"
            _make_valid_sdk(sdk_dir)
            (sdk_dir / "fixtures" / "photo.webp").write_bytes(_make_webp_with_gps_exif())
            _write(
                sdk_dir,
                "fixtures/PROVENANCE.md",
                "# Provenance\n| `synthetic.gpx` | ok |\n| `photo.webp` | ok |\n",
            )
            res = self._run_sdk(sdk_dir)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("GPS EXIF", res.stderr + res.stdout)

    def test_zip_with_synthetic_gpx_passes_and_outside_bbox_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "ride-recording-core"
            _make_valid_sdk(sdk_dir)
            zip_path = sdk_dir / "fixtures" / "import.zip"
            with zipfile.ZipFile(zip_path, "w") as zf:
                zf.writestr(
                    "nested/good.gpx",
                    '<?xml version="1.0"?><gpx><trk><trkseg><trkpt lat="52.5150" lon="13.3550"/></trkseg></trk></gpx>',
                )
            _write(
                sdk_dir,
                "fixtures/PROVENANCE.md",
                "# Provenance\n| `synthetic.gpx` | ok |\n| `import.zip` | synthetic |\n",
            )
            res_ok = self._run_sdk(sdk_dir)
            self.assertEqual(res_ok.returncode, 0, msg=res_ok.stdout + res_ok.stderr)

            with zipfile.ZipFile(zip_path, "w") as zf:
                zf.writestr(
                    "nested/private.gpx",
                    '<?xml version="1.0"?><gpx><trk><trkseg><trkpt lat="10.0" lon="20.0"/></trkseg></trk></gpx>',
                )
            res_bad = self._run_sdk(sdk_dir)
            self.assertNotEqual(res_bad.returncode, 0)
            self.assertIn("outside allowlisted synthetic_bboxes", res_bad.stderr + res_bad.stdout)

            with zipfile.ZipFile(zip_path, "w") as zf:
                zf.writestr("nested/private.fit", _make_synthetic_fit([(10.0, 20.0)]))
            res_fit_bad = self._run_sdk(sdk_dir)
            self.assertNotEqual(res_fit_bad.returncode, 0)
            self.assertIn("outside allowlisted synthetic_bboxes", res_fit_bad.stderr + res_fit_bad.stdout)

    def test_publishignore_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "ride-recording-core"
            _make_valid_sdk(sdk_dir)
            _write(sdk_dir, ".publishignore", "secret.txt\n")
            res = self._run_sdk(sdk_dir)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn(".publishignore", res.stderr + res.stdout)

    def test_fit_inside_synthetic_bbox_passes(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "ride-recording-core"
            _make_valid_sdk(sdk_dir)
            (sdk_dir / "fixtures" / "synthetic.fit").write_bytes(
                _make_synthetic_fit([(52.5150, 13.3550), (52.5160, 13.3600)])
            )
            _write(
                sdk_dir,
                "fixtures/PROVENANCE.md",
                "# Provenance\n| `synthetic.gpx` | ok |\n| `synthetic.fit` | synthetic |\n",
            )
            res = self._run_sdk(sdk_dir)
            self.assertEqual(res.returncode, 0, msg=res.stdout + res.stderr)

    def test_fit_outside_synthetic_bbox_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "ride-recording-core"
            _make_valid_sdk(sdk_dir)
            (sdk_dir / "fixtures" / "leaked_real.fit").write_bytes(
                _make_synthetic_fit([(10.0, 20.0)])
            )
            _write(
                sdk_dir,
                "fixtures/PROVENANCE.md",
                "# Provenance\n| `synthetic.gpx` | ok |\n| `leaked_real.fit` | synthetic |\n",
            )
            res = self._run_sdk(sdk_dir)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("outside allowlisted synthetic_bboxes", res.stderr + res.stdout)

    def test_fit_corrupt_or_truncated_fails_closed(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk_dir = Path(td) / "ride-recording-core"
            _make_valid_sdk(sdk_dir)
            (sdk_dir / "fixtures" / "corrupt.fit").write_bytes(b"NOT_A_VALID_FIT_BINARY")
            _write(
                sdk_dir,
                "fixtures/PROVENANCE.md",
                "# Provenance\n| `synthetic.gpx` | ok |\n| `corrupt.fit` | synthetic |\n",
            )
            res = self._run_sdk(sdk_dir)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("FIT", res.stderr + res.stdout)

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
