---
name: architecture-council
description: Convene a parallel dual-model Architecture Advisory Council — Claude Opus (via Antigravity subscription, default effort `medium` to protect weekly quota) AND ChatGPT Astra (via Codex/ChatGPT subscription, default effort `high`) — to independently critique high-leverage architecture plans, new core modules, ADRs, framework/library choices, contested trade-offs, or stubborn deep bugs, then synthesize what to adopt, reject, or escalate to the founder.
---

# Dual-Model Architecture Advisory Council (Claude Opus + ChatGPT Astra)

Use this skill selectively to get independent, high-signal second opinions from **two distinct frontier model families in parallel** — **without paid API billing** (strictly using existing subscriptions: Antigravity's weekly Claude Opus quota + ChatGPT/Codex Astra quota):

- **Advisor 1**: Latest **Claude Opus** via **Antigravity** (`claude-opus-5-5`, default `--effort medium` to conserve weekly Antigravity Claude tokens).
- **Advisor 2**: Latest **ChatGPT Astra** via **Codex CLI** (`gpt-6.2-astra`, default `--effort high`).

## 1. When to Convene the Council (High-Leverage Only)

Invoke this council **selectively** — protect the founder's weekly Antigravity Claude quota!

**DO convene when:**
- Designing the architecture of a new core module (e.g. H3 Fog of War engine, offline tile/routing pipeline, background GPS tracker, offline-first sync & conflict resolution, local DB schema, bike garage data model).
- Writing or revising a hard-to-reverse **ADR** (`docs/adr/`), choosing a mobile stack, map SDK, local database, backend, or major third-party framework/library.
- Resolving a **contested trade-off** where two approaches look close on paper.
- Diagnosing a **stubborn, subtle, or high-risk bug** (race conditions, offline data corruption, GPS drift/tunnel state machine bugs, memory/battery leaks) where a single model's hypothesis isn't airtight.

**DO NOT convene for:**
- Routine CRUD features, minor refactors, styling/copy tweaks, straightforward unit tests, or obvious single-file bugfixes.

## 2. Standard Execution (Parallel Read-Only CLI Council)

1. Write a crisp, self-contained proposal (1–2 pages max, in Russian or English) to a temporary file outside git (e.g. `/tmp/arch-proposal.md` — **never use shell heredocs** and **never commit temporary files**). Include:
   - Goal & constraints (from `PRODUCT.md` / `CONTEXT.md` / existing ADRs)
   - Proposed architecture / module boundaries / data flow (or bug reproduction + hypotheses)
   - Rejected alternatives & specific open trade-offs you want challenged
2. Run both advisors in parallel (strictly read-only, zero API keys):
   ```bash
   python3 scripts/arch-council.py \
     --topic "ADR-001: Mobile Stack & Offline Map Engine" \
     --kind adr \
     --proposal-file /tmp/arch-proposal.md \
     --context-files PRODUCT.md CONTEXT.md docs/research/tech/maps-routing-unit-economics.md \
     --question "Стоит ли брать Flutter + MapLibre или React Native + MapLibre с учётом H3 Fog of War на 60fps?" \
     --out /tmp/arch-council-report.md
   ```
   - Defaults automatically resolve the latest **Claude Opus** (`--claude-effort medium`) in Antigravity and latest **Astra** (`--astra-effort high`) in Codex.
   - **Headless safety & inlining**: `--context-files` are validated (repo-internal text files only; outside paths, escaping symlinks, `.env`/secret files, `.git/`, and binaries are blocked), safely inlined into the prompt within configurable budgets (`--max-context-file-chars`, default `24000`; `--max-context-total-chars`, default `90000`, with explicit `[truncated ...]` markers), and delivered via `stdin` to both advisors (`agy --mode plan --sandbox --disable-slash-commands --input-format stream-json --output-format stream-json` and `codex exec ... -`) with an explicit no-tool-call instruction. This eliminates both headless tool-call denials and `ARG_MAX` limits.
   - Preview without spending any tokens first if unsure: add `--dry-run` (prints the full inlined prompt, context file char stats, and exact `agy` / `codex exec` commands).
   - If the weekly Antigravity Claude quota is temporarily exhausted, the script automatically preserves Astra's full review with a warning (or run `--reviewers astra` directly).

## 3. Deep-Codebase Alternative (Parallel Orca Read-Only Workers)

When a review requires tracing many implementation files across a large codebase (beyond a focused single-turn read-only CLI pass), the orchestrator may instead spawn two parallel read-only Orca workers:
- Worker A: `--agent antigravity --model claude-opus-5-5 --effort medium` (latest Antigravity Claude Opus, read-only review brief)
- Worker B: `--agent codex --model gpt-6.2-astra --effort high` (latest Codex Astra, read-only review brief)

Always instruct both workers explicitly: **read-only critique only, do NOT edit files or open PRs, return structured Russian critique (`[P0]`, `[P1]`, alternatives, verdict)**.

## 4. Mandatory Architect Synthesis (Never Copy-Paste Blindly)

After reading both reviews side by side:

1. **Triangulate**:
   - Points raised by **both** Claude Opus and ChatGPT Astra are the strongest signal — treat as high-priority fixes or mandatory verification items.
   - Points raised by only one advisor — verify against `PRODUCT.md`, `CONTEXT.md`, and real constraints before accepting or rejecting.
2. **Decide explicitly** (fill the synthesis table before finalizing the plan/ADR):
   - **Принять**: incorporate directly into the architectural plan / ADR / bug-fix plan.
   - **Отклонить**: reject speculative abstractions, YAGNI overengineering, or advice that contradicts locked product decisions (state a 1-line rationale).
   - **Вынести на решение фаундеру**: if both advisors expose a genuine product, cost, timeline, or UX trade-off, escalate cleanly to the founder (via **Decisions** + mobile chat mirror!).
3. **Clean up**: delete temporary `/tmp/arch-proposal.md` and `/tmp/arch-council-report.md` after incorporating the decisions into the ADR, issue, or plan (and summarize the key council takeaways briefly in Russian for the founder).
