---
name: architecture-council
description: Convene a parallel dual-Gemini Architecture Advisory Council via Antigravity — Gemini Carbon (`gemini-4-carbon`, effort `high`, adversarial risk/failure-mode lens) AND Gemini Neon (`gemini-4-neon`, effort `high`, systems architecture/alternatives lens) — to independently critique high-leverage architecture plans, new core modules, ADRs, framework/library choices, contested trade-offs, or stubborn deep bugs, then synthesize what to adopt, reject, or escalate to the founder.
---

# Dual-Gemini Architecture Advisory Council (Gemini Carbon + Gemini Neon via Antigravity)

Use this skill selectively to get independent, high-signal second opinions from **two distinct Gemini perspectives in parallel** via **Antigravity (`agy`)** — **100% Gemini-only (zero Claude, zero Codex, zero OpenAI, zero paid API billing)**:

- **Advisor 1 (`carbon`)**: Latest **Gemini Carbon** via **Antigravity** (`gemini-4-carbon`, default `--effort high`) — **Adversarial Risk & Failure-Mode Lens** (offline data loss, SQLite/JNI/C++ memory & ABI traps, concurrency races, privacy/HealthKit 5.1.3/ToS breaches, battery & memory limits).
- **Advisor 2 (`neon`)**: Latest **Gemini Neon** via **Antigravity** (`gemini-4-neon`, default `--effort high`) — **Systems Architecture & Alternatives Lens** (module boundaries, simplicity vs overengineering, alternative patterns/libraries, testability at public seams, schema migrations, MAU unit economics).

## 1. When to Convene the Council (High-Leverage Only)

Invoke this council **selectively** for high-leverage engineering decisions.

**DO convene when:**
- Designing the architecture of a new core module (e.g. H3 Fog of War engine, offline tile/routing pipeline, background GPS tracker, offline-first sync & conflict resolution, local DB schema, bike garage data model).
- Writing or revising a hard-to-reverse **ADR** (`docs/adr/`), choosing a mobile stack, map SDK, local database, backend, or major third-party framework/library.
- Resolving a **contested trade-off** where two approaches look close on paper.
- Diagnosing a **stubborn, subtle, or high-risk bug** (race conditions, offline data corruption, GPS drift/tunnel state machine bugs, memory/battery leaks) where a single pass isn't airtight.

**DO NOT convene for:**
- Routine CRUD features, minor refactors, styling/copy tweaks, straightforward unit tests, or obvious single-file bugfixes.

## 2. Standard Execution (Parallel Read-Only CLI Council)

1. Write a crisp, self-contained proposal (1–2 pages max, in Russian or English) to a temporary file outside git (e.g. `/tmp/arch-proposal.md` — **never use shell heredocs** and **never commit temporary files**). Include:
   - Goal & constraints (from `PRODUCT.md` / `CONTEXT.md` / existing ADRs)
   - Proposed architecture / module boundaries / data flow (or bug reproduction + hypotheses)
   - Rejected alternatives & specific open trade-offs you want challenged
2. Run both Gemini advisors in parallel via `agy` (strictly read-only, zero paid API keys):
   ```bash
   python3 scripts/arch-council.py \
     --topic "ADR-001: Mobile Stack & Offline Map Engine" \
     --kind adr \
     --proposal-file /tmp/arch-proposal.md \
     --context-files PRODUCT.md CONTEXT.md docs/research/tech/maps-routing-unit-economics.md \
     --question "Какие скрытые риски есть в границе MapLibre + C++20 fog-prep и какие упрощения возможны?" \
     --out /tmp/arch-council-report.md
   ```
   - Defaults automatically resolve the latest **Gemini Carbon** (`--carbon-effort high`) and latest **Gemini Neon** (`--neon-effort high`) in Antigravity's catalog.
   - **Headless safety & inlining**: `--context-files` are validated (repo-internal text files only; outside paths, escaping symlinks, `.env`/secret files, `.git/`, and binaries are blocked), safely inlined into each advisor's lens-specific prompt within configurable budgets (`--max-context-file-chars`, default `24000`; `--max-context-total-chars`, default `90000`, with explicit `[truncated ...]` markers), and delivered via `stdin` to both `agy` sessions (`agy --mode plan --sandbox --disable-slash-commands --input-format stream-json --output-format stream-json`) with an explicit no-tool-call instruction. This eliminates both headless tool-call denials and `ARG_MAX` limits.
   - Preview without spending any tokens first if unsure: add `--dry-run` (prints the full inlined prompts, context file char stats, and exact `agy` commands).
   - If one advisor is temporarily unavailable, the script preserves the other advisor's full review with a warning (or run `--reviewers carbon` / `--reviewers neon` directly).

## 3. Deep-Codebase Alternative (Parallel Orca Read-Only Workers)

When a review requires tracing many implementation files across a large codebase (beyond a focused single-turn read-only CLI pass), the orchestrator may instead spawn two parallel read-only Antigravity Orca workers:
- Worker A: `--agent antigravity --model gemini-4-carbon --effort high` (adversarial risk & failure-mode read-only review brief)
- Worker B: `--agent antigravity --model gemini-4-neon --effort high` (systems architecture & alternatives read-only review brief)

Always instruct both workers explicitly: **read-only critique only, do NOT edit files or open PRs, return structured Russian critique (`[P0]`, `[P1]`, alternatives, verdict)**.

## 4. Mandatory Architect Synthesis (Never Copy-Paste Blindly)

After reading both reviews side by side:

1. **Triangulate**:
   - Points raised by **both** Gemini Carbon and Gemini Neon are the strongest signal — treat as high-priority fixes or mandatory verification items.
   - Points raised by only one advisor — verify against `PRODUCT.md`, `CONTEXT.md`, and real constraints before accepting or rejecting.
2. **Decide explicitly** (fill the synthesis table before finalizing the plan/ADR):
   - **Принять**: incorporate directly into the architectural plan / ADR / bug-fix plan.
   - **Отклонить**: reject speculative abstractions, YAGNI overengineering, or advice that contradicts locked product decisions (state a 1-line rationale).
   - **Вынести на решение фаундеру**: if both advisors expose a genuine product, cost, timeline, or UX trade-off, escalate cleanly to the founder (via **Decisions** + mobile chat mirror!).
3. **Clean up**: delete temporary `/tmp/arch-proposal.md` and `/tmp/arch-council-report.md` after incorporating the decisions into the ADR, issue, or plan (and summarize the key council takeaways briefly in Russian for the founder).
