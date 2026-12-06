#!/usr/bin/env python3
"""Gate 3: Pure-Python ELF64 16 KB PT_LOAD alignment checker (.so, .apk, .aab, .aar).

Enforces ADR-001 §7 item 3 and ADR-005 §6 (Gate 3):
- Parses ELF64 program headers in pure Python 3.9+ stdlib (runs identically on macOS
  and Linux without requiring readelf/llvm-readobj).
- Asserts every PT_LOAD segment in every 64-bit ELF shared object has
  `p_align >= 0x4000` (16384 bytes) and `p_align % 0x4000 == 0`.
- Supports standalone `.so` files, directories containing `.so` files, and
  `.apk` / `.aab` / `.aar` / `.zip` archives.
"""

from __future__ import annotations

import argparse
import struct
import sys
import zipfile
from pathlib import Path
from typing import List, Tuple

ELF_MAGIC = b"\x7fELF"
ELFCLASS32 = 1
ELFCLASS64 = 2
ELFDATA2LSB = 1
ELFDATA2MSB = 2
PT_LOAD = 1
MIN_PAGE_ALIGNMENT = 0x4000  # 16 KB (Google Play requirement)
ARCHIVE_SUFFIXES = {".apk", ".aab", ".aar", ".zip"}


def inspect_elf_bytes(data: bytes, label: str) -> Tuple[List[str], int]:
    """Inspect ELF bytes; returns (errors, checked_pt_load_segments).

    32-bit ELF binaries (ELFCLASS32) are skipped cleanly with 0 errors because
    the 16 KB page-size mandate applies strictly to 64-bit ABIs.
    """
    if len(data) < 16 or data[:4] != ELF_MAGIC:
        return [f"{label}: not a valid ELF binary"], 0

    ei_class = data[4]
    ei_data = data[5]

    if ei_class == ELFCLASS32:
        return [], 0
    if ei_class != ELFCLASS64:
        return [f"{label}: unsupported ELF class {ei_class}"], 0

    if ei_data == ELFDATA2LSB:
        endian = "<"
    elif ei_data == ELFDATA2MSB:
        endian = ">"
    else:
        return [f"{label}: invalid ELF endianness {ei_data}"], 0

    if len(data) < 64:
        return [f"{label}: truncated ELF64 header ({len(data)} bytes < 64)"], 0

    (
        _e_ident,
        _e_type,
        _e_machine,
        _e_version,
        _e_entry,
        e_phoff,
        _e_shoff,
        _e_flags,
        _e_ehsize,
        e_phentsize,
        e_phnum,
        _e_shentsize,
        _e_shnum,
        _e_shstrndx,
    ) = struct.unpack_from(f"{endian}16sHHIQQQIHHHHHH", data, 0)

    if e_phnum == 0:
        return [f"{label}: ELF64 has 0 program headers"], 0
    if e_phentsize < 56:
        return [f"{label}: invalid ELF64 e_phentsize={e_phentsize} (expected >= 56)"], 0

    table_end = e_phoff + (e_phentsize * e_phnum)
    if table_end > len(data):
        return [
            f"{label}: truncated ELF64 program header table (need {table_end} bytes, have {len(data)})"
        ], 0

    errors: List[str] = []
    load_segments = 0

    for idx in range(e_phnum):
        offset = e_phoff + idx * e_phentsize
        p_type, _p_flags, _p_off, _p_vaddr, _p_paddr, _p_filesz, _p_memsz, p_align = (
            struct.unpack_from(f"{endian}IIQQQQQQ", data, offset)
        )
        if p_type != PT_LOAD:
            continue
        load_segments += 1
        if p_align < MIN_PAGE_ALIGNMENT or (p_align % MIN_PAGE_ALIGNMENT) != 0:
            errors.append(
                f"{label}: PT_LOAD segment #{idx} has p_align=0x{p_align:x} ({p_align} B) "
                f"< required 0x{MIN_PAGE_ALIGNMENT:x} (16384 B)"
            )

    if load_segments == 0:
        errors.append(f"{label}: ELF64 contains 0 PT_LOAD segments")

    return errors, load_segments


def inspect_target(path: Path) -> Tuple[List[str], int]:
    """Inspect a .so file, an archive (.apk/.aab/.aar/.zip), or a directory."""
    if not path.exists():
        return [f"Target not found: {path}"], 0

    if path.is_dir():
        all_errors: List[str] = []
        checked_bins = 0
        for child in sorted(path.rglob("*.so")):
            if child.is_file() and not child.is_symlink():
                errs, segs = inspect_elf_bytes(child.read_bytes(), child.as_posix())
                all_errors.extend(errs)
                if segs > 0 or errs:
                    checked_bins += 1
        if checked_bins == 0 and not all_errors:
            all_errors.append(f"No .so files found under directory: {path}")
        return all_errors, checked_bins

    suffix = path.suffix.lower()
    if suffix in ARCHIVE_SUFFIXES:
        all_errors = []
        checked_bins = 0
        try:
            with zipfile.ZipFile(path, "r") as zf:
                so_entries = [info for info in zf.infolist() if info.filename.endswith(".so")]
                if not so_entries:
                    return [f"{path}: archive contains no .so entries"], 0
                for info in sorted(so_entries, key=lambda item: item.filename):
                    raw = zf.read(info)
                    errs, segs = inspect_elf_bytes(raw, f"{path.name}!{info.filename}")
                    all_errors.extend(errs)
                    if segs > 0 or errs:
                        checked_bins += 1
        except zipfile.BadZipFile as exc:
            return [f"{path}: invalid zip archive ({exc})"], 0
        return all_errors, checked_bins

    errs, segs = inspect_elf_bytes(path.read_bytes(), path.as_posix())
    return errs, (1 if segs > 0 or errs else 0)


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Gate 3: Verify ELF64 PT_LOAD >= 16 KB (0x4000) alignment on .so/.apk/.aab/.aar"
    )
    parser.add_argument(
        "targets",
        nargs="+",
        help="One or more .so files, .apk/.aab/.aar archives, or directories",
    )
    args = parser.parse_args()

    all_errors: List[str] = []
    total_checked = 0
    for target_str in args.targets:
        errs, count = inspect_target(Path(target_str))
        all_errors.extend(errs)
        total_checked += count

    if all_errors:
        print("ELF 16 KB ALIGNMENT CHECK FAILED:", file=sys.stderr)
        for err in all_errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print(f"ELF 16 KB alignment check: PASS (checked {total_checked} 64-bit ELF object(s))")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
