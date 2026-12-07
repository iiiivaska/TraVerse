from __future__ import annotations

import importlib.util
import json
import sys
import unittest
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPT_PATH = REPO_ROOT / "scripts" / "check-pr-merge-gate.py"


def _load_merge_gate():
    spec = importlib.util.spec_from_file_location("check_pr_merge_gate_mod", SCRIPT_PATH)
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    sys.modules["check_pr_merge_gate_mod"] = mod
    spec.loader.exec_module(mod)
    return mod


GATE = _load_merge_gate()

HEAD_SHA = "a789a5ad5702c0c74644ce3f1315bf34dc16c6e4"


def _codex_clean_comment(commit_sha: str = HEAD_SHA) -> dict[str, str]:
    state = {
        "code_review": {
            "commit_sha": commit_sha,
            "has_any_findings": False,
            "has_unresolved_findings": False,
            "status": "completed",
        },
        "security_review": {
            "commit_sha": None,
            "has_any_findings": None,
            "has_unresolved_findings": None,
            "status": None,
        },
    }
    return {
        "author": "chatgpt-codex-connector",
        "body": f"<!-- codex-review-state:v1 {json.dumps(state)} -->",
    }


def _check_run(
    name: str,
    *,
    status: str = "COMPLETED",
    conclusion: str | None = "SUCCESS",
    started_at: str | None = None,
    completed_at: str | None = None,
    workflow: str | None = None,
) -> dict[str, Any]:
    item: dict[str, Any] = {
        "__typename": "CheckRun",
        "name": name,
        "status": status,
        "conclusion": conclusion,
    }
    if started_at is not None:
        item["startedAt"] = started_at
    if completed_at is not None:
        item["completedAt"] = completed_at
    if workflow is not None:
        item["checkSuite"] = {"workflowRun": {"workflow": {"name": workflow}}}
    return item


def _base_snapshot(checks: list[dict[str, Any]]) -> dict[str, Any]:
    return {
        "head_sha": HEAD_SHA,
        "pr_state": "OPEN",
        "is_draft": False,
        "mergeable": "MERGEABLE",
        "checks": checks,
        "issue_comments": [_codex_clean_comment()],
        "review_threads": [],
    }


class TestCheckPrMergeGate(unittest.TestCase):
    def test_ignores_cancelled_codex_gate_workflow_job_duplicates(self) -> None:
        snap = _base_snapshot(
            [
                _check_run(
                    "PR Title, Body & Repo Hygiene",
                    conclusion="SUCCESS",
                    started_at="2026-12-07T15:43:45Z",
                    completed_at="2026-12-07T15:44:01Z",
                    workflow="PR Hygiene & Harness Checks",
                ),
                _check_run(
                    "Update Codex Code Review Gate Status",
                    conclusion="CANCELLED",
                    started_at="2026-12-07T15:55:01Z",
                    completed_at="2026-12-07T15:55:03Z",
                    workflow="Codex Code Review Gate",
                ),
                _check_run(
                    "Update Codex Code Review Gate Status",
                    conclusion="SUCCESS",
                    started_at="2026-12-07T15:55:21Z",
                    completed_at="2026-12-07T15:55:29Z",
                    workflow="Codex Code Review Gate",
                ),
                {
                    "__typename": "StatusContext",
                    "context": "Codex Code Review Gate",
                    "state": "SUCCESS",
                    "createdAt": "2026-12-07T15:55:25Z",
                },
            ]
        )
        res = GATE.evaluate_pr_snapshot(snap)
        self.assertTrue(res["allowed"], f"Expected PASS, got {res}")
        self.assertEqual(res["state"], "success")

        solo_cancelled = _base_snapshot(
            [
                _check_run("PR Title, Body & Repo Hygiene", conclusion="SUCCESS"),
                _check_run("Update Codex Code Review Gate Status", conclusion="CANCELLED"),
                {"__typename": "StatusContext", "context": "Codex Code Review Gate", "state": "SUCCESS"},
            ]
        )
        res_solo = GATE.evaluate_pr_snapshot(solo_cancelled)
        self.assertTrue(res_solo["allowed"], f"Expected PASS with solo cancelled gate job, got {res_solo}")

        unrelated_wf = _base_snapshot(
            [
                _check_run("PR Title, Body & Repo Hygiene", conclusion="SUCCESS"),
                _check_run(
                    "Update Codex Code Review Gate Status",
                    conclusion="FAILURE",
                    workflow="Unrelated Product Workflow",
                ),
            ]
        )
        res_unrelated = GATE.evaluate_pr_snapshot(unrelated_wf)
        self.assertFalse(res_unrelated["allowed"], "Failure in an unrelated workflow must not be ignored")
        self.assertEqual(res_unrelated["state"], "failure")

    def test_deduplicates_rerun_cancelled_to_success_regardless_of_api_order(self) -> None:
        older = _check_run(
            "Gate 4 (C++20) & Full-Stack JVM E2E",
            conclusion="CANCELLED",
            started_at="2026-12-07T15:40:00Z",
            completed_at="2026-12-07T15:40:30Z",
            workflow="Integration E2E & Gate 4 CI",
        )
        newer = _check_run(
            "Gate 4 (C++20) & Full-Stack JVM E2E",
            conclusion="SUCCESS",
            started_at="2026-12-07T15:42:00Z",
            completed_at="2026-12-07T15:45:00Z",
            workflow="Integration E2E & Gate 4 CI",
        )
        for ordered in ([older, newer], [newer, older]):
            res = GATE.evaluate_pr_snapshot(_base_snapshot(ordered))
            self.assertTrue(res["allowed"], f"Expected rerun SUCCESS to pass, got {res}")
            self.assertEqual(res["state"], "success")

    def test_regression_success_to_failure_remains_blocked(self) -> None:
        older = _check_run(
            "Gates 1 & 7",
            conclusion="SUCCESS",
            started_at="2026-12-07T15:40:00Z",
            completed_at="2026-12-07T15:41:00Z",
            workflow="CI Enforcement Gates",
        )
        newer = _check_run(
            "Gates 1 & 7",
            conclusion="FAILURE",
            started_at="2026-12-07T15:45:00Z",
            completed_at="2026-12-07T15:46:00Z",
            workflow="CI Enforcement Gates",
        )
        for ordered in ([older, newer], [newer, older]):
            res = GATE.evaluate_pr_snapshot(_base_snapshot(ordered))
            self.assertFalse(res["allowed"], f"Expected regression FAILURE to block, got {res}")
            self.assertEqual(res["state"], "failure")

    def test_regression_success_to_cancelled_remains_blocked(self) -> None:
        older = _check_run(
            "Gate 9 — Privacy Canary",
            conclusion="SUCCESS",
            started_at="2026-12-07T15:40:00Z",
            completed_at="2026-12-07T15:41:00Z",
            workflow="Gate 9 CI",
        )
        newer = _check_run(
            "Gate 9 — Privacy Canary",
            conclusion="CANCELLED",
            started_at="2026-12-07T15:45:00Z",
            completed_at="2026-12-07T15:45:20Z",
            workflow="Gate 9 CI",
        )
        res = GATE.evaluate_pr_snapshot(_base_snapshot([older, newer]))
        self.assertFalse(res["allowed"], f"Expected freshest CANCELLED to block, got {res}")
        self.assertEqual(res["state"], "failure")

    def test_success_to_in_progress_with_empty_completed_at_blocks_as_pending(self) -> None:
        older = _check_run(
            "Gate 4 E2E",
            status="COMPLETED",
            conclusion="SUCCESS",
            started_at="2026-12-07T15:40:00Z",
            completed_at="2026-12-07T15:42:00Z",
            workflow="Integration E2E",
        )
        newer_running = _check_run(
            "Gate 4 E2E",
            status="IN_PROGRESS",
            conclusion=None,
            started_at="2026-12-07T15:45:00Z",
            completed_at="",
            workflow="Integration E2E",
        )
        for ordered in ([older, newer_running], [newer_running, older]):
            res = GATE.evaluate_pr_snapshot(_base_snapshot(ordered))
            self.assertFalse(res["allowed"], f"Expected IN_PROGRESS rerun to block, got {res}")
            self.assertEqual(res["state"], "pending")

        same_start_running = _check_run(
            "Gate 4 E2E",
            status="IN_PROGRESS",
            conclusion="",
            started_at="2026-12-07T15:40:00Z",
            completed_at=None,
            workflow="Integration E2E",
        )
        res_same_start = GATE.evaluate_pr_snapshot(_base_snapshot([older, same_start_running]))
        self.assertFalse(res_same_start["allowed"])
        self.assertEqual(res_same_start["state"], "pending")

    def test_success_to_queued_without_started_at_blocks_as_pending(self) -> None:
        older = _check_run(
            "Gate 4 E2E",
            status="COMPLETED",
            conclusion="SUCCESS",
            started_at="2026-12-07T15:40:00Z",
            completed_at="2026-12-07T15:42:00Z",
            workflow="Integration E2E",
        )
        queued = _check_run(
            "Gate 4 E2E",
            status="QUEUED",
            conclusion=None,
            started_at=None,
            completed_at=None,
            workflow="Integration E2E",
        )
        res = GATE.evaluate_pr_snapshot(_base_snapshot([older, queued]))
        self.assertFalse(res["allowed"], f"Expected unstarted QUEUED rerun to block, got {res}")
        self.assertEqual(res["state"], "pending")

    def test_same_check_name_in_different_workflows_does_not_mask_failure(self) -> None:
        failing_wf_a = _check_run(
            "Security Scan",
            conclusion="FAILURE",
            started_at="2026-12-07T15:40:00Z",
            completed_at="2026-12-07T15:41:00Z",
            workflow="CI Enforcement Gates",
        )
        passing_wf_b = _check_run(
            "Security Scan",
            conclusion="SUCCESS",
            started_at="2026-12-07T15:45:00Z",
            completed_at="2026-12-07T15:46:00Z",
            workflow="PR Hygiene & Harness Checks",
        )
        res = GATE.evaluate_pr_snapshot(_base_snapshot([failing_wf_a, passing_wf_b]))
        self.assertFalse(res["allowed"], f"Passing job in another workflow must NOT mask failure: {res}")
        self.assertEqual(res["state"], "failure")

    def test_tie_breaking_by_completed_at_then_api_position(self) -> None:
        same_start_old = _check_run(
            "Unit Tests",
            conclusion="CANCELLED",
            started_at="2026-12-07T15:40:00Z",
            completed_at="2026-12-07T15:40:05Z",
            workflow="CI",
        )
        same_start_new = _check_run(
            "Unit Tests",
            conclusion="SUCCESS",
            started_at="2026-12-07T15:40:00Z",
            completed_at="2026-12-07T15:41:00Z",
            workflow="CI",
        )
        res = GATE.evaluate_pr_snapshot(_base_snapshot([same_start_new, same_start_old]))
        self.assertTrue(res["allowed"], f"Expected newer completedAt to win tie: {res}")

        no_ts_pass = _base_snapshot(
            [
                _check_run("NoTsCheck", conclusion="CANCELLED"),
                _check_run("NoTsCheck", conclusion="SUCCESS"),
            ]
        )
        self.assertTrue(GATE.evaluate_pr_snapshot(no_ts_pass)["allowed"])

        no_ts_fail = _base_snapshot(
            [
                _check_run("NoTsCheck", conclusion="SUCCESS"),
                _check_run("NoTsCheck", conclusion="FAILURE"),
            ]
        )
        self.assertFalse(GATE.evaluate_pr_snapshot(no_ts_fail)["allowed"])

    def test_status_context_deduplication_prefers_freshest_created_at(self) -> None:
        old_fail = {
            "__typename": "StatusContext",
            "context": "external/lint",
            "state": "FAILURE",
            "createdAt": "2026-12-07T15:40:00Z",
        }
        new_ok = {
            "__typename": "StatusContext",
            "context": "external/lint",
            "state": "SUCCESS",
            "createdAt": "2026-12-07T15:42:00Z",
        }
        res_ok = GATE.evaluate_pr_snapshot(_base_snapshot([new_ok, old_fail]))
        self.assertTrue(res_ok["allowed"], f"Expected fresher StatusContext SUCCESS to pass: {res_ok}")

        old_ok = {
            "__typename": "StatusContext",
            "context": "external/lint",
            "state": "SUCCESS",
            "createdAt": "2026-12-07T15:40:00Z",
        }
        new_fail = {
            "__typename": "StatusContext",
            "context": "external/lint",
            "state": "FAILURE",
            "createdAt": "2026-12-07T15:42:00Z",
        }
        res_fail = GATE.evaluate_pr_snapshot(_base_snapshot([old_ok, new_fail]))
        self.assertFalse(res_fail["allowed"])
        self.assertEqual(res_fail["state"], "failure")


if __name__ == "__main__":
    unittest.main()
