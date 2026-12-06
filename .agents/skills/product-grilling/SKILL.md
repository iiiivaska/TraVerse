---
name: product-grilling
description: >-
  Stress-test product strategy, target audience, feature scope, Fog-of-War or
  social mechanics, monetization, unit economics, or technical and financial
  constraints for TraVerse, and synthesize decisions into Russian product specs
  under docs/product/.
---

# Product Grilling

Relentlessly pressure-test TraVerse's product assumptions with the founder until every open branch is settled, grounded in real market, technical, and financial constraints.

Pair this skill with the global `grilling` skill (round-based frontier interviews) and `domain-modeling` skill (inline updates to `CONTEXT.md`).

## Steps

1. **Ground in current truth.** Read `PRODUCT.md`, `CONTEXT.md`, and every relevant report already present in `docs/research/market/` and `docs/research/tech/`. Surface real constraints (API ToS, tile/routing costs, competitor gaps) during the interview instead of debating in a vacuum.
2. **Map the frontier across the six product pillars.** Ask only decisions whose prerequisites are settled, numbered with a concrete recommendation per question (see `grilling` format). Wait for the founder's answers before advancing; keep HITL decisions strictly founder-owned.
3. **Challenge fuzzy claims and hidden costs.** When a proposed feature creates recurring per-MAU cost (map tiles, routing APIs, live location sockets, heavy storage), legal exposure (Strava ToS, location privacy), or scope creep toward fitness/training, call out the trade-off immediately and force an explicit choice.
4. **Update `CONTEXT.md` inline.** Whenever a domain term crystallizes or shifts meaning during grilling, update `CONTEXT.md` immediately using `domain-modeling` rules.
5. **Synthesize approved decisions into `docs/product/` (in Russian).** Write or update the matching artifact(s) only after the founder confirms shared understanding:
   - `docs/product/00-product-spec.md` — master product specification and architecture handoff
   - `docs/product/01-audience-and-jtbd.md` — target segments, JTBD, activation ("first 5 minutes"), retention loops
   - `docs/product/02-features-and-mvp-scope.md` — feature breakdown, MVP vs v1.1 vs Later cut, explicit non-goals
   - `docs/product/03-monetization-and-unit-economics.md` — pricing, free vs paid boundary, paywall triggers, MAU cost-vs-revenue sanity check
   - `docs/product/04-constraints-and-risks.md` — technical, API/ToS, privacy, anti-cheat, and financial constraints

## The Six Grilling Pillars

Ensure a full product grilling covers all six before marking the master product spec complete:

1. **Audience, JTBD & Activation**: primary early-adopter cyclist persona, why they adopt TraVerse alongside or instead of Strava/Komoot/Wandrer/Fog of World, and the first-5-minute magic moment (including historical Activity Import).
2. **Exploration Core Loop**: Fog of War reveal geometry (corridor + Hexes vs Hex-only), Hex scale and multi-level hierarchy, Achievements, offline recording/viewing, and anti-cheat (car/train speed filtering).
3. **Social, Comparison & Group Rides**: Friend Fog/Hex comparison UX, leaderboards/territories, Group Ride depth (planning vs live location vs post-ride shared reveal), and home/work privacy zones.
4. **Routing, Bike Garage & Activity Imports**: route planning scope ("explore unrevealed roads" vs basic routing), minimum viable Bike Garage & Maintenance Schedule, and legal/technical import paths (Strava, Apple Health, Android Health Connect, GPX/FIT).
5. **Monetization & Unit Economics**: free tier utility, paid value drivers, subscription vs one-time vs hybrid, and gross margin against map-tile, routing, and backend costs per MAU.
6. **MVP Scope Cut & Feasibility Gates**: ruthless cut for initial iOS + Android launch, platform/stack decision inputs, and open technical spikes required before engineering begins.

## Completion Criteria

- Every decision branch in the targeted pillar(s) is explicitly answered by the founder (zero silently assumed choices).
- Every affected domain term is reconciled in `CONTEXT.md`.
- Every written spec in `docs/product/` is in Russian, cites relevant `docs/research/` findings, explicitly lists open risks/constraints, and separates MVP from Post-MVP.
