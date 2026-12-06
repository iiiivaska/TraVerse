#!/usr/bin/env python3
"""Cross-agent orchestrator context-budget monitor hook for TraVerse.

Single canonical implementation wired across all supported agent runtimes:
  - Antigravity (.agents/hooks.json -> PreInvocation)         --protocol antigravity
  - Claude Code (.claude/settings.json -> UserPromptSubmit)   --protocol claude
  - OpenAI Codex (.codex/hooks.json -> UserPromptSubmit)      --protocol codex
  - Gemini CLI (.gemini/settings.json -> BeforeAgent)         --protocol gemini

Design invariants:
  - Orchestrator-only: activates only on branch `main` (skips feature/research worktrees).
  - Ultra-fast hot path (<5ms): throttled to scan the transcript at most once every 120s.
  - Zero spam: emits a concise reminder only when crossing `warn` or `rotate_recommended`
    (or when a new compaction occurs, or after 20 min still in `rotate_recommended`).
  - Human-in-the-loop: NEVER spawns a session automatically; reminds the orchestrator to
    finish the current logical block and ask the founder for OK before running
    `scripts/orchestrator-handoff.py --approved-by-owner`.
  - Fail-open: always returns valid JSON (`{}` when silent or on error) and exits 0.
"""

from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
import os
import sys
import tempfile
import time
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[2]
CONTEXT_BUDGET_PATH = REPO_ROOT / "scripts" / "context-budget.py"

CHECK_INTERVAL_SECONDS = 120
ROTATE_RENOTIFY_SECONDS = 1200

TIER_RANK = {"unknown": 0, "ok": 0, "warn": 1, "rotate_recommended": 2}


def _load_context_budget() -> Any:
    spec = importlib.util.spec_from_file_location("traverse_ctx_budget_hook", str(CONTEXT_BUDGET_PATH))
    if spec is None or spec.loader is None:
        return None
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def is_main_branch(cwd: Path) -> bool:
    """Fast pure-filesystem check whether `cwd` sits on branch `main` (zero git subprocess)."""
    cur = cwd.resolve()
    for _ in range(8):
        dot_git = cur / ".git"
        if dot_git.is_dir():
            head_file = dot_git / "HEAD"
            if head_file.is_file():
                return head_file.read_text(encoding="utf-8", errors="replace").strip() == "ref: refs/heads/main"
            return False
        if dot_git.is_file():
            # Linked worktree: `.git` contains `gitdir: <path>`
            text = dot_git.read_text(encoding="utf-8", errors="replace").strip()
            if text.startswith("gitdir:"):
                gitdir = Path(text[len("gitdir:") :].strip())
                if not gitdir.is_absolute():
                    gitdir = (cur / gitdir).resolve()
                head_file = gitdir / "HEAD"
                if head_file.is_file():
                    return head_file.read_text(encoding="utf-8", errors="replace").strip() == "ref: refs/heads/main"
            return False
        if cur.parent == cur:
            break
        cur = cur.parent
    return False


def _state_file(session_key: str, state_dir: Path | None = None) -> Path:
    base = state_dir or Path(tempfile.gettempdir())
    digest = hashlib.sha256(session_key.encode("utf-8")).hexdigest()[:16]
    return base / f"traverse-ctx-watch-{digest}.json"


def _read_state(path: Path) -> dict[str, Any]:
    if not path.is_file():
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except Exception:
        return {}


def _write_state(path: Path, state: dict[str, Any]) -> None:
    try:
        tmp = path.with_suffix(".tmp")
        tmp.write_text(json.dumps(state), encoding="utf-8")
        tmp.replace(path)
    except Exception:
        pass


def should_notify(
    report: dict[str, Any],
    prev_state: dict[str, Any],
    now: float,
) -> bool:
    status = str(report.get("status") or "unknown")
    rank = TIER_RANK.get(status, 0)
    if rank == 0:
        return False

    prev_tier = str(prev_state.get("last_notified_tier") or "ok")
    prev_rank = TIER_RANK.get(prev_tier, 0)
    prev_compactions = int(prev_state.get("last_compaction_count") or 0)
    prev_notified_at = float(prev_state.get("last_notified_at") or 0.0)
    compactions = int(report.get("compaction_count") or 0)

    if rank > prev_rank:
        return True
    if compactions > prev_compactions:
        return True
    if status == "rotate_recommended" and (now - prev_notified_at) >= ROTATE_RENOTIFY_SECONDS:
        return True
    return False


def format_notice(report: dict[str, Any]) -> str | None:
    status = str(report.get("status") or "unknown")
    if status not in ("warn", "rotate_recommended"):
        return None

    fill = report.get("fill_pct")
    tokens = report.get("current_context_tokens")
    window = report.get("context_window_tokens")
    compactions = int(report.get("compaction_count") or 0)
    turns = int(report.get("user_turns") or 0)
    model = report.get("model") or "current model"
    effort = report.get("effort") or "current effort"

    fill_str = (
        f"{fill:.0f}% ({tokens // 1000}K/{window // 1000}K)"
        if fill is not None and tokens is not None and window
        else "elevated"
    )

    if status == "rotate_recommended":
        return (
            f"[TraVerse Context Budget — ROTATE RECOMMENDED] Session context is at {fill_str}, "
            f"{compactions} compaction(s), {turns} turns ({model}, effort={effort}). "
            f"As soon as the current logical task block completes, propose handing off to a fresh "
            f"orchestrator session (same model & effort, Decisions panel ON) and wait for the founder's "
            f"explicit OK before running `scripts/orchestrator-handoff.py --approved-by-owner` "
            f"(see `.agents/skills/orchestrator-handoff/SKILL.md`)."
        )

    return (
        f"[TraVerse Context Budget — WARN] Session context is at {fill_str}, "
        f"{compactions} compaction(s), {turns} turns ({model}, effort={effort}). "
        f"Plan to propose an owner-approved orchestrator handoff at the next logical block boundary "
        f"(see `.agents/skills/orchestrator-handoff/SKILL.md`)."
    )


def emit(protocol: str, notice: str | None) -> int:
    if not notice:
        out: dict[str, Any] = {}
    elif protocol == "antigravity":
        out = {"injectSteps": [{"systemMessage": {"systemMessage": notice}}]}
    elif protocol in ("claude", "codex"):
        out = {
            "hookSpecificOutput": {
                "hookEventName": "UserPromptSubmit",
                "additionalContext": notice,
            }
        }
    elif protocol == "gemini":
        out = {"systemMessage": notice}
    else:
        out = {}

    sys.stdout.write(json.dumps(out) + "\n")
    return 0


def evaluate_hook(
    *,
    payload: dict[str, Any],
    protocol: str,
    now: float | None = None,
    state_dir: Path | None = None,
    force_check: bool = False,
) -> str | None:
    now_ts = time.time() if now is None else now

    cwd_str = payload.get("cwd") if isinstance(payload.get("cwd"), str) else ""
    cwd = Path(cwd_str).expanduser() if cwd_str else REPO_ROOT
    if not cwd.is_dir():
        cwd = REPO_ROOT

    # Only monitor orchestrators working on `main` (skip worker feature/research branches).
    if not is_main_branch(cwd):
        return None

    transcript_path_str = (
        payload.get("transcriptPath")
        or payload.get("transcript_path")
        or None
    )
    conv_key = str(
        payload.get("conversationId")
        or payload.get("session_id")
        or os.environ.get("ANTIGRAVITY_CONVERSATION_ID")
        or os.environ.get("CLAUDE_SESSION_ID")
        or os.environ.get("CODEX_THREAD_ID")
        or transcript_path_str
        or f"{protocol}:{cwd}"
    )

    sf = _state_file(conv_key, state_dir=state_dir)
    prev = _read_state(sf)

    if not force_check and (now_ts - float(prev.get("last_checked_at") or 0.0)) < CHECK_INTERVAL_SECONDS:
        return None

    cb = _load_context_budget()
    if cb is None:
        return None

    runtime_hint = protocol if protocol in ("antigravity", "claude", "codex", "gemini") else None
    runtime, tp, conv_id = cb.locate_transcript(transcript_path_str, runtime_hint)
    report = cb.analyze_transcript(tp, runtime, conversation_id=conv_id)

    new_state = dict(prev)
    new_state["last_checked_at"] = now_ts

    notice: str | None = None
    if should_notify(report, prev, now_ts):
        notice = format_notice(report)
        if notice:
            new_state["last_notified_tier"] = report.get("status")
            new_state["last_compaction_count"] = int(report.get("compaction_count") or 0)
            new_state["last_notified_at"] = now_ts

    _write_state(sf, new_state)
    return notice


def run_self_test() -> int:
    with tempfile.TemporaryDirectory(prefix="ctx-watch-test-") as tmp:
        tmp_path = Path(tmp)
        state_dir = tmp_path / "state"
        state_dir.mkdir()

        # Fake git repos: main checkout vs feature worktree
        main_repo = tmp_path / "main-repo"
        (main_repo / ".git").mkdir(parents=True)
        (main_repo / ".git" / "HEAD").write_text("ref: refs/heads/main\n", encoding="utf-8")

        feat_repo = tmp_path / "feat-repo"
        (feat_repo / ".git").mkdir(parents=True)
        (feat_repo / ".git" / "HEAD").write_text("ref: refs/heads/feat/issue-42\n", encoding="utf-8")

        assert is_main_branch(main_repo) is True
        assert is_main_branch(feat_repo) is False

        # Transcript in warn state (60%)
        tp = tmp_path / "transcript.jsonl"
        tp.write_text(
            json.dumps({
                "type": "PLANNER_RESPONSE",
                "model": "gemini-4-neon-high",
                "input_tokens": 5_000,
                "cache_read_tokens": 305_000,
            }) + "\n",
            encoding="utf-8",
        )

        # 1. Feature branch stays completely silent
        assert evaluate_hook(
            payload={"cwd": str(feat_repo), "conversationId": "c1", "transcriptPath": str(tp)},
            protocol="antigravity",
            now=1000.0,
            state_dir=state_dir,
        ) is None

        # 2. Main branch triggers WARN once
        n1 = evaluate_hook(
            payload={"cwd": str(main_repo), "conversationId": "c1", "transcriptPath": str(tp)},
            protocol="antigravity",
            now=1000.0,
            state_dir=state_dir,
        )
        assert n1 and "WARN" in n1 and "gemini-4-neon" in n1, n1

        # 3. Within throttle window -> silent
        assert evaluate_hook(
            payload={"cwd": str(main_repo), "conversationId": "c1", "transcriptPath": str(tp)},
            protocol="antigravity",
            now=1030.0,
            state_dir=state_dir,
        ) is None

        # 4. After throttle window, same WARN tier -> still silent (anti-spam!)
        assert evaluate_hook(
            payload={"cwd": str(main_repo), "conversationId": "c1", "transcriptPath": str(tp)},
            protocol="antigravity",
            now=1300.0,
            state_dir=state_dir,
        ) is None

        # 5. Escalation to ROTATE_RECOMMENDED (>= 70%) -> notifies once
        with tp.open("a", encoding="utf-8") as fh:
            fh.write(
                json.dumps({
                    "type": "PLANNER_RESPONSE",
                    "model": "gemini-4-neon-high",
                    "input_tokens": 5_000,
                    "cache_read_tokens": 375_000,
                }) + "\n"
            )
        n2 = evaluate_hook(
            payload={"cwd": str(main_repo), "conversationId": "c1", "transcriptPath": str(tp)},
            protocol="antigravity",
            now=1500.0,
            state_dir=state_dir,
        )
        assert n2 and "ROTATE RECOMMENDED" in n2 and "approved-by-owner" in n2, n2

        # 6. 5 min later in same ROTATE state -> silent; 21 min later -> gentle reminder
        assert evaluate_hook(
            payload={"cwd": str(main_repo), "conversationId": "c1", "transcriptPath": str(tp)},
            protocol="antigravity",
            now=1800.0,
            state_dir=state_dir,
        ) is None
        n3 = evaluate_hook(
            payload={"cwd": str(main_repo), "conversationId": "c1", "transcriptPath": str(tp)},
            protocol="antigravity",
            now=2800.0,
            state_dir=state_dir,
        )
        assert n3 and "ROTATE RECOMMENDED" in n3, n3

    print("context-watch self-test: PASS (6 cases)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Cross-agent orchestrator context-budget watch hook")
    parser.add_argument(
        "--protocol",
        choices=["antigravity", "claude", "codex", "gemini"],
        default="antigravity",
    )
    parser.add_argument("--force", action="store_true", help="Bypass 120s throttle (for testing)")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    payload: dict[str, Any] = {}
    try:
        raw = sys.stdin.read()
        if raw.strip():
            parsed = json.loads(raw)
            if isinstance(parsed, dict):
                payload = parsed
    except Exception:
        payload = {}

    try:
        notice = evaluate_hook(payload=payload, protocol=args.protocol, force_check=args.force)
        return emit(args.protocol, notice)
    except Exception:
        return emit(args.protocol, None)


if __name__ == "__main__":
    raise SystemExit(main())
