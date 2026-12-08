from __future__ import annotations

import importlib.util
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPT = REPO_ROOT / "scripts" / "check-consumer-contract.py"


def _load_module():
    spec = importlib.util.spec_from_file_location("check_consumer_contract", SCRIPT)
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = mod
    spec.loader.exec_module(mod)
    return mod


def _seed_valid_workspace(root: Path) -> None:
    for rel in (
        "packages/platform-adapters/proguard/consumer-rules.pro",
        "packages/ride-recording-core/android/consumer-rules.pro",
        "packages/offline-routing-core/android/consumer-rules.pro",
        "packages/map-fog-engine/android/consumer-rules.pro",
        "packages/design-system/consumer-rules.pro",
    ):
        dst = root / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(REPO_ROOT / rel, dst)

    shutil.copytree(
        REPO_ROOT / "tests" / "consumer-contract",
        root / "tests" / "consumer-contract",
        ignore=shutil.ignore_patterns(".build", ".swiftpm", "build", "Package.resolved"),
    )


class TestConsumerContract(unittest.TestCase):
    def test_repo_r8_and_manifests_pass(self) -> None:
        mod = _load_module()
        self.assertEqual(mod.verify_r8_rules(REPO_ROOT), [])
        self.assertEqual(mod.verify_consumer_manifests(REPO_ROOT), [])
        pkg_text = (
            REPO_ROOT / "tests" / "consumer-contract" / "swiftpm-all-sdks" / "Package.swift"
        ).read_text(encoding="utf-8")
        self.assertIn('exact: "1.0.0"', pkg_text)
        self.assertNotIn('exact: "v1.0.0"', pkg_text)
        cmake_text = (
            REPO_ROOT / "tests" / "consumer-contract" / "cmake-dual-sdk" / "CMakeLists.txt"
        ).read_text(encoding="utf-8")
        self.assertIn('set(TRAVERSE_SDK_TAG "v1.0.0"', cmake_text)

    def test_cli_verify_r8_and_manifests_exit_zero(self) -> None:
        res = subprocess.run(
            [sys.executable, str(SCRIPT), "--verify-r8", "--verify-manifests"],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(res.returncode, 0, msg=res.stderr)
        self.assertIn("R8 consumer-rules.pro check: PASS", res.stdout)
        self.assertIn("Consumer manifest autonomy check: PASS", res.stdout)

    def test_hypothesis_2_parent_escape_in_cmake_manifest_fails(self) -> None:
        mod = _load_module()
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _seed_valid_workspace(root)
            cmake_file = root / "tests" / "consumer-contract" / "cmake-dual-sdk" / "CMakeLists.txt"
            cmake_file.write_text(
                cmake_file.read_text(encoding="utf-8") + "\nadd_subdirectory(../../../packages/ride-recording-core)\n",
                encoding="utf-8",
            )
            errors = mod.verify_consumer_manifests(root)
            self.assertTrue(any("parent path escape" in e for e in errors), errors)

    def test_hypothesis_2_local_path_dependency_in_swiftpm_fails(self) -> None:
        mod = _load_module()
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _seed_valid_workspace(root)
            pkg = root / "tests" / "consumer-contract" / "swiftpm-all-sdks" / "Package.swift"
            pkg.write_text(
                pkg.read_text(encoding="utf-8").replace(
                    'url: "https://github.com/iiiivaska/traverse-design-system.git", exact: "1.0.0"',
                    'path: "../../../packages/design-system"',
                ),
                encoding="utf-8",
            )
            errors = mod.verify_consumer_manifests(root)
            self.assertTrue(any("local path:" in e for e in errors), errors)
            self.assertTrue(any("parent path escape" in e for e in errors), errors)

    def test_hypothesis_3_incompatible_ios_platform_version_fails(self) -> None:
        mod = _load_module()
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _seed_valid_workspace(root)
            pkg = root / "tests" / "consumer-contract" / "swiftpm-all-sdks" / "Package.swift"
            pkg.write_text(
                pkg.read_text(encoding="utf-8").replace('.iOS("16.4")', ".iOS(.v16)"),
                encoding="utf-8",
            )
            errors = mod.verify_consumer_manifests(root)
            self.assertTrue(any('.iOS("16.4")' in e for e in errors), errors)

    def test_hypothesis_4_missing_native_methods_keep_rule_fails(self) -> None:
        mod = _load_module()
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _seed_valid_workspace(root)
            pro = root / "packages" / "ride-recording-core" / "android" / "consumer-rules.pro"
            pro.write_text(
                "-keep class com.traverse.riderecording.NativeLoader { *; }\n",
                encoding="utf-8",
            )
            errors = mod.verify_r8_rules(root)
            self.assertTrue(any("native <methods>;" in e for e in errors), errors)

    def test_hypothesis_4_commented_out_jni_rule_fails(self) -> None:
        mod = _load_module()
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _seed_valid_workspace(root)
            pro = root / "packages" / "platform-adapters" / "proguard" / "consumer-rules.pro"
            commented = "\n".join(
                f"# {line}" for line in pro.read_text(encoding="utf-8").splitlines()
            )
            pro.write_text(commented, encoding="utf-8")
            errors = mod.verify_r8_rules(root)
            self.assertTrue(any("No active -keep* rules found" in e for e in errors), errors)

    def test_hypothesis_4_unbalanced_proguard_braces_fails(self) -> None:
        mod = _load_module()
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _seed_valid_workspace(root)
            pro = root / "packages" / "map-fog-engine" / "android" / "consumer-rules.pro"
            pro.write_text(
                "-keep class com.traverse.mapfog.FogLayerNative { native <methods>;\n",
                encoding="utf-8",
            )
            errors = mod.verify_r8_rules(root)
            self.assertTrue(any("Unbalanced" in e for e in errors), errors)

    def test_hypothesis_4_uncovered_kotlin_external_fun_fails(self) -> None:
        mod = _load_module()
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _seed_valid_workspace(root)
            extra_kt = (
                root
                / "packages"
                / "platform-adapters"
                / "src"
                / "jvmMain"
                / "kotlin"
                / "com"
                / "traverse"
                / "adapters"
                / "nativebridge"
                / "UnprotectedBridge.kt"
            )
            extra_kt.parent.mkdir(parents=True, exist_ok=True)
            extra_kt.write_text(
                "package com.traverse.adapters.nativebridge\n"
                "class UnprotectedBridge { external fun secretNative(): Int }\n",
                encoding="utf-8",
            )
            errors = mod.verify_r8_rules(root)
            self.assertTrue(any("UnprotectedBridge" in e for e in errors), errors)

    def test_work_dir_inside_or_ancestor_of_monorepo_is_rejected(self) -> None:
        mod = _load_module()
        with self.assertRaises(ValueError):
            mod._ensure_outside_monorepo(REPO_ROOT, REPO_ROOT)
        with self.assertRaises(ValueError):
            mod._ensure_outside_monorepo(REPO_ROOT / "tmp-consumer", REPO_ROOT)
        with self.assertRaises(ValueError):
            mod._ensure_outside_monorepo(REPO_ROOT.parent, REPO_ROOT)

    def test_runners_preserve_existing_files_in_caller_work_dir(self) -> None:
        mod = _load_module()
        with tempfile.TemporaryDirectory() as td:
            work_dir = Path(td)
            sentinel = work_dir / "keep-unrelated-file.txt"
            sentinel.write_text("do-not-delete", encoding="utf-8")

            with mock.patch.object(mod, "_run") as mock_run:
                mod.run_swiftpm_all_sdks(REPO_ROOT, "v0.1.0", work_dir)
                self.assertEqual(mock_run.call_count, 1)
                self.assertEqual(mock_run.call_args.args[0], ["swift", "test"])

            self.assertTrue(sentinel.is_file())
            self.assertEqual(sentinel.read_text(encoding="utf-8"), "do-not-delete")
            self.assertEqual(list(work_dir.iterdir()), [sentinel])

            with (
                mock.patch.object(mod, "_run") as mock_cmake_run,
                mock.patch.object(mod, "_find_shared_lib", return_value=Path("/tmp/fake.so")),
            ):
                mod.run_cmake_dual_sdk(
                    REPO_ROOT,
                    "v0.2.0",
                    work_dir,
                    rec_sdk_dir=Path("/tmp/fake-rec"),
                    route_sdk_dir=Path("/tmp/fake-route"),
                )
                hygiene_cmds = [
                    call.args[0]
                    for call in mock_cmake_run.call_args_list
                    if any("check-symbol-hygiene.py" in str(arg) for arg in call.args[0])
                ]
                flattened = [arg for cmd in hygiene_cmds for arg in cmd]
                self.assertIn("tv_rec_log_register_sink", flattened)
                self.assertIn("tv_route_log_register_sink", flattened)

            self.assertTrue(sentinel.is_file())
            self.assertEqual(sentinel.read_text(encoding="utf-8"), "do-not-delete")
            self.assertEqual(list(work_dir.iterdir()), [sentinel])

    def test_invalid_sdk_tag_is_rejected(self) -> None:
        mod = _load_module()
        for bad_tag in ("main", "0.1.0", "v0.1.0;rm -rf /", "../v0.1.0", "v0.2"):
            with self.assertRaises(ValueError):
                mod._validate_sdk_tag(bad_tag)
            with self.assertRaises(ValueError):
                mod.resolve_sdk_tags(native_sdk_tag=bad_tag)
            with self.assertRaises(ValueError):
                mod.resolve_sdk_tags(design_system_tag=bad_tag)
        self.assertEqual(mod._validate_sdk_tag("v0.1.0"), "v0.1.0")
        self.assertEqual(mod._validate_sdk_tag("v0.2.0"), "v0.2.0")
        self.assertEqual(mod._validate_sdk_tag("v1.0.0"), "v1.0.0")

    def test_resolve_sdk_tags_per_sdk_and_legacy_fallback(self) -> None:
        mod = _load_module()
        self.assertEqual(
            mod.resolve_sdk_tags(),
            ("v1.0.0", "v1.0.0"),
        )
        self.assertEqual(
            mod.resolve_sdk_tags(),
            (mod.DEFAULT_NATIVE_SDK_TAG, mod.DEFAULT_DESIGN_SYSTEM_TAG),
        )
        self.assertEqual(
            mod.resolve_sdk_tags(sdk_tag="v0.1.0"),
            ("v0.1.0", "v0.1.0"),
        )
        self.assertEqual(
            mod.resolve_sdk_tags(native_sdk_tag="v0.2.0", design_system_tag="v0.1.0"),
            ("v0.2.0", "v0.1.0"),
        )
        self.assertEqual(
            mod.resolve_sdk_tags(sdk_tag="v0.2.0", design_system_tag="v0.1.0"),
            ("v0.2.0", "v0.1.0"),
        )

    def test_rewrite_swiftpm_manifest_pins_native_and_design_system_separately(self) -> None:
        mod = _load_module()
        manifest = (
            REPO_ROOT / "tests" / "consumer-contract" / "swiftpm-all-sdks" / "Package.swift"
        ).read_text(encoding="utf-8")

        rewritten = mod.rewrite_swiftpm_package_manifest(
            manifest,
            native_sdk_tag="v0.2.0",
            design_system_tag="v0.1.0",
        )
        self.assertIn(
            'url: "https://github.com/iiiivaska/traverse-design-system.git", exact: "0.1.0"',
            rewritten,
        )
        for repo in (
            "traverse-ride-recording-core.git",
            "traverse-offline-routing-core.git",
            "traverse-map-fog-engine.git",
        ):
            self.assertIn(
                f'url: "https://github.com/iiiivaska/{repo}", exact: "0.2.0"',
                rewritten,
            )

    def test_rewrite_swiftpm_manifest_rejects_missing_repo(self) -> None:
        mod = _load_module()
        manifest = (
            REPO_ROOT / "tests" / "consumer-contract" / "swiftpm-all-sdks" / "Package.swift"
        ).read_text(encoding="utf-8")
        broken = manifest.replace("traverse-design-system.git", "traverse-other.git")
        with self.assertRaises(ValueError):
            mod.rewrite_swiftpm_package_manifest(
                broken,
                native_sdk_tag="v0.2.0",
                design_system_tag="v0.1.0",
            )

    def test_run_swiftpm_all_sdks_writes_per_sdk_tags_in_isolated_manifest(self) -> None:
        mod = _load_module()
        observed: dict[str, str] = {}

        def fake_run(cmd, cwd=None):
            assert cmd == ["swift", "test"]
            assert cwd is not None
            observed["Package.swift"] = (Path(cwd) / "Package.swift").read_text(encoding="utf-8")

        with tempfile.TemporaryDirectory() as td:
            with mock.patch.object(mod, "_run", side_effect=fake_run):
                mod.run_swiftpm_all_sdks(
                    REPO_ROOT,
                    None,
                    Path(td),
                    native_sdk_tag="v0.2.0",
                    design_system_tag="v0.1.0",
                )

        pkg_text = observed["Package.swift"]
        self.assertIn(
            'url: "https://github.com/iiiivaska/traverse-design-system.git", exact: "0.1.0"',
            pkg_text,
        )
        self.assertIn(
            'url: "https://github.com/iiiivaska/traverse-ride-recording-core.git", exact: "0.2.0"',
            pkg_text,
        )
        self.assertIn(
            'url: "https://github.com/iiiivaska/traverse-offline-routing-core.git", exact: "0.2.0"',
            pkg_text,
        )
        self.assertIn(
            'url: "https://github.com/iiiivaska/traverse-map-fog-engine.git", exact: "0.2.0"',
            pkg_text,
        )

    def test_cli_main_routes_per_sdk_and_legacy_tags(self) -> None:
        mod = _load_module()
        with (
            mock.patch.object(mod, "run_cmake_dual_sdk") as mock_cmake,
            mock.patch.object(mod, "run_swiftpm_all_sdks") as mock_swift,
        ):
            rc = mod.main(
                [
                    "--run-cmake-dual-sdk",
                    "--run-swiftpm-all-sdks",
                    "--native-sdk-tag",
                    "v0.2.0",
                    "--design-system-tag",
                    "v0.1.0",
                    "--work-dir",
                    "/tmp/consumer-unit-test",
                ]
            )
            self.assertEqual(rc, 0)
            self.assertEqual(mock_cmake.call_args.kwargs["sdk_tag"], "v0.2.0")
            self.assertEqual(mock_swift.call_args.kwargs["native_sdk_tag"], "v0.2.0")
            self.assertEqual(mock_swift.call_args.kwargs["design_system_tag"], "v0.1.0")

        with (
            mock.patch.object(mod, "run_cmake_dual_sdk") as mock_cmake,
            mock.patch.object(mod, "run_swiftpm_all_sdks") as mock_swift,
        ):
            rc = mod.main(
                [
                    "--run-cmake-dual-sdk",
                    "--run-swiftpm-all-sdks",
                    "--sdk-tag",
                    "v0.1.0",
                    "--work-dir",
                    "/tmp/consumer-unit-test",
                ]
            )
            self.assertEqual(rc, 0)
            self.assertEqual(mock_cmake.call_args.kwargs["sdk_tag"], "v0.1.0")
            self.assertEqual(mock_swift.call_args.kwargs["native_sdk_tag"], "v0.1.0")
            self.assertEqual(mock_swift.call_args.kwargs["design_system_tag"], "v0.1.0")


if __name__ == "__main__":
    unittest.main()
