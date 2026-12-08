#!/usr/bin/env python3
"""Gate 9: Observability Privacy, Static Lint & Binary Acceptance Gate (ADR-006 §5.2 & §8.1).

Enforces:
  1. Redacted toString() / CustomStringConvertible overrides on geo/health/privacy/pack models.
  2. Hard ban on crashpad/minidump and forbidden Sentry PII/tracing/replay/screenshot settings.
  3. iOS SwiftLint privacy rules (no privacy: .public on geo/HK, no raw print()/NSLog()).
  4. Android/KMP Detekt privacy rules (no direct android.util.Log.* or println() outside observability sinks).
  5. R8 -assumenosideeffects rules stripping android.util.Log.v/d/i in app & consumer ProGuard rules.
  6. TraVerseDiagnostics exclusion in Android backup_rules.xml & data_extraction_rules.xml.
  7. Optional APK check (--apk): libsentry*.so 16 KB PT_LOAD alignment, 0 crashpad binaries, <= 55 MiB.
"""

from __future__ import annotations

import argparse
import importlib.util
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Tuple

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent

REQUIRED_KOTLIN_REDACTED_MODELS: Dict[str, Sequence[str]] = {
    "packages/domain-core/src/commonMain/kotlin/com/traverse/domain/model/GeoModels.kt": (
        "HexId",
        "Hex",
        "GeoCoordinate",
        "Territory",
    ),
    "packages/domain-core/src/commonMain/kotlin/com/traverse/domain/model/RideModels.kt": (
        "RideProvenance",
        "TrackPoint",
        "TrackSegment",
        "Track",
        "Ride",
        "Route",
    ),
    "packages/domain-core/src/commonMain/kotlin/com/traverse/domain/model/ExplorationModels.kt": (
        "PrivacyZone",
        "Quest",
        "RegionPack",
    ),
    "packages/domain-core/src/commonMain/kotlin/com/traverse/domain/model/GarageAndImportModels.kt": (
        "Bike",
        "ActivityImport",
    ),
    "packages/domain-core/src/commonMain/kotlin/com/traverse/domain/entitlements/EntitlementModels.kt": (
        "PersistedEntitlementState",
        "QuotaState",
    ),
    "packages/platform-adapters/src/commonMain/kotlin/com/traverse/adapters/healthkit/HealthKitAdapter.kt": (
        "HealthKitWorkoutRecord",
    ),
    "packages/platform-adapters/src/commonMain/kotlin/com/traverse/adapters/location/LocationSessionAdapter.kt": (
        "RawLocationFix",
    ),
    "packages/platform-adapters/src/commonMain/kotlin/com/traverse/adapters/nativebridge/NativeBridgeContracts.kt": (
        "NativeGpsFix",
        "NativeClipCircle",
        "NativeRouteResponse",
        "NativeFogViewport",
    ),
}

REQUIRED_SWIFT_REDACTED_MODELS: Tuple[str, ...] = (
    "RedactedGeoPoint",
    "RedactedTrackPoint",
    "RedactedH3Cell",
    "RedactedPrivacyZoneRef",
    "RedactedRegionPackRef",
    "RedactedHealthKitWorkoutSummary",
)

FORBIDDEN_SENTRY_CONFIG_PATTERNS: Tuple[Tuple[str, re.Pattern[str]], ...] = (
    ("sendDefaultPii=true", re.compile(r"\b(?:is)?[Ss]endDefaultPii\s*=\s*true\b")),
    ("attachScreenshot=true", re.compile(r"\b(?:is)?[Aa]ttachScreenshot\s*=\s*true\b")),
    ("attachViewHierarchy=true", re.compile(r"\b(?:is)?[Aa]ttachViewHierarchy\s*=\s*true\b")),
    ("sessionReplayEnabled=true", re.compile(r"\bsessionReplayEnabled\s*=\s*true\b|\bSentryReplayOptions\b")),
    ("httpBreadcrumbsEnabled=true", re.compile(r"\bhttpBreadcrumbsEnabled\s*=\s*true\b")),
    ("logcatAutoInstrumentationEnabled=true", re.compile(r"\blogcatAutoInstrumentationEnabled\s*=\s*true\b")),
    ("crashpadMinidumpEnabled=true", re.compile(r"\bcrashpadMinidumpEnabled\s*=\s*true\b|\benableNdkCrashpad\s*=\s*true\b")),
    ("non-zero tracesSampleRate", re.compile(r"\btracesSampleRate\s*=\s*(?!0+(?:\.0+)?(?![0-9.]))[0-9]+(?:\.[0-9]+)?")),
    ("non-zero profilesSampleRate", re.compile(r"\bprofilesSampleRate\s*=\s*(?!0+(?:\.0+)?(?![0-9.]))[0-9]+(?:\.[0-9]+)?")),
    ("non-EU Sentry DSN", re.compile(r"ingest\.(?:us\.)?sentry\.io")),
)

SWIFT_PUBLIC_GEO_HK_RE = re.compile(
    r"privacy\s*:\s*\.public[^\n]*(?:CLLocation|CLLocationCoordinate2D|GeoPoint|GeoCoordinate|H3Cell|HexId|latDeg|lonDeg|HKWorkout|HKQuantity|HealthKit|PrivacyZone|RegionPack)"
    r"|(?:CLLocation|CLLocationCoordinate2D|GeoPoint|GeoCoordinate|H3Cell|HexId|latDeg|lonDeg|HKWorkout|HKQuantity|HealthKit|PrivacyZone|RegionPack)[^\n]*privacy\s*:\s*\.public"
)
SWIFT_RAW_PRINT_RE = re.compile(r"(?<![A-Za-z0-9_.])(?:print|NSLog)\s*\(")

KOTLIN_DIRECT_LOG_RE = re.compile(
    r"^\s*import\s+android\.util\.Log\b|\bandroid\.util\.Log\.(?:v|d|i|w|e|wtf)\s*\(|(?<![A-Za-z0-9_.])(?:println|print)\s*\("
)

POSIX_SIGNAL_HANDLER_PATTERNS: Tuple[Tuple[str, re.Pattern[str]], ...] = (
    ("sigaction/bsd_signal/sigset", re.compile(r"(?<![A-Za-z0-9_.>])(?:(?:Darwin|Glibc)\.|(?:std)?::)?(?:sigaction|bsd_signal|sigset)\s*\(")),
    ("signal(SIG*)", re.compile(r"(?<![A-Za-z0-9_.>])(?:(?:Darwin|Glibc)\.|(?:std)?::)?signal\s*\(\s*SIG(?:SEGV|BUS|ABRT)\b")),
    ("POSIX fatal signal constant (SIGSEGV/SIGBUS/SIGABRT)", re.compile(r"\b(?:SIGSEGV|SIGBUS|SIGABRT)\b")),
)


def _strip_block_comments_preserve_lines(text: str) -> str:
    def _replace(match: re.Match[str]) -> str:
        return "\n" * match.group(0).count("\n")

    return re.sub(r"/\*.*?\*/", _replace, text, flags=re.DOTALL)


def _strip_line_comments(line: str) -> str:
    match = re.search(r"(?<!:)//", line)
    return line if match is None else line[: match.start()]


def check_redacted_to_string(root: Path) -> List[str]:
    errors: List[str] = []
    for rel_path, class_names in REQUIRED_KOTLIN_REDACTED_MODELS.items():
        path = root / rel_path
        if not path.is_file():
            errors.append(f"[toString] Missing required Kotlin model file: {rel_path}")
            continue
        text = path.read_text(encoding="utf-8")
        for cls in class_names:
            # Find class declaration and inspect up to next top-level class/interface/object/EOF
            decl = re.search(rf"\b(?:data\s+|value\s+)?class\s+{re.escape(cls)}\b", text)
            if not decl:
                errors.append(f"[toString] {rel_path}: class '{cls}' not found")
                continue
            rest = text[decl.start():]
            next_decl = re.search(r"\n(?:@[^\n]+\n)*(?:public\s+|internal\s+)?(?:sealed\s+|data\s+|value\s+|enum\s+)?(?:class|interface|object)\s+", rest[1:])
            block = rest if not next_decl else rest[: next_decl.start() + 1]
            if not re.search(r"override\s+fun\s+toString\s*\(\s*\)\s*:\s*String\s*=", block):
                errors.append(f"[toString] {rel_path}: '{cls}' missing redacted override fun toString()")
            elif "<redacted>" not in block and "status=" not in block:
                errors.append(f"[toString] {rel_path}: '{cls}' toString() must return a static redacted placeholder")

    ios_obs = root / "apps/ios/Sources/TraVerseAppCore/ObservabilityPorts.swift"
    if not ios_obs.is_file():
        errors.append("[toString] Missing apps/ios/Sources/TraVerseAppCore/ObservabilityPorts.swift")
    else:
        swift_text = ios_obs.read_text(encoding="utf-8")
        for cls in REQUIRED_SWIFT_REDACTED_MODELS:
            decl = re.search(rf"\bstruct\s+{re.escape(cls)}\b", swift_text)
            if not decl:
                errors.append(f"[toString] ObservabilityPorts.swift: struct '{cls}' not found")
                continue
            rest = swift_text[decl.start():]
            next_decl = re.search(r"\npublic\s+(?:struct|enum|protocol|final\s+class|class)\s+", rest[1:])
            block = rest if not next_decl else rest[: next_decl.start() + 1]
            if "CustomStringConvertible" not in block or "<redacted>" not in block:
                errors.append(f"[toString] ObservabilityPorts.swift: '{cls}' must conform to CustomStringConvertible with <redacted>")
    return errors


def check_sentry_and_crashpad_hygiene(root: Path) -> List[str]:
    errors: List[str] = []
    scan_roots = (
        root / "packages" / "platform-adapters" / "src" / "commonMain",
        root / "packages" / "platform-adapters" / "src" / "jvmMain",
        root / "packages" / "platform-adapters" / "src" / "iosMain",
        root / "apps" / "android" / "src" / "main",
        root / "apps" / "ios" / "Sources",
    )
    for base in scan_roots:
        if not base.exists():
            continue
        for path in sorted(base.rglob("*")):
            if not path.is_file() or path.suffix not in (".kt", ".swift", ".xml"):
                continue
            rel = path.relative_to(root).as_posix()
            for lineno, raw_line in enumerate(path.read_text(encoding="utf-8", errors="replace").splitlines(), start=1):
                line = _strip_line_comments(raw_line)
                for label, pattern in FORBIDDEN_SENTRY_CONFIG_PATTERNS:
                    if pattern.search(line):
                        errors.append(f"[Sentry/Privacy] {rel}:{lineno}: forbidden configuration '{label}'")
    return errors


def check_swift_privacy_lint(root: Path) -> List[str]:
    errors: List[str] = []
    swiftlint_cfg = root / "apps/ios/.swiftlint.yml"
    if not swiftlint_cfg.is_file():
        errors.append("[SwiftLint] Missing apps/ios/.swiftlint.yml")
    else:
        cfg_text = swiftlint_cfg.read_text(encoding="utf-8")
        for rule_id in ("tv_no_public_logger_geo_hk", "tv_no_raw_print", "tv_no_nslog"):
            if rule_id not in cfg_text:
                errors.append(f"[SwiftLint] apps/ios/.swiftlint.yml missing rule '{rule_id}'")

    sources_dir = root / "apps/ios/Sources"
    if sources_dir.is_dir():
        for sw in sorted(sources_dir.rglob("*.swift")):
            rel = sw.relative_to(root).as_posix()
            for lineno, raw_line in enumerate(sw.read_text(encoding="utf-8").splitlines(), start=1):
                line = _strip_line_comments(raw_line)
                if SWIFT_PUBLIC_GEO_HK_RE.search(line):
                    errors.append(f"[SwiftLint] {rel}:{lineno}: forbidden privacy: .public with geo/HK identifier")
                if SWIFT_RAW_PRINT_RE.search(line):
                    errors.append(f"[SwiftLint] {rel}:{lineno}: forbidden raw print()/NSLog() in production iOS target")
    return errors


def check_android_logcat_lint_and_r8(root: Path) -> List[str]:
    errors: List[str] = []
    detekt_cfg = root / "apps/android/detekt-privacy.yml"
    if not detekt_cfg.is_file():
        errors.append("[Detekt] Missing apps/android/detekt-privacy.yml")
    else:
        cfg_text = detekt_cfg.read_text(encoding="utf-8")
        if "android.util.Log" not in cfg_text or "kotlin.io.println" not in cfg_text:
            errors.append("[Detekt] apps/android/detekt-privacy.yml must ban android.util.Log and kotlin.io.println")

    kotlin_main_roots = (
        root / "packages/domain-core/src/commonMain",
        root / "packages/storage/src/commonMain",
        root / "packages/storage/src/jvmMain",
        root / "packages/presentation-core/src/commonMain",
        root / "packages/platform-adapters/src/commonMain",
        root / "packages/platform-adapters/src/jvmMain",
        root / "packages/platform-adapters/src/iosMain",
        root / "apps/android/src/main",
    )
    for base in kotlin_main_roots:
        if not base.is_dir():
            continue
        for kt in sorted(base.rglob("*.kt")):
            rel = kt.relative_to(root).as_posix()
            if "/observability/" in rel:
                continue
            for lineno, raw_line in enumerate(kt.read_text(encoding="utf-8").splitlines(), start=1):
                line = _strip_line_comments(raw_line)
                if KOTLIN_DIRECT_LOG_RE.search(line):
                    errors.append(f"[AndroidLint] {rel}:{lineno}: forbidden direct Logcat or print()/println() outside observability sinks")

    for pro_rel in ("apps/android/proguard-rules.pro", "packages/platform-adapters/proguard/consumer-rules.pro"):
        pro_path = root / pro_rel
        if not pro_path.is_file():
            errors.append(f"[R8] Missing ProGuard/R8 rules file: {pro_rel}")
            continue
        text = pro_path.read_text(encoding="utf-8")
        if "-assumenosideeffects class android.util.Log" not in text:
            errors.append(f"[R8] {pro_rel}: missing '-assumenosideeffects class android.util.Log'")
        for method in ("int v(", "int d(", "int i("):
            if method not in text:
                errors.append(f"[R8] {pro_rel}: missing android.util.Log.{method}...) strip rule")

    gradle_app = root / "apps/android/build.gradle.kts"
    if gradle_app.is_file():
        if "proguard-rules.pro" not in gradle_app.read_text(encoding="utf-8"):
            errors.append("[R8] apps/android/build.gradle.kts must wire proguard-rules.pro for release builds")

    for xml_rel in (
        "apps/android/src/main/res/xml/backup_rules.xml",
        "apps/android/src/main/res/xml/data_extraction_rules.xml",
    ):
        xml_path = root / xml_rel
        if not xml_path.is_file():
            errors.append(f"[Backup] Missing {xml_rel}")
            continue
        try:
            rules = ET.parse(xml_path).getroot()
        except (OSError, ET.ParseError) as exc:
            errors.append(f"[Backup] {xml_rel}: unreadable backup rules ({exc})")
            continue
        if xml_path.name == "backup_rules.xml":
            sections = [rules]
            valid = rules.tag == "full-backup-content"
        else:
            sections = list(rules)
            valid = rules.tag == "data-extraction-rules" and sorted(s.tag for s in sections) == [
                "cloud-backup", "device-transfer"
            ]
        for section in sections:
            valid = valid and len(section) == 1 and section[0].tag == "include" and (
                section[0].attrib == {"domain": "file", "path": "storage/"} and len(section[0]) == 0
            )
        if not valid:
            errors.append(f"[Backup] {xml_rel}: each backup mode must allow only files/storage/")

    manifest_path = root / "apps/android/src/main/AndroidManifest.xml"
    if not manifest_path.is_file():
        errors.append("[AndroidManifest] Missing apps/android/src/main/AndroidManifest.xml")
    else:
        manifest_text = manifest_path.read_text(encoding="utf-8")
        if "android.permission.INTERNET" not in manifest_text:
            errors.append(
                "[AndroidManifest] apps/android/src/main/AndroidManifest.xml must declare android.permission.INTERNET for EU Sentry transport"
            )
    return errors


def check_no_custom_posix_signal_handlers(root: Path) -> List[str]:
    # INVARIANT: ADR-006 §4.4 — strictly 0 custom POSIX signal handlers (SIGSEGV/SIGBUS/SIGABRT) in native/app production code.
    errors: List[str] = []
    scan_roots = (
        root / "packages" / "platform-adapters" / "native" / "include",
        root / "packages" / "platform-adapters" / "native" / "src",
        root / "apps" / "ios" / "Sources",
        root / "apps" / "android" / "src" / "main",
    )
    allowed_suffixes = {".c", ".cc", ".cpp", ".cxx", ".h", ".hh", ".hpp", ".m", ".mm", ".swift", ".kt", ".java"}
    for base in scan_roots:
        if not base.is_dir():
            continue
        for path in sorted(base.rglob("*")):
            if not path.is_file() or path.suffix not in allowed_suffixes:
                continue
            rel = path.relative_to(root).as_posix()
            stripped = _strip_block_comments_preserve_lines(path.read_text(encoding="utf-8", errors="replace"))
            for lineno, raw_line in enumerate(stripped.splitlines(), start=1):
                line = _strip_line_comments(raw_line)
                for label, pattern in POSIX_SIGNAL_HANDLER_PATTERNS:
                    if pattern.search(line):
                        errors.append(
                            f"[SignalBan] {rel}:{lineno}: forbidden custom POSIX signal handler or fatal signal '{label}'"
                        )
                        break
    return errors


def check_apk_observability(apk_path: Path, max_size_mb: float = 55.0) -> List[str]:
    spec = importlib.util.spec_from_file_location("traverse_gate3_for_gate9", SCRIPTS_DIR / "check-apk-gate3.py")
    if spec is None or spec.loader is None:
        return ["[Gate9/APK] Unable to load scripts/check-apk-gate3.py"]
    mod = importlib.util.module_from_spec(spec)
    sys.modules["traverse_gate3_for_gate9"] = mod
    spec.loader.exec_module(mod)
    report = mod.audit_apk(apk_path=apk_path, max_size_mb=max_size_mb, require_zipalign=False)
    return [f"[Gate9/APK] {err}" for err in report.errors]


def run_all_checks(root: Path, apk_path: Optional[Path] = None, max_size_mb: float = 55.0) -> List[str]:
    errors: List[str] = []
    errors.extend(check_redacted_to_string(root))
    errors.extend(check_sentry_and_crashpad_hygiene(root))
    errors.extend(check_swift_privacy_lint(root))
    errors.extend(check_android_logcat_lint_and_r8(root))
    errors.extend(check_no_custom_posix_signal_handlers(root))
    if apk_path is not None:
        errors.extend(check_apk_observability(apk_path, max_size_mb=max_size_mb))
    return errors


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Gate 9: Observability privacy & static lint gate (ADR-006)")
    parser.add_argument("--root", default=str(REPO_ROOT), help="Monorepo root directory")
    parser.add_argument("--apk", default=None, help="Optional APK path to audit libsentry*.so 16 KB PT_LOAD & crashpad ban")
    parser.add_argument("--max-size-mb", type=float, default=55.0, help="APK size ceiling in MiB")
    args = parser.parse_args(argv)

    root = Path(args.root).resolve()
    apk = Path(args.apk).resolve() if args.apk else None
    errors = run_all_checks(root, apk_path=apk, max_size_mb=args.max_size_mb)
    if errors:
        print("OBSERVABILITY GATE 9 CHECK FAILED:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print(f"Observability Gate 9 static check: PASS ({root.name})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
