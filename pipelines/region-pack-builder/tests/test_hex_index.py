from __future__ import annotations

import io
import struct
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

_PIPELINE_ROOT = str(Path(__file__).resolve().parents[1])
if _PIPELINE_ROOT not in sys.path:
    sys.path.insert(0, _PIPELINE_ROOT)

from region_pack_builder.codec import compress_bytes, decompress_bytes
from region_pack_builder.hex_index import (
    HEX_INDEX_FORMAT_VERSION,
    HEX_INDEX_MAGIC,
    HexIndexError,
    HexRecord,
    is_valid_h3_res10_index,
    make_synthetic_h3_res10_index,
    pack_hex_index,
    validate_hex_index,
)


class TestHexIndexPackerAndValidator(unittest.TestCase):
    def test_h3_res10_bit_validator_accepts_valid_and_rejects_wrong_res_or_corrupt(self) -> None:
        valid_cell = 0x8A1F1D488007FFF
        self.assertTrue(is_valid_h3_res10_index(valid_cell))
        self.assertTrue(is_valid_h3_res10_index(make_synthetic_h3_res10_index(base_cell=15, seq=42)))

        res9_cell = 0x891F1D48803FFFF
        self.assertFalse(is_valid_h3_res10_index(res9_cell))
        self.assertFalse(is_valid_h3_res10_index(0))
        bad_base_cell = (1 << 59) | (10 << 52) | (125 << 45) | 0x7FFF
        self.assertFalse(is_valid_h3_res10_index(bad_base_cell))
        bad_unused_digits = valid_cell & ~0x7
        self.assertFalse(is_valid_h3_res10_index(bad_unused_digits))

    def test_pack_is_deterministic_independent_of_input_order_and_computes_dem_stats(self) -> None:
        r1 = HexRecord(h3_index=make_synthetic_h3_res10_index(15, 1), elevation_m=34, surface_class=1, rideable_flags=3)
        r2 = HexRecord(h3_index=make_synthetic_h3_res10_index(15, 2), elevation_m=52, surface_class=2, rideable_flags=1)
        r3 = HexRecord(h3_index=make_synthetic_h3_res10_index(15, 3), elevation_m=64, surface_class=1, rideable_flags=5)

        with tempfile.TemporaryDirectory() as tmp:
            p1 = Path(tmp) / "hex_a.bin.zst"
            p2 = Path(tmp) / "hex_b.bin.zst"
            s1 = pack_hex_index([r3, r1, r2], p1)
            s2 = pack_hex_index([r2, r3, r1], p2)

            self.assertEqual(p1.read_bytes(), p2.read_bytes())
            self.assertEqual(s1.compressed_sha256, s2.compressed_sha256)
            self.assertEqual(s1.uncompressed_sha256, s2.uncompressed_sha256)
            self.assertEqual(s1.format_version, HEX_INDEX_FORMAT_VERSION)
            self.assertEqual(s1.hex_count, 3)
            self.assertEqual(s1.dem_min_elevation_m, 34)
            self.assertEqual(s1.dem_max_elevation_m, 64)
            self.assertEqual(s1.dem_mean_elevation_cm, 5000)

            validated = validate_hex_index(p1)
            self.assertEqual(validated.uncompressed_sha256, s1.uncompressed_sha256)
            self.assertEqual(validated.payload_crc32, s1.payload_crc32)
            self.assertEqual(validated.hex_count, 3)

    def test_zlib_fallback_codec_round_trips_cleanly(self) -> None:
        records = [
            HexRecord(h3_index=make_synthetic_h3_res10_index(20, i), elevation_m=100 + i)
            for i in range(5)
        ]
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "hex_fallback.bin.zst"
            summary = pack_hex_index(records, out, codec_prefer="zlib-fallback")
            self.assertEqual(summary.compression_codec, "zlib-fallback")
            validated = validate_hex_index(out)
            self.assertEqual(validated.compression_codec, "zlib-fallback")
            self.assertEqual(validated.hex_count, 5)

    def test_rejects_missing_dem_out_of_range_dem_duplicates_and_corrupt_crc(self) -> None:
        h1 = make_synthetic_h3_res10_index(15, 10)
        with self.assertRaises(HexIndexError):
            HexRecord.from_dict({"h3_index": hex(h1)[2:]})
        with self.assertRaises(HexIndexError):
            HexRecord.from_dict({"h3_index": hex(h1)[2:], "elevation_m": float("nan")})
        with self.assertRaises(HexIndexError):
            HexRecord.from_dict({"h3_index": hex(h1)[2:], "elevation_m": 50, "surface_class": True})
        with self.assertRaises(HexIndexError):
            HexRecord(h3_index=h1, elevation_m=-600)
        with self.assertRaises(HexIndexError):
            HexRecord(h3_index=h1, elevation_m=9500)

        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "dup.bin.zst"
            with self.assertRaises(HexIndexError):
                pack_hex_index([HexRecord(h1, 50), HexRecord(h1, 60)], out)
            with self.assertRaises(HexIndexError):
                pack_hex_index([], out)

            good = Path(tmp) / "good.bin.zst"
            pack_hex_index([HexRecord(h1, 50)], good)
            raw, codec = decompress_bytes(good.read_bytes())

            mut_crc = bytearray(raw)
            mut_crc[-1] ^= 0xFF
            bad_crc_bytes, _ = compress_bytes(bytes(mut_crc), prefer=codec)
            bad_crc = Path(tmp) / "bad_crc.bin.zst"
            bad_crc.write_bytes(bad_crc_bytes)
            with self.assertRaises(HexIndexError):
                validate_hex_index(bad_crc)

            mut_ver = bytearray(raw)
            struct.pack_into("<H", mut_ver, 4, 99)
            bad_ver_bytes, _ = compress_bytes(bytes(mut_ver), prefer=codec)
            bad_ver = Path(tmp) / "bad_ver.bin.zst"
            bad_ver.write_bytes(bad_ver_bytes)
            with self.assertRaises(HexIndexError):
                validate_hex_index(bad_ver)

            mut_magic = b"XXXX" + raw[4:]
            bad_magic_bytes, _ = compress_bytes(mut_magic, prefer=codec)
            bad_magic = Path(tmp) / "bad_magic.bin.zst"
            bad_magic.write_bytes(bad_magic_bytes)
            with self.assertRaises(HexIndexError):
                validate_hex_index(bad_magic)
            self.assertEqual(HEX_INDEX_MAGIC, b"TVHX")

    def test_zstd_decompress_uses_streaming_reader_for_sizeless_cli_frames(self) -> None:
        raw_payload = b"TVHX-STREAM-TEST" * 16
        compressed, codec = compress_bytes(raw_payload, prefer="auto")
        if codec != "zstd":
            self.skipTest("zstd not available")

        def _fake_stream_reader(bio: io.BytesIO) -> io.BytesIO:
            with mock.patch("region_pack_builder.codec._try_import_zstandard", return_value=None):
                out, _ = decompress_bytes(bio.read())
            return io.BytesIO(out)

        fake_mod = mock.Mock()
        fake_mod.ZstdDecompressor.return_value = mock.Mock(
            decompress=mock.Mock(side_effect=AssertionError("must use stream_reader")),
            stream_reader=_fake_stream_reader,
        )
        with mock.patch("region_pack_builder.codec._try_import_zstandard", return_value=fake_mod):
            decoded, used_codec = decompress_bytes(compressed)
        self.assertEqual(used_codec, "zstd")
        self.assertEqual(decoded, raw_payload)


if __name__ == "__main__":
    unittest.main()
