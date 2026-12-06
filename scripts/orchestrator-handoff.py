#!/usr/bin/env python3
"""Owner-approved successor orchestrator launcher with automatic Decisions connect.

Launches a fresh orchestrator session in Orca inheriting the current orchestrator's
exact agent, model, and reasoning effort, automatically connects the new session to
the Orca Decisions panel (`local.decisions`), renames the chat tab cleanly, syncs
`origin/main`, and delivers a single clean initial turn containing both the Decisions
`replyTo` activation banner and the structured handoff brief.

Safety gate:
  Refuses to spawn a session unless `--approved-by-owner` is passed (or `--dry-run`
  is used to preview parameters before asking the founder for approval).
"""

from __future__ import annotations

import argparse
import importlib.util
import json
import os
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path
from typing import Any, Callable

REPO_ROOT = Path(__file__).resolve().parents[1]
CONTEXT_BUDGET_PATH = REPO_ROOT / "scripts" / "context-budget.py"
SYNC_MAIN_SCRIPT = REPO_ROOT / "scripts" / "sync-main.sh"
UUID_RE = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", re.IGNORECASE)


def _load_context_budget_module() -> Any:
    spec = importlib.util.spec_from_file_location("traverse_context_budget", str(CONTEXT_BUDGET_PATH))
    if spec is None or spec.loader is None:
        raise RuntimeError(f"Unable to load {CONTEXT_BUDGET_PATH}")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def _default_runner(cmd: list[str], *, cwd: Path | None = None, timeout: int = 30) -> tuple[int, str, str]:
    proc = subprocess.run(
        cmd,
        cwd=str(cwd) if cwd else None,
        capture_output=True,
        text=True,
        timeout=timeout,
        check=False,
    )
    return proc.returncode, proc.stdout, proc.stderr


def _parse_json_safe(text: str) -> dict[str, Any] | None:
    text = text.strip()
    if not text:
        return None
    try:
        parsed = json.loads(text)
        return parsed if isinstance(parsed, dict) else None
    except json.JSONDecodeError:
        # Handle occasional leading/trailing log lines around a JSON object.
        start = text.find("{")
        end = text.rfind("}")
        if start != -1 and end > start:
            try:
                parsed = json.loads(text[start : end + 1])
                return parsed if isinstance(parsed, dict) else None
            except json.JSONDecodeError:
                return None
        return None


def normalize_chat_session_id(raw: str) -> str | None:
    """Normalize `orca_session_id:<uuid>`, `structured-agent-session-<uuid>[:pane]`, or `<uuid>` to `<uuid>`."""
    value = raw.strip()
    if not value:
        return None
    if value.startswith("orca_session_id:"):
        value = value[len("orca_session_id:") :]
    if value.startswith("structured-agent-session-"):
        value = value[len("structured-agent-session-") :]
    if ":" in value:
        value = value.split(":", 1)[0]
    match = UUID_RE.fullmatch(value)
    if match:
        return match.group(0).lower()
    if re.fullmatch(r"[A-Za-z0-9._:-]+", value) and not value.startswith("term_"):
        return value
    return None


def extract_launch_handle(payload: dict[str, Any]) -> tuple[str | None, str | None, str]:
    """Extract `(reply_to, raw_id, kind)` from `orca agent launch --json` output."""
    result = payload.get("result") if isinstance(payload.get("result"), dict) else payload
    if not isinstance(result, dict):
        return None, None, "unknown"

    outcome = result.get("outcome") if isinstance(result.get("outcome"), dict) else {}
    session = result.get("session") if isinstance(result.get("session"), dict) else {}
    chat = result.get("chat") if isinstance(result.get("chat"), dict) else {}
    terminal = result.get("terminal") if isinstance(result.get("terminal"), dict) else {}

    kind_hint = str(outcome.get("kind") or result.get("kind") or "").lower()
    containers = [outcome, session, chat, result, terminal]

    if kind_hint != "terminal":
        for container in containers:
            for key in ("orcaSessionId", "chatSessionId", "sessionId", "chatId"):
                val = container.get(key)
                if isinstance(val, str) and val.strip():
                    norm = normalize_chat_session_id(val)
                    if norm:
                        return f"orca_session_id:{norm}", norm, "chat"
        # Fallback: check `paneKey` like `structured-agent-session-<uuid>:<pane>`
        for container in containers:
            pk = container.get("paneKey")
            if isinstance(pk, str) and pk.startswith("structured-agent-session-"):
                norm = normalize_chat_session_id(pk)
                if norm:
                    return f"orca_session_id:{norm}", norm, "chat"

    for container in containers:
        for key in ("terminalId", "terminalHandle", "handle"):
            val = container.get(key)
            if isinstance(val, str) and val.strip().startswith("term_"):
                handle = val.strip()
                return handle, handle, "terminal"

    # Last resort: generic `id` field
    for container in (outcome, session, chat, result):
        val = container.get("id")
        if isinstance(val, str) and val.strip():
            if val.strip().startswith("term_"):
                return val.strip(), val.strip(), "terminal"
            norm = normalize_chat_session_id(val)
            if norm and kind_hint == "chat":
                return f"orca_session_id:{norm}", norm, "chat"

    return None, None, kind_hint or "unknown"


def resolve_model_and_effort(
    *,
    agent: str,
    desired_model: str | None,
    desired_effort: str | None,
    models_catalog: list[dict[str, Any]] | None,
) -> tuple[str | None, str | None, list[str]]:
    """Validate `(model, effort)` against Orca's live model catalog with safe fallback."""
    warnings: list[str] = []
    if not models_catalog:
        if desired_effort and not desired_model:
            warnings.append("effort_dropped_without_model")
            return None, None, warnings
        return desired_model, desired_effort, warnings

    by_id = {str(m.get("id")): m for m in models_catalog if isinstance(m, dict) and m.get("id")}
    selected_entry: dict[str, Any] | None = None

    if desired_model and desired_model in by_id:
        selected_entry = by_id[desired_model]
    else:
        if desired_model:
            warnings.append(f"model '{desired_model}' not in {agent} catalog; using default")
        selected_entry = next((m for m in models_catalog if isinstance(m, dict) and m.get("isDefault")), None)
        if selected_entry is None and models_catalog:
            selected_entry = models_catalog[0]

    if not selected_entry or not selected_entry.get("id"):
        return desired_model, (desired_effort if desired_model else None), warnings

    model_id = str(selected_entry["id"])
    supported_efforts = [
        str(e.get("value")).lower()
        for e in (selected_entry.get("efforts") or [])
        if isinstance(e, dict) and e.get("value")
    ]
    default_effort = (
        str(selected_entry["defaultEffort"]).lower()
        if selected_entry.get("defaultEffort")
        else None
    )

    if desired_effort:
        norm_effort = desired_effort.strip().lower()
        if not supported_efforts or norm_effort in supported_efforts:
            return model_id, norm_effort, warnings
        warnings.append(
            f"effort '{norm_effort}' unsupported for {model_id} (supported: {supported_efforts}); "
            f"falling back to '{default_effort}'"
        )
        return model_id, default_effort, warnings

    return model_id, default_effort, warnings


def build_successor_prompt(
    *,
    handoff_body: str,
    title: str,
    agent: str,
    model: str | None,
    effort: str | None,
    worktree_id: str | None,
    reply_to: str | None,
    connected_prompt: str | None,
    decisions_pending: bool = False,
) -> str:
    sections: list[str] = []
    if connected_prompt:
        sections.append(connected_prompt.strip())

    if connected_prompt:
        decisions_line = "подключена (`local.decisions`)"
    elif decisions_pending:
        decisions_line = "подключается автоматически сразу после старта (`local.decisions`)"
    else:
        decisions_line = "НЕ подключена автоматически — задавай вопросы в чате и напомни основателю включить Decisions"

    params_lines = [
        f"# Эстафета оркестратора: {title}",
        "",
        "Ты — новый агент-оркестратор проекта **TraVerse**, запущенный по подтверждённому основателем переключению контекста.",
        "",
        "## Параметры текущей сессии",
        f"- **Agent**: `{agent}`",
        f"- **Model**: `{model or 'default'}`",
        f"- **Effort**: `{effort or 'default'}`",
        f"- **Worktree**: `{worktree_id or 'current'}`",
        f"- **Session handle (`replyTo`)**: `{reply_to or 'unknown'}`",
        f"- **Decisions panel**: {decisions_line}",
        "",
        "## Обязательный старт оркестратора",
        "1. Прочитай `AGENTS.md` и `docs/agents/orchestration.md` (а также `PRODUCT.md` / `CONTEXT.md`, если следующий блок касается продукта или архитектуры).",
        "2. Перед запуском любых новых воркеров выполни `./scripts/sync-main.sh --force-fetch`, чтобы ветвиться от самого свежего `origin/main`.",
        "3. Все вопросы и согласования основателю направляй в панель **Decisions** (`orca-decisions ask` с твоим `replyTo` выше), **и сразу дублируй компактной карточкой в чат** (`📌 D-n · заголовок`, 1–2 предложения сути + варианты `A/B/...`), чтобы их было удобно читать и отвечать с телефона в Orca Mobile. Если основатель ответил прямо в чате — прими ответ и закрой тикет в Decisions через `orca-decisions withdraw --args '{\"id\":\"D-n\",\"reason\":\"Отвечено в чате: ...\"}' --json`.",
        "4. Следи за бюджетом собственного контекста (`python3 scripts/context-budget.py`) и после завершения логического блока задач (или при росте контекста / смене фазы) предложи основателю передачу эстафеты новому оркестратору по скиллу `orchestrator-handoff`.",
        "",
        "---",
        "",
        handoff_body.strip(),
    ]
    sections.append("\n".join(params_lines))
    return "\n\n".join(sections).strip() + "\n"


def execute_handoff(
    *,
    title: str,
    handoff_body: str,
    approved_by_owner: bool,
    dry_run: bool = False,
    agent_override: str | None = None,
    model_override: str | None = None,
    effort_override: str | None = None,
    worktree_override: str | None = None,
    surface: str = "chat",
    environment: str = "local",
    enable_decisions: bool = True,
    open_decisions_panel: bool = True,
    focus: bool = True,
    sync_main: bool = True,
    transcript_override: str | None = None,
    runner: Callable[..., tuple[int, str, str]] = _default_runner,
    sleep_fn: Callable[[float], None] = time.sleep,
) -> dict[str, Any]:
    if not dry_run and not approved_by_owner:
        raise PermissionError(
            "Refusing to launch a successor orchestrator without explicit founder approval. "
            "Ask the founder first (via Decisions if connected, or chat) and re-run with --approved-by-owner."
        )

    cb = _load_context_budget_module()
    detected_runtime, tp, conv_id = cb.locate_transcript(transcript_override, agent_override)
    ctx_report = cb.analyze_transcript(tp, detected_runtime, conversation_id=conv_id)

    agent = agent_override or ctx_report.get("agent") or "antigravity"
    desired_model = model_override or ctx_report.get("model")
    desired_effort = effort_override or ctx_report.get("effort")

    warnings: list[str] = []

    # 1. Inspect Orca model catalog for this agent
    models_catalog: list[dict[str, Any]] | None = None
    rc_m, out_m, _ = runner(
        ["orca", "agent", "models", "--agent", agent, "--environment", environment, "--json"],
        cwd=REPO_ROOT,
        timeout=15,
    )
    if rc_m == 0:
        parsed_m = _parse_json_safe(out_m)
        if parsed_m and parsed_m.get("ok") and isinstance(parsed_m.get("result", {}).get("models"), list):
            models_catalog = parsed_m["result"]["models"]
    else:
        warnings.append("orca_agent_models_unavailable")

    model, effort, model_warnings = resolve_model_and_effort(
        agent=agent,
        desired_model=desired_model,
        desired_effort=desired_effort,
        models_catalog=models_catalog,
    )
    warnings.extend(model_warnings)

    # 2. Resolve worktree selector
    worktree_id = worktree_override
    if not worktree_id:
        rc_w, out_w, err_w = runner(
            ["orca", "worktree", "current", "--environment", environment, "--json"],
            cwd=REPO_ROOT,
            timeout=15,
        )
        parsed_w = _parse_json_safe(out_w) if rc_w == 0 else None
        wt_obj = (parsed_w or {}).get("result", {}).get("worktree") if parsed_w else None
        if isinstance(wt_obj, dict) and wt_obj.get("id"):
            worktree_id = str(wt_obj["id"])
        else:
            worktree_id = "current"
            warnings.append(f"worktree_current_fallback: {(err_w or out_w).strip()[:120]}")

    # 3. Build planned launch command
    launch_cmd = [
        "orca",
        "agent",
        "launch",
        "--environment",
        environment,
        "--agent",
        agent,
        "--worktree",
        worktree_id,
        "--surface",
        surface,
    ]
    if model:
        launch_cmd.extend(["--model", model])
        if effort:
            launch_cmd.extend(["--effort", effort])
    if focus:
        launch_cmd.append("--focus")
    launch_cmd.append("--json")

    if dry_run:
        preview_prompt = build_successor_prompt(
            handoff_body=handoff_body,
            title=title,
            agent=agent,
            model=model,
            effort=effort,
            worktree_id=worktree_id,
            reply_to="orca_session_id:<new-session-id>",
            connected_prompt=(
                "[Decisions] This session is now connected to my Decisions panel (local.decisions). "
                "Your replyTo handle for this session is: orca_session_id:<new-session-id>"
                if enable_decisions
                else None
            ),
        )
        return {
            "ok": True,
            "dryRun": True,
            "title": title,
            "agent": agent,
            "model": model,
            "effort": effort,
            "worktreeId": worktree_id,
            "surface": surface,
            "decisionsRequested": enable_decisions,
            "focus": focus,
            "syncMain": sync_main,
            "launchCommand": launch_cmd,
            "sourceContext": {
                "status": ctx_report.get("status"),
                "fill_pct": ctx_report.get("fill_pct"),
                "compaction_count": ctx_report.get("compaction_count"),
                "user_turns": ctx_report.get("user_turns"),
                "planner_steps": ctx_report.get("planner_steps"),
            },
            "promptPreviewChars": len(preview_prompt),
            "warnings": warnings,
        }

    # 4. Sync origin/main before spawning so the successor starts on the latest harness
    main_sync_result: dict[str, Any] | None = None
    if sync_main and SYNC_MAIN_SCRIPT.is_file():
        rc_s, out_s, err_s = runner(
            ["bash", str(SYNC_MAIN_SCRIPT), "--force-fetch", "--json"],
            cwd=REPO_ROOT,
            timeout=25,
        )
        main_sync_result = _parse_json_safe(out_s) or {"rc": rc_s, "stderr": err_s.strip()[:200]}

    # 5. Launch fresh orchestrator session (idle first so Decisions connects before turn 1!)
    rc_l, out_l, err_l = runner(launch_cmd, cwd=REPO_ROOT, timeout=45)
    parsed_l = _parse_json_safe(out_l)
    if rc_l != 0 or not parsed_l or parsed_l.get("ok") is False:
        raise RuntimeError(
            f"orca agent launch failed (exit={rc_l}): {(out_l or err_l).strip()[:400]}"
        )

    reply_to, raw_session_id, actual_kind = extract_launch_handle(parsed_l)
    if not reply_to or not raw_session_id:
        raise RuntimeError(
            f"Could not extract session handle from orca agent launch output: {json.dumps(parsed_l)[:400]}"
        )

    # 6. Rename chat tab cleanly (best-effort)
    renamed = False
    if actual_kind == "chat" and title:
        for session_arg in (raw_session_id, reply_to):
            rc_r, _, _ = runner(
                [
                    "orca",
                    "chat",
                    "rename",
                    "--environment",
                    environment,
                    "--session",
                    session_arg,
                    "--name",
                    title,
                    "--json",
                ],
                cwd=REPO_ROOT,
                timeout=15,
            )
            if rc_r == 0:
                renamed = True
                break
        if not renamed:
            warnings.append("chat_rename_failed")

    # 7. Connect the new orchestrator to Orca Decisions panel (`local.decisions`).
    # Fast path: connect while idle with `notify: false` and embed the exact banner into turn 1.
    # Fallback: if Orca only indexes the chat in `orca agent list` after its first message,
    # deliver the handoff prompt first and then connect with `notify: true`.
    decisions_connected = False
    decisions_panel_opened = False
    connected_prompt: str | None = None
    decisions_bin = shutil.which("orca-decisions") or str(Path.home() / ".local" / "bin" / "orca-decisions")
    deferred_decisions_connect = False
    last_decisions_err = ""

    if enable_decisions:
        connect_payload_embedded = json.dumps(
            {
                "terminalId": reply_to,
                "worktreeId": worktree_id,
                "notify": False,
            }
        )
        for attempt in range(3):
            rc_c, out_c, err_c = runner(
                [decisions_bin, "connect", "--json", "--args", connect_payload_embedded],
                cwd=REPO_ROOT,
                timeout=15,
            )
            parsed_c = _parse_json_safe(out_c)
            if rc_c == 0 and parsed_c and parsed_c.get("connected") is True:
                decisions_connected = True
                cp = parsed_c.get("connectedPrompt")
                if isinstance(cp, str) and cp.strip():
                    connected_prompt = cp.strip()
                break
            last_decisions_err = (out_c or err_c).strip()[:200]
            if attempt < 2:
                sleep_fn(0.5)

        if not decisions_connected:
            deferred_decisions_connect = True

        if open_decisions_panel:
            rc_p, _, _ = runner(
                ["orca", "plugin", "open", "local.decisions", "--json"],
                cwd=REPO_ROOT,
                timeout=15,
            )
            decisions_panel_opened = rc_p == 0

    # 8. Deliver unified initial prompt (Decisions banner + handoff brief)
    final_prompt = build_successor_prompt(
        handoff_body=handoff_body,
        title=title,
        agent=agent,
        model=model,
        effort=effort,
        worktree_id=worktree_id,
        reply_to=reply_to,
        connected_prompt=connected_prompt,
        decisions_pending=deferred_decisions_connect,
    )

    prompt_delivered = False
    send_receipt: dict[str, Any] | None = None
    if actual_kind == "chat":
        rc_send, out_send, err_send = runner(
            [
                "orca",
                "agent",
                "send",
                reply_to,
                final_prompt,
                "--environment",
                environment,
                "--json",
            ],
            cwd=REPO_ROOT,
            timeout=30,
        )
        send_receipt = _parse_json_safe(out_send)
        if rc_send != 0 or (send_receipt and send_receipt.get("ok") is False):
            raise RuntimeError(
                f"orca agent send failed after launch (session={reply_to}, exit={rc_send}): "
                f"{(out_send or err_send).strip()[:400]}"
            )
        prompt_delivered = True
    elif actual_kind == "terminal":
        rc_send, out_send, err_send = runner(
            [
                "orca",
                "terminal",
                "send",
                "--environment",
                environment,
                "--terminal",
                reply_to,
                "--text",
                final_prompt,
                "--enter",
                "--json",
            ],
            cwd=REPO_ROOT,
            timeout=30,
        )
        send_receipt = _parse_json_safe(out_send)
        if rc_send != 0:
            raise RuntimeError(
                f"orca terminal send failed after launch (terminal={reply_to}, exit={rc_send}): "
                f"{(out_send or err_send).strip()[:400]}"
            )
        prompt_delivered = True

    # 9. Post-send Decisions connect fallback (if idle chat wasn't indexed before turn 1)
    if enable_decisions and deferred_decisions_connect:
        connect_payload_notify = json.dumps(
            {
                "terminalId": reply_to,
                "worktreeId": worktree_id,
                "notify": True,
            }
        )
        for attempt in range(6):
            rc_c, out_c, err_c = runner(
                [decisions_bin, "connect", "--json", "--args", connect_payload_notify],
                cwd=REPO_ROOT,
                timeout=20,
            )
            parsed_c = _parse_json_safe(out_c)
            if rc_c == 0 and parsed_c and parsed_c.get("connected") is True:
                decisions_connected = True
                break
            last_decisions_err = (out_c or err_c).strip()[:200]
            if attempt < 5:
                sleep_fn(1.0)
        if not decisions_connected:
            warnings.append(f"decisions_connect_failed: {last_decisions_err}")

    return {
        "ok": True,
        "dryRun": False,
        "title": title,
        "agent": agent,
        "model": model,
        "effort": effort,
        "worktreeId": worktree_id,
        "surface": actual_kind,
        "orcaSessionId": raw_session_id,
        "replyTo": reply_to,
        "renamed": renamed,
        "decisionsConnected": decisions_connected,
        "decisionsPanelOpened": decisions_panel_opened,
        "promptDelivered": prompt_delivered,
        "mainSync": main_sync_result,
        "sendReceipt": send_receipt,
        "warnings": warnings,
    }


def run_self_test() -> int:
    # 1. Handle extraction across Orca JSON shapes
    u = "d24b4c0f-5524-46a6-a209-f64f0b03b7a9"
    assert extract_launch_handle({"ok": True, "result": {"orcaSessionId": u}}) == (f"orca_session_id:{u}", u, "chat")
    assert extract_launch_handle({
        "ok": True,
        "result": {"outcome": {"kind": "chat", "sessionId": f"structured-agent-session-{u}"}},
    }) == (f"orca_session_id:{u}", u, "chat")
    assert extract_launch_handle({
        "ok": True,
        "result": {"paneKey": f"structured-agent-session-{u}:dbc7431d-a437-44c7-a1ec-0e73fb4f8feb"},
    }) == (f"orca_session_id:{u}", u, "chat")
    assert extract_launch_handle({
        "ok": True,
        "result": {"outcome": {"kind": "terminal", "terminalId": "term_abc123"}},
    }) == ("term_abc123", "term_abc123", "terminal")

    # 2. Model & effort validation against catalog
    catalog = [
        {
            "id": "gemini-4-neon",
            "isDefault": True,
            "defaultEffort": "high",
            "efforts": [{"value": "low"}, {"value": "medium"}, {"value": "high"}, {"value": "xhigh"}],
        },
        {
            "id": "gemini-4-carbon",
            "isDefault": False,
            "defaultEffort": "medium",
            "efforts": [{"value": "low"}, {"value": "medium"}, {"value": "high"}],
        },
    ]
    assert resolve_model_and_effort(
        agent="antigravity", desired_model="gemini-4-neon", desired_effort="xhigh", models_catalog=catalog
    ) == ("gemini-4-neon", "xhigh", [])
    m_fb, e_fb, w_fb = resolve_model_and_effort(
        agent="antigravity", desired_model="gemini-4-carbon", desired_effort="xhigh", models_catalog=catalog
    )
    assert (m_fb, e_fb) == ("gemini-4-carbon", "medium") and len(w_fb) == 1

    # 3. Safety gate: refuse without --approved-by-owner
    blocked = False
    try:
        execute_handoff(
            title="Test",
            handoff_body="Body",
            approved_by_owner=False,
            dry_run=False,
        )
    except PermissionError:
        blocked = True
    assert blocked, "Expected PermissionError without --approved-by-owner"

    # 4. Full mocked end-to-end launch + rename + Decisions connect (with retry) + open panel + send
    calls: list[list[str]] = []
    connect_attempts = {"n": 0}

    def fake_runner(cmd: list[str], *, cwd: Path | None = None, timeout: int = 30) -> tuple[int, str, str]:
        calls.append(cmd)
        if cmd[:3] == ["orca", "agent", "models"]:
            return 0, json.dumps({"ok": True, "result": {"models": catalog}}), ""
        if cmd[:3] == ["orca", "worktree", "current"]:
            return 0, json.dumps({"ok": True, "result": {"worktree": {"id": "repo::/tmp/ws"}}}), ""
        if len(cmd) >= 2 and cmd[1].endswith("sync-main.sh"):
            return 0, json.dumps({"branch": "main", "updated": False, "behind": 0}), ""
        if cmd[:3] == ["orca", "agent", "launch"]:
            assert "--prompt" not in cmd, "Chat launch must connect Decisions before sending turn 1"
            assert "--model" in cmd and "gemini-4-neon" in cmd
            assert "--effort" in cmd and "xhigh" in cmd
            return 0, json.dumps({"ok": True, "result": {"outcome": {"kind": "chat", "orcaSessionId": u}}}), ""
        if cmd[:3] == ["orca", "chat", "rename"]:
            return 0, json.dumps({"ok": True}), ""
        if len(cmd) >= 2 and cmd[1] == "connect":
            connect_attempts["n"] += 1
            if connect_attempts["n"] == 1:
                return 1, json.dumps({"ok": False, "code": "DECISIONS_NO_AGENT"}), ""
            return 0, json.dumps({
                "connected": True,
                "delivery": {"state": "embedded"},
                "connectedPrompt": f"[Decisions] This session is now connected. Your replyTo handle for this session is: orca_session_id:{u}",
            }), ""
        if cmd[:3] == ["orca", "plugin", "open"]:
            return 0, json.dumps({"ok": True}), ""
        if cmd[:3] == ["orca", "agent", "send"]:
            assert cmd[3] == f"orca_session_id:{u}"
            assert f"Your replyTo handle for this session is: orca_session_id:{u}" in cmd[4]
            assert "Next milestone: Stage 2" in cmd[4]
            return 0, json.dumps({"ok": True, "result": {"requestId": "req_1"}}), ""
        raise AssertionError(f"Unexpected command: {cmd}")

    res = execute_handoff(
        title="Оркестратор: Stage 2",
        handoff_body="Next milestone: Stage 2",
        approved_by_owner=True,
        agent_override="antigravity",
        model_override="gemini-4-neon",
        effort_override="xhigh",
        runner=fake_runner,
        sleep_fn=lambda _: None,
    )
    assert res["ok"] is True
    assert res["replyTo"] == f"orca_session_id:{u}"
    assert res["renamed"] is True
    assert res["decisionsConnected"] is True
    assert res["decisionsPanelOpened"] is True
    assert res["promptDelivered"] is True
    assert connect_attempts["n"] == 2

    # 5. Post-send Decisions connect fallback when idle chat is only indexed after turn 1
    sent_flag = {"sent": False}
    post_connect_notify = {"saw_notify_true": False}

    def deferred_runner(cmd: list[str], *, cwd: Path | None = None, timeout: int = 30) -> tuple[int, str, str]:
        if cmd[:3] == ["orca", "agent", "models"]:
            return 0, json.dumps({"ok": True, "result": {"models": catalog}}), ""
        if cmd[:3] == ["orca", "worktree", "current"]:
            return 0, json.dumps({"ok": True, "result": {"worktree": {"id": "repo::/tmp/ws"}}}), ""
        if len(cmd) >= 2 and cmd[1].endswith("sync-main.sh"):
            return 0, json.dumps({"branch": "main", "updated": False, "behind": 0}), ""
        if cmd[:3] == ["orca", "agent", "launch"]:
            return 0, json.dumps({"ok": True, "result": {"orcaSessionId": u}}), ""
        if cmd[:3] == ["orca", "chat", "rename"]:
            return 0, json.dumps({"ok": True}), ""
        if cmd[:3] == ["orca", "plugin", "open"]:
            return 0, json.dumps({"ok": True}), ""
        if cmd[:3] == ["orca", "agent", "send"]:
            sent_flag["sent"] = True
            return 0, json.dumps({"ok": True}), ""
        if len(cmd) >= 2 and cmd[1] == "connect":
            if not sent_flag["sent"]:
                return 1, json.dumps({"ok": False, "code": "DECISIONS_NO_AGENT"}), ""
            arg_obj = json.loads(cmd[-1])
            post_connect_notify["saw_notify_true"] = arg_obj.get("notify") is True
            return 0, json.dumps({"connected": True, "delivery": {"state": "delivered"}}), ""
        raise AssertionError(f"Unexpected command: {cmd}")

    res_fb = execute_handoff(
        title="Оркестратор: Fallback",
        handoff_body="Next task",
        approved_by_owner=True,
        agent_override="antigravity",
        model_override="gemini-4-neon",
        effort_override="high",
        runner=deferred_runner,
        sleep_fn=lambda _: None,
    )
    assert res_fb["decisionsConnected"] is True
    assert post_connect_notify["saw_notify_true"] is True

    print("orchestrator-handoff self-test: PASS (5 suites)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Launch a fresh successor orchestrator session (same model/effort, Decisions ON)"
    )
    parser.add_argument("--title", help="Human-readable chat tab title for the successor orchestrator")
    parser.add_argument("--handoff-file", help="Path to Markdown file with the handoff context & next tasks")
    parser.add_argument("--approved-by-owner", action="store_true", help="Required confirmation that the founder approved handoff")
    parser.add_argument("--dry-run", action="store_true", help="Preview resolved parameters & commands without launching")
    parser.add_argument("--agent", help="Override Orca agent id (default: auto-detected from current session)")
    parser.add_argument("--model", help="Override model id (default: auto-detected from current session)")
    parser.add_argument("--effort", help="Override reasoning effort (default: auto-detected from current session)")
    parser.add_argument("--worktree", help="Override worktree selector (default: current worktree ID)")
    parser.add_argument("--surface", choices=["chat", "terminal"], default="chat")
    parser.add_argument("--environment", default="local")
    parser.add_argument("--no-decisions", action="store_true", help="Skip connecting the new session to Decisions")
    parser.add_argument("--no-open-decisions-panel", action="store_true", help="Do not open the Decisions sidebar panel")
    parser.add_argument("--no-focus", action="store_true", help="Do not switch Orca focus to the new tab")
    parser.add_argument("--no-sync-main", action="store_true", help="Skip ./scripts/sync-main.sh --force-fetch before launch")
    parser.add_argument("--transcript", help="Explicit transcript path for parameter auto-detection")
    parser.add_argument("--json", action="store_true", help="Output JSON receipt")
    parser.add_argument("--self-test", action="store_true", help="Run built-in unit tests")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    if not args.title or not args.handoff_file:
        parser.error("--title and --handoff-file are required (unless using --self-test)")

    handoff_path = Path(args.handoff_file).expanduser()
    if not handoff_path.is_file():
        sys.stderr.write(f"ERROR: handoff file not found: {handoff_path}\n")
        return 2
    handoff_body = handoff_path.read_text(encoding="utf-8")
    if not handoff_body.strip():
        sys.stderr.write(f"ERROR: handoff file is empty: {handoff_path}\n")
        return 2

    try:
        receipt = execute_handoff(
            title=args.title,
            handoff_body=handoff_body,
            approved_by_owner=args.approved_by_owner,
            dry_run=args.dry_run,
            agent_override=args.agent,
            model_override=args.model,
            effort_override=args.effort,
            worktree_override=args.worktree,
            surface=args.surface,
            environment=args.environment,
            enable_decisions=not args.no_decisions,
            open_decisions_panel=not args.no_open_decisions_panel,
            focus=not args.no_focus,
            sync_main=not args.no_sync_main,
            transcript_override=args.transcript,
        )
    except PermissionError as exc:
        sys.stderr.write(f"BLOCKED: {exc}\n")
        return 2
    except Exception as exc:
        err_out = {"ok": False, "error": str(exc)}
        if args.json:
            sys.stdout.write(json.dumps(err_out, ensure_ascii=False, indent=2) + "\n")
        else:
            sys.stderr.write(f"ERROR: {exc}\n")
        return 1

    if args.json:
        sys.stdout.write(json.dumps(receipt, ensure_ascii=False, indent=2) + "\n")
    else:
        mode = "DRY-RUN" if receipt.get("dryRun") else "LAUNCHED"
        sys.stdout.write(
            f"[{mode}] {receipt['title']}\n"
            f"  Agent / Model / Effort : {receipt['agent']} / {receipt['model']} / {receipt['effort']}\n"
            f"  Worktree               : {receipt['worktreeId']}\n"
            f"  Session handle         : {receipt.get('replyTo', '(preview)')}\n"
            f"  Decisions connected    : {receipt.get('decisionsConnected', receipt.get('decisionsRequested'))}\n"
            f"  Prompt delivered       : {receipt.get('promptDelivered', False)}\n"
        )
        if receipt.get("warnings"):
            sys.stdout.write(f"  Warnings               : {', '.join(receipt['warnings'])}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
