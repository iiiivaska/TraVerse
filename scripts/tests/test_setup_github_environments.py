#!/usr/bin/env python3
"""Unit tests for scripts/setup-github-environments.sh."""

from __future__ import annotations

import json
import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
SCRIPT_PATH = REPO_ROOT / "scripts" / "setup-github-environments.sh"


def _create_fake_gh(
    directory: Path,
    log_file: Path,
    *,
    auth_ok: bool = True,
    user_id: str = "987654",
    existing_policies: dict[str, list[dict[str, str]]] | None = None,
) -> Path:
    """Create a fake `gh` executable that logs API calls and returns canned JSON."""
    existing = existing_policies or {}
    fake_gh = directory / "gh"
    fake_gh.write_text(
        f"""#!/usr/bin/env python3
import json, os, sys
from pathlib import Path

LOG_FILE = Path({str(log_file)!r})
AUTH_OK = {auth_ok!r}
USER_ID = {user_id!r}
EXISTING = {json.dumps(existing)!r}

args = sys.argv[1:]
if args[:2] == ["auth", "status"]:
    sys.exit(0 if AUTH_OK else 1)

if args and args[0] == "api":
    method = "GET"
    endpoint = None
    has_input = False
    jq_expr = None
    i = 1
    while i < len(args):
        tok = args[i]
        if tok == "--method":
            method = args[i + 1]
            i += 2
        elif tok == "--jq":
            jq_expr = args[i + 1]
            i += 2
        elif tok == "--input":
            has_input = True
            i += 2
        elif tok == "--paginate":
            i += 1
        elif tok.startswith("-"):
            i += 1
        else:
            endpoint = tok
            i += 1

    body = sys.stdin.read().strip() if has_input else ""
    parsed_body = json.loads(body) if body else None
    entry = {{"method": method, "endpoint": endpoint, "body": parsed_body}}
    with LOG_FILE.open("a", encoding="utf-8") as fh:
        fh.write(json.dumps(entry) + "\\n")

    if method == "GET" and endpoint and endpoint.startswith("users/"):
        if jq_expr == ".id":
            print(USER_ID)
        else:
            print(json.dumps({{"id": int(USER_ID)}}))
        sys.exit(0)

    if method == "GET" and endpoint and endpoint.endswith("/deployment-branch-policies"):
        env_name = endpoint.split("/environments/")[1].split("/")[0]
        policies = json.loads(EXISTING).get(env_name, [])
        print(json.dumps({{"total_count": len(policies), "branch_policies": policies}}))
        sys.exit(0)

    print("{{}}")
    sys.exit(0)

sys.stderr.write(f"Unexpected fake gh invocation: {{args}}\\n")
sys.exit(2)
""",
        encoding="utf-8",
    )
    fake_gh.chmod(fake_gh.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
    return fake_gh


class SetupGitHubEnvironmentsTest(unittest.TestCase):
    def test_bash_syntax_and_self_test(self) -> None:
        syntax = subprocess.run(["bash", "-n", str(SCRIPT_PATH)], capture_output=True, text=True)
        self.assertEqual(syntax.returncode, 0, syntax.stderr)

        self_test = subprocess.run(
            ["bash", str(SCRIPT_PATH), "--self-test"],
            capture_output=True,
            text=True,
        )
        self.assertEqual(self_test.returncode, 0, self_test.stderr)
        self.assertIn("PASS", self_test.stdout)

    def test_default_mode_is_dry_run_and_never_calls_gh(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            log_file = tmp_path / "gh.log"
            fake_gh = _create_fake_gh(tmp_path, log_file, auth_ok=False)

            res = subprocess.run(
                ["bash", str(SCRIPT_PATH), "--gh-bin", str(fake_gh)],
                capture_output=True,
                text=True,
            )
            self.assertEqual(res.returncode, 0, res.stderr)
            self.assertFalse(log_file.exists(), "Dry-run must not invoke gh")
            self.assertIn("[dry-run] PUT repos/iiiivaska/TraVerse/actions/permissions/workflow", res.stdout)
            self.assertIn('"default_workflow_permissions": "read"', res.stdout)
            self.assertIn('"can_approve_pull_request_reviews": true', res.stdout)
            self.assertIn("[dry-run] PUT repos/iiiivaska/TraVerse/environments/internal", res.stdout)
            self.assertIn("[dry-run] PUT repos/iiiivaska/TraVerse/environments/staging", res.stdout)
            self.assertIn("[dry-run] PUT repos/iiiivaska/TraVerse/environments/production", res.stdout)
            self.assertIn('"prevent_self_review": false', res.stdout)
            self.assertIn('{"name": "v*", "type": "tag"}', res.stdout)

    def test_apply_creates_permissions_environments_and_policies(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            log_file = tmp_path / "gh.log"
            fake_gh = _create_fake_gh(tmp_path, log_file, user_id="1357911")

            res = subprocess.run(
                [
                    "bash",
                    str(SCRIPT_PATH),
                    "--apply",
                    "--repo",
                    "iiiivaska/TraVerse",
                    "--reviewer",
                    "iiiivaska",
                    "--gh-bin",
                    str(fake_gh),
                ],
                capture_output=True,
                text=True,
            )
            self.assertEqual(res.returncode, 0, res.stderr)
            calls = [json.loads(line) for line in log_file.read_text(encoding="utf-8").splitlines()]

            put_calls = {
                c["endpoint"]: c["body"]
                for c in calls
                if c["method"] == "PUT"
            }
            self.assertEqual(
                put_calls["repos/iiiivaska/TraVerse/actions/permissions/workflow"],
                {
                    "default_workflow_permissions": "read",
                    "can_approve_pull_request_reviews": True,
                },
            )
            self.assertEqual(
                put_calls["repos/iiiivaska/TraVerse/environments/internal"]["reviewers"],
                [],
            )
            self.assertEqual(
                put_calls["repos/iiiivaska/TraVerse/environments/staging"]["reviewers"],
                [],
            )
            prod = put_calls["repos/iiiivaska/TraVerse/environments/production"]
            self.assertFalse(prod["prevent_self_review"])
            self.assertEqual(prod["reviewers"], [{"type": "User", "id": 1357911}])
            self.assertEqual(
                prod["deployment_branch_policy"],
                {"protected_branches": False, "custom_branch_policies": True},
            )

            post_policies = [
                (c["endpoint"], c["body"]["type"], c["body"]["name"])
                for c in calls
                if c["method"] == "POST"
            ]
            self.assertEqual(
                post_policies,
                [
                    ("repos/iiiivaska/TraVerse/environments/internal/deployment-branch-policies", "branch", "main"),
                    ("repos/iiiivaska/TraVerse/environments/internal/deployment-branch-policies", "branch", "release/v*"),
                    ("repos/iiiivaska/TraVerse/environments/internal/deployment-branch-policies", "branch", "hotfix/v*"),
                    ("repos/iiiivaska/TraVerse/environments/staging/deployment-branch-policies", "branch", "main"),
                    ("repos/iiiivaska/TraVerse/environments/staging/deployment-branch-policies", "branch", "release/v*"),
                    ("repos/iiiivaska/TraVerse/environments/staging/deployment-branch-policies", "branch", "hotfix/v*"),
                    ("repos/iiiivaska/TraVerse/environments/staging/deployment-branch-policies", "tag", "v*"),
                    ("repos/iiiivaska/TraVerse/environments/production/deployment-branch-policies", "branch", "main"),
                    ("repos/iiiivaska/TraVerse/environments/production/deployment-branch-policies", "branch", "release/v*"),
                    ("repos/iiiivaska/TraVerse/environments/production/deployment-branch-policies", "branch", "hotfix/v*"),
                    ("repos/iiiivaska/TraVerse/environments/production/deployment-branch-policies", "tag", "v*"),
                ],
            )

    def test_apply_is_idempotent_and_skips_existing_branch_policies(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            log_file = tmp_path / "gh.log"
            existing = {
                "internal": [
                    {"name": "main", "type": "branch"},
                    {"name": "release/v*", "type": "branch"},
                    {"name": "hotfix/v*", "type": "branch"},
                ],
                "staging": [
                    {"name": "main", "type": "branch"},
                    {"name": "v*", "type": "tag"},
                ],
                "production": [
                    {"name": "main", "type": "branch"},
                    {"name": "release/v*", "type": "branch"},
                    {"name": "hotfix/v*", "type": "branch"},
                    {"name": "v*", "type": "tag"},
                ],
            }
            fake_gh = _create_fake_gh(
                tmp_path,
                log_file,
                user_id="42",
                existing_policies=existing,
            )

            res = subprocess.run(
                [
                    "bash",
                    str(SCRIPT_PATH),
                    "--apply",
                    "--reviewer-id",
                    "42",
                    "--gh-bin",
                    str(fake_gh),
                ],
                capture_output=True,
                text=True,
            )
            self.assertEqual(res.returncode, 0, res.stderr)
            calls = [json.loads(line) for line in log_file.read_text(encoding="utf-8").splitlines()]
            post_calls = [c for c in calls if c["method"] == "POST"]
            self.assertEqual(
                [(c["endpoint"], c["body"]) for c in post_calls],
                [
                    (
                        "repos/iiiivaska/TraVerse/environments/staging/deployment-branch-policies",
                        {"name": "release/v*", "type": "branch"},
                    ),
                    (
                        "repos/iiiivaska/TraVerse/environments/staging/deployment-branch-policies",
                        {"name": "hotfix/v*", "type": "branch"},
                    ),
                ],
            )

    def test_rejects_invalid_inputs_and_unauthenticated_apply(self) -> None:
        bad_cases = [
            ["--dry-run", "--apply"],
            ["--repo", "no-slash"],
            ["--reviewer", "bad login!"],
            ["--reviewer-id", "not-a-number"],
            ["--reviewer-id", "0"],
            ["--unknown-flag"],
        ]
        for args in bad_cases:
            res = subprocess.run(
                ["bash", str(SCRIPT_PATH), *args],
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(res.returncode, 0, f"Expected failure for {args}")

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            log_file = tmp_path / "gh.log"
            fake_gh = _create_fake_gh(tmp_path, log_file, auth_ok=False)
            res = subprocess.run(
                ["bash", str(SCRIPT_PATH), "--apply", "--gh-bin", str(fake_gh)],
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("not authenticated", res.stderr)
            self.assertFalse(log_file.exists())


if __name__ == "__main__":
    unittest.main()
