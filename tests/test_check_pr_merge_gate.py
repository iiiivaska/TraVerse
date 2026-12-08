from __future__ import annotations

import importlib.util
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
OLD_SHA = "1111111111111111111111111111111111111111"


def _antigravity_comment(
    commit_sha: str = HEAD_SHA,
    *,
    reviewer: str = "claude-opus-5-5",
    verdict: str = "APPROVE",
    created_at: str | None = None,
    extra_body: str = "Проверено: критичных проблем (P0/P1) не обнаружено.",
) -> dict[str, Any]:
    item: dict[str, Any] = {
        "author": "iiiivaska",
        "body": (
            f"## AI Code Review (`Antigravity · {reviewer}`)\n\n"
            f"<!-- ai-review:antigravity head={commit_sha} reviewer={reviewer} verdict={verdict} -->\n\n"
            f"{extra_body}"
        ),
    }
    if created_at is not None:
        item["createdAt"] = created_at
    return item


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


def _base_snapshot(
    checks: list[dict[str, Any]],
    *,
    comments: list[dict[str, Any]] | None = None,
    reviews: list[dict[str, Any]] | None = None,
    threads: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    return {
        "head_sha": HEAD_SHA,
        "pr_state": "OPEN",
        "is_draft": False,
        "mergeable": "MERGEABLE",
        "checks": checks,
        "issue_comments": [_antigravity_comment()] if comments is None else comments,
        "reviews": [] if reviews is None else reviews,
        "review_threads": [] if threads is None else threads,
    }


class TestCheckPrMergeGate(unittest.TestCase):
    def test_antigravity_approve_passes_full_and_short_sha(self) -> None:
        for sha_token, reviewer, verdict in (
            (HEAD_SHA, "claude-opus-5-5", "APPROVE"),
            (HEAD_SHA[:7], "gemini-4-neon", "approve"),
            (HEAD_SHA[:12].upper(), "claude-opus-5-5", "Approve"),
        ):
            snap = _base_snapshot(
                [_check_run("PR Title, Body & Repo Hygiene", conclusion="SUCCESS")],
                comments=[_antigravity_comment(sha_token, reviewer=reviewer, verdict=verdict)],
            )
            res = GATE.evaluate_pr_snapshot(snap)
            self.assertTrue(res["allowed"], f"Expected PASS for {sha_token}/{reviewer}/{verdict}, got {res}")
            self.assertEqual(res["state"], "success")
            self.assertIn(reviewer, res["description"])

    def test_missing_or_stale_or_malformed_marker_is_pending(self) -> None:
        snap_missing = _base_snapshot([], comments=[])
        res_missing = GATE.evaluate_pr_snapshot(snap_missing)
        self.assertFalse(res_missing["allowed"])
        self.assertEqual(res_missing["state"], "pending")
        self.assertIn("Antigravity AI Code Review", res_missing["description"])

        snap_stale = _base_snapshot([], comments=[_antigravity_comment(OLD_SHA, verdict="APPROVE")])
        res_stale = GATE.evaluate_pr_snapshot(snap_stale)
        self.assertFalse(res_stale["allowed"])
        self.assertEqual(res_stale["state"], "pending")

        malformed_bodies = [
            "<!-- ai-review:antigravity head=abc123 reviewer=claude-opus-5-5 verdict=APPROVE -->",
            f"<!-- ai-review:antigravity head={HEAD_SHA} reviewer=claude-opus-5-5 verdict=LGTM -->",
            "<!-- ai-review:antigravity head=zzzzzzz reviewer=claude-opus-5-5 verdict=APPROVE -->",
            f"<!-- ai-review:antigravity head={HEAD_SHA} reviewer= verdict=APPROVE -->",
            "<!-- ai-review:antigravity head=<SHA> reviewer=<model> verdict=<APPROVE|REQUEST_CHANGES> -->",
        ]
        for body in malformed_bodies:
            snap_bad = _base_snapshot([], comments=[{"author": "iiiivaska", "body": body}])
            res_bad = GATE.evaluate_pr_snapshot(snap_bad)
            self.assertFalse(res_bad["allowed"], f"Malformed marker must not pass: {body}")
            self.assertEqual(res_bad["state"], "pending", f"Malformed marker must stay pending: {body}")

    def test_request_changes_blocks_and_round2_approve_overrides(self) -> None:
        r1 = _antigravity_comment(HEAD_SHA, reviewer="claude-opus-5-5", verdict="REQUEST_CHANGES")
        snap_r1 = _base_snapshot([], comments=[r1])
        res_r1 = GATE.evaluate_pr_snapshot(snap_r1)
        self.assertFalse(res_r1["allowed"])
        self.assertEqual(res_r1["state"], "failure")
        self.assertIn("claude-opus-5-5", res_r1["description"])

        r2 = _antigravity_comment(HEAD_SHA[:7], reviewer="claude-opus-5-5", verdict="APPROVE")
        snap_r2 = _base_snapshot([], comments=[r1, r2])
        res_r2 = GATE.evaluate_pr_snapshot(snap_r2)
        self.assertTrue(res_r2["allowed"], f"Round 2 APPROVE must override Round 1 REQUEST_CHANGES: {res_r2}")
        self.assertEqual(res_r2["state"], "success")

        # Malformed comment posted after valid APPROVE must not wipe out the valid APPROVE
        noise = {"author": "iiiivaska", "body": "Template: <!-- ai-review:antigravity head=<SHA> reviewer=<model> verdict=<APPROVE|REQUEST_CHANGES> -->"}
        snap_noise = _base_snapshot([], comments=[r1, r2, noise])
        res_noise = GATE.evaluate_pr_snapshot(snap_noise)
        self.assertTrue(res_noise["allowed"])
        self.assertEqual(res_noise["state"], "success")

    def test_marker_posted_in_pr_review_body_respects_chronology(self) -> None:
        r1_comment = _antigravity_comment(
            HEAD_SHA,
            reviewer="claude-opus-5-5",
            verdict="REQUEST_CHANGES",
            created_at="2026-12-08T10:00:00Z",
        )
        r2_review = {
            "author": "iiiivaska",
            "submittedAt": "2026-12-08T10:15:00Z",
            "body": f"<!-- ai-review:antigravity head={HEAD_SHA[:7]} reviewer=claude-opus-5-5 verdict=APPROVE -->",
        }
        snap = _base_snapshot([], comments=[r1_comment], reviews=[r2_review])
        res = GATE.evaluate_pr_snapshot(snap)
        self.assertTrue(res["allowed"], f"Later PR review APPROVE must win over earlier comment: {res}")

        r3_comment = _antigravity_comment(
            HEAD_SHA,
            reviewer="claude-opus-5-5",
            verdict="REQUEST_CHANGES",
            created_at="2026-12-08T10:30:00Z",
        )
        snap_r3 = _base_snapshot([], comments=[r1_comment, r3_comment], reviews=[r2_review])
        res_r3 = GATE.evaluate_pr_snapshot(snap_r3)
        self.assertFalse(res_r3["allowed"])
        self.assertEqual(res_r3["state"], "failure")

    def test_ignores_new_and_legacy_gate_checks_and_statuses(self) -> None:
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
                    "Update AI Code Review Gate Status",
                    conclusion="CANCELLED",
                    started_at="2026-12-07T15:55:01Z",
                    completed_at="2026-12-07T15:55:03Z",
                    workflow="AI Code Review Gate",
                ),
                {
                    "__typename": "StatusContext",
                    "context": "AI Code Review Gate",
                    "state": "PENDING",
                    "createdAt": "2026-12-07T15:55:25Z",
                },
                _check_run(
                    "Update Codex Code Review Gate Status",
                    conclusion="FAILURE",
                    started_at="2026-12-07T15:50:01Z",
                    completed_at="2026-12-07T15:50:03Z",
                    workflow="Codex Code Review Gate",
                ),
                {
                    "__typename": "StatusContext",
                    "context": "Codex Code Review Gate",
                    "state": "FAILURE",
                    "createdAt": "2026-12-07T15:50:25Z",
                },
            ]
        )
        res = GATE.evaluate_pr_snapshot(snap)
        self.assertTrue(res["allowed"], f"Expected PASS ignoring new + legacy gate checks, got {res}")
        self.assertEqual(res["state"], "success")

        legacy_pending = _base_snapshot(
            [
                _check_run("PR Title, Body & Repo Hygiene", conclusion="SUCCESS"),
                {"__typename": "StatusContext", "context": "Codex Code Review Gate", "state": "PENDING"},
            ]
        )
        self.assertTrue(GATE.evaluate_pr_snapshot(legacy_pending)["allowed"])

        for job_name in ("Update AI Code Review Gate Status", "Update Codex Code Review Gate Status"):
            unrelated_wf = _base_snapshot(
                [
                    _check_run("PR Title, Body & Repo Hygiene", conclusion="SUCCESS"),
                    _check_run(
                        job_name,
                        conclusion="FAILURE",
                        workflow="Unrelated Product Workflow",
                    ),
                ]
            )
            res_unrelated = GATE.evaluate_pr_snapshot(unrelated_wf)
            self.assertFalse(res_unrelated["allowed"], f"Failure in unrelated workflow must not be ignored ({job_name})")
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

    def test_format_antigravity_review_comment_roundtrip(self) -> None:
        formatted = GATE.format_antigravity_review_comment(
            HEAD_SHA,
            "claude-opus-5-5",
            "APPROVE",
            "Проверено: критичных проблем (P0/P1) не обнаружено.",
        )
        parsed = GATE.parse_antigravity_review(formatted)
        self.assertEqual(
            parsed,
            {"head": HEAD_SHA, "reviewer": "claude-opus-5-5", "verdict": "APPROVE"},
        )
        with self.assertRaises(ValueError):
            GATE.format_antigravity_review_comment("abc", "claude-opus-5-5", "APPROVE", "x")
        with self.assertRaises(ValueError):
            GATE.format_antigravity_review_comment(HEAD_SHA, "", "APPROVE", "x")
        with self.assertRaises(ValueError):
            GATE.format_antigravity_review_comment(HEAD_SHA, "claude-opus-5-5", "MAYBE", "x")

    def test_ignores_markers_in_blockquotes_code_fences_and_inline_code(self) -> None:
        marker = f"<!-- ai-review:antigravity head={HEAD_SHA} reviewer=claude-opus-5-5 verdict=APPROVE -->"
        non_authoritative_bodies = [
            f"> {marker}",
            f"   > > {marker}",
            f"> <!-- ai-review:antigravity\n> head={HEAD_SHA} reviewer=claude-opus-5-5 verdict=APPROVE -->",
            f"```\n{marker}\n```",
            f"```markdown\n{marker}\n```",
            f"````html\n```\n{marker}\n```\n````",
            f"~~~\n{marker}\n~~~",
            f"~~~~text\n{marker}\n~~~~",
            f"    {marker}",
            f"\t{marker}",
            f"Template: `{marker}`",
            f"Double ticks: ``{marker}``",
            f"Unclosed fence:\n```\n{marker}",
        ]
        for body in non_authoritative_bodies:
            self.assertIsNone(
                GATE.parse_antigravity_review(body),
                f"Marker inside quote/code must be ignored: {body!r}",
            )
            snap = _base_snapshot([], comments=[{"author": "iiiivaska", "body": body}])
            res = GATE.evaluate_pr_snapshot(snap)
            self.assertFalse(res["allowed"], f"Quoted/fenced marker must not pass gate: {body!r}")
            self.assertEqual(res["state"], "pending")

    def test_top_level_marker_wins_over_quoted_or_fenced_marker_in_same_comment(self) -> None:
        # Real REQUEST_CHANGES followed by a fenced APPROVE template must stay REQUEST_CHANGES.
        body_rc = (
            f"<!-- ai-review:antigravity head={HEAD_SHA} reviewer=claude-opus-5-5 verdict=REQUEST_CHANGES -->\n\n"
            "После правок нужно опубликовать:\n"
            "```markdown\n"
            f"<!-- ai-review:antigravity head={HEAD_SHA} reviewer=claude-opus-5-5 verdict=APPROVE -->\n"
            "```\n"
        )
        parsed_rc = GATE.parse_antigravity_review(body_rc)
        self.assertEqual(parsed_rc, {"head": HEAD_SHA, "reviewer": "claude-opus-5-5", "verdict": "REQUEST_CHANGES"})
        res_rc = GATE.evaluate_pr_snapshot(_base_snapshot([], comments=[{"author": "iiiivaska", "body": body_rc}]))
        self.assertFalse(res_rc["allowed"])
        self.assertEqual(res_rc["state"], "failure")

        # Quoted old REQUEST_CHANGES followed by real top-level APPROVE (even with stray backtick) must pass.
        body_ok = (
            f"> <!-- ai-review:antigravity head={HEAD_SHA} reviewer=claude-opus-5-5 verdict=REQUEST_CHANGES -->\n\n"
            "It`s fixed now.\n\n"
            f"<!-- ai-review:antigravity head={HEAD_SHA} reviewer=claude-opus-5-5 verdict=APPROVE -->\n"
        )
        parsed_ok = GATE.parse_antigravity_review(body_ok)
        self.assertEqual(parsed_ok, {"head": HEAD_SHA, "reviewer": "claude-opus-5-5", "verdict": "APPROVE"})
        res_ok = GATE.evaluate_pr_snapshot(_base_snapshot([], comments=[{"author": "iiiivaska", "body": body_ok}]))
        self.assertTrue(res_ok["allowed"])
        self.assertEqual(res_ok["state"], "success")

    def test_same_sha_verdicts_sorted_strictly_by_submitted_at_and_created_at(self) -> None:
        # Review started early (createdAt 09:00) but submitted late (submittedAt 10:30) beats comment at 10:00.
        comment_rc = _antigravity_comment(
            HEAD_SHA,
            reviewer="claude-opus-5-5",
            verdict="REQUEST_CHANGES",
            created_at="2026-12-08T10:00:00Z",
        )
        review_approve = {
            "author": "iiiivaska",
            "createdAt": "2026-12-08T09:00:00Z",
            "submittedAt": "2026-12-08T10:30:00Z",
            "body": f"<!-- ai-review:antigravity head={HEAD_SHA} reviewer=claude-opus-5-5 verdict=APPROVE -->",
        }
        for comments_list, reviews_list in (
            ([comment_rc], [review_approve]),
            ([review_approve, comment_rc], []),
            ([comment_rc, review_approve], []),
        ):
            res = GATE.evaluate_pr_snapshot(_base_snapshot([], comments=comments_list, reviews=reviews_list))
            self.assertTrue(res["allowed"], f"Latest submittedAt APPROVE must win regardless of ordering: {res}")
            self.assertEqual(res["state"], "success")

        # Conversely, later REQUEST_CHANGES overrides earlier APPROVE even when placed first in list.
        earlier_approve = _antigravity_comment(
            HEAD_SHA,
            reviewer="claude-opus-5-5",
            verdict="APPROVE",
            created_at="2026-12-08T10:00:00Z",
        )
        later_rc = {
            "author": "iiiivaska",
            "submittedAt": "2026-12-08T10:45:00Z",
            "body": f"<!-- ai-review:antigravity head={HEAD_SHA} reviewer=claude-opus-5-5 verdict=REQUEST_CHANGES -->",
        }
        res_block = GATE.evaluate_pr_snapshot(_base_snapshot([], comments=[later_rc, earlier_approve]))
        self.assertFalse(res_block["allowed"])
        self.assertEqual(res_block["state"], "failure")

        # Late stale-SHA review does not shadow a valid review pinned to HEAD_SHA,
        # and an untimestamped entry does not wipe out timestamp sorting.
        untimestamped_old = _antigravity_comment(OLD_SHA, verdict="REQUEST_CHANGES")
        late_stale = _antigravity_comment(OLD_SHA, verdict="REQUEST_CHANGES", created_at="2026-12-08T11:00:00Z")
        res_head = GATE.evaluate_pr_snapshot(
            _base_snapshot([], comments=[earlier_approve, late_stale, untimestamped_old])
        )
        self.assertTrue(res_head["allowed"], f"Review pinned to HEAD_SHA must not be shadowed by stale SHA: {res_head}")


if __name__ == "__main__":
    unittest.main()
