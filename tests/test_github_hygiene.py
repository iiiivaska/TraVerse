from __future__ import annotations

import importlib.util
import json
import sys
import unittest
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPT_PATH = REPO_ROOT / "scripts" / "check-github-hygiene.py"


def _load_hygiene_module():
    spec = importlib.util.spec_from_file_location("check_github_hygiene_mod", SCRIPT_PATH)
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    sys.modules["check_github_hygiene_mod"] = mod
    spec.loader.exec_module(mod)
    return mod


HYGIENE = _load_hygiene_module()


def _issue(
    number: int,
    *,
    state: str = "open",
    milestone: int | None = 1,
    labels: list[str] | None = None,
    is_pr: bool = False,
) -> dict[str, Any]:
    item: dict[str, Any] = {
        "number": number,
        "title": f"Issue #{number}",
        "state": state,
        "milestone": {"number": milestone} if milestone is not None else None,
        "labels": [{"name": name} for name in (labels or [])],
    }
    if is_pr:
        item["pull_request"] = {"url": f"https://api.github.com/repos/x/y/pulls/{number}"}
    return item


def _milestone(
    number: int,
    *,
    title: str | None = None,
    state: str = "open",
    open_issues: int = 1,
    closed_issues: int = 0,
) -> dict[str, Any]:
    return {
        "number": number,
        "title": title or f"Milestone {number}",
        "state": state,
        "open_issues": open_issues,
        "closed_issues": closed_issues,
    }


class TestGitHubHygiene(unittest.TestCase):
    def test_clean_state_passes(self) -> None:
        milestones = [
            _milestone(1, title="Stage 1", state="closed", open_issues=0, closed_issues=4),
            _milestone(2, title="v0.1.0", state="open", open_issues=2, closed_issues=1),
        ]
        issues = [
            _issue(1, state="closed", milestone=1),
            _issue(10, state="open", milestone=2, labels=["wayfinder:map"]),
            _issue(11, state="open", milestone=2, labels=["wayfinder:task"]),
            _issue(12, state="closed", milestone=2, labels=["wayfinder:task"]),
        ]
        report = HYGIENE.audit_github_hygiene(issues, milestones, {10: {11, 12}})
        self.assertTrue(report["ok"])
        self.assertEqual(report["orphan_issues"], [])
        self.assertEqual(report["forgotten_open_milestones"], [])
        self.assertEqual(report["unlinked_sub_issues"], [])
        self.assertEqual(report["summary"]["total_issues"], 4)
        self.assertEqual(report["summary"]["open_milestones"], 1)

    def test_detects_orphan_issues_open_and_closed(self) -> None:
        milestones = [_milestone(1, state="open", open_issues=1, closed_issues=0)]
        issues = [
            _issue(5, state="open", milestone=1),
            _issue(2, state="closed", milestone=None),
            _issue(7, state="open", milestone=None),
        ]
        report = HYGIENE.audit_github_hygiene(issues, milestones, {})
        self.assertFalse(report["ok"])
        self.assertEqual([x["number"] for x in report["orphan_issues"]], [2, 7])
        self.assertEqual(report["summary"]["orphan_issues"], 2)

    def test_detects_forgotten_completed_milestone(self) -> None:
        milestones = [
            _milestone(1, title="Stage 1", state="open", open_issues=0, closed_issues=9),
            _milestone(2, title="Stage 2", state="closed", open_issues=0, closed_issues=5),
        ]
        issues = [_issue(1, state="closed", milestone=1)]
        report = HYGIENE.audit_github_hygiene(issues, milestones, {})
        self.assertFalse(report["ok"])
        self.assertEqual([x["number"] for x in report["forgotten_open_milestones"]], [1])

    def test_empty_future_milestone_is_allowed(self) -> None:
        milestones = [
            _milestone(3, title="v0.1.0", state="open", open_issues=1, closed_issues=0),
            _milestone(4, title="v1.0.0", state="open", open_issues=0, closed_issues=0),
        ]
        issues = [_issue(42, state="open", milestone=3, labels=["wayfinder:map"])]
        report = HYGIENE.audit_github_hygiene(issues, milestones, {42: set()})
        self.assertTrue(report["ok"])
        self.assertEqual(report["forgotten_open_milestones"], [])
        self.assertEqual(report["unlinked_sub_issues"], [])

    def test_detects_unlinked_sub_issue_in_active_milestone(self) -> None:
        milestones = [_milestone(3, title="v0.1.0", state="open", open_issues=3, closed_issues=0)]
        issues = [
            _issue(42, state="open", milestone=3, labels=["wayfinder:map"]),
            _issue(50, state="open", milestone=3, labels=["wayfinder:task"]),
            _issue(51, state="open", milestone=3, labels=["wayfinder:task"]),
        ]
        report = HYGIENE.audit_github_hygiene(issues, milestones, {42: {50}})
        self.assertFalse(report["ok"])
        self.assertEqual([x["number"] for x in report["unlinked_sub_issues"]], [51])
        self.assertEqual(report["unlinked_sub_issues"][0]["map_numbers"], [42])

    def test_multiple_maps_in_single_milestone(self) -> None:
        milestones = [_milestone(3, title="v0.1.0", state="open", open_issues=4, closed_issues=0)]
        issues = [
            _issue(40, state="open", milestone=3, labels=["wayfinder:map"]),
            _issue(41, state="open", milestone=3, labels=["wayfinder:map"]),
            _issue(50, state="open", milestone=3),
            _issue(51, state="open", milestone=3),
            _issue(52, state="open", milestone=3),
        ]
        report = HYGIENE.audit_github_hygiene(issues, milestones, {40: {50}, 41: {51}})
        self.assertFalse(report["ok"])
        self.assertEqual([x["number"] for x in report["unlinked_sub_issues"]], [52])
        self.assertEqual(report["unlinked_sub_issues"][0]["map_numbers"], [40, 41])

        report_ok = HYGIENE.audit_github_hygiene(issues, milestones, {40: {50}, 41: {51, 52}})
        self.assertTrue(report_ok["ok"])

    def test_pull_requests_are_filtered_out(self) -> None:
        milestones = [_milestone(3, title="v0.1.0", state="open", open_issues=1, closed_issues=0)]
        issues = [
            _issue(42, state="open", milestone=3, labels=["wayfinder:map"]),
            _issue(99, state="open", milestone=None, is_pr=True),
            _issue(100, state="open", milestone=3, is_pr=True),
        ]
        report = HYGIENE.audit_github_hygiene(issues, milestones, {42: set()})
        self.assertTrue(report["ok"])
        self.assertEqual(report["summary"]["total_issues"], 1)
        self.assertEqual(report["orphan_issues"], [])
        self.assertEqual(report["unlinked_sub_issues"], [])

    def test_parse_paginated_json_array_concatenated_pages(self) -> None:
        page1 = json.dumps([{"number": i} for i in range(1, 31)])
        page2 = json.dumps([{"number": i} for i in range(31, 61)])
        page3 = json.dumps([{"number": 61}])
        parsed = HYGIENE.parse_paginated_json_array(f"{page1}\n{page2}{page3}")
        self.assertEqual(len(parsed), 61)
        self.assertEqual(parsed[0]["number"], 1)
        self.assertEqual(parsed[-1]["number"], 61)


if __name__ == "__main__":
    unittest.main()
