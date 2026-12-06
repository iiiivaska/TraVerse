---
name: market-intel
description: >-
  Investigate cycling, Fog-of-War, hex-exploration, or bike-garage competitors,
  pricing models, App Store and Google Play reviews, or positioning gaps from
  primary sources and write cited Russian reports to docs/research/market/.
---

# Market & Competitor Intelligence

Gather verifiable, primary-source market intelligence so TraVerse's positioning, feature scope, and pricing rest on evidence rather than assumptions.

## Steps

1. **Scope the research question.** Read `PRODUCT.md` and the driving GitHub issue (if any) to identify which competitor set, market segment, or monetization question this report unblocks.
2. **Audit primary sources.** Inspect official websites, pricing/paywall pages, App Store and Google Play listings, recent user reviews (especially 1–3 star pain points and 5-star delight triggers), official changelogs, and real cyclist discussions (e.g., Reddit `r/cycling`, `r/gravelcycling`, `r/Strava`, `r/wandrer`). Mark any inferred or unavailable figure explicitly as `[оценка]` or `[нет публичных данных]`.
3. **Evaluate the relevant benchmark set:**
   - **Fog / Exploration / Tile games**: Wandrer.earth, Fog of World, Squadrats, Statshunters, Stride / World Uncovered, VeloViewer
   - **Cycling Maps & Social**: Strava, Komoot, Ride with GPS, Bikemap, Cycle.travel
   - **Bike Garage / Maintenance**: ProBikeGarage, MainTrack, Strava Gear tracking
4. **Write the report in Russian** to `docs/research/market/<slug>.md` with the required structure below.
5. **Close the loop.** If triggered by a GitHub issue, post a concise resolution summary and link the file path on the issue.

## Required Report Structure

1. **Главные выводы (Executive Verdict)**: 3–5 concrete bullets directly answering the research question.
2. **Сравнительная матрица**: table covering platforms (iOS/Android/Web), core exploration mechanic, routing/offline, social/group rides, bike garage, imports, pricing/paywall, and key weaknesses.
3. **Боли и триггеры пользователей**: recurring complaints and loved features surfaced from store reviews and cycling communities, with source links.
4. **Выводы для TraVerse**: concrete differentiation opportunities, traps to avoid, and monetization benchmarks.
5. **Первичные источники**: dated list of URLs supporting every factual claim in the report.

## Completion Criteria

- Every competitor in scope is verified against primary sources with URLs and access date.
- Pricing, platform support, and paywall gates are explicitly cited (or tagged `[нет публичных данных]`).
- Every strategic takeaway links directly back to evidence in the report and lands in `docs/research/market/<slug>.md`.
