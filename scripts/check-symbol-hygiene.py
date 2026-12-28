#!/usr/bin/env python3
"""Gate 2: Exported symbol hygiene & unified linker-map deduplication auditor.

Enforces ADR-001 §7 item 4 and ADR-005 §3.1 & §6 (Gate 2):
- Runs `nm -gU` on Mach-O binaries (macOS/iOS .dylib/.framework) or
  `nm -D --defined-only` on ELF binaries (Linux/Android .so).
- Fails if ANY exported symbol falls outside the strict allowlist:
    tv_rec_* | tv_route_* | tv_gazetteer_* | tv_fog_* | tv_world_* | JNI_OnLoad | Java_com_traverse_*
  (ignoring standard ELF linker-synthesized ABI symbols such as __bss_start,
   _edata, _end, _init, _fini, and ELF version-tag 'A' symbols).
- Optionally verifies required symbols were NOT stripped (Hypothesis 1 guard).
- Optionally parses Apple ld64 or GNU ld/lld linker maps (`--link-map`) to
  confirm at most one archive copy of deduplicated native libraries (zstd, h3).
"""

from __future__ import annotations

import argparse
import platform
import re
import subprocess
import sys
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Set, Tuple

ALLOWED_SYMBOL_RE = re.compile(
    r"^(?:tv_rec_|tv_route_|tv_gazetteer_|tv_fog_|tv_world_|Java_com_traverse_)[A-Za-z0-9_]+$|^JNI_OnLoad$"
)

# Standard ELF dynamic-linker synthesized symbols that GNU ld / lld emit on Linux/Android
ELF_SYSTEM_ABI_SYMBOLS: Set[str] = {
    "__bss_start",
    "_edata",
    "_end",
    "_init",
    "_fini",
    "__gmon_start__",
    "__cxa_finalize",
    "_ITM_deregisterTMCloneTable",
    "_ITM_registerTMCloneTable",
}

# Libraries that must appear from at most ONE archive path inside TraVerseNativeCore
SINGLE_COPY_ARCHIVE_PATTERNS: Tuple[Tuple[str, re.Pattern[str]], ...] = (
    ("zstd", re.compile(r"([^\s()\[\]]*libzstd[^\s()\[\]]*\.a)\b", re.IGNORECASE)),
    ("h3", re.compile(r"([^\s()\[\]]*libh3[^\s()\[\]]*\.a)\b", re.IGNORECASE)),
)


def _detect_is_macho(binary_path: Path) -> bool:
    try:
        magic = binary_path.read_bytes()[:4]
    except OSError:
        return platform.system() == "Darwin"
    if magic == b"\x7fELF":
        return False
    # Mach-O 32/64 big/little endian or universal FAT magic
    if magic in {
        b"\xfe\xed\xfa\xce",
        b"\xce\xfa\xed\xfe",
        b"\xfe\xed\xfa\xcf",
        b"\xcf\xfa\xed\xfe",
        b"\xca\xfe\xba\xbe",
        b"\xbe\xba\xfe\xca",
    }:
        return True
    return platform.system() == "Darwin"


def _normalize_symbol(raw_name: str, is_macho: bool) -> str:
    name = raw_name.strip()
    if is_macho and name.startswith("_"):
        name = name[1:]
    # Strip ELF symbol version suffixes like @@TRAVERSE_NATIVE_CORE_1 or @GLIBC_2.2.5
    if "@@" in name:
        name = name.split("@@", 1)[0]
    elif "@" in name:
        name = name.split("@", 1)[0]
    return name


def parse_nm_symbols(nm_output: str, is_macho: bool) -> List[Tuple[str, str]]:
    """Return list of (sym_type, normalized_name) for defined exported symbols."""
    parsed: List[Tuple[str, str]] = []
    for raw_line in nm_output.splitlines():
        line = raw_line.strip()
        if not line or line.endswith(":"):
            continue
        parts = line.split()
        if len(parts) == 2:
            sym_type, sym_name = parts[0], parts[1]
        elif len(parts) >= 3:
            sym_type, sym_name = parts[1], parts[2]
        else:
            continue
        # Undefined symbols (U/u/w) are imports, not exports
        if sym_type in {"U", "u"}:
            continue
        norm = _normalize_symbol(sym_name, is_macho=is_macho)
        parsed.append((sym_type, norm))
    return parsed


def audit_nm_output(
    nm_output: str,
    is_macho: bool,
    required_symbols: Sequence[str] = (),
) -> Tuple[List[str], List[str]]:
    """Return (leaked_symbols, missing_required_symbols)."""
    leaks: List[str] = []
    exported_names: Set[str] = set()

    for sym_type, sym_name in parse_nm_symbols(nm_output, is_macho=is_macho):
        if not is_macho:
            # Ignore linker-generated ELF version tags (absolute 'A' symbols matching *_1 / version nodes)
            if sym_type == "A" and re.match(r"^[A-Z0-9_]+$", sym_name):
                continue
            if sym_name in ELF_SYSTEM_ABI_SYMBOLS:
                continue

        exported_names.add(sym_name)
        if not ALLOWED_SYMBOL_RE.match(sym_name):
            leaks.append(f"{sym_type} {sym_name}")

    missing = [req for req in required_symbols if req not in exported_names]
    return leaks, missing


def audit_link_map_text(map_text: str) -> List[str]:
    """Verify at most one static archive path supplies each tracked library (zstd, h3)."""
    found: Dict[str, Set[str]] = {name: set() for name, _ in SINGLE_COPY_ARCHIVE_PATTERNS}
    for line in map_text.splitlines():
        for lib_name, pattern in SINGLE_COPY_ARCHIVE_PATTERNS:
            for match in pattern.finditer(line):
                archive_path = match.group(1).strip()
                found[lib_name].add(archive_path)

    errors: List[str] = []
    for lib_name, archive_paths in sorted(found.items()):
        if len(archive_paths) > 1:
            joined = ", ".join(sorted(archive_paths))
            errors.append(
                f"Duplicate '{lib_name}' static archives linked into unified binary: {joined}"
            )
    return errors


def run_nm(binary_path: Path, is_macho: bool) -> str:
    cmd = ["nm", "-gU", str(binary_path)] if is_macho else ["nm", "-D", "--defined-only", str(binary_path)]
    res = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if res.returncode != 0:
        raise RuntimeError(f"Command {' '.join(cmd)} failed ({res.returncode}): {res.stderr.strip()}")
    return res.stdout


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Gate 2: TraVerse exported symbol hygiene & linker map auditor"
    )
    parser.add_argument("binary", help="Path to dynamic library (.dylib / .so / Mach-O binary)")
    parser.add_argument(
        "--link-map",
        default=None,
        help="Optional path to generated linker map (.map) to check single-copy deps",
    )
    parser.add_argument(
        "--require-symbol",
        action="append",
        default=[],
        help="Exported C symbol name that MUST be present (repeatable)",
    )
    args = parser.parse_args()

    binary_path = Path(args.binary)
    if not binary_path.is_file():
        print(f"SYMBOL HYGIENE FAILED: binary not found: {binary_path}", file=sys.stderr)
        return 1

    is_macho = _detect_is_macho(binary_path)
    try:
        nm_out = run_nm(binary_path, is_macho=is_macho)
    except RuntimeError as exc:
        print(f"SYMBOL HYGIENE FAILED: {exc}", file=sys.stderr)
        return 1

    leaks, missing = audit_nm_output(
        nm_out,
        is_macho=is_macho,
        required_symbols=args.require_symbol,
    )

    map_errors: List[str] = []
    if args.link_map:
        map_path = Path(args.link_map)
        if not map_path.is_file():
            map_errors.append(f"Linker map file not found: {map_path}")
        else:
            map_errors = audit_link_map_text(map_path.read_text(encoding="utf-8", errors="replace"))

    if leaks or missing or map_errors:
        print(f"SYMBOL HYGIENE FAILED for {binary_path}:", file=sys.stderr)
        for sym in leaks:
            print(f"  - Leaked exported symbol outside allowlist: {sym}", file=sys.stderr)
        for sym in missing:
            print(f"  - Missing required exported symbol: {sym}", file=sys.stderr)
        for err in map_errors:
            print(f"  - Link-map error: {err}", file=sys.stderr)
        return 1

    print(
        f"Symbol hygiene check: PASS ({binary_path.name}, format={'Mach-O' if is_macho else 'ELF'}, "
        f"required={len(args.require_symbol)}, leaks=0)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
