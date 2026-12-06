# Delivery, Ticket & Self-Verification Workflow

Canonical contract for every engineering, architecture, prototype, or behavioral product task in TraVerse. Every agent (Gemini/Antigravity, Claude Code, Codex, Orca workers) follows this loop from ticket authoring through PR publication.

Pair this workflow with `tdd`, `verification-before-completion`, `code-review`, `diagnosing-bugs`, and `webapp-testing` (plus Stage 2 mobile simulator/device MCPs once app code begins).

## 1. Canonical Ticket Structure

Every implementation, architecture, prototype, or product-behavior ticket in GitHub Issues is authored in **Russian** using `.github/ISSUE_TEMPLATE/task.md` (and PRs use `.github/PULL_REQUEST_TEMPLATE.md` in **Russian**) and includes all seven sections:

1. **Context** — why the work exists, current system/product state, and relevant domain/ADR boundaries (`CONTEXT.md`, `docs/adr/`).
2. **Goal** — concise user-facing or architectural outcome (1–3 sentences).
3. **Action Points (Execution Order)** — ordered vertical-slice execution steps and pre-agreed test seams.
4. **Acceptance Criteria** — binary, checkable `- [ ]` checkboxes (every criterion independently verifiable).
5. **Verification Flow** — mandatory test & QA plan authored *before* implementation:
   - Automated checks (unit/integration tests via `tdd`, typecheck, lint, build)
   - End-to-end user flow steps to walk through interactively
   - Visual proof required (screenshots of happy path + edge/error/dark-light/offline states)
   - Initial bug hypotheses to attempt to break
6. **Links & References** — parent issue/map, product specs (`docs/product/`), ADRs, research spikes, Figma frames.
7. **Blocked by** — native GitHub `blocked_by` dependencies plus explicit references (or `None`).

## 2. Mandatory Seven-Step Self-Verification & PR-to-Green Loop

Before opening a Pull Request or claiming a task is complete, execute every step in order:

### Step 1: Claim, Isolate, Verify Design Gate & Link Worktree
- Claim the GitHub issue first (`gh issue edit <n> --add-assignee @me`).
- Run in a dedicated Orca Git worktree (`--worktree new-child --name issue-<n>-<slug>`) linked to the issue via `orca worktree set --worktree current --issue <n> --workspace-status in-progress --json` (see `docs/agents/orchestration.md`).
- Read `CONTEXT.md`, relevant `docs/adr/` entries, and every section of the ticket.
- **Design-First Gate (for all UI tasks)**: read `docs/design/CHANGELOG.md` and verify the ticket links to founder-approved **`[READY FOR DEV]`** Figma frame(s) on `03 · Готово к разработке` built from `01 · Дизайн-токены` and `02 · Библиотека компонентов` (`docs/design/README.md`). Never implement from `30 · Эксперименты и черновики`, `99 · Архив`, `[EXPERIMENTAL]`, `[WIP]`, or `[DEPRECATED]`, and never improvise unapproved UI layout directly in code. All Figma annotations, headers, and changelog entries are written in **Russian**. When implementing from Figma, load `figma-design-to-code` before calling `get_design_context`, fetch variables via `get_variable_defs`, fetch the reference visual via `get_screenshot`, and update `docs/design/CHANGELOG.md` once `[IMPLEMENTED]`.

### Step 2: Build with TDD (`tdd`)
- Build in vertical tracer-bullet slices at public seams (red → green).
- Write tests that assert external behavior from an independent source of truth rather than internal implementation details.

### Step 3: Execute Verification Flow (`verification-before-completion`)
- **Fresh evidence only**: run typecheck, linter, build, and the full test suite in the current turn after your final edit and verify exit code `0` and `0` failures.
- **Run the real user flow end-to-end**:
  - HTML prototypes / web views: `webapp-testing` + `playwright` MCP / Antigravity browser / `orca` browser.
  - Mobile apps (Stage 2): iOS Simulator (`XcodeBuildMCP` / `mobile-mcp`) and Android Emulator (`android` CLI / `mobile-mcp`).
  - Backend / CLI / geospatial pipelines: real inputs + realistic edge payloads.

### Step 4: Capture, Visually Inspect & Attach Screenshots
- For any UI, map, Fog of War, HUD, or prototype change, capture screenshots of all key states (happy path, dark/light if applicable, empty/loading/error/offline states, and narrow mobile viewport).
- **Mandatory multimodal inspection & Figma parity check**: open and visually inspect every captured PNG yourself (`read_file` / image viewer) and compare UI screens against the approved Figma `get_screenshot` reference to catch spacing/typography/token drift, clipping, contrast failures, overlap, or broken layout before attaching.
- **Upload to the PR cleanly** using `./scripts/pr-screenshot.sh <issue-or-branch-slug> <local-png-path> "<caption text>"`. This pushes the PNG to the orphan `pr-assets` branch (keeping `main` binary-free and screenshots private inside `iiiivaska/TraVerse`) and outputs the exact Markdown image line to paste into the PR body.

### Step 5: Adversarial Bug-Hunting Pass ("Break Your Own Work")
- Before opening the PR, write **3–5 concrete bug hypotheses** targeting where this change could fail in real cycling usage:
  - Offline drops / cache misses / late sync reconciliation
  - GPS drift, tunnel dropouts, empty or corrupt GPX/FIT tracks, car-speed anomalies
  - Permission denials (location, health, notifications), background resume/kill
  - Rapid double-taps, race conditions, duplicate imports, stale state
  - Privacy zone leaks on shared Territory, small screen / gloved tap ergonomics
- Actively test each hypothesis (automated test or live flow). Fix every real bug discovered, add a regression test, and record every tested hypothesis and outcome in the PR.

### Step 6: Two-Axis Review (`code-review`) & PR Gate
- Run `code-review` against `main` (both **Standards** and **Spec** axes). Fix all blocking findings.
- Audit every single Acceptance Criterion from the ticket line by line against fresh evidence. Do **not** open a "ready" PR with unchecked acceptance criteria (if blocked, open as `--draft` and name the blocker explicitly).
- Open the PR using `.github/PULL_REQUEST_TEMPLATE.md` (`Closes #<n>`), embedding the verified Acceptance Criteria table, executed user flow, inline screenshots, fresh test commands/results, and tested bug hypotheses.
- Link the created PR to the current Orca worktree: `orca worktree set --worktree current --pr <PR_NUM> --workspace-status in-progress --json`.

### Step 7: Watch CI to Green, Self-Heal Failures & Complete Merge
- **Never fire-and-forget a PR**: immediately after `gh pr create` or any follow-up push, actively monitor all GitHub Actions checks until completion:
  ```bash
  gh pr checks <PR_NUM> --watch
  ```
- **Self-heal every failing check on the same PR branch** (do not abandon red PRs or spawn duplicate PRs for the same issue unless the original PR was explicitly closed):
  1. Fetch the exact failing log (`gh run view <RUN_ID> --log-failed`) and identify the root cause.
  2. Fix the issue locally, re-run affected verification commands (`verification-before-completion`), rebase onto `origin/main` if `main` moved (e.g., if a shared workflow or dependency fix landed on `main`), push the update, and re-run `gh pr checks <PR_NUM> --watch` until **every check passes** (`0 failing, 0 pending`).
  3. **Escalation cap**: if a failure is an external/repo-wide infrastructure issue outside the PR's scope or still fails after 3 targeted fix cycles on the same root cause, leave the PR as `--draft`, post the exact failing run URL + root-cause diagnosis, and escalate to the coordinator/founder — **never merge red CI**.
- **Hand off or merge only when 100% green**:
  - **If awaiting founder review**: only mark Ready for Review (`gh pr ready <PR_NUM>`) and update Orca to `orca worktree set --worktree current --pr <PR_NUM> --workspace-status in-review --unread --json` **after** all CI checks are green.
  - **If authorized to merge**: verify `gh pr checks <PR_NUM>` is all-green and conflict-free against `origin/main`, merge via Squash & Merge (`gh pr merge <PR_NUM> --squash --delete-branch`), confirm the PR state is `MERGED` and post-merge `main` CI triggers cleanly, and clean up the finished local branch/worktree.
