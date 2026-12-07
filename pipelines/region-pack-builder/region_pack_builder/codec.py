from __future__ import annotations

import hashlib
import io
import shutil
import struct
import subprocess
import zlib
from pathlib import Path

ZSTD_MAGIC = b"\x28\xb5\x2f\xfd"
FALLBACK_MAGIC = b"TVZ1"


class CodecError(ValueError):
    pass


def _try_import_zstandard():
    try:
        import zstandard  # type: ignore[import-not-found]
        return zstandard
    except ImportError:
        return None


def _zstd_cli_path() -> str | None:
    return shutil.which("zstd")


def compress_bytes(data: bytes, *, level: int = 15, prefer: str = "auto") -> tuple[bytes, str]:
    if prefer not in ("auto", "zstd", "zlib-fallback"):
        raise CodecError(f"Unsupported compression codec preference: {prefer!r}")
    if level < 1 or level > 19:
        raise CodecError(f"Compression level out of range [1, 19]: {level}")

    if prefer in ("auto", "zstd"):
        zstd_mod = _try_import_zstandard()
        if zstd_mod is not None:
            # INVARIANT: single-threaded zstd guarantees bit-for-bit identical frames across hosts
            cctx = zstd_mod.ZstdCompressor(level=level, threads=1, write_content_size=True, write_checksum=True)
            return cctx.compress(data), "zstd"

        zstd_bin = _zstd_cli_path()
        if zstd_bin is not None:
            proc = subprocess.run(
                [zstd_bin, "-q", "-c", f"-{level}", "-T1", f"--stream-size={len(data)}"],
                input=data,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                check=False,
            )
            if proc.returncode != 0:
                err = proc.stderr.decode("utf-8", errors="replace").strip()
                raise CodecError(f"zstd CLI compression failed: {err}")
            return proc.stdout, "zstd"

        if prefer == "zstd":
            raise CodecError("zstd requested but neither python 'zstandard' nor 'zstd' CLI is available")

    payload = zlib.compress(data, level=9)
    framed = FALLBACK_MAGIC + struct.pack("<I", len(data)) + payload
    return framed, "zlib-fallback"


def decompress_bytes(compressed: bytes) -> tuple[bytes, str]:
    if len(compressed) < 4:
        raise CodecError("Compressed payload too short")

    if compressed[:4] == ZSTD_MAGIC:
        zstd_mod = _try_import_zstandard()
        if zstd_mod is not None:
            try:
                dctx = zstd_mod.ZstdDecompressor()
                # INVARIANT: stream_reader handles zstd frames both with and without header content size
                with dctx.stream_reader(io.BytesIO(compressed)) as reader:
                    return reader.read(), "zstd"
            except Exception as exc:
                raise CodecError(f"zstandard decompression failed: {exc}") from exc

        zstd_bin = _zstd_cli_path()
        if zstd_bin is not None:
            proc = subprocess.run(
                [zstd_bin, "-q", "-dc"],
                input=compressed,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                check=False,
            )
            if proc.returncode != 0:
                err = proc.stderr.decode("utf-8", errors="replace").strip()
                raise CodecError(f"zstd CLI decompression failed: {err}")
            return proc.stdout, "zstd"

        raise CodecError("Cannot decompress zstd payload: neither python 'zstandard' nor 'zstd' CLI is available")

    if compressed[:4] == FALLBACK_MAGIC:
        if len(compressed) < 8:
            raise CodecError("Truncated zlib-fallback header")
        expected_len = struct.unpack("<I", compressed[4:8])[0]
        try:
            raw = zlib.decompress(compressed[8:])
        except zlib.error as exc:
            raise CodecError(f"Corrupt zlib-fallback stream: {exc}") from exc
        if len(raw) != expected_len:
            raise CodecError(f"zlib-fallback length mismatch: expected {expected_len}, got {len(raw)}")
        return raw, "zlib-fallback"

    raise CodecError(f"Unrecognized compressed stream magic: {compressed[:4]!r}")


def compress_file(src_path: Path, dst_path: Path, *, level: int = 15, prefer: str = "auto") -> tuple[int, str, str]:
    raw = src_path.read_bytes()
    compressed, codec_name = compress_bytes(raw, level=level, prefer=prefer)
    dst_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = dst_path.with_suffix(dst_path.suffix + ".tmp")
    tmp_path.write_bytes(compressed)
    tmp_path.replace(dst_path)
    return len(compressed), hashlib.sha256(compressed).hexdigest(), codec_name
