# Design-First Workflow & Figma Source of Truth (`docs/design/`)

TraVerse follows a strict **Design-First in Figma** workflow for all user interfaces:

> **No production UI code without an approved Figma design.** Every screen, user flow, token, and reusable component is designed in Figma first, reviewed and approved by the founder, and **only then** translated into code by a separate implementation agent.

All UI copy, labels, and entities follow [`CONTEXT.md`](../../CONTEXT.md).

---

## 1. Canonical Figma File

- **Document**: `TraVerse` *(canonical Design System, Component Library & Flows)*
- **Figma URL**: `TBD — add canonical https://www.figma.com/design/<fileKey>/... URL once shared`
- **File Key**: `TBD`
- **Access & Security Hygiene**:
  - Keep the Figma file **private / invite-only** (never "Anyone with the link can view/edit").
  - Storing the Figma URL / `fileKey` in this private repo is safe (access still requires Figma OAuth / file permissions) and prevents agents from creating duplicate files.
  - **Never** commit Figma personal access tokens (`figd_...`) or place real user PII / home GPS coordinates / API keys inside Figma frames. Authenticate exclusively via Figma MCP OAuth.

---

## 2. Recommended Figma Page Architecture

Every Design Agent authoring inside the canonical `TraVerse` file keeps pages organized cleanly:

| Page | Purpose |
| --- | --- |
| `00 · Cover & Status` | File overview and frame status badges (`Draft` / `In Review` / `Approved for Dev` / `Implemented`). |
| `01 · Design Tokens` | Figma Variables & Styles: color primitives + semantic tokens (Light, Dark, High-Contrast Outdoor Map), typography scale, spacing, radii, elevation, motion tokens. |
| `02 · Component Library` | Canonical reusable Figma components & variants with Auto Layout, interactive states (default/pressed/disabled/loading/error), mobile ergonomics (44pt / 48dp+ tap targets), and Code Connect links once code exists. |
| `03 · User Flows` | End-to-end screen-to-screen journeys and edge-state branches before hi-fi polish. |
| `04 · Screens — <Epic>` | Hi-fi screens assembled strictly from `02 · Component Library` and `01 · Design Tokens` (e.g. `04 · Screens — Map & Fog`, `05 · Screens — Ride HUD`, `06 · Screens — Social & Garage`). |
| `99 · Exploration / Archive` | Discarded directions or early spikes — never read by implementation agents. |

---

## 3. Two-Stage Agent Handoff (Design → Approval → Code)

Design authoring and UI coding are **explicitly separated** into different tickets and agent sessions:

### Stage A — Design Agent (Figma Authoring)
- **Trigger**: Product spec approved in `docs/product/` and a `design/issue-<N>-<slug>` ticket is ready.
- **Required skills & MCP**: `figma-use` *(mandatory before `use_figma`)*, `figma-generate-design` / `figma-generate-library`, `frontend-design`, `mobile-ios-design`, `mobile-android-design`, plus `figma` MCP.
- **Rules**:
  1. Call `create_session` with the canonical `fileKey`, then `search_design_system` and `get_libraries` **first** — always reuse existing tokens and components instead of recreating one-off styles.
  2. When a new reusable pattern appears, add it to `01 · Design Tokens` / `02 · Component Library` first, then instantiate it on the flow/screen pages.
  3. Cover **every applicable cycling edge state** (checklist below) directly in Figma frames, not just the happy path.
  4. Visually self-inspect rendered frames via `get_screenshot` before posting for review.
  5. Do **not** write production UI code in a design ticket; hand off Figma frame links (`?node-id=...`) for founder review.

### Stage B — Founder Review & Approval Gate
- Founder reviews tokens, components, and full user flows directly in Figma.
- Once approved, the Figma frame/section is marked **`Approved for Dev`** and its exact `?node-id=...` URL(s) are linked in the implementation ticket.

### Stage C — Implementation Agent (Figma → Code)
- **Trigger**: A separate `feat/issue-<N>-<slug>` ticket referencing **approved** Figma node URL(s) (blocked on Stage B).
- **Required skills & MCP**: `figma-design-to-code` *(mandatory before `get_design_context`)*, `figma-swiftui` (for SwiftUI targets), `figma-implement-motion` (when motion specs exist), `figma-code-connect` (to map Figma components to codebase components), plus `figma` MCP.
- **Rules**:
  1. Call `create_session`, `get_variable_defs`, `get_design_context`, and `get_screenshot` on the approved Figma node(s).
  2. Map Figma variables to codebase design tokens and reuse/add shared UI components (no hardcoded magic colors/spacing when tokens exist).
  3. Maintain Code Connect mappings (`figma-code-connect`) as the shared component library grows in code.
  4. In the PR Verification Flow, capture rendered app/UI screenshots and explicitly verify **visual parity** against the approved Figma screenshot.

### Exception: Throwaway Interactive Technical Prototypes (`docs/design/prototypes/`)
- Standalone HTML/JS prototypes (`prototypes/<slug>.html`) are allowed **only** for validating interactive map/canvas/gesture physics that Figma cannot simulate (e.g., Fog of War hex reveal shader/mask performance, live GPS smoothing, offline tile caching feel) — never as a shortcut to bypass the Figma Design System or screen flows.

---

## 4. Mandatory Cycling Edge-State Checklist

Verify every Figma flow, component, and UI implementation against every applicable case:

- **Cold-start onboarding**: first open on a fully fogged map — time to rewarding reveal (historical Activity Import vs first short Ride).
- **Outdoor riding ergonomics**: bright sunlight legibility, dark/light map contrast, one-handed or gloved tap targets, glanceable HUD while moving.
- **Offline & degraded connectivity**: starting, pausing, finishing a Ride, viewing revealed Fog of War, and browsing cached Routes with zero signal; later sync reconciliation.
- **GPS anomalies**: urban canyon drift, tunnel dropouts, cafe pause clusters, and accidental car/train recording (anti-cheat or trim prompt).
- **Location privacy**: home/work privacy zone masking on shared Territory without breaking the Rider's personal map.
- **Group Rides**: Friend invite, late join, offline participant disconnect, and post-ride combined/compared Hex reveal.
