#!/usr/bin/env python3
"""Audit GitHub Issues, Milestones, and native sub-issue links in TraVerse."""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from typing import Any, Iterable

MAP_LABEL = "wayfinder:map"


def parse_paginated_json_array(raw: str) -> list[dict[str, Any]]:
    """Decode single or concatenated JSON arrays emitted by `gh api --paginate`."""
    # INVARIANT: `gh api --paginate` concatenates page arrays (`[...][...]`) without a wrapper.
    decoder = json.JSONDecoder()
    items: list[dict[str, Any]] = []
    idx = 0
    length = len(raw)

    while idx < length:
        while idx < length and raw[idx].isspace():
            idx += 1
        if idx >= length:
            break
        obj, end = decoder.raw_decode(raw, idx)
        if isinstance(obj, list):
            for elem in obj:
                if isinstance(elem, list):
                    items.extend(x for x in elem if isinstance(x, dict))
                elif isinstance(elem, dict):
                    items.append(elem)
        elif isinstance(obj, dict):
            items.append(obj)
        idx = end

    return items


def _label_names(issue: dict[str, Any]) -> set[str]:
    names: set[str] = set()
    for raw in issue.get("labels") or []:
        if isinstance(raw, str):
            names.add(raw)
        elif isinstance(raw, dict) and isinstance(raw.get("name"), str):
            names.add(raw["name"])
    return names


def audit_github_hygiene(
    issues: Iterable[dict[str, Any]],
    milestones: Iterable[dict[str, Any]],
    sub_issues_by_map: dict[int, set[int]] | None = None,
) -> dict[str, Any]:
    real_issues = [it for it in issues if "pull_request" not in it]
    milestone_list = list(milestones)
    sub_map = sub_issues_by_map or {}

    orphan_issues = sorted(
        (
            {
                "number": int(it["number"]),
                "title": str(it.get("title") or ""),
                "state": str(it.get("state") or ""),
            }
            for it in real_issues
            if not it.get("milestone")
        ),
        key=lambda x: x["number"],
    )

    open_milestones = [m for m in milestone_list if m.get("state") == "open"]

    forgotten_open_milestones = sorted(
        (
            {
                "number": int(m["number"]),
                "title": str(m.get("title") or ""),
                "open_issues": int(m.get("open_issues") or 0),
                "closed_issues": int(m.get("closed_issues") or 0),
            }
            for m in open_milestones
            if int(m.get("open_issues") or 0) == 0 and int(m.get("closed_issues") or 0) > 0
        ),
        key=lambda x: x["number"],
    )

    issues_by_milestone: dict[int, list[dict[str, Any]]] = {}
    for it in real_issues:
        ms = it.get("milestone")
        if isinstance(ms, dict) and ms.get("number") is not None:
            issues_by_milestone.setdefault(int(ms["number"]), []).append(it)

    unlinked_sub_issues: list[dict[str, Any]] = []
    for m in open_milestones:
        m_num = int(m["number"])
        m_title = str(m.get("title") or "")
        m_issues = issues_by_milestone.get(m_num, [])
        map_numbers = sorted(
            int(it["number"]) for it in m_issues if MAP_LABEL in _label_names(it)
        )
        if not map_numbers:
            continue

        linked_numbers: set[int] = set()
        for map_num in map_numbers:
            linked_numbers.update(int(n) for n in sub_map.get(map_num, set()))

        map_set = set(map_numbers)
        for it in m_issues:
            num = int(it["number"])
            if num in map_set or num in linked_numbers:
                continue
            unlinked_sub_issues.append(
                {
                    "number": num,
                    "title": str(it.get("title") or ""),
                    "state": str(it.get("state") or ""),
                    "milestone_number": m_num,
                    "milestone_title": m_title,
                    "map_numbers": map_numbers,
                }
            )

    unlinked_sub_issues.sort(key=lambda x: (x["milestone_number"], x["number"]))

    ok = not (orphan_issues or forgotten_open_milestones or unlinked_sub_issues)
    return {
        "ok": ok,
        "summary": {
            "total_issues": len(real_issues),
            "open_milestones": len(open_milestones),
            "orphan_issues": len(orphan_issues),
            "forgotten_open_milestones": len(forgotten_open_milestones),
            "unlinked_sub_issues": len(unlinked_sub_issues),
        },
        "orphan_issues": orphan_issues,
        "forgotten_open_milestones": forgotten_open_milestones,
        "unlinked_sub_issues": unlinked_sub_issues,
    }


def _run_gh(args: list[str]) -> str:
    proc = subprocess.run(
        ["gh", *args],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        err = (proc.stderr or proc.stdout).strip()
        raise RuntimeError(f"gh {' '.join(args)} failed (exit {proc.returncode}): {err}")
    return proc.stdout


def detect_repo() -> str:
    out = _run_gh(["repo", "view", "--json", "nameWithOwner", "-q", ".nameWithOwner"]).strip()
    if not out or "/" not in out:
        raise RuntimeError(f"Could not detect GitHub repository via `gh repo view`: {out!r}")
    return out


def fetch_github_state(
    repo: str,
) -> tuple[list[dict[str, Any]], list[dict[str, Any]], dict[int, set[int]]]:
    issues = parse_paginated_json_array(
        _run_gh(["api", "--paginate", f"repos/{repo}/issues?state=all&per_page=100"])
    )
    milestones = parse_paginated_json_array(
        _run_gh(["api", "--paginate", f"repos/{repo}/milestones?state=all&per_page=100"])
    )

    open_ms_numbers = {int(m["number"]) for m in milestones if m.get("state") == "open"}
    sub_issues_by_map: dict[int, set[int]] = {}
    for it in issues:
        if "pull_request" in it:
            continue
        ms = it.get("milestone")
        if not isinstance(ms, dict) or int(ms.get("number", -1)) not in open_ms_numbers:
            continue
        if MAP_LABEL not in _label_names(it):
            continue
        map_num = int(it["number"])
        sub_items = parse_paginated_json_array(
            _run_gh(["api", "--paginate", f"repos/{repo}/issues/{map_num}/sub_issues?per_page=100"])
        )
        sub_issues_by_map[map_num] = {
            int(s["number"]) for s in sub_items if s.get("number") is not None
        }

    return issues, milestones, sub_issues_by_map


def format_human_report(report: dict[str, Any], repo: str) -> str:
    s = report["summary"]
    status = "PASS" if report["ok"] else "FAIL"
    lines = [
        f"GitHub Hygiene Audit ({repo}): {status}",
        (
            f"  issues={s['total_issues']} open_milestones={s['open_milestones']} "
            f"orphans={s['orphan_issues']} forgotten_milestones={s['forgotten_open_milestones']} "
            f"unlinked_sub_issues={s['unlinked_sub_issues']}"
        ),
    ]
    if report["orphan_issues"]:
        lines.append("Orphan issues (missing milestone):")
        for item in report["orphan_issues"]:
            lines.append(f"  - #{item['number']} [{item['state']}]: {item['title']}")
    if report["forgotten_open_milestones"]:
        lines.append("Forgotten open milestones (open_issues=0, closed_issues>0):")
        for item in report["forgotten_open_milestones"]:
            lines.append(
                f"  - Milestone #{item['number']} '{item['title']}' "
                f"(open={item['open_issues']}, closed={item['closed_issues']})"
            )
    if report["unlinked_sub_issues"]:
        lines.append("Unlinked sub-issues in open milestones with wayfinder:map:")
        for item in report["unlinked_sub_issues"]:
            maps = ", ".join(f"#{n}" for n in item["map_numbers"])
            lines.append(
                f"  - #{item['number']} [{item['state']}] in Milestone #{item['milestone_number']} "
                f"'{item['milestone_title']}' (maps: {maps}): {item['title']}"
            )
    return "\n".join(lines)


def run_self_test() -> int:
    # 1. Paginated concatenated arrays decode cleanly (>30 issues across pages)
    raw = json.dumps([{"number": i} for i in range(1, 31)]) + json.dumps(
        [{"number": i} for i in range(31, 45)]
    )
    parsed = parse_paginated_json_array(raw)
    assert len(parsed) == 44 and parsed[0]["number"] == 1 and parsed[-1]["number"] == 44

    # 2. Clean state + empty future milestone (0/0) + PR ignored
    clean_ms = [
        {"number": 1, "title": "Stage 1", "state": "closed", "open_issues": 0, "closed_issues": 5},
        {"number": 2, "title": "v0.1.0", "state": "open", "open_issues": 2, "closed_issues": 1},
        {"number": 3, "title": "v1.0.0", "state": "open", "open_issues": 0, "closed_issues": 0},
    ]
    clean_issues = [
        {"number": 10, "title": "Map", "state": "open", "milestone": {"number": 2}, "labels": [{"name": MAP_LABEL}]},
        {"number": 11, "title": "Task", "state": "open", "milestone": {"number": 2}, "labels": []},
        {"number": 12, "title": "PR without milestone", "state": "open", "milestone": None, "pull_request": {}},
    ]
    r_clean = audit_github_hygiene(clean_issues, clean_ms, {10: {11}})
    assert r_clean["ok"] is True, r_clean

    # 3. Detects orphan, forgotten completed milestone, and unlinked sub-issue
    bad_ms = [
        {"number": 1, "title": "Done", "state": "open", "open_issues": 0, "closed_issues": 3},
        {"number": 2, "title": "Active", "state": "open", "open_issues": 2, "closed_issues": 0},
    ]
    bad_issues = [
        {"number": 1, "title": "Orphan", "state": "closed", "milestone": None, "labels": []},
        {"number": 20, "title": "Map", "state": "open", "milestone": {"number": 2}, "labels": [{"name": MAP_LABEL}]},
        {"number": 21, "title": "Unlinked", "state": "open", "milestone": {"number": 2}, "labels": []},
    ]
    r_bad = audit_github_hygiene(bad_issues, bad_ms, {20: set()})
    assert r_bad["ok"] is False
    assert [x["number"] for x in r_bad["orphan_issues"]] == [1]
    assert [x["number"] for x in r_bad["forgotten_open_milestones"]] == [1]
    assert [x["number"] for x in r_bad["unlinked_sub_issues"]] == [21]

    print("check-github-hygiene self-test: PASS (3 core scenarios)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Audit GitHub Issues, Milestones, and native sub-issue links."
    )
    parser.add_argument("--repo", help="GitHub repo in owner/name format (default: current repo)")
    parser.add_argument("--strict", action="store_true", help="Exit 1 if any hygiene finding exists")
    parser.add_argument("--json", action="store_true", dest="as_json", help="Emit JSON report")
    parser.add_argument("--self-test", action="store_true", help="Run offline pure-logic self-test")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    try:
        repo = args.repo or detect_repo()
        issues, milestones, sub_issues_by_map = fetch_github_state(repo)
    except Exception as exc:
        print(f"check-github-hygiene error: {exc}", file=sys.stderr)
        return 2

    report = audit_github_hygiene(issues, milestones, sub_issues_by_map)
    report["repo"] = repo

    if args.as_json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(format_human_report(report, repo))

    if args.strict and not report["ok"]:
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
