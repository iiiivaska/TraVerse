from __future__ import annotations

import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPT = REPO_ROOT / "scripts" / "check-elf-16kb.py"


def _build_synthetic_elf64(p_aligns: list[int], little_endian: bool = True) -> bytes:
    """Construct a minimal valid ELF64 binary with PT_LOAD segments of given p_align values."""
    endian = "<" if little_endian else ">"
    e_ident = bytearray(16)
    e_ident[0:4] = b"\x7fELF"
    e_ident[4] = 2  # ELFCLASS64
    e_ident[5] = 1 if little_endian else 2  # ELFDATA2LSB / ELFDATA2MSB
    e_ident[6] = 1  # EV_CURRENT

    e_ehsize = 64
    e_phentsize = 56
    e_phnum = len(p_aligns)
    e_phoff = e_ehsize

    header = struct.pack(
        f"{endian}16sHHIQQQIHHHHHH",
        bytes(e_ident),
        3,          # ET_DYN
        183,        # EM_AARCH64
        1,          # EV_CURRENT
        0,          # e_entry
        e_phoff,    # e_phoff
        0,          # e_shoff
        0,          # e_flags
        e_ehsize,   # e_ehsize
        e_phentsize,
        e_phnum,
        0,          # e_shentsize
        0,          # e_shnum
        0,          # e_shstrndx
    )

    phdrs = bytearray()
    for idx, align in enumerate(p_aligns):
        phdrs.extend(
            struct.pack(
                f"{endian}IIQQQQQQ",
                1,                  # PT_LOAD
                5 if idx == 0 else 6,  # PF_R|PF_X or PF_R|PF_W
                idx * 0x4000,       # p_offset
                idx * 0x4000,       # p_vaddr
                idx * 0x4000,       # p_paddr
                0x100,              # p_filesz
                0x100,              # p_memsz
                align,              # p_align
            )
        )
    return bytes(header) + bytes(phdrs)


def _build_synthetic_elf32() -> bytes:
    e_ident = bytearray(16)
    e_ident[0:4] = b"\x7fELF"
    e_ident[4] = 1  # ELFCLASS32
    e_ident[5] = 1  # ELFDATA2LSB
    e_ident[6] = 1
    return bytes(e_ident) + b"\x00" * 36


class TestCheckElf16Kb(unittest.TestCase):
    def _run(self, target: Path) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(SCRIPT), str(target)],
            capture_output=True,
            text=True,
            check=False,
        )

    def test_hypothesis_3_aligned_16kb_so_passes(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            so_path = Path(td) / "libtraverse_native_core.so"
            so_path.write_bytes(_build_synthetic_elf64([0x4000, 0x10000]))
            res = self._run(so_path)
            self.assertEqual(res.returncode, 0, msg=res.stdout + res.stderr)

    def test_hypothesis_3_unaligned_4kb_so_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            so_path = Path(td) / "libbad_4kb.so"
            so_path.write_bytes(_build_synthetic_elf64([0x4000, 0x1000]))
            res = self._run(so_path)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("0x1000", res.stderr + res.stdout)

    def test_hypothesis_3_apk_archive_pass_and_fail(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            good_apk = Path(td) / "app-release-good.apk"
            with zipfile.ZipFile(good_apk, "w") as zf:
                zf.writestr("lib/arm64-v8a/libtraverse_native_core.so", _build_synthetic_elf64([0x4000, 0x4000]))
                zf.writestr("lib/arm64-v8a/libmaplibre.so", _build_synthetic_elf64([0x4000]))
                zf.writestr("lib/armeabi-v7a/liblegacy32.so", _build_synthetic_elf32())
            res_good = self._run(good_apk)
            self.assertEqual(res_good.returncode, 0, msg=res_good.stdout + res_good.stderr)

            bad_apk = Path(td) / "app-release-bad.apk"
            with zipfile.ZipFile(bad_apk, "w") as zf:
                zf.writestr("lib/arm64-v8a/libtraverse_native_core.so", _build_synthetic_elf64([0x4000]))
                zf.writestr("lib/arm64-v8a/libbad_vendor.so", _build_synthetic_elf64([0x1000]))
            res_bad = self._run(bad_apk)
            self.assertNotEqual(res_bad.returncode, 0)
            self.assertIn("libbad_vendor.so", res_bad.stderr + res_bad.stdout)

    def test_truncated_elf64_fails_loudly(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            bad_so = Path(td) / "libcorrupt.so"
            bad_so.write_bytes(b"\x7fELF\x02\x01\x01" + b"\x00" * 10)
            res = self._run(bad_so)
            self.assertNotEqual(res.returncode, 0)


if __name__ == "__main__":
    unittest.main()
