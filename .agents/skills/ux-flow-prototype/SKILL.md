---
name: ux-flow-prototype
description: >-
  Map Rider user journeys, map and HUD states, cycling edge cases (offline,
  GPS drift, privacy zones, Group Rides), and throwaway interactive HTML or
  wireframe prototypes under docs/design/ before writing mobile UI code.
---

# UX Flows & Interactive Prototyping

Raise the fidelity of product and UI decisions cheaply by mapping complete user flows, cycling edge states, and clickable throwaway prototypes in `docs/design/` before committing to mobile implementation.

Pair with the global `prototype` skill when building interactive HTML/JS mockups.

## Steps

1. **Align with product and glossary.** Read `PRODUCT.md`, `CONTEXT.md`, and the relevant spec in `docs/product/`. Use canonical `CONTEXT.md` terminology across all screens, labels, and state diagrams.
2. **Map the primary journey and state transitions.** Document entry points, happy path, empty states, loading/syncing states, and failure recovery using Mermaid flowcharts or concise screen-by-screen specs.
3. **Stress-test against the Cycling Edge-State Checklist** (below) and explicitly document how the flow handles every applicable case.
4. **Build a throwaway prototype when feel matters.** For high-uncertainty interactions (Fog-of-War visual feel, Hex zoom levels, Friend fog overlay toggle, onboarding import reveal, riding HUD), build a self-contained single-file HTML/Canvas prototype in `docs/design/prototypes/<slug>.html` so the founder can click and react to it directly.
5. **Capture decisions.** Record accepted interaction decisions back into `docs/product/` or the driving GitHub issue, noting what came from the prototype.

## Cycling Edge-State Checklist

Verify every flow against the relevant items:

- **Cold-start onboarding**: Rider opens a fully fogged map for the first time — how fast do they get a rewarding reveal (e.g., via Activity Import or first short Ride)?
- **Outdoor riding ergonomics**: bright sunlight contrast, dark/light map readability, one-handed or gloved tap targets, glanceable HUD while moving.
- **Offline & degraded connectivity**: starting, pausing, finishing a Ride, viewing revealed Fog of War, and browsing cached Routes with zero cellular signal; later sync reconciliation.
- **GPS anomalies**: urban canyon drift, tunnel gaps, paused-at-cafe clusters, and accidental car/train recording (anti-cheat or trim prompt).
- **Location privacy**: home/work privacy zone masking on shared Territory without breaking the Rider's personal map.
- **Group Rides**: inviting a Friend, late join, participant disconnect/offline drop, and post-ride combined/compared Hex reveal.

## Completion Criteria

- Every screen/flow uses canonical `CONTEXT.md` vocabulary.
- Every applicable item from the Cycling Edge-State Checklist has an explicit UX handling decision (no hand-waved "handle errors").
- Flow doc and/or clickable prototype saved in `docs/design/` and linked from the driving GitHub issue.
