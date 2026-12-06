# ADR-002: Map & Fog Engine Architecture and Tile-Grid `Region Pack` Pipeline

- **Status**: Accepted *(Pre-Code Gates [#34](https://github.com/iiiivaska/TraVerse/issues/34) & [#35](https://github.com/iiiivaska/TraVerse/issues/35) Closed / PASS; SDK boundaries synced with [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md))*
- **Date**: `2026-12-06` *(Synced `2026-12-07` via [#43](https://github.com/iiiivaska/TraVerse/issues/43))*
- **Driving Issue**: [#28](https://github.com/iiiivaska/TraVerse/issues/28) (unblocked by [#25](https://github.com/iiiivaska/TraVerse/issues/25); gates closed by [#34](https://github.com/iiiivaska/TraVerse/issues/34), [#35](https://github.com/iiiivaska/TraVerse/issues/35), and [#43](https://github.com/iiiivaska/TraVerse/issues/43))
- **Founder Decisions**: `D-43 A` (On-Device `Valhalla` guardrails), `D-46 A` (2.5D tilted camera + 3D buildings + hillshade/contours in `v1.0`; true 3D DEM Terrain mesh & 3D Globe deferred to `v1.1`), `D-51 A` & `D-53 A` ([`ADR-005`](./005-split-push-sdk-repos-and-design-system.md))
- **Specs & Inputs**: [`02-features-and-mvp-scope.md`](../product/02-features-and-mvp-scope.md) (§1, §3, §4), [`04-constraints-and-risks.md`](../product/04-constraints-and-risks.md) (`T-2`–`T-6`, `T-8`, `E-1`–`E-3`), [`maps-routing-unit-economics.md`](../research/tech/maps-routing-unit-economics.md), [`valhalla-on-device-spike.md`](../research/tech/valhalla-on-device-spike.md), [`android-maplibre-vulkan-vs-gles-gate.md`](../research/tech/android-maplibre-vulkan-vs-gles-gate.md) ([#34](https://github.com/iiiivaska/TraVerse/issues/34)), [`valhalla-multipack-border-gate.md`](../research/tech/valhalla-multipack-border-gate.md) ([#35](https://github.com/iiiivaska/TraVerse/issues/35))
- **Verified `context7` Libraries (`2026-12-06`)**: `/maplibre/maplibre-native`, `/websites/maplibre_maplibre-native_ios_maplibre`, `/protomaps/pmtiles`, `/valhalla/valhalla`, `/uber/h3` (see [`docs/agents/toolbox.md`](../agents/toolbox.md))

---

## 1. Context

TraVerse's signature product differentiation is an atmospheric, sunlit-readable **`Fog of War`** cycling atlas backed by 100% offline vector maps, 100% on-device cycling routing (`Valhalla`), and street-level **H3 Res 10** (`~152 m`) `Hex` exploration. Four launch-blocking hazards must be retired cleanly in `v1.0`:
- **`T-4`**: Maintaining **60fps** interactive pan/zoom with **`40,000` unlocked H3 Res 10 `Hex`es** and **`500,000` `Track` points** at a tilted **`pitch 60°`** camera with 3D buildings (`fill-extrusion`).
- **`T-5`**: Keeping battery drain within **≤ 12–15%/hr** (screen off in pocket) and **≤ 20–25%/hr** (active HUD on handlebars).
- **`T-6` & `E-1`**: Delivering compact, airplane-mode-ready **`Region Pack`s** from Cloudflare R2 (`$0` egress) without broken borders, duplicate denominators, or mixed-version corruption during mid-`Ride` updates.
- **`T-3` & `E-3`**: Preventing `Valhalla` from routing riders onto unprotected `highway=trunk` corridors, staircases, or dead-end spurs in both Western European and sparse non-Western OSM geographies.

---

## 2. Decision

### 2.1 Map Rendering Engine & True Offline Cold Start

1. **Engine**: **`MapLibre Native`** (BSD-2-Clause) + **`Protomaps PMTiles`** (local single-file vector tile archives read via `pmtiles://` / local file-backed tile source; zero proprietary Google/Apple/Mapbox/MapTiler offline-caching ToS traps).
2. **Platform GPU Backends**:
   - **iOS (`16.4+`)**: `MapLibre Native` **Metal** backend (`v6+`) using `MLNCustomStyleLayer` (`didMove(to:)`, `willMove(from:)`, `draw(in:with:)` with `MLNStyleLayerDrawingContext.projectionMatrix` under `#if MLN_RENDER_BACKEND_METAL`).
   - **Android (`API 28+`)**: **Locked to single-backend OpenGL ES (`org.maplibre.gl:android-sdk-opengl:13.8.0`)** per Pre-Code Gate [#34](https://github.com/iiiivaska/TraVerse/issues/34) ([`android-maplibre-vulkan-vs-gles-gate.md`](../research/tech/android-maplibre-vulkan-vs-gles-gate.md)): verified `16 KB` (`0x4000`) ELF64 `PT_LOAD` alignment on `arm64-v8a` (`10.56 MiB` raw / `3.68 MiB` AAR-zip), ABI-stable Prefab `mln::style::CustomLayerHost` + NDK `GLESv3` for half-res `GL_R8` offscreen cutout + fullscreen `Fog of War` pass, and `SurfaceView` default. We reject `android-sdk-vulkan:13.8.0` for `v1.0` due to non-ABI-stable `vk::detail::DispatchLoaderDynamic` Prefab coupling, missing frame-in-flight/deletion-queue custom-layer hooks, and active MediaTek Mali/PowerVR/hillshade Vulkan bugs (`#4464`, `#5018`, `#5191`, `#4506`, `#4911`), and explicitly **reject** shipping the dual Vulkan+GLES AAR (`android-sdk-vulkan-opengl:13.8.0`, `+12.47 MiB` raw / `+4.36 MiB` compressed bloat).
3. **True Airplane-Mode Cold Start (`T-6`)**:
   - The app binary bundles: (a) a compact `z0–z6` global overview `.pmtiles` (`~15–25 MB`), (b) complete local **`style.json`**, (c) local **`glyphs`** (SDF font PBFs for street/park labels), and (d) local **`sprites`** (map icons & shields). Zero network requests are required to render the world map on first launch in airplane mode.
4. **2.5D Camera, 3D Buildings & Relief (`D-46 A`)**:
   - **`v1.0` ships**: tilted 2.5D camera (`pitch` up to `60°`), 3D buildings (`fill-extrusion`), and a toggleable compact relief layer (pre-baked hillshade/contour tiles inside the `Region Pack`).
   - **Deferred to `v1.1`**: true 3D DEM terrain mesh and 3D Globe projection. Custom layers in MapLibre Native do not drape onto a 3D terrain mesh (causing fog to float flat at `z = 0`), and upstream MapLibre Globe projection is not yet production-stable with custom layers. In `v1.0`, `z0–z3` uses the flat world overview with luminous H3 Res 4–6 explored clusters.

### 2.2 Single-Pass GPU `Fog of War` Architecture (`T-4`, `T-5`)

We explicitly **reject** two naive designs: (a) CPU GeoJSON polygons with thousands of holes (freezes at `> 2K` `Hex`es), and (b) drawing a "road skeleton layer *above* the `Fog of War`" (at `pitch 60°`, roads drawn above the fog bleed visually *through* 3D `fill-extrusion` buildings because MapLibre does not carry building depth across higher style layers).

Instead, `packages/map-fog-engine` splits CPU preparation and GPU compositing cleanly via **`B1-split`** ([`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) §2.2), with zero dependency on `packages/offline-routing-core`:

1. **Worker-Thread CPU Geometry & Spatial Culling (`packages/map-fog-engine/fog-prep`, C++20/C11 `tv_fog_*` SSOT)**:
   - Maintains spatial buckets indexed by **H3 Res 6 / Res 7** parent cells (`cellToParent`, `cellToBoundary`, `cellToLatLng`, pinned to the identical H3 v4 version used by `packages/ride-recording-core`).
   - On camera move or new GPS fix, runs on a **dedicated worker thread** culling strictly to the padded camera frustum, applies zoom-dependent LOD (Res 4–6 glow clusters at `z0–z9`; H3 Res 10 + simplified corridor capsules `~40–60 m` radius at `z10+`), and writes double-buffered, generation-tagged `float32` vertex/capsule buffers (`tv_fog_geometry_t`) only when dirty (discarding stale frames on camera changes).
2. **Half-Resolution R8 Offscreen Cutout Texture + Single Fullscreen GPU Pass (`packages/map-fog-engine` Metal / isolated `libtraverse_mapfog_gl.so`)**:
   - **Pass 1 (Dirty-Flag Only)**: Render CPU-culled corridor capsules and explored cell footprints in world space using `context.projectionMatrix` into an offscreen **half-resolution `R8` opacity texture** (0 = fully revealed, 255 = unexplored fog, soft radial falloff along corridor edges). Skip Pass 1 completely when camera and explored set are unchanged. Atlas postcard exports use an isolated offscreen renderer fed a single `Privacy Zone`-masked snapshot from `domain-core` ([`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) §2.2).
   - **Pass 2 (Single `MLNCustomStyleLayer` / Android `CustomLayerHost` GLES)**: Placed **above roads and 3D `fill-extrusion` buildings**, compositing atmospheric `Fog of War` at **`alpha 0.70–0.85`** (colors/alpha sourced from `packages/design-system` Map/Fog token bridge) modulated by the R8 opacity texture. Underlying road layers in `style.json` receive boosted luminance/contrast under unexplored zones so the street silhouette remains legibly hinted through the semi-transparent fog without depth-clipping artifacts through 3D buildings.
3. **Future-Proof `v1.1` Terrain Interface**:
   - `FogVisibilityProducer` exposes its R8 opacity buffer in tile/world-space coordinates so `v1.1` can feed the exact same output into a **dynamic draped raster/image source** when 3D DEM terrain is enabled — without forking MapLibre Native.
4. **Adaptive FPS & Battery Policy (`T-5`)**:
   - **Static `Fog of War` during active `Ride` recording**: continuous GPU shader animation is **disabled** during recording (animated shimmer runs only during interactive browsing gestures) so the map does not force constant redraws.
   - **Render Budgets (`RenderBudgetMode`)**: `60 fps` during touch/pan/zoom gestures → `15–20 fps` on straight HUD segments → **`0 fps`** when screen is off or app is backgrounded.

### 2.3 Tile-Grid Aligned `Region Pack` Format & Atomic Versioned Directory Swap (`E-1`, `T-8`)

We explicitly **reject** slicing `Region Pack`s by arbitrary administrative polygons with ad-hoc 20 km overlap buffers: overlapping polygons duplicate `hex_index` denominators (corrupting 25/50/75/90% progress), produce double PMTiles labels along seams, and fail to stitch independently built `tiles.tar` archives inside a single `Valhalla` Actor.

1. **Canonical Valhalla Tile-Grid Alignment & Multi-Pack Assembly (`E-1` — Pre-Code Gate 2 [#35](https://github.com/iiiivaska/TraVerse/issues/35) Closed / PASS)**:
   - Every `Region Pack` owns a strictly disjoint set of canonical **Level 2 (`0.25°`) Valhalla tile IDs** (`owned_l2_tile_ids[]`) plus its covering read-only **Level 0 (`4°`) / Level 1 (`1°`) ancestor tiles** (`ancestor_l0_l1_tile_ids[]`, required to prevent `+34.5%–51.3%` arterial detours while leaking `0` location snaps into uninstalled neighbors because `loki::Search` bins strictly on Level 2).
   - **Locked Multi-Pack Contract (`packages/offline-routing-core` & `pipelines/region-pack-builder/`, verified 9/9 PASS in [`valhalla-multipack-border-gate.md`](../research/tech/valhalla-multipack-border-gate.md))**:
     1. **Unified Build Epoch (`graph_epoch_id`)**: Every stitchable pack MUST be sliced from a single unified continental/global `valhalla_build_tiles` run tagged with an immutable `graph_epoch_id` (plus `ancestor_sha256` byte-equality on shared L0/L1 tiles). Independent regional builds — even with `4.1 km` OSM PBF overlap — caused silent `7.83–19.42 km` route teleportation on `6/6` cross-border routes due to divergent cross-tile `DirectedEdge::endnode()` indices. `packages/offline-routing-core` refuses cross-epoch stitching (`TV_ROUTE_ERR_EPOCH_MISMATCH`).
     2. **Index-Less Per-Pack `pack.tar` + Single Synthesized Unified `index.bin`**: Individual R2 `routing.tar.zst` archives MUST ship as **index-less POSIX `ustar`** (stripping `index.bin`, because `valhalla`/`midgard::tar` short-circuits on the first `index.bin` and silently drops all subsequent packs). On device, `tv_route_multipack_assemble` streams installed packs (using incremental copy-from-active for `1.0×` steady-state disk), deduplicates shared L0/L1 tiles by `GraphId` with SHA-256 verification, prepends **one unified `index.bin`** (`<QII`, 16 B/tile) at byte `0`, and enforces 512-byte alignment + 1024 B zero EOF trailer.
     3. **Versioned `active_tiles_<sha256[:12]>.tar` + Active `Ride` FD Pinning (`0 SIGBUS`)**: Never overwrite or truncate an active `.tar` in place (empirically triggers `SIGBUS`). Write `active_tiles_<sha256[:12]>.tar.tmp` → `fsync()` → atomic `rename()` → atomic `active_version` pointer swap, while pinning any active `Ride`'s `Valhalla` `Actor` (`mmap` FD) on the previous version until completion (`10/10` v1 + `10/10` v2 interleaved routes, `0` `SIGBUS`, `p95 4.75–20.70 ms`, `0.000 km` delta vs monolith).
2. **Versioned Pack Contents (`manifest.json`, hosted on Cloudflare R2 with `$0` egress)**:
   - `manifest.json`: `pack_id`, `pack_version`, `graph_epoch_id`, `osm_timestamp`, `valhalla_graph_schema_version`, `h3_library_version`, `hex_denominator_version`, `owned_l2_tile_ids[]`, `ancestor_l0_l1_tile_ids[]`, `ancestor_sha256{}`, per-file compressed & **uncompressed byte sizes**, and **SHA-256** digests.
   - `basemap.pmtiles`: regional vector tiles (`z7–z14/15`, ODbL OSM via Protomaps).
   - `routing.tar.zst` → streamed on device by `packages/offline-routing-core` into versioned, unified-index **`active_tiles_<sha256[:12]>.tar`** for `mmap` (`mjolnir.tile_extract`, charging `AVERAGE_MM_TILE_SIZE = 1024 B` per cached tile vs `~2 MiB` loose files; bicycle-only pruning saves `58.5%` in dense metros, `~20–40 MiB` compressed). Built with TraVerse's custom **`graph.lua`** (stripping `bike_access` on unprotected `highway=trunk` lacking `cycleway=*`/`bicycle=yes|designated` and penalizing `maxspeed >= 60 km/h` multi-lane primaries, retiring `T-3`/`E-3`) and runtime `steps_factor: 50.0` + `search_cutoff: 500`.
   - `hex_index.bin.zst`: rideable H3 Res 10 `Hex` index + park/district polygon denominators (pinned to `hex_denominator_version` so progress bars never jump unpredictably on pack updates) + compact **SRTM/DEM elevation lookup grid** (used by `ADR-003` anti-cheat gradient checks so fast descents are never falsely quarantined by noisy GPS altitude).
   - `relief.pmtiles` *(compact optional/bundled hillshade + contour layer for `D-46 A` toggleable relief mode)*.
3. **Atomic Versioned Directory Swap & Disk-Space Safety (`ENOSPC`)**:
   - Packs live under `Application Support/TraVerseRegionPacks/<pack_id>/` (excluded from iCloud Backup and Android Auto Backup — **never** in iOS `Caches/`, where the OS evicts files under storage pressure).
   - **Install / Update Protocol**:
     1. Preflight check: verify `graph_epoch_id` equality across installed packs (plus `ancestor_sha256` on shared L0/L1 tiles) and free disk space ≥ `(compressed_download + staging_active_tar + 150 MiB GPS_WAL_SAFETY_RESERVE)`. On `ENOSPC`, abort pack install cleanly; **GPS WAL recording always has strict disk priority**.
     2. Download resumable HTTP Range chunks into `<pack_id>/<ver>.tmp/`, verify every file's SHA-256 and `valhalla_graph_schema_version` compatibility, then run `packages/offline-routing-core`'s `tv_route_multipack_assemble` (incremental copy-from-active + stream-decompress of the new `routing.tar.zst` → `active_tiles_<sha256[:12]>.tar.tmp` with one unified `index.bin`, keeping `1.0×` steady-state flash footprint after deleting `routing.tar.zst`).
     3. `fsync()` and atomically `rename(<ver>.tmp → <ver>)` + `rename(active_tiles_<sha256[:12]>.tar.tmp → active_tiles_<sha256[:12]>.tar)`, then atomically swap the `active_version` pointer file (`fsync` temp + `rename` + `fsync` parent dir).
     4. **Active `Ride` Pinning (`0 SIGBUS`)**: if a `Ride` or active navigation holds an open `mmap` FD on `active_tiles_<old>.tar`, keep the pinned `Actor` alive until the `Ride` finishes or reloads, and only then garbage-collect `active_tiles_<old>.tar`.
     5. Planned `Route`s are persisted as **encoded polylines**, never Valhalla graph edge IDs, so pack updates never invalidate saved routes.

---

## 3. Data Flow & Pipeline Architecture

```mermaid
flowchart LR
    subgraph R2["Offline Build & Cloudflare R2 ($0 Egress)"]
        OSM["OSM Planet (.osm.pbf) + SRTM/DEM"] --> BUILD["Region Pack Builder (Unified graph_epoch_id + Custom graph.lua)"]
        BUILD --> ART["Versioned Pack: manifest.json + basemap.pmtiles + index-less routing.tar.zst + hex_index.bin.zst + relief.pmtiles"]
    end

    subgraph DEV["On-Device Atomic Storage (Backup-Excluded)"]
        STAGE["<pack_id>/<ver>.tmp/ (SHA-256 + Epoch + 150 MiB WAL Reserve)"] -->|Atomic rename + active_version swap| LIVE["active_tiles_<sha256[:12]>.tar (Unified index.bin) + PMTiles + hex_index"]
    end

    subgraph RTE["packages/offline-routing-core (C++20 / C11 tv_route_*)"]
        VAL["Valhalla Actor (16 MB stack pthread, search_cutoff=500, FD-pinned)"]
    end

    subgraph GPU["packages/map-fog-engine (B1-split: fog-prep C++20 + Metal / GLES)"]
        CULL["fog-prep Worker Thread (H3 Res 6/7 Culling + Double-Buffered tv_fog_geometry_t)"]
        R8["Half-Res R8 Opacity Buffer (Dirty-Flag World-Space MVP)"]
        PASS["Single GPU Fog Layer over Roads & 3D Buildings (alpha 0.70-0.85)"]
    end

    ART -->|Resumable Range Download| STAGE
    LIVE -->|mmap FDs pinned during active Ride| VAL
    LIVE -->|PMTiles + Local style/glyphs/sprites| PASS
    CULL -->|tv_fog_geometry_t POD handle| R8
    R8 --> PASS
```

---

## 4. Mandatory Physical-Device Benchmark & Verification Gates

Before closing Walking Skeleton / Map milestone, run one **reproducible benchmark harness** on both a real **mid-tier iPhone** and a **budget Android phone** (`4 GB RAM`, `arm64-v8a`):

| Benchmark / Gate | Reproducible Workload | Acceptance Threshold |
| --- | --- | --- |
| **GPU `Fog of War` Stress (`T-4`)** | `40,000` unlocked H3 Res 10 `Hex`es + `500,000` `Track` points, `pitch 60°`, 3D buildings enabled, continuous pan/zoom + active 1Hz GPS recording + 3-`Quest` recalc | **p95 frame time `≤ 16.7 ms`** (`60 fps` interactive), `0` ANR/watchdog hangs |
| **Memory & OOM Ceiling (`T-2`)** | Full app loaded (MapLibre + `mmap` `tiles.tar` + `40K` `Hex` index + KMP runtime) during 3-`Quest` generation | Peak app RSS within OS ceiling (no Jetsam on iOS / no `lmkd` kill on 4 GB Android) |
| **Battery Drain (`T-5`)** | 60-minute real outdoor cycling test: (A) HUD on handlebars (`15–20 fps` cruise, static fog), (B) screen off in pocket (`0 fps`, Valhalla unloaded) | **≤ 20–25%/hr** (HUD) and **≤ 12–15%/hr** (pocket) |
| **Android GPU `CustomLayer` Gate** | *(Pre-Code Gate [#34](https://github.com/iiiivaska/TraVerse/issues/34) **Closed: `LOCK GLES`** → `android-sdk-opengl:13.8.0`)* Compile & render half-res `GL_R8` cutout + fullscreen `Fog of War` shader on 3 physical Android GPUs (Adreno, Mali, PowerVR/Xclipse) | Zero GL crashes/artifacts at `pitch 60°` + 3D buildings + toggleable hillshade; `p95 ≤ 16.7 ms` (`T-4`) |
| **Multi-Pack Border Routing (`E-1`)** | *(Pre-Code Gate 2 [#35](https://github.com/iiiivaska/TraVerse/issues/35) **Closed / PASS**: [`valhalla-multipack-border-gate.md`](../research/tech/valhalla-multipack-border-gate.md) — 9/9 green: `graph_epoch_id`, index-less `pack.tar` + unified `index.bin`, versioned `active_tiles_<sha256[:12]>.tar` FD pinning `0 SIGBUS`, 27/27 routes `0.000 km` delta, `p95 4.75–20.70 ms`)* Re-verify on physical iOS/Android inside `packages/offline-routing-core` | `0` crashes, `0` silent snaps, `0` `SIGBUS`, valid cross-border route `< 500 ms` |
| **Cold Airplane Start & Interrupted Update (`T-6`)** | Kill process at every staging step (download / decompress / pointer swap), test `ENOSPC`, boot fresh install in airplane mode | World map renders with zero network; interrupted update leaves prior `active_version` intact; GPS WAL never fails |

---

## 5. Licensing & Open-Data Compliance

1. **OSM / ODbL (`basemap.pmtiles`, `routing.tar.zst`, `hex_index.bin.zst`)**:
   - Display mandatory `© OpenStreetMap contributors` attribution in-app and on shared Atlas postcards.
   - Because publicly distributed `routing.tar.zst` and `hex_index.bin.zst` constitute ODbL Derivative Databases, TraVerse publishes the exact reproducible build scripts (`pipelines/region-pack-builder/`, including custom `graph.lua` and H3 rideable-filter logic) or offers the derived pack artifacts under ODbL 1.0 share-alike terms.
2. **Bundled Fonts & Icons**: Verify permissive licenses (SIL OFL / Apache-2.0 / MIT / CC0) for all bundled `glyphs` and `sprites` before commercial release.
3. **Cloudflare R2 Cost Accounting**: The `$15–$26/mo` R2 serving estimate covers static pack downloads (`$0` egress); monthly ephemeral build compute (`~$1.75–$5/mo` on Hetzner `AX42`), multi-version retention storage, and Class B Range request volume are tracked explicitly in R2 billing alerts. Satellite imagery is **out of scope for `v1.0`** (requires separate commercial licensing).

---

## 6. Consequences

- **Positive**: Retires `T-4` (single-pass GPU fog without 3D building z-fighting), `T-5` (static fog during recording + adaptive FPS), `E-1` (tile-grid packs without duplicate denominators), and `T-6` (true airplane-mode cold start + atomic directory swap). Keeps `v1.0` unit economics at `~$16–$26/mo` on R2.
- **Trade-offs Accepted**: True 3D DEM terrain mesh and 3D Globe wait for `v1.1` (`D-46 A`); Android `v1.0` ships single-backend OpenGL ES (`android-sdk-opengl:13.8.0`, Pre-Code Gate 1 [#34](https://github.com/iiiivaska/TraVerse/issues/34) **Closed: `LOCK GLES`**) instead of Vulkan; Pre-Code Gate 2 ([#35](https://github.com/iiiivaska/TraVerse/issues/35)) is **Closed / PASS** locking unified-epoch `graph_epoch_id` builds (retaining 2 concurrent epochs on R2 for 30-day seamless neighbor stitching at `$2.81–$3.70/mo` incremental cost), index-less per-pack `pack.tar` + on-device unified `index.bin`, and versioned `active_tiles_<sha256[:12]>.tar` FD pinning inside `packages/offline-routing-core` (see [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md)).
