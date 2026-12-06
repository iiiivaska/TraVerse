# Design-First Workflow & Figma Architecture (`docs/design/`)

TraVerse follows a strict **Design-First in Figma** workflow with an explicit, machine-readable Figma organization system so neither humans nor AI agents ever lose track of what is experimental vs. approved for engineering.

> **Golden Rule**: No production UI code without a founder-approved **`[READY FOR DEV]`** Figma design built from canonical Design Tokens and Component Library instances.

All UI copy, labels, and entities follow [`CONTEXT.md`](../../CONTEXT.md). Every design change is logged in both Figma (`00 · Cover & Changelog`) and [`docs/design/CHANGELOG.md`](CHANGELOG.md).

---

## 1. Canonical Figma File

- **Document**: `TraVerse` *(single canonical Design System, Component Library, Flows & Prototypes)*
- **Figma URL**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse
- **File Key**: `qUk9Mi2T6aDBg2O11pd6We`
- **Live Pages & Section IDs** *(current Figma Starter 3-page layout; see Section 2 for Pro expansion)*:
  - `00 · System & Changelog` (`0:1`) — Cover (`13:2`), Visual Changelog (`13:53`), `[SYSTEM] 01 · Design Tokens` (`13:72`), `[SYSTEM] 02 · Component Library` (`13:73`)
  - `01 · Ready for Dev` (`12:2`) — Header (`13:74`), `[READY FOR DEV] Core Flows` (`13:79`)
  - `02 · Prototypes & Experiments` (`12:3`) — Header (`13:80`), `[PROTOTYPE] Interactive User Flows` (`13:85`), `[EXPERIMENTAL] Sandbox & Explorations` (`13:86`), `[DEPRECATED] Archive` (`13:87`)
- **Access & Security Hygiene**:
  - Keep sharing set to **Only people invited** (never "Anyone with the link can view/edit").
  - Storing the Figma URL / `fileKey` in this private repo is safe (access remains gated by Figma OAuth / file permissions) and prevents agents from creating duplicate Figma files.
  - **Never** commit Figma personal access tokens (`figd_...`) or place real user PII, home GPS coordinates, or API keys in Figma frames. Authenticate exclusively via Figma MCP OAuth.

---

## 2. Multi-Page Figma Architecture (No Single-Page Dumps)

Never dump screens, components, and experiments into an unlabeled pile. Every artifact lives on its designated page and labeled Figma Section:

### Active Layout (Figma Starter — 3 Pages + Strict Sections)

| Page (ID) | Audience | Sections & Contents | Engineering Read Policy |
| --- | --- | --- | --- |
| `00 · System & Changelog` (`0:1`) | Humans & Agents | Cover (`13:2`), Visual **Design Changelog** (`13:53`, mirrored in [`docs/design/CHANGELOG.md`](CHANGELOG.md)), `[SYSTEM] 01 · Design Tokens` (`13:72`), `[SYSTEM] 02 · Component Library` (`13:73`). | Read Changelog first; pull `get_variable_defs` & component instances from here. |
| `01 · Ready for Dev` (`12:2`) | Design Review & Dev | **Approved, production-ready flows and hi-fi screens** grouped into per-epic Figma Sections (`[READY FOR DEV] <Epic> (#<N>)` / `[IMPLEMENTED] <Epic> (#<N> · PR #<PR>)`), covering happy path + cycling edge states. | **THE ONLY page Implementation Agents may code from** (sections marked `[READY FOR DEV]`). |
| `02 · Prototypes & Experiments` (`12:3`) | Design & Founder | `[PROTOTYPE]` clickable user journeys (`13:85`), `[EXPERIMENTAL]` / `[WIP]` / `[IN REVIEW]` sandbox explorations (`13:86`), and `[DEPRECATED]` Archive (`13:87`). | **FORBIDDEN for Implementation Agents** — never translate into production code directly. |

> **Expansion on Figma Professional+ (unlimited pages)**: If upgraded later, promote `[SYSTEM] 01 · Design Tokens`, `[SYSTEM] 02 · Component Library`, `20 · Prototypes`, `30 · Experiments & Sandbox`, `99 · Archive`, and per-epic `03`–`08 · Ready — <Epic>` sections into their own top-level pages while preserving the exact same section status prefixes and changelog workflow.

---

## 3. Machine-Readable Statuses & Naming Convention

AI agents inspect Figma structure via node names (`get_metadata`). Generic names like `Frame 412` or color-only badges cause mistakes. Enforce strict naming everywhere:

### Section Status Prefixes (Required on Every Flow Section)

| Prefix | Meaning | Allowed Location | Implementation Agent Action |
| --- | --- | --- | --- |
| `[SYSTEM]` | Canonical Design Tokens & Component Library | `00 · System & Changelog` (`13:72`, `13:73`) | **Reuse** tokens & instances |
| `[PROTOTYPE]` | Clickable interactive user journeys | `02 · Prototypes & Experiments` (`13:85`) | **Reference** transitions/navigation |
| `[EXPERIMENTAL]` | Rough idea / exploration / A/B test | `02 · Prototypes & Experiments` (`13:86`) | **Ignore** (do not implement) |
| `[WIP]` | Active design work in progress by Design Agent | `02 · Prototypes & Experiments` (`13:86`) | **Ignore** (do not implement) |
| `[IN REVIEW]` | Design complete; awaiting founder sign-off | `02 · Prototypes & Experiments` (`13:85` / `13:86`) | **Blocked** (wait for founder approval) |
| `[READY FOR DEV]` | Founder-approved! Frozen for implementation | `01 · Ready for Dev` (`12:2`) | **Implement** via Figma → Code workflow |
| `[IMPLEMENTED]` | Shipped in code & visual parity verified | `01 · Ready for Dev` (`12:2`) | **Reference** (keep synced if later revised) |
| `[DEPRECATED]` | Replaced by newer design | `02 · Prototypes & Experiments` → Archive (`13:87`) | **Ignore** |

Example section names:
- `[READY FOR DEV] Cold-Start Fog Onboarding (#14)`
- `[IMPLEMENTED] Ride HUD Active & Offline (#18 · PR #24)`
- `[EXPERIMENTAL] Hex Reveal Glow Variant B`

### Screen & Component Frame Naming
- **Screens**: `<Epic>/<Screen>/<State>` — e.g. `Map/Home/Default`, `Map/Home/Offline`, `Map/Home/ColdStartFog`, `RideHUD/Active/SunlightHighContrast`, `Garage/BikeDetail/MaintenanceDue`.
- **Components**: `<Category>/<Component>` with explicit variant properties (`State=Default|Pressed|Disabled|Loading`, `Theme=Light|Dark|Outdoor`, `Size=S|M|L`).
- **Zero raw duplicates**: Screens MUST use live `INSTANCE` nodes from `02 · Component Library` and bound Variables from `01 · Design Tokens`. If a reusable pattern does not exist yet, create it in `02 · Component Library` first.

---

## 4. Dual Design Changelog (Figma + Git)

Every meaningful change in Figma (new/edited token, component change, flow moved to `[READY FOR DEV]`, or design revision after implementation) MUST be recorded in **two places** in the same task:

1. **In Figma (`00 · System & Changelog`, node `13:53`)**: prepend a row/entry to the visual Changelog frame so the founder immediately sees what changed when opening Figma.
2. **In Git ([`docs/design/CHANGELOG.md`](CHANGELOG.md))**: prepend the matching structured entry with date, revision ID, page, exact Figma node URL (`?node-id=...`), status transition, breaking token/component notes, and linked GitHub Issue/PR.

**Why both?** Humans get visual clarity inside Figma, while AI agents (Antigravity, Claude Code, Codex) can read `docs/design/CHANGELOG.md` locally in milliseconds to see exactly what changed since the last PR — without scanning the entire Figma file or burning MCP rate limits.

---

## 5. Two-Stage Agent Handoff (Design → Approval → Code)

Design authoring and UI implementation are **strictly separated** into different tickets and agent sessions:

### Stage A — Design Agent (Figma Authoring)
- **Trigger**: Approved product spec in `docs/product/` + a `design/issue-<N>-<slug>` ticket.
- **Required skills & MCP**: `figma-use` *(mandatory before `use_figma`)*, `figma-generate-design` / `figma-generate-library`, `frontend-design`, `mobile-ios-design`, `mobile-android-design`, plus `figma` MCP.
- **Rules**:
  1. Read `docs/design/CHANGELOG.md` first, then call `create_session` with the canonical `fileKey`, followed by `search_design_system` and `get_libraries` — always reuse existing tokens and components.
  2. Author new explorations/drafts on `02 · Prototypes & Experiments` (`12:3`) inside `[EXPERIMENTAL]` / `[WIP] <Flow> (#<N>)` (and clickable flows inside `[PROTOTYPE]` `13:85`).
  3. Add any new reusable primitives on `00 · System & Changelog` (`0:1`) inside `[SYSTEM] 01 · Design Tokens` (`13:72`) / `[SYSTEM] 02 · Component Library` (`13:73`) first, then instantiate them.
  4. Cover every applicable item from the **Mandatory Cycling Edge-State Checklist** below.
  5. Self-inspect every created frame via `get_screenshot`, mark the section `[IN REVIEW]`, update both Changelogs (`00 · System & Changelog` `13:53` + `docs/design/CHANGELOG.md`), and hand off exact Figma `?node-id=...` URLs to the founder.
  6. **Never** write production UI code in a design ticket.

### Stage B — Founder Review & Promotion Gate
- Founder reviews tokens, components, prototypes, and flows directly in Figma.
- On approval, the approved section is promoted to `01 · Ready for Dev` (`12:2`) with prefix **`[READY FOR DEV]`**, logged in both Changelogs, and linked in the engineering ticket.

### Stage C — Implementation Agent (Figma → Code)
- **Trigger**: Separate `feat/issue-<N>-<slug>` ticket referencing **`[READY FOR DEV]`** Figma node URL(s) (blocked on Stage B).
- **Required skills & MCP**: `figma-design-to-code` *(mandatory before `get_design_context`)*, `figma-swiftui` (for SwiftUI), `figma-implement-motion` (when motion exists), `figma-code-connect` (to map Figma components to code), plus `figma` MCP.
- **Rules**:
  1. Check `docs/design/CHANGELOG.md` and verify the target section is `[READY FOR DEV]` on `01 · Ready for Dev` (`12:2`) — refuse if it is still on `02 · Prototypes & Experiments` or marked `[EXPERIMENTAL]` / `[WIP]`.
  2. Call `create_session`, `get_variable_defs`, `get_design_context`, and `get_screenshot` on the approved Figma node(s).
  3. Translate Figma variables to codebase design tokens and reuse/add shared UI components (maintain Code Connect mappings via `figma-code-connect`).
  4. In the PR Verification Flow, capture rendered app screenshots and explicitly verify **visual parity** against the approved Figma screenshot.
  5. Once merged, update the section prefix to `[IMPLEMENTED] <Flow> (#<N> · PR #<PR>)` and add a concise line in `docs/design/CHANGELOG.md`.

### Exception: Throwaway Interactive Geo/Canvas Prototypes (`docs/design/prototypes/`)
- Standalone HTML/JS prototypes (`prototypes/<slug>.html`) are allowed **only** for testing interactive map/canvas/gesture physics that Figma cannot simulate (Fog of War hex shader/mask performance, GPS smoothing, offline tile rendering) — never to bypass the Figma Design System, component library, or screen flows.

---

## 6. Mandatory Cycling Edge-State Checklist

Verify every Figma flow, component, and UI implementation against every applicable case:

- **Cold-start onboarding**: first open on a fully fogged map — time to rewarding reveal (historical Activity Import vs first short Ride).
- **Outdoor riding ergonomics**: bright sunlight legibility, dark/light/high-contrast map contrast, one-handed or gloved tap targets, glanceable HUD while moving.
- **Offline & degraded connectivity**: starting, pausing, finishing a Ride, viewing revealed Fog of War, and browsing cached Routes with zero signal; later sync reconciliation.
- **GPS anomalies**: urban canyon drift, tunnel dropouts, cafe pause clusters, and accidental car/train recording (anti-cheat or trim prompt).
- **Location privacy**: home/work privacy zone masking on shared Territory without breaking the Rider's personal map.
- **Group Rides**: Friend invite, late join, offline participant disconnect, and post-ride combined/compared Hex reveal.
