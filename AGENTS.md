# TraVerse (working name; candidate: RideVerse)

Global, offline-first cycling exploration app (iOS + Android) centered on Fog of War, hex discovery, gamification, friend fog comparison, group rides, bike garage, and activity imports. Tech stack and backend architecture are **TBD** until product grilling and technical spikes settle constraints.

Treat this repository as a **clean slate** during product discovery: avoid importing assumptions from legacy iOS-only prototypes (`TraVerse-ios-v1`) unless a technical spike explicitly asks to cross-reference prior lessons.

## Language Policy

- **Russian**: `PRODUCT.md`, `docs/product/**`, `docs/research/market/**`, and founder-facing product discussions.
- **English**: `AGENTS.md`, `.agents/skills/**`, `docs/agents/**`, `CONTEXT.md`, `docs/adr/**`, `docs/research/tech/**`, code, technical specs, and git commit messages.

## Repository Map

Read the relevant pointer before acting in that area:

- `PRODUCT.md` — product vision, pillars, non-goals, and open questions; read before any product, market, UX, or scoping task.
- `CONTEXT.md` — canonical domain glossary; read before naming concepts, writing specs, or modeling data.
- `docs/product/` — product specs, audience/JTBD, monetization, constraints, and GTM/ASO (`docs/product/gtm/`).
- `docs/research/market/` — primary-source competitor, pricing, store-review, and market intel reports.
- `docs/research/tech/` — technical and unit-cost feasibility spikes (maps, tiles, H3, routing, GPS, APIs/ToS, mobile stack, backend).
- `docs/design/` — user flows, cycling edge states, and throwaway interactive prototypes.
- `docs/adr/` — Architecture Decision Records (created lazily for hard-to-reverse trade-offs only).

## Project Skills

Repo-local skills live in `.agents/skills/` (symlinked at `.claude/skills/` so Gemini/Antigravity, Claude Code, Codex, and Orca share one source):

- `product-grilling` — structured product stress-test (audience, features, monetization, unit economics, constraints) writing specs to `docs/product/`.
- `market-intel` — primary-source competitor, pricing, and store-review analysis writing to `docs/research/market/`.
- `geo-tech-spike` — geospatial, mapping, routing, API/ToS, and MAU cost-model feasibility spikes writing to `docs/research/tech/`.
- `gtm-aso` — naming checks, distribution channels, paywall hypotheses, and App Store / Google Play ASO writing to `docs/product/gtm/`.
- `ux-flow-prototype` — cycling user flows, edge-state checklists, and throwaway interactive prototypes in `docs/design/`.

Combine these with the global workflow skills (`wayfinder`, `grilling`, `domain-modeling`, `research`, `prototype`, `to-spec`, `to-tickets`, `triage`, `implement`, `tdd`, `code-review`, `diagnosing-bugs`).

## Multi-Agent & Orca Conventions

- `AGENTS.md` is the single source of truth; `CLAUDE.md` and `GEMINI.md` are symlinks to it. Edit `AGENTS.md` directly.
- Isolate parallel agent work in separate Orca worktrees and branches (`research/<slug>`, `product/<slug>`, `design/<slug>`, `feat/<slug>`).
- Claim a GitHub issue (`gh issue edit <n> --add-assignee @me`) before starting work so concurrent Gemini, Claude, and Codex sessions never collide.
- Resolve at most one Wayfinder decision ticket per HITL session; AFK `wayfinder:research` tickets may fan out in parallel.

## Agent skills

### Issue tracker

GitHub Issues on `iiiivaska/TraVerse` via the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

Default five-role triage vocabulary (`needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`). See `docs/agents/triage-labels.md`.

### Domain docs

Single-context layout (`CONTEXT.md` at repo root + `docs/adr/`). See `docs/agents/domain.md`.
