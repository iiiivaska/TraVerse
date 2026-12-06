---
name: geo-tech-spike
description: >-
  Investigate technical, legal, and MAU unit-cost feasibility for geospatial
  indexing (H3), map tiles and Fog-of-War rendering, offline cycling routing,
  background GPS, Strava/HealthKit/Health Connect APIs and ToS, mobile stack,
  or backend architecture, writing cited English spikes to docs/research/tech/.
---

# Geo, Mobile & Cost Feasibility Spike

Investigate technical and financial realities from primary documentation so product decisions and ADRs never collide with surprise API bans, battery walls, or unsustainable per-user map costs.

## Steps

1. **Read context.** Read `PRODUCT.md`, `CONTEXT.md`, and the driving GitHub issue to confirm the exact decision this spike unblocks.
2. **Verify against primary sources.** Consult official SDK documentation, official pricing pages/calculators, official developer agreements and Terms of Service, and upstream repositories (use `context7-cli` or web search). Ignore secondary blog summaries unless verified back to the owning source.
3. **Check the hidden traps for cycling Fog-of-War apps** whenever relevant to the spike topic:
   - **Map & tile economics**: vector tile SDK licensing (Mapbox vs MapLibre + self-hosted PMTiles/Protomaps vs Apple MapKit/Google Maps), offline region limits, and tile-request cost per MAU.
   - **Routing costs & offline viability**: OSRM, Valhalla, BRouter, GraphHopper, Mapbox Directions — bicycle surface/safety routing quality, offline packaging size, and API pricing.
   - **Third-party API & ToS cliffs**: Strava API rate limits, commercial/competitor restrictions, caching/display rules (showing Strava data to other users!), Apple HealthKit workout-route read rules, Android Health Connect route permissions and background read limits.
   - **Mobile & Fog rendering**: 60fps Fog-of-War rendering with large multi-year track histories, H3 resolution trade-offs (visual feel vs storage vs sync payload), iOS/Android background GPS reliability and battery drain, and cross-platform (React Native/Expo, Flutter, KMP) vs native SDK bridge friction.
4. **Model unit economics explicitly.** Include a back-of-the-envelope monthly cost table at **1K, 10K, and 100K MAU** with stated usage assumptions (e.g., rides/month, map opens, route requests, storage per Rider).
5. **Write the spike in English** to `docs/research/tech/<slug>.md` using the structure below.

## Required Spike Structure

1. **Question & Unblocked Decision**: exact question and which product or architecture choice depends on it.
2. **Hard Technical & Legal Constraints**: primary-source facts, quotas, ToS clauses, and platform limits with URLs.
3. **Unit-Cost Model (1K / 10K / 100K MAU)**: explicit assumptions and monthly cost estimates per option.
4. **Trade-off Matrix**: crisp side-by-side comparison across cost, offline support, iOS/Android parity, complexity, and lock-in risk.
5. **Recommendation & ADR Candidate**: clear recommendation plus a note on whether the decision meets ADR criteria (hard to reverse, surprising without context, real trade-off).

## Completion Criteria

- Every quota, pricing tier, and ToS restriction cites its official primary source URL and access date.
- The 1K / 10K / 100K MAU cost table states explicit assumptions for every line item.
- Saved to `docs/research/tech/<slug>.md` and linked from the driving GitHub issue.
