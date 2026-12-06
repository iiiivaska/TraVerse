from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPT = REPO_ROOT / "scripts" / "check-dag-and-boundaries.py"


def _write(base: Path, rel: str, text: str) -> None:
    p = base / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")


def _make_clean_workspace(root: Path) -> None:
    _write(
        root,
        "packages/ride-recording-core/include/tv_rec_core.h",
        "#pragma once\n#include <stdint.h>\nuint32_t tv_rec_abi_version(void);\n",
    )
    _write(
        root,
        "packages/ride-recording-core/Package.swift",
        '// swift-tools-version: 5.9\nlet p = "src/rec_core.cpp"\n',
    )
    _write(
        root,
        "packages/ride-recording-core/CMakeLists.txt",
        "project(Rec)\nadd_library(traverse_ride_recording_obj OBJECT src/rec_core.cpp)\n",
    )
    _write(
        root,
        "packages/offline-routing-core/include/tv_route_core.h",
        "#pragma once\nuint32_t tv_route_abi_version(void);\n",
    )
    _write(
        root,
        "packages/map-fog-engine/fog-prep/include/tv_fog_core.h",
        "#pragma once\nuint32_t tv_fog_abi_version(void);\n",
    )
    _write(
        root,
        "packages/domain-core/build.gradle.kts",
        "dependencies {\n    implementation(libs.kotlinx.coroutines.core)\n}\n",
    )
    _write(
        root,
        "packages/storage/build.gradle.kts",
        'dependencies {\n    implementation(project(":packages:domain-core"))\n}\n',
    )
    _write(
        root,
        "packages/platform-adapters/build.gradle.kts",
        'dependencies {\n    implementation(project(":packages:domain-core"))\n}\n',
    )
    _write(
        root,
        "packages/presentation-core/build.gradle.kts",
        'dependencies {\n    api(project(":packages:domain-core"))\n}\n',
    )
    _write(
        root,
        "apps/android/build.gradle.kts",
        'dependencies {\n    implementation(project(":packages:presentation-core"))\n    implementation(project(":packages:storage"))\n}\n',
    )


class TestCheckDagAndBoundaries(unittest.TestCase):
    def _run(self, root: Path, extra_args: list[str] | None = None) -> subprocess.CompletedProcess[str]:
        cmd = [sys.executable, str(SCRIPT), "--root", str(root)]
        if extra_args:
            cmd.extend(extra_args)
        return subprocess.run(cmd, capture_output=True, text=True, check=False)

    def test_clean_workspace_passes(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _make_clean_workspace(root)
            res = self._run(root)
            self.assertEqual(res.returncode, 0, msg=res.stdout + res.stderr)

    def test_hypothesis_2_parent_path_escape_in_package_swift_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _make_clean_workspace(root)
            _write(
                root,
                "packages/ride-recording-core/Package.swift",
                'let bad = "../../shared/helper.cpp"\n',
            )
            res = self._run(root)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("..", res.stderr + res.stdout)

    def test_hypothesis_2_domain_word_quest_in_sdk_header_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _make_clean_workspace(root)
            _write(
                root,
                "packages/ride-recording-core/include/tv_rec_core.h",
                "// Tracks Quest progress for a Rider\nuint32_t tv_rec_abi_version(void);\n",
            )
            res = self._run(root)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("Quest", res.stderr + res.stdout)

    def test_inter_sdk_dependency_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _make_clean_workspace(root)
            _write(
                root,
                "packages/ride-recording-core/build.gradle.kts",
                'dependencies { implementation("com.traverse.sdk:offline-routing-core:0.1.0") }\n',
            )
            res = self._run(root)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("offline-routing-core", res.stderr + res.stdout)

    def test_l1_domain_core_forbidden_dependency_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _make_clean_workspace(root)
            _write(
                root,
                "packages/domain-core/build.gradle.kts",
                'dependencies {\n    implementation(project(":packages:storage"))\n    implementation("org.maplibre.gl:android-sdk-opengl:13.8.0")\n}\n',
            )
            res = self._run(root)
            self.assertNotEqual(res.returncode, 0)
            out = res.stderr + res.stdout
            self.assertIn("domain-core", out)

    def test_l3_presentation_core_importing_l2_storage_fails(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            _make_clean_workspace(root)
            _write(
                root,
                "packages/presentation-core/build.gradle.kts",
                'dependencies {\n    implementation(project(":packages:storage"))\n}\n',
            )
            res = self._run(root)
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("presentation-core", res.stderr + res.stdout)

    def test_sdk_dir_mode_checks_staged_tree_directly(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            staged = Path(td)
            _write(staged, "include/tv_rec_core.h", "#pragma once\n")
            _write(staged, "Package.swift", '// swift-tools-version: 5.9\n')
            res = subprocess.run(
                [sys.executable, str(SCRIPT), "--sdk-dir", str(staged), "--sdk-name", "ride-recording-core"],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(res.returncode, 0, msg=res.stdout + res.stderr)

            _write(staged, "include/leak.h", "// Bike maintenance helper\n")
            res2 = subprocess.run(
                [sys.executable, str(SCRIPT), "--sdk-dir", str(staged), "--sdk-name", "ride-recording-core"],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(res2.returncode, 0)

    def test_real_repo_passes_dag_and_boundaries(self) -> None:
        res = self._run(REPO_ROOT)
        self.assertEqual(res.returncode, 0, msg=res.stdout + res.stderr)


if __name__ == "__main__":
    unittest.main()
