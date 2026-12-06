# TraVerse *(working name — final brand TBD)*

[![Security & Secret Scan](https://github.com/iiiivaska/TraVerse/actions/workflows/security.yml/badge.svg)](https://github.com/iiiivaska/TraVerse/actions/workflows/security.yml)
[![PR Hygiene & Harness Checks](https://github.com/iiiivaska/TraVerse/actions/workflows/pr-checks.yml/badge.svg)](https://github.com/iiiivaska/TraVerse/actions/workflows/pr-checks.yml)

> **Global, offline-first cycling exploration app (iOS + Android)** turning the real world into a **Fog of War** discovery map with hexagonal territories, gamification, friend fog comparison, group rides, bike garage maintenance, and external activity imports.

---

## Product Pillars

| Pillar | What it delivers |
| --- | --- |
| **Fog of War & Global Hexes** | The world map starts covered in fog; cycling Tracks reveal the map along your ride, unlock global Hexes, and progress exploration Achievements. |
| **Offline-First Routes & Recording** | Plan cycling Routes and record reliable GPS Tracks with zero cellular signal while viewing already revealed Territory offline. |
| **Social Comparison & Group Rides** | Compare revealed Fog of War and Hexes with Friends and ride together in Group Rides — exploration and community first, not fitness/FTP coaching. |
| **Bike Garage** | Track multiple Bikes, cumulative mileage per bike, and distance/time-based Maintenance Schedules. |
| **Activity Imports** | Ingest cycling history from Strava, Apple Health, Android Health Connect, and GPX/FIT files within official API/ToS boundaries. |

See [`PRODUCT.md`](PRODUCT.md) *(Russian)* for the product brief and [`CONTEXT.md`](CONTEXT.md) *(English)* for the canonical domain glossary.

---

## Project Stage & Research Index

This repository is currently in **Stage 1: Product Discovery, Technical Feasibility & Specification** (tracked on [Wayfinder Map #1](https://github.com/iiiivaska/TraVerse/issues/1)). Mobile and backend tech stacks remain intentionally **TBD** until product specs and feasibility gates settle into ADRs (`docs/adr/`).

| Track | Artifact | Status |
| --- | --- | --- |
| **Product Brief** | [`PRODUCT.md`](PRODUCT.md) | Active draft |
| **Domain Glossary** | [`CONTEXT.md`](CONTEXT.md) | Active canonical vocabulary |
| **Market & Competitors (#2)** | [`docs/research/market/competitors-and-pricing.md`](docs/research/market/competitors-and-pricing.md) | Completed |
| **Import APIs & ToS (#3)** | [`docs/research/tech/activity-imports-api-tos.md`](docs/research/tech/activity-imports-api-tos.md) | Completed |
| **Maps, Routing & MAU Cost Model (#4)** | [`docs/research/tech/maps-routing-unit-economics.md`](docs/research/tech/maps-routing-unit-economics.md) | Completed |
| **Naming & Collision Audit (#5)** | [`docs/product/gtm/naming-audit.md`](docs/product/gtm/naming-audit.md) | Completed |
| **Product Specifications (#6–#10)** | [`docs/product/`](docs/product/README.md) | Next (Stage 1 grilling) |

---

## Repository Structure

```text
.
├── AGENTS.md                        # Cross-agent single source of truth (CLAUDE.md & GEMINI.md symlink here)
├── PRODUCT.md                       # Product vision, pillars, non-goals, and open questions (RU)
├── CONTEXT.md                       # Canonical domain glossary, zero implementation details (EN)
├── CONTRIBUTING.md                  # Branching, Conventional Commits, TDD, Verification Flow & PR gate
├── SECURITY.md                      # Secret protection policy, forbidden files & incident checklist
├── .agents/
│   ├── skills/                      # 19 curated project skills (symlinked at .claude/skills/ & .gemini/skills/)
│   ├── hooks/secret-guard.py        # Single canonical cross-agent PreToolUse / BeforeTool guard
│   └── hooks.json                   # Antigravity PreToolUse hook wiring
├── .claude/                         # Claude Code settings.json (hooks + permissions.deny) & skills symlink
├── .codex/                          # OpenAI Codex hooks.json (PreToolUse for Bash & apply_patch)
├── .gemini/                         # Gemini CLI settings.json (BeforeTool) & skills symlink
├── .cursor/                         # Cursor hooks.json (beforeShellExecution & preToolUse)
├── .githooks/                       # Local pre-commit (+ gitleaks), commit-msg & pre-push hooks
├── .github/
│   ├── ISSUE_TEMPLATE/              # Structured task & bug templates (with Verification Flow)
│   ├── PULL_REQUEST_TEMPLATE.md     # PR verification gate (AC table, screenshots, bug hypotheses)
│   └── workflows/                   # CI secret scanning (Gitleaks + built-in) & PR hygiene checks
├── .mcp.json                        # Project MCP config (Context7, Exa, Firecrawl, Figma, Playwright — zero secrets)
├── docs/
│   ├── agents/                      # Issue tracker, orchestration routing, delivery workflow & Stage 2 toolbox
│   ├── product/                     # Product specs, monetization, constraints & GTM/ASO (RU)
│   ├── research/market/             # Primary-source competitor & review teardowns (RU)
│   ├── research/tech/               # Geo, API/ToS, architecture & MAU cost spikes (EN)
│   ├── design/                      # Design-First Figma workflow, Design System guide & cycling edge states
│   └── adr/                         # Architecture Decision Records (created lazily)
└── scripts/
    ├── setup-hooks.sh               # Enable .githooks across repo and all linked Orca worktrees
    ├── check-secrets.py             # Zero-dependency secret & forbidden-file scanner
    └── pr-screenshot.sh             # Upload private PR verification screenshots to orphan `pr-assets` branch
```

---

## Quickstart

### 1. Clone and enable mandatory local Git hooks

```bash
git clone https://github.com/iiiivaska/TraVerse.git
cd TraVerse
./scripts/setup-hooks.sh
```

Running `./scripts/setup-hooks.sh` configures `core.hooksPath = .githooks` once in `.git/config`, automatically protecting the main checkout and every linked Orca Git worktree.

### 2. Verify security tooling

```bash
python3 scripts/check-secrets.py --self-test
python3 scripts/check-secrets.py --all
```

Optional extra local scanner layer:

```bash
brew install gitleaks
```

### 3. Local environment variables (when needed)

```bash
cp .env.example .env
```

Never commit `.env` or real credentials. See [`SECURITY.md`](SECURITY.md) for the full secret hygiene policy.

---

## Multi-Agent Engineering Harness

This repository is engineered with **strict cross-agent parity** across **Antigravity (Gemini)**, **Claude Code**, **OpenAI Codex**, **Gemini CLI**, **Cursor**, **Orca**, and any future CLI/IDE agent:

| Runtime | Instructions | Skills | Pre-Tool Security Hook | Git & CI Gates |
| --- | --- | --- | --- | --- |
| **Antigravity** | `AGENTS.md` / `GEMINI.md` | `.agents/skills/` | [`.agents/hooks.json`](.agents/hooks.json) | `.githooks/` + GitHub Actions |
| **Claude Code** | `CLAUDE.md` → `AGENTS.md` | `.claude/skills/` → `.agents/skills/` | [`.claude/settings.json`](.claude/settings.json) *(hooks + `permissions.deny`)* | `.githooks/` + GitHub Actions |
| **OpenAI Codex** | `AGENTS.md` | `.agents/skills/` | [`.codex/hooks.json`](.codex/hooks.json) *(trust repo once via `/hooks`)* | `.githooks/` + GitHub Actions |
| **Gemini CLI** | `GEMINI.md` → `AGENTS.md` | `.gemini/skills/` → `.agents/skills/` | [`.gemini/settings.json`](.gemini/settings.json) | `.githooks/` + GitHub Actions |
| **Cursor** | `AGENTS.md` | `.agents/skills/` | [`.cursor/hooks.json`](.cursor/hooks.json) | `.githooks/` + GitHub Actions |
| **Any other agent** | `AGENTS.md` | `.agents/skills/` | — | `.githooks/` + GitHub Actions |

- **Single source of truth**: [`AGENTS.md`](AGENTS.md) for rules, `.agents/skills/` for skills, and [`.agents/hooks/secret-guard.py`](.agents/hooks/secret-guard.py) for pre-tool security enforcement.
- **Role & model routing**: [`docs/agents/orchestration.md`](docs/agents/orchestration.md) — Antigravity (`Gemini Neon`) coordinates and handles technical spikes, architecture, prototypes, and code; Codex (`Sol`/`Astra`) handles market/web research, naming, and GTM/ASO. Every repo-changing task runs in an isolated Orca worktree natively linked to its GitHub Issue and PR.
- **Design-First in Figma**: [`docs/design/README.md`](docs/design/README.md) — Design System tokens, component library, and full user flows are designed and approved in Figma first; a separate implementation agent translates approved Figma nodes into code and verifies visual parity.
- **Delivery & verification gate**: [`docs/agents/delivery-workflow.md`](docs/agents/delivery-workflow.md) — structured tickets with `Verification Flow`, TDD at public seams, `verification-before-completion`, visual screenshot self-inspection via `./scripts/pr-screenshot.sh`, 3–5 adversarial bug hypotheses, and two-axis `code-review`.
- **Toolbox & Stage 2 catalog**: [`docs/agents/toolbox.md`](docs/agents/toolbox.md) — active Stage 1 skills/MCPs plus vetted Stage 2 mobile (`expo/skills`, `SwiftUI`, `android/skills`, `mobile-mcp`, `XcodeBuildMCP`, `Sosumi`) and store release tooling (`asc` for App Store Connect/TestFlight, `gplay` for Google Play tracks).

---

## Security & Governance

- **Four-layer secret protection**: `.gitignore` + unified cross-agent pre-tool guard ([`.agents/hooks/secret-guard.py`](.agents/hooks/secret-guard.py) wired into Antigravity, Claude Code, Codex, Gemini CLI, and Cursor) + local `.githooks/` (`pre-commit` with `gitleaks`, `commit-msg`, `pre-push`) + GitHub Actions CI (`security.yml` with Gitleaks + `scripts/check-secrets.py`).
- **Contribution rules**: [`CONTRIBUTING.md`](CONTRIBUTING.md)
- **Security policy & incident playbook**: [`SECURITY.md`](SECURITY.md)
