#!/usr/bin/env python3
"""Contract & hygiene tests for TraVerse Unified Release Flow (#160)."""

from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import tempfile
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


def _extract_step_run(steps: list[dict[str, Any]], name: str) -> str:
    for step in steps:
        if step.get("name") == name:
            return str(step["run"])
    raise AssertionError(f"Step {name!r} not found")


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
        ios_extras = [f for f in extra_files if f.get("path") == "apps/ios/TraVerseApp/project.yml"]
        ios_jsonpaths = {f.get("jsonpath") for f in ios_extras}
        self.assertIn(
            "$.targets.TraVerseApp.settings.base.MARKETING_VERSION",
            ios_jsonpaths,
            "Expected TraVerseApp MARKETING_VERSION in extra-files",
        )
        self.assertIn(
            "$.targets.TraVerseLiveActivityExtension.settings.base.MARKETING_VERSION",
            ios_jsonpaths,
            "Expected TraVerseLiveActivityExtension MARKETING_VERSION in extra-files",
        )

        # Verify that both jsonpaths resolve in apps/ios/TraVerseApp/project.yml and Live Activity keeps zero restricted entitlements.
        ios_proj = _load_yaml(REPO_ROOT / "apps/ios/TraVerseApp/project.yml")
        app_target = ios_proj["targets"]["TraVerseApp"]
        marketing_ver = app_target["settings"]["base"]["MARKETING_VERSION"]
        self.assertEqual(str(marketing_ver), version_text)
        self.assertTrue(app_target["info"]["properties"].get("NSSupportsLiveActivities"))

        ext_target = ios_proj["targets"]["TraVerseLiveActivityExtension"]
        ext_base = ext_target["settings"]["base"]
        self.assertEqual(str(ext_base["MARKETING_VERSION"]), version_text)
        self.assertEqual(ext_base["PRODUCT_BUNDLE_IDENTIFIER"], "$(TRAVERSE_BUNDLE_ID).LiveActivity")
        self.assertNotIn("entitlements", ext_target)
        ext_dep_products = {d.get("product") for d in ext_target.get("dependencies") or []}
        self.assertEqual(ext_dep_products, {"TraVerseLiveActivityContract", "TraVerseDesignSystem"})

        build_script = (REPO_ROOT / "scripts/build-ios-testflight.sh").read_text(encoding="utf-8")
        self.assertIn("PlugIns/TraVerseLiveActivityExtension.appex", build_script)
        self.assertIn('parent_name.endswith(".appex")', build_script)
        self.assertIn("--live-activity-provisioning-profile", build_script)
        self.assertIn('live_bundle_id = f"{bundle_id}.LiveActivity"', build_script)

    def test_build_ios_testflight_live_activity_manual_profile_flag_and_auto_resolve(self) -> None:
        script_path = REPO_ROOT / "scripts/build-ios-testflight.sh"
        syntax = subprocess.run(["bash", "-n", str(script_path)], capture_output=True, text=True, check=False)
        self.assertEqual(syntax.returncode, 0, f"bash -n failed: {syntax.stderr}")

        help_res = subprocess.run(
            ["bash", str(script_path), "--help"],
            capture_output=True,
            text=True,
            check=True,
        )
        self.assertIn("--live-activity-provisioning-profile", help_res.stdout)

        # Exercise the embedded mobileprovision resolver against synthetic profiles (main app + .LiveActivity).
        script_text = script_path.read_text(encoding="utf-8")
        match = re.search(
            r'RESOLVED_PROFILE_META="\$\(python3 - "\$PROVISIONING_PROFILE_UUID" "\$PROVISIONING_PROFILE_NAME" "\$LIVE_ACTIVITY_PROFILE_SPECIFIER" "\$BUNDLE_ID" "\$TEAM_ID" <<\'PY\'\n(.*?)\nPY\n\)"',
            script_text,
            flags=re.DOTALL,
        )
        self.assertIsNotNone(match, "Expected embedded profile resolver block in build-ios-testflight.sh")
        resolver_code = match.group(1)

        with tempfile.TemporaryDirectory(prefix="trv-mobileprovision-") as tmp:
            tmp_path = Path(tmp)
            fake_bin = tmp_path / "bin"
            fake_bin.mkdir()
            profiles_dir = tmp_path / "profiles"
            profiles_dir.mkdir()

            import plistlib

            main_profile = {
                "UUID": "11111111-1111-1111-1111-111111111111",
                "Name": "TraVerse AppStore",
                "TeamIdentifier": ["TEAM123456"],
                "Entitlements": {"application-identifier": "TEAM123456.com.iiiivaska.TraVerse"},
            }
            live_profile = {
                "UUID": "22222222-2222-2222-2222-222222222222",
                "Name": "TraVerse LiveActivity AppStore",
                "TeamIdentifier": ["TEAM123456"],
                "Entitlements": {"application-identifier": "TEAM123456.com.iiiivaska.TraVerse.LiveActivity"},
            }
            (profiles_dir / "main.mobileprovision").write_bytes(plistlib.dumps(main_profile))
            (profiles_dir / "live.mobileprovision").write_bytes(plistlib.dumps(live_profile))

            # Stub `security cms -D -i <path>` to simply output the raw plist bytes.
            sec_stub = fake_bin / "security"
            sec_stub.write_text("#!/usr/bin/env bash\ncat \"$4\"\n", encoding="utf-8")
            sec_stub.chmod(0o755)

            env = {
                **os.environ,
                "PATH": f"{fake_bin}:{os.environ.get('PATH', '')}",
                "TRAVERSE_PROVISIONING_PROFILES_DIR": str(profiles_dir),
            }
            # 1) Auto-resolve .LiveActivity profile when omitted
            auto_res = subprocess.run(
                [
                    "python3",
                    "-c",
                    resolver_code,
                    "11111111-1111-1111-1111-111111111111",
                    "",
                    "",
                    "com.iiiivaska.TraVerse",
                    "",
                ],
                env=env,
                capture_output=True,
                text=True,
                check=True,
            )
            self.assertEqual(
                auto_res.stdout.strip(),
                "11111111-1111-1111-1111-111111111111\tTraVerse AppStore\tTEAM123456\tTraVerse LiveActivity AppStore",
            )

            # 2) Explicit UUID resolves canonical Name for .LiveActivity profile
            explicit_res = subprocess.run(
                [
                    "python3",
                    "-c",
                    resolver_code,
                    "",
                    "TraVerse AppStore",
                    "22222222-2222-2222-2222-222222222222",
                    "com.iiiivaska.TraVerse",
                    "",
                ],
                env=env,
                capture_output=True,
                text=True,
                check=True,
            )
            self.assertEqual(
                explicit_res.stdout.strip(),
                "11111111-1111-1111-1111-111111111111\tTraVerse AppStore\tTEAM123456\tTraVerse LiveActivity AppStore",
            )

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
        for expected in (
            "release-please",
            "staging-android",
            "deploy-staging",
            "production-android",
            "deploy-production-site",
            "promote-production",
            "promote-testflight-rc",
        ):
            self.assertIn(expected, jobs)

        self.assertEqual(
            jobs["release-please"]["permissions"],
            {"contents": "write", "pull-requests": "write"},
        )
        self.assertEqual(
            jobs["staging-android"]["uses"],
            "./.github/workflows/android-release-reusable.yml",
        )
        self.assertEqual(jobs["staging-android"]["with"]["environment_name"], "staging")
        self.assertFalse(jobs["staging-android"]["with"]["require_signed"])
        self.assertIn("needs.release-please.outputs.release_created == 'true'", jobs["staging-android"]["if"])
        self.assertEqual(jobs["deploy-staging"]["environment"], "staging")

        # Single 1-Click Approval frontier on `production` for Android signed build + site deploy + optional TestFlight RC.
        expected_frontier = ["release-please", "staging-android", "deploy-staging"]
        self.assertEqual(jobs["production-android"]["needs"], expected_frontier)
        self.assertEqual(
            jobs["production-android"]["uses"],
            "./.github/workflows/android-release-reusable.yml",
        )
        self.assertEqual(jobs["production-android"]["with"]["environment_name"], "production")
        self.assertEqual(
            jobs["production-android"]["with"]["require_signed"],
            "${{ needs.release-please.outputs.dry_run != 'true' }}",
        )
        self.assertIn("android-production-", jobs["production-android"]["with"]["artifact_name"])

        self.assertEqual(jobs["deploy-production-site"]["needs"], expected_frontier)
        self.assertEqual(jobs["deploy-production-site"]["environment"], "production")
        self.assertEqual(jobs["promote-testflight-rc"]["needs"], expected_frontier)

        # promote-production runs after the frontier with no second environment approval prompt,
        # downloads strictly the production artifact, and forbids *-unsigned.apk on live releases.
        self.assertNotIn("environment", jobs["promote-production"])
        self.assertEqual(
            jobs["promote-production"]["needs"],
            ["release-please", "production-android", "deploy-production-site"],
        )
        promote_steps = jobs["promote-production"]["steps"]
        dl_step = next(s for s in promote_steps if s.get("uses", "").startswith("actions/download-artifact@"))
        self.assertIn("android-production-", dl_step["with"]["name"])
        upload_run = _extract_step_run(
            promote_steps,
            "Verify signed production assets and upload to GitHub Release",
        )
        self.assertIn("*-unsigned.apk", upload_run)
        self.assertIn("sha256sum -c SHA256SUMS.txt", upload_run)
        self.assertIn("android-release.apk", upload_run)

        raw_text = (WORKFLOWS_DIR / "release-please.yml").read_text(encoding="utf-8")
        self.assertIn("https://traverse-bike.pages.dev", raw_text)
        self.assertIn("/privacy/", raw_text)
        self.assertIn("/terms/", raw_text)
        self.assertIn("form-action 'none'", raw_text)
        # Pinned wrangler 3.x.y (no floating `wrangler@3 `) and non-interactive rollback `--yes`.
        self.assertNotRegex(raw_text, r"wrangler@3(?:\s|$)")
        self.assertIn("wrangler@3.114.17 pages deploy site", raw_text)
        self.assertIn("wrangler@3.114.17 pages deployment rollback", raw_text)
        self.assertIn("--yes </dev/null", raw_text)

    def test_android_release_reusable_contract_and_trusted_ref_step_order(self) -> None:
        doc = _load_yaml(WORKFLOWS_DIR / "android-release-reusable.yml")
        triggers = _workflow_on(doc)
        self.assertIn("workflow_call", triggers)
        self.assertIn("workflow_dispatch", triggers)
        self.assertNotIn("pull_request", triggers)
        self.assertIn("require_signed", triggers["workflow_call"]["inputs"])
        self.assertIn("require_signed", triggers["workflow_dispatch"]["inputs"])

        job = doc["jobs"]["android-release"]
        self.assertEqual(job["environment"], "${{ inputs.environment_name }}")
        self.assertEqual(
            job["permissions"],
            {"contents": "read", "id-token": "write", "attestations": "write"},
        )

        steps = job["steps"]
        step_names = [s.get("name") for s in steps]
        checkout_idx = step_names.index("Checkout repository")
        verify_idx = step_names.index("Verify checked-out commit belongs to trusted origin ref")
        keystore_idx = step_names.index("Stage temporary Android release keystore (when signing secrets configured)")
        build_idx = step_names.index("Build Android Release APK & AAB + Gate 3 + Store Compliance")
        attest_idx = step_names.index("Attest Android release artifact provenance (GitHub OIDC)")

        self.assertEqual(steps[checkout_idx]["with"].get("fetch-depth"), 0)
        self.assertEqual(verify_idx, checkout_idx + 1)
        self.assertLess(verify_idx, keystore_idx)
        self.assertLess(verify_idx, build_idx)
        self.assertLess(build_idx, attest_idx)
        self.assertLess(attest_idx, step_names.index("Upload verified Android release artifacts"))
        self.assertEqual(steps[attest_idx]["uses"], "actions/attest-build-provenance@v4")
        self.assertEqual(steps[attest_idx]["if"], "inputs.attest_provenance == true")
        self.assertEqual(
            steps[attest_idx]["with"],
            {
                "subject-path": "${{ steps.stage_dist.outputs.apk_file }}\n"
                "${{ steps.stage_dist.outputs.aab_file }}\n"
            },
        )

        raw_text = (WORKFLOWS_DIR / "android-release-reusable.yml").read_text(encoding="utf-8")
        self.assertIn("build-android-valhalla-sdk.sh --print-cache-key", raw_text)
        self.assertIn("./scripts/build-android-release.sh --both", raw_text)
        self.assertIn("scripts/check-symbol-hygiene.py", raw_text)
        self.assertIn("rm -rf \"${RUNNER_TEMP}/android-signing\"", raw_text)
        self.assertIn("refs/trusted/heads/main", raw_text)
        self.assertIn("merge-base --is-ancestor", raw_text)

    def test_ios_testflight_reusable_verifies_trusted_ref_before_secrets_and_build(self) -> None:
        doc = _load_yaml(WORKFLOWS_DIR / "ios-testflight-reusable.yml")
        steps = doc["jobs"]["testflight-deploy"]["steps"]
        step_names = [s.get("name") for s in steps]

        checkout_idx = step_names.index("Checkout repository")
        verify_idx = step_names.index("Verify checked-out commit belongs to trusted origin ref")
        compliance_idx = step_names.index("Store Pre-Submission Compliance Guard (iOS)")
        asc_idx = step_names.index("Stage App Store Connect API Key (.p8)")
        signing_idx = step_names.index("Configure temporary macOS signing keychain & provisioning profile")
        build_idx = step_names.index("Build iOS iphoneos arm64 archive (+ signed IPA)")

        self.assertEqual(steps[checkout_idx]["with"].get("fetch-depth"), 0)
        self.assertEqual(verify_idx, checkout_idx + 1)
        self.assertLess(verify_idx, compliance_idx)
        self.assertLess(verify_idx, asc_idx)
        self.assertLess(verify_idx, signing_idx)
        self.assertLess(verify_idx, build_idx)

    def test_trusted_origin_ref_verification_blocks_fork_pr_sha_and_allows_official_refs(self) -> None:
        doc = _load_yaml(WORKFLOWS_DIR / "android-release-reusable.yml")
        script = _extract_step_run(
            doc["jobs"]["android-release"]["steps"],
            "Verify checked-out commit belongs to trusted origin ref",
        )
        # Ensure iOS reusable workflow uses the exact same trusted-ref check logic.
        ios_doc = _load_yaml(WORKFLOWS_DIR / "ios-testflight-reusable.yml")
        ios_script = _extract_step_run(
            ios_doc["jobs"]["testflight-deploy"]["steps"],
            "Verify checked-out commit belongs to trusted origin ref",
        )
        self.assertEqual(script, ios_script)

        with tempfile.TemporaryDirectory(prefix="trv-trusted-ref-") as tmp:
            root = Path(tmp)
            origin = root / "origin.git"
            work = root / "work"
            git_env = {
                **os.environ,
                "GIT_AUTHOR_NAME": "Test",
                "GIT_AUTHOR_EMAIL": "test@example.com",
                "GIT_COMMITTER_NAME": "Test",
                "GIT_COMMITTER_EMAIL": "test@example.com",
            }

            subprocess.run(["git", "init", "--bare", "-b", "main", str(origin)], check=True, capture_output=True)
            subprocess.run(["git", "clone", str(origin), str(work)], check=True, capture_output=True)

            def commit(msg: str, filename: str) -> str:
                (work / filename).write_text(msg + "\n", encoding="utf-8")
                subprocess.run(["git", "-C", str(work), "add", filename], check=True, env=git_env)
                subprocess.run(["git", "-C", str(work), "commit", "-m", msg], check=True, env=git_env, capture_output=True)
                return subprocess.check_output(["git", "-C", str(work), "rev-parse", "HEAD"], text=True).strip()

            main_c1 = commit("initial main", "a.txt")
            main_c2 = commit("second main", "b.txt")
            subprocess.run(["git", "-C", str(work), "push", "origin", "main"], check=True, capture_output=True)

            # Annotated release tag v1.0.0 on main_c2.
            subprocess.run(
                ["git", "-C", str(work), "tag", "-a", "v1.0.0", "-m", "Release v1.0.0"],
                check=True,
                env=git_env,
            )
            subprocess.run(["git", "-C", str(work), "push", "origin", "refs/tags/v1.0.0"], check=True, capture_output=True)

            # Release branch release/v1.0 (intentionally zero hotfix/v* branches on origin).
            subprocess.run(["git", "-C", str(work), "checkout", "-b", "release/v1.0", main_c2], check=True, capture_output=True)
            rel_c1 = commit("release stabilization", "rel.txt")
            subprocess.run(["git", "-C", str(work), "push", "origin", "release/v1.0"], check=True, capture_output=True)

            # Simulate untrusted fork PR commit present in origin's object database under refs/pull/99/head.
            subprocess.run(["git", "-C", str(work), "checkout", "-b", "untrusted-pr", main_c1], check=True, capture_output=True)
            pr_sha = commit("untrusted fork PR payload", "evil.txt")
            subprocess.run(
                ["git", "-C", str(work), "push", "origin", f"{pr_sha}:refs/pull/99/head"],
                check=True,
                capture_output=True,
            )

            def check_ref(target_ref: str) -> subprocess.CompletedProcess[str]:
                clone_dir = root / f"check-{abs(hash(target_ref)) % 100000}"
                shutil.rmtree(clone_dir, ignore_errors=True)
                subprocess.run(["git", "clone", str(origin), str(clone_dir)], check=True, capture_output=True)
                subprocess.run(["git", "-C", str(clone_dir), "fetch", "origin", target_ref], check=True, capture_output=True)
                subprocess.run(["git", "-C", str(clone_dir), "checkout", "--detach", "FETCH_HEAD"], check=True, capture_output=True)
                return subprocess.run(
                    ["bash", "-c", script],
                    cwd=str(clone_dir),
                    env={**git_env, "INPUT_REF": target_ref, "GITHUB_TOKEN": "dummy-local-token"},
                    capture_output=True,
                    text=True,
                )

            for allowed in (main_c1, main_c2, rel_c1, "v1.0.0"):
                res = check_ref(allowed)
                self.assertEqual(res.returncode, 0, f"Expected trusted ref {allowed} to pass: {res.stdout}\n{res.stderr}")
                self.assertIn("Verified trusted ref:", res.stdout)

            # Raw commit SHA from untrusted fork PR MUST be rejected!
            blocked = check_ref(pr_sha)
            self.assertNotEqual(blocked.returncode, 0, f"Untrusted fork PR SHA {pr_sha} MUST fail")
            self.assertIn("Untrusted inputs.ref", blocked.stdout + blocked.stderr)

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
            self.assertIn("github.event.pull_request.head.repo.full_name == github.repository", cond)
            self.assertIn("github-actions[bot]", cond)
            self.assertIn("startsWith(github.event.pull_request.head.ref, 'release-please--')", cond)


if __name__ == "__main__":
    unittest.main()
