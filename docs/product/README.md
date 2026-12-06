# Product Documentation (`docs/product/`)

Product specifications, audience & JTBD, MVP scope, monetization & unit economics, constraints, and GTM/ASO (`gtm/`). Written in **Russian**; domain concepts follow `CONTEXT.md`.

Use `grill-with-docs` (`grilling` + `domain-modeling`) for founder interviews, combined with `identify-assumptions-new`, `strategy-red-team`, `pre-mortem`, `monetization-strategy`, `pricing`, `paywalls`, `onboarding`, `product-name`, `aso`, `marketing-loops`, and `create-prd`.

## Six Product-Grilling Pillars (Coverage Checklist)

Ensure Stage 1 product grilling explicitly settles all six pillars with founder sign-off and grounds every decision in `docs/research/market/` and `docs/research/tech/`:

1. **Audience, JTBD & Activation**: early-adopter cyclist segment, why TraVerse alongside/instead of Strava/Komoot/Wandrer/Fog of World, and the first-5-minute magic moment (historical Activity Import vs first Ride).
2. **Exploration Core Loop**: Fog of War reveal geometry (corridor + Hexes vs Hex-only), Hex scale & hierarchy, Achievements, offline recording/viewing, and anti-cheat (car/train speed filtering).
3. **Social, Comparison & Group Rides**: Friend Fog/Hex comparison UX, Group Ride depth (planning vs live position vs post-ride shared reveal), and home/work privacy zones.
4. **Routing, Bike Garage & Activity Imports**: cycling route planning depth (including routing into fog), minimum viable Bike Garage & Maintenance Schedule, and legal/technical import flows (Strava, Apple Health, Android Health Connect, GPX/FIT).
5. **Monetization & Unit Economics**: free vs paid value line, subscription/hybrid pricing, non-destructive paywall triggers, and margin against map-tile, routing, and backend MAU costs.
6. **MVP Scope Cut & Feasibility Gates**: hard MVP vs v1.1 vs Later boundary for iOS + Android launch and inputs into the tech-stack ADR.

## Planned Core Artifacts

- `00-product-spec.md` — master product specification (`create-prd`)
- `01-audience-and-jtbd.md` — target segments, JTBD, activation & retention loops
- `02-features-and-mvp-scope.md` — feature breakdown and MVP vs Post-MVP cut
- `03-monetization-and-unit-economics.md` — pricing, paywall, and MAU cost-vs-revenue model
- `04-constraints-and-risks.md` — technical, legal (API ToS), privacy, anti-cheat, and financial boundaries
- `gtm/` — naming audit (`product-name`), distribution loops (`marketing-loops`), and ASO (`aso`)
