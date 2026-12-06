#!/usr/bin/env python3
"""Cross-agent SessionStart hook keeping main & worktrees fresh with origin/main.

Single source of truth invoked at SessionStart by:
  - Antigravity (.agents/hooks.json)        --protocol antigravity
  - Claude Code (.claude/settings.json)     --protocol claude
  - OpenAI Codex (.codex/hooks.json)        --protocol codex
  - Gemini CLI (.gemini/settings.json)      --protocol gemini

Behavior:
  - Runs `scripts/sync-main.sh --check --json` (5-min fetch throttle, 7s timeout).
  - Clean `main` worktrees fast-forward automatically to `origin/main`.
  - Feature/worker branches are never mutated unexpectedly; if behind `origin/main`
    (especially when harness files changed), injects a concise 1-line notice telling
    the agent to sync via `./scripts/sync-main.sh --apply`.
  - When already up to date, emits `{}` silently (zero context bloat).
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[2]
SYNC_SCRIPT = REPO_ROOT / "scripts" / "sync-main.sh"


def format_notice(data: dict[str, Any]) -> str | None:
    updated = bool(data.get("updated"))
    behind = int(data.get("behind") or 0)
    behind_before = int(data.get("behind_before") or 0)
    branch = str(data.get("branch") or "unknown")
    harness = [str(x) for x in (data.get("harness_changed") or [])]

    harness_note = ""
    if harness:
        preview = ", ".join(harness[:6])
        if len(harness) > 6:
            preview += f" (+{len(harness) - 6} more)"
        harness_note = f" Updated harness files: {preview} — re-read relevant rules."

    if updated:
        return (
            f"[TraVerse Sync] Auto fast-forwarded '{branch}' by {behind_before} commit(s) "
            f"to latest origin/main.{harness_note}"
        )

    if behind > 0:
        return (
            f"[TraVerse Sync] Branch '{branch}' is {behind} commit(s) behind origin/main.{harness_note} "
            f"Run `./scripts/sync-main.sh --apply` before starting new work or opening/updating a PR."
        )

    return None


def emit(protocol: str, notice: str | None) -> int:
    if not notice:
        out: dict[str, Any] = {}
    elif protocol == "antigravity":
        out = {"injectSteps": [{"systemMessage": {"systemMessage": notice}}]}
    elif protocol in ("claude", "codex"):
        out = {
            "hookSpecificOutput": {
                "hookEventName": "SessionStart",
                "additionalContext": notice,
            }
        }
    elif protocol == "gemini":
        out = {"systemMessage": notice}
    else:
        out = {}

    sys.stdout.write(json.dumps(out) + "\n")
    return 0


def run_self_test() -> int:
    # 1. Up-to-date -> None (silent {})
    assert format_notice({"branch": "main", "updated": False, "behind": 0, "behind_before": 0, "harness_changed": []}) is None

    # 2. Clean main auto fast-forwarded with harness updates
    n_ff = format_notice({
        "branch": "main",
        "updated": True,
        "behind": 0,
        "behind_before": 3,
        "harness_changed": ["AGENTS.md", "scripts/check-pr-merge-gate.py"],
    })
    assert n_ff and "Auto fast-forwarded 'main' by 3" in n_ff and "AGENTS.md" in n_ff

    # 3. Worker branch behind origin/main
    n_behind = format_notice({
        "branch": "feat/issue-20-fog",
        "updated": False,
        "behind": 5,
        "behind_before": 5,
        "harness_changed": [".github/workflows/security.yml"],
    })
    assert n_behind and "5 commit(s) behind origin/main" in n_behind and "./scripts/sync-main.sh --apply" in n_behind

    print("session-sync self-test: PASS (3 cases)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Cross-agent SessionStart origin/main sync hook")
    parser.add_argument(
        "--protocol",
        choices=["antigravity", "claude", "codex", "gemini"],
        default="antigravity",
    )
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    # Drain stdin cleanly so callers never see broken pipe
    cwd = REPO_ROOT
    try:
        raw = sys.stdin.read()
        if raw.strip():
            payload = json.loads(raw)
            if isinstance(payload, dict) and isinstance(payload.get("cwd"), str) and payload["cwd"]:
                p = Path(payload["cwd"]).expanduser()
                if p.is_dir():
                    cwd = p
    except Exception:
        pass

    if not SYNC_SCRIPT.is_file():
        return emit(args.protocol, None)

    try:
        proc = subprocess.run(
            ["bash", str(SYNC_SCRIPT), "--check", "--json"],
            cwd=str(cwd),
            capture_output=True,
            text=True,
            timeout=7,
            check=False,
        )
        if proc.returncode == 0 and proc.stdout.strip():
            data = json.loads(proc.stdout.strip())
            return emit(args.protocol, format_notice(data))
    except Exception:
        pass

    return emit(args.protocol, None)


if __name__ == "__main__":
    raise SystemExit(main())
