# UX Flows & Prototypes (`docs/design/`)

User journeys, cycling edge-state specifications, visual direction notes, and throwaway interactive HTML prototypes (`prototypes/<slug>.html`). Use `prototype`, `frontend-design`, `mobile-ios-design`, and `mobile-android-design` with `figma` and `playwright` / browser tools. All labels and concepts follow `CONTEXT.md`.

## Mandatory Cycling Edge-State Checklist

Verify every flow or prototype against every applicable case:

- **Cold-start onboarding**: first open on a fully fogged map — time to rewarding reveal (historical Activity Import vs first short Ride).
- **Outdoor riding ergonomics**: bright sunlight legibility, dark/light map contrast, one-handed or gloved tap targets, glanceable HUD while moving.
- **Offline & degraded connectivity**: starting, pausing, finishing a Ride, viewing revealed Fog of War, and browsing cached Routes with zero signal; later sync reconciliation.
- **GPS anomalies**: urban canyon drift, tunnel dropouts, cafe pause clusters, and accidental car/train recording (anti-cheat or trim prompt).
- **Location privacy**: home/work privacy zone masking on shared Territory without breaking the Rider's personal map.
- **Group Rides**: Friend invite, late join, offline participant disconnect, and post-ride combined/compared Hex reveal.
