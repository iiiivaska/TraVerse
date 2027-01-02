from __future__ import annotations

import hashlib
import io
import shutil
import struct
import subprocess
import threading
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


def _read_stream_bounded(stream: io.BufferedIOBase, max_bytes: int | None) -> bytes:
    if max_bytes is None:
        return stream.read()
    out = bytearray()
    chunk_size = 64 * 1024
    while True:
        chunk = stream.read(chunk_size)
        if not chunk:
            break
        out.extend(chunk)
        if len(out) > max_bytes:
            raise CodecError(f"Decompressed payload exceeds max limit ({max_bytes} bytes)")
    return bytes(out)


def _decompress_zstd_cli(zstd_bin: str, compressed: bytes, max_uncompressed_bytes: int | None) -> bytes:
    if max_uncompressed_bytes is None:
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
        return proc.stdout

    proc = subprocess.Popen(
        [zstd_bin, "-q", "-dc"],
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    assert proc.stdin is not None and proc.stdout is not None and proc.stderr is not None

    def _feed_stdin() -> None:
        try:
            proc.stdin.write(compressed)
        except OSError:
            pass
        finally:
            try:
                proc.stdin.close()
            except OSError:
                pass

    feeder = threading.Thread(target=_feed_stdin, daemon=True)
    feeder.start()
    out = bytearray()
    exceeded = False
    try:
        while True:
            chunk = proc.stdout.read(64 * 1024)
            if not chunk:
                break
            out.extend(chunk)
            if len(out) > max_uncompressed_bytes:
                exceeded = True
                proc.kill()
                break
    finally:
        proc.stdout.close()
        stderr_bytes = proc.stderr.read()
        proc.stderr.close()
        returncode = proc.wait()
        feeder.join(timeout=2.0)

    if exceeded:
        raise CodecError(f"Decompressed payload exceeds max limit ({max_uncompressed_bytes} bytes)")
    if returncode != 0:
        err = stderr_bytes.decode("utf-8", errors="replace").strip()
        raise CodecError(f"zstd CLI decompression failed: {err}")
    return bytes(out)


def decompress_bytes(compressed: bytes, *, max_uncompressed_bytes: int | None = None) -> tuple[bytes, str]:
    if max_uncompressed_bytes is not None:
        if isinstance(max_uncompressed_bytes, bool) or not isinstance(max_uncompressed_bytes, int) or max_uncompressed_bytes < 0:
            raise CodecError(f"Invalid max_uncompressed_bytes: {max_uncompressed_bytes!r}")
    if len(compressed) < 4:
        raise CodecError("Compressed payload too short")

    if compressed[:4] == ZSTD_MAGIC:
        zstd_mod = _try_import_zstandard()
        if zstd_mod is not None:
            try:
                if max_uncompressed_bytes is not None and hasattr(zstd_mod, "get_frame_parameters"):
                    params = zstd_mod.get_frame_parameters(compressed)
                    content_size = getattr(params, "content_size", -1)
                    if isinstance(content_size, int) and content_size >= 0 and content_size > max_uncompressed_bytes:
                        raise CodecError(
                            f"Decompressed payload exceeds max limit ({content_size} > {max_uncompressed_bytes} bytes)"
                        )
                dctx = zstd_mod.ZstdDecompressor()
                # INVARIANT: stream_reader handles zstd frames both with and without header content size
                with dctx.stream_reader(io.BytesIO(compressed)) as reader:
                    return _read_stream_bounded(reader, max_uncompressed_bytes), "zstd"
            except CodecError:
                raise
            except Exception as exc:
                raise CodecError(f"zstandard decompression failed: {exc}") from exc

        zstd_bin = _zstd_cli_path()
        if zstd_bin is not None:
            return _decompress_zstd_cli(zstd_bin, compressed, max_uncompressed_bytes), "zstd"

        raise CodecError("Cannot decompress zstd payload: neither python 'zstandard' nor 'zstd' CLI is available")

    if compressed[:4] == FALLBACK_MAGIC:
        if len(compressed) < 8:
            raise CodecError("Truncated zlib-fallback header")
        expected_len = struct.unpack("<I", compressed[4:8])[0]
        if max_uncompressed_bytes is not None and expected_len > max_uncompressed_bytes:
            raise CodecError(
                f"Decompressed payload exceeds max limit ({expected_len} > {max_uncompressed_bytes} bytes)"
            )
        try:
            if max_uncompressed_bytes is None:
                raw = zlib.decompress(compressed[8:])
            else:
                dobj = zlib.decompressobj()
                raw = dobj.decompress(compressed[8:], max_uncompressed_bytes + 1)
                if len(raw) > max_uncompressed_bytes or dobj.unconsumed_tail:
                    raise CodecError(f"Decompressed payload exceeds max limit ({max_uncompressed_bytes} bytes)")
                raw += dobj.flush()
                if len(raw) > max_uncompressed_bytes:
                    raise CodecError(f"Decompressed payload exceeds max limit ({max_uncompressed_bytes} bytes)")
        except CodecError:
            raise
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
