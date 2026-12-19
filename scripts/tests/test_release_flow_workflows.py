#!/usr/bin/env python3
"""Contract & hygiene tests for TraVerse Unified Release Flow (#160)."""

from __future__ import annotations

import json
import re
import shutil
import subprocess
import unittest
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[2]
WORKFLOWS_DIR = REPO_ROOT / ".github" / "workflows"


def _load_yaml(path: Path) -> Any:
    try:
        import yaml  # type: ignore[import-untyped]

        with path.open("r", encoding="utf-8") as fh:
            return yaml.safe_load(fh)
    except ModuleNotFoundError:
        ruby = shutil.which("ruby")
        if not ruby:
            raise unittest.SkipTest("Neither PyYAML nor ruby is available to parse YAML")
        proc = subprocess.run(
            [
                ruby,
                "-ryaml",
                "-rjson",
                "-e",
                "puts JSON.generate(YAML.safe_load(File.read(ARGV[0]), permitted_classes: [], aliases: true))",
                str(path),
            ],
            capture_output=True,
            text=True,
            check=True,
        )
        return json.loads(proc.stdout)


def _workflow_on(doc: dict[str, Any]) -> dict[str, Any]:
    # PyYAML (YAML 1.1) parses bare `on:` as True; Ruby Psych + JSON turns key `true` into "true".
    for key in ("on", True, "true"):
        if key in doc:
            return doc[key]
    raise AssertionError("Workflow missing 'on' trigger block")


class ReleaseFlowWorkflowsTest(unittest.TestCase):
    def test_all_workflows_are_valid_yaml(self) -> None:
        files = sorted(WORKFLOWS_DIR.glob("*.yml"))
        self.assertGreaterEqual(len(files), 20)
        for wf in files:
            doc = _load_yaml(wf)
            self.assertIsInstance(doc, dict, f"{wf.name} must parse to a YAML mapping")
            self.assertIn("jobs", doc, f"{wf.name} missing jobs")

    def test_release_please_config_matches_version_manifest_and_ios_project(self) -> None:
        version_text = (REPO_ROOT / "VERSION").read_text(encoding="utf-8").strip()
        self.assertRegex(version_text, r"^[0-9]+\.[0-9]+\.[0-9]+$")

        manifest = json.loads((REPO_ROOT / ".release-please-manifest.json").read_text(encoding="utf-8"))
        self.assertEqual(manifest.get("."), version_text)

        cfg = json.loads((REPO_ROOT / "release-please-config.json").read_text(encoding="utf-8"))
        self.assertEqual(cfg.get("release-type"), "simple")
        self.assertEqual(cfg.get("changelog-path"), "CHANGELOG.md")
        self.assertTrue(cfg.get("include-v-in-tag"))
        self.assertFalse(cfg.get("include-component-in-tag"))

        # PR title pattern must pass pr-checks.yml Conventional Commits validation.
        pr_title_sample = cfg["pull-request-title-pattern"].replace("${version}", "1.1.0")
        conventional_re = r"^(feat|fix|docs|chore|refactor|test|ci|build|perf|style|revert|research)(\([a-zA-Z0-9._/-]+\))?!?: .+"
        self.assertRegex(pr_title_sample, conventional_re)

        root_pkg = cfg["packages"]["."]
        self.assertEqual(root_pkg.get("version-file"), "VERSION")

        extra_files = root_pkg.get("extra-files") or []
        ios_extra = next((f for f in extra_files if f.get("path") == "apps/ios/TraVerseApp/project.yml"), None)
        self.assertIsNotNone(ios_extra, "Expected apps/ios/TraVerseApp/project.yml in extra-files")
        self.assertEqual(
            ios_extra["jsonpath"],
            "$.targets.TraVerseApp.settings.base.MARKETING_VERSION",
        )

        # Verify that jsonpath actually resolves in apps/ios/TraVerseApp/project.yml.
        ios_proj = _load_yaml(REPO_ROOT / "apps/ios/TraVerseApp/project.yml")
        marketing_ver = ios_proj["targets"]["TraVerseApp"]["settings"]["base"]["MARKETING_VERSION"]
        self.assertEqual(str(marketing_ver), version_text)

    def test_release_please_workflow_chains_staging_and_production(self) -> None:
        doc = _load_yaml(WORKFLOWS_DIR / "release-please.yml")
        triggers = _workflow_on(doc)
        self.assertIn("push", triggers)
        self.assertIn("workflow_dispatch", triggers)
        dispatch_inputs = triggers["workflow_dispatch"]["inputs"]
        self.assertIn("promote_tag", dispatch_inputs)
        self.assertIn("dry_run", dispatch_inputs)
        self.assertTrue(dispatch_inputs["dry_run"]["default"])

        self.assertEqual(doc.get("permissions"), {})

        jobs = doc["jobs"]
        self.assertIn("release-please", jobs)
        self.assertIn("staging-android", jobs)
        self.assertIn("deploy-staging", jobs)
        self.assertIn("promote-production", jobs)
        self.assertIn("promote-testflight-rc", jobs)

        self.assertEqual(
            jobs["release-please"]["permissions"],
            {"contents": "write", "pull-requests": "write"},
        )
        self.assertEqual(
            jobs["staging-android"]["uses"],
            "./.github/workflows/android-release-reusable.yml",
        )
        self.assertIn("needs.release-please.outputs.release_created == 'true'", jobs["staging-android"]["if"])
        self.assertEqual(jobs["deploy-staging"]["environment"], "staging")
        self.assertEqual(jobs["promote-production"]["environment"], "production")
        self.assertIn("deploy-staging", jobs["promote-production"]["needs"])

        raw_text = (WORKFLOWS_DIR / "release-please.yml").read_text(encoding="utf-8")
        self.assertIn("https://traverse-bike.pages.dev", raw_text)
        self.assertIn("/privacy/", raw_text)
        self.assertIn("/terms/", raw_text)
        self.assertIn("form-action 'none'", raw_text)
        self.assertIn("wrangler@3 pages deployment rollback", raw_text)

    def test_android_release_reusable_contract(self) -> None:
        doc = _load_yaml(WORKFLOWS_DIR / "android-release-reusable.yml")
        triggers = _workflow_on(doc)
        self.assertIn("workflow_call", triggers)
        self.assertIn("workflow_dispatch", triggers)
        self.assertNotIn("pull_request", triggers)

        job = doc["jobs"]["android-release"]
        self.assertEqual(job["environment"], "${{ inputs.environment_name }}")
        self.assertEqual(
            job["permissions"],
            {"contents": "read", "id-token": "write", "attestations": "write"},
        )
        raw_text = (WORKFLOWS_DIR / "android-release-reusable.yml").read_text(encoding="utf-8")
        self.assertIn("build-android-valhalla-sdk.sh --print-cache-key", raw_text)
        self.assertIn("./scripts/build-android-release.sh --both", raw_text)
        self.assertIn("scripts/check-symbol-hygiene.py", raw_text)
        self.assertIn("actions/attest-build-provenance@v2", raw_text)
        self.assertIn("rm -rf \"${RUNNER_TEMP}/android-signing\"", raw_text)

    def test_existing_workflows_environment_bindings(self) -> None:
        ios_reusable = _load_yaml(WORKFLOWS_DIR / "ios-testflight-reusable.yml")
        ios_inputs = _workflow_on(ios_reusable)["workflow_call"]["inputs"]
        self.assertIn("environment_name", ios_inputs)
        self.assertEqual(ios_inputs["environment_name"]["default"], "")
        self.assertEqual(
            ios_reusable["jobs"]["testflight-deploy"]["environment"],
            "${{ inputs.environment_name }}",
        )

        expected_wrappers = {
            "testflight-internal.yml": ("publish-internal", "internal"),
            "testflight-external.yml": ("publish-external", "staging"),
            "testflight-rc.yml": ("publish-rc", "production"),
        }
        for filename, (job_id, env_name) in expected_wrappers.items():
            doc = _load_yaml(WORKFLOWS_DIR / filename)
            expr = doc["jobs"][job_id]["with"]["environment_name"]
            self.assertIn(f"'{env_name}'", expr, f"{filename} must bind {env_name}")
            self.assertIn("inputs.upload_to_asc", expr)

        r2 = _load_yaml(WORKFLOWS_DIR / "region-pack-publish-r2.yml")
        self.assertEqual(
            r2["jobs"]["build-and-publish"]["environment"],
            "${{ inputs.dry_run && 'staging' || 'production' }}",
        )

        split = _load_yaml(WORKFLOWS_DIR / "split-push-sdk.yml")
        self.assertNotIn("environment", split["jobs"]["verify-stage"])
        self.assertEqual(split["jobs"]["publish"]["environment"], "production")

    def test_pr_checks_exempts_release_please_branch_only_for_template_and_readme(self) -> None:
        doc = _load_yaml(WORKFLOWS_DIR / "pr-checks.yml")
        steps = doc["jobs"]["pr-hygiene"]["steps"]
        by_name = {s["name"]: s for s in steps}

        title_step = by_name["Validate Conventional PR title"]
        secret_step = by_name["Scan PR title and body for accidental secrets"]
        self.assertNotIn("if", title_step)
        self.assertNotIn("if", secret_step)

        template_step = next(s for s in steps if s["name"].startswith("Verify PR template sections"))
        readme_step = next(s for s in steps if s["name"].startswith("Verify root README.md sync"))
        for step in (template_step, readme_step):
            cond = step["if"]
            self.assertIn("github-actions[bot]", cond)
            self.assertIn("startsWith(github.event.pull_request.head.ref, 'release-please--')", cond)


if __name__ == "__main__":
    unittest.main()
