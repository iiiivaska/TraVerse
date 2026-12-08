#!/usr/bin/env python3
"""Gate 3: Android APK 16 KB alignment, unified native binary, symbol hygiene & size budget verifier.

Enforces ADR-001 §7 item 3–4 and ADR-005 §3 & §6 (Gate 3):
- APK compressed file size <= --max-size-mb (default 55 MiB).
- Unified libtraverse_native_core.so present in 64-bit ABI (arm64-v8a / x86_64).
- Zero duplicate standalone L0 SDK .so binaries packaged alongside libtraverse_native_core.so.
- Every 64-bit .so is stored uncompressed (ZIP_STORED) and passes scripts/check-elf-16kb.py (PT_LOAD >= 16 KB).
- libtraverse_native_core.so passes scripts/check-symbol-hygiene.py with required C11 + JNI exports and 0 leaks.
- APK passes `zipalign -c -P 16 <apk>` (mandatory when --require-zipalign is set).
"""

from __future__ import annotations

import argparse
import importlib.util
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from dataclasses import dataclass, field
from pathlib import Path
from typing import Callable, Mapping, Optional, Sequence, Tuple

SCRIPTS_DIR = Path(__file__).resolve().parent

ABI_64BIT_PREFIXES: Tuple[str, ...] = ("lib/arm64-v8a/", "lib/x86_64/")
UNIFIED_SO_NAME = "libtraverse_native_core.so"
FORBIDDEN_DUPLICATE_SOS = frozenset({
    "libtraverse_ride_recording_core.so",
    "libtraverse_offline_routing_core.so",
    "libtraverse_fog_prep.so",
    "libtraverse_platform_jni.so",
})
FORBIDDEN_OBSERVABILITY_SO_PREFIXES: Tuple[str, ...] = (
    "libcrashpad",
    "crashpad_handler",
)
SENTRY_SO_PREFIX = "libsentry"
REQUIRED_CORE_SYMBOLS: Tuple[str, ...] = (
    "tv_rec_abi_version",
    "tv_route_abi_version",
    "tv_fog_abi_version",
    "JNI_OnLoad",
)
# INVARIANT: Strip build-host usernames/paths from shipped libtraverse_native_core.so (Gate 3 / Gate 9 privacy hygiene).
HOST_PATH_LEAK_RE = re.compile(
    rb"(?:(?<![A-Za-z0-9._/:-])(?:/Users/[A-Za-z0-9._-]+/|/home/[A-Za-z0-9._-]+/)|\.cache/traverse)[^\x00-\x1f\"'<>]{0,160}"
)


def find_host_path_leaks(raw: bytes, max_matches: int = 10) -> list[str]:
    matches: list[str] = []
    seen: set[str] = set()
    for m in HOST_PATH_LEAK_RE.finditer(raw):
        text = m.group(0).decode("utf-8", errors="replace")
        if text not in seen:
            seen.add(text)
            matches.append(text)
            if len(matches) >= max_matches:
                break
    return matches


def _load_sibling_module(module_name: str, filename: str):
    path = SCRIPTS_DIR / filename
    spec = importlib.util.spec_from_file_location(module_name, path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"Unable to load helper module {path}")
    mod = importlib.util.module_from_spec(spec)
    sys.modules[module_name] = mod
    spec.loader.exec_module(mod)
    return mod


_ELF_CHECKER = _load_sibling_module("traverse_check_elf_16kb", "check-elf-16kb.py")
_SYM_CHECKER = _load_sibling_module("traverse_check_symbol_hygiene", "check-symbol-hygiene.py")


@dataclass
class Gate3Report:
    apk_size_bytes: int = 0
    checked_64bit_sos: list[str] = field(default_factory=list)
    unified_core_entries: list[str] = field(default_factory=list)
    sentry_so_entries: list[str] = field(default_factory=list)
    zipalign_status: str = "skipped"
    errors: list[str] = field(default_factory=list)


def _version_sort_key(name: str) -> Tuple[int, ...]:
    parts = re.findall(r"\d+", name)
    return tuple(int(p) for p in parts) if parts else (0,)


def find_zipalign(
    explicit_bin: Optional[str] = None,
    env: Optional[Mapping[str, str]] = None,
) -> Optional[Path]:
    if explicit_bin:
        candidate = Path(explicit_bin)
        return candidate if candidate.is_file() else None

    on_path = shutil.which("zipalign")
    if on_path:
        return Path(on_path)

    lookup_env = os.environ if env is None else env
    for var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        sdk_root_raw = lookup_env.get(var)
        if not sdk_root_raw:
            continue
        build_tools_dir = Path(sdk_root_raw) / "build-tools"
        if not build_tools_dir.is_dir():
            continue
        versions = sorted(
            (p for p in build_tools_dir.iterdir() if p.is_dir()),
            key=lambda p: _version_sort_key(p.name),
            reverse=True,
        )
        for ver_dir in versions:
            candidate = ver_dir / "zipalign"
            if candidate.is_file():
                return candidate
    return None


def _default_zipalign_runner(zipalign_bin: Path, apk_path: Path) -> Tuple[int, str]:
    # INVARIANT: zipalign requires positional alignment=4 alongside -P 16 for 16 KB .so page alignment.
    proc = subprocess.run(
        [str(zipalign_bin), "-c", "-P", "16", "4", str(apk_path)],
        capture_output=True,
        text=True,
        check=False,
    )
    combined = (proc.stdout + "\n" + proc.stderr).strip()
    return proc.returncode, combined


def audit_apk(
    apk_path: Path,
    max_size_mb: float = 55.0,
    require_zipalign: bool = False,
    zipalign_bin: Optional[str] = None,
    env: Optional[Mapping[str, str]] = None,
    nm_runner: Optional[Callable[[Path, bool], str]] = None,
    zipalign_runner: Optional[Callable[[Path, Path], Tuple[int, str]]] = None,
    required_symbols: Sequence[str] = REQUIRED_CORE_SYMBOLS,
) -> Gate3Report:
    report = Gate3Report()

    if not apk_path.is_file():
        report.errors.append(f"APK not found: {apk_path}")
        return report

    report.apk_size_bytes = apk_path.stat().st_size
    max_bytes = int(max_size_mb * 1024 * 1024)
    if report.apk_size_bytes > max_bytes:
        actual_mb = report.apk_size_bytes / (1024 * 1024)
        report.errors.append(
            f"APK size {actual_mb:.2f} MiB ({report.apk_size_bytes} B) exceeds Gate 3 budget of {max_size_mb:g} MiB ({max_bytes} B)"
        )

    run_nm_fn = _SYM_CHECKER.run_nm if nm_runner is None else nm_runner
    run_zipalign_fn = _default_zipalign_runner if zipalign_runner is None else zipalign_runner

    try:
        with zipfile.ZipFile(apk_path, "r") as zf, tempfile.TemporaryDirectory(prefix="apk_gate3_") as tmp_dir:
            so_infos = [info for info in zf.infolist() if info.filename.startswith("lib/") and info.filename.endswith(".so")]
            if not so_infos:
                report.errors.append(f"{apk_path.name}: APK contains no native .so libraries under lib/")
                return report

            for info in sorted(so_infos, key=lambda item: item.filename):
                basename = Path(info.filename).name
                if basename in FORBIDDEN_DUPLICATE_SOS:
                    report.errors.append(
                        f"{apk_path.name}!{info.filename}: forbidden standalone L0/JNI .so packaged alongside unified {UNIFIED_SO_NAME}"
                    )
                if any(basename.startswith(prefix) for prefix in FORBIDDEN_OBSERVABILITY_SO_PREFIXES):
                    # INVARIANT: ADR-006 §5.1 — crashpad/minidump is hard-banned (raw stack/register coordinate leaks).
                    report.errors.append(
                        f"{apk_path.name}!{info.filename}: forbidden crashpad/minidump binary packaged in APK (ADR-006 §5.1)"
                    )

            so_64_infos = [
                info for info in sorted(so_infos, key=lambda item: item.filename)
                if info.filename.startswith(ABI_64BIT_PREFIXES)
            ]
            if not so_64_infos:
                report.errors.append(f"{apk_path.name}: APK contains no 64-bit .so entries under arm64-v8a/ or x86_64/")

            tmp_root = Path(tmp_dir)
            for info in so_64_infos:
                report.checked_64bit_sos.append(info.filename)
                if info.compress_type != zipfile.ZIP_STORED:
                    # INVARIANT: 16 KB ELF page alignment requires uncompressed ZIP_STORED .so entries (useLegacyPackaging = false).
                    report.errors.append(
                        f"{apk_path.name}!{info.filename}: 64-bit .so is compressed (compress_type={info.compress_type}); "
                        "must be uncompressed (ZIP_STORED) for 16 KB page alignment"
                    )

                raw = zf.read(info)
                elf_errors, _ = _ELF_CHECKER.inspect_elf_bytes(raw, f"{apk_path.name}!{info.filename}")
                report.errors.extend(elf_errors)
                if Path(info.filename).name.startswith(SENTRY_SO_PREFIX):
                    report.sentry_so_entries.append(info.filename)

                if Path(info.filename).name == UNIFIED_SO_NAME:
                    report.unified_core_entries.append(info.filename)
                    for leak in find_host_path_leaks(raw):
                        report.errors.append(
                            f"{apk_path.name}!{info.filename}: leaked build-host path in native binary: {leak}"
                        )
                    abi_name = Path(info.filename).parent.name
                    extracted = tmp_root / abi_name / UNIFIED_SO_NAME
                    extracted.parent.mkdir(parents=True, exist_ok=True)
                    extracted.write_bytes(raw)
                    try:
                        nm_out = run_nm_fn(extracted, False)
                    except Exception as exc:
                        report.errors.append(f"{apk_path.name}!{info.filename}: symbol audit failed: {exc}")
                    else:
                        leaks, missing = _SYM_CHECKER.audit_nm_output(
                            nm_out,
                            is_macho=False,
                            required_symbols=required_symbols,
                        )
                        for sym in leaks:
                            report.errors.append(
                                f"{apk_path.name}!{info.filename}: leaked exported symbol outside allowlist: {sym}"
                            )
                        for sym in missing:
                            report.errors.append(
                                f"{apk_path.name}!{info.filename}: missing required exported symbol: {sym}"
                            )

            if not report.unified_core_entries:
                report.errors.append(
                    f"{apk_path.name}: missing required unified native binary {UNIFIED_SO_NAME} in 64-bit ABI"
                )
    except zipfile.BadZipFile as exc:
        report.errors.append(f"{apk_path}: invalid APK/ZIP archive ({exc})")
        return report

    resolved_zipalign = find_zipalign(explicit_bin=zipalign_bin, env=env)
    if resolved_zipalign is None:
        if require_zipalign:
            report.zipalign_status = "missing"
            report.errors.append(
                "zipalign binary not found (checked --zipalign-bin, PATH, $ANDROID_HOME/build-tools/*, $ANDROID_SDK_ROOT/build-tools/*)"
            )
        else:
            report.zipalign_status = "skipped"
    else:
        rc, output = run_zipalign_fn(resolved_zipalign, apk_path)
        if rc != 0:
            report.zipalign_status = "failed"
            detail = f": {output}" if output else ""
            report.errors.append(f"zipalign -c -P 16 failed (exit {rc}){detail}")
        else:
            report.zipalign_status = "passed"

    return report


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Gate 3: Verify Android APK 16 KB PT_LOAD, zipalign -c -P 16, symbol hygiene, and size budget"
    )
    parser.add_argument("apk", help="Path to Android .apk file")
    parser.add_argument(
        "--max-size-mb",
        type=float,
        default=55.0,
        help="Maximum allowed APK size in MiB (default: 55)",
    )
    parser.add_argument(
        "--require-zipalign",
        action="store_true",
        help="Fail if zipalign is unavailable or `zipalign -c -P 16` fails",
    )
    parser.add_argument(
        "--zipalign-bin",
        default=None,
        help="Optional explicit path to Android SDK zipalign executable",
    )
    args = parser.parse_args()

    apk_path = Path(args.apk)
    report = audit_apk(
        apk_path=apk_path,
        max_size_mb=args.max_size_mb,
        require_zipalign=args.require_zipalign,
        zipalign_bin=args.zipalign_bin,
    )

    if report.errors:
        print(f"APK GATE 3 CHECK FAILED for {apk_path}:", file=sys.stderr)
        for err in report.errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    size_mb = report.apk_size_bytes / (1024 * 1024)
    print(
        f"APK Gate 3 check: PASS ({apk_path.name}, size={size_mb:.2f} MiB <= {args.max_size_mb:g} MiB, "
        f"64-bit .so={len(report.checked_64bit_sos)}, unified={report.unified_core_entries}, "
        f"zipalign={report.zipalign_status})"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
