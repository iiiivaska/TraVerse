#!/usr/bin/env python3
"""Enforce Antigravity AI Code Review + CI merge gate for TraVerse Pull Requests.

Evaluates whether a Pull Request is eligible to merge:
  1. PR is OPEN, non-draft, and not merge-conflicting.
  2. All CI checks/statuses on headRefOid (excluding 'AI Code Review Gate' and
     legacy 'Codex Code Review Gate') passed.
  3. Antigravity AI Code Review (Claude Opus 5.5 / Gemini 4 Neon) posted a valid
     marker matching headRefOid with verdict=APPROVE:
     `<!-- ai-review:antigravity head=<SHA> reviewer=<model> verdict=<APPROVE|REQUEST_CHANGES> -->`
  4. Zero unresolved GitHub PR review threads (`reviewThreads` with `isResolved == false`).

Modes:
  check-pr-merge-gate.py <PR_NUM>               Check once (exit 0=allowed, 1=blocked, 2=error)
  check-pr-merge-gate.py <PR_NUM> --wait        Poll until green or hard failure/timeout
  check-pr-merge-gate.py <PR_NUM> --github-status  Emit JSON for GitHub Commit Status API
  check-pr-merge-gate.py <PR_NUM> --post-review --reviewer <model> --verdict <APPROVE|REQUEST_CHANGES>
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
from pathlib import Path
from typing import Any

GATE_STATUS_CONTEXT = "AI Code Review Gate"
GATE_WORKFLOW_JOB_NAME = "Update AI Code Review Gate Status"
LEGACY_GATE_STATUS_CONTEXT = "Codex Code Review Gate"
LEGACY_GATE_WORKFLOW_JOB_NAME = "Update Codex Code Review Gate Status"

IGNORED_GATE_PAIRS = (
    (GATE_STATUS_CONTEXT, GATE_WORKFLOW_JOB_NAME),
    (LEGACY_GATE_STATUS_CONTEXT, LEGACY_GATE_WORKFLOW_JOB_NAME),
)

ANTIGRAVITY_MARKER_RE = re.compile(
    r"<!--\s*ai-review:antigravity\s+(.*?)\s*-->",
    re.IGNORECASE | re.DOTALL,
)
SHA_RE = re.compile(r"^[0-9a-fA-F]{7,40}$")
REVIEWER_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._:/-]*$")
VALID_VERDICTS = {"APPROVE", "REQUEST_CHANGES"}


FENCE_OPEN_RE = re.compile(r"^[ ]{0,3}(`{3,}|~{3,})(.*)$")
BLOCKQUOTE_LINE_RE = re.compile(r"^[ ]{0,3}>")
INDENTED_CODE_LINE_RE = re.compile(r"^(?: {4}|\t)")


def _strip_inline_code_spans(text: str) -> str:
    """Replace CommonMark inline backtick code spans with spaces while preserving unmatched backticks."""
    out: list[str] = []
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == "\\" and i + 1 < n and text[i + 1] == "`":
            out.append(text[i : i + 2])
            i += 2
            continue
        if ch != "`":
            out.append(ch)
            i += 1
            continue
        j = i
        while j < n and text[j] == "`":
            j += 1
        tick_len = j - i
        # Search for matching closing run of exact length tick_len
        k = j
        found_end = -1
        while k < n:
            if text[k] == "`":
                m = k
                while m < n and text[m] == "`":
                    m += 1
                if m - k == tick_len:
                    found_end = m
                    break
                k = m
            else:
                k += 1
        if found_end != -1:
            out.append(" ")
            i = found_end
        else:
            out.append(text[i:j])
            i = j
    return "".join(out)


def _strip_markdown_quotes_and_code(comment_body: str) -> str:
    """Remove blockquotes, fenced/indented code blocks, and inline code spans before marker parsing."""
    kept_lines: list[str] = []
    in_fence = False
    fence_char = ""
    fence_len = 0

    for line in (comment_body or "").splitlines():
        if in_fence:
            stripped_leading = line.lstrip(" ")
            leading_spaces = len(line) - len(stripped_leading)
            if leading_spaces <= 3:
                rest = stripped_leading.rstrip(" \t")
                if len(rest) >= fence_len and set(rest) == {fence_char}:
                    in_fence = False
                    fence_char = ""
                    fence_len = 0
            continue

        if BLOCKQUOTE_LINE_RE.match(line):
            continue

        if INDENTED_CODE_LINE_RE.match(line):
            continue

        fence_match = FENCE_OPEN_RE.match(line)
        if fence_match:
            delim = fence_match.group(1)
            info = fence_match.group(2)
            # CommonMark: backtick fence info strings cannot contain backticks.
            if delim[0] == "~" or "`" not in info:
                in_fence = True
                fence_char = delim[0]
                fence_len = len(delim)
                continue

        kept_lines.append(line)

    return _strip_inline_code_spans("\n".join(kept_lines))


def parse_antigravity_review(comment_body: str) -> dict[str, str] | None:
    """Return the last valid top-level Antigravity review marker in comment_body, or None."""
    cleaned = _strip_markdown_quotes_and_code(comment_body or "")
    matches = list(ANTIGRAVITY_MARKER_RE.finditer(cleaned))
    for match in reversed(matches):
        tokens = match.group(1).split()
        if len(tokens) != 3:
            continue
        attrs: dict[str, str] = {}
        malformed = False
        for tok in tokens:
            if "=" not in tok:
                malformed = True
                break
            key, val = tok.split("=", 1)
            key_l = key.lower()
            if key_l in attrs:
                malformed = True
                break
            attrs[key_l] = val
        if malformed or set(attrs.keys()) != {"head", "reviewer", "verdict"}:
            continue
        head = attrs["head"]
        reviewer = attrs["reviewer"]
        verdict = attrs["verdict"].upper()
        if not SHA_RE.fullmatch(head):
            continue
        if not REVIEWER_RE.fullmatch(reviewer):
            continue
        if verdict not in VALID_VERDICTS:
            continue
        return {"head": head, "reviewer": reviewer, "verdict": verdict}
    return None


def format_antigravity_review_comment(
    head_sha: str,
    reviewer: str,
    verdict: str,
    body: str,
) -> str:
    clean_sha = (head_sha or "").strip()
    clean_reviewer = (reviewer or "").strip()
    clean_verdict = (verdict or "").strip().upper()
    if not SHA_RE.fullmatch(clean_sha):
        raise ValueError(f"Invalid commit SHA for review marker: {head_sha!r}")
    if not REVIEWER_RE.fullmatch(clean_reviewer):
        raise ValueError(f"Invalid reviewer model slug: {reviewer!r}")
    if clean_verdict not in VALID_VERDICTS:
        raise ValueError(f"Invalid verdict {verdict!r}; expected APPROVE or REQUEST_CHANGES.")
    marker = (
        f"<!-- ai-review:antigravity head={clean_sha} reviewer={clean_reviewer} verdict={clean_verdict} -->"
    )
    clean_body = (body or "").strip()
    if not clean_body:
        clean_body = (
            "Проверено: критичных проблем (P0/P1) не обнаружено."
            if clean_verdict == "APPROVE"
            else "Требуются правки по замечаниям P0/P1."
        )
    return f"## AI Code Review (`Antigravity · {clean_reviewer}`)\n\n{marker}\n\n{clean_body}\n"


def _sha_matches(head_sha: str, review_sha: str) -> bool:
    if not head_sha or not review_sha:
        return False
    h = head_sha.lower()
    r = review_sha.lower()
    return h.startswith(r) or r.startswith(h)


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
    for status_ctx, job_name in IGNORED_GATE_PAIRS:
        if name == status_ctx:
            return True
        if not is_status_context and name == job_name and workflow in ("", status_ctx):
            return True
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


def _find_latest_antigravity_review(
    comments: list[dict[str, Any]],
    reviews: list[dict[str, Any]] | None = None,
    *,
    head_sha: str = "",
) -> dict[str, str] | None:
    candidates: list[tuple[tuple[int, float, int], dict[str, str]]] = []
    combined = list(comments) + list(reviews or [])
    for idx, entry in enumerate(combined):
        body = str(entry.get("body") or "")
        parsed = parse_antigravity_review(body)
        if parsed is None:
            continue
        # Prefer submittedAt (when PR review was actually published) over createdAt (draft/comment creation).
        ts = _parse_iso_ts(entry.get("submittedAt") or entry.get("createdAt"))
        rank = (1 if ts is not None else 0, ts if ts is not None else float("-inf"), idx)
        candidates.append((rank, parsed))
    if not candidates:
        return None
    if head_sha:
        matching = [item for item in candidates if _sha_matches(head_sha, item[1]["head"])]
        if matching:
            return max(matching, key=lambda item: item[0])[1]
    return max(candidates, key=lambda item: item[0])[1]


def evaluate_pr_snapshot(snapshot: dict[str, Any], *, review_only: bool = False) -> dict[str, Any]:
    """Pure evaluation logic returning {allowed, state, reasons, description, head_sha}."""
    head_sha = str(snapshot.get("head_sha") or "")
    short_sha = head_sha[:7] if head_sha else "unknown"
    pr_state = str(snapshot.get("pr_state") or "OPEN").upper()
    is_draft = bool(snapshot.get("is_draft", False))
    mergeable = str(snapshot.get("mergeable") or "UNKNOWN").upper()
    checks = snapshot.get("checks") or []
    comments = snapshot.get("issue_comments") or []
    reviews = snapshot.get("reviews") or []
    threads = snapshot.get("review_threads") or []

    failures: list[str] = []
    pendings: list[str] = []

    if pr_state != "OPEN":
        failures.append(f"PR state is {pr_state}, not OPEN.")
    if is_draft:
        pendings.append("PR is still a Draft (mark Ready for Review and wait for checks + Antigravity AI Code Review).")
    if not review_only and mergeable == "CONFLICTING":
        failures.append("PR has merge conflicts with base branch.")

    # 1. Evaluate CI checks & commit statuses (excluding current & legacy AI Code Review Gate)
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

    # 2. Evaluate latest valid Antigravity AI Code Review marker
    latest_review = _find_latest_antigravity_review(comments, reviews, head_sha=head_sha)
    approved_reviewer = ""

    if latest_review is None:
        pendings.append(
            f"Waiting for Antigravity AI Code Review on commit {short_sha} (no ai-review:antigravity marker yet)."
        )
    else:
        rev_sha = latest_review["head"]
        reviewer = latest_review["reviewer"]
        verdict = latest_review["verdict"]
        if not _sha_matches(head_sha, rev_sha):
            pendings.append(
                f"Waiting for Antigravity AI Code Review on commit {short_sha} (latest review by {reviewer} is for {rev_sha[:7]})."
            )
        elif verdict == "REQUEST_CHANGES":
            failures.append(
                f"Antigravity AI Code Review ({reviewer}) requested changes on {short_sha} (fix P0/P1 findings and re-review)."
            )
        elif verdict == "APPROVE":
            approved_reviewer = reviewer

    # 3. Evaluate unresolved GitHub PR review threads (non-outdated)
    unresolved_threads = [t for t in threads if not t.get("isResolved", False) and not t.get("isOutdated", False)]
    if unresolved_threads:
        sample = ", ".join(
            f"{t.get('path') or 'PR'}:{t.get('line') or '?'}" for t in unresolved_threads[:3]
        )
        failures.append(
            f"{len(unresolved_threads)} unresolved PR review thread(s) remain ({sample}). Fix/reply and resolve before merging."
        )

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
    scope = "passed" if review_only else "& CI passed"
    return {
        "allowed": True,
        "state": "success",
        "reasons": [],
        "description": f"Antigravity AI Code Review ({approved_reviewer}) {scope} on {short_sha} (0 unresolved threads)."[:140],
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
              createdAt
            }
          }
          reviews(last: 50) {
            nodes {
              author { login }
              body
              submittedAt
              createdAt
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
        {
            "author": (c.get("author") or {}).get("login") or "",
            "body": c.get("body") or "",
            "createdAt": c.get("createdAt") or "",
        }
        for c in ((pr.get("comments") or {}).get("nodes") or [])
    ]
    reviews = [
        {
            "author": (r.get("author") or {}).get("login") or "",
            "body": r.get("body") or "",
            "submittedAt": r.get("submittedAt") or "",
            "createdAt": r.get("createdAt") or "",
        }
        for r in ((pr.get("reviews") or {}).get("nodes") or [])
    ]
    threads = (pr.get("reviewThreads") or {}).get("nodes") or []

    return {
        "head_sha": pr.get("headRefOid") or "",
        "pr_state": pr.get("state") or "OPEN",
        "is_draft": bool(pr.get("isDraft", False)),
        "mergeable": pr.get("mergeable") or "UNKNOWN",
        "checks": checks,
        "issue_comments": comments,
        "reviews": reviews,
        "review_threads": threads,
    }


def post_antigravity_review(
    pr_num: int,
    *,
    reviewer: str,
    verdict: str,
    body: str,
    repo: str | None = None,
    head_override: str | None = None,
    dry_run: bool = False,
) -> int:
    head_sha = (head_override or "").strip()
    if not head_sha:
        head_sha = str(fetch_pr_snapshot(pr_num, repo=repo).get("head_sha") or "").strip()
    if not head_sha:
        raise RuntimeError(f"Unable to determine headRefOid for PR #{pr_num}.")

    comment_text = format_antigravity_review_comment(head_sha, reviewer, verdict, body)

    scanner = Path(__file__).resolve().parent / "check-secrets.py"
    if scanner.is_file():
        scan = subprocess.run(
            ["python3", str(scanner), "--text-stdin"],
            input=comment_text,
            capture_output=True,
            text=True,
            check=False,
        )
        if scan.returncode != 0:
            raise RuntimeError(
                f"Secret scan blocked posting review comment:\n{(scan.stderr or scan.stdout).strip()}"
            )

    if dry_run:
        sys.stdout.write(comment_text)
        return 0

    cmd = ["gh", "pr", "comment", str(pr_num), "--body-file", "-"]
    if repo:
        cmd.extend(["--repo", repo])
    post = subprocess.run(cmd, input=comment_text, capture_output=True, text=True, check=False)
    if post.returncode != 0:
        raise RuntimeError(post.stderr.strip() or f"Failed to post Antigravity AI review to PR #{pr_num}.")
    print(f"Posted Antigravity AI Code Review ({reviewer}, {verdict.upper()}) for {head_sha[:7]} on PR #{pr_num}.")
    return 0


def run_self_test() -> int:
    sha = "a789a5ad5702c0c74644ce3f1315bf34dc16c6e4"
    old_sha = "1111111111111111111111111111111111111111"

    def review_comment(
        commit_sha: str,
        *,
        reviewer: str = "claude-opus-5-5",
        verdict: str = "APPROVE",
    ) -> dict[str, str]:
        return {
            "author": "iiiivaska",
            "body": f"<!-- ai-review:antigravity head={commit_sha} reviewer={reviewer} verdict={verdict} -->\nИтого: OK.",
        }

    base = {
        "head_sha": sha,
        "pr_state": "OPEN",
        "is_draft": False,
        "mergeable": "MERGEABLE",
        "checks": [
            {"name": "Secret & Forbidden File Scan", "status": "COMPLETED", "conclusion": "SUCCESS"},
            {"context": GATE_STATUS_CONTEXT, "state": "PENDING"},
        ],
        "issue_comments": [review_comment(sha)],
        "review_threads": [],
    }

    # 1. Clean APPROVE pass
    r1 = evaluate_pr_snapshot(base)
    assert r1["allowed"] is True and r1["state"] == "success", f"Expected clean pass, got {r1}"

    # 2. Missing comment -> pending / blocked
    r2 = evaluate_pr_snapshot({**base, "issue_comments": []})
    assert r2["allowed"] is False and r2["state"] == "pending", f"Expected pending on missing review, got {r2}"

    # 3. Stale SHA -> pending / blocked
    r3 = evaluate_pr_snapshot({**base, "issue_comments": [review_comment(old_sha, verdict="APPROVE")]})
    assert r3["allowed"] is False and r3["state"] == "pending", f"Expected pending on stale sha, got {r3}"

    # 4. REQUEST_CHANGES -> failure / blocked
    r4 = evaluate_pr_snapshot({**base, "issue_comments": [review_comment(sha, verdict="REQUEST_CHANGES")]})
    assert r4["allowed"] is False and r4["state"] == "failure", f"Expected failure on REQUEST_CHANGES, got {r4}"

    # 5. Round 2 APPROVE overrides Round 1 REQUEST_CHANGES
    r5 = evaluate_pr_snapshot(
        {
            **base,
            "issue_comments": [
                review_comment(sha, reviewer="claude-opus-5-5", verdict="REQUEST_CHANGES"),
                review_comment(sha[:7], reviewer="claude-opus-5-5", verdict="approve"),
            ],
        }
    )
    assert r5["allowed"] is True and r5["state"] == "success", f"Expected Round 2 APPROVE override, got {r5}"

    # 6. Short 7-char SHA matches full 40-char SHA (case-insensitive)
    r6 = evaluate_pr_snapshot(
        {**base, "issue_comments": [review_comment(sha[:7].upper(), reviewer="gemini-4-neon", verdict="APPROVE")]}
    )
    assert r6["allowed"] is True and r6["state"] == "success", f"Expected short SHA match, got {r6}"

    # 7. Malformed markers are ignored (solo -> pending; after valid APPROVE -> still pass)
    malformed = {
        "author": "iiiivaska",
        "body": "<!-- ai-review:antigravity head=abc123 reviewer=claude-opus-5-5 verdict=MAYBE -->",
    }
    r7_only = evaluate_pr_snapshot({**base, "issue_comments": [malformed]})
    assert r7_only["allowed"] is False and r7_only["state"] == "pending", f"Expected pending on malformed marker, got {r7_only}"
    r7_after = evaluate_pr_snapshot({**base, "issue_comments": [review_comment(sha), malformed]})
    assert r7_after["allowed"] is True and r7_after["state"] == "success", f"Expected malformed marker ignored, got {r7_after}"

    # 8. Unresolved inline thread -> failure / blocked; resolved -> pass
    r8_open = evaluate_pr_snapshot(
        {**base, "review_threads": [{"isResolved": False, "isOutdated": False, "path": "src/a.ts", "line": 42}]}
    )
    assert r8_open["allowed"] is False and r8_open["state"] == "failure", f"Expected failure on unresolved thread, got {r8_open}"
    r8_closed = evaluate_pr_snapshot(
        {**base, "review_threads": [{"isResolved": True, "isOutdated": False, "path": "src/a.ts", "line": 42}]}
    )
    assert r8_closed["allowed"] is True and r8_closed["state"] == "success", f"Expected pass on resolved thread, got {r8_closed}"

    # 9. Failing CI check -> failure / blocked
    r9 = evaluate_pr_snapshot({**base, "checks": [{"name": "PR Hygiene", "status": "COMPLETED", "conclusion": "FAILURE"}]})
    assert r9["allowed"] is False and r9["state"] == "failure", f"Expected failure on red CI, got {r9}"

    # 10. Draft PR -> pending / blocked
    r10 = evaluate_pr_snapshot({**base, "is_draft": True})
    assert r10["allowed"] is False and r10["state"] == "pending", f"Expected pending on draft PR, got {r10}"

    # 11. review_only ignores pending CI checks and passes when Antigravity review is clean
    s11 = {**base, "checks": [{"name": "Security & Secret Scan", "status": "IN_PROGRESS", "conclusion": ""}]}
    assert evaluate_pr_snapshot(s11, review_only=False)["allowed"] is False
    assert evaluate_pr_snapshot(s11, review_only=True)["allowed"] is True

    # 12. Current & legacy gate jobs/statuses (failure/pending/cancelled) are ignored
    s12 = {
        **base,
        "checks": [
            {"name": "Secret & Forbidden File Scan", "status": "COMPLETED", "conclusion": "SUCCESS"},
            {"name": GATE_WORKFLOW_JOB_NAME, "status": "COMPLETED", "conclusion": "CANCELLED"},
            {"context": GATE_STATUS_CONTEXT, "state": "FAILURE"},
            {"name": LEGACY_GATE_WORKFLOW_JOB_NAME, "status": "COMPLETED", "conclusion": "FAILURE"},
            {"context": LEGACY_GATE_STATUS_CONTEXT, "state": "FAILURE"},
            {"context": LEGACY_GATE_STATUS_CONTEXT, "state": "PENDING"},
        ],
    }
    r12 = evaluate_pr_snapshot(s12)
    assert r12["allowed"] is True and r12["state"] == "success", f"Expected current + legacy gate ignore, got {r12}"

    # 13. Rerun product CI check CANCELLED -> SUCCESS passes via freshest-run dedup
    s13 = {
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
    r13 = evaluate_pr_snapshot(s13)
    assert r13["allowed"] is True and r13["state"] == "success", f"Expected rerun SUCCESS pass, got {r13}"

    # 14. Regression SUCCESS -> FAILURE and SUCCESS -> IN_PROGRESS stay strictly BLOCKED
    s14_fail = {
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
    r14_fail = evaluate_pr_snapshot(s14_fail)
    assert r14_fail["allowed"] is False and r14_fail["state"] == "failure", f"Expected regression fail, got {r14_fail}"

    s14_run = {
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
    r14_run = evaluate_pr_snapshot(s14_run)
    assert r14_run["allowed"] is False and r14_run["state"] == "pending", f"Expected in_progress block, got {r14_run}"

    # 15. Same check name in different workflows never masks failure
    s15 = {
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
    r15 = evaluate_pr_snapshot(s15)
    assert r15["allowed"] is False and r15["state"] == "failure", f"Expected cross-workflow isolation, got {r15}"

    # 16. Review comment formatting helper round-trips through parser
    formatted = format_antigravity_review_comment(sha, "claude-opus-5-5", "APPROVE", "")
    assert parse_antigravity_review(formatted) == {
        "head": sha,
        "reviewer": "claude-opus-5-5",
        "verdict": "APPROVE",
    }

    # 17. Markers inside blockquotes, fenced code blocks (``` / ~~~), indented code, or inline backticks are ignored
    quoted_only = {
        "author": "iiiivaska",
        "body": (
            f"> <!-- ai-review:antigravity head={sha} reviewer=claude-opus-5-5 verdict=APPROVE -->\n\n"
            "```markdown\n"
            f"<!-- ai-review:antigravity head={sha} reviewer=claude-opus-5-5 verdict=APPROVE -->\n"
            "```\n\n"
            "~~~\n"
            f"<!-- ai-review:antigravity head={sha} reviewer=claude-opus-5-5 verdict=APPROVE -->\n"
            "~~~\n\n"
            f"Inline: `<!-- ai-review:antigravity head={sha} reviewer=claude-opus-5-5 verdict=APPROVE -->`\n"
        ),
    }
    r17 = evaluate_pr_snapshot({**base, "issue_comments": [quoted_only]})
    assert r17["allowed"] is False and r17["state"] == "pending", f"Expected quoted/fenced markers ignored, got {r17}"

    # 18. Multiple verdicts on same SHA strictly pick latest by submittedAt / createdAt regardless of list order
    early_rc = {
        "author": "iiiivaska",
        "createdAt": "2026-12-08T10:00:00Z",
        "body": f"<!-- ai-review:antigravity head={sha} reviewer=claude-opus-5-5 verdict=REQUEST_CHANGES -->",
    }
    late_approve = {
        "author": "iiiivaska",
        "submittedAt": "2026-12-08T10:15:00Z",
        "createdAt": "2026-12-08T09:50:00Z",
        "body": f"<!-- ai-review:antigravity head={sha} reviewer=claude-opus-5-5 verdict=APPROVE -->",
    }
    r18_approve = evaluate_pr_snapshot({**base, "issue_comments": [early_rc], "reviews": [late_approve]})
    assert r18_approve["allowed"] is True and r18_approve["state"] == "success", f"Expected latest submittedAt APPROVE, got {r18_approve}"
    r18_reversed = evaluate_pr_snapshot({**base, "issue_comments": [late_approve, early_rc], "reviews": []})
    assert r18_reversed["allowed"] is True and r18_reversed["state"] == "success", f"Expected timestamp order independent of list order, got {r18_reversed}"

    print("check-pr-merge-gate self-test: PASS (18 cases)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="TraVerse Antigravity AI Code Review & CI PR Merge Gate")
    parser.add_argument("pr", nargs="?", type=int, help="GitHub Pull Request number")
    parser.add_argument("--repo", help="GitHub repo in owner/name format (default: inferred via gh)")
    parser.add_argument("--wait", action="store_true", help="Wait for pending CI and Antigravity AI Code Review")
    parser.add_argument("--timeout", type=int, default=300, help="Max wait seconds with --wait (default: 300)")
    parser.add_argument("--interval", type=int, default=15, help="Poll interval seconds with --wait (default: 15)")
    parser.add_argument("--review-only", action="store_true", help="Check only AI Code Review / threads (ignore other CI checks)")
    parser.add_argument("--github-status", action="store_true", help="Output JSON for GitHub Commit Status API")
    parser.add_argument("--post-review", action="store_true", help="Post a structured Antigravity AI Code Review comment to the PR")
    parser.add_argument("--reviewer", help="Reviewer model slug for --post-review (e.g. claude-opus-5-5 or gemini-4-neon)")
    parser.add_argument("--verdict", choices=["APPROVE", "REQUEST_CHANGES", "approve", "request_changes"], help="Verdict for --post-review")
    parser.add_argument("--body", default="", help="Review markdown body for --post-review")
    parser.add_argument("--body-file", help="Path to markdown file with review body for --post-review")
    parser.add_argument("--head", help="Optional commit SHA override for --post-review (default: PR headRefOid)")
    parser.add_argument("--dry-run", action="store_true", help="Print formatted --post-review comment without posting to GitHub")
    parser.add_argument("--self-test", action="store_true", help="Run built-in unit tests")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    if args.pr is None:
        parser.error("PR number is required unless --self-test is passed.")

    if args.post_review:
        if not args.reviewer or not args.verdict:
            parser.error("--post-review requires --reviewer and --verdict.")
        body = args.body
        if args.body_file:
            body = Path(args.body_file).read_text(encoding="utf-8")
        try:
            return post_antigravity_review(
                args.pr,
                reviewer=args.reviewer,
                verdict=args.verdict,
                body=body,
                repo=args.repo,
                head_override=args.head,
                dry_run=args.dry_run,
            )
        except Exception as exc:
            print(f"POST AI REVIEW ERROR: {exc}", file=sys.stderr)
            return 2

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
