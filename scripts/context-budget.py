#!/usr/bin/env python3
"""Cross-agent context-budget and session-parameter inspector for TraVerse.

Inspects the active orchestrator session's transcript and environment to report:
  - Active runtime/agent (`antigravity`, `claude`, `codex`, `gemini`)
  - Exact active model & reasoning effort (parsed from session telemetry)
  - Current context window fill (tokens & %), peak tokens, compaction count,
    user turns, and planner/assistant steps
  - Rotation health tier: `ok`, `warn`, `rotate_recommended`, or `unknown`

Used directly by orchestrators (`python3 scripts/context-budget.py`), by the
owner-approved handoff launcher (`scripts/orchestrator-handoff.py`), and by the
cross-agent context-watch hook (`.agents/hooks/context-watch.py`).
"""

from __future__ import annotations

import argparse
import glob
import json
import os
import re
import sys
import tempfile
from pathlib import Path
from typing import Any

EFFORT_SUFFIX_RE = re.compile(r"^(?P<base>.+?)-(?P<effort>low|medium|high|xhigh|max)$", re.IGNORECASE)
TIERED_SUFFIX_RE = re.compile(r"-tiered$", re.IGNORECASE)

# Default context window ceilings before lossy compaction kicks in.
DEFAULT_WINDOWS: dict[str, int] = {
    "antigravity": 512_000,
    "claude": 200_000,
    "codex": 272_000,
    "gemini": 512_000,
}

# Thresholds tuned so orchestrators rotate *before* lossy auto-compaction.
WARN_FILL_PCT = 55.0
ROTATE_FILL_PCT = 70.0
POST_COMPACT_ROTATE_FILL_PCT = 45.0
WARN_USER_TURNS = 20
ROTATE_USER_TURNS = 30
WARN_PLANNER_STEPS = 80
ROTATE_PLANNER_STEPS = 140


def parse_model_and_effort(raw_model: str | None, runtime: str = "antigravity") -> tuple[str | None, str | None]:
    """Split a raw telemetry model string (e.g. `gemini-4-neon-xhigh`) into `(model, effort)`."""
    if not raw_model or not isinstance(raw_model, str):
        return None, None
    cleaned = raw_model.strip()
    if not cleaned:
        return None, None

    if runtime in ("antigravity", "gemini"):
        match = EFFORT_SUFFIX_RE.match(cleaned)
        if match:
            base = TIERED_SUFFIX_RE.sub("", match.group("base"))
            return base, match.group("effort").lower()
        return TIERED_SUFFIX_RE.sub("", cleaned), None

    return cleaned, None


def infer_runtime(transcript_path: Path | None = None, explicit_runtime: str | None = None) -> str:
    if explicit_runtime:
        return explicit_runtime
    if transcript_path is not None:
        s = str(transcript_path).lower()
        if "antigravity" in s:
            return "antigravity"
        if "/.claude/" in s:
            return "claude"
        if "/.codex/" in s:
            return "codex"
        if "/.gemini/" in s:
            return "gemini"
    if os.environ.get("ANTIGRAVITY_CONVERSATION_ID") or os.environ.get("ANTIGRAVITY_AGENT"):
        return "antigravity"
    if os.environ.get("CLAUDE_SESSION_ID") or os.environ.get("CLAUDE_PROJECT_DIR"):
        return "claude"
    if os.environ.get("CODEX_THREAD_ID") or os.environ.get("CODEX_HOME"):
        return "codex"
    if os.environ.get("GEMINI_PROJECT_DIR") or os.environ.get("GEMINI_SESSION_ID"):
        return "gemini"
    return "antigravity"


def locate_transcript(
    transcript_override: str | None = None,
    explicit_runtime: str | None = None,
) -> tuple[str, Path | None, str | None]:
    """Locate the current session's transcript file without mutating anything."""
    if transcript_override:
        p = Path(transcript_override).expanduser()
        runtime = infer_runtime(p, explicit_runtime)
        conv_id = os.environ.get("ANTIGRAVITY_CONVERSATION_ID") or os.environ.get("CLAUDE_SESSION_ID") or os.environ.get("CODEX_THREAD_ID")
        return runtime, (p if p.is_file() else None), conv_id

    home = Path.home()

    # 1. Antigravity (Desktop IDE, CLI, or Orca ACP chat)
    conv_id = os.environ.get("ANTIGRAVITY_CONVERSATION_ID")
    if conv_id and (not explicit_runtime or explicit_runtime == "antigravity"):
        roots: list[Path] = []
        app_dir = os.environ.get("ANTIGRAVITY_APP_DATA_DIR")
        if app_dir:
            roots.append(Path(app_dir).expanduser())
        for candidate in (
            home / ".gemini" / "antigravity-cli",
            home / ".gemini" / "antigravity",
            home / ".gemini" / "antigravity-ide",
        ):
            if candidate not in roots:
                roots.append(candidate)
        for root in roots:
            tp = root / "brain" / conv_id / ".system_generated" / "logs" / "transcript.jsonl"
            if tp.is_file():
                return "antigravity", tp, conv_id
        return "antigravity", None, conv_id

    # 2. Claude Code
    claude_tp = os.environ.get("CLAUDE_TRANSCRIPT_PATH")
    claude_sid = os.environ.get("CLAUDE_SESSION_ID")
    if claude_tp and Path(claude_tp).expanduser().is_file():
        return "claude", Path(claude_tp).expanduser(), claude_sid
    if claude_sid and (not explicit_runtime or explicit_runtime == "claude"):
        matches = glob.glob(str(home / ".claude" / "projects" / "**" / f"*{claude_sid}*.jsonl"), recursive=True)
        if matches:
            newest = max(matches, key=os.path.getmtime)
            return "claude", Path(newest), claude_sid
        return "claude", None, claude_sid

    # 3. OpenAI Codex CLI
    codex_tid = os.environ.get("CODEX_THREAD_ID")
    if codex_tid and (not explicit_runtime or explicit_runtime == "codex"):
        codex_home = Path(os.environ.get("CODEX_HOME") or (home / ".codex")).expanduser()
        matches = glob.glob(str(codex_home / "sessions" / "**" / f"*{codex_tid}*.jsonl"), recursive=True)
        if matches:
            newest = max(matches, key=os.path.getmtime)
            return "codex", Path(newest), codex_tid
        return "codex", None, codex_tid

    runtime = infer_runtime(None, explicit_runtime)
    return runtime, None, None


def _safe_int(value: Any) -> int:
    try:
        return int(value) if value is not None else 0
    except (TypeError, ValueError):
        return 0


def _classify_health(
    *,
    fill_pct: float | None,
    compaction_count: int,
    user_turns: int,
    planner_steps: int,
    has_data: bool,
) -> tuple[str, list[str]]:
    if not has_data:
        return "unknown", ["transcript_unavailable"]

    rotate_reasons: list[str] = []
    warn_reasons: list[str] = []

    if fill_pct is not None:
        if fill_pct >= ROTATE_FILL_PCT:
            rotate_reasons.append(f"context_fill={fill_pct:.1f}% >= {ROTATE_FILL_PCT:.0f}%")
        elif fill_pct >= WARN_FILL_PCT:
            warn_reasons.append(f"context_fill={fill_pct:.1f}% >= {WARN_FILL_PCT:.0f}%")

    if compaction_count >= 2:
        rotate_reasons.append(f"compactions={compaction_count} >= 2")
    elif compaction_count == 1:
        if fill_pct is None or fill_pct >= POST_COMPACT_ROTATE_FILL_PCT:
            rotate_reasons.append(
                f"compactions=1 and context_fill={fill_pct:.1f}% >= {POST_COMPACT_ROTATE_FILL_PCT:.0f}%"
                if fill_pct is not None
                else "compactions=1"
            )
        else:
            warn_reasons.append("compactions=1 (recently compacted)")

    if user_turns >= ROTATE_USER_TURNS:
        rotate_reasons.append(f"user_turns={user_turns} >= {ROTATE_USER_TURNS}")
    elif user_turns >= WARN_USER_TURNS:
        warn_reasons.append(f"user_turns={user_turns} >= {WARN_USER_TURNS}")

    if planner_steps >= ROTATE_PLANNER_STEPS:
        rotate_reasons.append(f"planner_steps={planner_steps} >= {ROTATE_PLANNER_STEPS}")
    elif planner_steps >= WARN_PLANNER_STEPS:
        warn_reasons.append(f"planner_steps={planner_steps} >= {WARN_PLANNER_STEPS}")

    if rotate_reasons:
        return "rotate_recommended", rotate_reasons
    if warn_reasons:
        return "warn", warn_reasons
    return "ok", []


def analyze_transcript(
    transcript_path: Path | None,
    runtime: str,
    *,
    conversation_id: str | None = None,
    window_override: int | None = None,
) -> dict[str, Any]:
    raw_model: str | None = None
    explicit_effort: str | None = None
    current_tokens: int | None = None
    peak_tokens = 0
    compaction_count = 0
    user_turns = 0
    planner_steps = 0
    total_lines = 0
    transcript_bytes = 0
    detected_window: int | None = None

    if transcript_path is not None and transcript_path.is_file():
        transcript_bytes = transcript_path.stat().st_size
        with transcript_path.open("r", encoding="utf-8", errors="replace") as fh:
            for line in fh:
                total_lines += 1
                line = line.strip()
                if not line:
                    continue
                try:
                    obj = json.loads(line)
                except json.JSONDecodeError:
                    continue
                if not isinstance(obj, dict):
                    continue

                if runtime in ("antigravity", "gemini"):
                    entry_type = obj.get("type")
                    if obj.get("model"):
                        raw_model = str(obj["model"])
                    if entry_type == "PLANNER_RESPONSE":
                        planner_steps += 1
                        prompt_toks = _safe_int(obj.get("input_tokens")) + _safe_int(obj.get("cache_read_tokens"))
                        if prompt_toks > 0:
                            current_tokens = prompt_toks
                            if prompt_toks > peak_tokens:
                                peak_tokens = prompt_toks
                    elif entry_type == "CHECKPOINT":
                        compaction_count += 1
                    elif entry_type == "USER_INPUT":
                        user_turns += 1

                elif runtime == "claude":
                    entry_type = obj.get("type")
                    subtype = obj.get("subtype")
                    if subtype == "compact_boundary" or entry_type == "summary":
                        compaction_count += 1
                    if entry_type == "user" and not obj.get("isMeta"):
                        user_turns += 1
                    msg = obj.get("message") if isinstance(obj.get("message"), dict) else {}
                    if msg.get("model"):
                        raw_model = str(msg["model"])
                    usage = msg.get("usage") if isinstance(msg.get("usage"), dict) else None
                    if entry_type == "assistant" or usage:
                        if entry_type == "assistant":
                            planner_steps += 1
                        if usage:
                            prompt_toks = (
                                _safe_int(usage.get("input_tokens"))
                                + _safe_int(usage.get("cache_read_input_tokens"))
                                + _safe_int(usage.get("cache_creation_input_tokens"))
                            )
                            if prompt_toks > 0:
                                current_tokens = prompt_toks
                                if prompt_toks > peak_tokens:
                                    peak_tokens = prompt_toks

                elif runtime == "codex":
                    entry_type = obj.get("type")
                    payload = obj.get("payload") if isinstance(obj.get("payload"), dict) else {}
                    if entry_type in ("turn_context", "session_meta"):
                        if payload.get("model"):
                            raw_model = str(payload["model"])
                        effort_val = payload.get("effort") or payload.get("reasoning_effort")
                        if isinstance(effort_val, str) and effort_val.strip():
                            explicit_effort = effort_val.strip().lower()
                    elif entry_type == "compacted":
                        compaction_count += 1
                    elif entry_type == "event_msg":
                        ev_type = payload.get("type")
                        if ev_type == "user_message":
                            user_turns += 1
                        elif ev_type == "context_compacted":
                            compaction_count += 1
                        elif ev_type == "token_count":
                            planner_steps += 1
                            info = payload.get("info") if isinstance(payload.get("info"), dict) else {}
                            if _safe_int(info.get("model_context_window")) > 0:
                                detected_window = _safe_int(info.get("model_context_window"))
                            usage = info.get("last_token_usage") if isinstance(info.get("last_token_usage"), dict) else None
                            if usage:
                                prompt_toks = _safe_int(usage.get("input_tokens")) + _safe_int(usage.get("cached_input_tokens"))
                                if prompt_toks == 0:
                                    prompt_toks = _safe_int(usage.get("total_tokens"))
                                if prompt_toks > 0:
                                    current_tokens = prompt_toks
                                    if prompt_toks > peak_tokens:
                                        peak_tokens = prompt_toks

    model, parsed_effort = parse_model_and_effort(raw_model, runtime)
    effort = explicit_effort or parsed_effort

    if window_override and window_override > 0:
        context_window = window_override
    elif detected_window and detected_window > 0:
        context_window = detected_window
    elif runtime == "claude" and model and "1m" in model.lower():
        context_window = 1_000_000
    else:
        context_window = DEFAULT_WINDOWS.get(runtime, 512_000)

    fill_pct = (
        round((current_tokens / context_window) * 100.0, 1)
        if current_tokens is not None and context_window > 0
        else None
    )
    has_data = transcript_path is not None and (total_lines > 0)
    status, reasons = _classify_health(
        fill_pct=fill_pct,
        compaction_count=compaction_count,
        user_turns=user_turns,
        planner_steps=planner_steps,
        has_data=has_data,
    )

    orca_session_id = os.environ.get("ORCA_AGENT_SESSION_ID") or None
    terminal_handle = os.environ.get("ORCA_TERMINAL_HANDLE") or None
    reply_to: str | None = None
    if orca_session_id:
        reply_to = (
            orca_session_id
            if orca_session_id.startswith("orca_session_id:")
            else f"orca_session_id:{orca_session_id}"
        )
    elif terminal_handle:
        reply_to = terminal_handle

    return {
        "agent": runtime,
        "raw_model": raw_model,
        "model": model,
        "effort": effort,
        "conversation_id": conversation_id,
        "orca_session_id": orca_session_id,
        "reply_to": reply_to,
        "transcript_path": str(transcript_path) if transcript_path else None,
        "transcript_bytes": transcript_bytes,
        "total_lines": total_lines,
        "current_context_tokens": current_tokens,
        "peak_context_tokens": peak_tokens if peak_tokens > 0 else None,
        "context_window_tokens": context_window,
        "fill_pct": fill_pct,
        "compaction_count": compaction_count,
        "user_turns": user_turns,
        "planner_steps": planner_steps,
        "status": status,
        "reasons": reasons,
    }


def format_human(report: dict[str, Any]) -> str:
    tokens = report.get("current_context_tokens")
    window = report.get("context_window_tokens")
    fill = report.get("fill_pct")
    tok_str = (
        f"{tokens:,} / {window:,} ({fill:.1f}%)"
        if tokens is not None and window
        else "unknown"
    )
    model_str = report.get("model") or "unknown"
    effort_str = report.get("effort") or "default"
    reasons = ", ".join(report.get("reasons") or []) or "none"
    lines = [
        f"Context Budget Status : {report['status'].upper()}",
        f"Agent / Model / Effort: {report['agent']} / {model_str} / {effort_str}",
        f"Context Fill          : {tok_str}",
        f"Compactions           : {report['compaction_count']}",
        f"User Turns / Steps    : {report['user_turns']} turns / {report['planner_steps']} planner steps",
        f"Triggers              : {reasons}",
    ]
    if report["status"] == "rotate_recommended":
        lines.append(
            "Recommendation        : Finish the current logical block, propose an orchestrator handoff to the founder, "
            "and after receiving explicit OK run scripts/orchestrator-handoff.py --approved-by-owner."
        )
    elif report["status"] == "warn":
        lines.append(
            "Recommendation        : Context is growing; plan to propose a handoff at the next logical block boundary."
        )
    return "\n".join(lines)


def run_self_test() -> int:
    # 1. Model + effort parsing
    assert parse_model_and_effort("gemini-4-neon-xhigh", "antigravity") == ("gemini-4-neon", "xhigh")
    assert parse_model_and_effort("gemini-4-neon-high", "antigravity") == ("gemini-4-neon", "high")
    assert parse_model_and_effort("gemini-4-hydrogen-tiered-high", "antigravity") == ("gemini-4-hydrogen", "high")
    assert parse_model_and_effort("gemini-4-neon", "antigravity") == ("gemini-4-neon", None)
    assert parse_model_and_effort("claude-opus-5-5", "claude") == ("claude-opus-5-5", None)

    with tempfile.TemporaryDirectory(prefix="ctx-budget-test-") as tmp:
        tmp_dir = Path(tmp)

        # 2. Healthy Antigravity session
        ag_ok = tmp_dir / "ag_ok.jsonl"
        ag_ok.write_text(
            "\n".join([
                json.dumps({"type": "USER_INPUT", "step_index": 1}),
                json.dumps({
                    "type": "PLANNER_RESPONSE",
                    "model": "gemini-4-neon-high",
                    "input_tokens": 3_000,
                    "cache_read_tokens": 120_000,
                    "output_tokens": 400,
                }),
            ]) + "\n",
            encoding="utf-8",
        )
        r_ok = analyze_transcript(ag_ok, "antigravity")
        assert r_ok["status"] == "ok", r_ok
        assert r_ok["model"] == "gemini-4-neon" and r_ok["effort"] == "high"
        assert r_ok["current_context_tokens"] == 123_000

        # 3. High-fill Antigravity session (>= 70%) -> rotate_recommended
        ag_rot = tmp_dir / "ag_rot.jsonl"
        ag_rot.write_text(
            "\n".join([
                json.dumps({"type": "USER_INPUT"}),
                json.dumps({
                    "type": "PLANNER_RESPONSE",
                    "model": "gemini-4-neon-xhigh",
                    "input_tokens": 5_000,
                    "cache_read_tokens": 370_000,
                }),
            ]) + "\n",
            encoding="utf-8",
        )
        r_rot = analyze_transcript(ag_rot, "antigravity")
        assert r_rot["status"] == "rotate_recommended", r_rot
        assert r_rot["effort"] == "xhigh"
        assert r_rot["fill_pct"] and r_rot["fill_pct"] >= 70.0

        # 4. Compacted once + low current fill -> warn; compacted twice -> rotate_recommended
        ag_cp1 = tmp_dir / "ag_cp1.jsonl"
        ag_cp1.write_text(
            "\n".join([
                json.dumps({"type": "CHECKPOINT"}),
                json.dumps({
                    "type": "PLANNER_RESPONSE",
                    "model": "gemini-4-neon-high",
                    "input_tokens": 2_000,
                    "cache_read_tokens": 80_000,
                }),
            ]) + "\n",
            encoding="utf-8",
        )
        assert analyze_transcript(ag_cp1, "antigravity")["status"] == "warn"

        ag_cp2 = tmp_dir / "ag_cp2.jsonl"
        ag_cp2.write_text(
            "\n".join([
                json.dumps({"type": "CHECKPOINT"}),
                json.dumps({"type": "CHECKPOINT"}),
                json.dumps({
                    "type": "PLANNER_RESPONSE",
                    "model": "gemini-4-neon-high",
                    "input_tokens": 2_000,
                    "cache_read_tokens": 80_000,
                }),
            ]) + "\n",
            encoding="utf-8",
        )
        assert analyze_transcript(ag_cp2, "antigravity")["status"] == "rotate_recommended"

        # 5. Claude Code transcript
        cl = tmp_dir / "claude.jsonl"
        cl.write_text(
            "\n".join([
                json.dumps({"type": "user", "message": {"role": "user", "content": "hi"}}),
                json.dumps({
                    "type": "assistant",
                    "message": {
                        "model": "claude-opus-5-5",
                        "usage": {"input_tokens": 4_000, "cache_read_input_tokens": 145_000},
                    },
                }),
            ]) + "\n",
            encoding="utf-8",
        )
        r_cl = analyze_transcript(cl, "claude")
        assert r_cl["status"] == "rotate_recommended", r_cl
        assert r_cl["model"] == "claude-opus-5-5" and r_cl["current_context_tokens"] == 149_000

        # 6. Codex rollout transcript
        cx = tmp_dir / "codex.jsonl"
        cx.write_text(
            "\n".join([
                json.dumps({"type": "turn_context", "payload": {"model": "gpt-6.2-sol", "effort": "high"}}),
                json.dumps({"type": "event_msg", "payload": {"type": "user_message"}}),
                json.dumps({
                    "type": "event_msg",
                    "payload": {
                        "type": "token_count",
                        "info": {
                            "model_context_window": 272_000,
                            "last_token_usage": {"input_tokens": 10_000, "cached_input_tokens": 150_000},
                        },
                    },
                }),
            ]) + "\n",
            encoding="utf-8",
        )
        r_cx = analyze_transcript(cx, "codex")
        assert r_cx["status"] == "warn", r_cx
        assert r_cx["model"] == "gpt-6.2-sol" and r_cx["effort"] == "high"

    print("context-budget self-test: PASS (6 cases)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Inspect active orchestrator context budget & session parameters")
    parser.add_argument("--json", action="store_true", help="Output machine-readable JSON")
    parser.add_argument("--transcript", help="Explicit path to a session transcript JSONL")
    parser.add_argument("--runtime", choices=["antigravity", "claude", "codex", "gemini"], help="Override runtime")
    parser.add_argument("--window", type=int, help="Override context window size in tokens")
    parser.add_argument("--self-test", action="store_true", help="Run built-in unit tests")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    runtime, tp, conv_id = locate_transcript(args.transcript, args.runtime)
    report = analyze_transcript(tp, runtime, conversation_id=conv_id, window_override=args.window)

    if args.json:
        sys.stdout.write(json.dumps(report, ensure_ascii=False, indent=2) + "\n")
    else:
        sys.stdout.write(format_human(report) + "\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
