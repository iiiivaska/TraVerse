from __future__ import annotations

import importlib.util
import struct
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPT_PATH = REPO_ROOT / "scripts" / "check-apk-gate3.py"


def _load_gate3_module():
    spec = importlib.util.spec_from_file_location("check_apk_gate3", SCRIPT_PATH)
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    sys.modules["check_apk_gate3"] = mod
    spec.loader.exec_module(mod)
    return mod


GATE3 = _load_gate3_module()

CLEAN_NM_OUTPUT = """\
0000000000000000 A TRAVERSE_NATIVE_CORE_1
0000000000001000 T JNI_OnLoad@@TRAVERSE_NATIVE_CORE_1
0000000000001010 T Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_recAbiVersionNative@@TRAVERSE_NATIVE_CORE_1
0000000000001020 T tv_rec_abi_version@@TRAVERSE_NATIVE_CORE_1
0000000000001030 T tv_route_abi_version@@TRAVERSE_NATIVE_CORE_1
0000000000001040 T tv_fog_abi_version@@TRAVERSE_NATIVE_CORE_1
0000000000020000 B __bss_start
0000000000020000 D _edata
0000000000020010 B _end
"""


def _build_elf64(p_aligns: list[int]) -> bytes:
    e_ident = bytearray(16)
    e_ident[0:4] = b"\x7fELF"
    e_ident[4] = 2
    e_ident[5] = 1
    e_ident[6] = 1
    header = struct.pack(
        "<16sHHIQQQIHHHHHH",
        bytes(e_ident),
        3,
        183,
        1,
        0,
        64,
        0,
        0,
        64,
        56,
        len(p_aligns),
        0,
        0,
        0,
    )
    phdrs = bytearray()
    for idx, align in enumerate(p_aligns):
        phdrs.extend(
            struct.pack(
                "<IIQQQQQQ",
                1,
                5 if idx == 0 else 6,
                idx * 0x4000,
                idx * 0x4000,
                idx * 0x4000,
                0x100,
                0x100,
                align,
            )
        )
    return bytes(header) + bytes(phdrs)


def _write_apk(
    apk_path: Path,
    entries: dict[str, tuple[bytes, int]],
) -> None:
    with zipfile.ZipFile(apk_path, "w") as zf:
        for name, (payload, compress_type) in entries.items():
            info = zipfile.ZipInfo(name)
            info.compress_type = compress_type
            zf.writestr(info, payload)


class TestApkGate3(unittest.TestCase):
    def test_valid_unified_16kb_apk_passes(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            apk = root / "android-debug.apk"
            fake_zipalign = root / "zipalign"
            fake_zipalign.write_text("#!/bin/sh\nexit 0\n", encoding="utf-8")

            _write_apk(
                apk,
                {
                    "lib/arm64-v8a/libtraverse_native_core.so": (_build_elf64([0x4000, 0x4000]), zipfile.ZIP_STORED),
                    "AndroidManifest.xml": (b"<manifest/>", zipfile.ZIP_DEFLATED),
                },
            )

            report = GATE3.audit_apk(
                apk_path=apk,
                max_size_mb=55.0,
                require_zipalign=True,
                zipalign_bin=str(fake_zipalign),
                nm_runner=lambda _p, _m: CLEAN_NM_OUTPUT,
                zipalign_runner=lambda _z, _a: (0, "Verification successful"),
            )
            self.assertEqual(report.errors, [])
            self.assertEqual(report.zipalign_status, "passed")
            self.assertEqual(report.unified_core_entries, ["lib/arm64-v8a/libtraverse_native_core.so"])

    def test_exceeding_size_budget_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            apk = Path(td) / "oversized.apk"
            _write_apk(
                apk,
                {
                    "lib/arm64-v8a/libtraverse_native_core.so": (_build_elf64([0x4000]), zipfile.ZIP_STORED),
                    "assets/blob.bin": (b"A" * (2 * 1024 * 1024), zipfile.ZIP_STORED),
                },
            )

            report = GATE3.audit_apk(
                apk_path=apk,
                max_size_mb=1.0,
                require_zipalign=False,
                nm_runner=lambda _p, _m: CLEAN_NM_OUTPUT,
                zipalign_runner=lambda _z, _a: (0, ""),
            )
            self.assertTrue(any("exceeds Gate 3 budget" in err for err in report.errors), report.errors)

    def test_duplicate_standalone_l0_so_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            apk = Path(td) / "duplicate.apk"
            _write_apk(
                apk,
                {
                    "lib/arm64-v8a/libtraverse_native_core.so": (_build_elf64([0x4000]), zipfile.ZIP_STORED),
                    "lib/arm64-v8a/libtraverse_ride_recording_core.so": (_build_elf64([0x4000]), zipfile.ZIP_STORED),
                },
            )

            report = GATE3.audit_apk(
                apk_path=apk,
                require_zipalign=False,
                nm_runner=lambda _p, _m: CLEAN_NM_OUTPUT,
                zipalign_runner=lambda _z, _a: (0, ""),
            )
            self.assertTrue(
                any("libtraverse_ride_recording_core.so" in err and "forbidden standalone" in err for err in report.errors),
                report.errors,
            )

    def test_missing_unified_native_core_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            apk = Path(td) / "missing-core.apk"
            _write_apk(
                apk,
                {
                    "lib/arm64-v8a/libother.so": (_build_elf64([0x4000]), zipfile.ZIP_STORED),
                },
            )

            report = GATE3.audit_apk(
                apk_path=apk,
                require_zipalign=False,
                nm_runner=lambda _p, _m: CLEAN_NM_OUTPUT,
                zipalign_runner=lambda _z, _a: (0, ""),
            )
            self.assertTrue(
                any("missing required unified native binary" in err for err in report.errors),
                report.errors,
            )

    def test_unaligned_4kb_so_and_compressed_so_fail(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            apk = Path(td) / "bad-align.apk"
            _write_apk(
                apk,
                {
                    "lib/arm64-v8a/libtraverse_native_core.so": (_build_elf64([0x1000]), zipfile.ZIP_DEFLATED),
                },
            )

            report = GATE3.audit_apk(
                apk_path=apk,
                require_zipalign=False,
                nm_runner=lambda _p, _m: CLEAN_NM_OUTPUT,
                zipalign_runner=lambda _z, _a: (0, ""),
            )
            self.assertTrue(any("0x1000" in err for err in report.errors), report.errors)
            self.assertTrue(any("ZIP_STORED" in err for err in report.errors), report.errors)

    def test_leaked_symbol_or_missing_jni_onload_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            apk = Path(td) / "leaked.apk"
            _write_apk(
                apk,
                {
                    "lib/arm64-v8a/libtraverse_native_core.so": (_build_elf64([0x4000]), zipfile.ZIP_STORED),
                },
            )

            leaked_nm = """\
0000000000001020 T tv_rec_abi_version@@TRAVERSE_NATIVE_CORE_1
0000000000001030 T tv_route_abi_version@@TRAVERSE_NATIVE_CORE_1
0000000000001040 T tv_fog_abi_version@@TRAVERSE_NATIVE_CORE_1
0000000000001050 T _ZN8valhalla3tyr7actor_t5routeEv
"""
            report = GATE3.audit_apk(
                apk_path=apk,
                require_zipalign=False,
                nm_runner=lambda _p, _m: leaked_nm,
                zipalign_runner=lambda _z, _a: (0, ""),
            )
            self.assertTrue(any("leaked exported symbol" in err for err in report.errors), report.errors)
            self.assertTrue(any("JNI_OnLoad" in err for err in report.errors), report.errors)

    def test_zipalign_failure_and_missing_required_zipalign_fail(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            apk = root / "zipalign-bad.apk"
            fake_zipalign = root / "zipalign"
            fake_zipalign.write_text("#!/bin/sh\nexit 1\n", encoding="utf-8")

            _write_apk(
                apk,
                {
                    "lib/arm64-v8a/libtraverse_native_core.so": (_build_elf64([0x4000]), zipfile.ZIP_STORED),
                },
            )

            report_fail = GATE3.audit_apk(
                apk_path=apk,
                require_zipalign=True,
                zipalign_bin=str(fake_zipalign),
                nm_runner=lambda _p, _m: CLEAN_NM_OUTPUT,
                zipalign_runner=lambda _z, _a: (1, "Verification FAILED"),
            )
            self.assertEqual(report_fail.zipalign_status, "failed")
            self.assertTrue(any("zipalign -c -P 16 failed" in err for err in report_fail.errors), report_fail.errors)

            report_missing = GATE3.audit_apk(
                apk_path=apk,
                require_zipalign=True,
                zipalign_bin=str(root / "nonexistent-zipalign"),
                nm_runner=lambda _p, _m: CLEAN_NM_OUTPUT,
            )
            self.assertEqual(report_missing.zipalign_status, "missing")
            self.assertTrue(any("zipalign binary not found" in err for err in report_missing.errors), report_missing.errors)

    def test_find_zipalign_discovers_highest_build_tools_version(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            sdk = Path(td) / "android-sdk"
            old_tool = sdk / "build-tools" / "34.0.0" / "zipalign"
            new_tool = sdk / "build-tools" / "35.0.0" / "zipalign"
            old_tool.parent.mkdir(parents=True)
            new_tool.parent.mkdir(parents=True)
            old_tool.write_text("", encoding="utf-8")
            new_tool.write_text("", encoding="utf-8")

            original_which = GATE3.shutil.which
            try:
                GATE3.shutil.which = lambda _name: None
                found = GATE3.find_zipalign(env={"ANDROID_HOME": str(sdk)})
            finally:
                GATE3.shutil.which = original_which

            self.assertEqual(found, new_tool)

    def test_default_zipalign_runner_passes_alignment_4_arg(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            apk = root / "sample.apk"
            apk.write_bytes(b"PK\x05\x06" + b"\x00" * 18)
            args_log = root / "zipalign-args.txt"
            stub = root / "zipalign"
            stub.write_text(
                f"#!/bin/sh\nprintf '%s\\n' \"$@\" > '{args_log}'\nexit 0\n",
                encoding="utf-8",
            )
            stub.chmod(0o755)

            rc, _ = GATE3._default_zipalign_runner(stub, apk)
            self.assertEqual(rc, 0)
            recorded = args_log.read_text(encoding="utf-8").splitlines()
            self.assertEqual(recorded, ["-c", "-P", "16", "4", str(apk)])

    def test_sentry_so_16kb_passes_4kb_fails_and_crashpad_is_forbidden(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            apk_ok = root / "sentry-16kb.apk"
            _write_apk(
                apk_ok,
                {
                    "lib/arm64-v8a/libtraverse_native_core.so": (_build_elf64([0x4000]), zipfile.ZIP_STORED),
                    "lib/arm64-v8a/libsentry.so": (_build_elf64([0x4000]), zipfile.ZIP_STORED),
                },
            )
            ok_report = GATE3.audit_apk(
                apk_path=apk_ok,
                require_zipalign=False,
                nm_runner=lambda _p, _m: CLEAN_NM_OUTPUT,
                zipalign_runner=lambda _z, _a: (0, ""),
            )
            self.assertEqual(ok_report.errors, [])
            self.assertEqual(ok_report.sentry_so_entries, ["lib/arm64-v8a/libsentry.so"])

            apk_bad = root / "sentry-4kb-crashpad.apk"
            _write_apk(
                apk_bad,
                {
                    "lib/arm64-v8a/libtraverse_native_core.so": (_build_elf64([0x4000]), zipfile.ZIP_STORED),
                    "lib/arm64-v8a/libsentry-android.so": (_build_elf64([0x1000]), zipfile.ZIP_STORED),
                    "lib/arm64-v8a/libcrashpad_handler.so": (_build_elf64([0x4000]), zipfile.ZIP_STORED),
                },
            )
            bad_report = GATE3.audit_apk(
                apk_path=apk_bad,
                require_zipalign=False,
                nm_runner=lambda _p, _m: CLEAN_NM_OUTPUT,
                zipalign_runner=lambda _z, _a: (0, ""),
            )
            self.assertTrue(any("libsentry-android.so" in e and "0x1000" in e for e in bad_report.errors), bad_report.errors)
            self.assertTrue(any("crashpad" in e.lower() for e in bad_report.errors), bad_report.errors)

    def test_leaked_build_host_paths_in_unified_so_fail_and_tzdb_urls_allowed(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            apk_ok = Path(td) / "tzdb-url-ok.apk"
            _write_apk(
                apk_ok,
                {
                    "lib/arm64-v8a/libtraverse_native_core.so": (
                        _build_elf64([0x4000])
                        + b"\x00# https://www.csrd.bc.ca/m/newsflash/home/detail/2486\x00/valhalla-sdk/include/boost/ptree.hpp\x00",
                        zipfile.ZIP_STORED,
                    ),
                },
            )
            ok_report = GATE3.audit_apk(
                apk_path=apk_ok,
                require_zipalign=False,
                nm_runner=lambda _p, _m: CLEAN_NM_OUTPUT,
                zipalign_runner=lambda _z, _a: (0, ""),
            )
            self.assertEqual(ok_report.errors, [])

            apk = Path(td) / "host-path-leak.apk"
            payload = (
                _build_elf64([0x4000])
                + b"\x00/Users/alice/.cache/traverse/android-valhalla-sdk/work/deps/protobuf/include/google/protobuf/map.h\x00"
                + b"/home/runner/work/TraVerse/apps/android/src/main/cpp/region_pack.cpp\x00"
            )
            _write_apk(
                apk,
                {
                    "lib/arm64-v8a/libtraverse_native_core.so": (payload, zipfile.ZIP_STORED),
                },
            )
            report = GATE3.audit_apk(
                apk_path=apk,
                require_zipalign=False,
                nm_runner=lambda _p, _m: CLEAN_NM_OUTPUT,
                zipalign_runner=lambda _z, _a: (0, ""),
            )
            self.assertTrue(any("leaked build-host path" in e and "/Users/alice/" in e for e in report.errors), report.errors)
            self.assertTrue(any("leaked build-host path" in e and "/home/runner/" in e for e in report.errors), report.errors)


if __name__ == "__main__":
    unittest.main()
