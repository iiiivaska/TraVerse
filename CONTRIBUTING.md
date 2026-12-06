# Contributing Guide

Standards and workflow for human contributors and AI agents (Antigravity/Gemini, Claude Code, Codex, Orca workers) working on TraVerse.

## 1. One-Time Setup

Run once after cloning (applies automatically to all linked Orca Git worktrees):

```bash
./scripts/setup-hooks.sh
```

This activates `.githooks/pre-commit`, `.githooks/commit-msg`, and `.githooks/pre-push`.

## 2. Language Policy

- **Russian**: `PRODUCT.md`, `docs/product/**`, `docs/research/market/**`, and founder-facing product discussions.
- **English**: `AGENTS.md`, `CONTEXT.md`, `CONTRIBUTING.md`, `SECURITY.md`, `docs/agents/**`, `docs/adr/**`, `docs/research/tech/**`, code, tests, technical specs, and git commit messages.

## 3. Branching & One-Worktree-Per-Task

Every task that modifies repository files runs on its own branch in an isolated Git worktree — never commit feature or research changes directly on `main`:

- Branch naming: `<type>/issue-<N>-<short-slug>` (e.g., `feat/issue-14-hex-overlay`, `research/issue-3-imports-tos`, `docs/issue-6-audience-jtbd`).
- Claim the GitHub Issue first: `gh issue edit <N> --add-assignee @me`.
- In Orca, link the worktree to its Issue immediately (`orca worktree set --worktree <sel> --issue <N> --workspace-status in-progress`) and to its PR upon creation (`orca worktree set --worktree current --pr <PR> --workspace-status in-review --unread`). See [`docs/agents/orchestration.md`](docs/agents/orchestration.md).

## 4. Conventional Commits & PR Titles

Both commit messages (`.githooks/commit-msg`) and PR titles (`.github/workflows/pr-checks.yml`) enforce Conventional Commits:

```text
<type>(<optional-scope>): <imperative summary>
```

Allowed types: `feat`, `fix`, `docs`, `chore`, `refactor`, `test`, `ci`, `build`, `perf`, `style`, `revert`, `research`, `assets`.

Examples:
- `feat(fog): render revealed H3 hex mask on offline map`
- `fix(gps): filter highway-speed car rides from hex unlocks`
- `docs(product): finalize MVP scope and unit economics (#10)`
- `chore(security): tighten pre-commit secret guard`

## 5. Structured Tickets

Every engineering, architecture, prototype, or behavioral product ticket uses [`.github/ISSUE_TEMPLATE/task.md`](.github/ISSUE_TEMPLATE/task.md) and defines:

1. **Context**
2. **Goal**
3. **Action Points (Execution Order)**
4. **Acceptance Criteria**
5. **Verification Flow** (automated tests, end-to-end user flow, required screenshots, bug hypotheses)
6. **Links & References**
7. **Blocked by**

## 6. Mandatory Delivery & Self-Verification Loop

Full specification in [`docs/agents/delivery-workflow.md`](docs/agents/delivery-workflow.md):

1. **TDD**: write failing behavior tests first at public seams (`tdd`).
2. **Fresh evidence**: run typecheck, linter, build, and full test suite after the final edit (`verification-before-completion`).
3. **End-to-end flow & visual self-inspection**: execute the ticket's user flow, capture screenshots of key + edge states, visually inspect every PNG yourself, and attach inline via `./scripts/pr-screenshot.sh <slug> <path> "<caption>"`.
4. **Adversarial bug hunt**: form and actively test 3–5 concrete bug hypotheses (offline drops, GPS drift, privacy zones, permission denials, invalid inputs, race conditions).
5. **Two-axis review**: run `code-review` (Standards + Spec) against `main`.
6. **PR gate**: open the PR using [`.github/PULL_REQUEST_TEMPLATE.md`](.github/PULL_REQUEST_TEMPLATE.md), verify every Acceptance Criterion checkbox has concrete evidence, and ensure CI (`Security & Secret Scan` + `PR Hygiene & Harness Checks`) is green before marking Ready for Review.

## 7. Security & Secret Hygiene

Never commit, paste, or screenshot real credentials, API tokens, signing certificates, or personal PII/home coordinates. Read [`SECURITY.md`](SECURITY.md) before introducing any third-party credential or integration.
