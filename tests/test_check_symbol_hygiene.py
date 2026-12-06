from __future__ import annotations

import importlib.util
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPT = REPO_ROOT / "scripts" / "check-symbol-hygiene.py"


def _load_module():
    spec = importlib.util.spec_from_file_location("check_symbol_hygiene", SCRIPT)
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = mod
    spec.loader.exec_module(mod)
    return mod


class TestCheckSymbolHygiene(unittest.TestCase):
    def test_macho_clean_exports_pass(self) -> None:
        mod = _load_module()
        nm_output = "\n".join([
            "0000000000001068 T _tv_rec_abi_version",
            "0000000000001204 T _tv_route_abi_version",
            "0000000000001398 T _tv_fog_abi_version",
        ])
        leaks, missing = mod.audit_nm_output(
            nm_output,
            is_macho=True,
            required_symbols=["tv_rec_abi_version", "tv_route_abi_version", "tv_fog_abi_version"],
        )
        self.assertEqual(leaks, [])
        self.assertEqual(missing, [])

    def test_hypothesis_1_leaked_detail_symbol_fails(self) -> None:
        mod = _load_module()
        nm_output = "\n".join([
            "0000000000001068 T _tv_rec_abi_version",
            "0000000000000FE8 T __ZN8traverse3rec6detail25internal_wal_magic_headerEv",
            "0000000000002000 T _ZSTD_compress",
        ])
        leaks, _ = mod.audit_nm_output(nm_output, is_macho=True)
        self.assertEqual(len(leaks), 2)
        self.assertTrue(any("internal_wal_magic_header" in x for x in leaks))
        self.assertTrue(any("ZSTD_compress" in x for x in leaks))

    def test_elf_ignores_system_abi_symbols_and_allows_jni(self) -> None:
        mod = _load_module()
        nm_output = "\n".join([
            "0000000000000000 A TRAVERSE_NATIVE_CORE_1",
            "0000000000004020 B __bss_start",
            "0000000000004020 D _edata",
            "0000000000004028 B _end",
            "0000000000001000 T _init",
            "0000000000001500 T _fini",
            "0000000000001100 T tv_rec_abi_version@@TRAVERSE_NATIVE_CORE_1",
            "0000000000001120 T tv_route_abi_version@@TRAVERSE_NATIVE_CORE_1",
            "0000000000001140 T tv_fog_abi_version@@TRAVERSE_NATIVE_CORE_1",
            "0000000000001160 T JNI_OnLoad",
            "0000000000001180 T Java_com_traverse_riderecording_NativeBridge_abiVersion",
        ])
        leaks, missing = mod.audit_nm_output(
            nm_output,
            is_macho=False,
            required_symbols=["tv_rec_abi_version", "tv_route_abi_version", "tv_fog_abi_version"],
        )
        self.assertEqual(leaks, [])
        self.assertEqual(missing, [])

    def test_missing_required_symbol_fails(self) -> None:
        mod = _load_module()
        nm_output = "0000000000001068 T _tv_rec_abi_version\n"
        leaks, missing = mod.audit_nm_output(
            nm_output,
            is_macho=True,
            required_symbols=["tv_rec_abi_version", "tv_route_abi_version"],
        )
        self.assertEqual(leaks, [])
        self.assertEqual(missing, ["tv_route_abi_version"])

    def test_link_map_duplicate_zstd_or_h3_fails(self) -> None:
        mod = _load_module()
        clean_map = "\n".join([
            "# Object files:",
            "[  1] /build/deps/libzstd.a(zstd_compress.o)",
            "[  2] /build/deps/libzstd.a(zstd_decompress.o)",
            "[  3] /build/deps/libh3.a(h3Index.o)",
        ])
        self.assertEqual(mod.audit_link_map_text(clean_map), [])

        dup_map = "\n".join([
            "# Object files:",
            "[  1] /sdk-a/deps/libzstd.a(zstd_compress.o)",
            "[  2] /sdk-b/deps/libzstd.a(zstd_compress.o)",
            "[  3] /sdk-a/deps/libh3.a(h3Index.o)",
            "[  4] /sdk-b/deps/libh3.a(h3Index.o)",
        ])
        errs = mod.audit_link_map_text(dup_map)
        self.assertEqual(len(errs), 2)
        self.assertTrue(any("zstd" in e for e in errs))
        self.assertTrue(any("h3" in e for e in errs))

    def test_cli_runs_on_missing_file_with_nonzero_exit(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            res = subprocess.run(
                [sys.executable, str(SCRIPT), str(Path(td) / "nonexistent.so")],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(res.returncode, 0)


if __name__ == "__main__":
    unittest.main()
