# ADR-001: Mobile Stack, C++20 Geospatial Core & Enterprise Modular Workspace

- **Status**: Accepted
- **Date**: `2026-12-06`
- **Driving Issue**: [#28](https://github.com/iiiivaska/TraVerse/issues/28) (unblocked by [#25](https://github.com/iiiivaska/TraVerse/issues/25))
- **Founder Decisions**: `D-43 A` (GO 100% On-Device C++ `Valhalla` + 6 guardrails), `D-45 A` (KMP + Native UI + Pure C++20/C11 ABI)
- **Specs & Inputs**: [`00-product-spec.md`](../product/00-product-spec.md) (§7.3), [`04-constraints-and-risks.md`](../product/04-constraints-and-risks.md) (§7.1–§7.2), [`valhalla-on-device-spike.md`](../research/tech/valhalla-on-device-spike.md), [`CONTEXT.md`](../../CONTEXT.md)
- **Verified `context7` Libraries (`2026-12-06`)**: `/jetbrains/kotlin-multiplatform-dev-docs`, `/websites/skie_touchlab_co`, `/websites/developer_apple_swiftui`, `/websites/developer_android_develop_ui_compose` (see [`docs/agents/toolbox.md`](../agents/toolbox.md))

---

## 1. Context

TraVerse `v1.0` launches simultaneously on **iOS (`16.4+`)** and **Android (`API 28+`)** as an offline-first, zero-backend cycling exploration atlas with four technically demanding requirements:
1. **100% On-Device C++ `Valhalla` routing** (`D-43 A`, verified in `#25`: `6.61 MiB` stripped iOS dynamic `XCFramework` with `0` leaked symbols, `7.24 MiB` stripped Android `.so`, `mmap` `tiles.tar`, dedicated 16 MB stack worker thread, `search_cutoff: 500`, minimum deployment target `iOS 16.4+`).
2. **Custom 60fps GPU `Fog of War` shader inside `MapLibre Native`** (`T-4`) with tilted 2.5D camera (`pitch 60°`) and 3D buildings (`fill-extrusion`) on Metal (iOS) and Vulkan/GLES (Android).
3. **Uncompromising 1Hz background GPS recording (`T-1`)** (`CoreLocation` + `CLBackgroundActivitySession` on iOS; Foreground Service `location` on Android) and **Apple HealthKit** isolation (`Apple 5.1.3`).
4. **Enterprise Modularity & Autonomous Reusable SDKs (`PRD §7.3`)**: strict Single Source of Truth (zero duplicated geospatial, recording, anti-cheat, parsing, or business logic), acyclic module dependency graph enforced in CI, and two standalone internal SDK packages — **`geo-routing-core`** and **`map-fog-engine`** — with zero coupling to TraVerse domain entities or UI.

---

## 2. Decision

We adopt a **3-tier shared-core + thin-native-UI** architecture (`D-45 A`):

1. **Shared Business Logic, Presentation & Storage in Kotlin Multiplatform (KMP)**:
   - **`domain-core`** (`commonMain`): pure domain models (`CONTEXT.md`), `Quest` H3 Frontier orchestration, `Achievement` evaluation, `Privacy Zone` policy, `Region Pack` catalog logic, and `Entitlements` rules.
   - **`presentation-core`** (`commonMain`): shared ViewModels (`androidx.lifecycle:lifecycle-viewmodel`, exported via `api` in iOS frameworks) exposing typed `StateFlow<UiState>` consumed natively on Android via `collectAsStateWithLifecycle()` and on iOS via **Touchlab SKIE** (`FlowInterop.Enabled(true)` converting `StateFlow<T>` into typed Swift `AsyncSequence` with structured `.task` cancellation; migration path to Kotlin Swift Export as it matures).
   - **`storage`** (`commonMain` + `iosMain`/`androidMain` drivers): SQLDelight 2.x local persistence (`main.sqlite` + isolated `hk.sqlite`), `ride_hex_set` blobs, and manual `.zip` Atlas Backup (`ADR-003`).
2. **Thin Native Platform UI**:
   - **iOS (`apps/ios`, SwiftUI, iOS `16.4+`)**: thin declarative views bound to `presentation-core`. Uses native **iOS 26 `.glassEffect(_:in:)` & `GlassEffectContainer`** gated behind `@available(iOS 26.0, *)`, with a first-class **`.ultraThinMaterial` / `.regularMaterial`** fallback on iOS `16.4–25` (both states explicitly specified in Figma).
   - **Android (`apps/android`, Jetpack Compose + Material 3, `minSdk 28` / Android 9+)**: thin declarative composables collecting `StateFlow` via `collectAsStateWithLifecycle()`.
3. **Pure `C++20` with Versioned `C11 ABI` for Autonomous `geo-routing-core` (NO Rust)**:
   - Single native library (`TraVerseGeoCore.xcframework` dynamic framework on iOS; `libtraverse_geo_core.so` on Android) encapsulating `Valhalla`, `Uber H3` (v4 C API), the 1Hz fsync'd WAL recording durability core, segment anti-cheat state machine, clean-room FIT/GPX/TCX/ZIP parser (`D-47 A`), and CPU `Fog of War` geometry/culling preparation.
   - Zero Rust introduced: avoids a second native toolchain, dual stdlib/allocators inside one dynamic library, and complex symbol-hiding/cross-compilation CI maintenance; memory safety on untrusted inputs is enforced via mandatory `libFuzzer + ASan/UBSan` CI gates (`ADR-003`).
4. **Autonomous Native GPU `map-fog-engine`**:
   - Thin Swift/Metal (`MLNCustomStyleLayer`) and Kotlin/Vulkan-GLES (`MapLibre Native`) rendering SDK consuming pre-culled geometry buffers from `geo-routing-core` (or any host app), with zero dependency on TraVerse domain or UI types.

---

## 3. Considered Options & Trade-Off Matrix

### 3.1 Mobile UI & Shared Logic Stack

| Criterion | **KMP (`domain`+`presentation`+`storage`) + Native SwiftUI/Compose *(Chosen)*** | Flutter (`dart:ffi` + Impeller) | Pure Native (Swift + Kotlin) | React Native (JSI / Nitro) |
| --- | --- | --- | --- | --- |
| **Custom GPU `Fog of War` inside `MapLibre Native` (`T-4`)** | **First-class**: direct `MLNCustomStyleLayer` (Metal) & Android custom layer; zero `PlatformView` texture-copy penalty | **High Risk**: `maplibre_gl` lacks native custom shader hooks; requires forking plugin + bridging Metal/Vulkan through `PlatformView` | **First-class** | **Medium-High Friction**: native view wrappers + JSI bridge boilerplate |
| **iOS 26 Liquid Glass + Native Outdoor Feel (`E-2`)** | **True native**: `.glassEffect()` on iOS 26 + `Material` on 16.4–25; native Compose M3 on Android | Impeller approximation only (not real system Liquid Glass) | **True native** | Native wrappers lag new OS APIs |
| **C11 ABI `geo-routing-core` Interop** | **Direct**: Kotlin/Native `cinterop` (iOS) + bounds-checked JNI (Android); zero JSON/JS bridge | Very good (`dart:ffi`), but still requires native Swift/Kotlin glue for HealthKit, `CoreLocation`, Android FGS | **Direct** | Extra C++ JSI/Nitro + Hermes GC boundary |
| **Single Source of Truth (SSOT) & UI Duplication** | **High SSOT**: Domain, ViewModels, state machines, storage, billing, and geo core written **once**; only thin declarative views are platform-specific | Single UI codebase, but native bridges split across Dart + Swift + Kotlin + C++ | **Poor SSOT**: duplicates all ViewModels, `Quest` state machines, paywall rules, and DB logic twice (`~1.7×` effort) | 3-language tax (TypeScript + C++ + Swift/Kotlin) |
| **Background GPS (`T-1`) & HealthKit (`Apple 5.1.3`)** | **100% Native** OS lifecycle, no background VM isolate needed | Native services required anyway outside Dart isolate | **100% Native** | Native services required anyway |

### 3.2 Native Core Language (`C++20` vs. `Rust`)

| Criterion | **Pure `C++20` + Versioned `C11 ABI` *(Chosen)*** | Hybrid `C++20` (`Valhalla`/`H3`) + `Rust` (FIT/WAL) |
| --- | --- | --- |
| **Toolchain & CI Simplicity** | Single CMake/Clang/NDK pipeline; `0` leaked symbols via `-exported_symbols_list` (iOS) and `--version-script` (Android) | Dual CMake + Cargo cross-compilation, two standard libraries & allocators, complex symbol stripping |
| **Valhalla & H3 Integration** | Direct in-process C++20 / C99 calls without cross-FFI marshalling | Requires C-FFI wrapper between Rust and C++ Valhalla |
| **FIT Parser Licensing (`D-47 A`)** | Clean-room C++20 parser (zero Garmin FIT SDK, zero `Profile.xlsx` tables) | `fitparse-rs` embeds tables generated from Garmin `Profile.xlsx` — does not eliminate Garmin licensing ambiguity |
| **Memory Safety on Untrusted Files** | Enforced via `std::span` bounds checks + mandatory `libFuzzer + ASan/UBSan` + strict decompression caps in CI (`ADR-003`) | Compile-time borrow checker, but still requires fuzzing for logic bombs/OOM/panics |

---

## 4. Modular Enterprise Workspace & Acyclic Dependency Graph (DAG)

### 4.1 Monorepo Layout

```text
TraVerse/
├── packages/
│   ├── geo-routing-core/          # Layer 0 — Autonomous C++20 / C11 ABI SDK (0 domain/UI deps)
│   │   ├── include/tv_geo_core.h  # Versioned Public C11 ABI (TV_GEO_CORE_ABI_VERSION = 1)
│   │   ├── src/routing/           # Valhalla Actor wrapper (16 MB stack pthread, mmap tiles.tar)
│   │   ├── src/h3/                # Uber H3 v4 indexing, gridPathCells, Res 6/7/10 rollups
│   │   ├── src/recording/         # 1Hz fsync'd binary WAL durability core + segment anti-cheat
│   │   ├── src/parsers/           # Clean-room C++20 FIT / GPX / TCX / streaming ZIP parsers
│   │   ├── src/fog_prep/          # CPU viewport culling (Res 6/7), corridor capsules, LOD
│   │   └── smoke-app/             # Standalone CI smoke test (builds with 0 TraVerse deps)
│   ├── map-fog-engine/            # Layer 0 — Autonomous Native GPU Map & Fog SDK (0 domain/UI deps)
│   │   ├── ios/                   # SwiftPM package: MapLibre Metal + MLNCustomStyleLayer
│   │   ├── android/               # Gradle library: MapLibre Vulkan/GLES + CustomLayerHost
│   │   └── smoke-app/             # Standalone iOS & Android smoke apps (0 TraVerse deps)
│   ├── domain-core/               # Layer 1 — Pure KMP commonMain (CONTEXT.md models & port interfaces)
│   ├── storage/                   # Layer 2 — KMP SQLDelight (main.sqlite + hk.sqlite + .zip backup)
│   ├── platform-adapters/         # Layer 2 — KMP expect/actual bridges (cinterop/JNI, GPS, HK, RevenueCat, Redactor)
│   └── presentation-core/         # Layer 3 — KMP shared ViewModels + StateFlow (SKIE / Swift Export)
├── apps/
│   ├── ios/                       # Layer 4 — Thin SwiftUI app (iOS 16.4+, Liquid Glass iOS 26+) & Composition Root
│   └── android/                   # Layer 4 — Thin Jetpack Compose app (API 28+, Material 3) & Composition Root
└── pipelines/
    └── region-pack-builder/       # Offline R2 build scripts (PMTiles + Valhalla graph.lua + hex_index)
```

### 4.2 Strictly Acyclic Dependency Graph (Zero Cycles)

Every compile-time dependency arrow points strictly **downward** from a higher layer to a lower layer. `domain-core` defines port interfaces (Dependency Inversion) and depends on **zero** concrete adapters, storage drivers, billing SDKs, or UI frameworks.

```mermaid
flowchart TD
    subgraph L4["Layer 4: Thin Native UI & Composition Root"]
        IOS["apps/ios (SwiftUI, iOS 16.4+)"]
        AND["apps/android (Jetpack Compose, API 28+)"]
    end

    subgraph L3["Layer 3: Shared Presentation (KMP)"]
        PRES["packages/presentation-core (ViewModels + StateFlow + SKIE)"]
    end

    subgraph L2["Layer 2: Concrete Adapters & Persistence (KMP + Platform)"]
        STOR["packages/storage (SQLDelight: main.sqlite + hk.sqlite + .zip Backup)"]
        ADAP["packages/platform-adapters (cinterop/JNI, GPS, HealthKit, RevenueCat, Redactor)"]
    end

    subgraph L1["Layer 1: Pure Domain Core (KMP commonMain)"]
        DOM["packages/domain-core (CONTEXT.md Models, Quest/Achievement/Privacy/Entitlements Policies, Port Interfaces)"]
    end

    subgraph L0["Layer 0: Autonomous Reusable Internal SDKs (Zero TraVerse Coupling)"]
        GEO["packages/geo-routing-core (C++20 / Versioned C11 ABI)"]
        MAP["packages/map-fog-engine (Swift Metal + Kotlin Vulkan/GLES)"]
    end

    IOS --> PRES
    IOS --> STOR
    IOS --> ADAP
    IOS --> MAP
    AND --> PRES
    AND --> STOR
    AND --> ADAP
    AND --> MAP

    PRES --> DOM
    STOR --> DOM
    STOR --> GEO
    ADAP --> DOM
    ADAP --> GEO
    ADAP --> MAP
```

> **Acyclicity Invariant**: Layer ordering is strictly `L4 → {L3, L2, L0}`, `L3 → L1`, `L2 → {L1, L0}`, `L1 → ∅`, `L0 → ∅`. Neither `L1` (`domain-core`) nor `L0` (`geo-routing-core`, `map-fog-engine`) ever imports `L2`, `L3`, or `L4`.

---

## 5. Single Source of Truth (SSOT) Ownership Table

No capability may be implemented twice across C++, Kotlin, and Swift:

| Responsibility | Canonical Owner Module | How Other Layers Consume It |
| --- | --- | --- |
| Offline cycling routing (`Valhalla` `mmap` `tiles.tar`, 16 MB stack thread, `locate`/`route`/`trace_attributes`) | `packages/geo-routing-core` (C++20) | `platform-adapters` (`cinterop` / JNI) implementing `RoutingEnginePort` |
| H3 Res 10/7/6 indexing, `gridPathCells`, `gridDisk`, delta-varint + zstd cell-set codec | `packages/geo-routing-core` (C++20 + H3 v4 C) | `platform-adapters` & `storage` via KMP `expect/actual` (zero Kotlin/Swift H3 libraries!) |
| 1Hz fsync'd binary WAL GPS journal & crash-recovery parser | `packages/geo-routing-core` (C++20) | OS location delegates (`CoreLocation` / Android FGS) push raw fixes directly into C-ABI |
| Segment motorized-tail & GPS-teleport anti-cheat state machine (with DEM slope lookup) | `packages/geo-routing-core` (C++20) | Invoked identically during live recording and `Activity Import`; returns clean segment flags to `domain-core` |
| Clean-room FIT / GPX / TCX & streaming Bulk ZIP parser + decompression/bomb guards | `packages/geo-routing-core` (C++20) | `platform-adapters` streams `ParcelFileDescriptor` FD (Android) / POSIX FD (iOS) into C-ABI |
| CPU `Fog of War` viewport culling (H3 Res 6/7 buckets, corridor capsules, LOD) | `packages/geo-routing-core` (C++20) | Outputs flat C-struct vertex/capsule buffers directly to `map-fog-engine` |
| GPU map tiles (`MapLibre Native` + `PMTiles`) & single-pass `Fog of War` shader | `packages/map-fog-engine` (Swift/Metal, Kotlin/Vulkan-GLES) | Hosted directly by `apps/ios` and `apps/android`; driven by generic viewport/overlay DTOs |
| `Quest` H3 Frontier synthesis, `Achievement` rules, `Privacy Zone` policy, `Region Pack` catalog, `Entitlements` & Free quotas | `packages/domain-core` (KMP `commonMain`) | Called by `presentation-core` ViewModels; zero platform conditionals |
| Screen ViewModels, recording/quest/paywall UI state machines | `packages/presentation-core` (KMP `commonMain`) | Observed as `StateFlow` in Compose & typed `AsyncSequence` (SKIE) in SwiftUI |
| Dual SQLite persistence (`main.sqlite` / `hk.sqlite`), migrations, `.zip` Atlas Backup | `packages/storage` (KMP SQLDelight) | Implements `StoragePort` defined in `domain-core` |
| Telemetry & crash-log PII/GPS/HealthKit scrubbing | `packages/platform-adapters` (`Redactor`, implementing `RedactorPort`) | Single funnel for all logging, crash reporting, and analytics sinks |

---

## 6. Autonomous Reusable SDK Public Contracts

Both Layer 0 packages follow `codebase-design` ("Deep Modules") and **MUST NEVER reference `Quest`, `Bike`, `Achievement`, `TraVersePro`, `Rider`, `Friend`, `Group Ride`, or UI framework widgets** in their public headers, Swift/Kotlin packages, or tests.

### 6.1 `packages/geo-routing-core` — Versioned Public C11 ABI (`tv_geo_core.h`)

- **Versioning**: `#define TV_GEO_CORE_ABI_VERSION 1u` verified at runtime via `tv_geo_abi_version()`.
- **Symbol Isolation**: `-fvisibility=hidden` + `-Wl,-dead_strip` + `-Wl,-exported_symbols_list` (iOS dynamic `XCFramework`) and `--version-script` + `-Wl,--exclude-libs,ALL` (Android `.so`). **0** exported Valhalla, Boost, Protobuf, Abseil, LZ4, Zstd, or H3 internal symbols.
- **Exception & Memory Safety**: Zero C++ exceptions cross the ABI. Every call returns `tv_status_t`. Caller-owned buffers are freed deterministically via `tv_geo_buffer_free()`. Android JNI wrapper follows `android-jni-security` rules (private `external` methods, bounds-checked `GetByteArrayRegion`, `ParcelFileDescriptor` integer `fd` handoff via `pread` — never raw `jstring` paths to `fopen`, `@Keep` R8 rules).
- **Public Surface (5 cohesive submodules behind 1 C11 header)**:
  1. **Router** (`tv_router_open`, `tv_router_close`, `tv_router_route`, `tv_router_locate`, `tv_router_trace_attributes`, `tv_router_trace_route`): serialized single Actor on a dedicated **16 MB stack `pthread`**, mandatory `search_cutoff: 500`, generic cycling costing struct (no `Bike` domain type).
  2. **Spatial Grid (H3 v4)** (`tv_h3_latlng_to_cell`, `tv_h3_grid_path_cells`, `tv_h3_cell_to_parent`, `tv_h3_grid_disk`, `tv_h3_cellset_encode`, `tv_h3_cellset_decode`): delta-varint + zstd cell-set codec with format & H3 version header bytes.
  3. **Durable WAL Recorder & Anomaly Classifier** (`tv_wal_open`, `tv_wal_append_fix`, `tv_wal_recover`, `tv_wal_finalize`, `tv_classify_segments`): 1Hz fsync'd binary append-only WAL + DEM-assisted segment speed/teleport filter.
  4. **Clean-Room Track Parser** (`tv_parse_fit_fd`, `tv_parse_gpx_fd`, `tv_parse_tcx_fd`, `tv_stream_zip_fd`): streaming callback/chunked API reading from OS file descriptors with strict byte/ratio/time budgets.
  5. **CPU Fog Geometry Prep** (`tv_fog_prepare_viewport`): accepts camera frustum + active H3 Res 6/7 buckets + corridor polylines; outputs flat packed float32 geometry buffers (`tv_fog_geometry_t`) ready for direct GPU upload.

### 6.2 `packages/map-fog-engine` — Autonomous Native Rendering SDK

- **Public Interface** (identical semantic contract in Swift `MapFogEngine` SwiftPM module and Kotlin `com.traverse.mapfog` Gradle library):
  - `MapEngineView` / `MapEngineController`: mounts `MapLibre Native` with offline `style.json`, local `glyphs`/`sprites`, bundled `z0–z6` overview, and versioned local `PMTiles` sources.
  - `updateFogGeometry(buffer: FogGeometryBuffer, dirtyRegion: BoundingBox?)`: uploads CPU-culled corridor capsules & H3 Res 10 boundaries into the GPU R8 visibility texture on dirty-flag only.
  - `setFogStyle(style: FogVisualConfig)`: opacity (`0.70–0.85`), edge softness, static vs. interactive shimmer flag.
  - `setRenderBudget(mode: RenderBudgetMode)`: `INTERACTIVE_60FPS` | `HUD_CRUISE_20FPS` | `BACKGROUND_0FPS`.
  - `setOverlays(polylines: List<StyledPolyline>, markers: List<GeoMarker>)`: generic map overlays (used by host apps for planned lines, live cursor, or pins — zero knowledge of `Quest` or `Bike`).
  - `setCamera(pose: CameraPose, animated: Boolean)`: supports tilted 2.5D (`pitch 0°–60°`), bearing, zoom, and 3D `fill-extrusion` layer toggle.

---

## 7. Mandatory CI Enforcement Gates

All four gates must run in GitHub Actions before merging any Stage 2 production PR:

1. **Static DAG & Forbidden-Import Gate**: Gradle module rules + SwiftPM target graph check + CI script asserting (a) zero cycles, (b) `domain-core` has zero platform/UI/SQLite/MapLibre/RevenueCat imports, and (c) `geo-routing-core` and `map-fog-engine` contain zero references to `domain-core` or TraVerse domain types.
2. **Standalone Reusable SDK Smoke-App Gate**: Separate CI jobs compile and run `packages/geo-routing-core/smoke-app` (iOS + Android + host C++ tests) and `packages/map-fog-engine/smoke-app` (minimal iOS + Android host apps) **without** checking out or linking `domain-core`, `presentation-core`, or `storage`.
3. **Android 16 KB Memory Page Alignment Gate**: Verify every `.so` inside the final release `.aab` (`libtraverse_geo_core.so`, MapLibre, SQLite/NDK libs) is `LOAD`-segment aligned to **16 KB (`0x4000`)** per [Google Play 16 KB page-size requirements](https://developer.android.com/guide/practices/page-sizes) using `readelf -l` / `zipalign -c -P 16`.
4. **App Binary Size & Symbol Hygiene Gate**:
   - Exported-symbol test (`nm -gU` on iOS `.framework`, `nm -D --defined-only` on Android `.so`) fails CI if any non-`tv_geo_*` / non-`Java_*` symbol leaks.
   - Store download size budget tracked per PR: target **`≤ 70–90 MB`** installed / **`≤ 55 MB`** compressed IPA/AAB (including KMP runtime `~5–10 MB`, MapLibre, Valhalla `6.6–7.2 MiB` stripped, and bundled `z0–z6` overview `15–25 MB`).

---

## 8. Consequences

- **Positive**: 100% native map/GPU/GPS/HealthKit/Liquid Glass fidelity; zero duplicated business, ViewModel, geospatial, or parser logic; two genuinely reusable autonomous SDKs (`geo-routing-core`, `map-fog-engine`); single C++20 native toolchain.
- **Trade-offs Accepted**: Thin UI screens, accessibility labels, and UI snapshot tests are implemented twice (SwiftUI + Jetpack Compose), mitigated by keeping all state, navigation logic, and ViewModels in KMP `presentation-core` and enforcing Figma `[READY FOR DEV]` token parity.
- **Minimum OS Floors**: **iOS `16.4+`** (required by Valhalla 3.9+ C++20 `std::to_chars`/`std::pmr`) and **Android `API 28+` (Android 9+)** (clean Vulkan/GLES, foreground service, and modern `ParcelFileDescriptor` baseline).
