# Orca Orchestration & Model Routing Policy

Canonical role, model, and effort routing rules for multi-agent runs in Orca (`orchestration` skill).

## 1. Role & Agent Split

- **Orchestrator (Coordinator)**: **Antigravity (`--agent antigravity`)** running the latest **Gemini Neon** model (baseline: `gemini-4-neon`). Plans the batch, chooses worker model + `--effort`, supervises progress, resolves questions, and integrates results.
- **Creative, Market & Web Research Workers**: **Codex (`--agent codex`)** running the latest **Sol** or **Astra** model (baseline: `gpt-6.2-sol`, `gpt-6.2-astra`). Owns:
  - Market & competitor research (`docs/research/market/`), App Store / Google Play review mining, web searches
  - Product positioning, naming & collision audits (`docs/product/gtm/`), copywriting, ASO, marketing loops, monetization/pricing research
- **Design-First & Engineering Workers**: **Antigravity (`--agent antigravity`)** running the latest **Gemini Neon** model (baseline: `gemini-4-neon`) in isolated worker sessions. Owns:
  - Technical, geospatial, mapping, routing, API/ToS, and MAU unit-cost spikes (`docs/research/tech/`)
  - **Design-First Figma authoring** (`docs/design/README.md`): Design System tokens/variables, Figma component library, and complete user flows — **separate worker/ticket** from code implementation, gated on founder approval in Figma
  - **Figma → Code UI implementation**, architecture, ADRs, feature implementation, TDD/tests, debugging, and code reviews (only after approved Figma frames exist for UI tasks)

## 2. Dynamic Latest-Version Selection

Treat `gpt-6.2-sol`, `gpt-6.2-astra`, and `gemini-4-neon` as the baseline as of Dec 2026, not a frozen pin:

- Always prefer the **newest available version** in the matching model family (`gpt-<latest>-sol`, `gpt-<latest>-astra`, `gemini-<latest>-neon`) exposed by the local Orca / CLI model catalog.
- When newer versions release (e.g., `6.3+` / `7.x` for Sol/Astra or `4.5+` / `5.x` for Neon), automatically switch to the newest matching family model without waiting for a manual doc edit.

## 3. Complexity → Model & Effort Selection

The orchestrator selects the exact model variant and `--effort` per task complexity (passing both `--model` and `--effort` together on `orca orchestration worker-start`):

| Work Type & Complexity | Agent | Model Family | Effort |
| --- | --- | --- | --- |
| Simple web lookup, naming/domain/store check, short copy draft | `codex` | Latest **Sol** (`gpt-6.2-sol`) | `medium` (or `low` for trivial checks) |
| Deep multi-source market/competitor teardown, pricing/review synthesis, GTM/ASO strategy | `codex` | Latest **Astra** (`gpt-6.2-astra`) or **Sol** (`gpt-6.2-sol`) | `high`–`xhigh` (`max` only for exhaustive multi-source synthesis) |
| Scoped technical lookup, small fix, focused unit test | `antigravity` | Latest **Neon** (`gemini-4-neon`) | `medium` |
| Design-First Figma authoring (tokens, component library, full user flows) | `antigravity` | Latest **Neon** (`gemini-4-neon`) | `high`–`xhigh` |
| Deep geo/API/ToS/unit-cost spike, architecture, Figma → Code feature | `antigravity` | Latest **Neon** (`gemini-4-neon`) | `high`–`xhigh` |
| PR Code Review — large / high-risk PRs selectively (new core modules, C++/JNI/KMP/SQLite/crypto/anti-cheat, security/secrets/privacy, architecture/ADRs, large multi-module features; publishes `ai-review:antigravity` marker; D-86 A: Codex GitHub App & local Codex not used) | `antigravity` | Latest **Claude Opus** (`claude-opus-5-5`) | `medium` (default, protects weekly quota) |
| PR Code Review — small fixes, CI/YAML/`Info.plist`/script tweaks, unit tests, and docs/chore PRs (separate read-only worker; publishes `ai-review:antigravity` marker) | `antigravity` | Latest **Neon** (`gemini-4-neon`) | `medium`–`high` |
| High-stakes Architecture Advisory Council (core module plan, ADR, framework choice, stubborn deep bug — parallel dual-model critique) | `antigravity` + `codex` | Latest **Claude Opus** (`claude-opus-5-5`) + Latest **Astra** (`gpt-6.2-astra`) | `medium` (Claude, protects weekly quota) + `high` (Astra) |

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
- Instruct every worker to claim its GitHub issue (`gh issue edit <n> --add-assignee @me`), rebase onto `origin/main` before opening its PR, follow `docs/agents/branching-and-versioning.md`, `docs/agents/review-guidelines.md`, and the 7-step loop in `docs/agents/delivery-workflow.md`, push its branch, open/link the PR, **actively watch `gh pr checks <PR> --watch`**, inspect/fix any red CI checks and valid `[P0]`/`[P1]` Antigravity AI Code Review comments (tiered: `claude-opus-5-5` at `--effort medium` selectively for large/high-risk PRs — new core modules, C++/JNI/KMP/SQLite/crypto/anti-cheat, security/secrets/privacy, architecture/ADRs, large multi-module features; `gemini-4-neon` at `--effort medium`–`high` in a separate read-only worker for small fixes, CI/YAML/`Info.plist`/script tweaks, unit tests, and docs/chore PRs; per founder decision D-86 A, local Codex CLI and Codex GitHub App are not used) on the same PR branch (max 2 review rounds), and either complete Squash & Merge (`gh pr merge <PR> --squash --delete-branch`, if authorized to merge and `AI Code Review Gate` is green) or mark `in-review --unread` only once CI and review threads are green before calling `worker_done`. After merge, clean up the finished local branch and Orca worktree.
- Never poll workers in a loop; end the coordinator turn after dispatching and let Orca wake the coordinator as workers finish.

## 5. Context Budget, Owner-Approved Orchestrator Handoff & Decisions Auto-Connect

Long-running orchestrator sessions lose sharpness once context balloons or hits automatic compaction. Every orchestrator MUST actively guard its own context window using the `orchestrator-handoff` skill (`.agents/skills/orchestrator-handoff/SKILL.md`):

- **Automatic watch + manual checkpoints**:
  - Cross-agent context-watch hook (`.agents/hooks/context-watch.py`, wired into Antigravity `PreInvocation`, Claude Code `UserPromptSubmit`, Codex `UserPromptSubmit`, and Gemini CLI `BeforeAgent`) silently monitors `main`-branch orchestrators at most once every 2 minutes and emits a concise reminder only on escalation (`warn` at >= 55% fill / 1 compaction / >= 20 turns; `rotate_recommended` at >= 70% fill / 2+ compactions / >= 30 turns).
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

## 6. Architecture Advisory Council (Claude Opus + ChatGPT Astra)

For **high-leverage technical decisions** — designing a new core module, drafting/revising a hard-to-reverse ADR (`docs/adr/`), choosing a major framework/SDK/database, settling a close architectural trade-off, or untangling a stubborn deep bug — the architect/orchestrator should selectively convene a **parallel dual-model second opinion** via the `architecture-council` skill (`.agents/skills/architecture-council/SKILL.md`):

- **Two independent frontier advisors in parallel (subscription quotas only — zero API billing)**:
  1. **Claude Opus via Antigravity (`agy`)**: latest `claude-opus-*` in Antigravity's catalog (baseline `claude-opus-5-5`), default **`--effort medium`** to conserve the founder's weekly Antigravity Claude token allowance (`ANTHROPIC_API_KEY` stripped).
  2. **ChatGPT Astra via Codex (`codex exec`)**: latest `gpt-*-astra` in Codex's catalog (baseline `gpt-6.2-astra`), default **`--effort high`** on ChatGPT subscription quota (`OPENAI_API_KEY` stripped).
- **One-command read-only invocation**:
  ```bash
  python3 scripts/arch-council.py \
    --topic "<краткая тема>" \
    --kind architecture|adr|framework|bug|tradeoff \
    --proposal-file /tmp/arch-proposal.md \
    --context-files PRODUCT.md CONTEXT.md \
    --out /tmp/arch-council-report.md
  ```
  *(For deep multi-file codebase audits, the orchestrator may alternatively spawn two parallel read-only Orca workers with the same models/efforts.)*
- **Quota discipline**: invoke ONLY for genuinely consequential architectural plans, ADRs, framework choices, or hard bugs — never for routine CRUD, copy, styling, or trivial fixes. If weekly Antigravity Claude quota is exhausted, gracefully fall back to `--reviewers astra`.
- **Mandatory architect synthesis**: never copy-paste advice blindly; compare where Claude Opus and ChatGPT Astra agree vs disagree, explicitly **Accept** valid improvements into the plan, **Reject** overengineering with a 1-line rationale, and **Escalate** genuine product/cost/UX trade-offs to the founder (via Decisions + mobile chat mirror).
