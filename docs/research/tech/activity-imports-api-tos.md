# Activity Import APIs & Terms of Service Feasibility Spike

- **Issue**: `iiiivaska/TraVerse#3` (Part of `#1`; unblocks Grilling `#6` and `#8` and future Activity Import / Data Provenance ADR)
- **Date / Primary-Source Access Date**: `2026-12-06`
- **Status**: Complete (Research Spike)
- **Scope**: Legal (ToS, social display, data retention, commercial restrictions) and technical (quotas, GPS Track access, background sync, ecosystem gaps, unit economics) feasibility of **Strava API v3**, **Apple HealthKit**, **Android Health Connect**, **Direct File Imports (GPX / FIT / TCX / Bulk Archives)**, and **Direct Hardware Cloud APIs (Garmin, Wahoo, Hammerhead, COROS)**.

> **Legal Notice**: This spike summarizes official vendor legal agreements and platform policies from primary sources as of **2026-12-06** to guide product scoping and architecture. Clauses involving derivative data (e.g., unlocked `Hex` grids and `Fog of War` maps), cross-Rider sharing, and user-initiated bulk export workflows require **formal review by qualified legal counsel** prior to commercial launch.

---

## Question & Unblocked Decision

**Question**: What hard legal (Terms of Service, prohibition on displaying Strava data to other Riders / social features, retention caps, commercial restrictions) and technical (rate limits, GPS `Track` fidelity, background delivery, ecosystem write gaps) constraints govern `Activity Import` pipelines across Strava API, Apple HealthKit, Android Health Connect, direct file imports (GPX/FIT/TCX), and hardware cloud APIs?

**Unblocked Decisions**:
1. **Grilling `#6` (Fog of War, Hexes & Privacy) & Grilling `#8` (Social Comparison, Group Rides, Bike Garage & Activity Imports)**: Whether TraVerse's core social loops (**Friend** `Fog of War` / `Hex` comparison and **Group Rides**) can rely on Strava OAuth ingestion, or must be architected around data provenance isolation and alternative `Activity Import` pipelines.
2. **MVP vs Post-MVP Import Roadmap & Onboarding ("First 5 Minutes Magic")**: How new `Riders` populate years of historical `Territory` on day one without violating third-party API agreements.
3. **Architecture & ADR**: Whether to enforce source-level data provenance tagging at the database and `Hex` aggregation layer from day one.

---

## 1. Executive Summary & Red-Flag Matrix

### Bottom Line

1. **Strava API v3 is a hard legal BLOCKER for TraVerse's social pillars — and an existential legal hazard even for single-player `Fog of War` persistence.** Strava's **API Agreement (2026)** and **API Policy (2026)** (effective **June 1, 2026**, hardening the November 2024 changes) prohibit:
   - Displaying Strava-sourced data (or derived outputs) to any Rider other than the authenticated Rider (**Policy §2.3, §5.4, §6.1, §6.2**);
   - Combining Strava data with other customer data (**Policy §5.4**);
   - Storing Strava data or derived data in any **Persistent Index**, storing geographic location information, or caching beyond **7 days** (**Policy §5.5, §5.7, §6.2**);
   - Using Strava data or derived data in any AI/ML workflow (**Policy §5.3**);
   - Routing through third-party aggregators/intermediaries (**Policy §5.16**);
   - Scaling beyond 10 connected Riders without discretionary Strava Developer Program approval with no SLA (**Policy §3.3, §3.6**).
2. **Platform Health Stores (Apple HealthKit & Android Health Connect) suffer from severe cycling GPS ecosystem gaps.** Neither **Garmin Connect** (iOS or Android), **Strava** (Android; and iOS for third-party-recorded rides), nor **Samsung Health** (Android Health Connect) writes GPS `Track` routes (`HKWorkoutRoute` / `ExerciseRoute`) into the OS health store. HealthKit is viable for **Apple Watch / native iOS** Riders, whereas Android Health Connect is severely constrained by foreground-only third-party route reads, per-session consent prompts, a 30-day default history window, and near-empty GPS coverage from major bike computers.
3. **Direct File Import (FIT / GPX / TCX + Bulk ZIP) + Direct Hardware Cloud APIs (Garmin, Wahoo, Hammerhead, later COROS) are the only legally clean, high-fidelity, social-eligible `Activity Import` backbone.** Under Strava's own **Terms of Service §5** and **API Policy §6.6**, Riders own their content and have an unrestricted right to download their own files via Strava's Bulk Data Export Tool. Rider-initiated manual file/archive uploads—combined with native TraVerse GPS recording, Apple HealthKit, and direct bike-computer cloud APIs—unlock full social **Friend** comparison, **Group Rides**, permanent offline `Territory`, and 1Hz GPS `Track` accuracy.

### Red-Flag Status Matrix

| Import Channel | Verdict | Social Display (`Friend` / `Group Ride`) | Permanent `Hex` / `Fog of War` Storage | GPS `Track` Availability (Cyclists) | Background Sync | Key Red Flags |
| --- | --- | --- | --- | --- | --- | --- |
| **Strava API v3** | **BLOCKER** *(social & persistent Fog)* / **HIGH RISK** *(even solo)* | **Prohibited** (Policy §2.3, §5.4, §6.1, §6.2) | **Blocked / Extreme Risk** (7-day cache cap §6.2; no Persistent Index §5.5; no geo storage §5.7) | High via `streams` (`latlng`), but 1 API call/Ride | Push webhooks (1 sub/app) | June 2026 terms ban social display, persistent indexing, AI/ML, intermediaries; 10-user review wall; Strava subscription required for dev |
| **Apple HealthKit (iOS)** | **GO (Secondary / Watch)** | **Permitted with explicit Rider consent** (Apple Privacy Docs & Guideline 5.1.3; verify derived-Hex sharing with counsel) | **Permitted on TraVerse servers** (iCloud storage of PHI **prohibited** by Guideline 5.1.3(ii)) | **Mixed**: Apple Watch ✅; Strava-native ✅; **Garmin Connect ❌ (no GPS; Edge-only invisible)** | `HKObserverQuery` + `enableBackgroundDelivery`, **blocked while iPhone is locked** | Locked-device encryption wall; Garmin Edge cyclists get zero routes; limited-window history option |
| **Android Health Connect** | **RESTRICTED (Low MVP ROI)** | **Permitted with explicit Rider consent** (Play Health Permissions Policy) | **Permitted** (subject to Data Safety & privacy policy) | **Poor**: Pixel/Fitbit ✅; **Garmin ❌; Strava ❌; Samsung Health ❌; Wahoo unreliable** | **Blocked for 3rd-party routes** (returns `ConsentRequired` in background) | `READ_EXERCISE_ROUTES` cannot be requested in standard prompt; per-session consent dialog; 30-day default cap without Play-approved `READ_HEALTH_DATA_HISTORY`; Google Fit sunsets end of 2026 |
| **Direct File Import (FIT / GPX / TCX / Bulk ZIP)** | **GO (MVP Core)** | **Permitted** (Rider-owned files; Strava ToS §5 & API Policy §6.6) | **Permitted** (full offline & server persistence) | **100% High-Res (1Hz)** for any device/platform supporting export | Manual / Share Sheet / ZIP upload | UX friction (Strava Bulk Export is web-only + email delay); must NEVER scrape/automate Strava export (Strava ToS §19) |
| **Garmin Connect Activity API** | **GO (High-Priority Partner)** | **Permitted with mandatory Garmin attribution** (Brand Guidelines V 6.30.2025) | **Permitted** (verify exact Enterprise license on admission) | **100% High-Res `.FIT`** (Garmin Edge & watches) | Server Push (Starter) or Push/Ping-Pull (Enterprise) | Starter tier has **no historical backfill** & limited capacity; Enterprise required for 1m+ history & scale; strict above-the-fold `"Garmin [device model]"` attribution even on derived maps |
| **Wahoo Cloud API** | **GO (MVP / Fast-Follow)** | **Permitted** *(verify clickwrap dev agreement on portal signup)* | **Permitted** | **100% High-Res `.FIT`** (Wahoo ELEMNT rides only) | Webhooks (`workout_summary` + `.fit` CDN URL) | Excludes 3rd-party workouts imported into Wahoo; review needed for Production limits (5,000 req/day; CDN `.fit` downloads exempt); 10-token/user cap |
| **Hammerhead (Karoo) API** | **GO (Post-MVP)** | **Permitted** *(verify full SRAM API License PDF with counsel)* | **Permitted** | **100% High-Res `.FIT`** (`GET /activities/{id}/file`) | Webhooks (HMAC-SHA256 signed) | Key issued manually via `hammerhead.integration@sram.com`; SRAM reserves right to introduce fees |
| **COROS Partner API** | **RESTRICTED (Post-MVP Scale)** | **Permitted** *(standard non-discriminatory terms)* | **Permitted** | **100% High-Res `.FIT`** (`getWorkoutDetailFit`) | Webhooks (~5 min push) | Requires **"established platform with demonstrated user base"**; 3-month lookback on `getWorkoutRecords` |

### Trade-Off Matrix (Architecture & Product Fit)

| Criterion | Native Recording | File / Bulk ZIP | Apple HealthKit | Android Health Connect | Garmin Activity API | Wahoo / Hammerhead APIs | Strava API v3 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **Direct Vendor API Fee** | $0 | $0 | $0 | $0 | Starter: `[no public figure]` / Enterprise: custom | $0 (subject to future change) | $0 (+ dev Strava sub ~$80/yr; future pricing reserved §3.2) |
| **Offline-First Support** | Native | Native (local parse) | Local store (unlocked only) | Local store (foreground only) | Server push → mobile sync | Server push → mobile sync | **Conflicts with 7-day cache cap (§6.2)** |
| **iOS / Android Parity** | Full | Full | iOS only | Android only | Full (cloud) | Full (cloud) | Full (cloud) |
| **Social / Group Ride Legal Safety** | Highest | High *(no scraping)* | Medium-High *(consent gate)* | Medium-High *(consent gate)* | High *(with Garmin attribution)* | High *(verify dev terms)* | **Blocked (§2.3, §5.4, §6.1, §6.2)** |
| **Implementation Complexity** | Medium | Low–Medium | Medium | High *(consent & Play review)* | Medium–High *(portal approval)* | Low–Medium | High *(throttling, webhooks, 48h/7d compliance)* |
| **Platform Lock-In / Revocation Risk** | None | None | Low | Medium *(Play policy review)* | Medium *(Enterprise terms)* | Low–Medium | **Extreme** *(sole discretion §2.1, §4.2, §5)* |

---

## 2. Strava API & Developer Agreement (Critical Deep Dive)

### 2.1 Regulatory Timeline: Nov 2024 Overhaul → June 1, 2026 Hardening

In **November 2024** (announced November 15, 2024; updated November 20, 2024), Strava overhauled its API Agreement to ban third-party apps from displaying a user's Strava data to other users, explicitly ban AI/ML model training on Strava data, and prohibit replicating Strava's experience ([Strava Community Hub, Nov 2024](https://communityhub.strava.com/developers-api-7/api-agreement-update-how-data-appears-on-3rd-party-apps-7636)).

On **June 1, 2026**, Strava replaced its legacy terms with a restructured two-document legal framework:
- **Strava API Agreement (2026)**, effective June 1, 2026 ([strava.com/legal/api](https://www.strava.com/legal/api)), and
- **Strava API Policy (2026)**, effective June 1, 2026, incorporated by reference into the Agreement ([strava.com/legal/api_policy](https://www.strava.com/legal/api_policy)),
alongside a revised **Developer Program** introducing tiered access, mandatory developer subscriptions for Standard Tier, and an intermediary ban ([Strava Community Hub, June 1, 2026](https://communityhub.strava.com/insider-journal-9/an-update-to-our-developer-program-13428)).

All quotes below reflect the **June 1, 2026** legal texts accessed on `2026-12-06`.

### 2.2 Social Display Restriction & Impact on TraVerse

Strava's prohibition on cross-user display appears in multiple overlapping clauses:

- **API Agreement (2026) Highlights**: *"Strava Data provided by a specific user can only be displayed or disclosed in your Developer Application to that user. Strava Data related to other users, even if such data is publicly viewable on the Strava Platform, may not be displayed or disclosed."* ([strava.com/legal/api](https://www.strava.com/legal/api))
- **API Policy §2.3 (Display Limited to the Authenticated User)**: *"Strava Data provided by a specific Strava user may be displayed or disclosed in your Developer Application only to that user. You may not display or disclose Strava Data related to other users, even if such data is publicly viewable on the Strava Platform."* ([strava.com/legal/api_policy](https://www.strava.com/legal/api_policy))
- **API Policy §5.4 (No Aggregation, Analytics, or De-Identified Processing)**: *"You may not process or disclose Strava Data—even publicly viewable Strava Data—including in an aggregated, de-identified, or anonymized manner, for the purposes of analytics, analyses, customer insight generation, or product or service improvements. You may not combine Strava Data with other customer data for these or any other purposes. **The restrictions in this Section 5.4 apply to data derived from Strava Data and to output that incorporates or was generated using Strava Data.**"* ([strava.com/legal/api_policy](https://www.strava.com/legal/api_policy))
- **API Policy §6.1 (Scope of Data Access)**: *"Unless your Developer Application has an athlete capacity of 9,999 or less, you may display or disclose to an end user only the specific Strava Data related to that end user. You may not display or disclose Strava Data related to other users, even if such data is publicly viewable on the Strava Platform."* ([strava.com/legal/api_policy](https://www.strava.com/legal/api_policy))
- **API Policy §6.2 (Cache and Retention)**: *"Except for such limited caching, you may not store Strava Data, or provide or display Strava Data or any associated service, to any third party other than the Strava user using your Developer Application."* ([strava.com/legal/api_policy](https://www.strava.com/legal/api_policy))

> **Drafting Tension Note (§6.1 vs §2.3)**: Section 6.1 contains a literal drafting quirk (*"Unless your Developer Application has an athlete capacity of 9,999 or less..."*), which developers have questioned on Strava's Community Hub ([Strava Community Hub, Oct 30, 2026](https://communityhub.strava.com/developers-api-7/developer-is-also-the-athlete-showing-my-own-data-on-my-own-site-under-6-1-9-999-or-less-2-3-and-6-2-14105)). **TraVerse must NOT treat §6.1 as a social-display loophole**: (1) **§2.3** and **§6.2** contain **no** 9,999-user carve-out; (2) **§5.4** unconditionally prohibits combining Strava Data—or derived data—with other customer data; (3) the API Agreement preamble states the single-user rule unconditionally; and (4) TraVerse aims for global scale exceeding 10,000 MAU.

**Concrete Impact on TraVerse Core Pillars**:
- **Friend `Fog of War` / `Hex` Comparison**: **BLOCKED** for Strava-API-sourced `Rides`. Showing Rider A's unlocked `Hexes`, `Territory` polygons, city completion percentages, or `Fog of War` overlay to Rider B (a `Friend`) discloses data derived from Rider A's `Strava Data` to another user, violating §2.3, §5.4, and §6.2.
- **Group Rides**: **BLOCKED** for Strava-API-sourced `Rides`. Computing combined or overlapping `Territory` across a `Group Ride` explicitly *"combines Strava Data with other customer data"* (§5.4) and displays derived outputs to other Riders (§2.3).
- **Leaderboards & Community Stats**: **BLOCKED** for Strava-API-sourced `Rides`. Regional/global `Hex` leaderboards, popular exploration zones, and aggregate completion rankings violate §2.3 and §5.4 (even if anonymized/de-identified).

### 2.3 The Persistence & Geo-Storage Blocker (7-Day Cache Cap & No Persistent Index)

Even for **strictly single-player, private-to-self** `Fog of War`, the June 2026 API Policy introduces severe constraints on indefinite storage of derived spatial data:

- **API Policy §5.5 (No Persistent Index)**: *"You may not store Strava Data, or **any data derived from Strava Data**, in any Persistent Index. The foregoing prohibits indefinite storage in vector stores, embedding stores, **search indexes**, knowledge graphs, retrieval-augmented data stores, **archives, and any other storage configured to enable subsequent retrieval, query, or use**. The seven-day cache permitted under Section 6.2 is not a Persistent Index, provided that the cache is operated as a transient cache and is not used to enable any prohibited purpose under this Section 5.5."*
- **API Policy §5.7 (No Storing Geographic Information)**: *"You may not use or access the Strava API Materials to aggregate, cache, or **store geographic location information** or other user information accessible via the Strava API, except as expressly permitted by Section 6.2."*
- **API Policy §6.2 (Cache and Retention)**: *"You may not retain Strava Data in your cache for longer than **seven (7) days**. If your Developer Application checks for a resource (for example, a segment) and that resource is no longer available from Strava, you must remove it from your cache immediately..."*
- **API Policy §6.3 (Reflecting User Deletions)**: Deleted Strava activities must be removed from the app *"expeditiously but in all cases within **forty-eight (48) hours**."*
- **API Policy §7.4 (Deletion Obligation)**: Upon Rider request, OAuth revocation, Strava account deletion, or API termination, the developer must permanently delete *"all Strava Data and all Personal Data derived from Strava Data"* from all systems within **30 days** and certify deletion in writing on request.

**Why this threatens a `Fog of War` app**: A `Fog of War` map is inherently a **persistent geographic index** spanning years of a Rider's cycling history, and TraVerse is explicitly **offline-first** (`PRODUCT.md`). Re-fetching 500+ historical activity streams every 7 days is both technically impossible under Strava's rate limits and breaks offline viewing. Relying on Strava API to back permanent `Hex` tables exposes TraVerse to immediate API Token revocation under **Agreement §4.2** (which carries **zero liability** for Strava and requires deleting all Strava Data and notifying Riders of discontinuation under **Agreement §4.4**). Formal legal counsel review is mandatory before any Strava API persistence design.

### 2.4 Other Legal, Commercial, AI/ML & Branding Restrictions

| Restriction | Exact Citation | Concrete Impact on TraVerse |
| --- | --- | --- |
| **Sweeping AI/ML Ban** | API Policy §5.3 | Prohibits training, fine-tuning, grounding, evaluation, embeddings, RAG, or context-window ingestion of Strava Data **or derived data**. Blocks using Strava-sourced `Tracks` for ML anti-cheat (car/train detection), AI route recommendations ("ride into unexplored fog"), or smart Ride summaries. |
| **No Competing or Imitating Apps** | API Policy §5.2 | Prohibits using Strava API Materials *"in any manner that is competitive to Strava"* or imitating Strava's look/feel. Strava determines compliance *"in its sole discretion"* (§5). High risk because Strava offers Personal Heatmaps, Routes, Clubs, Group Activities, and Bike Gear mileage tracking. |
| **Commercial / Monetization** | API Policy §5.8, §5.9 | Cannot charge Riders for access to Strava API Materials or substantially duplicative functionality. **Permitted** to charge for genuinely non-duplicative features (*"functionality not provided by the Strava Platform... and that is not substantially duplicative"*—e.g., `Hex` gamification / `Fog of War`). No Strava Data in ads or targeted advertising (§5.9). |
| **No Intermediaries / Aggregators** | API Policy §5.16 | Effective June 1, 2026: explicitly bans abstraction layers, pass-through proxies, integrators/aggregators (e.g., Terra, Vital, Rook), and unauthorized MCP servers. TraVerse cannot bypass Strava's Developer Program review using a third-party fitness-data aggregator. |
| **No API Fees Today, Priced Tomorrow** | API Agreement §3.2–3.3 | Currently $0 API fee (aside from Standard Tier developer Strava subscription), but Strava explicitly reserves the right to introduce rated or differentiated business pricing at any time. |
| **Mandatory Breach Notice** | API Policy §8.3; Agreement §1.2 | Security/personal-data breaches involving Strava Data (or API Token compromise) must be reported in writing within **24 hours** (`legal@strava.com` / `developers@strava.com`). |
| **Mandatory Branding & Garmin Attribution** | API Policy §4.1–4.4; [Brand Guidelines](https://developers.strava.com/guidelines/) (Sep 29, 2025) | "Connect with Strava" OAuth button must use official assets (48px @1x / 96px @2x) linking to `/oauth/authorize` or `/oauth/mobile/authorize`. Interoperability copy restricted to `"Powered by Strava"` or `"Compatible with Strava"`. Links back to Strava must read `"View on Strava"` (bold, underlined, or `#FC5200`). **Policy §4.4** additionally mandates **Garmin brand attribution** whenever displaying Garmin-sourced Strava data! |

### 2.5 Technical Limits, Quotas, Webhooks & Data Fidelity

- **Developer Access Tiers (Effective June 1, 2026)** ([Rate Limits Docs](https://developers.strava.com/docs/rate-limits/), [Strava API FAQ](https://communityhub.strava.com/developers-knowledge-base-14/strava-api-faq-12906)):
  - **Single-Player Mode (default on creation)**: Athlete capacity = **1**; default limits = **100 non-upload (read) req / 15 min & 1,000 / day**; **200 overall req / 15 min & 2,000 / day**. Requires an **active paid Strava subscription** on the developer's account ([Getting Started](https://developers.strava.com/docs/getting-started/)).
  - **Standard Tier — Self-Upgraded (no review)**: Upgradeable in API Settings Dashboard to **10 connected athletes**; **200 read req / 15 min & 2,000 / day**; **400 overall req / 15 min & 4,000 / day**. Still requires a developer Strava subscription.
  - **Standard Tier — Reviewed (11–9,999 athletes)** & **Extended Access Tier (≥10,000 athletes)**: Requires formal Developer Program application with screenshots of every screen displaying Strava data. Exact post-approval rate limits: `[no public figure]` (case-by-case). Review SLA: `[no public figure]` — Policy §3.6 explicitly states *"Strava does not commit to a fixed review-time service-level agreement"* and *"increases are not guaranteed."* (Older May 2025 community replies mentioned 7–10 business days, prior to the 448% YTD application surge noted in June 2026).
  - 15-minute windows reset at `:00, :15, :30, :45`; daily limits reset at `00:00 UTC`; `429 Too Many Requests` calls still increment the daily counter; monitor via `X-ReadRateLimit-Limit` / `X-ReadRateLimit-Usage` headers.
- **Webhooks vs Polling** ([Webhook Events API](https://developers.strava.com/docs/webhooks/)):
  - **1 push subscription per application** (`POST /api/v3/push_subscriptions`) covering all authorized Riders.
  - Callback must return `200 OK` within **2 seconds** (up to 3 retry attempts); processing must be async.
  - Events: `activity` (`create`, `update` on `title`/`type`/`private`, `delete`) and `athlete` (`update` with `updates: {"authorized": "false"}` for deauthorization).
  - Note: Without `activity:read_all`, switching a Ride to `Only Me` emits a `delete` webhook event (enforcing privacy automatically).
- **Historical Backfill Throttling & GPS Fidelity** ([API Reference](https://developers.strava.com/docs/reference/), [API Overview](https://developers.strava.com/docs/)):
  - `GET /athlete/activities` supports `per_page` up to **200** and returns `SummaryActivity` objects containing `map.summary_polyline` (Google Encoded Polyline, heavily simplified) and `gear_id`.
  - **Accuracy trap**: `summary_polyline` is aggressively simplified (Douglas-Peucker) and drops intermediate road curves; for fine-grained `Hex` unlocking (e.g., H3 resolution 9–11, ~25m–175m edge), chords cut across unvisited `Hexes` and skip genuinely visited corners! Accurate `Fog of War` unlocking requires **`GET /activities/{id}/streams?keys=latlng,time,altitude,distance&key_by_type=true`** (returning full `LatLngStream` coordinates) or `GET /activities/{id}` (`DetailedActivity.map.polyline`).
  - **Backfill math**: Onboarding **1 active cyclist with 500 historical Rides** requires ~3 list calls + **500 stream calls = 503 read requests** (25% of the entire 2,000/day self-upgraded daily quota for *one* Rider!). At 100 new Riders/day, historical backfill alone demands **50,000+ read calls/day**, requiring strict distributed token-bucket throttling keyed on `X-ReadRateLimit-Usage`.
- **Bike / Garage Metadata**: `SummaryActivity.gear_id` maps to `GET /gear/{id}` (`DetailedGear`: `id`, `name`, `brand_name`, `model_name`, `frame_type`, `distance`, `primary`) — valuable for seeding a Rider's `Bike` garage, but still legally classified as `Strava Data` subject to §6.2/§7.4 deletion/retention rules.

---

## 3. Apple HealthKit (iOS)

### 3.1 Reading Cycling Rides & GPS Tracks

Apple HealthKit provides a clean, on-device, zero-API-cost pipeline for iOS cycling `Rides` ([Reading Route Data](https://developer.apple.com/documentation/healthkit/reading-route-data)):

1. **Permissions**: Request read authorization for `HKObjectType.workoutType()` (`HKWorkout`, filtered by `HKWorkoutActivityType.cycling`) and `HKSeriesType.workoutRoute()` (`HKWorkoutRoute`), plus optional `HKQuantityType(.distanceCycling)`.
2. **Two-Step Route Query**:
   - Step 1: Query `HKWorkout` samples, then run an **`HKAnchoredObjectQuery`** on `HKSeriesType.workoutRoute()` using `HKQuery.predicateForObjects(from: workout)`. Apple explicitly recommends `HKAnchoredObjectQuery` rather than a one-shot query because **route samples are not static**: an app saves the `HKWorkout` first and attaches/smooths the `HKWorkoutRoute` asynchronously afterward ([Reading Route Data](https://developer.apple.com/documentation/healthkit/reading-route-data)).
   - Step 2: Execute **`HKWorkoutRouteQuery(route:)`**, which streams `CLLocation` batches asynchronously until `done == true`.
3. **GPS Fidelity**: `HKWorkoutRoute` stores `CLLocation` fields (`timestamp`, `coordinate`, `altitude`, `speed`, `course`, `horizontalAccuracy`, `verticalAccuracy`, `speedAccuracy`, `courseAccuracy`). Apple recommends writers filter points to `horizontalAccuracy <= 50.0` meters and ≤3-second intervals ([Creating a Workout Route](https://developer.apple.com/documentation/healthkit/creating-a-workout-route))—high enough fidelity for smooth `Fog of War` corridors and H3 `Hex` unlocking.
4. **Limited Historical Authorization & Opaque Denials** ([Authorizing Access to Health Data](https://developer.apple.com/documentation/healthkit/authorizing-access-to-health-data)):
   - During HealthKit authorization, iOS presents a **second screen** allowing the Rider to grant either **full history** or only a **limited recent time window**. TraVerse must inspect `earliestAuthorizedSampleDate(for:)` and show a non-intrusive prompt explaining that full history unlocks past `Territory`.
   - For privacy, HealthKit **never tells an app whether read permission was denied**—a denied query simply returns zero third-party samples (identical to an empty store).

### 3.2 Ecosystem Reality Check: Who Actually Writes `HKWorkoutRoute`?

**This is the #1 hidden product trap on iOS.** Having `HKWorkout` records in Apple Health does **not** guarantee GPS `Track` data exists:

| Source App / Hardware | Writes `HKWorkout` (Summary)? | Writes `HKWorkoutRoute` (GPS `Track`)? | Primary-Source Evidence & Cycling Caveat |
| --- | --- | --- | --- |
| **Apple Watch Workout App** | Yes | **Yes (Full GPS)** | Native first-party writer; primary beneficiary of HealthKit import ([Creating a Workout Route](https://developer.apple.com/documentation/healthkit/creating-a-workout-route)). |
| **Strava iOS App** | Yes | **Partial — Strava-recorded ONLY** | Strava officially states: *"Note that **route information from activities recorded with an app from another company (such as Garmin or Zwift) will not sync to Apple Health**."* ([Strava Help Center, Sep 21, 2026](https://support.strava.com/en-us/articles/15402024-apple-health-and-strava)). |
| **Garmin Connect iOS** | Yes (Watches only) | **NO** | Garmin officially states: *"**Any associated GPS track will NOT be written to Apple Health**"* AND *"**Connect will not appear as an option in Apple Health if you only have an Edge® cycling computer registered** to your Garmin Connect account."* Also requires Garmin Connect open in the foreground to sync ([Garmin Support FAQ](https://support.garmin.com/en-US/?faq=lK5FPB9iPF5PXFkIpFlFPA)). |
| **Wahoo iOS App** | Inconsistent / Limited | **Unreliable** (`[no public figure]` for outbound ELEMNT `HKWorkoutRoute` guarantee) | Wahoo iOS v7.4.0 (Nov 3, 2026) added *inbound* GPS route import *from* Apple Health ([Wahoo Release Notes](https://support.wahoofitness.com/hc/en-us/articles/360000117484-Wahoo-app-release-notes-iOS)); Wahoo's own cloud API (`api.wahooligan.com`) is the reliable channel for ELEMNT rides. |
| **Google Health (Fitbit / Pixel Watch) on iOS** | Yes | **Yes (iOS 16.4+)** | Supports writing Workouts and Workout Routes to Apple Health for GPS workouts. |

**Takeaway**: Apple HealthKit works wonderfully for **Apple Watch cyclists** and **Strava-phone-app cyclists**, but completely misses **Garmin Edge** and **Garmin-watch-via-Strava** cyclists.

### 3.3 Background Sync & The Locked-Device Encryption Constraint

- **Background Delivery Mechanism**: Register `HKObserverQuery` instances inside `application(_:didFinishLaunchingWithOptions:)` and call `HKHealthStore.enableBackgroundDelivery(for:frequency:withCompletion:)` ([Executing Observer Queries](https://developer.apple.com/documentation/healthkit/executing-observer-queries), [`enableBackgroundDelivery`](https://developer.apple.com/documentation/healthkit/hkhealthstore/enablebackgrounddelivery(for:frequency:withcompletion:))).
  - Requires the **`com.apple.developer.healthkit.background-delivery`** entitlement (mandatory since iOS 15; fails with `HKErrorAuthorizationDenied` otherwise).
  - The observer callback receives **no sample data**—TraVerse must execute an `HKAnchoredObjectQuery` and invoke the `completionHandler()` afterward. Failing to call `completionHandler()` triggers exponential backoff and **stops background updates permanently after 3 failures**.
- **CRITICAL LOCKED-DEVICE WALL**: Apple explicitly documents in [Protecting User Privacy](https://developer.apple.com/documentation/healthkit/protecting-user-privacy.md):
  > *"The user’s device stores all HealthKit data locally. For security, the device encrypts the HealthKit store when the user locks the device. **As a result, your app may not be able to read data from the store when it runs in the background.**"*
  - **Architectural consequence**: When a Rider finishes an Apple Watch ride while their iPhone is locked in a jersey pocket, HealthKit may wake TraVerse in the background, but reading `HKWorkout` / `HKWorkoutRoute` fails with `HKErrorDatabaseInaccessible` while `UIApplication.shared.isProtectedDataAvailable == false`. TraVerse must handle this gracefully—call the observer completion handler (or defer via `protectedDataDidBecomeAvailableNotification`), and execute the anchored sync immediately upon phone unlock or next app foreground!

### 3.4 App Store Review Guidelines (Section 5.1.3) & Info.plist Rules

From **App Review Guidelines Section 5.1.3 (Health and Health Research)** ([developer.apple.com/app-store/review/guidelines](https://developer.apple.com/app-store/review/guidelines/)) and [Protecting User Privacy](https://developer.apple.com/documentation/healthkit/protecting-user-privacy.md):

1. **No Ads / Data Mining / Data Brokers — Guideline 5.1.3(i)**: *"Apps may not use or disclose to third parties data gathered in the health, fitness, and medical research context—including from the... HealthKit API... for advertising, marketing, or other use-based data mining purposes other than improving health management..."* You may still show ads elsewhere in the app, but **never** use HealthKit data to target or serve ads, and never sell it to brokers.
2. **NO iCloud Storage — Guideline 5.1.3(ii)**: *"Apps must not write false or inaccurate data into HealthKit... and **may not store personal health information in iCloud**."* TraVerse must NEVER use CloudKit or iCloud Drive backup for HealthKit-imported `Rides`/`Tracks` (exclude local caches from iCloud backup with `URLResourceValues.isExcludedFromBackup = true` and sync via TraVerse's own encrypted backend with Rider consent).
3. **Server Sync & Social Sharing (`Friend` Comparison)**: Apple's privacy docs state: *"You must not disclose any information gained through HealthKit to a third party without express permission from the user. Even with permission, you can only share information to a third party if they also provide a health or fitness service to the user."*
   - Syncing HealthKit-imported `Rides` to TraVerse's own first-party server (with clear disclosure in the privacy policy and onboarding) is standard across fitness apps (e.g., Strava, Wahoo, Komoot).
   - **Social nuance**: Showing derived `Hex` / `Fog of War` progress to `Friends` inside TraVerse (which is itself a fitness service) requires **explicit, informed Rider opt-in consent** and privacy controls (e.g., home/work privacy zones). Note that Apple Review scrutinizes HealthKit apps closely—keep `Info.plist` descriptions (`NSHealthShareUsageDescription`, and `NSHealthUpdateUsageDescription` if writing native TraVerse rides back to HealthKit) concrete and fitness-centered, and confirm social sharing copy with counsel before App Store submission.

---

## 4. Android Health Connect

> **Google Fit Deprecation Note**: Google Fit APIs (Android & REST) are officially **end-of-service at the end of 2026** and closed to new developer signups since May 1, 2024 ([Google Fit Migration Guide](https://developer.android.com/health-and-fitness/health-connect/migration/fit), [Google Fit Migration FAQ](https://developer.android.com/health-and-fitness/health-connect/migration/fit/faq)). TraVerse must **NOT** integrate Google Fit.

### 4.1 Reading Cycling Sessions & GPS Routes

Health Connect (built into Android 14+ as a system module; Play Store app on Android 9–13; Jetpack `androidx.health.connect:connect-client:1.1.0+` stable as of Oct 2025, `1.2.0-alpha06` as of Aug 2026) models cycling `Rides` as **`ExerciseSessionRecord`** (`EXERCISE_TYPE_BIKING`) with an attached **`ExerciseRoute`** containing sequential `ExerciseRoute.Location` points (timestamp, latitude, longitude, optional altitude, bearing, horizontal/vertical accuracy) ([Workouts Guide](https://developer.android.com/health-and-fitness/health-connect/experiences/workouts), [ExerciseRoute Reference](https://developer.android.com/reference/androidx/health/connect/client/records/ExerciseRoute)).

### 4.2 Permission UX Bottleneck (`READ_EXERCISE_ROUTES` & Per-Session Consent)

Health Connect imposes the **strictest route-reading UX friction** of any platform:

1. **Exact Manifest Permissions** ([HealthPermissions Reference](https://developer.android.com/reference/android/health/connect/HealthPermissions), [Add Exercise Routes](https://developer.android.com/health-and-fitness/health-connect/features/exercise-routes)):
   - `android.permission.health.READ_EXERCISE`
   - `android.permission.health.READ_EXERCISE_ROUTES` *(note: **plural** `ROUTES`, whereas write is singular `WRITE_EXERCISE_ROUTE`!)*
   - `android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND`
   - `android.permission.health.READ_HEALTH_DATA_HISTORY`
   - App must also expose an activity handling `Intent.ACTION_VIEW_PERMISSION_USAGE` with `HealthConnectManager.CATEGORY_HEALTH_PERMISSIONS` to display its privacy rationale.
2. **Cannot Be Requested in Standard Runtime Prompt**: Per both the Android Platform Reference and Jetpack `HealthPermission` API Reference ([HealthPermission KDoc](https://developer.android.com/reference/kotlin/androidx/health/connect/client/permission/HealthPermission)):
   > *"This permission [`READ_EXERCISE_ROUTES`] **can't be granted via the standard permission request mechanism**, and can only be granted by a user in Settings, or via the dialog launched by `ExerciseRouteRequestContract`."* (Platform constant: `ACTION_REQUEST_EXERCISE_ROUTE` — *"Attempts to request the permission by applications will be ignored."*)
3. **Per-Session One-Time Consent Flow**: When TraVerse reads another app's `ExerciseSessionRecord`, `record.exerciseRouteResult` returns one of:
   - `ExerciseRouteResult.Data(route)` — only if the Rider manually enabled blanket `"Allow all"` for Exercise Routes in system Health Connect Settings (or TraVerse wrote the session itself).
   - `ExerciseRouteResult.ConsentRequired` — the default state! TraVerse must launch `ExerciseRouteRequestContract` with that specific `recordId`, showing a **system one-time consent dialog per Ride** ([ExerciseRouteRequestContract](https://developer.android.com/reference/androidx/health/connect/client/contracts/ExerciseRouteRequestContract?authuser=0)). Importing 50 historical Rides without the manual Settings toggle would trigger **50 separate popups**!
   - `ExerciseRouteResult.NoData` — no GPS route was written with the session.

### 4.3 Background Sync Block & 30-Day Default History Window

- **Background Read Restriction for Third-Party Routes**: Per Android's official [Add Exercise Routes Guide](https://developer.android.com/health-and-fitness/health-connect/features/exercise-routes):
  > *"Your app **can't read exercise route data created by other apps when it runs in the background**. When your app runs in the background and tries to read an exercise route created by another app, Health Connect returns an `ExerciseRouteResult.ConsentRequired` response, **even if your app has Always allow access to exercise route data**. For this reason, we strongly recommend that you request routes upon deliberate user interaction with your app, when the user is actively engaged with your app's UI."*
  *(Note: The Jetpack `HealthPermission.PERMISSION_READ_EXERCISE_ROUTES` KDoc briefly mentions `READ_HEALTH_DATA_IN_BACKGROUND`, creating a minor internal doc discrepancy; TraVerse should treat third-party `ExerciseRoute` reads as **foreground-only** per the dedicated Exercise Routes guide.)*
- **30-Day Default Lookback Window** ([Read Raw Data Guide](https://developer.android.com/health-and-fitness/health-connect/read-data)):
  - By default, Health Connect restricts all reads to **30 days prior to the timestamp when any Health Connect permission was first granted**. Attempting `readRecord` on older records throws an error.
  - Reading full history requires declaring and requesting **`android.permission.health.READ_HEALTH_DATA_HISTORY`** (check availability via `HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY`), which requires explicit Google Play Console review justification.
  - **Reinstall Reset Trap**: If a Rider uninstalls and reinstalls TraVerse, all permissions—including history—are revoked, resetting the default 30-day window until re-granted.

### 4.4 Google Play Console Health Connect Policy & Review

To publish any Android app declaring Health Connect permissions on Google Play ([Publish Your Health App](https://developer.android.com/health-and-fitness/health-connect/publish), [Play Sensitive Permissions Policy](https://support.google.com/googleplay/android-developer/answer/16558241?hl=en-GB), [Android Health Permissions Guidance & FAQs](https://support.google.com/googleplay/android-developer/answer/12991134?hl=en)):

- Must complete both the **Data Safety** form and the **Health Apps declaration form** in Play Console (for initial launch and whenever requested data types change), justifying each permission individually (`READ_EXERCISE`, `READ_EXERCISE_ROUTES`, `READ_HEALTH_DATA_HISTORY`).
- **Approved Use Cases**: Explicitly includes **"Fitness and wellness, rewards, fitness coaching, corporate wellness, medical care, health research and games"**—directly aligned with TraVerse's cycling exploration & gamification model.
- **Prohibited Uses**: Strictly forbids selling/transferring data to ad platforms or data brokers, serving personalized ads, credit/insurance/employment evaluation, and **"Publicly displaying or socially sharing sensitive data without explicit user consent."**
  - **Implication**: Social sharing of derived `Territory` / `Hexes` with `Friends` is **permitted** under Google Play policy provided TraVerse obtains **explicit, informed Rider consent** and documents sharing, retention, and deletion clearly in the Play Store privacy policy (which must match the in-app Health Connect privacy link).

### 4.5 Ecosystem Reality Check: Who Actually Writes `ExerciseRoute`?

**Android Health Connect currently has a near-total GPS blackout across major cycling platforms:**

| Source App / Hardware | Writes `ExerciseSessionRecord`? | Writes `ExerciseRoute` (GPS `Track`)? | Primary-Source Evidence |
| --- | --- | --- | --- |
| **Garmin Connect Android** | Yes (Android 14+ only) | **NO** | Garmin lists cadence, distance, elevation, HR, speed, calories—no GPS/routes ([Garmin Support FAQ](https://support.garmin.com/en-US/?faq=JToBEy0jfe6pIygark2Ui5)). Google Health confirms Garmin does NOT share *"Exercise session maps and routes"* ([Google Health Help](https://support.google.com/googlehealth/answer/14236613?hl=en)). |
| **Strava Android** | Yes (summaries) | **NO** | Strava officially states it syncs *"time, distance, and calorie data from GPS-based activities"*—no GPS route ([Strava Help Center, Sep 18, 2026](https://support.strava.com/en-us/articles/15401554-health-connect-and-strava)). |
| **Samsung Health** | Yes | **NO** | Samsung's official Health Connect sync table maps `ExerciseSessionRecord`, calories, distance, HR, power, speed, VO2max—omitting routes ([Samsung Developer Blog, Feb 2025](https://developer.samsung.com/health/blog/en/accessing-samsung-health-data-through-health-connect)); Google Health confirms Galaxy Watch does NOT share *"Exercise session maps and routes"* ([Google Health Help](https://support.google.com/googlehealth/answer/14236613?hl=en)). *(Samsung keeps `ExerciseLocation` inside its proprietary [Samsung Health Data SDK](https://developer.samsung.com/health/data/api-reference/-shd/com.samsung.android.sdk.health.data.data.entries/-exercise-location/index.html).)* |
| **Wahoo Android** | Unreliable | **NO / Unreliable** | Wahoo's Android release notes flagged Health Connect integration as temporarily unavailable (Aug 2025) with no documented `ExerciseRoute` export guarantee ([Wahoo Android Release Notes](https://support.wahoofitness.com/hc/en-us/articles/360000117504-Wahoo-app-release-notes-Android)). |
| **Google Health (Fitbit / Pixel Watch)** | Yes | **Yes** | Supports writing Exercise Sessions and Exercise Routes to Health Connect. |

**Takeaway**: For Android cyclists, Health Connect currently delivers **almost zero GPS `Tracks`** from Garmin, Wahoo, Strava, or Samsung Health. It should be **deferred to Post-MVP** (after Direct File Import + Direct Hardware Cloud APIs).

---

## 5. Direct File Import (GPX / FIT / TCX / Bulk Archives) & Direct Hardware Cloud APIs

### 5.1 Legal Distinction: Rider-Owned File Import vs Strava API Ingestion

A critical legal question for TraVerse is whether importing a Rider's own **FIT / GPX / TCX** files—including files downloaded via **Strava's Bulk Data Export Tool**—triggers the Strava API Agreement's social-display ban or 7-day retention limit.

**Primary-Source Legal Basis**:
1. **Rider Ownership of Content — Strava Terms of Service (2026) §5**: *"In these Terms, 'Content' means any content created, shared, posted, or made available in connection with the Services, such as text, images, videos, audio, routes, segments, or other data... **You will remain the owner of intellectual property rights (such as copyright) in your Content.**"* ([strava.com/legal/terms](https://www.strava.com/legal/terms), effective Sep 28, 2026)
2. **Unrestricted User Bulk Export Right — Strava API Policy (2026) §6.6**: *"Each Strava user has the right to access and export the user's own Strava data, free of charge, through the Bulk Data Export Tool published on the Strava service. **Nothing in this Agreement is intended to limit or condition that user-facing right.**"* ([strava.com/legal/api_policy](https://www.strava.com/legal/api_policy))
3. **Scope of "Strava Data" — Strava API Agreement (2026) §2.3(i)**: Defines `"Strava Data"` specifically as *"all data you access or collect **from the Strava API Materials**."* ([strava.com/legal/api](https://www.strava.com/legal/api))

**Legal Analysis & Critical Guardrails**:
- **Why Rider-initiated file/ZIP import avoids the Strava API bans**: When a Rider exports their own `.fit` / `.gpx` / `.tcx` files (from Garmin Connect, Wahoo, Apple Health exporter, or Strava's Bulk Data Export Tool) and manually imports them into TraVerse, TraVerse is **not** accessing `"Strava API Materials"`—it is ingesting the Rider's own Content directly under the Rider's license to TraVerse. Consequently, these `Rides` and derived `Hexes` are **NOT** bound by the Strava API Policy's §2.3 social display ban, §5.3 AI/ML ban, §5.5 Persistent Index ban, or §6.2 7-day cache cap.
- **Four Mandatory Legal Guardrails** *(confirm with legal counsel before launch)*:
  1. **Zero Automation / Scraping (Strava ToS §19)**: TraVerse must **NEVER** log into Strava on the Rider's behalf, run headless browsers/scripts, or ship a browser extension to pull bulk exports. Strava ToS §19 explicitly prohibits *"automated access to or collection of data from the Services—by any means, including... scripts, or similar data-gathering tools or software such as browser extensions"* even when logged in. The Rider must request and download their export manually.
  2. **Discard Strava Platform-Only Metadata**: A Strava Bulk Export ZIP includes not just the Rider's `activities/` files, but also Strava platform artifacts (other athletes' kudos/comments, followers, clubs, Strava segment metadata). TraVerse's ZIP importer should **strictly parse only the Rider's own activity files** (`activities/*.fit[.gz]`, `*.gpx[.gz]`, `*.tcx[.gz]`) and optionally the Rider's own `activities.csv` rows (for ride title, sport type, and Bike/gear name), immediately discarding all other archive files in memory.
  3. **Respect Third-Party Device Attribution (Optional Best Practice)**: If a FIT file originates from a Garmin device (detectable via FIT `File Id` manufacturer ID), displaying subtle device metadata (e.g., `"Recorded on Garmin Edge 1040"`) is good UX and aligns cleanly if TraVerse later joins the Garmin Developer Program.
  4. **No Trademark Misuse**: In onboarding instructions explaining how to import an archive from Strava, follow factual plain-text references only—do not use Strava logos or imply endorsement ([Strava Brand Guidelines §4](https://developers.strava.com/guidelines/)).

### 5.2 Technical Parsing & Onboarding UX (FIT / GPX / TCX / Bulk ZIP)

| Format | Structure & Size (2h Ride) | GPS Fidelity | Metadata Available for TraVerse | Parsing SDK & Licensing Notes |
| --- | --- | --- | --- | --- |
| **FIT** (`.fit`, `.fit.gz`) | Compact binary (~150–400 KB raw; ~80–180 KB gzipped) | **1Hz** (or Smart Recording) in `Record` messages (semicircles → WGS84 degrees) | `File Id` (manufacturer + device model), `Session` (`sport`/`sub_sport` e.g., road/gravel/MTB/e-bike), `Lap`, distance, elevation, timestamps, optional sensor/bike profile ([Garmin FIT Activity File](https://developer.garmin.com/fit/articles/file-types/activity.html)) | Official Garmin FIT SDKs for Swift, Java, JS/TS (`@garmin/fitsdk`), C/C++, Python ([Get the SDK](https://developer.garmin.com/fit/get-the-sdk/)). **License caveat**: Proprietary [FIT Protocol License](https://github.com/garmin/fit-javascript-sdk/blob/main/LICENSE.txt) — royalty-free for commercial software, **not OSI open source**, incompatible with copyleft/GPL distribution, revocable on 30 days' notice. Clean-room MIT/Apache parsers exist if strict OSS licensing is needed. |
| **GPX 1.1** (`.gpx`, `.gpx.gz`) | Open XML standard (~1.5–4 MB raw; ~180–350 KB gzipped) | Variable (typically 1Hz `<trkpt lat lon><ele><time>`) | Track name, `<type>` (inconsistent across exporters), optional vendor XML extensions (HR/cadence/power); **no standard Bike/device field** ([TopoGrafix GPX 1.1](https://www.topografix.com/gpx.asp)) | Standard streaming XML parser (native on iOS/Android/backend); public domain / open schema. |
| **TCX** (`.tcx`, `.tcx.gz`) | Legacy Garmin XML (~2–5 MB raw) | 1Hz `<Trackpoint><Position>` + `<Time>` | Sport attribute (`Biking`), `<Creator>` device name, HR/cadence/power | Standard XML parser; treat as legacy fallback for older archives. |

**Bulk Archive UX for "First 5 Minutes Magic"**:
- Strava's Bulk Export ZIP ([Strava Export Guide, Sep 14, 2026](https://support.strava.com/en-us/articles/15401919-how-do-i-export-my-strava-data)) contains `activities/` (original `.fit.gz`, `.gpx.gz`, `.tcx.gz` files) plus `activities.csv` (which maps each filename to sport type and the Rider's **Bike/gear** name!).
- **UX friction to solve**: Strava Bulk Export can only be requested on the **Strava website** and arrives via email after *"a few hours."*
- **Recommended UX Flow**:
  1. **Instant single/multi-file import** via iOS Share Sheet / Files picker & Android Share Intent / Document Picker (works immediately with Wahoo auto-email `.fit`, Garmin Connect web `.fit`/`.gpx` export, Komoot/RWGPS exports).
  2. **Async Bulk ZIP Importer** (mobile + companion web upload link signed into Rider's TraVerse account): Rider drops a 500 MB–2 GB ZIP archive -> client or streaming worker unzips only `activities/` + `activities.csv`, filters for cycling sport types, deduplicates by `(start_timestamp ± 60s, start_geohash, distance ± 2%)`, computes H3 `Hexes` in seconds, seeds the Rider's `Bike` garage from `activities.csv`, and unlocks years of `Fog of War` in a single animated reveal!

### 5.3 Direct Non-Strava Hardware Cloud APIs (Feasibility Scan)

Because serious cyclists record primarily on dedicated bike computers (Garmin Edge, Wahoo ELEMNT, Hammerhead Karoo, COROS DURA), **direct hardware cloud APIs bypass Strava's legal choke point completely** and deliver full-resolution `.FIT` files automatically after every ride:

| Hardware Cloud API | Auth & Delivery | Data Format & Backfill | Rate Limits / Capacity | Commercial & Legal Hurdles | Social Display Feasibility |
| --- | --- | --- | --- | --- | --- |
| **Garmin Connect Activity API** ([Overview](https://developer.garmin.com/gc-developer-program/), [Activity API](https://developer.garmin.com/gc-developer-program/enterprise/activity-api/), [FAQ](https://developer.garmin.com/gc-developer-program/enterprise/program-faq/)) | OAuth 2.0; **Starter Business** = Push only; **Enterprise Business** = Push or Ping/Pull | JSON summaries + full **`.FIT`** (also GPX/TCX). **Starter: NO historical data.** **Enterprise: 1 month+ backfill.** | Starter: Limited capacity (`[no public figure]`); Enterprise: Unlimited | Approval required (typical integration 1–4 weeks); Enterprise pricing/commercial terms tailored (`[no public figure]`). **Strict Attribution Mandate** ([Brand Guidelines V 6.30.2025](https://developer.garmin.com/downloads/brand/Garmin-Developer-API-Brand-Guidelines.pdf)): must display `"Garmin [device model]"` above the fold on primary views, secondary screens, exports, social images, AND **combined/derived maps**! | **Feasible** — Brand Guidelines explicitly allow social sharing, third-party visualizations, and blended/derived outputs when Garmin attribution is preserved (confirm full License Agreement upon portal admission). |
| **Wahoo Cloud API** ([API Reference](https://cloud-api.wahooligan.com/)) | OAuth 2.0 (supports PKCE); `workouts_read` + `offline_data` scopes; **Webhooks** (`workout_summary` with retries at 30m/4h/24h/72h) | JSON summary + direct **CDN URL to original `.fit` file**; historical listing via `GET /v1/workouts` | Sandbox: 25/5m, 100/hr, 250/day; **Production (after review): 200/5m, 1,000/hr, 5,000/day** (CDN `.fit` downloads do **not** count toward limit!) | Free registration at `developers.wahooligan.com`; Production review required; **only returns Wahoo-originated workouts** (excludes 3rd-party imports into Wahoo); 10 unrevoked access tokens/user limit (Jan 1, 2026). | **Feasible** *(full clickwrap Developer Terms behind portal login; `[no public figure]` — verify before Production launch)*. |
| **Hammerhead (Karoo) API** ([OpenAPI Spec](https://api.hammerhead.io/v1/docs/openapi.yml), [API License](https://support.hammerhead.io/hc/en-us/articles/42738760915099-API-Licence-Document)) | OAuth 2.0 (`activity:read`); **HMAC-SHA256 signed Activity Webhooks** + paginated `GET /activities` (`perPage` up to 100) | Binary **`.FIT`** (`GET /activities/{id}/file`, `application/vnd.ant.fit`) + JSON details | `[no public figure]` | Manual API key registration via `hammerhead.integration@sram.com`; currently **$0 license fee** (SRAM reserves right to charge later, §6). | **Feasible** *(review full SRAM API License PDF §3–§5 with counsel before launch)*. |
| **COROS Partner API** ([Partner API Access, Sep 3, 2026](https://support.coros.com/hc/en-us/articles/53181766856724-Partner-API-Access)) | OAuth 2.0; **Webhook push (~5 min)** | **`getWorkoutDetailFit`** (`.FIT` download); `getWorkoutRecords` (30-day query window, **3-month max lookback**) | **1,000 calls / minute** | Requires **"established platform with demonstrated user base"** & registered company (`api@coros.com`). High early-stage gate → Post-MVP! | **Feasible** *(standard non-discriminatory API Terms of Use)*. |

---

## 6. Unit-Cost Model (1K / 10K / 100K MAU)

Per `geo-tech-spike`, this section isolates the **Activity Import** pipeline cost (direct API fees, webhook/upload compute, FIT/GPX parsing, H3 `Hex` extraction, and raw/derived storage) from map tiles and routing (modeled separately in the Maps/Routing spikes).

### Explicit Usage & Infrastructure Assumptions

- **Ride volume**: Average **8 imported/recorded cycling Rides per MAU per month** (~2 rides/week).
- **Onboarding backfill**: **15% monthly new-Rider cohort** importing an average of **100 historical Rides** via Bulk ZIP or hardware API backfill (steady-state growth assumption).
- **Payload sizes**:
  - Original compressed `.fit.gz` (or gzipped `.gpx.gz`): **~180 KB average** per Ride.
  - Derived compressed Track geometry (simplified polyline for UI + H3 `Hex` set deltas): **~25 KB average** per Ride in database/object storage.
  - Cumulative per-MAU storage (12 months active + 100-Ride backfill = ~200 Rides/MAU): **~36 MB raw archive** (cold object storage, e.g., Cloudflare R2 at $0.015/GB-mo, $0 egress) + **~5 MB hot structured Track/Hex index** (PostgreSQL/PostGIS or managed DB storage at ~$0.125–$0.25/GB-mo).
- **Compute**: Serverless worker / queue job parsing 1 FIT/GPX file + computing H3 `Hex` coverage takes **~150 ms CPU / 256 MB RAM** (billed at serverless market rates ~$0.000005–$0.000015 per Ride including queue message & retries).
- **Direct API vendor fees**:
  - Apple HealthKit, Android Health Connect, Direct File Import, Wahoo Cloud API, Hammerhead API, COROS API: **$0/mo** direct license fee.
  - Strava API (if ever included): **$0 API fee** + **~$7/mo** (~$80/yr) Standard Tier developer subscription (note: future rated pricing reserved under API Agreement §3.2).
  - Garmin Connect Activity API: Starter Business (`[no public figure]`); **Enterprise Business** pricing is custom/negotiated (`[no public figure]`) and should be budgeted as a commercial line item at ≥10K–100K MAU if historical backfill and unlimited Garmin capacity are activated.

### Monthly Cost Estimate Table (Activity Import Pipeline Only)

| Cost Component | 1K MAU | 10K MAU | 100K MAU | Notes / Scaling Driver |
| --- | --- | --- | --- | --- |
| **Monthly Imported Rides** *(steady + backfill)* | ~23,000 Rides | ~230,000 Rides | ~2,300,000 Rides | `8 × MAU` steady + `0.15 × MAU × 100` backfill |
| **Webhook & Parse Compute + Queue** | ~$1 | ~$5 | ~$40 | Stateless FIT/GPX parser + H3 indexer workers |
| **Cold Raw Archive Storage (R2 / S3)** *(36 GB / 360 GB / 3.6 TB)* | ~$1 | ~$6 | ~$55 | Optional: drop raw `.fit.gz` after extracting Track/Hex to cut by 85% |
| **Hot DB Storage (Rides + Hex Index)** *(5 GB / 50 GB / 500 GB)* | ~$5 | ~$30 | ~$250 | Managed Postgres / storage + WAL / backups |
| **Monitoring, Retries & Dead-Letter Queues** | ~$5 | ~$15 | ~$75 | Webhook durability (2s Strava / Wahoo / Garmin ack SLA) |
| **Direct API Vendor Fees (Baseline Stack)** | $0 | $0 *(excl. Garmin Ent.)* | $0 + **Garmin Ent. TBD** | `[no public figure]` for Garmin Enterprise commercial fee |
| **Estimated Total Monthly Infra Cost** | **~$12 / mo** | **~$56 / mo** | **~$420 / mo** *(+ Garmin Ent.)* | **~$0.004–$0.012 / MAU / month** |

**Key Unit-Economics Conclusion**: Cloud infrastructure for `Activity Import` costs **under $0.01/MAU/month** at scale—more than an order of magnitude cheaper than map tiles or routing. The binding constraints on `Activity Import` are **legal ToS compliance, platform approval gates, and ecosystem GPS gaps**, NOT server unit economics.

---

## 7. Architecture & Product Implications (Inputs for Grilling #6 & #8)

### 7.1 Data Provenance Tagging Architecture (Mandatory Day-One Seam)

To keep TraVerse legally auditable across Apple 5.1.3, Google Play Health Permissions, Garmin Brand Guidelines V 6.30.2025, and any future third-party API terms, **every `Ride`, `Track`, and `Hex` unlock record must carry explicit provenance metadata**:

```text
Ride {
  ride_id: UUID
  rider_id: UUID
  bike_id: UUID?                      // Linked to Bike Garage
  source_provider: enum {
    NATIVE_GPS,                       // Recorded in TraVerse
    FILE_IMPORT_FIT,                  // Rider-uploaded .fit / Bulk ZIP
    FILE_IMPORT_GPX,                  // Rider-uploaded .gpx / Bulk ZIP
    FILE_IMPORT_TCX,                  // Rider-uploaded .tcx / Bulk ZIP
    APPLE_HEALTHKIT,                  // iOS HKWorkout + HKWorkoutRoute
    ANDROID_HEALTH_CONNECT,           // Android ExerciseSessionRecord + ExerciseRoute
    GARMIN_CONNECT_API,               // Direct Garmin Activity API (.fit)
    WAHOO_CLOUD_API,                  // Direct Wahoo Cloud API (.fit)
    HAMMERHEAD_API,                   // Direct Hammerhead Karoo API (.fit)
    COROS_PARTNER_API,                // Direct COROS Partner API (.fit)
    STRAVA_API_V3                     // ISOLATED — only if ever added post-counsel
  }
  device_manufacturer: string?        // e.g., "Garmin" (from FIT File Id / API)
  device_model: string?               // e.g., "Edge 1040" -> mandatory attribution!
  external_source_id: string?         // For idempotency & deletion webhooks
  social_visibility_eligible: bool    // false for STRAVA_API_V3; gated by Rider consent for HealthKit/HC
  ai_processing_eligible: bool        // false for STRAVA_API_V3
  retention_policy: enum { PERMANENT, EPHEMERAL_7D }
  imported_at: Timestamp
}
```

**Three Critical Architectural Invariants**:
1. **Hex Provenance Witnessing (Clean Social Layer)**: Never store a single boolean `is_unlocked` per `(rider_id, h3_index)` without provenance! Track bitmask flags on each Rider's `Hex` cell: `has_social_eligible_witness` (set by native GPS, file import, Garmin/Wahoo/Hammerhead/COROS, or consented HealthKit/Health Connect) vs `has_private_only_witness` (e.g., if a restricted source is ever enabled).
   - **Friend** `Fog of War` comparison and **Group Ride** `Territory` queries read **ONLY** `Hexes` where `has_social_eligible_witness == true`.
   - If a Rider deletes a `Ride` or revokes a provider, recompute affected `Hex` bitmasks cleanly (supports Strava's 48h/30d deletion mandate if ever added, and GDPR/Rider deletion rights everywhere).
2. **Automatic Garmin Attribution Layer**: Whenever any `Ride` card, detail view, exported share image, or derived `Territory` map includes data with `source_provider == GARMIN_CONNECT_API` (or `device_manufacturer == "Garmin"`), TraVerse's UI and share-card renderer automatically place `"Garmin [device_model]"` (or `"Garmin"`) above the fold / visibly in the asset, ensuring zero-effort compliance with **Garmin Developer API Brand Guidelines V 6.30.2025**.
3. **Deduplication Across Multi-Source Imports**: Cyclists frequently record on a Garmin Edge that syncs to Garmin Connect, Apple Health, and a manual ZIP export. Deduplicate on `(rider_id, start_time ± 60s, start_h3_cell, distance ± 3%)` using a **source priority hierarchy**:
   `NATIVE_GPS > GARMIN/WAHOO/HAMMERHEAD/COROS_API > FILE_IMPORT_FIT > APPLE_HEALTHKIT / HEALTH_CONNECT > FILE_IMPORT_GPX/TCX`
   (Always preferring `.FIT` over `.GPX` and direct hardware/file sources over restricted sources so a Rider's `Hex` upgrades to `social_eligible` automatically when a clean source arrives!).
4. **HealthKit / Health Connect Explicit Consent Gate**: Before uploading HealthKit or Health Connect `Tracks` to TraVerse's backend or exposing derived `Hexes` to `Friends`, display a clear, granular opt-in toggle separate from the OS permission sheet (satisfying Apple Guideline 5.1.3 & Google Play Health Permissions Policy) and explicitly mark local HealthKit caches `isExcludedFromBackup = true` so zero PHI enters iCloud.

### 7.2 Recommended Activity Import Roadmap (MVP vs Post-MVP)

#### Phase 1 — MVP (iOS + Android Launch)
1. **Native TraVerse GPS Recording** *(Core)*: Offline-first, 100% social/Group Ride eligible, zero third-party ToS constraints.
2. **Direct File Import (FIT / GPX / TCX) + Guided Bulk ZIP Importer** *(MVP Onboarding Magic)*:
   - iOS Share Sheet & Android Intent for single/multi-file imports.
   - Guided in-app + web companion Bulk ZIP uploader (with clear manual instructions for Strava Bulk Export, Garmin Connect export, and Wahoo export) to unlock years of `Fog of War` and seed `Bike` mileage cleanly on day one.
3. **Apple HealthKit (iOS)**:
   - Automatic import of Apple Watch & native iOS cycling `Rides` (`HKWorkout` + `HKWorkoutRoute`), reading on foreground/unlock with `earliestAuthorizedSampleDate` handling.
   - Explicit UI copy setting Rider expectations: *"Imports GPS rides from Apple Watch & compatible apps. Use Garmin/Wahoo connect or FIT/ZIP import for bike computers."*
4. **Direct Bike Computer APIs (Start Approvals Immediately)**:
   - **Wahoo Cloud API** (self-serve Sandbox → fast Production review; direct `.fit` webhooks).
   - **Garmin Connect Activity API — Starter Business** (apply early to absorb the 1–4 week approval/integration window; delivers live `.fit` pushes from Garmin Edge & watches; pair with Bulk ZIP for historical backfill until Enterprise ROI justifies upgrade).
   - **Hammerhead (Karoo) API** (email `hammerhead.integration@sram.com`; clean OpenAPI + `.fit` webhooks).

#### Phase 2 — Post-MVP (Scale & Long Tail)
1. **Garmin Connect Enterprise Business**: Unlocks 1 month+ historical backfill and unlimited user capacity once Garmin-Rider volume justifies custom commercial terms.
2. **Android Health Connect**: Add for Pixel Watch / Fitbit Riders once Play Console Health Apps review capacity is budgeted; implement foreground-only sync with guided Settings link for `"Allow all"` Exercise Routes + `READ_HEALTH_DATA_HISTORY`.
3. **COROS Partner API**: Apply once TraVerse passes COROS's *"established platform with demonstrated user base"* threshold.
4. **Strava API v3 — Recommendation: DO NOT INTEGRATE IN MVP (AND LIKELY SKIP PERMANENTLY)**:
   - Between the **June 1, 2026** social-display ban (§2.3), combination ban (§5.4), Persistent Index / 7-day geo-cache ceiling (§5.5, §5.7, §6.2), AI/ML ban (§5.3), anti-competitor clause (§5.2), and unguaranteed 10-user review gate (§3.6), Strava API v3 directly contradicts TraVerse's core pillars (`Fog of War` offline persistence + `Friend` comparison + `Group Rides`).
   - Only reconsider Strava OAuth in a future version if formal legal counsel signs off on a **strictly ephemeral / private-only** architecture—and even then, recognize it would create a confusing UX where Strava-synced `Hexes` are invisible to `Friends`.

### 7.3 ADR Candidate Assessment

**Strong ADR Candidate**: **`ADR-00X: Activity Import Strategy, Data Provenance Tagging & Exclusion of Strava API v3 from Social Territory`**
- **Hard to reverse?** Yes—database schemas (`Hex` provenance bitmasks, deduplication keys), onboarding funnels ("First 5 Minutes Magic"), and Play/App Store Health declarations are deeply coupled to import sources.
- **Surprising without context?** Yes—most cyclists and engineers assume *"just add Sign in with Strava + Apple Health / Health Connect"* solves cycling imports, unaware of Strava's June 1, 2026 Persistent Index / social bans and Garmin's refusal to write GPS tracks to Apple Health or Health Connect.
- **Real trade-off?** Yes—trades one-tap Strava OAuth convenience for legal survival, full social `Friend`/`Group Ride` functionality, permanent offline `Territory`, and direct bike-computer `.FIT` fidelity.

### 7.4 Open Decisions for Founder (Grilling `#8`) & Legal Counsel

1. **Product Decision (Grilling `#8`)**: Accept **Guided Bulk ZIP Upload + Direct Garmin/Wahoo/Apple Health** as our "First 5 Minutes Magic" instead of Strava OAuth? (Trade-off: ~2–3 minutes of manual web export wait for Strava migrants vs zero legal risk and full Friend/Group Ride compatibility.)
2. **Product Decision (Grilling `#8`)**: Should TraVerse offer **write-back** to Apple HealthKit / Android Health Connect (and Strava upload via `POST /uploads` if ever desired) for `Rides` recorded natively in TraVerse? *(Note: Apple HealthKit write-back is easy and boosts retention; Strava upload-only API still requires complying with the Strava API Agreement.)*
3. **Product Decision (Grilling `#8`)**: Do we store raw `.fit.gz` originals long-term in cold storage (enables future re-indexing if H3 resolution changes; ~$55/mo at 100K MAU) or discard raw files after extracting compressed `Track` + `Hexes`?
4. **Legal Counsel Sign-Off (Pre-Launch Gate)**:
   - Validate Strava Bulk Export ZIP onboarding copy and archive parser (ensuring zero inducement of ToS breach and strict filtering of non-user Strava artifacts).
   - Validate HealthKit (`Guideline 5.1.3`) and Google Play Health Connect consent wording for showing **derived `Hex` / `Territory`** to `Friends`.
   - Review Garmin Connect Developer Program License Agreement (upon portal admission), Wahoo Developer Terms, and Hammerhead API License PDF regarding social `Territory` display and combined-map attribution.
   - Verify whether Garmin FIT SDK proprietary license is acceptable for TraVerse's chosen mobile/backend stack, or whether a clean-room MIT/Apache FIT parser is preferred.

---

## 8. Primary Sources Index

All URLs verified directly on **`2026-12-06`**:

| # | Vendor / Authority | Document | URL | Key Fact Verified |
| --- | --- | --- | --- | --- |
| 1 | Strava | API Agreement (2026), eff. June 1, 2026 | https://www.strava.com/legal/api | Definition of `Strava Data` (§2.3), unilateral changes/pricing (§2.1, §3.2), termination & deletion (§4.2, §4.4) |
| 2 | Strava | API Policy (2026), eff. June 1, 2026 | https://www.strava.com/legal/api_policy | Single-user display (§2.3, §6.1, §6.2), Access Tiers (§3.3, §3.6), Garmin attribution (§4.4), competitor ban (§5.2), AI/ML ban (§5.3), no aggregation/combining (§5.4), Persistent Index ban (§5.5), geo storage ban (§5.7), commercial (§5.8), intermediary ban (§5.16), 7d cache (§6.2), 48h delete (§6.3), Bulk Export right (§6.6), 30d delete (§7.4), 24h breach (§8.3) |
| 3 | Strava | Terms of Service (2026), eff. Sep 28, 2026 | https://www.strava.com/legal/terms | Rider ownership of Content (§5), anti-scraping / anti-automation (§19) |
| 4 | Strava | API Brand Guidelines (rev. Sep 29, 2025) | https://developers.strava.com/guidelines/ | Button sizes, `"Powered by Strava"`, `"View on Strava"` `#FC5200`, plain-text naming rules |
| 5 | Strava | Rate Limits & Athlete Capacity | https://developers.strava.com/docs/rate-limits/ | Default 100/15m & 1,000/day read, 200/15m & 2,000/day overall; Single Player (1) → self-upgrade (10: 200/2,000 read, 400/4,000 overall); review steps |
| 6 | Strava | Webhook Events API | https://developers.strava.com/docs/webhooks/ | 1 sub/app, 2s `200 OK` SLA, 3 retries, activity/deauth events |
| 7 | Strava | Getting Started with the Strava API | https://developers.strava.com/docs/getting-started/ | Single-player mode, developer Strava subscription prerequisite, 6-hour access token expiry |
| 8 | Strava | API v3 Reference | https://developers.strava.com/docs/reference/ | `GET /athlete/activities`, `GET /activities/{id}/streams` (`latlng`), `SummaryActivity`, `DetailedGear` (`gear_id`), Garmin attribution note |
| 9 | Strava | API v3 Overview | https://developers.strava.com/docs/ | `per_page` max 200 pagination, Google encoded polyline format |
| 10 | Strava Community Hub | API Agreement Update (Nov 15/20, 2024) | https://communityhub.strava.com/developers-api-7/api-agreement-update-how-data-appears-on-3rd-party-apps-7636 | Original Nov 2024 policy shift banning cross-user display & AI training |
| 11 | Strava Community Hub | An Update To Our Developer Program (Jun 1, 2026) | https://communityhub.strava.com/insider-journal-9/an-update-to-our-developer-program-13428 | Standard vs Extended Access tiers, subscription requirement, intermediary ban, 448% app surge |
| 12 | Strava Community Hub | Strava API FAQ (updated Jun 4, 2026) | https://communityhub.strava.com/developers-knowledge-base-14/strava-api-faq-12906 | Tier comparison table (1 / <10 / 11–9,999 / >10,000 athletes) |
| 13 | Strava Community Hub | §6.1 vs §2.3 Discussion (Oct 30, 2026) | https://communityhub.strava.com/developers-api-7/developer-is-also-the-athlete-showing-my-own-data-on-my-own-site-under-6-1-9-999-or-less-2-3-and-6-2-14105 | Real-world confirmation of §6.1 vs §2.3 ambiguity |
| 14 | Strava Help Center | How Do I Export My Strava Data? (Sep 14, 2026) | https://support.strava.com/en-us/articles/15401919-how-do-i-export-my-strava-data | Web-only Bulk Export ZIP, original FIT/GPX/TCX formats, email delay |
| 15 | Strava Help Center | Apple Health and Strava (Sep 21, 2026) | https://support.strava.com/en-us/articles/15402024-apple-health-and-strava | Strava omits Apple Health routes for activities recorded on 3rd-party apps/devices (Garmin/Zwift) |
| 16 | Strava Help Center | Health Connect and Strava (Sep 18, 2026) | https://support.strava.com/en-us/articles/15401554-health-connect-and-strava | Strava writes only time, distance, calories to Health Connect (no GPS route) |
| 17 | Apple Developer | Reading Route Data | https://developer.apple.com/documentation/healthkit/reading-route-data | `HKAnchoredObjectQuery` + `HKWorkoutRouteQuery`, non-static routes, `CLLocation` fields |
| 18 | Apple Developer | Creating a Workout Route | https://developer.apple.com/documentation/healthkit/creating-a-workout-route | `HKWorkoutRouteBuilder`, ≤50m accuracy & ≤3s interval guidance |
| 19 | Apple Developer | Protecting User Privacy (HealthKit) | https://developer.apple.com/documentation/healthkit/protecting-user-privacy.md | Locked-device encryption wall, `NSHealthShareUsageDescription`, third-party sharing rules |
| 20 | Apple Developer | Authorizing Access to Health Data | https://developer.apple.com/documentation/healthkit/authorizing-access-to-health-data | Limited recent-window authorization screen, `earliestAuthorizedSampleDate(for:)`, opaque read denials |
| 21 | Apple Developer | Executing Observer Queries | https://developer.apple.com/documentation/healthkit/executing-observer-queries | `HKObserverQuery` setup in `didFinishLaunchingWithOptions`, completion handler requirement |
| 22 | Apple Developer | `enableBackgroundDelivery(for:frequency:withCompletion:)` | https://developer.apple.com/documentation/healthkit/hkhealthstore/enablebackgrounddelivery(for:frequency:withcompletion:) | `com.apple.developer.healthkit.background-delivery` entitlement, 3-failure stop behavior |
| 23 | Apple Developer | App Review Guidelines (Section 5.1.3) | https://developer.apple.com/app-store/review/guidelines/ | 5.1.3(i) anti-ad/data-mining, 5.1.3(ii) ban on storing personal health information in iCloud |
| 24 | Android Developers | Add Exercise Routes (Health Connect) | https://developer.android.com/health-and-fitness/health-connect/features/exercise-routes | `READ_EXERCISE_ROUTES` (plural) vs `WRITE_EXERCISE_ROUTE`, foreground-only 3rd-party route read (`ConsentRequired` in background) |
| 25 | Android Developers | Develop Workout Experiences with Health Connect | https://developer.android.com/health-and-fitness/health-connect/experiences/workouts | `ExerciseSessionRecord`, `ExerciseRoute.Location`, Health Connect 1.1.0+ |
| 26 | Android Developers | `HealthPermissions` Platform API Reference | https://developer.android.com/reference/android/health/connect/HealthPermissions | `READ_EXERCISE_ROUTES` ignored if requested programmatically; Settings or `ACTION_REQUEST_EXERCISE_ROUTE` only |
| 27 | Android Developers | `HealthPermission` Jetpack API Reference | https://developer.android.com/reference/kotlin/androidx/health/connect/client/permission/HealthPermission | `PERMISSION_READ_EXERCISE_ROUTES`, `PERMISSION_READ_HEALTH_DATA_HISTORY`, 30-day error rules |
| 28 | Android Developers | `ExerciseRouteRequestContract` API Reference | https://developer.android.com/reference/androidx/health/connect/client/contracts/ExerciseRouteRequestContract?authuser=0 | Per-session route consent contract |
| 29 | Android Developers | Read Raw Data (Health Connect) | https://developer.android.com/health-and-fitness/health-connect/read-data | Default 30-day history window & uninstall/reinstall reset |
| 30 | Android Developers | Publish Your Health App on Google Play | https://developer.android.com/health-and-fitness/health-connect/publish | Play Console Data Safety + Health Apps declaration form requirements |
| 31 | Google Play Help | Sensitive Permissions Policy (Health Connect) | https://support.google.com/googleplay/android-developer/answer/16558241?hl=en-GB | Approved use cases (fitness, rewards, games) & Health Connect policy |
| 32 | Google Play Help | Android Health Permissions Guidance & FAQs | https://support.google.com/googleplay/android-developer/answer/12991134?hl=en | Prohibited uses (ads/brokers/social sharing without explicit consent) |
| 33 | Android Developers | Google Fit Migration Guide & FAQ | https://developer.android.com/health-and-fitness/health-connect/migration/fit | End-of-2026 Google Fit API sunset; closed to new signups May 1, 2024 |
| 34 | Google Health Help | Connect Third-Party Devices & Apps | https://support.google.com/googlehealth/answer/14236613?hl=en | Confirms Garmin & Samsung Galaxy Watch omit exercise maps/routes via Health Connect |
| 35 | Garmin Support | Sharing Garmin Connect Data With Apple Health | https://support.garmin.com/en-US/?faq=lK5FPB9iPF5PXFkIpFlFPA | No GPS written to Apple Health; Edge-only accounts invisible; foreground required |
| 36 | Garmin Support | Sharing Garmin Connect Data With Health Connect | https://support.garmin.com/en-US/?faq=JToBEy0jfe6pIygark2Ui5 | Android 14+ only; no GPS/route data written to Health Connect |
| 37 | Samsung Developer | Accessing Samsung Health via Health Connect (Feb 2025) | https://developer.samsung.com/health/blog/en/accessing-samsung-health-data-through-health-connect | Official synced data table omits `ExerciseRoute` |
| 38 | Samsung Developer | Samsung Health Data SDK — `ExerciseLocation` | https://developer.samsung.com/health/data/api-reference/-shd/com.samsung.android.sdk.health.data.data.entries/-exercise-location/index.html | GPS routes exposed via proprietary Samsung SDK rather than Health Connect |
| 39 | Garmin Developers | FIT Activity File Specification | https://developer.garmin.com/fit/articles/file-types/activity.html | Required `File Id`, `Activity`, `Session`, `Lap`, 1Hz `Record` messages |
| 40 | Garmin Developers | FIT SDK Downloads | https://developer.garmin.com/fit/get-the-sdk/ | Official FIT SDK language matrix (Swift, Java, JS, C/C++, Python) |
| 41 | Garmin (GitHub) | FIT Protocol License Agreement (`LICENSE.txt`) | https://github.com/garmin/fit-javascript-sdk/blob/main/LICENSE.txt | Proprietary royalty-free commercial license; no copyleft; 30-day termination clause |
| 42 | TopoGrafix | GPX 1.1 Official Specification | https://www.topografix.com/gpx.asp | Open XML interchange format for GPS tracks/routes/waypoints |
| 43 | Garmin Developers | Garmin Connect Developer Program Overview | https://developer.garmin.com/gc-developer-program/ | Personal vs Starter Business (Push, no history, limited capacity) vs Enterprise Business (1m+ history, unlimited) |
| 44 | Garmin Developers | Garmin Activity API & Program FAQ | https://developer.garmin.com/gc-developer-program/enterprise/activity-api/ | JSON & `.FIT` delivery, OAuth 2.0, 1–4 week typical integration ([FAQ](https://developer.garmin.com/gc-developer-program/enterprise/program-faq/)) |
| 45 | Garmin Developers | Developer API Brand Guidelines (V 6.30.2025) | https://developer.garmin.com/downloads/brand/Garmin-Developer-API-Brand-Guidelines.pdf | Mandatory above-the-fold `"Garmin [device model]"` attribution across primary, secondary, exported, social, and combined/derived outputs |
| 46 | Wahoo Fitness | Wahoo Cloud API Reference | https://cloud-api.wahooligan.com/ | OAuth 2.0/PKCE, Sandbox/Prod rate limits (5,000/day; CDN `.fit` exempt), `workout_summary` webhooks, Wahoo-only workout limitation, 10-token cap |
| 47 | Wahoo Support | Wahoo App Release Notes (iOS & Android, Nov–Dec 2026) | https://support.wahoofitness.com/hc/en-us/articles/360000117504-Wahoo-app-release-notes-Android | Health Connect temporary unavailability; iOS v7.4.0 inbound Apple Health route import ([iOS Notes](https://support.wahoofitness.com/hc/en-us/articles/360000117484-Wahoo-app-release-notes-iOS)) |
| 48 | Hammerhead / SRAM | Hammerhead API OpenAPI Spec & License (May 22, 2025) | https://api.hammerhead.io/v1/docs/openapi.yml | OAuth 2.0, `GET /activities/{id}/file` (`.fit`), HMAC webhooks, $0 current fee ([License](https://support.hammerhead.io/hc/en-us/articles/42738760915099-API-Licence-Document)) |
| 49 | COROS Help Center | Partner API Access (Sep 3, 2026) | https://support.coros.com/hc/en-us/articles/53181766856724-Partner-API-Access | Established platform gate, OAuth 2.0, ~5 min webhooks, `getWorkoutDetailFit`, 1,000 calls/min, 3-month lookback |
