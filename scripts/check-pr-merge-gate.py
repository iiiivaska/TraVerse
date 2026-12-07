#!/usr/bin/env python3
"""Enforce Code Review + CI merge gate for TraVerse Pull Requests.

Evaluates whether a Pull Request is eligible to merge:
  1. PR is OPEN, non-draft, and not merge-conflicting.
  2. All CI checks/statuses on headRefOid (excluding 'Codex Code Review Gate') passed.
  3. OpenAI Codex GitHub App (`chatgpt-codex-connector[bot]`) completed review on
     the exact latest `headRefOid` with zero unresolved findings (`codex-review-state:v1`).
  4. Zero unresolved GitHub PR review threads (`reviewThreads` with `isResolved == false`).
  5. No unresolved local `codex-pr-review.sh` (`gpt-6.2-sol`) P0/P1 block on the latest SHA.

Modes:
  check-pr-merge-gate.py <PR_NUM>               Check once (exit 0=allowed, 1=blocked, 2=error)
  check-pr-merge-gate.py <PR_NUM> --wait        Poll until green or hard failure/timeout
  check-pr-merge-gate.py <PR_NUM> --github-status  Emit JSON for GitHub Commit Status API
  check-pr-merge-gate.py --self-test            Run built-in unit tests
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import time
from datetime import datetime, timezone
from typing import Any

GATE_STATUS_CONTEXT = "Codex Code Review Gate"
GATE_WORKFLOW_JOB_NAME = "Update Codex Code Review Gate Status"
CODEX_BOT_LOGINS = {"chatgpt-codex-connector", "chatgpt-codex-connector[bot]"}
CODEX_STATE_RE = re.compile(r"<!--\s*codex-review-state:v1\s+(\{.*?\})\s*-->", re.DOTALL)
LOCAL_CODEX_RE = re.compile(r"<!--\s*ai-review:codex-local\s+head=([0-9a-fA-F]+)\s*-->")


def parse_codex_state(comment_body: str) -> dict[str, Any] | None:
    m = CODEX_STATE_RE.search(comment_body or "")
    if not m:
        return None
    try:
        data = json.loads(m.group(1))
        return data if isinstance(data, dict) else None
    except json.JSONDecodeError:
        return None


def _parse_iso_ts(raw: Any) -> float | None:
    if not raw or not isinstance(raw, str):
        return None
    text = raw.strip()
    if not text:
        return None
    try:
        if text.endswith("Z"):
            text = text[:-1] + "+00:00"
        dt = datetime.fromisoformat(text)
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=timezone.utc)
        return dt.timestamp()
    except ValueError:
        return None


def _extract_workflow_name(chk: dict[str, Any]) -> str:
    direct = chk.get("workflowName") or chk.get("workflow")
    if isinstance(direct, str) and direct.strip():
        return direct.strip()
    suite = chk.get("checkSuite")
    if isinstance(suite, dict):
        wf_run = suite.get("workflowRun")
        if isinstance(wf_run, dict):
            wf = wf_run.get("workflow")
            if isinstance(wf, dict):
                name = wf.get("name")
                if isinstance(name, str) and name.strip():
                    return name.strip()
    return ""


def _is_ignored_self_check(name: str, workflow: str, is_status_context: bool) -> bool:
    if name == GATE_STATUS_CONTEXT:
        return True
    if not is_status_context and name == GATE_WORKFLOW_JOB_NAME:
        return workflow in ("", GATE_STATUS_CONTEXT)
    return False


def _deduplicate_checks(checks: list[dict[str, Any]]) -> list[dict[str, Any]]:
    freshest: dict[tuple[str, str, str], tuple[tuple[Any, ...], dict[str, Any]]] = {}
    for idx, chk in enumerate(checks):
        name = str(chk.get("name") or chk.get("context") or "unknown-check")
        commit_state = str(chk.get("state") or "").upper()
        is_status_context = bool(commit_state)
        workflow = "" if is_status_context else _extract_workflow_name(chk)
        if _is_ignored_self_check(name, workflow, is_status_context):
            continue
        if is_status_context:
            key = ("StatusContext", "", name)
            created_ts = _parse_iso_ts(chk.get("createdAt"))
            rank: tuple[Any, ...] = (created_ts if created_ts is not None else -1.0, idx)
        else:
            key = ("CheckRun", workflow, name)
            status = str(chk.get("status") or "").upper()
            started_ts = _parse_iso_ts(chk.get("startedAt"))
            completed_ts = _parse_iso_ts(chk.get("completedAt"))
            is_incomplete = bool(status) and status != "COMPLETED"
            # INVARIANT: An unstarted active CheckRun (e.g. QUEUED with null startedAt) must not be shadowed by an older COMPLETED run.
            unstarted_active = 1 if (is_incomplete and started_ts is None) else 0
            primary_ts = started_ts if started_ts is not None else (completed_ts if completed_ts is not None else -1.0)
            secondary_ts = float("inf") if is_incomplete else (completed_ts if completed_ts is not None else -1.0)
            rank = (unstarted_active, primary_ts, secondary_ts, idx)

        prev = freshest.get(key)
        if prev is None or rank >= prev[0]:
            freshest[key] = (rank, chk)

    return [entry[1] for entry in freshest.values()]


def evaluate_pr_snapshot(snapshot: dict[str, Any], *, review_only: bool = False) -> dict[str, Any]:
    """Pure evaluation logic returning {allowed, state, reasons, head_sha}."""
    head_sha = str(snapshot.get("head_sha") or "")
    short_sha = head_sha[:7] if head_sha else "unknown"
    pr_state = str(snapshot.get("pr_state") or "OPEN").upper()
    is_draft = bool(snapshot.get("is_draft", False))
    mergeable = str(snapshot.get("mergeable") or "UNKNOWN").upper()
    checks = snapshot.get("checks") or []
    comments = snapshot.get("issue_comments") or []
    threads = snapshot.get("review_threads") or []

    failures: list[str] = []
    pendings: list[str] = []

    if pr_state != "OPEN":
        failures.append(f"PR state is {pr_state}, not OPEN.")
    if is_draft:
        pendings.append("PR is still a Draft (mark Ready for Review and wait for checks + Codex review).")
    if not review_only and mergeable == "CONFLICTING":
        failures.append("PR has merge conflicts with base branch.")

    # 1. Evaluate CI checks & commit statuses (excluding our own Codex Review Gate status & job)
    if not review_only:
        for chk in _deduplicate_checks(checks):
            name = str(chk.get("name") or chk.get("context") or "unknown-check")
            status = str(chk.get("status") or "").upper()
            conclusion = str(chk.get("conclusion") or "").upper()
            commit_state = str(chk.get("state") or "").upper()

            if commit_state:  # StatusContext
                if commit_state in ("PENDING", "EXPECTED"):
                    pendings.append(f"CI status '{name}' is still {commit_state.lower()}.")
                elif commit_state not in ("SUCCESS",):
                    failures.append(f"CI status '{name}' failed ({commit_state.lower()}).")
            else:  # CheckRun
                if status and status != "COMPLETED":
                    pendings.append(f"CI check '{name}' is still {status.lower()}.")
                elif conclusion and conclusion not in ("SUCCESS", "NEUTRAL", "SKIPPED"):
                    failures.append(f"CI check '{name}' failed ({conclusion.lower()}).")

    # 2. Evaluate OpenAI Codex GitHub App state comment
    codex_state: dict[str, Any] | None = None
    for c in reversed(comments):
        author = str(c.get("author") or "").lower()
        body = str(c.get("body") or "")
        if author in CODEX_BOT_LOGINS or "codex-review-state:v1" in body:
            parsed = parse_codex_state(body)
            if parsed is not None:
                codex_state = parsed
                break

    if codex_state is None:
        pendings.append(
            f"Waiting for OpenAI Codex Code Review on commit {short_sha} (no codex-review-state comment yet; comment '@codex review' if needed)."
        )
    else:
        cr = codex_state.get("code_review") or {}
        cr_status = str(cr.get("status") or "").lower()
        cr_sha = str(cr.get("commit_sha") or "")
        cr_unresolved = cr.get("has_unresolved_findings")

        if not cr_status or cr_status in ("queued", "pending", "running", "in_progress"):
            pendings.append(f"OpenAI Codex Code Review is still '{cr_status or 'pending'}' on commit {short_sha}.")
        elif cr_sha and head_sha and not (head_sha.startswith(cr_sha) or cr_sha.startswith(head_sha)):
            pendings.append(
                f"OpenAI Codex reviewed older commit {cr_sha[:7]}, not latest {short_sha} (waiting for re-review or comment '@codex review')."
            )
        elif cr_status != "completed":
            failures.append(f"OpenAI Codex Code Review ended with status '{cr_status}'.")
        elif cr_unresolved is True:
            failures.append("OpenAI Codex Code Review reported unresolved findings (fix P0/P1 or resolve threads).")

        # If a Codex security review was also triggered on this PR, enforce it too
        sr = codex_state.get("security_review") or {}
        sr_status = sr.get("status")
        if sr_status:
            sr_status_l = str(sr_status).lower()
            if sr_status_l in ("queued", "pending", "running", "in_progress"):
                pendings.append(f"OpenAI Codex Security Review is still '{sr_status_l}'.")
            elif sr_status_l != "completed":
                failures.append(f"OpenAI Codex Security Review ended with status '{sr_status_l}'.")
            elif sr.get("has_unresolved_findings") is True:
                failures.append("OpenAI Codex Security Review reported unresolved security findings.")

    # 3. Evaluate unresolved GitHub PR review threads (Codex inline comments OR human review threads)
    unresolved_threads = [t for t in threads if not t.get("isResolved", False) and not t.get("isOutdated", False)]
    if unresolved_threads:
        sample = ", ".join(
            f"{t.get('path') or 'PR'}:{t.get('line') or '?'}" for t in unresolved_threads[:3]
        )
        failures.append(
            f"{len(unresolved_threads)} unresolved PR review thread(s) remain ({sample}). Fix/reply and resolve before merging."
        )

    # 4. Evaluate latest local gpt-6.2-sol review comment if present for current head_sha
    for c in reversed(comments):
        body = str(c.get("body") or "")
        m = LOCAL_CODEX_RE.search(body)
        if not m:
            continue
        rev_sha = m.group(1)
        if head_sha and (head_sha.startswith(rev_sha) or rev_sha.startswith(head_sha)):
            if "Нужны правки по P0/P1" in body:
                failures.append(
                    f"Local Codex (gpt-6.2-sol) review on {short_sha} flagged blocking P0/P1 issues — fix and re-run review."
                )
        break

    if failures:
        return {
            "allowed": False,
            "state": "failure",
            "reasons": failures + pendings,
            "description": failures[0][:140],
            "head_sha": head_sha,
        }
    if pendings:
        return {
            "allowed": False,
            "state": "pending",
            "reasons": pendings,
            "description": pendings[0][:140],
            "head_sha": head_sha,
        }
    return {
        "allowed": True,
        "state": "success",
        "reasons": [],
        "description": f"Codex Code Review & CI passed on {short_sha} (0 unresolved findings).",
        "head_sha": head_sha,
    }


def fetch_pr_snapshot(pr_num: int, repo: str | None = None) -> dict[str, Any]:
    if not repo:
        res = subprocess.run(
            ["gh", "repo", "view", "--json", "nameWithOwner", "-q", ".nameWithOwner"],
            capture_output=True,
            text=True,
            check=False,
        )
        if res.returncode != 0 or not res.stdout.strip():
            raise RuntimeError(res.stderr.strip() or "Unable to resolve GitHub repository via gh CLI.")
        repo = res.stdout.strip()

    owner, name = repo.split("/", 1)
    query = """
    query($owner: String!, $name: String!, $number: Int!) {
      repository(owner: $owner, name: $name) {
        pullRequest(number: $number) {
          state
          isDraft
          mergeable
          headRefOid
          commits(last: 1) {
            nodes {
              commit {
                statusCheckRollup {
                  contexts(first: 100) {
                    nodes {
                      __typename
                      ... on CheckRun {
                        name
                        status
                        conclusion
                        startedAt
                        completedAt
                        checkSuite {
                          workflowRun {
                            workflow {
                              name
                            }
                          }
                        }
                      }
                      ... on StatusContext { context state createdAt }
                    }
                  }
                }
              }
            }
          }
          comments(last: 50) {
            nodes {
              author { login }
              body
            }
          }
          reviewThreads(first: 100) {
            nodes {
              isResolved
              isOutdated
              path
              line
            }
          }
        }
      }
    }
    """
    res = subprocess.run(
        [
            "gh",
            "api",
            "graphql",
            "-f",
            f"query={query}",
            "-F",
            f"owner={owner}",
            "-F",
            f"name={name}",
            "-F",
            f"number={pr_num}",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    if res.returncode != 0:
        raise RuntimeError(res.stderr.strip() or f"gh api graphql failed for PR #{pr_num}")

    payload = json.loads(res.stdout)
    pr = (((payload.get("data") or {}).get("repository") or {}).get("pullRequest"))
    if not pr:
        raise RuntimeError(f"Pull Request #{pr_num} not found in {repo}.")

    commits = (pr.get("commits") or {}).get("nodes") or []
    rollup = ((commits[0].get("commit") or {}).get("statusCheckRollup") if commits else None) or {}
    checks = ((rollup.get("contexts") or {}).get("nodes")) or []

    comments = [
        {"author": (c.get("author") or {}).get("login") or "", "body": c.get("body") or ""}
        for c in ((pr.get("comments") or {}).get("nodes") or [])
    ]
    threads = (pr.get("reviewThreads") or {}).get("nodes") or []

    return {
        "head_sha": pr.get("headRefOid") or "",
        "pr_state": pr.get("state") or "OPEN",
        "is_draft": bool(pr.get("isDraft", False)),
        "mergeable": pr.get("mergeable") or "UNKNOWN",
        "checks": checks,
        "issue_comments": comments,
        "review_threads": threads,
    }


def run_self_test() -> int:
    sha = "a789a5ad5702c0c74644ce3f1315bf34dc16c6e4"
    old_sha = "1111111111111111111111111111111111111111"

    def codex_comment(status: str, commit_sha: str, unresolved: Any) -> dict[str, str]:
        state = {
            "code_review": {
                "commit_sha": commit_sha,
                "has_any_findings": unresolved,
                "has_unresolved_findings": unresolved,
                "status": status,
            },
            "security_review": {"commit_sha": None, "has_any_findings": None, "has_unresolved_findings": None, "status": None},
        }
        return {"author": "chatgpt-codex-connector", "body": f"<!-- codex-review-state:v1 {json.dumps(state)} -->"}

    base = {
        "head_sha": sha,
        "pr_state": "OPEN",
        "is_draft": False,
        "mergeable": "MERGEABLE",
        "checks": [
            {"name": "Secret & Forbidden File Scan", "status": "COMPLETED", "conclusion": "SUCCESS"},
            {"context": GATE_STATUS_CONTEXT, "state": "PENDING"},  # ignored to avoid circularity
        ],
        "issue_comments": [codex_comment("completed", sha, False)],
        "review_threads": [],
    }

    # 1. Clean pass
    r = evaluate_pr_snapshot(base)
    assert r["allowed"] is True and r["state"] == "success", f"Expected clean pass, got {r}"

    # 2. Codex still running -> pending / blocked
    s2 = {**base, "issue_comments": [codex_comment("running", sha, None)]}
    r2 = evaluate_pr_snapshot(s2)
    assert r2["allowed"] is False and r2["state"] == "pending", f"Expected pending while running, got {r2}"

    # 3. Codex reviewed stale older commit -> pending / blocked
    s3 = {**base, "issue_comments": [codex_comment("completed", old_sha, False)]}
    r3 = evaluate_pr_snapshot(s3)
    assert r3["allowed"] is False and r3["state"] == "pending", f"Expected pending on stale sha, got {r3}"

    # 4. Codex found unresolved issues -> failure / blocked
    s4 = {**base, "issue_comments": [codex_comment("completed", sha, True)]}
    r4 = evaluate_pr_snapshot(s4)
    assert r4["allowed"] is False and r4["state"] == "failure", f"Expected failure on findings, got {r4}"

    # 5. Unresolved inline thread -> failure / blocked
    s5 = {**base, "review_threads": [{"isResolved": False, "isOutdated": False, "path": "src/a.ts", "line": 42}]}
    r5 = evaluate_pr_snapshot(s5)
    assert r5["allowed"] is False and r5["state"] == "failure", f"Expected failure on unresolved thread, got {r5}"

    # 6. Resolved inline thread -> pass
    s6 = {**base, "review_threads": [{"isResolved": True, "isOutdated": False, "path": "src/a.ts", "line": 42}]}
    r6 = evaluate_pr_snapshot(s6)
    assert r6["allowed"] is True and r6["state"] == "success", f"Expected pass on resolved thread, got {r6}"

    # 7. Failing CI check -> failure / blocked
    s7 = {**base, "checks": [{"name": "PR Hygiene", "status": "COMPLETED", "conclusion": "FAILURE"}]}
    r7 = evaluate_pr_snapshot(s7)
    assert r7["allowed"] is False and r7["state"] == "failure", f"Expected failure on red CI, got {r7}"

    # 8. Draft PR -> pending / blocked
    s8 = {**base, "is_draft": True}
    r8 = evaluate_pr_snapshot(s8)
    assert r8["allowed"] is False and r8["state"] == "pending", f"Expected pending on draft PR, got {r8}"

    # 9. Local gpt-6.2-sol P0/P1 block on current SHA -> failure / blocked
    local_fail = {
        "author": "iiiivaska",
        "body": f"<!-- ai-review:codex-local head={sha[:7]} -->\nИтого: P0: 0, P1: 1, P2: 0 — Нужны правки по P0/P1.",
    }
    s9 = {**base, "issue_comments": [codex_comment("completed", sha, False), local_fail]}
    r9 = evaluate_pr_snapshot(s9)
    assert r9["allowed"] is False and r9["state"] == "failure", f"Expected failure on local P0/P1, got {r9}"

    # 10. review_only ignores pending CI checks and passes when Codex review is clean
    s10 = {**base, "checks": [{"name": "Security & Secret Scan", "status": "IN_PROGRESS", "conclusion": ""}]}
    r10_full = evaluate_pr_snapshot(s10, review_only=False)
    r10_rev = evaluate_pr_snapshot(s10, review_only=True)
    assert r10_full["allowed"] is False and r10_rev["allowed"] is True, f"review_only mismatch: {r10_full} vs {r10_rev}"

    # 11. Cancelled service job 'Update Codex Code Review Gate Status' is ignored
    s11 = {
        **base,
        "checks": [
            {"name": "Secret & Forbidden File Scan", "status": "COMPLETED", "conclusion": "SUCCESS"},
            {"name": GATE_WORKFLOW_JOB_NAME, "status": "COMPLETED", "conclusion": "CANCELLED"},
            {"context": GATE_STATUS_CONTEXT, "state": "SUCCESS"},
        ],
    }
    r11 = evaluate_pr_snapshot(s11)
    assert r11["allowed"] is True and r11["state"] == "success", f"Expected gate job ignore, got {r11}"

    # 12. Rerun product CI check CANCELLED -> SUCCESS passes via freshest-run dedup
    s12 = {
        **base,
        "checks": [
            {
                "name": "Gate 4 E2E",
                "status": "COMPLETED",
                "conclusion": "CANCELLED",
                "startedAt": "2026-12-07T10:00:00Z",
                "completedAt": "2026-12-07T10:00:20Z",
                "workflowName": "Integration E2E",
            },
            {
                "name": "Gate 4 E2E",
                "status": "COMPLETED",
                "conclusion": "SUCCESS",
                "startedAt": "2026-12-07T10:02:00Z",
                "completedAt": "2026-12-07T10:04:00Z",
                "workflowName": "Integration E2E",
            },
        ],
    }
    r12 = evaluate_pr_snapshot(s12)
    assert r12["allowed"] is True and r12["state"] == "success", f"Expected rerun SUCCESS pass, got {r12}"

    # 13. Regression SUCCESS -> FAILURE and SUCCESS -> IN_PROGRESS stay strictly BLOCKED
    s13_fail = {
        **base,
        "checks": [
            {
                "name": "Gate 4 E2E",
                "status": "COMPLETED",
                "conclusion": "SUCCESS",
                "startedAt": "2026-12-07T10:00:00Z",
                "completedAt": "2026-12-07T10:01:00Z",
            },
            {
                "name": "Gate 4 E2E",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-07T10:02:00Z",
                "completedAt": "2026-12-07T10:03:00Z",
            },
        ],
    }
    r13_fail = evaluate_pr_snapshot(s13_fail)
    assert r13_fail["allowed"] is False and r13_fail["state"] == "failure", f"Expected regression fail, got {r13_fail}"

    s13_run = {
        **base,
        "checks": [
            {
                "name": "Gate 4 E2E",
                "status": "COMPLETED",
                "conclusion": "SUCCESS",
                "startedAt": "2026-12-07T10:00:00Z",
                "completedAt": "2026-12-07T10:01:00Z",
            },
            {
                "name": "Gate 4 E2E",
                "status": "IN_PROGRESS",
                "conclusion": "",
                "startedAt": "2026-12-07T10:02:00Z",
                "completedAt": "",
            },
        ],
    }
    r13_run = evaluate_pr_snapshot(s13_run)
    assert r13_run["allowed"] is False and r13_run["state"] == "pending", f"Expected in_progress block, got {r13_run}"

    # 14. Same check name in different workflows never masks failure
    s14 = {
        **base,
        "checks": [
            {
                "name": "Security Scan",
                "status": "COMPLETED",
                "conclusion": "FAILURE",
                "startedAt": "2026-12-07T10:00:00Z",
                "completedAt": "2026-12-07T10:01:00Z",
                "workflowName": "CI Gates",
            },
            {
                "name": "Security Scan",
                "status": "COMPLETED",
                "conclusion": "SUCCESS",
                "startedAt": "2026-12-07T10:02:00Z",
                "completedAt": "2026-12-07T10:03:00Z",
                "workflowName": "PR Hygiene",
            },
        ],
    }
    r14 = evaluate_pr_snapshot(s14)
    assert r14["allowed"] is False and r14["state"] == "failure", f"Expected cross-workflow isolation, got {r14}"

    print("check-pr-merge-gate self-test: PASS (14 cases)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="TraVerse Code Review & CI PR Merge Gate")
    parser.add_argument("pr", nargs="?", type=int, help="GitHub Pull Request number")
    parser.add_argument("--repo", help="GitHub repo in owner/name format (default: inferred via gh)")
    parser.add_argument("--wait", action="store_true", help="Wait for pending CI and Codex review to complete")
    parser.add_argument("--timeout", type=int, default=300, help="Max wait seconds with --wait (default: 300)")
    parser.add_argument("--interval", type=int, default=15, help="Poll interval seconds with --wait (default: 15)")
    parser.add_argument("--review-only", action="store_true", help="Check only Code Review / threads (ignore other CI checks)")
    parser.add_argument("--github-status", action="store_true", help="Output JSON for GitHub Commit Status API")
    parser.add_argument("--self-test", action="store_true", help="Run built-in unit tests")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    if args.pr is None:
        parser.error("PR number is required unless --self-test is passed.")

    deadline = time.monotonic() + max(0, args.timeout)
    while True:
        try:
            snap = fetch_pr_snapshot(args.pr, repo=args.repo)
            result = evaluate_pr_snapshot(snap, review_only=args.review_only)
        except Exception as exc:
            if args.github_status:
                print(json.dumps({"allowed": False, "state": "error", "description": str(exc)[:140], "reasons": [str(exc)], "head_sha": ""}))
            else:
                print(f"PR MERGE GATE ERROR: {exc}", file=sys.stderr)
            return 2

        if args.wait and result["state"] == "pending" and time.monotonic() < deadline:
            print(f"Waiting on PR #{args.pr}: {result['description']}", file=sys.stderr)
            time.sleep(max(3, args.interval))
            continue

        if args.github_status:
            print(json.dumps(result))
            return 0 if result["allowed"] else 1

        if result["allowed"]:
            print(f"PR #{args.pr} MERGE GATE PASSED: {result['description']}")
            return 0

        print(f"PR #{args.pr} MERGE BLOCKED ({result['state'].upper()}):", file=sys.stderr)
        for reason in result["reasons"]:
            print(f"  - {reason}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
