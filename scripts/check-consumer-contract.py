#!/usr/bin/env python3
from __future__ import annotations

import argparse
import platform
import re
import shutil
import subprocess
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Tuple

SEMVER_TAG_RE = re.compile(r"^v\d+\.\d+\.\d+$")
PARENT_ESCAPE_RE = re.compile(r"(?:^|[\s\"'(=,:;])(?:\.\./|\.\.\\)")
IGNORED_DIR_NAMES = {".git", ".build", "build", ".gradle", ".cxx", ".swiftpm", "__pycache__"}

TEXT_SUFFIXES = {
    ".cmake", ".txt", ".h", ".hh", ".hpp", ".c", ".cc", ".cpp", ".cxx",
    ".swift", ".kt", ".kts", ".java", ".json", ".yml", ".yaml", ".pro", ".md",
}

DEFAULT_NATIVE_SDK_TAG = "v1.0.0"
DEFAULT_DESIGN_SYSTEM_TAG = "v1.0.0"

PUBLISHED_SDK_REPOS: Dict[str, str] = {
    "design-system": "https://github.com/iiiivaska/traverse-design-system.git",
    "ride-recording-core": "https://github.com/iiiivaska/traverse-ride-recording-core.git",
    "offline-routing-core": "https://github.com/iiiivaska/traverse-offline-routing-core.git",
    "map-fog-engine": "https://github.com/iiiivaska/traverse-map-fog-engine.git",
}

REQUIRED_SWIFTPM_PRODUCTS: Tuple[str, ...] = (
    "TraVerseDesignSystem",
    "RideRecordingCore",
    "OfflineRoutingCore",
    "MapFogEngine",
)

PROGUARD_KEEP_RULE_RE = re.compile(
    r"(-keep[a-zA-Z]*)(?:,[a-zA-Z0-9_,]+)?\s+([^{;\n]+?)\s*\{([^}]*)\}",
    re.MULTILINE | re.DOTALL,
)
CLASS_SPEC_RE = re.compile(r"\b(?:class|interface|enum)\s+([A-Za-z0-9_.*$]+)")
NATIVE_METHODS_RE = re.compile(r"\bnative\s+<methods>\s*;")
WILDCARD_MEMBERS_RE = re.compile(r"(?:^|[;\s])\*\s*;")
KOTLIN_PACKAGE_RE = re.compile(r"^\s*package\s+([A-Za-z0-9_.]+)", re.MULTILINE)
KOTLIN_CLASS_RE = re.compile(r"\b(?:class|object)\s+([A-Za-z0-9_]+)")
KOTLIN_EXTERNAL_FUN_RE = re.compile(r"\bexternal\s+fun\s+[A-Za-z0-9_]+\s*\(")
JAVA_NATIVE_METHOD_RE = re.compile(r"\bnative\s+[A-Za-z0-9_<>\[\].,\s]+\s+[A-Za-z0-9_]+\s*\(")


@dataclass(frozen=True)
class ProGuardRule:
    directive: str
    class_pattern: str
    body: str


@dataclass(frozen=True)
class R8ModuleContract:
    rel_path: str
    required_classes: Tuple[str, ...]
    require_native_methods_for: Tuple[str, ...]


REQUIRED_R8_CONTRACTS: Tuple[R8ModuleContract, ...] = (
    R8ModuleContract(
        rel_path="packages/platform-adapters/proguard/consumer-rules.pro",
        required_classes=(
            "com.traverse.adapters.nativebridge.JvmJniNativeBridge",
            "com.traverse.adapters.nativebridge.JvmJniNativeBridge$Companion",
        ),
        require_native_methods_for=(
            "com.traverse.adapters.nativebridge.JvmJniNativeBridge",
            "com.traverse.adapters.nativebridge.JvmJniNativeBridge$Companion",
        ),
    ),
    R8ModuleContract(
        rel_path="packages/ride-recording-core/android/consumer-rules.pro",
        required_classes=("com.traverse.riderecording.NativeLoader",),
        require_native_methods_for=("com.traverse.riderecording.NativeBridge",),
    ),
    R8ModuleContract(
        rel_path="packages/offline-routing-core/android/consumer-rules.pro",
        required_classes=("com.traverse.offlinerouting.NativeLoader",),
        require_native_methods_for=("com.traverse.offlinerouting.NativeBridge",),
    ),
    R8ModuleContract(
        rel_path="packages/map-fog-engine/android/consumer-rules.pro",
        required_classes=(
            "com.traverse.mapfog.NativeLoader",
            "com.traverse.mapfog.FogLayerNative",
        ),
        require_native_methods_for=("com.traverse.mapfog.FogLayerNative",),
    ),
    R8ModuleContract(
        rel_path="packages/design-system/consumer-rules.pro",
        required_classes=(
            "com.traverse.designsystem.generated.DesignTokens",
            "com.traverse.designsystem.TvSurfaceMode",
            "com.traverse.designsystem.TvGlassSurfaceRecipe",
        ),
        require_native_methods_for=(),
    ),
)


def strip_proguard_comments(text: str) -> str:
    cleaned: List[str] = []
    for line in text.splitlines():
        idx = line.find("#")
        cleaned.append(line[:idx] if idx >= 0 else line)
    return "\n".join(cleaned)


def parse_proguard_rules(text: str) -> Tuple[List[ProGuardRule], List[str]]:
    stripped = strip_proguard_comments(text)
    errors: List[str] = []
    if stripped.count("{") != stripped.count("}"):
        errors.append("Unbalanced '{' / '}' braces in ProGuard/R8 rules")
        return [], errors

    rules: List[ProGuardRule] = []
    for match in PROGUARD_KEEP_RULE_RE.finditer(stripped):
        directive, header, body = match.group(1), match.group(2), match.group(3)
        cls_match = CLASS_SPEC_RE.search(header)
        if not cls_match:
            continue
        rules.append(
            ProGuardRule(
                directive=directive,
                class_pattern=cls_match.group(1),
                body=body,
            )
        )
    return rules, errors


def proguard_class_matches(pattern: str, fqcn: str) -> bool:
    # INVARIANT: ProGuard '**' spans package separators; '*' stays within a single segment.
    regex_parts: List[str] = ["^"]
    i = 0
    while i < len(pattern):
        if pattern[i : i + 2] == "**":
            regex_parts.append(".*")
            i += 2
        elif pattern[i] == "*":
            regex_parts.append("[^.]*")
            i += 1
        else:
            regex_parts.append(re.escape(pattern[i]))
            i += 1
    regex_parts.append("$")
    return re.match("".join(regex_parts), fqcn) is not None


def _rule_preserves_native_methods(rule: ProGuardRule) -> bool:
    return bool(NATIVE_METHODS_RE.search(rule.body))


def _strip_code_comments(text: str) -> str:
    no_block = re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)
    return re.sub(r"//.*", "", no_block)


def _find_jni_classes_in_package(pkg_dir: Path) -> List[str]:
    classes: List[str] = []
    if not pkg_dir.is_dir():
        return classes

    for path in sorted(pkg_dir.rglob("*")):
        if not path.is_file() or path.is_symlink():
            continue
        if any(part in IGNORED_DIR_NAMES for part in path.relative_to(pkg_dir).parts):
            continue
        suffix = path.suffix.lower()
        if suffix not in {".kt", ".java"}:
            continue
        if "test" in {p.lower() for p in path.relative_to(pkg_dir).parts}:
            continue
        try:
            raw = path.read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        code = _strip_code_comments(raw)
        has_native = (
            bool(KOTLIN_EXTERNAL_FUN_RE.search(code))
            if suffix == ".kt"
            else bool(JAVA_NATIVE_METHOD_RE.search(code))
        )
        if not has_native:
            continue
        pkg_match = KOTLIN_PACKAGE_RE.search(code)
        if not pkg_match:
            continue
        declared_names = KOTLIN_CLASS_RE.findall(code)
        if not declared_names:
            continue
        cls_name = path.stem if path.stem in declared_names else declared_names[0]
        classes.append(f"{pkg_match.group(1)}.{cls_name}")
    return sorted(set(classes))


def verify_r8_rules(root: Path) -> List[str]:
    errors: List[str] = []
    parsed_by_pkg: Dict[str, List[ProGuardRule]] = {}

    for contract in REQUIRED_R8_CONTRACTS:
        rule_path = root / contract.rel_path
        if not rule_path.is_file():
            errors.append(f"[R8] Missing required consumer-rules.pro: {contract.rel_path}")
            continue
        text = rule_path.read_text(encoding="utf-8", errors="replace")
        rules, parse_errors = parse_proguard_rules(text)
        for err in parse_errors:
            errors.append(f"[R8] {contract.rel_path}: {err}")
        if not rules:
            errors.append(f"[R8] {contract.rel_path}: No active -keep* rules found")
            continue

        pkg_name = Path(contract.rel_path).parts[1]
        parsed_by_pkg.setdefault(pkg_name, []).extend(rules)

        for fqcn in contract.required_classes:
            if not any(proguard_class_matches(r.class_pattern, fqcn) for r in rules):
                errors.append(
                    f"[R8] {contract.rel_path}: Missing -keep* rule matching '{fqcn}'"
                )

        for fqcn in contract.require_native_methods_for:
            matching = [r for r in rules if proguard_class_matches(r.class_pattern, fqcn)]
            if not any(_rule_preserves_native_methods(r) for r in matching):
                errors.append(
                    f"[R8] {contract.rel_path}: Missing 'native <methods>;' keep rule for JNI class '{fqcn}'"
                )

    packages_dir = root / "packages"
    if packages_dir.is_dir():
        for pkg_dir in sorted(p for p in packages_dir.iterdir() if p.is_dir()):
            jni_classes = _find_jni_classes_in_package(pkg_dir)
            if not jni_classes:
                continue
            pkg_rules = parsed_by_pkg.get(pkg_dir.name, [])
            if not pkg_rules:
                for extra_pro in sorted(pkg_dir.rglob("consumer-rules.pro")):
                    extra_rules, parse_errs = parse_proguard_rules(
                        extra_pro.read_text(encoding="utf-8", errors="replace")
                    )
                    for err in parse_errs:
                        errors.append(f"[R8] {extra_pro.relative_to(root).as_posix()}: {err}")
                    pkg_rules.extend(extra_rules)
            for fqcn in jni_classes:
                matching = [r for r in pkg_rules if proguard_class_matches(r.class_pattern, fqcn)]
                if not any(_rule_preserves_native_methods(r) for r in matching):
                    errors.append(
                        f"[R8] packages/{pkg_dir.name}: JNI class '{fqcn}' declares native/external "
                        f"methods without a matching 'native <methods>;' keep rule in consumer-rules.pro"
                    )

    return errors


def _iter_consumer_files(base: Path) -> Iterable[Path]:
    if not base.exists():
        return
    for path in sorted(base.rglob("*")):
        if not path.is_file() or path.is_symlink():
            continue
        if any(part in IGNORED_DIR_NAMES for part in path.relative_to(base).parts):
            continue
        yield path


def verify_consumer_manifests(root: Path) -> List[str]:
    errors: List[str] = []
    consumer_root = root / "tests" / "consumer-contract"
    if not consumer_root.is_dir():
        return ["[Manifest] Missing tests/consumer-contract directory"]

    for path in _iter_consumer_files(consumer_root):
        if path.suffix.lower() not in TEXT_SUFFIXES and path.name not in {"CMakeLists.txt", "Package.swift"}:
            continue
        rel = path.relative_to(root).as_posix()
        text = path.read_text(encoding="utf-8", errors="replace")
        for lineno, line in enumerate(text.splitlines(), start=1):
            if PARENT_ESCAPE_RE.search(line):
                errors.append(
                    f"[Manifest] {rel}:{lineno}: Forbidden parent path escape ('../') in consumer contract"
                )

    cmake_dir = consumer_root / "cmake-dual-sdk"
    cmake_file = cmake_dir / "CMakeLists.txt"
    cmake_main = cmake_dir / "main.cpp"
    if not cmake_file.is_file():
        errors.append("[Manifest] Missing tests/consumer-contract/cmake-dual-sdk/CMakeLists.txt")
    else:
        cmake_text = cmake_file.read_text(encoding="utf-8", errors="replace")
        if not re.search(r"TRAVERSE_UNIFIED_BUILD\s+OFF", cmake_text):
            errors.append(
                "[Manifest] cmake-dual-sdk/CMakeLists.txt must enforce standalone TRAVERSE_UNIFIED_BUILD OFF"
            )
        for sdk_key in ("ride-recording-core", "offline-routing-core"):
            repo_url = PUBLISHED_SDK_REPOS[sdk_key]
            if repo_url not in cmake_text:
                errors.append(
                    f"[Manifest] cmake-dual-sdk/CMakeLists.txt missing published repo URL '{repo_url}'"
                )
        if not re.search(r'TRAVERSE_SDK_TAG\s+"v\d+\.\d+\.\d+"', cmake_text):
            errors.append(
                "[Manifest] cmake-dual-sdk/CMakeLists.txt must pin a SemVer default TRAVERSE_SDK_TAG (vX.Y.Z)"
            )

    if not cmake_main.is_file():
        errors.append("[Manifest] Missing tests/consumer-contract/cmake-dual-sdk/main.cpp")
    else:
        main_text = cmake_main.read_text(encoding="utf-8", errors="replace")
        for header in ("tv_rec_core.h", "tv_route_core.h"):
            if header not in main_text:
                errors.append(f"[Manifest] cmake-dual-sdk/main.cpp must include '{header}'")

    swiftpm_dir = consumer_root / "swiftpm-all-sdks"
    package_swift = swiftpm_dir / "Package.swift"
    if not package_swift.is_file():
        errors.append("[Manifest] Missing tests/consumer-contract/swiftpm-all-sdks/Package.swift")
    else:
        pkg_text = package_swift.read_text(encoding="utf-8", errors="replace")
        if re.search(r"\.package\(\s*path\s*:", pkg_text):
            errors.append(
                "[Manifest] swiftpm-all-sdks/Package.swift must not use local path: dependencies"
            )
        for repo_url in PUBLISHED_SDK_REPOS.values():
            dep_pattern = re.compile(
                r'\.package\(\s*url:\s*"' + re.escape(repo_url) + r'"\s*,\s*exact:\s*"\d+\.\d+\.\d+"\s*\)'
            )
            if not dep_pattern.search(pkg_text):
                errors.append(
                    f"[Manifest] swiftpm-all-sdks/Package.swift must pin '{repo_url}' with an exact SemVer tag"
                )
        for product in REQUIRED_SWIFTPM_PRODUCTS:
            if f'name: "{product}"' not in pkg_text:
                errors.append(
                    f"[Manifest] swiftpm-all-sdks/Package.swift missing product dependency '{product}'"
                )
        if '.iOS("16.4")' not in pkg_text or ".macOS(.v13)" not in pkg_text:
            errors.append(
                "[Manifest] swiftpm-all-sdks/Package.swift must declare compatible platforms .iOS(\"16.4\") and .macOS(.v13)"
            )

    return errors


def _validate_sdk_tag(sdk_tag: str, flag_name: str = "--sdk-tag") -> str:
    if not SEMVER_TAG_RE.match(sdk_tag):
        raise ValueError(f"Invalid {flag_name} '{sdk_tag}': expected SemVer tag vX.Y.Z")
    return sdk_tag


def resolve_sdk_tags(
    sdk_tag: Optional[str] = None,
    native_sdk_tag: Optional[str] = None,
    design_system_tag: Optional[str] = None,
) -> Tuple[str, str]:
    fallback = _validate_sdk_tag(sdk_tag, "--sdk-tag") if sdk_tag is not None else None
    resolved_native = _validate_sdk_tag(
        native_sdk_tag
        if native_sdk_tag is not None
        else (fallback if fallback is not None else DEFAULT_NATIVE_SDK_TAG),
        "--native-sdk-tag",
    )
    resolved_design_system = _validate_sdk_tag(
        design_system_tag
        if design_system_tag is not None
        else (fallback if fallback is not None else DEFAULT_DESIGN_SYSTEM_TAG),
        "--design-system-tag",
    )
    return resolved_native, resolved_design_system


def rewrite_swiftpm_package_manifest(
    manifest_text: str,
    native_sdk_tag: str,
    design_system_tag: str,
) -> str:
    native_semver = _validate_sdk_tag(native_sdk_tag, "--native-sdk-tag").lstrip("v")
    design_system_semver = _validate_sdk_tag(design_system_tag, "--design-system-tag").lstrip("v")

    updated = manifest_text
    for sdk_key, repo_url in PUBLISHED_SDK_REPOS.items():
        target_semver = design_system_semver if sdk_key == "design-system" else native_semver
        dep_pattern = re.compile(
            r'(\.package\(\s*url:\s*"'
            + re.escape(repo_url)
            + r'"\s*,\s*exact:\s*")(\d+\.\d+\.\d+)("\s*\))'
        )
        updated, count = dep_pattern.subn(rf"\g<1>{target_semver}\g<3>", updated)
        if count != 1:
            raise ValueError(
                f"Expected exactly 1 exact-pinned dependency for '{repo_url}' in Package.swift, found {count}"
            )
    return updated


def _ensure_outside_monorepo(work_dir: Path, root: Path) -> Path:
    resolved_work = work_dir.expanduser().resolve()
    resolved_root = root.expanduser().resolve()
    is_inside_root = False
    try:
        resolved_work.relative_to(resolved_root)
        is_inside_root = True
    except ValueError:
        pass
    if is_inside_root:
        raise ValueError(
            f"Consumer test work_dir '{resolved_work}' must be outside monorepo '{resolved_root}'"
        )

    is_ancestor_of_root = False
    try:
        resolved_root.relative_to(resolved_work)
        is_ancestor_of_root = True
    except ValueError:
        pass
    if is_ancestor_of_root:
        raise ValueError(
            f"Consumer test work_dir '{resolved_work}' must not be an ancestor of monorepo '{resolved_root}'"
        )
    return resolved_work


def _run(cmd: Sequence[str], cwd: Optional[Path] = None) -> None:
    print(f"+ {' '.join(cmd)}", flush=True)
    subprocess.run(cmd, cwd=str(cwd) if cwd else None, check=True)


def _find_shared_lib(build_dir: Path, base_name: str) -> Path:
    suffix = ".dylib" if platform.system() == "Darwin" else ".so"
    matches = sorted(build_dir.rglob(f"{base_name}{suffix}"))
    if not matches:
        raise FileNotFoundError(f"Expected shared library {base_name}{suffix} under {build_dir}")
    return matches[0]


def run_cmake_dual_sdk(
    root: Path,
    sdk_tag: str,
    work_dir: Path,
    rec_sdk_dir: Optional[Path] = None,
    route_sdk_dir: Optional[Path] = None,
) -> None:
    _validate_sdk_tag(sdk_tag)
    base_dir = _ensure_outside_monorepo(work_dir, root)
    base_dir.mkdir(parents=True, exist_ok=True)

    # INVARIANT: Never rmtree caller-owned work_dir; isolate inside a dedicated ephemeral subdir.
    with tempfile.TemporaryDirectory(prefix="traverse-cmake-dual-sdk-", dir=str(base_dir)) as run_tmp:
        isolated = Path(run_tmp)
        project_dst = isolated / "project"
        shutil.copytree(
            root / "tests" / "consumer-contract" / "cmake-dual-sdk",
            project_dst,
            ignore=shutil.ignore_patterns("build", "_deps"),
        )

        sdks_dir = isolated / "sdks"
        sdks_dir.mkdir(parents=True, exist_ok=True)

        if rec_sdk_dir is None:
            resolved_rec_dir = sdks_dir / "traverse-ride-recording-core"
            _run(
                [
                    "git",
                    "clone",
                    "--depth",
                    "1",
                    "--branch",
                    sdk_tag,
                    PUBLISHED_SDK_REPOS["ride-recording-core"],
                    str(resolved_rec_dir),
                ]
            )
        else:
            resolved_rec_dir = rec_sdk_dir.expanduser().resolve()

        if route_sdk_dir is None:
            resolved_route_dir = sdks_dir / "traverse-offline-routing-core"
            _run(
                [
                    "git",
                    "clone",
                    "--depth",
                    "1",
                    "--branch",
                    sdk_tag,
                    PUBLISHED_SDK_REPOS["offline-routing-core"],
                    str(resolved_route_dir),
                ]
            )
        else:
            resolved_route_dir = route_sdk_dir.expanduser().resolve()

        build_dir = isolated / "build"
        _run(
            [
                "cmake",
                "-S",
                str(project_dst),
                "-B",
                str(build_dir),
                f"-DTRAVERSE_REC_SDK_DIR={resolved_rec_dir}",
                f"-DTRAVERSE_ROUTE_SDK_DIR={resolved_route_dir}",
            ]
        )
        _run(["cmake", "--build", str(build_dir)])
        _run(["ctest", "--test-dir", str(build_dir), "--output-on-failure", "-V"])

        rec_lib = _find_shared_lib(build_dir, "libtraverse_ride_recording_core")
        route_lib = _find_shared_lib(build_dir, "libtraverse_offline_routing_core")

        hygiene_script = root / "scripts" / "check-symbol-hygiene.py"
        _run(
            [
                sys.executable,
                str(hygiene_script),
                str(rec_lib),
                "--require-symbol",
                "tv_rec_abi_version",
                "--require-symbol",
                "tv_rec_h3_pin_major",
                "--require-symbol",
                "tv_rec_buffer_free",
                "--require-symbol",
                "tv_rec_log_register_sink",
            ]
        )
        _run(
            [
                sys.executable,
                str(hygiene_script),
                str(route_lib),
                "--require-symbol",
                "tv_route_abi_version",
                "--require-symbol",
                "tv_route_buffer_free",
                "--require-symbol",
                "tv_route_log_register_sink",
            ]
        )

        if platform.system() == "Linux":
            elf_script = root / "scripts" / "check-elf-16kb.py"
            _run([sys.executable, str(elf_script), str(rec_lib)])
            _run([sys.executable, str(elf_script), str(route_lib)])


def run_swiftpm_all_sdks(
    root: Path,
    sdk_tag: Optional[str],
    work_dir: Path,
    *,
    native_sdk_tag: Optional[str] = None,
    design_system_tag: Optional[str] = None,
) -> None:
    resolved_native, resolved_design_system = resolve_sdk_tags(
        sdk_tag=sdk_tag,
        native_sdk_tag=native_sdk_tag,
        design_system_tag=design_system_tag,
    )
    base_dir = _ensure_outside_monorepo(work_dir, root)
    base_dir.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(prefix="traverse-swiftpm-all-sdks-", dir=str(base_dir)) as run_tmp:
        isolated = Path(run_tmp) / "swiftpm-all-sdks"
        shutil.copytree(
            root / "tests" / "consumer-contract" / "swiftpm-all-sdks",
            isolated,
            ignore=shutil.ignore_patterns(".build", ".swiftpm", "Package.resolved"),
        )

        pkg_manifest = isolated / "Package.swift"
        original = pkg_manifest.read_text(encoding="utf-8")
        updated = rewrite_swiftpm_package_manifest(
            original,
            native_sdk_tag=resolved_native,
            design_system_tag=resolved_design_system,
        )
        if updated != original:
            pkg_manifest.write_text(updated, encoding="utf-8")

        _run(["swift", "test"], cwd=isolated)


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="Gate 8: Published Consumer Contract & R8 ProGuard verifier"
    )
    parser.add_argument(
        "--root",
        default=str(Path(__file__).resolve().parent.parent),
        help="Monorepo root directory",
    )
    parser.add_argument(
        "--verify-r8",
        action="store_true",
        help="Validate R8/ProGuard consumer-rules.pro across SDKs and platform-adapters",
    )
    parser.add_argument(
        "--verify-manifests",
        action="store_true",
        help="Validate tests/consumer-contract autonomy (0 '../' escapes) and published SemVer pins",
    )
    parser.add_argument(
        "--run-cmake-dual-sdk",
        action="store_true",
        help="Clone published C++ SDK tags outside monorepo, build dual-SDK consumer, run ctest & symbol hygiene",
    )
    parser.add_argument(
        "--run-swiftpm-all-sdks",
        action="store_true",
        help="Copy swiftpm-all-sdks outside monorepo and run swift test against all 4 published SDK tags",
    )
    parser.add_argument(
        "--sdk-tag",
        default=None,
        help="Legacy unified SemVer tag fallback/override for all 4 SDKs when per-SDK flags are omitted",
    )
    parser.add_argument(
        "--native-sdk-tag",
        default=None,
        help=f"Published SemVer tag for the 3 native SDKs (default: {DEFAULT_NATIVE_SDK_TAG})",
    )
    parser.add_argument(
        "--design-system-tag",
        default=None,
        help=f"Published SemVer tag for traverse-design-system (default: {DEFAULT_DESIGN_SYSTEM_TAG})",
    )
    parser.add_argument(
        "--work-dir",
        default=None,
        help="External temp directory outside monorepo for --run-* modes",
    )
    parser.add_argument(
        "--rec-sdk-dir",
        default=None,
        help="Optional pre-cloned traverse-ride-recording-core directory for --run-cmake-dual-sdk",
    )
    parser.add_argument(
        "--route-sdk-dir",
        default=None,
        help="Optional pre-cloned traverse-offline-routing-core directory for --run-cmake-dual-sdk",
    )
    args = parser.parse_args(argv)

    root = Path(args.root).expanduser().resolve()
    run_static_default = not (
        args.verify_r8
        or args.verify_manifests
        or args.run_cmake_dual_sdk
        or args.run_swiftpm_all_sdks
    )
    do_r8 = args.verify_r8 or run_static_default
    do_manifests = args.verify_manifests or run_static_default

    errors: List[str] = []
    if do_r8:
        errors.extend(verify_r8_rules(root))
    if do_manifests:
        errors.extend(verify_consumer_manifests(root))

    if errors:
        print("CONSUMER CONTRACT CHECK FAILED:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    if do_r8:
        print("R8 consumer-rules.pro check: PASS")
    if do_manifests:
        print("Consumer manifest autonomy check: PASS")

    try:
        resolved_native, resolved_design_system = resolve_sdk_tags(
            sdk_tag=args.sdk_tag,
            native_sdk_tag=args.native_sdk_tag,
            design_system_tag=args.design_system_tag,
        )
        if args.run_cmake_dual_sdk:
            work_dir = Path(args.work_dir) if args.work_dir else Path("/tmp/consumer-check")
            run_cmake_dual_sdk(
                root=root,
                sdk_tag=resolved_native,
                work_dir=work_dir,
                rec_sdk_dir=Path(args.rec_sdk_dir) if args.rec_sdk_dir else None,
                route_sdk_dir=Path(args.route_sdk_dir) if args.route_sdk_dir else None,
            )
            print(f"CMake dual-SDK consumer check ({resolved_native}): PASS")

        if args.run_swiftpm_all_sdks:
            work_dir = Path(args.work_dir) if args.work_dir else Path("/tmp/consumer-swiftpm")
            run_swiftpm_all_sdks(
                root=root,
                sdk_tag=None,
                work_dir=work_dir,
                native_sdk_tag=resolved_native,
                design_system_tag=resolved_design_system,
            )
            print(
                f"SwiftPM all-4-SDK consumer check "
                f"(native={resolved_native}, design-system={resolved_design_system}): PASS"
            )
    except (ValueError, FileNotFoundError, subprocess.CalledProcessError) as exc:
        print(f"CONSUMER CONTRACT EXECUTION FAILED: {exc}", file=sys.stderr)
        return 1

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
