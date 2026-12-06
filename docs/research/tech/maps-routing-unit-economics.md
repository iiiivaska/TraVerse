# Technical & Unit-Economics Spike: Maps, Tiles, Offline Routing & Backend (1K / 10K / 100K MAU)

- **Driving Issue**: [#4](https://github.com/iiiivaska/TraVerse/issues/4) (Part of [#1](https://github.com/iiiivaska/TraVerse/issues/1))
- **Unblocks**: Product Grilling #7 (Map/Fog & Offline UX constraints), Product Grilling #9 (Monetization, Paywall Gating & Unit Economics), and subsequent Stack/Map/Routing ADRs
- **Status**: Primary-source research complete
- **Primary Sources Verified**: `2026-12-06` (all external URLs cited inline and cataloged in Section 8)
- **Currency & Labeling Conventions**: EUR vendor rates converted at `€1.00 = $1.10 USD` `[assumption]`. Modeling inputs are tagged `[assumption]`; derived figures are tagged `[estimate]`; unpublished enterprise tiers are marked `[custom enterprise quote]`.

---

## 1. Executive Summary & Headline $/MAU Comparison

### Question & Unblocked Decision

> **Question**: What is the monthly infrastructure cost per Monthly Active User (`$/MAU`) at **1K, 10K, and 100K MAU** across the main map rendering/tile engines (Mapbox, MapLibre + self-hosted Protomaps/PMTiles, managed tile providers, Apple MapKit, Google Maps), cycling routing engines (Valhalla, OSRM, BRouter, GraphHopper, Mapbox Directions), Track/Hex storage, and social sync — given TraVerse's hard **offline-first** requirement on **iOS and Android**?

This spike unblocks three irreversible product and architecture choices before MVP engineering begins:
1. **Map SDK & offline map distribution** (whether offline region packs are legally and financially viable on a freemium tier).
2. **Routing & unexplored-Fog Route planning** (whether "route me into unexplored Fog of War" is technically feasible and affordable).
3. **Free vs. Pro paywall guardrails** (especially around offline packs, live Group Rides, and routing volume).

### Headline Monthly Total Cost & $/MAU (Baseline Workload, Async Group Rides)

| Complete Stack | 1K MAU Total (`$/MAU`) | 10K MAU Total (`$/MAU`) | 100K MAU Total (`$/MAU`) | Offline-First Legal Fit | Unexplored-Hex Routing | 100K MAU Infra % of Net Rev* |
| --- | --- | --- | --- | --- | --- | --- |
| **Stack A — Managed Commercial**<br>*(Mapbox Maps SDK + Mapbox Directions + Supabase Pro + Fly worker + R2 Tracks)* | **$32.00** (`$0.0320`) | **$90.00** (`$0.0090`) | **$2,038.38** (`$0.0204`) | **Constrained** (750 tile-pack cap; no sideloading) | **Poor** (no custom polygon/edge weighting) | **17.5%** (at 30% fee) / **14.4%** (at 15% fee) |
| **Stack B — Hybrid Open / Low-Ops (Recommended)**<br>*(MapLibre Native + Protomaps PMTiles on Cloudflare R2/Workers + Stadia Valhalla @ 1K–10K → 2× Hetzner AX42 Valhalla @ 100K + Supabase Pro + Fly worker)* | **$67.47** (`$0.0675`) | **$143.47** (`$0.0143`) | **$701.51** (`$0.0070`) | **Full** (unlimited PMTiles packs, $0 egress, ODbL) | **Strong** (two-stage H3 frontier + self-hosted Valhalla/GraphHopper) | **6.0%** (at 30% fee) / **5.0%** (at 15% fee) |
| **Stack C — Ultra-Lean Self-Hosted Open**<br>*(MapLibre Native + Protomaps PMTiles on R2/Workers + Hetzner Valhalla + Self-hosted Postgres/API on Hetzner Cloud)* | **$68.70** (`$0.0687`) | **$193.45** (`$0.0193`) | **$473.58** (`$0.0047`) | **Full** (unlimited PMTiles packs, $0 egress, ODbL) | **Strong** (full control over routing engine & limits) | **4.1%** (at 30% fee) / **3.3%** (at 15% fee) |

*\*Worst-case monetization stress test: `$39.99/yr` (`$3.3325/mo`), `5%` paid conversion, `30%` store fee = `$0.1166` net revenue/MAU (`$11,664/mo` at 100K MAU); at `15%` Small Business fee = `$0.1416` net revenue/MAU (`$14,163/mo`).*

### Top 4 Cost Cliffs & Disqualifying Red Flags

1. **Mapbox Navigation SDK v3.x Bankruptcy Trap**: Using Mapbox Navigation SDK instead of Mapbox Directions API + custom UI costs `$0.30/MAU` + `$0.08/trip` (`$5,290/mo` at 10K MAU; `~$46,690/mo` / `$0.47/MAU` at 100K MAU — **404% of net revenue** at 5% conversion). Never adopt metered navigation SDKs in a freemium exploration app.
2. **Offline-First ToS Disqualifications**: **Google Maps Platform** (ToS §3.2.3a/b) and **Apple MapKit** (Xcode/Apple SDKs Agreement) legally forbid pre-fetching and offline tile caching; **Apple MapKit** also has no native Android SDK. **MapTiler Cloud** (§6) prohibits bulk downloading and costs **`$3,718–$4,455/mo`** at 100K MAU; **Stadia Maps** caps offline device cache at **100 MB** without an Enterprise contract.
3. **Managed WebSocket Fan-Out for Live Group Rides**: Adding 5-second live GPS broadcasting on **Supabase Realtime** adds **`+$2,193/mo`** (`+$0.0219/MAU`) at 100K MAU (`864M` messages/mo @ `$2.50/M`), **tripling** Stack B's total infrastructure bill. Keep MVP Group Rides async/post-Ride or isolate live location onto a dedicated Go/Rust WebSocket relay or Cloudflare Durable Objects.
4. **Cloud Egress on Offline Map Packs**: Serving `250 MB` metro PMTiles packs (`4.1 TB/mo` baseline; up to `50 TB/mo` if Riders download whole countries) costs **`$0` egress** on Cloudflare R2 vs. **`$369–$4,500/mo`** on standard `$0.09/GB` cloud egress.

---

## 2. Explicit Usage & Workload Assumptions

All unit-economics calculations below are built from explicit, auditable per-Rider assumptions so they can be stress-tested during Product Grilling #9.

### 2.1 Per-MAU Monthly Workload (Baseline vs. Heavy Rider Sensitivity)

| Workload Dimension | Baseline MAU (`[assumption]`) | Heavy Rider P90 (`[assumption]`) | Notes & Derivation (`[estimate]`) |
| --- | --- | --- | --- |
| **Recorded / Imported Rides** | `6` Rides/mo | `20` Rides/mo | Global recreational/explorer cyclists (mix of weekend & weekday Riders). |
| **Avg Ride Duration / Distance** | `75 min` / `22 km` | `120 min` / `45 km` | ~17.6 km/h avg cycling pace (urban + gravel/trail mix). |
| **GPS Points per Ride (`1 Hz`)** | `4,500` pts | `7,200` pts | Raw GPX XML is ~450 KB–1.2 MB; archived as delta-encoded protobuf/FIT + zstd (~3–5 B/pt). |
| **Compressed Raw Track Size** | `25 KB`/Ride (`150 KB`/mo; `1.8 MB`/yr) | `40 KB`/Ride (`800 KB`/mo; `9.6 MB`/yr) | Stored in object storage (R2), never as raw JSON rows in Postgres. |
| **Map Sessions** | `15` sessions/mo | `40` sessions/mo | App opens that initialize a map view (pre-Ride planning, active Ride, post-Ride Territory check). |
| **Online Vector Tile Requests** | `300` tiles/mo | `1,000` tiles/mo | ~20 net uncached 512px MVT tiles/session after local device disk cache (`MapTiler` baseline: ~4 tiles/initial viewport). |
| **Offline Region Pack Downloads** | `2` packs/yr × `250 MB` = `42 MB`/MAU/mo | `4` packs/yr × `1.5 GB` = `500 MB`/MAU/mo | Metro area (~100×100 km, z0–z14/15) ≈ `150–350 MB`; mid-sized country ≈ `1.5–4 GB` (verified via Protomaps docs). |
| **Cycling Route Generations** | `8` Routes/mo | `25` Routes/mo | Includes initial Route build, waypoint drags, unexplored-Fog tweaks, and off-course recalculations. |
| **Friend Territory Comparisons** | `10` diffs/mo (`10 KB` each = `100 KB`/mo) | `40` diffs/mo (`400 KB`/mo) | Gzipped H3 Hex-set payload fetched via CDN/API and intersected client-side. |
| **Group Rides (Async MVP)** | `1` Group Ride/mo (`4` Riders avg) | `4` Group Rides/mo (`6` Riders avg) | Syncs invite + post-Ride combined Territory diff via REST (`<100 KB`/MAU/mo). |
| **Group Rides (Live WS Sensitivity)** | `2` Group Rides/mo, `90 min`, `5s` tick, `4` fan-out = `8,640` msgs/mo | `4` Group Rides/mo, `120 min`, `5s` tick, `6` fan-out = `34,560` msgs/mo | `90 min × 12 updates/min = 1,080` publishes × `4` recipients = `4,320` messages/Rider/Ride. |

### 2.2 Aggregate System Volumes at 1K / 10K / 100K MAU (Baseline)

| Scale | Rides/mo | 12-Month Track Archive | Online Tile Reqs/mo | Offline Map Egress/mo | Route Calcs/mo | Live WS Msgs/mo (Sensitivity) |
| --- | --- | --- | --- | --- | --- | --- |
| **1,000 MAU** | `6,000` | `1.7 GB` | `0.30M` | `41.0 GB` | `8,000` | `8.64M` |
| **10,000 MAU** | `60,000` | `17.2 GB` | `3.00M` | `410.2 GB` | `80,000` | `86.40M` |
| **100,000 MAU** | `600,000` | `171.7 GB` | `30.00M` | `4,101.6 GB` (`4.1 TB`) | `800,000` | `864.00M` |

### 2.3 H3 Hex Resolution Trade-Offs (Exact Official Uber H3 Metrics)

Source: [Uber H3 Resolution Table](https://h3geo.org/docs/core-library/restable/) (accessed `2026-12-06`).

| H3 Resolution | Avg Hex Area | Avg Edge Length (Approx. Diameter) | Global Hex Count | Est. Unique Hexes / 1-Yr Rider `[estimate]` | Raw `uint64[]` Payload (8 B/Hex) | Compressed Payload (H3 Compact / Roaring64 / Zstd) `[estimate]` | Cycling Exploration UX Fit |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **Res 8** | `0.7373 km²` (`737,328 m²`) | `531.4 m` (~`1.06 km`) | `691.8M` | `~700` | `5.6 KB` | `~2.5 KB` | **Too coarse** for local city rides (1 quick pass clears an entire neighborhood), ideal for district/country rollups. |
| **Res 9 (Recommended)** | `0.1053 km²` (`105,333 m²`) | `200.8 m` (~`402 m`) | `4.84B` | `~2,500` (veteran: `~10,000`) | `20 KB` (`80 KB`) | `~6–8 KB` (`~25 KB`) | **Sweet spot**: ~2–3 city blocks per Hex; rewarding progression on 15–30 km rides without GPS-jitter false misses; compact sync payloads. |
| **Res 10** | `0.0150 km²` (`15,048 m²`) | `75.9 m` (~`152 m`) | `33.90B` | `~10,000` (veteran: `~40,000`) | `80 KB` (`320 KB`) | `~25–35 KB` (`~100 KB`) | Street-level precision, but 4× larger payloads and frustrating "Swiss cheese" gaps on parks/highways where bikes cannot ride. |

> **Design Note for Grilling #7**: Render **Fog of War** visually as either a smooth buffered corridor around recorded Tracks (for high-zoom tactile feel) or Res-9 Hex fills, while indexing **Territory**, **Achievements**, and **Friend** comparisons deterministically on **H3 Res 9** (with parent Res 6/7/8 rollups for fast zoomed-out world maps).

---

## 3. Map Rendering, Vector Tiles & Offline-First Fog of War

### 3.1 Hard Technical & Legal Constraints by Provider

| Option | Pricing Model & Free Tier (Primary Source) | Offline Downloads & Caching ToS | iOS / Android Parity | Fog of War Custom GPU Layer Feasibility |
| --- | --- | --- | --- | --- |
| **Mapbox Maps SDK (v11)** | **0–25,000 MAU: Free**; 25K–125K: **`$4.00 / 1,000 MAU`** (`$0.004/MAU`); 125K–250K: `$3.20 / 1K`; 250K–1.25M: `$2.40 / 1K`; 1.25M+: `[custom enterprise quote]`. Includes Vector & Raster Tile APIs for SDK users. ([Mapbox Pricing](https://www.mapbox.com/pricing), [iOS Pricing Guide](https://docs.mapbox.com/ios/maps/guides/pricing/)) | **Hard cap: 750 unique tile packs** cumulatively across offline regions (`TileStore`). Offline packs included in MAU billing, **but ToS forbids preloading, bundling, or redistributing** offline tiles — each device must download directly from Mapbox servers. ([Mapbox Offline Docs](https://docs.mapbox.com/help/dive-deeper/mobile-offline/), [Android Offline Concepts](https://docs.mapbox.com/android/maps/guides/offline/concepts)) | High (native Swift/Kotlin + Metal/OpenGL). | High (`CustomLayerHost` Metal/OpenGL + GeoJSON/vector sources). |
| **MapLibre Native + Self-Hosted Protomaps PMTiles (Cloudflare R2 + Workers)** | **SDK: `$0` (BSD-2-Clause)**. **R2 Storage**: `10 GB` free, then **`$0.015/GB-mo`**; **Class B reads**: `10M/mo` free, then **`$0.36/M`**; **Class A writes**: `1M/mo` free, then `$4.50/M`; **Egress: `$0`**. **Workers Paid**: **`$5/mo`** (`10M` reqs + `30M` CPU ms included; `+$0.30/M` reqs, `+$0.02/M` CPU ms). Planet PMTiles z0–z15 ≈ `120–139 GB` (ODbL OSM attribution required). ([R2 Pricing](https://developers.cloudflare.com/r2/pricing/), [Workers Pricing](https://developers.cloudflare.com/workers/platform/pricing/), [Protomaps Downloads](https://docs.protomaps.com/basemaps/downloads), [Protomaps Cost Calculator](https://docs.protomaps.com/deploy/cost)) | **Unrestricted offline-first**: App can download self-hosted regional `.pmtiles` extracts (`pmtiles extract`) directly from R2 over HTTPS (zero egress fee) and read them locally via MapLibre Native offline storage or local PMTiles source with **no tile-count ceiling**. | High (iOS Metal, Android OpenGL ES 3.0 & Vulkan 1.0; single C++ core). ([MapLibre Platforms](https://maplibre.org/maplibre-native/docs/book/platforms/index.html)) | High (`MLNCustomStyleLayer` Metal on iOS, Vulkan/OpenGL custom layers on Android, plus dynamic local GeoJSON/MVT H3 overlays). |
| **MapLibre Native + MapTiler Cloud** | **Free**: non-commercial (`5K` sessions / `100K` API reqs). **Flex**: **`$30/mo`** (`25K` sessions or `500K` API reqs); extra **`$2.50/1K` sessions** or **`$0.15/1K` API reqs**. **Custom**: `[custom enterprise quote]`. ([MapTiler Pricing](https://www.maptiler.com/cloud/pricing/)) | **Fails offline-first**: Special Terms §5 allows temporary single-device cache only; §6 **prohibits bulk downloading** and exporting map content without a custom written agreement. Furthermore, MapTiler Server & Data Terms §7 **prohibits hosting MapTiler Data on public cloud**. ([MapTiler Cloud Terms](https://www.maptiler.com/terms/cloud/), [Server & Data Terms](https://www.maptiler.com/terms/server-data/)) | High (via MapLibre Native). | High (via MapLibre Native). |
| **MapLibre Native + Stadia Maps** | **Free**: `200K` credits/mo (non-commercial). **Starter**: **`$20/mo`** (`1M` credits, `+$0.03/1K`). **Standard**: **`$80/mo`** (`7.5M`, `+$0.02/1K`). **Pro**: **`$250/mo`** (`25M`, `+$0.015/1K`). Vector tile = `1` credit. ([Stadia Pricing](https://stadiamaps.com/pricing/)) | **Constrained**: Paid plans allow caching up to **100 MB per device** ("roughly the area of Long Island in vector tiles"); bulk downloading/caching beyond this is prohibited without an Enterprise contract. ([Stadia FAQs](https://stadiamaps.com/faqs/), [Stadia Limits](https://docs.stadiamaps.com/limits/)) | High (via MapLibre Native). | High (via MapLibre Native). |
| **MapLibre Native + Jawg Maps** | **Basic**: Free non-commercial (`25K` map views; `1` view = `15` vector tiles = `375K` tiles). **Pro**: **`€250/mo`** (`~$275/mo`, `100K` views = `1.5M` tiles). **Enterprise**: **`€500/mo`** (`~$550/mo`, `500K` views = `7.5M` tiles). ([Jawg Pricing](https://www.jawg.io/en/pricing/)) | **Constrained**: GTC restricts non-transferable online API consumption; no self-service bulk offline download rights. ([Jawg Terms](https://www.jawg.io/en/terms/)) | High (via MapLibre Native). | High (via MapLibre Native). |
| **Google Maps Platform** | **Mobile Native `Maps SDK`**: **Unlimited Free** (Essentials SKU). **Dynamic Maps (Web)**: `10K` free, then `$7.00/1K`. **2D Map Tiles API**: `100K` free, then `$0.60/1K`. ([Google Maps Pricing](https://developers.google.com/maps/billing-and-pricing/pricing)) | **Disqualified**: Terms §3.2.3(a) **No Scraping** forbids pre-fetching and bulk downloading tiles; §3.2.3(b) **No Caching** prohibits offline storage; §3.2.3(e) prohibits mixing Google Maps Core Services with non-Google maps. ([Google Maps Terms](https://cloud.google.com/maps-platform/terms/)) | High (native iOS & Android SDKs). | **Limited**: No raw Metal/Vulkan custom shader layer; inverted world-covering Fog polygon overlays suffer clipping/performance cliffs with thousands of cutouts. |
| **Apple MapKit** | **Free** inside native iOS/macOS apps (Apple Developer membership `$99/yr`). | **Disqualified**: Xcode and Apple SDKs Agreement explicitly states *"Map Data may not be cached, pre-fetched..."* by third-party apps; Apple Maps' built-in iOS offline feature is not exposed as a downloadable tile API to third-party apps. ([Apple Xcode SLA](https://www.apple.com/legal/sla/docs/xcode.pdf)) | **Disqualified**: iOS/macOS only — **zero native Android SDK**. | Moderate (`MKOverlayRenderer` / CoreGraphics / Metal-backed custom tiles, but cannot share code with Android). |

### 3.2 Vector Tile & Offline Basemap Cost Comparison (1K / 10K / 100K MAU)

Calculations use baseline workload (`15` map sessions/MAU/mo, `300` online vector tiles/MAU/mo, `42 MB`/MAU/mo offline regional packs):

| Map & Tile Engine | 1K MAU (`0.3M` tiles) | 10K MAU (`3.0M` tiles) | 100K MAU (`30.0M` tiles) | Cost Formula & Key Assumptions |
| --- | --- | --- | --- | --- |
| **Protomaps PMTiles on Cloudflare R2 + Workers** | **$15.47** | **$15.47** | **$25.33** | `375 GB` R2 (`125 GB` planet + `250 GB` regional packs; `365 GB` billable × `$0.015` = `$5.47`) + Workers Paid `$5.00` (+ `$6.00` req overage + `$0.90` CPU overage @ 100K) + R2 Class B reads (`50%` cache hit, `1.2` reads/miss → `18M` reads @ 100K, `8M` billable × `$0.36/M` = `$2.95`) + `$5.00/mo` weekly refresh sync `[estimate]`. **Offline pack egress = `$0`**. |
| **Mapbox Maps SDK (Mobile)** | **$0.00** | **$0.00** | **$300.00** | Free up to `25K` MAU; at `100K` MAU: `75K × $4.00/1K = $300.00`. *Capped at 750 offline tile packs/device.* |
| **Stadia Maps (Tiles only)** | **$20.00** | **$80.00** | **$325.00** | Starter `$20` (`1M` credits); Standard `$80` (`7.5M` credits); Pro `$250` (`25M` credits) + `5M × $0.015/1K = $75`. *Offline capped at 100 MB/device.* |
| **MapTiler Flex (by Sessions)** | **$30.00** | **$342.50** | **$3,717.50** | `$30` incl. `25K` sessions; `10K` MAU = `150K` sessions (`+125K × $2.50/1K`); `100K` MAU = `1.5M` sessions (`+1,475K × $2.50/1K`). *Bulk offline prohibited.* |
| **MapTiler Flex (by Tile Reqs)** | **$30.00** | **$405.00** | **$4,455.00** | `$30` incl. `500K` reqs; `10K` MAU = `3M` reqs (`+2.5M × $0.15/1K`); `100K` MAU = `30M` reqs (`+29.5M × $0.15/1K`). *Bulk offline prohibited.* |
| **Jawg Maps** | **$275.00** | **$550.00** | `[custom enterprise quote]` | Commercial requires Pro (`€250`, `1.5M` tiles) @ 1K, Enterprise (`€500`, `7.5M` tiles) @ 10K; 100K (`30M` tiles) exceeds Enterprise tier. |

### 3.3 Fog of War Rendering Architecture on MapLibre Native (iOS & Android)

To maintain **60fps** on multi-year Riders with 10,000+ unlocked Hexes and offline maps:
- **Basemap layer**: MapLibre Native renders Protomaps vector tiles (streamed from R2 online or read from local `.pmtiles` files offline — `pmtiles extract` yields ~60 MB for z0–z6 world overview + ~150–350 MB per cycling metro area at z0–z14/15).
- **Fog of War GPU mask**: Rather than triangulating a giant GeoJSON polygon with 10,000 holes on CPU every frame (which stalls at >1,000 holes), use a **custom GPU render pass** (`MLNCustomStyleLayer` on iOS Metal / Vulkan or OpenGL ES custom layer on Android):
  1. Render the Rider's unlocked H3 Hexes (or Track corridors) in the current viewport into an offscreen 1-channel stencil/alpha texture (clipped spatially via an on-device R-tree / H3 parent prefix index).
  2. Composite an opaque/stylized Fog of War overlay over the basemap where `alpha == 0` (unexplored), and reveal crisp map detail where `alpha > 0` (explored).
  3. **Friend Fog comparison** draws a second lightweight translucent color pass (`Friend-only` vs. `Shared` vs. `Mine-only` Hexes) from the Friend's compact `~6–8 KB` H3 set in `<5 ms`.

---

## 4. Cycling Routing Engines (Online, Offline-First & "Unexplored Fog" Routing)

### 4.1 Cycling Quality, Unexplored-Hex Routing & Offline Capability Matrix

| Engine | Cycling Profile Quality | "Unexplored Fog of War" Routing Feasibility | True On-Device Offline Routing (iOS + Android) | Global OSM Planet Server Specs (Disk / RAM) |
| --- | --- | --- | --- | --- |
| **Valhalla** *(MIT, C++)* | **Excellent**: Native `bicycle` costing supports `bicycle_type` (`Road`, `Hybrid`, `Cross`, `Mountain`), `use_roads`, `use_hills`, `avoid_bad_surfaces`, `cycling_speed`, elevation tiles. ([Valhalla API Docs](https://valhalla.github.io/valhalla/api/route/api-reference/)) | **Good (via Two-Stage Frontier)**: Supports dynamic runtime costing and `exclude_polygons`, **but** default `service_limits` cap `max_exclude_polygons_length = 10,000 m` and `max_exclude_polygons_vertices = 100`; maintainers warn large exclusion polygons cause high per-request CPU ([Valhalla Config](https://github.com/valhalla/valhalla/blob/master/scripts/valhalla_build_config), [Discussion #4225](https://github.com/valhalla/valhalla/discussions/4225)). **Solution**: select unexplored H3 frontier waypoints first, then route via Valhalla (with small local `exclude_polygons` only). | **Feasible (iOS + Android)**: Hierarchical tiled graph architecture designed for low-RAM mmap & regional offline tile slices; C++ core compiles for both iOS and Android. ([Valhalla Architecture](https://valhalla.github.io/valhalla/)) | **Low RAM**: Planet tiles build on `16 GB` RAM + `~400 GB` build disk (with elevation); production serving runs cleanly on **`64 GB` RAM + `2×512 GB` NVMe** (`Hetzner AX42`). ([Mjolnir Docs](https://valhalla.github.io/valhalla/contributing/architecture/mjolnir/), [Discussion #3879](https://github.com/valhalla/valhalla/discussions/3879)) |
| **GraphHopper** *(Apache 2.0, Java)* | **Excellent**: Rich bike/gravel/MTB profiles, elevation, surface/tracktype/smoothness tags. | **Best Native Polygon Weighting**: `custom_model` JSON supports GeoJSON `areas` with `priority` multipliers (softly penalizing explored zones or boosting unexplored Hexes) in **LM (hybrid) or flexible mode** (`ch.disable=true`). *Note: GraphHopper Free API blocks flexible mode.* ([GraphHopper Pricing](https://www.graphhopper.com/pricing/), [Deploy Docs](https://github.com/graphhopper/graphhopper/blob/master/docs/core/deploy.md)) | **Android only**: Java engine embeds on Android, but official iOS port is discontinued/unmaintained -> breaks iOS/Android offline parity. | **Medium-High RAM**: Planet graph (`25–33 GB`) + LM prep for flexible `custom_model` (`~19–25 GB` per profile) needs **`64–128 GB` RAM** (`-Xmx52g` with `FOREIGN_MMAP` or `128 GB` `FOREIGN_ANON`). ([Deploy Docs](https://github.com/graphhopper/graphhopper/blob/master/docs/core/deploy.md)) |
| **BRouter** *(MIT, Java)* | **Best-in-Class Cycling**: Purpose-built for cyclists; fully scriptable `.brf` profiles (Trekking, Fastbike, Gravel, MTB, Safety) with elevation & surface awareness. ([BRouter GitHub](https://github.com/abrensch/brouter/)) | **Strong**: Supports `nogos`, `polylines`, and `polygons` with **configurable soft `weight`** parameters (penalizing visited corridors rather than hard-blocking roads). ([BRouter Android Service](https://zod.github.io/brouter/developers/android_service.html)) | **Android-Native Best / No Native iOS**: Weekly global `5°×5°` `.rd5` segments (`~2–125 MB` each — e.g., `E0_N45.rd5` = `125 MB`, `E0_N50.rd5` = `77.6 MB`; global set ~`15–20 GB`) run offline on Android via `IBRouterService`, **but** Java-only with no native Swift/iOS runtime. ([BRouter Segments](https://brouter.de/brouter/segments4)) | **Tiny Server RAM/Disk**: Runs global `.rd5` segments on a modest `16–32 GB` RAM server (`Hetzner CPX42/AX42`) via mmap. |
| **OSRM** *(BSD-2, C++)* | **Basic**: Static Lua `bicycle.lua` profile; limited surface/hilliness tuning at query time. | **Poor**: Contraction Hierarchies (CH) and MLD bake edge weights at preprocess time; no native per-request `exclude_polygons` or custom model weighting. | **Impractical**: Monolithic in-memory graph (`~123 GiB` planet) unsuitable for mobile devices. | **Very High RAM**: Planet CH/MLD requires **`~123 GiB+` RAM** and `~300 GB` disk per profile (`Hetzner AX102`, `€259/mo`). ([OSRM Wiki](https://github-wiki-see.page/m/Project-OSRM/osrm-backend/wiki/Disk-and-Memory-Requirements)) |
| **Mapbox Directions API** *(Proprietary)* | **Good**: `mapbox/cycling` profile with bike lanes and elevation, though less granular than BRouter/Valhalla for gravel/MTB. | **Poor**: Only basic `exclude` flags (e.g., ferry/unpaved); **no `exclude_polygons`** or custom edge weighting to steer into unexplored Hexes. | **Paywalled**: Directions API is online-only; offline routing requires **Mapbox Navigation SDK** (prohibitively expensive). | Managed SaaS (zero server ops). |

### 4.2 Routing Engine Monthly Cost Comparison (1K / 10K / 100K MAU)

Baseline workload: `8` Route generations/MAU/mo → `8,000` (1K MAU), `80,000` (10K MAU), `800,000` (100K MAU) requests/month:

| Routing Option | 1K MAU (`8K` routes) | 10K MAU (`80K` routes) | 100K MAU (`800K` routes) | Cost Breakdown & Notes |
| --- | --- | --- | --- | --- |
| **Mapbox Directions API** | **$0.00** | **$0.00** | **$1,280.00** | `100K` reqs/mo free; `100K–500K` @ `$2.00/1K` (`$800`); `500K–800K` @ `$1.60/1K` (`$480`). ([Mapbox Pricing](https://www.mapbox.com/pricing)) |
| **Mapbox Navigation SDK v3.x *(TRAP)*** | **$430.00** | **$5,290.00** | **`~$46,690.00`** *(floor)* | Metered trips (`3` active trips/MAU): `$0.30/MAU` (>100 MAU; >20K `[custom enterprise quote]`) + `$0.08–$0.048/trip` (>1K trips). ([Mapbox Pricing](https://www.mapbox.com/pricing)) |
| **Google Routes API (Essentials)** | **$0.00** | **$350.00** | **$2,950.00** | `10K` free; `10K–100K` @ `$5.00/1K` (`$350` @ `80K`; `$450` @ `100K`); `100K–500K` @ `$4.00/1K` (`$1,600`); `500K–800K` @ `$3.00/1K` (`$900`) = `$2,950.00`. *Cannot cache routes offline (ToS §3.2.3a/b).* ([Google Pricing](https://developers.google.com/maps/billing-and-pricing/pricing)) |
| **Stadia Maps Routing (Hosted Valhalla)** | **$20.00** | **$38.00** | **$250.00** | `20` credits/route: `1K` = `160K` cr (Starter `$20`, commercial); `10K` = `1.6M` cr (Starter `$20` + `600K × $0.03/1K` = `$38`); `100K` = `16M` cr (Pro `$250` incl. `25M` cr = `1.25M` routes!). *No custom `service_limits` override.* ([Stadia Routing](https://stadiamaps.com/products/routing-navigation/)) |
| **GraphHopper Routing API** | **$75.90** | **$75.90** | **$526.90** | Basic `€69/mo` (`$75.90`, `5K` cr/day = `150K`/mo); `100K` MAU = `26.7K`/day → Premium `€479/mo` (`$526.90`, `50K` cr/day = `1.5M`/mo). *Includes `custom_model` flexible mode on paid plans.* ([GraphHopper Pricing](https://www.graphhopper.com/pricing/)) |
| **Self-Hosted Valhalla (Hetzner)** | **$33.54** *(regional)* / **$108.90** *(planet)* | **$108.90** *(1× AX42 planet)* | **$217.80** *(2× AX42 planet HA)* | Regional EU/US box: Hetzner `CPX32` (`8 GB` RAM, `160 GB` NVMe, `€30.49`). Global planet: `AX42` (`64 GB` RAM, `2×512 GB` NVMe, unlimited `1 Gbit/s`, `€99/mo` + `€49` one-time setup). ([Hetzner Cloud](https://www.hetzner.com/cloud/regular-performance/), [Hetzner AX](https://www.hetzner.com/dedicated-rootserver/matrix-ax/)) |
| **Self-Hosted GraphHopper LM (Hetzner)** | **$65.44** *(regional)* | **$108.90** *(1× AX42)* | **$284.90** *(1× AX102 `128 GB`)* | Planet with bike + gravel LM profiles benefits from `128 GB` RAM (`AX102`: `€259/mo`, `€129` setup) for fast page-cached `custom_model` queries. ([Hetzner AX](https://www.hetzner.com/dedicated-rootserver/matrix-ax/)) |

> **Architectural Insight on "Unexplored Fog of War" Routing**: Because neither Valhalla nor GraphHopper scales cleanly if fed 5,000 individual Hex polygons per request, TraVerse should implement **Two-Stage Fog Routing**:
> 1. **Stage 1 (H3 Frontier Synthesis — Client or Lightweight Worker)**: Given Rider origin, target loop distance (e.g., `25 km`), and the Rider's compact H3 Res-9 set, score neighboring Res-8/9 Hex clusters by *unexplored density* and pick `3–6` scenic/cycling-accessible frontier waypoints forming a loop.
> 2. **Stage 2 (Cycling Routing Engine)**: Pass those waypoints to **Valhalla** (`bicycle` costing with user's `Bike` type — road/gravel/MTB — plus up to 10 coarse local `exclude_polygons` for immediate already-ridden trunk roads). This delivers fast (`<300 ms`), safe cycling Routes into unexplored Fog of War at **`~$0.0022/MAU`** on two Hetzner `AX42` servers at 100K MAU!
>
> **Offline Routing Strategy (MVP vs. Post-MVP)**: In MVP, **pre-cache planned Routes + turn instructions + PMTiles basemap** offline (covers 95% of forest/roaming Rides cleanly on both iOS and Android). For Post-MVP Pro tier on-device offline rerouting, compile **embedded Valhalla** (shared C++ library for iOS & Android) using downloadable regional routing tile packs hosted on Cloudflare R2 (`$0` egress), avoiding BRouter's Android-only platform split.

---

## 5. Backend, Track/Hex Storage & Social Sync

### 5.1 Storage Architecture: Why Compact Binary Territory Saves 10× DB Cost

A common geospatial trap is normalizing unlocked Hexes into a relational join table (`rider_hexes(rider_id, h3_index, first_visited_at)`):
- **Naive normalized table at 100K MAU**: `100,000 Riders × 2,500 Res-9 Hexes` (Year 1) = **`250M` rows** (`500M–1B` rows by Year 2–3). With Postgres tuple headers (`24 B`), columns (`24 B`), and composite B-tree indexes (`~50 B`), this bloats to **`~30–80 GB` of hot database RAM/disk** and slow Friend-diff `JOIN` queries.
- **Recommended Compact Territory Storage**:
  - **Raw Tracks**: Immutable delta-encoded FIT/protobuf + zstd files in **Cloudflare R2** (`~25 KB/Ride` → `1.7 GB` at 1K MAU, `17.2 GB` at 10K MAU, `171.7 GB` at 100K MAU after 12 months → **`$2.43/mo`** on R2!).
  - **Hex Territory Index**: Store per-Rider compact binary blobs in Postgres (`bytea` partitioned by `(rider_id, h3_res4_region)` containing sorted delta-varint `uint64` H3 Res-9 indexes or Roaring64 bitsets) + materialized summary counts (`hex_count_total`, `hex_count_by_country/city` for Achievements & leaderboards).
  - **Storage Size at 100K MAU**: `100K × ~8 KB` compressed Territory blobs = **`~0.8 GB` hot Territory data** (plus metadata for `6M` Rides/yr, Bikes, Maintenance Schedules, Friends, Achievements → **`~35 GB` total Postgres DB**, easily fitting in a `16–32 GB` RAM Postgres instance!).
  - **Friend Fog Comparison**: Fetch Friend's regional Territory blob (`~6–8 KB`, cacheable by ETag/R2/CDN) and compute set intersection/difference (`A ∩ B`, `A \ B`, `B \ A`) on-device in `<2 ms`. Zero heavy PostGIS spatial joins on the server!

### 5.2 Group Ride Sync: Async MVP vs. Live WebSocket Cost Cliff

| Group Ride Sync Mode | Architecture | Extra Infra Cost @ 1K MAU | Extra Infra Cost @ 10K MAU | Extra Infra Cost @ 100K MAU | Risk Assessment |
| --- | --- | --- | --- | --- | --- |
| **Async / Post-Ride Group Rides (Recommended MVP)** | Shared Group Ride room + invite link; Riders record offline; on Ride completion, Track & newly unlocked Hexes sync via REST and render combined Group Ride Territory + contribution breakdown. | **$0.00** | **$0.00** | **$0.00** | Works 100% offline in forests/mountains; zero battery drain from persistent cellular radio; zero WebSocket cost cliff. |
| **Live 5s GPS Broadcast on Supabase Realtime** | Managed WebSocket Broadcast (`8,640` msgs/MAU/mo @ baseline; `5%` Sunday peak = `5,000` concurrent sockets @ 100K). Supabase Pro includes `5M` msgs (`+$2.50/M`) & `500` peak conns (`+$10/1K`). ([Supabase Pricing](https://supabase.com/pricing)) | **$9.10** *(3.64M extra msgs)* | **$203.50** *(81.4M extra msgs)* | **`+$2,192.50`** *(859M extra msgs + 4.5K peak conns)* | **Major Margin Leak**: Adds `+$0.0219/MAU` — more than 3× Stack B's entire non-live backend + map + routing bill! |
| **Live 10–15s GPS Broadcast on Self-Hosted Go/Rust WS Relay (Fly.io / Hetzner)** | Dedicated stateless WebSocket fan-out server (e.g., 2× `Fly shared-cpu-2x` `$26.78/mo` or Hetzner `CPX22` `€16.99/mo`) with `15s` throttle (`3×` fewer msgs) and optional Redis pub/sub. | **$13.39** | **$26.78** | **`~$55–$90/mo`** *(incl. outbound data)* | **96% cheaper** than managed Realtime at 100K MAU, while keeping Pro-tier live-dot sharing financially viable Post-MVP. |

### 5.3 Backend Platform Cost Comparison (Auth + Postgres + Track Worker + Object Storage)

Primary sources: [Supabase Pricing](https://supabase.com/pricing), [Neon Pricing](https://neon.com/pricing), [Fly.io Pricing](https://fly.io/docs/about/pricing/), [Hetzner Cloud](https://www.hetzner.com/cloud/regular-performance/), [Cloudflare R2 Pricing](https://developers.cloudflare.com/r2/pricing/) (all accessed `2026-12-06`).

| Backend Stack | 1K MAU | 10K MAU | 100K MAU | Line-Item Sizing & Scaling Notes |
| --- | --- | --- | --- | --- |
| **Supabase Pro + Fly.io H3/Import Worker + R2 Tracks *(Used in Stacks A & B)*** | **$32.00** | **$90.00** | **$458.38** | **1K**: Supabase Pro `$25` (incl. Micro `1 GB`, `8 GB` disk, `100K` Auth MAU, `250 GB` egress) + Fly `shared-cpu-1x 1GB` `$6.70` + R2 `$0.30`. **10K**: Supabase Pro `$25` + Medium compute (`$60 − $10 credit = $50`) + Fly `shared-cpu-2x` `$13.39` + R2 `$1.61`. **100K**: Supabase Pro `$25` + `2XL` compute `8 vCPU / 32 GB` (`$410 − $10 = $400`) + `27 GB` extra disk (`$3.38`) + 2× Fly `shared-cpu-2x` (`$26.78`) + R2 `172 GB` Tracks (`$2.43`) + buffer (`$0.79`). *Watch cliff at >100K MAU: Supabase Auth adds `$0.00325/MAU`.* |
| **Neon Postgres + Fly.io API/Worker + R2 Tracks *(Alternative Managed)*** | **$25.00** | **$95.00** | **$415.00** `[estimate]` | Neon Launch `$0.106/CU-hr` + `$0.35/GB-mo` storage (`500 GB` egress incl.): 1K ≈ `140 CU-hr` (`$15`) + Fly (`$10`); 10K ≈ `500 CU-hr` (`$53`) + `5 GB` (`$2`) + Fly (`$40`); 100K Scale (`$0.222/CU-hr` @ `1,500 CU-hr` ≈ `$333` + `35 GB` `$12` + Fly `$70`). *Requires separate Auth (e.g., self-hosted Better Auth/Keycloak).* |
| **Self-Hosted Hetzner Cloud Postgres + Go/Node API + R2 Tracks *(Used in Stack C)*** | **$19.69** | **$69.08** | **$230.46** | **1K**: 1× `CPX22` (`4 GB` RAM, `80 GB` NVMe, `20 TB` traffic, `€16.99 = $18.69`) + R2 WAL/Tracks `$1`. **10K**: 2× `CPX32` (`8 GB` RAM, `€60.98 = $67.08`) + R2 `$2`. **100K**: 2× `CPX52` HA Postgres (`24 GB` RAM, `480 GB` NVMe, `€170.98 = $188.08`) + 2× `CPX22` API/WS (`€33.98 = $37.38`) + R2 WAL/Tracks `$5`. *Lowest cost, but requires team DBA/DevOps ownership for HA failover, patching, and Auth.* |

---

## 6. Total Unit-Economics Model (1K / 10K / 100K MAU) & Subscription Margin Check

### 6.1 Side-by-Side Total Monthly Cost & $/MAU Breakdown (Stacks A, B, C)

| Cost Component | Stack A: Managed Commercial | Stack B: Hybrid Open (Recommended) | Stack C: Ultra-Lean Self-Hosted |
| --- | --- | --- | --- |
| **1,000 MAU** | | | |
| Maps & Offline Vector Tiles | `$0.00` (Mapbox <25K free) | `$15.47` (Protomaps R2 + Workers) | `$15.47` (Protomaps R2 + Workers) |
| Cycling Routing | `$0.00` (Mapbox Dir <100K free) | `$20.00` (Stadia Valhalla Starter) | `$33.54` (Hetzner `CPX32` regional Valhalla) |
| Backend, DB, Track Archive & Sync | `$32.00` (Supabase Pro + Fly + R2) | `$32.00` (Supabase Pro + Fly + R2) | `$19.69` (Hetzner `CPX22` + R2) |
| **Total @ 1K MAU (`$/MAU`)** | **`$32.00`** (**`$0.0320`**) | **`$67.47`** (**`$0.0675`**) | **`$68.70`** (**`$0.0687`**) |
| **10,000 MAU** | | | |
| Maps & Offline Vector Tiles | `$0.00` (Mapbox <25K free) | `$15.47` (Protomaps R2 + Workers) | `$15.47` (Protomaps R2 + Workers) |
| Cycling Routing | `$0.00` (Mapbox Dir <100K free) | `$38.00` (Stadia Valhalla Starter+overage) | `$108.90` (Hetzner `AX42` global Valhalla) |
| Backend, DB, Track Archive & Sync | `$90.00` (Supabase Pro Medium + Fly) | `$90.00` (Supabase Pro Medium + Fly) | `$69.08` (2× Hetzner `CPX32` + R2) |
| **Total @ 10K MAU (`$/MAU`)** | **`$90.00`** (**`$0.0090`**) | **`$143.47`** (**`$0.0143`**) | **`$193.45`** (**`$0.0193`**) |
| **100,000 MAU** | | | |
| Maps & Offline Vector Tiles | `$300.00` (Mapbox 75K paid MAU) | `$25.33` (Protomaps R2 + Workers) | `$25.33` (Protomaps R2 + Workers) |
| Cycling Routing | `$1,280.00` (Mapbox Dir 800K reqs) | `$217.80` (2× Hetzner `AX42` Valhalla HA) | `$217.80` (2× Hetzner `AX42` Valhalla HA) |
| Backend, DB, Track Archive & Sync | `$458.38` (Supabase Pro 2XL + Fly + R2) | `$458.38` (Supabase Pro 2XL + Fly + R2) | `$230.46` (Hetzner HA Postgres + API + R2) |
| **Total @ 100K MAU (`$/MAU`)** | **`$2,038.38`** (**`$0.0204`**) | **`$701.51`** (**`$0.0070`**) | **`$473.58`** (**`$0.0047`**) |

### 6.2 Architecture Trade-Off Matrix

| Criterion | Stack A (Managed Mapbox) | Stack B (Hybrid Open — Recommended) | Stack C (Self-Hosted Open) |
| --- | --- | --- | --- |
| **100K MAU Cost (`$/MAU`)** | `$0.0204` (`$2,038/mo`) | **`$0.0070`** (`$702/mo`) | **`$0.0047`** (`$474/mo`) |
| **Offline-First Viability** | Constrained (750 tile packs, no sideloading) | **Full** (unlimited regional PMTiles, $0 egress) | **Full** (unlimited regional PMTiles, $0 egress) |
| **Unexplored-Fog Routing** | Poor (no custom weighting/polygons) | **Strong** (H3 frontier + Valhalla custom config) | **Strong** (H3 frontier + Valhalla custom config) |
| **iOS & Android Parity** | High | **High** (MapLibre Native Metal + Vulkan) | **High** (MapLibre Native Metal + Vulkan) |
| **Ops / DevOps Burden** | Very Low | **Low–Moderate** (managed DB/Auth + R2 static PMTiles + 2 Valhalla nodes @ scale) | **High** (self-managed Postgres HA, backups, Auth, security patching) |
| **Vendor Lock-In Risk** | **High** (proprietary SDK, style spec, pricing cliffs) | **Low** (open OSM/PMTiles/MapLibre/Valhalla + standard Postgres) | **Minimal** (portable containers + R2/S3) |

### 6.3 Gross Margin Stress Test (Net Revenue After App Store & Google Play Fees)

Verified store commission rules (accessed `2026-12-06`):
- **Apple App Store**: `15%` under the [App Store Small Business Program](https://developer.apple.com/app-store/small-business-program/) (up to `$1M` annual proceeds) and for Year-2+ auto-renewable subscriptions; `30%` standard Year-1 rate above `$1M` proceeds ([Apple Subscriptions](https://developer.apple.com/app-store/subscriptions/)).
- **Google Play**: `15%` on all auto-renewing subscriptions regardless of revenue, and `15%` on the first `$1M` annual earnings (`30%` above `$1M` on non-subscription transactions) ([Google Play Service Fees](https://support.google.com/googleplay/android-developer/answer/112622?hl=en)).

#### Net Monthly Revenue per MAU (Blended Across Free + Paid Riders)

| Subscription Price | Paid Conversion | Store Fee | Net Rev / MAU / mo | Net Monthly Rev @ 1K MAU | Net Monthly Rev @ 10K MAU | Net Monthly Rev @ 100K MAU |
| --- | --- | --- | --- | --- | --- | --- |
| **`$39.99/yr`** (`$3.3325/mo`) | `5%` | `30%` *(worst case)* | **`$0.1166`** | `$116.64` | `$1,166.38` | `$11,663.75` |
| **`$39.99/yr`** (`$3.3325/mo`) | `5%` | `15%` *(Small Biz / Play)* | **`$0.1416`** | `$141.63` | `$1,416.31` | `$14,163.13` |
| **`$39.99/yr`** (`$3.3325/mo`) | `10%` | `30%` | **`$0.2333`** | `$233.28` | `$2,332.75` | `$23,327.50` |
| **`$39.99/yr`** (`$3.3325/mo`) | `10%` | `15%` | **`$0.2833`** | `$283.26` | `$2,832.63` | `$28,326.25` |
| **`$4.99/mo`** | `5%` | `30%` | **`$0.1746`** | `$174.65` | `$1,746.50` | `$17,465.00` |
| **`$4.99/mo`** | `5%` | `15%` | **`$0.2121`** | `$212.08` | `$2,120.75` | `$21,207.50` |
| **`$4.99/mo`** | `10%` | `15%` *(best case)* | **`$0.4242`** | `$424.15` | `$4,241.50` | `$42,415.00` |

#### Infrastructure Share of Net Revenue & Gross Margin at 100K MAU

| Stack / Scenario at 100K MAU | Infra `$/MAU` | Worst Case (`$0.1166`/MAU)<br>Infra % / Gross Margin | Mid Case (`$0.1416`/MAU)<br>Infra % / Gross Margin | Best Case (`$0.4242`/MAU)<br>Infra % / Gross Margin | Freemium Sustainability Verdict |
| --- | --- | --- | --- | --- | --- |
| **Stack C (Self-Hosted Open)** | `$0.0047` | `4.1%` / **`95.9%`** | `3.3%` / **`96.7%`** | `1.1%` / **`98.9%`** | **Profitable even at 1% paid conversion** |
| **Stack B (Hybrid Open — Recommended)** | `$0.0070` | `6.0%` / **`94.0%`** | `5.0%` / **`95.0%`** | `1.7%` / **`98.3%`** | **Generous free tier highly sustainable** |
| **Stack A (Mapbox Maps + Dir + Supabase)** | `$0.0204` | `17.5%` / **`82.5%`** | `14.4%` / **`85.6%`** | `4.8%` / **`95.2%`** | Profitable, but routing grows linearly; fails offline/Fog UX |
| **Trap 1: Stack A + Supabase Live WS** | `$0.0423` | `36.3%` / `63.7%` | `29.9%` / `70.1%` | `10.0%` / `90.0%` | **Erodes SaaS margin severely** on low conversion |
| **Trap 2: MapTiler Flex Sessions + Supa + Routing** | `$0.0439` | `37.7%` / `62.3%` | `31.0%` / `69.0%` | `10.4%` / `89.6%` | **Margin-crushing** + violates bulk offline ToS |
| **Trap 3: Mapbox Navigation SDK v3 (3 trips/MAU)** | **`$0.4715`** | **`404.2%`** / **`-304.2%`** | **`332.9%`** / **`-232.9%`** | **`111.2%`** / **`-11.2%`** | **UNDERWATER in every scenario (instant bankruptcy)** |

> **Heavy-Rider Free-Tier Safety Check**: Even if a free Rider is a **P90 Heavy Rider** (`1,000` online tiles/mo, `500 MB/mo` offline packs, `25` Routes/mo), on **Stack B** their marginal cost is only `~$0.009/mo` (because R2 egress is `$0` and Valhalla runs on fixed-capacity Hetzner dedicated hardware). On **Stack A (Mapbox Directions)**, that same P90 Heavy free Rider costs `$0.04–$0.05/mo` in marginal Directions API fees alone — 5× higher variable burn.

---

## 7. Cost Cliffs, Technical Risks & Recommendations for Grilling #7 & #9

### 7.1 Concrete Cost Cliffs to Monitor

1. **25K MAU & 100K Routes/mo (Mapbox Free-Tier Cliff)**: Stack A looks "cheapest" (`$32–$90/mo`) below 10K MAU solely due to Mapbox's `25K MAU` and `100K Directions` free tiers. Crossing 25K–100K MAU triggers a **22× jump** (`$90 → $2,038/mo`) right when switching map SDKs and styling is most painful. Starting on **MapLibre Native + PMTiles** avoids a costly mid-flight migration for only `+$35/mo` at 1K MAU.
2. **100K MAU Auth Cliff on Supabase Pro**: Supabase Pro includes `100,000` Auth MAUs, then charges **`$0.00325/MAU`** (`+$325/mo` per additional 100K MAU). Plan clean JWT/auth abstraction so TraVerse can migrate Auth (or graduate to self-hosted Postgres/Better Auth) cleanly above 150K–200K MAU if needed.
3. **10K → 25K MAU Routing Cutover**: Below `~80K` routes/mo (`~10K` MAU), **Stadia Maps Valhalla API** (`$20–$38/mo`) beats operating a dedicated planet server (`$109/mo`) *unless* custom Valhalla `service_limits` (`exclude_polygons`) are required on Day 1. Because both Stadia Routing and self-hosted Valhalla speak the **exact same Valhalla JSON API**, migrating from Stadia to Hetzner `AX42` is a 1-line base-URL flip!
4. **R2 Cold-Tail Latency on PMTiles**: Protomaps docs explicitly note Cloudflare R2 origin latency can reach `~500 ms` on cold cache misses ([Protomaps Cloudflare Guide](https://docs.protomaps.com/deploy/cloudflare/)). Mitigate with aggressive Cloudflare edge caching (`Cache-Control: public, max-age=86400`), immutable versioned PMTiles filenames (e.g., `planet-20261201.pmtiles`), and encouraging Riders to download their home metro pack on Day 1 (giving `<5 ms` local disk tile reads!).
5. **Routing Planet Rebuild & Elevation Storage**: Building global Valhalla tiles with elevation data needs `~400–600 GB` temporary NVMe disk and `16–64 GB` RAM. Run weekly/monthly builds on an ephemeral hourly Hetzner Dedicated box (`AX42` `€0.1586/hr` × `12 hrs` ≈ `$2.10/build`) and rsync finished tile tarballs to production nodes / R2 — never build on the live serving server.

### 7.2 Concrete Recommendations for Product Grilling #7 & #9

- **For Grilling #7 (Map, Fog, Routing & Offline UX)**:
  - Lock **H3 Res 9** (`0.105 km²`, ~`201 m` edge) as canonical exploration Hex resolution, with Res 6/7/8 parent rollups for zoomed-out views.
  - Lock **Async/Post-Ride Group Rides** for MVP; defer live-dot GPS sharing to Post-MVP (and when built, throttle to `15s` on a dedicated WebSocket relay, never Supabase Realtime).
  - Ship **Offline-First MVP** as: (a) offline GPS Track recording + live Fog clearing, (b) downloadable regional `.pmtiles` basemaps (`150–350 MB` metro packs), and (c) pre-cached planned Routes. Defer full on-device offline rerouting (embedded Valhalla) to Post-MVP.
  - Design **"Explore Unexplored Fog" Route Planning** using the two-stage H3 frontier-waypoint generator + Valhalla cycling profile (`Road` / `Hybrid` / `Cross` / `Mountain` mapped directly to the Rider's `Bike` in the Bike Garage!).
- **For Grilling #9 (Monetization & Paywall Guardrails)**:
  - **Free tier can be genuinely generous** on Stack B (`$0.0070/MAU` at 100K MAU): unlimited Track recording, online Fog of War, 1 home-region offline pack (`~250 MB`), basic cycling Routes, and Friend Fog comparison all remain solidly profitable even at `5%` paid conversion (`94%–95%` gross margin).
  - **Gate high-value, non-commodity features to Pro** (`$39.99/yr` or `$4.99/mo`): unlimited multi-region/country offline packs (protects UX & perceived value even though R2 egress is `$0`), **"Unexplored Fog" AI/smart loop generator**, multi-Bike garage & Maintenance Schedules, advanced Friend Territory overlays / Group Ride leaderboards, and Post-MVP live Group Ride radar / on-device offline rerouting.

### 7.3 ADR Candidate Assessment

**Strong ADR Candidate (`ADR-001: MapLibre Native + Protomaps PMTiles on Cloudflare R2 + Valhalla Routing Architecture`)**:
- **Hard to reverse?** Yes — Map SDK choice couples native Metal/Vulkan Fog-of-War shaders, offline pack lifecycle, and styling; routing engine choice couples cycling profile fidelity and Fog-routing APIs.
- **Surprising without context?** Yes — Mapbox looks cheaper at 1K–10K MAU due to free tiers, and Google/MapTiler/Stadia look viable until offline-first ToS clauses and the Navigation SDK / Realtime WebSocket cost cliffs are audited.
- **Real trade-offs?** Yes — accepting minor PMTiles pipeline maintenance and R2 edge-cache tuning in exchange for 100% offline-first legal freedom, `$0` offline pack egress, and `94%+` gross margins at 100K MAU.

---

## 8. Primary Sources & Access Log (`2026-12-06`)

1. **Mapbox Pricing** (Maps SDK Mobile MAU, Directions API, Navigation SDK v3.x): https://www.mapbox.com/pricing
2. **Mapbox Maps SDK for iOS — Pricing Guide**: https://docs.mapbox.com/ios/maps/guides/pricing/
3. **Mapbox Offline Maps Overview & 750 Tile-Pack Cap**: https://docs.mapbox.com/help/dive-deeper/mobile-offline/
4. **Mapbox Android Offline Concepts & Constraints** (TileStore, no redistribution/preloading): https://docs.mapbox.com/android/maps/guides/offline/concepts
5. **Mapbox iOS Offline Maps Guide**: https://docs.mapbox.com/ios/maps/guides/offline/
6. **Mapbox Pricing by Products** (SDK billing breakdown): https://docs.mapbox.com/accounts/guides/pricing/
7. **MapLibre Native — Platforms & Rendering Backends** (Metal, Vulkan, OpenGL ES): https://maplibre.org/maplibre-native/docs/book/platforms/index.html
8. **MapLibre Native GitHub Repository**: https://github.com/maplibre/maplibre-native
9. **Protomaps Basemap Downloads** (Planet ~120 GB z0–z15, ODbL, `pmtiles extract`): https://docs.protomaps.com/basemaps/downloads
10. **Protomaps Cost Calculator** (Cloudflare R2 + Workers breakdown): https://docs.protomaps.com/deploy/cost
11. **Protomaps Cloudflare Integration Guide** (Workers + R2 latency & cost notes): https://docs.protomaps.com/deploy/cloudflare/
12. **Protomaps Getting Started** (z0–z6 ~60 MB world overview, regional bbox extract): https://docs.protomaps.com/guide/getting-started
13. **Cloudflare R2 Pricing** (`$0.015/GB-mo`, `$0.36/M` Class B, `$0` egress, free tier): https://developers.cloudflare.com/r2/pricing/
14. **Cloudflare Workers Pricing** (`$5/mo` Paid plan, `10M` reqs, `$0.30/M`, CPU ms): https://developers.cloudflare.com/workers/platform/pricing/
15. **MapTiler Cloud Pricing** (Free, Flex `$30/mo`, `$2.50/1K` sessions, `$0.15/1K` API reqs): https://www.maptiler.com/cloud/pricing/
16. **MapTiler Cloud Special Terms** (§5 temporary device cache, §6 no bulk downloading): https://www.maptiler.com/terms/cloud/
17. **MapTiler Server & Data Special Terms** (§7 no public-cloud hosting): https://www.maptiler.com/terms/server-data/
18. **Stadia Maps Pricing** (Credit schedule, Starter/Standard/Pro plans): https://stadiamaps.com/pricing/
19. **Stadia Maps Routing & Navigation Pricing** (Valhalla `20` credits/route): https://stadiamaps.com/products/routing-navigation/
20. **Stadia Maps FAQs** (`100 MB` per-device offline cache limit): https://stadiamaps.com/faqs/
21. **Stadia Maps Service Limits** (bulk downloading/caching prohibition): https://docs.stadiamaps.com/limits/
22. **Jawg Maps Pricing** (Basic/Pro `€250`/Enterprise `€500` map views): https://www.jawg.io/en/pricing/
23. **Jawg Maps Terms**: https://www.jawg.io/en/terms/
24. **Google Maps Platform Core Services Pricing** (Mobile Native `Maps SDK` unlimited free; `Routes API` tiers): https://developers.google.com/maps/billing-and-pricing/pricing
25. **Google Maps Platform Terms of Service** (§3.2.3a No Scraping, §3.2.3b No Caching, §3.2.3e No Non-Google Mixing): https://cloud.google.com/maps-platform/terms/
26. **Apple Xcode and Apple SDKs Agreement** (MapKit no-caching/pre-fetching clause): https://www.apple.com/legal/sla/docs/xcode.pdf
27. **Valhalla Architecture & Offline Tiled Graph Overview**: https://valhalla.github.io/valhalla/
28. **Valhalla Routing API Reference** (`bicycle` costing options, `exclude_polygons`): https://valhalla.github.io/valhalla/api/route/api-reference/
29. **Valhalla Default Service Limits** (`max_exclude_polygons_length: 10000`, `max_exclude_polygons_vertices: 100`): https://github.com/valhalla/valhalla/blob/master/scripts/valhalla_build_config
30. **Valhalla Mjolnir Architecture** (planet build RAM/SSD requirements): https://valhalla.github.io/valhalla/contributing/architecture/mjolnir/
31. **Valhalla Planet Disk & Elevation Requirements** (Discussion #3879): https://github.com/valhalla/valhalla/discussions/3879
32. **Valhalla Large `exclude_polygons` Performance Notes** (Discussion #4225): https://github.com/valhalla/valhalla/discussions/4225
33. **GraphHopper Pricing** (Basic `€69`, Standard `€199`, Premium `€479`; flexible mode rules): https://www.graphhopper.com/pricing/
34. **GraphHopper Deployment & Planet Memory Docs** (CH vs. LM `64–128 GB` RAM): https://github.com/graphhopper/graphhopper/blob/master/docs/core/deploy.md
35. **BRouter Repository** (cycling profiles, Android offline architecture): https://github.com/abrensch/brouter/
36. **BRouter Global `.rd5` Segment Index** (measured 5°×5° segment file sizes): https://brouter.de/brouter/segments4
37. **BRouter Android Service Docs** (`nogos`, weighted `polygons` & `polylines`): https://zod.github.io/brouter/developers/android_service.html
38. **OSRM Disk & Memory Requirements Wiki** (`~123 GiB` RAM planet, `~300 GB` disk): https://github-wiki-see.page/m/Project-OSRM/osrm-backend/wiki/Disk-and-Memory-Requirements
39. **Uber H3 Resolution Table** (exact Hex areas & edge lengths for Res 0–15): https://h3geo.org/docs/core-library/restable/
40. **Supabase Pricing** (Pro `$25`, compute add-ons, Auth `100K` MAU + `$0.00325/MAU`, Realtime `$2.50/M` msgs & `$10/1K` peak conns): https://supabase.com/pricing
41. **Neon Postgres Pricing** (Free, Launch `$0.106/CU-hr`, Scale `$0.222/CU-hr`, `$0.35/GB-mo`): https://neon.com/pricing
42. **Fly.io Resource Pricing** (`shared-cpu`, `performance`, volumes `$0.15/GB`, egress `$0.02–$0.12/GB`): https://fly.io/docs/about/pricing/
43. **Hetzner Cloud Regular-Performance Pricing** (`CPX02–CPX62`, `20 TB` EU traffic included): https://www.hetzner.com/cloud/regular-performance/
44. **Hetzner Dedicated AX Matrix** (`AX42` `€99/mo` `64 GB` RAM, `AX102` `€259/mo` `128 GB` RAM, unlimited `1 Gbit/s`): https://www.hetzner.com/dedicated-rootserver/matrix-ax/
45. **Apple App Store Small Business Program** (`15%` commission up to `$1M` proceeds): https://developer.apple.com/app-store/small-business-program/
46. **Apple Auto-Renewable Subscriptions** (`15%` Year-2+ / Small Business vs `30%` Year-1): https://developer.apple.com/app-store/subscriptions/
47. **Google Play Service Fees** (`15%` subscriptions & first `$1M` tier): https://support.google.com/googleplay/android-developer/answer/112622?hl=en
