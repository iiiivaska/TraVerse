#!/usr/bin/env python3
"""Run clang-tidy across all TraVerse C++20/C11 modules (excluding vendor/)."""

from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile


REPO_ROOT = Path(__file__).resolve().parents[1]
CPP_SUFFIXES = (".cpp", ".cc", ".cxx")


def find_clang_tidy(explicit: str | None) -> str:
    candidates: list[str] = []
    if explicit:
        candidates.append(explicit)
    if env_bin := os.environ.get("CLANG_TIDY"):
        candidates.append(env_bin)
    for name in ("clang-tidy", "clang-tidy-19", "clang-tidy-18", "clang-tidy-17"):
        found = shutil.which(name)
        if found:
            candidates.append(found)
    for ndk_root in (
        Path.home() / "Library/Android/sdk/ndk",
        Path("/usr/local/lib/android/sdk/ndk"),
    ):
        if ndk_root.is_dir():
            for match in sorted(ndk_root.glob("*/toolchains/llvm/prebuilt/*/bin/clang-tidy"), reverse=True):
                candidates.append(str(match))
    for cand in candidates:
        if cand and Path(cand).exists():
            return cand
    raise FileNotFoundError("clang-tidy not found (set --clang-tidy or CLANG_TIDY)")


def detect_jni_include_dir(explicit: str | None, tmp_root: Path) -> str | None:
    if explicit:
        return explicit
    # If JAVA_HOME or system JDK exists, let CMake FindJNI handle it naturally.
    if os.environ.get("JAVA_HOME") and (Path(os.environ["JAVA_HOME"]) / "include/jni.h").is_file():
        return None
    for ndk_root in (
        Path.home() / "Library/Android/sdk/ndk",
        Path("/usr/local/lib/android/sdk/ndk"),
    ):
        if ndk_root.is_dir():
            for jni_h in sorted(ndk_root.glob("*/toolchains/llvm/prebuilt/*/sysroot/usr/include/jni.h"), reverse=True):
                inc_dir = tmp_root / "jni-inc"
                inc_dir.mkdir(parents=True, exist_ok=True)
                shutil.copy2(jni_h, inc_dir / "jni.h")
                return str(inc_dir)
    return None


def configure_compile_db(src_dir: Path, build_dir: Path, extra_args: list[str]) -> Path:
    cmd = [
        "cmake",
        "-S",
        str(src_dir),
        "-B",
        str(build_dir),
        "-DCMAKE_EXPORT_COMPILE_COMMANDS=ON",
        *extra_args,
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if proc.returncode != 0:
        sys.stderr.write(f"CMake configure failed for {src_dir}:\n{proc.stdout}\n{proc.stderr}\n")
        raise RuntimeError(f"CMake configure failed for {src_dir}")
    return build_dir


def is_excluded(path: Path) -> bool:
    parts = path.parts
    return "vendor" in parts or "build" in parts or ".build" in parts


def collect_targets(build_dbs: list[Path]) -> list[tuple[Path, Path]]:
    seen: set[Path] = set()
    targets: list[tuple[Path, Path]] = []
    for db_dir in build_dbs:
        cc_file = db_dir / "compile_commands.json"
        if not cc_file.is_file():
            continue
        entries = json.loads(cc_file.read_text(encoding="utf-8"))
        for entry in entries:
            src = Path(entry["file"]).resolve()
            try:
                src.relative_to(REPO_ROOT)
            except ValueError:
                continue
            if src.suffix not in CPP_SUFFIXES or is_excluded(src):
                continue
            if src not in seen:
                seen.add(src)
                targets.append((db_dir, src))
    return sorted(targets, key=lambda item: str(item[1]))


def supports_exclude_header_filter(clang_tidy: str) -> bool:
    proc = subprocess.run(
        [clang_tidy, "--dump-config", "--config={}"],
        capture_output=True,
        text=True,
        check=False,
    )
    return proc.returncode == 0 and "ExcludeHeaderFilterRegex:" in proc.stdout


def resolve_effective_config(clang_tidy: str, config_file: Path, work_root: Path) -> Path:
    if supports_exclude_header_filter(clang_tidy):
        return config_file
    # INVARIANT: ExcludeHeaderFilterRegex requires LLVM 20+; Android NDK r28 ships LLVM 19.
    filtered = [
        line
        for line in config_file.read_text(encoding="utf-8").splitlines(keepends=True)
        if not line.lstrip().startswith("ExcludeHeaderFilterRegex:")
    ]
    compat_cfg = work_root / ".clang-tidy.compat"
    compat_cfg.write_text("".join(filtered), encoding="utf-8")
    return compat_cfg


def run_one(clang_tidy: str, config_file: Path, db_dir: Path, src: Path, extra_args: list[str]) -> tuple[Path, int, str, str]:
    cmd = [
        clang_tidy,
        f"--config-file={config_file}",
        f"-p={db_dir}",
        *extra_args,
        str(src),
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
    return src, proc.returncode, proc.stdout.strip(), proc.stderr.strip()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Run clang-tidy across all own C++20/C11 files.")
    parser.add_argument("--clang-tidy", default=None, help="Explicit path to clang-tidy binary")
    parser.add_argument("--jni-include-dir", default=None, help="Optional directory containing jni.h")
    parser.add_argument("--jobs", type=int, default=max(1, min(8, os.cpu_count() or 4)), help="Parallel workers")
    parser.add_argument("--build-dir", default=None, help="Optional persistent build directory for compile_commands.json")
    args = parser.parse_args(argv)

    clang_tidy = find_clang_tidy(args.clang_tidy)
    config_file = REPO_ROOT / ".clang-tidy"
    if not config_file.is_file():
        sys.stderr.write(f"Missing {config_file}\n")
        return 1

    extra_tidy_args: list[str] = []
    if sys.platform == "darwin":
        sdk = subprocess.run(["xcrun", "--show-sdk-path"], capture_output=True, text=True, check=False)
        if sdk.returncode == 0 and sdk.stdout.strip():
            extra_tidy_args.append(f"--extra-arg=-isysroot{sdk.stdout.strip()}")

    tmp_ctx = None
    if args.build_dir:
        work_root = Path(args.build_dir).resolve()
        work_root.mkdir(parents=True, exist_ok=True)
    else:
        tmp_ctx = tempfile.TemporaryDirectory(prefix="tv-clang-tidy-")
        work_root = Path(tmp_ctx.name)

    try:
        jni_inc = detect_jni_include_dir(args.jni_include_dir, work_root)
        jni_args = ["-DTV_JNI_ENABLE_ASAN=OFF", "-DTV_JNI_BUILD_TESTS=ON"]
        if jni_inc:
            jni_args.append(f"-DTV_JNI_INCLUDE_DIR={jni_inc}")

        projects: list[tuple[Path, Path, list[str]]] = [
            (REPO_ROOT / "packages/ride-recording-core", work_root / "rec", ["-DTRAVERSE_UNIFIED_BUILD=OFF"]),
            (REPO_ROOT / "packages/offline-routing-core", work_root / "route", ["-DTRAVERSE_UNIFIED_BUILD=OFF"]),
            (REPO_ROOT / "packages/map-fog-engine", work_root / "fog", ["-DTRAVERSE_UNIFIED_BUILD=OFF"]),
            (REPO_ROOT / "packages/platform-adapters/native", work_root / "jni", jni_args),
            (REPO_ROOT, work_root / "unified", ["-DTRAVERSE_UNIFIED_BUILD=ON", "-DTRAVERSE_BUILD_TESTS=ON"]),
        ]

        build_dbs = [configure_compile_db(src, bld, cargs) for src, bld, cargs in projects]
        targets = collect_targets(build_dbs)
        if not targets:
            sys.stderr.write("No C++ files discovered for clang-tidy.\n")
            return 1

        effective_config = resolve_effective_config(clang_tidy, config_file, work_root)
        print(f"Running {clang_tidy} across {len(targets)} C++ files (jobs={args.jobs})...")
        failures: list[tuple[Path, int, str, str]] = []
        with ThreadPoolExecutor(max_workers=args.jobs) as pool:
            futs = [
                pool.submit(run_one, clang_tidy, effective_config, db, src, extra_tidy_args)
                for db, src in targets
            ]
            for fut in as_completed(futs):
                src, rc, out, err = fut.result()
                if rc != 0 or out:
                    failures.append((src, rc, out, err))

        if failures:
            failures.sort(key=lambda item: str(item[0]))
            for src, rc, out, err in failures:
                rel = src.relative_to(REPO_ROOT)
                print(f"\n=== clang-tidy FAILED: {rel} (rc={rc}) ===", file=sys.stderr)
                if out:
                    print(out, file=sys.stderr)
                if err:
                    print(err, file=sys.stderr)
            print(f"\nclang-tidy: FAILED ({len(failures)}/{len(targets)} files with diagnostics)", file=sys.stderr)
            return 1

        print(f"clang-tidy: PASS ({len(targets)} files analyzed, 0 warnings/errors, vendor/ excluded)")
        return 0
    finally:
        if tmp_ctx is not None:
            tmp_ctx.cleanup()


if __name__ == "__main__":
    raise SystemExit(main())
