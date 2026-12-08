from __future__ import annotations

import importlib.util
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPT_PATH = REPO_ROOT / "scripts" / "check-observability-gate9.py"


def _load_gate9():
    spec = importlib.util.spec_from_file_location("check_obs_gate9_mod", SCRIPT_PATH)
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    sys.modules["check_obs_gate9_mod"] = mod
    spec.loader.exec_module(mod)
    return mod


GATE9 = _load_gate9()


class TestObservabilityGate9(unittest.TestCase):
    def test_current_repository_passes_gate9_static_checks(self) -> None:
        errors = GATE9.run_all_checks(REPO_ROOT)
        self.assertEqual(errors, [], f"Repo failed Gate 9 static checks: {errors}")

    def test_detects_forbidden_sentry_pii_and_crashpad_flags(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            bad_kt = root / "apps/android/src/main/kotlin/com/traverse/BadSentry.kt"
            bad_kt.parent.mkdir(parents=True)
            bad_kt.write_text(
                "val cfg = listOf(sendDefaultPii = true, crashpadMinidumpEnabled = true, tracesSampleRate = 0.5)\n"
                "val dsn = \"https://k@o1.ingest.us.sentry.io/1\"\n",
                encoding="utf-8",
            )
            errs = GATE9.check_sentry_and_crashpad_hygiene(root)
            self.assertTrue(any("sendDefaultPii=true" in e for e in errs), errs)
            self.assertTrue(any("crashpadMinidumpEnabled=true" in e for e in errs), errs)
            self.assertTrue(any("tracesSampleRate" in e for e in errs), errs)
            self.assertTrue(any("non-EU Sentry DSN" in e for e in errs), errs)

    def test_detects_swift_public_logger_geo_leak_and_raw_print(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            (root / "apps/ios").mkdir(parents=True)
            shutil.copy(REPO_ROOT / "apps/ios/.swiftlint.yml", root / "apps/ios/.swiftlint.yml")
            bad_sw = root / "apps/ios/Sources/TraVerseAppCore/BadLog.swift"
            bad_sw.parent.mkdir(parents=True)
            bad_sw.write_text(
                'logger.info("loc=\\(CLLocationCoordinate2D(), privacy: .public)")\n'
                'print("debug leak")\n'
                'NSLog("legacy leak")\n',
                encoding="utf-8",
            )
            errs = GATE9.check_swift_privacy_lint(root)
            self.assertTrue(any("privacy: .public" in e for e in errs), errs)
            self.assertTrue(any("raw print()/NSLog()" in e for e in errs), errs)

    def test_detects_android_direct_logcat_and_missing_r8_strip_or_backup_exclusion(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            bad_kt = root / "apps/android/src/main/kotlin/com/traverse/BadLogcat.kt"
            bad_kt.parent.mkdir(parents=True)
            bad_kt.write_text("import android.util.Log\nfun x() { println(\"hi\") }\n", encoding="utf-8")
            errs = GATE9.check_android_logcat_lint_and_r8(root)
            self.assertTrue(any("BadLogcat.kt" in e for e in errs), errs)
            self.assertTrue(any("proguard-rules.pro" in e for e in errs), errs)
            self.assertTrue(any("backup_rules.xml" in e for e in errs), errs)
            self.assertTrue(any("AndroidManifest" in e for e in errs), errs)

    def test_backup_allowlist_covers_every_transfer_mode(self) -> None:
        rule = '<include domain="file" path="storage/" />'
        cloud = f"<cloud-backup>{rule}</cloud-backup>"
        transfer = f"<device-transfer>{rule}</device-transfer>"
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            xml = root / "apps/android/src/main/res/xml"
            xml.mkdir(parents=True)
            legacy = xml / "backup_rules.xml"
            modern = xml / "data_extraction_rules.xml"
            legacy.write_text(f"<full-backup-content>{rule}</full-backup-content>")
            modern.write_text(f"<data-extraction-rules>{cloud}{transfer}</data-extraction-rules>")

            def errors():
                return [error for error in GATE9.check_android_logcat_lint_and_r8(root) if "[Backup]" in error]

            self.assertEqual([], errors())
            for domain, path in (("root", "storage/"), ("file", "."), ("file", "/"), ("file", ""),
                                 ("file", "TraVerseDiagnostics/"), ("file", "healthkit/hk.sqlite")):
                with self.subTest(domain=domain, path=path):
                    extra = f'<include domain="{domain}" path="{path}" />'
                    legacy.write_text(f"<full-backup-content>{rule}{extra}</full-backup-content>")
                    self.assertTrue(errors())
            legacy.write_text(f"<full-backup-content>{rule}</full-backup-content>")
            for sections in (cloud, cloud + cloud, cloud + "<device-transfer/>", transfer + "<broken"):
                modern.write_text(f"<data-extraction-rules>{sections}</data-extraction-rules>")
                self.assertTrue(errors())

    def test_detects_missing_internet_permission_in_android_manifest(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            manifest = root / "apps/android/src/main/AndroidManifest.xml"
            manifest.parent.mkdir(parents=True)
            manifest.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                '<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n'
                '    <application android:label="TraVerse" />\n'
                '</manifest>\n',
                encoding="utf-8",
            )
            errs = GATE9.check_android_logcat_lint_and_r8(root)
            self.assertTrue(any("android.permission.INTERNET" in e for e in errs), errs)

    def test_detects_custom_posix_signal_handlers_and_ignores_comments_and_semaphore_signal(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            bad_cpp = root / "packages/platform-adapters/native/src/bad_sig.cpp"
            bad_cpp.parent.mkdir(parents=True)
            bad_cpp.write_text(
                "// INVARIANT: ADR-006 §4.4 bans SIGSEGV/SIGBUS/SIGABRT handlers\n"
                "/* Block comment mentioning sigaction(SIGSEGV, ...) */\n"
                "void install() { sigaction(SIGSEGV, nullptr, nullptr); std::signal(SIGBUS, nullptr); }\n",
                encoding="utf-8",
            )
            bad_swift = root / "apps/ios/Sources/TraVerseAppCore/BadSig.swift"
            bad_swift.parent.mkdir(parents=True)
            bad_swift.write_text(
                "func ok(sem: DispatchSemaphore) { sem.signal() }\n"
                "func bad() { Darwin.signal(SIGABRT, SIG_IGN) }\n",
                encoding="utf-8",
            )
            errs = GATE9.check_no_custom_posix_signal_handlers(root)
            self.assertEqual(len(errs), 2, f"Expected exactly 2 real violations (1 C++ + 1 Swift), got: {errs}")
            self.assertTrue(any("bad_sig.cpp:3" in e for e in errs), errs)
            self.assertTrue(any("BadSig.swift:2" in e for e in errs), errs)


if __name__ == "__main__":
    unittest.main()
