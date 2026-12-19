---
name: orchestrator-handoff
description: Monitor an orchestrator session's context budget and perform an owner-approved handoff to a fresh Orca orchestrator session with the exact same agent, model, reasoning effort, and the Decisions panel enabled automatically. Use whenever an orchestrator finishes a logical block of tasks, receives a `[TraVerse Context Budget]` hook warning, notices context bloat/compaction, or is about to start a new phase whose context differs substantially.
---

# Orchestrator Context Hygiene & Owner-Approved Handoff

Keep orchestrator sessions crisp and high-signal: rotate to a fresh successor orchestrator **before** lossy auto-compaction degrades reasoning or stale context from a completed phase leaks into the next phase — **always with explicit founder approval first**, and **always connecting the new orchestrator to the Orca Decisions panel (`local.decisions`)**.

## 1. When to Check & Propose a Handoff

Run the live context inspector at every natural checkpoint (after completing a logical block, merging a worker batch, or before starting a new phase/epic) — and immediately when the cross-agent context-watch hook injects `[TraVerse Context Budget — WARN / ROTATE RECOMMENDED]`:

```bash
python3 scripts/context-budget.py
```

Propose a handoff to the founder when **either** condition holds:

1. **Quantitative trigger (`status == "rotate_recommended"`, or `"warn"` at a clean boundary)**:
   - Context window fill `>= 70%` (~360K/512K on Gemini Neon), or `>= 55%` right as a logical block ends;
   - `>= 1` context compaction (`CHECKPOINT`) already occurred;
   - `>= 30` user turns or `>= 140` planner steps in one orchestrator session.
2. **Qualitative / phase-shift trigger (even when `status == "ok"`)**:
   - A coherent block of tasks is complete (e.g., harness setup done → Stage 1 product grilling; Discovery done → Design-First Figma; Design approved → Implementation sprint) and the next block needs a substantially different working set of files, issues, or mental model.

**Never interrupt mid-flight**: finish the current atomic step (or let in-flight workers finish / record their exact IDs if still running), then propose the handoff cleanly.

## 2. Mandatory Human-in-the-Loop Gate (Ask First — Never Spawn Silently)

**NEVER spawn a successor orchestrator without the founder's explicit OK.**

1. Preview the exact inherited parameters first (read-only, launches nothing):
   ```bash
   python3 scripts/orchestrator-handoff.py \
     --title "<short Russian title for next block>" \
     --handoff-file /tmp/handoff-preview.md \
     --dry-run --json
   ```
2. Ask the founder for approval in **Russian**:
   - **If this session is connected to the Decisions panel (`local.decisions`)**: post a decision via `orca-decisions ask` (using `--args-file` for clean multiline JSON) **and mirror a compact 3–6 line card in chat** (so the founder can also read and approve straight from Orca Mobile):
     - `title`: `"Передать эстафету новому оркестратору (<следующий блок>)"`
     - `question`: concise summary of what was completed, current context metrics (fill %, compactions, turns), exact inherited parameters (`agent`, `model`, `effort`, Decisions = **ON**), and the exact next block of tasks to launch.
     - `options`: `["ОК, запускай нового оркестратора", "Нет, продолжаем в этой сессии"]`
     - If the founder approves directly in chat (e.g., from Orca Mobile), immediately close the open Decisions card via `orca-decisions withdraw --args '{"id":"D-n","reason":"Отвечено в чате: ОК"}' --json` before running the handoff.
   - **If this session is NOT connected to Decisions**: ask directly in chat with the same summary and wait for an explicit OK ("ОК", "Да", "запускай", etc.).
3. Wait for the founder's reply. If the founder declines, continue in the current session without launching anything.

## 3. Execute Handoff Immediately After Founder OK

Once the founder approves:

1. Write a concise, high-signal Russian handoff brief to a temporary file outside the repo working tree (e.g. `/tmp/traverse-handoff-<slug>.md` or your artifact scratch directory — **never commit temporary handoff files to git**, and **never use shell heredocs**):
   - **Что завершено в предыдущей сессии**: merged PRs / closed Issues / key commits / updated Figma sections.
   - **Текущее состояние репозитория и воркеров**: `main` HEAD, open PRs/Issues, any active Orca worktrees/workers (with exact IDs and status) or `"активных воркеров нет"`.
   - **Ключевые зафиксированные решения (не пересматривать без причины)**: bullet list of founder decisions (`D-n`, ADRs, locked scope/constraints).
   - **Следующий блок задач (запустить сразу)**: exact Issue numbers, goal, recommended worker split (`antigravity` `gemini-4-neon` for engineering/research vs `gemini-4-carbon` for high-risk QA/review), and first concrete action.
   - **Риски и открытые вопросы**: any pending items to clarify with the founder via Decisions.
2. Run the automated handoff launcher with `--approved-by-owner` (inherits exact `agent`, `model`, `effort`, syncs `origin/main`, launches the chat in the main worktree, renames the tab, turns **ON** Decisions via `orca-decisions connect`, opens the Decisions sidebar panel, and sends the unified initial turn):
   ```bash
   python3 scripts/orchestrator-handoff.py \
     --approved-by-owner \
     --title "Оркестратор: <краткое название следующего блока>" \
     --handoff-file /tmp/traverse-handoff-<slug>.md \
     --json
   ```
   *(Pass `--agent`, `--model`, or `--effort` only if auto-detection returned `null` or the founder explicitly requested a different parameter.)*
3. Inspect the JSON receipt and verify:
   - `ok: true`
   - `model` and `effort` match the current session
   - `decisionsConnected: true` (if `false`, report the exact warning clearly and tell the founder to flip the toggle for the new session in the Decisions panel)
   - `promptDelivered: true`
4. Remove the temporary handoff file (`rm -f /tmp/traverse-handoff-<slug>.md`) and post a short closing summary in Russian with the new orchestrator's title, model/effort, `replyTo` handle, and Decisions status, noting that this session can now be closed.

## 4. Hard Rules

- **Same parameters by default**: always preserve the current orchestrator's `agent`, `model`, and `effort` unless the founder explicitly asks to change them.
- **Decisions always ON for new orchestrators**: never pass `--no-decisions` unless the founder explicitly requests turning Decisions off.
- **No secret/PII leakage**: never put tokens, API keys, credentials, or personal home GPS coordinates into a handoff brief.
- **No duplicate launches on error**: if `orca agent launch` fails or times out, inspect `orca agent list --worktree current --json` before retrying rather than spawning duplicate tabs.
