#!/usr/bin/env python3
"""Deterministic Allowlist Snapshot-Publish stager for Layer-0 SDKs (ADR-005 §4.2).

Reads `packages/<sdk>/publish-manifest.json` (positive allowlist), copies ONLY
allowlisted files into a clean staging directory (rejecting symlinks and build
artifacts), computes a deterministic SHA-256 tree digest, and executes all
blocking pre-publish security & boundary gates on the staged tree:
  1. scripts/check-secrets.py --dir <staged_dir>
  2. scripts/check-sdk-fixtures.py --sdk-dir <staged_dir>
  3. scripts/check-dag-and-boundaries.py --sdk-dir <staged_dir> --sdk-name <sdk>
"""

from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Dict, List, Optional, Tuple

LAYER0_SDKS = (
    "ride-recording-core",
    "offline-routing-core",
    "map-fog-engine",
    "design-system",
)

IGNORED_DIRS = {".git", ".build", "build", ".gradle", ".cxx", ".swiftpm", "__pycache__"}
SCRIPTS_DIR = Path(__file__).resolve().parent


def _discover_sdks(root: Path, requested: List[str], all_sdks: bool) -> List[str]:
    if requested:
        return requested
    if not all_sdks:
        raise ValueError("Specify --sdk <name> or --all")

    found: List[str] = []
    for sdk_name in LAYER0_SDKS:
        sdk_dir = root / "packages" / sdk_name
        manifest = sdk_dir / "publish-manifest.json"
        if sdk_name == "design-system" and not manifest.is_file():
            # Dynamic handling: design-system is owned by parallel Track 1B (#46).
            continue
        if sdk_dir.is_dir():
            found.append(sdk_name)
    return found


def _copy_allowlisted(sdk_dir: Path, stage_dir: Path, includes: List[str]) -> int:
    if stage_dir.exists():
        shutil.rmtree(stage_dir)
    stage_dir.mkdir(parents=True, exist_ok=True)

    copied_files = 0
    sdk_resolved = sdk_dir.resolve()

    for entry in includes:
        norm = entry.strip()
        if not norm or norm.startswith("/") or ".." in Path(norm).parts:
            raise ValueError(f"Unsafe include entry in publish-manifest.json: {entry!r}")

        src = sdk_dir / norm.rstrip("/")
        if not src.exists():
            raise FileNotFoundError(f"Allowlisted path does not exist in {sdk_dir}: {entry}")
        if src.is_symlink():
            raise ValueError(f"Symlinks are prohibited in published SDK trees: {entry}")

        if src.is_file():
            dst = stage_dir / norm.rstrip("/")
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(src, dst)
            copied_files += 1
        elif src.is_dir():
            for child in sorted(src.rglob("*")):
                if child.is_symlink():
                    raise ValueError(
                        f"Symlink prohibited inside allowlisted directory: {child.relative_to(sdk_dir)}"
                    )
                if not child.is_file():
                    continue
                rel = child.relative_to(sdk_dir)
                if any(part in IGNORED_DIRS for part in rel.parts):
                    continue
                if sdk_resolved not in child.resolve().parents:
                    raise ValueError(f"Path escaped SDK root: {rel}")
                dst = stage_dir / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(child, dst)
                copied_files += 1

    return copied_files


def _compute_tree_digest(stage_dir: Path) -> str:
    hasher = hashlib.sha256()
    for path in sorted(stage_dir.rglob("*")):
        if not path.is_file() or path.is_symlink():
            continue
        rel = path.relative_to(stage_dir).as_posix()
        hasher.update(rel.encode("utf-8"))
        hasher.update(b"\x00")
        hasher.update(path.read_bytes())
        hasher.update(b"\x00")
    return hasher.hexdigest()


def _run_gate(label: str, cmd: List[str]) -> Optional[str]:
    res = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if res.returncode != 0:
        detail = (res.stderr or res.stdout).strip()
        return f"[{label}] failed (exit {res.returncode}):\n{detail}"
    return None


def stage_and_verify_sdk(
    root: Path,
    sdk_name: str,
    stage_dir: Path,
) -> Tuple[Optional[Dict[str, object]], List[str]]:
    sdk_dir = root / "packages" / sdk_name
    manifest_path = sdk_dir / "publish-manifest.json"
    if not manifest_path.is_file():
        return None, [f"[{sdk_name}] Missing publish-manifest.json at {manifest_path}"]

    try:
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        return None, [f"[{sdk_name}] Invalid publish-manifest.json: {exc}"]

    includes = manifest.get("include")
    if not isinstance(includes, list) or not includes:
        return None, [f"[{sdk_name}] publish-manifest.json missing non-empty 'include' array"]

    try:
        file_count = _copy_allowlisted(sdk_dir, stage_dir, includes)
    except (OSError, ValueError) as exc:
        return None, [f"[{sdk_name}] Staging copy failed: {exc}"]

    errors: List[str] = []
    checks = [
        (
            "check-secrets.py",
            [sys.executable, str(SCRIPTS_DIR / "check-secrets.py"), "--dir", str(stage_dir)],
        ),
        (
            "check-sdk-fixtures.py",
            [sys.executable, str(SCRIPTS_DIR / "check-sdk-fixtures.py"), "--sdk-dir", str(stage_dir)],
        ),
        (
            "check-dag-and-boundaries.py",
            [
                sys.executable,
                str(SCRIPTS_DIR / "check-dag-and-boundaries.py"),
                "--sdk-dir",
                str(stage_dir),
                "--sdk-name",
                sdk_name,
            ],
        ),
    ]

    for label, cmd in checks:
        err = _run_gate(label, cmd)
        if err:
            errors.append(f"[{sdk_name}] {err}")

    if errors:
        return None, errors

    digest = _compute_tree_digest(stage_dir)
    summary: Dict[str, object] = {
        "sdk": sdk_name,
        "target_repo": manifest.get("target_repo", ""),
        "files": file_count,
        "sha256": digest,
        "stage_dir": str(stage_dir),
    }
    return summary, []


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Stage and pre-publish verify Layer-0 SDKs from publish-manifest.json"
    )
    parser.add_argument("--root", default=".", help="Monorepo root directory (default: current directory)")
    parser.add_argument("--sdk", action="append", default=[], help="SDK name to stage (repeatable)")
    parser.add_argument("--all", action="store_true", help="Stage all present Layer-0 SDKs")
    parser.add_argument(
        "--output-dir",
        default=None,
        help="Target directory where <output-dir>/<sdk> will be staged",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Verify staged tree without pushing (uses temp dir if --output-dir is omitted)",
    )
    args = parser.parse_args()

    root = Path(args.root).resolve()
    try:
        sdks = _discover_sdks(root, args.sdk, args.all)
    except ValueError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 2

    if not sdks:
        print("ERROR: No Layer-0 SDKs selected or discovered.", file=sys.stderr)
        return 1

    if args.output_dir:
        base_out = Path(args.output_dir).resolve()
        base_out.mkdir(parents=True, exist_ok=True)
        temp_ctx = None
    else:
        temp_ctx = tempfile.TemporaryDirectory(prefix="traverse-sdk-stage-")
        base_out = Path(temp_ctx.name)

    all_errors: List[str] = []
    summaries: List[Dict[str, object]] = []

    try:
        for sdk_name in sdks:
            stage_dir = base_out / sdk_name
            summary, errs = stage_and_verify_sdk(root, sdk_name, stage_dir)
            if errs:
                all_errors.extend(errs)
            elif summary is not None:
                summaries.append(summary)
    finally:
        if temp_ctx is not None:
            temp_ctx.cleanup()

    if all_errors:
        print("SDK STAGE & PRE-PUBLISH VERIFICATION FAILED:", file=sys.stderr)
        for err in all_errors:
            print(err, file=sys.stderr)
        return 1

    mode = "DRY-RUN" if args.dry_run else "STAGED"
    for item in summaries:
        print(
            f"[{mode}] {item['sdk']} -> {item['target_repo']} "
            f"(files={item['files']}, sha256={str(item['sha256'])[:16]})"
        )
    print(f"SDK stage & verification: PASS ({len(summaries)} SDK(s))")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
