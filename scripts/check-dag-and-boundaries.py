#!/usr/bin/env python3
"""Gate 1: Static DAG, Layer-0 SDK isolation, path-escape, and zero-domain boundary checker.

Enforces ADR-001 §4.2 and ADR-005 §2 & §6 (Gate 1):
- Acyclic layer DAG: L4 -> {L3, L2, L0}, L3 -> L1, L2 -> {L1, L0}, L1 -> empty, L0 -> empty.
- Zero cycles across monorepo modules.
- Zero platform/UI/SQLite/MapLibre/RevenueCat imports in packages/domain-core (L1).
- Zero inter-SDK dependencies among Layer-0 SDKs (map-fog-engine, ride-recording-core,
  offline-routing-core, and dynamically design-system when present).
- Zero parent-directory path escapes (../ or ../../) in SDK manifests and build files.
- Zero TraVerse domain terms (Quest, Bike, Achievement, TraVersePro, Rider, Friend,
  Group Ride) inside Layer-0 SDK sources, headers, manifests, tests, and docs.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Set, Tuple

LAYER0_SDKS = (
    "ride-recording-core",
    "offline-routing-core",
    "map-fog-engine",
    "design-system",
)

# Canonical module -> layer map
MODULE_LAYERS: Dict[str, str] = {
    "packages:ride-recording-core": "L0",
    "packages:offline-routing-core": "L0",
    "packages:map-fog-engine": "L0",
    "packages:design-system": "L0",
    "packages:domain-core": "L1",
    "packages:storage": "L2",
    "packages:platform-adapters": "L2",
    "packages:presentation-core": "L3",
    "apps:android": "L4",
    "apps:ios": "L4",
}

ALLOWED_TARGET_LAYERS: Dict[str, Set[str]] = {
    "L4": {"L3", "L2", "L0"},
    "L3": {"L1"},
    "L2": {"L1", "L0"},
    "L1": set(),
    "L0": set(),
}

# Forbidden dependencies/imports inside L1 (packages/domain-core)
DOMAIN_CORE_FORBIDDEN_PATTERNS: Tuple[Tuple[str, re.Pattern[str]], ...] = (
    ("SQLDelight / SQLite", re.compile(r"\b(?:sqldelight|sqlite|SQLiteDatabase)\b", re.IGNORECASE)),
    ("MapLibre", re.compile(r"\b(?:maplibre|org\.maplibre)\b", re.IGNORECASE)),
    ("RevenueCat", re.compile(r"\b(?:revenuecat|purchases-kmp)\b", re.IGNORECASE)),
    ("Platform UI (SwiftUI/UIKit/Compose/Android)", re.compile(r"\b(?:import\s+(?:SwiftUI|UIKit|android\.|androidx\.compose)|compose-bom|androidx\.compose)\b")),
)

# Forbidden TraVerse domain terms inside Layer-0 SDKs (ADR-001 §6, ADR-005 §2.1 & §4.2)
FORBIDDEN_DOMAIN_TERMS: Tuple[Tuple[str, re.Pattern[str]], ...] = (
    ("Quest", re.compile(r"\bquests?\b", re.IGNORECASE)),
    ("Bike", re.compile(r"\bbikes?\b", re.IGNORECASE)),
    ("Achievement", re.compile(r"\bachievements?\b", re.IGNORECASE)),
    ("TraVersePro", re.compile(r"\btraversepro\b", re.IGNORECASE)),
    ("Rider", re.compile(r"\briders?\b", re.IGNORECASE)),
    ("Friend", re.compile(r"\bfriends?\b", re.IGNORECASE)),
    ("Group Ride", re.compile(r"\bgroup[\s_-]+rides?\b", re.IGNORECASE)),
    ("domain-core", re.compile(r"\bdomain-core\b", re.IGNORECASE)),
    ("presentation-core", re.compile(r"\bpresentation-core\b", re.IGNORECASE)),
    ("packages:storage", re.compile(r":packages:storage\b", re.IGNORECASE)),
)

# Manifest and build files where ANY parent traversal (../ or ..\) is strictly forbidden
MANIFEST_FILENAMES: Set[str] = {
    "Package.swift",
    "CMakeLists.txt",
    "settings.gradle.kts",
    "build.gradle.kts",
    "settings.gradle",
    "build.gradle",
    "publish-manifest.json",
}

PARENT_ESCAPE_RE = re.compile(r"(?:^|[\s\"'(=,:;])(?:\.\./|\.\.\\)")
GRADLE_PROJECT_DEP_RE = re.compile(r"""project\(\s*["']:([^"']+)["']\s*\)""")
IGNORED_DIR_NAMES: Set[str] = {".git", ".build", "build", ".gradle", ".cxx", ".swiftpm", "__pycache__"}

COMPILE_OR_MANIFEST_SUFFIXES: Set[str] = {
    ".h", ".hh", ".hpp", ".hxx",
    ".c", ".cc", ".cpp", ".cxx", ".mm", ".m",
    ".swift", ".kt", ".kts", ".java",
    ".cmake", ".gradle",
}

TEXT_SCAN_SUFFIXES: Set[str] = {
    ".h", ".hh", ".hpp", ".hxx",
    ".c", ".cc", ".cpp", ".cxx", ".mm", ".m",
    ".swift", ".kt", ".kts", ".java",
    ".cmake", ".txt", ".map", ".json", ".md", ".yml", ".yaml", ".pro", ".gpx", ".tcx", ".xml",
}


def _iter_files(base: Path) -> Iterable[Path]:
    if not base.exists():
        return
    for path in sorted(base.rglob("*")):
        if not path.is_file() or path.is_symlink():
            continue
        if any(part in IGNORED_DIR_NAMES for part in path.relative_to(base).parts):
            continue
        yield path


def _read_text_if_scannable(path: Path) -> Optional[str]:
    if path.name not in MANIFEST_FILENAMES and path.suffix.lower() not in TEXT_SCAN_SUFFIXES:
        return None
    try:
        raw = path.read_bytes()
    except OSError:
        return None
    if b"\x00" in raw[:4096]:
        return None
    return raw.decode("utf-8", errors="replace")


def check_sdk_directory(sdk_dir: Path, sdk_name: str) -> List[str]:
    """Audit a single Layer-0 SDK directory (in monorepo or staged publish tree)."""
    errors: List[str] = []
    if not sdk_dir.exists():
        return [f"[{sdk_name}] SDK directory does not exist: {sdk_dir}"]

    sibling_sdks = [s for s in LAYER0_SDKS if s != sdk_name]
    sibling_patterns = [
        (sib, re.compile(r"\b" + re.escape(sib) + r"\b", re.IGNORECASE))
        for sib in sibling_sdks
    ]

    for path in _iter_files(sdk_dir):
        rel = path.relative_to(sdk_dir).as_posix()
        text = _read_text_if_scannable(path)
        if text is None:
            continue

        is_manifest = path.name in MANIFEST_FILENAMES or path.suffix.lower() == ".cmake"
        check_sibling_deps = (
            path.name in MANIFEST_FILENAMES or path.suffix.lower() in COMPILE_OR_MANIFEST_SUFFIXES
        )

        for lineno, line in enumerate(text.splitlines(), start=1):
            if is_manifest and PARENT_ESCAPE_RE.search(line):
                errors.append(
                    f"[{sdk_name}] {rel}:{lineno}: Forbidden parent path escape ('../') in manifest/build file"
                )
            elif "../../" in line or "..\\..\\" in line:
                errors.append(
                    f"[{sdk_name}] {rel}:{lineno}: Forbidden '../../' parent path escape"
                )

            for term_label, pattern in FORBIDDEN_DOMAIN_TERMS:
                if pattern.search(line):
                    errors.append(
                        f"[{sdk_name}] {rel}:{lineno}: Forbidden TraVerse domain reference '{term_label}'"
                    )

            if check_sibling_deps:
                for sib_name, sib_re in sibling_patterns:
                    if sib_re.search(line):
                        errors.append(
                            f"[{sdk_name}] {rel}:{lineno}: Forbidden inter-SDK reference to sibling Layer-0 SDK '{sib_name}'"
                        )

    return errors


def _extract_gradle_edges(root: Path) -> Dict[str, Set[str]]:
    """Parse project(':...') dependencies from Gradle build scripts for L1-L4 modules."""
    edges: Dict[str, Set[str]] = {}
    module_dirs = {
        "packages:domain-core": root / "packages" / "domain-core",
        "packages:storage": root / "packages" / "storage",
        "packages:platform-adapters": root / "packages" / "platform-adapters",
        "packages:presentation-core": root / "packages" / "presentation-core",
        "apps:android": root / "apps" / "android",
    }

    for mod_id, mod_dir in module_dirs.items():
        edges[mod_id] = set()
        if not mod_dir.exists():
            continue
        for build_file in sorted(mod_dir.rglob("build.gradle*")):
            if not build_file.is_file():
                continue
            try:
                content = build_file.read_text(encoding="utf-8")
            except OSError:
                continue
            for line in content.splitlines():
                stripped = line.strip()
                if stripped.startswith("//"):
                    continue
                for match in GRADLE_PROJECT_DEP_RE.finditer(line):
                    target = match.group(1).strip()
                    edges[mod_id].add(target)
    return edges


def _detect_cycles(edges: Dict[str, Set[str]]) -> List[str]:
    """Detect directed cycles in the module dependency graph using 3-color DFS."""
    errors: List[str] = []
    state: Dict[str, int] = {}  # 0=unvisited, 1=visiting, 2=visited
    stack: List[str] = []

    def dfs(node: str) -> None:
        state[node] = 1
        stack.append(node)
        for nxt in sorted(edges.get(node, set())):
            nxt_state = state.get(nxt, 0)
            if nxt_state == 1:
                idx = stack.index(nxt)
                cycle = " -> ".join(stack[idx:] + [nxt])
                errors.append(f"[DAG] Dependency cycle detected: {cycle}")
            elif nxt_state == 0 and nxt in edges:
                dfs(nxt)
        stack.pop()
        state[node] = 2

    for node in sorted(edges.keys()):
        if state.get(node, 0) == 0:
            dfs(node)
    return errors


def check_domain_core_purity(root: Path) -> List[str]:
    """Ensure L1 packages/domain-core has zero platform/UI/SQLite/MapLibre/RevenueCat imports."""
    errors: List[str] = []
    domain_dir = root / "packages" / "domain-core"
    if not domain_dir.exists():
        return errors

    for path in _iter_files(domain_dir):
        text = _read_text_if_scannable(path)
        if text is None:
            continue
        rel = path.relative_to(root).as_posix()
        for lineno, line in enumerate(text.splitlines(), start=1):
            stripped = line.strip()
            if stripped.startswith("//") or stripped.startswith("*") or stripped.startswith("/*"):
                continue
            for label, pattern in DOMAIN_CORE_FORBIDDEN_PATTERNS:
                if pattern.search(line):
                    errors.append(
                        f"[L1 domain-core] {rel}:{lineno}: Forbidden dependency/import ({label})"
                    )
    return errors


def check_workspace(root: Path) -> List[str]:
    errors: List[str] = []

    # 1. Layer-0 SDK boundary, path-escape, inter-SDK, and domain-leak checks.
    # Dynamically include packages/design-system when present (zero conflict with #46).
    for sdk_name in LAYER0_SDKS:
        sdk_dir = root / "packages" / sdk_name
        if sdk_name == "design-system" and not sdk_dir.exists():
            continue
        if sdk_dir.exists():
            errors.extend(check_sdk_directory(sdk_dir, sdk_name))

    # 2. Monorepo Gradle DAG layer ordering and acyclicity checks.
    edges = _extract_gradle_edges(root)
    errors.extend(_detect_cycles(edges))

    for src, targets in sorted(edges.items()):
        src_layer = MODULE_LAYERS.get(src)
        if not src_layer:
            continue
        allowed = ALLOWED_TARGET_LAYERS[src_layer]
        for dst in sorted(targets):
            dst_layer = MODULE_LAYERS.get(dst)
            if dst_layer is None:
                errors.append(
                    f"[DAG] Module '{src}' ({src_layer}) references unknown project ':{dst}'"
                )
            elif dst_layer not in allowed:
                errors.append(
                    f"[DAG] Illegal layer edge: '{src}' ({src_layer}) -> '{dst}' ({dst_layer}); "
                    f"allowed targets for {src_layer}: {sorted(allowed) or 'none'}"
                )

    # 3. L1 domain-core purity check.
    errors.extend(check_domain_core_purity(root))

    return errors


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Gate 1: TraVerse DAG, Layer-0 SDK isolation, and zero-domain boundary checker"
    )
    parser.add_argument(
        "--root",
        default=".",
        help="Monorepo root directory (default: current directory)",
    )
    parser.add_argument(
        "--sdk-dir",
        default=None,
        help="Audit a single standalone/staged SDK directory instead of the full monorepo",
    )
    parser.add_argument(
        "--sdk-name",
        default=None,
        help="SDK name for --sdk-dir mode (defaults to directory basename)",
    )
    args = parser.parse_args()

    if args.sdk_dir:
        sdk_path = Path(args.sdk_dir).resolve()
        sdk_name = args.sdk_name or sdk_path.name
        errors = check_sdk_directory(sdk_path, sdk_name)
        scope_label = f"SDK '{sdk_name}' ({sdk_path})"
    else:
        root_path = Path(args.root).resolve()
        errors = check_workspace(root_path)
        scope_label = f"workspace ({root_path})"

    if errors:
        print(f"DAG & BOUNDARIES CHECK FAILED for {scope_label}:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print(f"DAG & boundaries check: PASS ({scope_label})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
