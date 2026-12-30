# TraVerse (working name; candidate: RideVerse)

Global, offline-first cycling exploration app (iOS + Android) centered on Fog of War, hex discovery, gamification, friend fog comparison, group rides, bike garage, and activity imports. Locked `v1.0` stack (`docs/adr/001`–`005`): **Kotlin Multiplatform** (`domain-core`, `presentation-core`, `storage`) + **Native UI** (`SwiftUI` iOS 16.4+ / `Jetpack Compose` Android API 28+) + **4 Autonomous Split-Push Layer-0 SDKs** (`packages/map-fog-engine` `MapLibre Native` Metal / `android-sdk-opengl:13.8.0` + `PMTiles` + `fog-prep`, `packages/ride-recording-core` C++20/C11 1Hz WAL + anti-cheat + clean-room FIT/GPX/TCX/ZIP + H3 v4 + circle clip, `packages/offline-routing-core` C++20/C11 `Valhalla` + `#35` multi-pack tar assembler, `packages/design-system` Figma-backed Token SSOT + neutral SwiftUI/Compose primitives; unified C++20 app binary `TraVerseNativeCore`) + **`RevenueCat`**.

Treat this repository as a **clean slate** during product discovery: avoid importing assumptions from legacy iOS-only prototypes (`TraVerse-ios-v1`) unless a technical spike explicitly asks to cross-reference prior lessons.

## Language Policy

- **Russian (primary founder-facing language)**: `README.md`, `CONTRIBUTING.md`, `SECURITY.md`, `PRODUCT.md`, `docs/product/**`, `docs/research/market/**`, `docs/design/**` (including `CHANGELOG.md`), **all GitHub Issues, PR descriptions, and comments**, **all Figma covers, pages, section descriptions, changelogs, and design notes** (keeping bracketed machine tags `[READY FOR DEV]`, `[EXPERIMENTAL]`, etc.), and all founder-facing discussions.
- **English (code & internal agent infra)**: `AGENTS.md`, `.agents/skills/**`, `docs/agents/**`, `CONTEXT.md`, `docs/adr/**`, `docs/research/tech/**`, source code, identifiers, tests, and Conventional Commit prefixes (`feat|fix|docs|...`; commit/PR summary text may be Russian or English).

## Temporary files and dependency caches (all agents, including QA)

- Coordinators must pass these rules to every worker, including workers on older branches. Each worker owns its cleanup. Keep one private directory per task, record its absolute path in the task log, and put temporary copies, scripts, downloads, logs, probes, captures, emulator data and build outputs there. For a single noninteractive batch use this pattern. Run it from outside scratch, with an absolute TMPDIR. For multiple calls, keep the same directory until the last call and run equivalent cleanup in a finalizer.

```sh
/bin/sh <<'TRAVERSE_BATCH'
  set -eu
  scratch=$(mktemp -d "${TMPDIR:-/tmp}/traverse.XXXXXXXX") || exit 1
  case "$scratch" in /*) ;; *) exit 1 ;; esac
  readonly scratch
  trap 'rm -rf -- "${scratch:?}"' EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
  trap 'exit 129' HUP
  export TMPDIR="$scratch/"
  printf 'Task scratch %s\n' "$scratch"
  # Run foreground steps here. Save required evidence outside scratch before exit.
TRAVERSE_BATCH
```

- Reuse dependency downloads across trusted local worktrees. Keep the existing HOME, Gradle User Home (default ~/.gradle), Kotlin/Native data (~/.konan), Android SDK, and SwiftPM shared cache. Do not copy them into scratch or create per-ticket homes. Keep Gradle build caching enabled. Share writable Gradle caches only between processes that can communicate for locking. For sandboxed or clean-cache tests use an approved read-only dependency seed with a private writable cache, or a fresh private cache if required. Record the exception and remove private copies afterwards.
- Isolate mutable state. Use worktree-local Gradle project outputs, swift build/test --scratch-path "$scratch/spm", and xcodebuild -derivedDataPath "$scratch/dd". For scripts/build-ios-testflight.sh set TRAVERSE_IOS_BUILD_CACHE only if required inputs are available there and preserve release artifacts. Never concurrently write the same build tree, SwiftPM checkout, simulator or AVD. Reuse an idle compatible test device when safe.
- On success, failure, cancellation or handoff, first save required reports, evidence and deliverables to their agreed durable destination. Stop and wait for owned jobs, shut down and delete only disposable devices created by this task by exact ID and device set, and remove all owned temporary files, including those outside scratch. Never sweep shared temp roots, caches, personal devices, user files or another worker's worktree. Follow the normal worktree lifecycle. If interrupted, reconcile recorded paths on resume after confirming ownership and inactivity.
- Before reporting completion, verify the recorded scratch paths and disposable devices are gone. Report cleanup status and the exact path or ID, reason and follow-up for any leftovers. Coordinators must check this at handoff.

## Repository Map

Read the relevant pointer before acting in that area:

- **Source of Truth hierarchy (`README.md` is NEVER an SSOT)**: `README.md` is a human-facing overview/index only — **never** treat `README.md` as authoritative when making technical, architectural, or product decisions. Always verify against the real sources of truth: **source code, build files, schemas, tests, CI workflows, and scripts** (`packages/`, `apps/`, `pipelines/`, `CMakeLists.txt`, `settings.gradle.kts`, `.github/workflows/`, `scripts/`), plus **`docs/adr/`** (accepted architecture), **`CONTEXT.md`** (domain vocabulary), **`PRODUCT.md` / `docs/product/`** (approved product scope), and **Figma `[READY FOR DEV]` / `packages/design-system/tokens/`** (UI & tokens). Whenever `README.md` disagrees with them, trust the code/canonical artifacts and sync `README.md` to match.
- `README.md`, `CONTRIBUTING.md`, `SECURITY.md`, `CHANGELOG.md` — human-facing repository overview (derived, not SSOT), contribution contract, secret-protection policy, and release changelog.
- `PRODUCT.md` — product vision, pillars, non-goals, and open questions; read before any product, market, UX, or scoping task.
- `CONTEXT.md` — canonical domain glossary; read before naming concepts, writing specs, or modeling data.
- `docs/product/` — product specs, 6-pillar grilling checklist (`README.md`), monetization, constraints, and GTM/ASO (`docs/product/gtm/`).
- `docs/research/market/` — primary-source competitor, pricing, and review intel (cycling benchmark list in `README.md`).
- `docs/research/tech/` — technical and MAU unit-cost feasibility spikes (maps, tiles, H3, routing, GPS, APIs/ToS, mobile stack, backend).
- `docs/design/` — **Design-First in Figma** architecture, canonical Figma file pointer, multi-page system, `[READY FOR DEV]` vs `[EXPERIMENTAL]` status rules, cycling edge-state checklist (`README.md`), and mirrored Figma change log (`CHANGELOG.md`).
- `docs/adr/` — Architecture Decision Records (`ADR-001`–`ADR-004` accepted + `ADR-005` Split-Push 4 SDKs & Design System Token SSOT + index in `docs/adr/README.md`).
- `docs/agents/toolbox.md` — active Stage 1 + Stage 2 skills, MCP inventory, and verified `context7` library IDs for the locked stack.
- `docs/agents/orchestration.md` — Orca multi-agent coordinator/worker split, dynamic latest-model selection, and effort routing rules.
- `docs/agents/delivery-workflow.md` — canonical ticket schema, mandatory Verification Flow, visual screenshot inspection, adversarial bug-hunting, and PR gate.
- `docs/agents/review-guidelines.md` — AI PR reviewer constitution (`[P0]`/`[P1]`/`[P2]` rubric, anti-nitpick rules, Antigravity AI Code Review on `gemini-4-carbon` / `gemini-4-neon` with marker `<!-- ai-review:antigravity head=<SHA> reviewer=<model> verdict=<APPROVE|REQUEST_CHANGES> -->`, 100% Gemini-only — no Claude, Codex, or OpenAI, and 2-round closed-loop fix protocol).
- `docs/agents/branching-and-versioning.md` — Trunk-Based branching (`main`, short-lived `<type>/issue-<N>-<slug>`, `release/vX.Y`, `hotfix/vX.Y.Z`), Squash & Merge, branch cleanup, and SemVer / iOS+Android build numbering.

## Skill & MCP Routing Map

Repo-local skills live in `.agents/skills/` (symlinked at `.gemini/skills/` and `.claude/skills/`, read natively by Antigravity and Gemini CLI) alongside global workflow skills. Reach for the matching skill and MCP server automatically for each phase:

| Phase / Trigger | Skills to invoke | MCP / Tools to use |
| --- | --- | --- |
| **Product grilling & decisions** | `grill-with-docs` (`grilling` + `domain-modeling`), `identify-assumptions-new`, `strategy-red-team`, `pre-mortem` | `gh` CLI (Wayfinder tickets) |
| **PRD & spec synthesis** | `create-prd` (product specs), `to-spec` / `to-tickets` (engineering specs) | `gh` CLI |
| **Market & competitor intel** | `competitor-profiling`, `research` | `exa` (deep search), `firecrawl` (scrape pricing/pages) |
| **Monetization, paywall & growth** | `monetization-strategy`, `pricing`, `paywalls`, `onboarding`, `marketing-loops`, `aso`, `product-name`, `apple-appstore-reviewer` | `exa`, `firecrawl` |
| **Geo, API/ToS & MAU cost spikes** | `geo-tech-spike`, `research` | `context7` (SDK/API docs), `exa`, `firecrawl` |
| **Design-First in Figma (DS, components & flows)** | `figma-use`, `figma-generate-design`, `figma-generate-library`, `frontend-design`, `mobile-ios-design`, `mobile-android-design` | `figma` MCP (`create_session`, `search_design_system`, `use_figma`, `get_screenshot`) |
| **UI implementation (Figma → Code) & geo spikes** | `figma-design-to-code`, `figma-swiftui`, `figma-implement-motion`, `figma-code-connect`, `jetpack-compose-performance`, `swiftui-expert-skill` *(global)*, `prototype` *(geo/map physics only)*, `webapp-testing` | `figma` MCP (`get_design_context`, `get_variable_defs`, `get_screenshot`), `playwright` / Stage 2 simulator MCPs |
| **Engineering, verification & QA** | `wayfinder`, `github-milestones-hygiene`, `codebase-design`, `kotlin-api-design`, `kotlin-concurrency-and-flow`, `android-jni-security`, `swift-concurrency` *(global)*, `implement`, `tdd`, `verification-before-completion`, `code-review`, `diagnosing-bugs` | `context7` (verified IDs in `docs/agents/toolbox.md`), `playwright` / Stage 2 simulator MCPs, `gh` CLI |
| **High-stakes architecture / ADR / deep-bug council** | `architecture-council` *(selective, high-leverage only)* | `scripts/arch-council.py` (`agy` Gemini Carbon `high` + `agy` Gemini Neon `high`, dual independent perspectives, read-only) |
| **Orchestrator context hygiene & handoff** | `orchestrator-handoff`, `decisions-inbox` | `scripts/context-budget.py`, `scripts/orchestrator-handoff.py`, `orca`, `orca-decisions` |
| **Store release, TestFlight & Play tracks** | `apple-appstore-reviewer`, `aso` + Stage 2 `asc-*` & `gplay-*` skills (`docs/agents/toolbox.md`) | `./scripts/check-store-compliance.sh` (`mjmirza/app-store-compliance`, auto-enforced before store submits & on `release/v*`), Stage 2 `asc` CLI & `gplay` CLI |

## Delivery, Verification & PR Gate

Full workflow in `docs/agents/delivery-workflow.md`; templates in `.github/ISSUE_TEMPLATE/task.md` and `.github/PULL_REQUEST_TEMPLATE.md`:

- **Design-first in Figma**: all UI screens, user flows, design tokens, and reusable components are designed in Figma under team `TraVerse` (`team::1711867256022457934`, **Figma Professional**, `200 MCP/day`): reusable tokens (unified `Theme` collection with 3 native Variable Modes `AtlasLight` / `AtlasDark` / `SunlightHUD`) and all 25 `COMPONENT_SET` live in the dedicated Team Library **`TraVerse · Design System`** (`01 · Design System (Library)`, `fileKey` & URL in `docs/design/README.md`), while product flows and prototypes live in the canonical **`TraVerse`** file across the 7-page Russian `00–99` architecture (`00 · Обложка и Changelog`, `01 · Дизайн-токены`, `02 · Библиотека компонентов`, `03 · Готово к разработке`, `20 · Прототипы`, `30 · Эксперименты и черновики`, `99 · Архив`) and are logged in `docs/design/CHANGELOG.md` + Figma `Changelog дизайна`. Implementation agents ONLY code founder-approved `[READY FOR DEV]` sections from `03 · Готово к разработке` (never `30 · Эксперименты`, `99 · Архив`, `[EXPERIMENTAL]`, or `[WIP]`) via `figma-design-to-code` and verify visual parity against the Figma screenshot. **Figma Professional MCP quota policy (`200 MCP/day`)**: batch `use_figma` calls rationally per page/section; if the daily Figma MCP call limit is reached, immediately **pause** the Figma task AND its dependent downstream UI DAG (never bypass Design-First in code), continue only independent non-UI tracks, and resume after the daily quota resets.
- **Structured tickets & GitHub hygiene**: every code, architecture, prototype, or behavioral product ticket must pass `--milestone` (enforced across all agents by `.agents/hooks/secret-guard.py`), link as a native `sub_issue` to its milestone's `wayfinder:map` (`github-milestones-hygiene`, audited by `python3 scripts/check-github-hygiene.py --strict`), and define **Context**, **Goal**, **Action Points**, **Acceptance Criteria**, **Verification Flow** (automated checks, user flow, required screenshots, bug hypotheses), **Links**, and **Blocked by**.
- **Test-first & fresh evidence**: build with `tdd` at public seams and apply `verification-before-completion` — no completion or PR claim without fresh test/build/flow output after the final edit.
- **Code Comments & Local Docs Policy**: zero noise comments (no "what the code does" narration, step-by-step recaps, decorative banners, or redundant docblocks repeating signatures). Keep only rare 1-line `WHY / INVARIANT` comments on hidden external traps, platform constraints, or legal/ABI invariants (`16 MB stack`, `NDK r28 c++_static`, `Apple 5.1.3`, `index.bin member #0`, `16 KB ELF`, `14d offline grace`). Keep short `README.md` / `API.md` only at the root of the 4 Split-Push SDKs, `pipelines/`, and `docs/adr/` — do not add extra `.md` files for internal monorepo modules (L1–L3).
- **Visual proof & self-inspection**: capture screenshots for every UI/map/prototype state, visually inspect each PNG before attaching, and upload to the private `pr-assets` branch via `./scripts/pr-screenshot.sh` so images render inline in the PR.
- **Adversarial bug hunt, lightweight README/ADR check, PR CI watch, hard Code Review merge gate & merge-to-green**: test 3–5 concrete bug hypotheses, verify `python3 scripts/check-readme-sync.py --diff-base origin/main` (enforced by `.agents/hooks/secret-guard.py` before non-draft `gh pr create`/`gh pr ready` and in `pr-checks.yml` — checks top-level modules, `docs/adr/README.md` index, and zero broken links without forcing per-file README churn), run `code-review` (Standards + Spec) against `main`, verify every Acceptance Criterion checkbox in the PR template, and run `python3 scripts/check-pr-merge-gate.py <PR> --wait`. **AI Code Review is a hard merge blocker** (`.github/workflows/ai-review-gate.yml` + `scripts/check-pr-merge-gate.py` + `gh pr merge` blocked in `.agents/hooks/secret-guard.py` until Antigravity AI Code Review posts `<!-- ai-review:antigravity head=<SHA> reviewer=<model> verdict=APPROVE -->` on the latest SHA with zero unresolved threads; 100% Antigravity / Gemini-only — no Claude, Codex, or OpenAI): tiered Antigravity Gemini reviewers use `gemini-4-carbon` (`--effort high`, via QA bot / separate read-only worker) for high-risk PRs (new core modules, C++/JNI/KMP/SQLite/crypto/anti-cheat, security/secrets/privacy, architecture/ADRs, large multi-module features), and `gemini-4-neon` (`--effort high`, separate read-only worker) for smaller UI, docs, CI/YAML/`Info.plist`/script tweaks, unit tests, and chore PRs. Perform **critical triage** on every finding against actual code and `docs/adr/` — fix valid `[P0]`/`[P1]` on the same branch with a regression test, and **reject & resolve** false positives, nitpicks, or speculative micro-races with ADR/spec citations (never edit code blindly to appease a reviewer). **Hard stop-gap after 2 rounds**: if open or disputed threads remain after Round 2, STOP and escalate the thread list to the coordinator (`orca orchestration ask`) / founder for arbitration (never run Round 3+ silently); once CI and `AI Code Review Gate` are green and merge is authorized, finish with `gh pr merge <PR> --squash --delete-branch` and verify post-merge `main` CI passes.

## Review guidelines

Canonical PR review rules for **Antigravity AI Code Review** (100% Gemini-only — no Claude, Codex, or OpenAI: `gemini-4-carbon` at `--effort high` via QA bot / separate read-only worker for high-risk PRs — new core modules, C++/JNI/KMP/SQLite/crypto/anti-cheat, security/secrets/privacy, architecture/ADRs, large multi-module features; `gemini-4-neon` at `--effort high` in a separate read-only worker for smaller UI, docs, CI/YAML/`Info.plist`/script tweaks, unit tests, and chore PRs). Post reviews with the structured marker `<!-- ai-review:antigravity head=<SHA> reviewer=<model> verdict=<APPROVE|REQUEST_CHANGES> -->` (or via `python3 scripts/check-pr-merge-gate.py <PR> --post-review --reviewer <model> --verdict <APPROVE|REQUEST_CHANGES> --body-file <file>`). Full rubric in `docs/agents/review-guidelines.md`:

- **Language**: Write all PR review comments and summaries in **Russian** (keep code identifiers, paths, and `CONTEXT.md` terms intact).
- **Flag `[P0]` (Blockers)**: secret/PII/home-GPS leaks, security holes, offline Ride/Track/Hex data loss or broken sync, crashes, Strava/Apple/Google/map ToS violations, UI built without an approved `[READY FOR DEV]` Figma section (`docs/design/README.md`), unmet ticket Acceptance Criteria, or violations of `CONTEXT.md` / `docs/adr/`.
- **Flag `[P1]` (Real bugs)**: H3/geo/mileage/anti-cheat math bugs, offline/GPS-drift/tunnel/permission-denial failures, race conditions or duplicate imports, battery/memory leaks, outdoor readability / <44pt tap targets, or missing regression tests on critical public seams.
- **Do NOT flag (zero nitpicks)**: formatting/whitespace handled by linters, subjective renames outside `CONTEXT.md`, speculative abstractions, or missing comments/docblocks on self-evident code. Flag widespread comment noise or redundant internal `.md` docs at most as `[P2]` (non-blocking, unless a comment misstates an invariant). If no `P0`/`P1` exist, reply concisely: `Проверено: критичных проблем (P0/P1) не обнаружено.`

## Security & Secrets Hygiene

Full policy in `SECURITY.md`, enforced across **all** agents by `.githooks/`, `.github/workflows/security.yml`, and the unified cross-agent pre-tool guard `.agents/hooks/secret-guard.py` (wired into `.agents/hooks.json`, `.claude/settings.json`, `.codex/hooks.json`, `.gemini/settings.json`, and `.cursor/hooks.json`):

- Store credentials only in gitignored local `.env` or secret managers (document placeholders in `.env.example`); keep `.mcp.json`, commits, GitHub Issues, PR bodies, comments, and screenshots strictly secret-free and PII-free.
- Follow Conventional Commits (`feat|fix|docs|chore|refactor|test|ci|build|perf|style|revert|research(scope): summary`) and run `./scripts/setup-hooks.sh` in fresh clones.

## Multi-Agent & Orca Conventions

- **Single canonical harness rule**: every harness customization (instructions, skills, pre-tool hooks, MCP manifests, Git hooks) lives in one canonical implementation under `.agents/` and `scripts/` for **100% Antigravity / Gemini** workflows (legacy compatibility hook manifests `.claude/settings.json`, `.codex/hooks.json`, `.cursor/hooks.json` and `CLAUDE.md` symlink are kept intact for CI JSON validation, not active model routing).
- `AGENTS.md` is the single source of truth; `GEMINI.md` (and legacy `CLAUDE.md`) are symlinks to it. Edit `AGENTS.md` directly.
- **Orchestration & model routing — 100% Antigravity / Gemini-only (no Claude, Codex, or OpenAI)** (full policy in `docs/agents/orchestration.md`):
  - **Coordinator**: `antigravity` on the latest **Gemini Neon** (baseline `gemini-4-neon`).
  - **Engineering, Design-First, product, market, web & technical research workers**: separate `antigravity` workers on the latest **Gemini Neon** (baseline `gemini-4-neon`, default `--effort high`).
  - **Independent AI Code Review Gate**: `antigravity` on the latest **Gemini Carbon** (`gemini-4-carbon`, `--effort high`, via QA bot / separate read-only worker) for high-risk / SQLite / native / security / multi-module PRs, and `antigravity` on the latest **Gemini Neon** (`gemini-4-neon`, `--effort high`) for smaller UI / docs / CI PRs.
  - **Architecture Advisory Council (selective, high-leverage only)**: for core module plans, hard-to-reverse ADRs, framework choices, contested trade-offs, or stubborn bugs, run parallel read-only dual-Gemini critiques via `architecture-council` (`scripts/arch-council.py`): latest **Gemini Carbon** (`gemini-4-carbon`, `--effort high`, adversarial/risk lens) + latest **Gemini Neon** (`gemini-4-neon`, `--effort high`, systems/alternatives lens) via Antigravity (`agy`), then synthesize what to accept, reject, or escalate to the founder.
- **Branching, PR-only `main`, milestones & versioning** (`docs/agents/branching-and-versioning.md`): Trunk-Based Development on `main` (NO long-lived `develop`/`epic` branches — track milestones via GitHub Milestones + Feature Flags); **all pushes to GitHub `origin/main` MUST go through a Pull Request** (direct `git push origin main` is blocked by `.agents/hooks/secret-guard.py`), rebase on `origin/main`, merge via Squash & Merge (`--delete-branch`), use `release/vX.Y` only for store stabilization, and tag releases with SemVer `vX.Y.Z` + `CHANGELOG.md`.
- **Always stay synced with `origin/main` & latest harness**: `SessionStart` hooks (`.agents/hooks/session-sync.py` → `scripts/sync-main.sh`, wired into `.agents/hooks.json` and `.gemini/settings.json`) auto fast-forward clean `main` and alert stale branches when harness files change. Coordinator MUST run `./scripts/sync-main.sh --force-fetch` before spawning any new worktree/task; workers run `./scripts/sync-main.sh --apply` at task start, between major phases, and before opening/updating a PR.
- **Orchestrator context hygiene & owner-approved handoff** (`orchestrator-handoff` skill, `docs/agents/orchestration.md`): `.agents/hooks/context-watch.py` (wired into Antigravity `PreInvocation` and Gemini `BeforeAgent`) + `scripts/context-budget.py` monitor `main`-branch orchestrators. After completing a logical block when context is heavy (`>= 55–70%` or compacted) or before a distinct new phase, propose a handoff to the founder (via Decisions if connected, else chat); **only after explicit founder OK**, run `scripts/orchestrator-handoff.py --approved-by-owner` to spawn a fresh orchestrator with the **exact same agent, model, and effort**, **Decisions panel automatically connected (`orca-decisions connect`)**, fresh `origin/main`, and the handoff brief.
- **One task = one isolated worktree linked to GitHub**: every repo-changing task runs in its own Orca child worktree (`--worktree new-child --name issue-<N>-<slug>`), linked immediately via `orca worktree set --worktree <sel> --issue <N> --workspace-status in-progress`, and linked to its PR via `orca worktree set --worktree current --pr <PR> --workspace-status in-review --unread`.
- Claim a GitHub issue (`gh issue edit <n> --add-assignee @me`) before starting work so concurrent Antigravity / Gemini sessions never collide.
- Resolve at most one Wayfinder decision ticket per HITL session; AFK `wayfinder:research` tickets may fan out in parallel.

## Agent skills

### Issue tracker

GitHub Issues on `iiiivaska/TraVerse` via the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

Default five-role triage vocabulary (`needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`). See `docs/agents/triage-labels.md`.

### Domain docs

Single-context layout (`CONTEXT.md` at repo root + `docs/adr/`). See `docs/agents/domain.md`.
