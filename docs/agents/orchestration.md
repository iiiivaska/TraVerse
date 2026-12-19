# Orca Orchestration & Model Routing Policy

Canonical role, model, and effort routing rules for multi-agent runs in Orca (`orchestration` skill).

## 1. Role & Agent Split (100% Antigravity / Gemini-Only)

TraVerse operates strictly on **Antigravity / Gemini** — no Claude, no Codex, and no OpenAI CLI/API:

- **Orchestrator (Coordinator)**: **Antigravity (`--agent antigravity`)** running the latest **Gemini Neon** model (baseline: `gemini-4-neon`). Plans the batch, chooses worker model + `--effort`, supervises progress, resolves questions, and integrates results.
- **Engineering, Design-First, Product, Market & Technical Research Workers**: **Antigravity (`--agent antigravity`)** running the latest **Gemini Neon** model (baseline: `gemini-4-neon`, default `--effort high`) in isolated worker sessions. Owns:
  - Engineering implementation, architecture, ADRs, TDD/tests, debugging, and Figma → Code UI implementation (only after approved Figma frames exist for UI tasks)
  - Technical, geospatial, mapping, routing, API/ToS, and MAU unit-cost spikes (`docs/research/tech/`)
  - **Design-First Figma authoring** (`docs/design/README.md`): Design System tokens/variables, Figma component library, and complete user flows — **separate worker/ticket** from code implementation, gated on founder approval in Figma
  - Market & competitor research (`docs/research/market/`), product positioning, naming/ASO, copywriting, and monetization/pricing research
- **Independent QA & High-Risk PR Review / Adversarial Council**: **Antigravity (`--agent antigravity`)** running the latest **Gemini Carbon** model (baseline: `gemini-4-carbon`, default `--effort high`) in an independent QA bot / separate read-only worker. Owns high-risk PR reviews (SQLite, native C++/JNI, KMP core, security/privacy, multi-module changes) and the adversarial risk lens in the Architecture Advisory Council.

## 2. Dynamic Latest-Version Selection

Treat `gemini-4-neon` and `gemini-4-carbon` as the baseline as of Dec 2026, not a frozen pin:

- Always prefer the **newest available version** in the matching Gemini model family (`gemini-<latest>-neon`, `gemini-<latest>-carbon`) exposed by the local Orca / Antigravity model catalog.
- When newer versions release (e.g., `4.5+` / `5.x` for Neon or Carbon), automatically switch to the newest matching family model without waiting for a manual doc edit.

## 3. Complexity → Model & Effort Selection

The orchestrator selects the exact Gemini variant and `--effort` per task complexity (passing both `--model` and `--effort` together on `orca orchestration worker-start`):

| Work Type & Complexity | Agent | Model Family | Effort |
| --- | --- | --- | --- |
| Scoped technical/web lookup, small fix, focused unit test, short copy draft | `antigravity` | Latest **Gemini Neon** (`gemini-4-neon`) | `medium`–`high` |
| Engineering features, TDD, refactoring, multi-source research, GTM/ASO, Design-First Figma authoring, Figma → Code | `antigravity` | Latest **Gemini Neon** (`gemini-4-neon`) | `high` (`xhigh` for exhaustive multi-module spikes) |
| Independent AI PR Code Review — high-risk / SQLite / native (C++/JNI) / security / privacy / architecture / multi-module PRs (via QA bot or separate read-only worker; publishes `ai-review:antigravity` marker) | `antigravity` | Latest **Gemini Carbon** (`gemini-4-carbon`) | `high` |
| Independent AI PR Code Review — smaller UI, docs, CI/YAML/`Info.plist`/script tweaks, unit tests, and chore PRs (separate read-only worker; publishes `ai-review:antigravity` marker) | `antigravity` | Latest **Gemini Neon** (`gemini-4-neon`) | `high` |
| High-stakes Architecture Advisory Council (core module plan, ADR, framework choice, stubborn deep bug — parallel dual-Gemini critique) | `antigravity` + `antigravity` | Latest **Gemini Carbon** (`gemini-4-carbon`) + Latest **Gemini Neon** (`gemini-4-neon`) | `high` (Carbon, adversarial risk lens) + `high` (Neon, systems/alternatives lens) |

## 4. Orca Dispatch, `origin/main` Freshness & Worktree-Per-Task Hygiene

- **Keep `main` and harness fresh automatically**:
  - Every agent session starts with the cross-agent `SessionStart` hook (`.agents/hooks/session-sync.py` → `./scripts/sync-main.sh --check`): clean `main` fast-forwards automatically, and behind worker branches get a clear notice listing any updated harness files (`AGENTS.md`, `.agents/`, `.githooks/`, `.github/`, `scripts/`).
  - **Coordinator pre-dispatch gate**: BEFORE dispatching any new worker or creating any `--worktree new-child`, ALWAYS run `./scripts/sync-main.sh --force-fetch` on `main` so every new worktree branches off the absolute latest `origin/main` (inheriting all recent harness, hook, CI, and spec updates from sibling agents).
  - **Worker periodic sync**: workers run `./scripts/sync-main.sh --apply` at task start, between major phases on long multi-step tasks, and right before opening/updating a PR — and re-read any modified harness files reported by `sync-main.sh`.
- Load the version-matched guide first (`orca skills get orchestration` and `references/parallel-start.md` for parallel fan-out).
- **One task = one isolated Git worktree**: every task that modifies files in the repo (code, architecture, prototypes, specs, or research deliverables) MUST run in its own child worktree (`--worktree new-child --name issue-<N>-<short-slug>`) on a dedicated branch (`feat/issue-<N>-<slug>`, `research/issue-<N>-<slug>`, `product/issue-<N>-<slug>`, `design/issue-<N>-<slug>`). Never commit task changes directly in the coordinator's `main` worktree.
- **Link every worktree to its GitHub Issue immediately after start** using Orca's native metadata (so the sidebar, board, and `--worktree issue:<N>` selector track it):
  ```bash
  orca worktree set --worktree <worktree-selector> \
    --issue <N> \
    --display-name "#<N> <short title>" \
    --workspace-status in-progress --json
  ```
- **Link every PR back to the worktree before finishing**: when the worker (or coordinator) opens a PR (`gh pr create` using `.github/PULL_REQUEST_TEMPLATE.md` with `Closes #<N>`), attach the PR number and move the worktree to `in-review`:
  ```bash
  orca worktree set --worktree current \
    --pr <PR_NUM> \
    --workspace-status in-review \
    --unread --json
  ```
- Start independent workers in parallel (up to ~4 at once) with `--environment local` and `--spec-file <path>` (write multiline specs to files rather than shell heredocs).
- Instruct every worker to claim its GitHub issue (`gh issue edit <n> --add-assignee @me`), rebase onto `origin/main` before opening its PR, follow `docs/agents/branching-and-versioning.md`, `docs/agents/review-guidelines.md`, and the 7-step loop in `docs/agents/delivery-workflow.md`, push its branch, open/link the PR, **actively watch `gh pr checks <PR> --watch`**, inspect/fix any red CI checks and valid `[P0]`/`[P1]` Antigravity AI Code Review comments (100% Gemini-only: `gemini-4-carbon` at `--effort high` via QA bot / separate read-only worker for high-risk PRs — new core modules, C++/JNI/KMP/SQLite/crypto/anti-cheat, security/secrets/privacy, architecture/ADRs, large multi-module features; `gemini-4-neon` at `--effort high` in a separate read-only worker for smaller UI, docs, CI/YAML/`Info.plist`/script tweaks, unit tests, and chore PRs) on the same PR branch (max 2 review rounds), and either complete Squash & Merge (`gh pr merge <PR> --squash --delete-branch`, if authorized to merge and `AI Code Review Gate` is green) or mark `in-review --unread` only once CI and review threads are green before calling `worker_done`. After merge, clean up the finished local branch and Orca worktree.
- Never poll workers in a loop; end the coordinator turn after dispatching and let Orca wake the coordinator as workers finish.

## 5. Context Budget, Owner-Approved Orchestrator Handoff & Decisions Auto-Connect

Long-running orchestrator sessions lose sharpness once context balloons or hits automatic compaction. Every orchestrator MUST actively guard its own context window using the `orchestrator-handoff` skill (`.agents/skills/orchestrator-handoff/SKILL.md`):

- **Automatic watch + manual checkpoints**:
  - Context-watch hook (`.agents/hooks/context-watch.py`, wired into Antigravity `PreInvocation` and Gemini CLI `BeforeAgent`, with legacy hook manifests kept intact for CI validation) silently monitors `main`-branch orchestrators at most once every 2 minutes and emits a concise reminder only on escalation (`warn` at >= 55% fill / 1 compaction / >= 20 turns; `rotate_recommended` at >= 70% fill / 2+ compactions / >= 30 turns).
  - Run `python3 scripts/context-budget.py` explicitly after completing any logical block of tasks (or merging a batch of PRs) and before starting a new phase with substantially different context.
- **Strict human-in-the-loop approval gate (ask first, never spawn silently)**:
  - At a clean logical boundary when context is large (`warn`/`rotate_recommended`) **or** when transitioning to a distinct new phase/epic, propose a handoff to the founder in Russian summarizing: completed block, context metrics, exact inherited parameters (`agent`, `model`, `effort`, Decisions = **ON**), and the next block of tasks.
  - Ask via the **Decisions** panel (`orca-decisions ask` with options `["ОК, запускай нового оркестратора", "Нет, продолжаем в этой сессии"]`) when connected, or directly in chat otherwise.
- **Automated successor launch after founder OK**:
  - Only after explicit approval, write a concise Russian handoff brief to a temp file (never committed to git) and run:
    ```bash
    python3 scripts/orchestrator-handoff.py \
      --approved-by-owner \
      --title "Оркестратор: <следующий блок>" \
      --handoff-file /tmp/traverse-handoff.md \
      --json
    ```
  - The launcher enforces `--approved-by-owner`, auto-inherits the current session's exact `agent`, `model`, and `effort` (validated against `orca agent models`), runs `./scripts/sync-main.sh --force-fetch`, spawns the new Orca chat session on `main`, renames its tab cleanly, **automatically enables the Decisions panel (`orca-decisions connect` + `orca plugin open local.decisions`)**, and sends a single clean initial turn embedding both the `[Decisions]` `replyTo` banner and the handoff brief so the successor starts the next block immediately.
  - Every newly created orchestrator MUST have the **Decisions** panel connected by default so all founder questions and approvals flow into Decisions.
  - **Orca Mobile dual-channel mirror**: because desktop plugin panels are not visible in Orca Mobile, every `orca-decisions ask` MUST also be mirrored in chat as a compact 3–6 line phone-readable card (`📌 D-n · <заголовок>`, 1–2 sentences + options `A/B/...`). If the founder answers directly in chat (from phone or desktop), accept the answer immediately and close the open card via `orca-decisions withdraw --args '{"id":"D-n","reason":"Отвечено в чате: <выбор>"}' --json` so no stale badge stays open on desktop. When asked `"открытые decisions"` in chat, run `orca-decisions list --args '{"status":"open"}' --json` and show a compact ID list.

## 6. Architecture Advisory Council (Dual Gemini: Carbon + Neon)

For **high-leverage technical decisions** — designing a new core module, drafting/revising a hard-to-reverse ADR (`docs/adr/`), choosing a major framework/SDK/database, settling a close architectural trade-off, or untangling a stubborn deep bug — the architect/orchestrator should selectively convene a **parallel dual-Gemini second opinion** via the `architecture-council` skill (`.agents/skills/architecture-council/SKILL.md`):

- **Two independent Gemini perspectives in parallel via Antigravity (`agy`, subscription quota only — zero Claude, zero Codex, zero OpenAI, zero paid API billing)**:
  1. **Gemini Carbon via Antigravity (`agy`)**: latest `gemini-*-carbon` in Antigravity's catalog (baseline `gemini-4-carbon`), default **`--effort high`**, focused on **adversarial risk, failure modes, security/privacy, data loss, and ToS/lifecycle edge cases**.
  2. **Gemini Neon via Antigravity (`agy`)**: latest `gemini-*-neon` in Antigravity's catalog (baseline `gemini-4-neon`), default **`--effort high`**, focused on **systems simplicity, module boundaries, alternatives, testability, and MAU unit economics**.
- **One-command read-only invocation**:
  ```bash
  python3 scripts/arch-council.py \
    --topic "<краткая тема>" \
    --kind architecture|adr|framework|bug|tradeoff \
    --proposal-file /tmp/arch-proposal.md \
    --context-files PRODUCT.md CONTEXT.md \
    --out /tmp/arch-council-report.md
  ```
  *(For deep multi-file codebase audits, the orchestrator may alternatively spawn two parallel read-only Antigravity Orca workers on `gemini-4-carbon` and `gemini-4-neon` with `--effort high`.)*
- **Quota discipline**: invoke ONLY for genuinely consequential architectural plans, ADRs, framework choices, or hard bugs — never for routine CRUD, copy, styling, or trivial fixes. If one advisor is temporarily unavailable, the script preserves the other advisor's review with a warning (or run `--reviewers carbon` / `--reviewers neon` directly).
- **Mandatory architect synthesis**: never copy-paste advice blindly; compare where Gemini Carbon and Gemini Neon agree vs disagree, explicitly **Accept** valid improvements into the plan, **Reject** overengineering with a 1-line rationale, and **Escalate** genuine product/cost/UX trade-offs to the founder (via Decisions + mobile chat mirror).
