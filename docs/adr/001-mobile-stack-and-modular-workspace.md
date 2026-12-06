# ADR-001: Mobile Stack, C++20 Geospatial Core & Enterprise Modular Workspace

- **Status**: Accepted *(Amended by [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) for 4-SDK Split-Push topology `D-51 A` / `D-53 A`)*
- **Date**: `2026-12-06` *(Synced `2026-12-07` via [#43](https://github.com/iiiivaska/TraVerse/issues/43))*
- **Driving Issue**: [#28](https://github.com/iiiivaska/TraVerse/issues/28) (unblocked by [#25](https://github.com/iiiivaska/TraVerse/issues/25); Layer-0 SDK split refined in [#43](https://github.com/iiiivaska/TraVerse/issues/43))
- **Founder Decisions**: `D-43 A` (GO 100% On-Device C++ `Valhalla` + 6 guardrails), `D-45 A` (KMP + Native UI + Pure C++20/C11 ABI), `D-51 A` & `D-53 A` (4 Private Open-Source-Ready Split-Push Layer-0 SDKs via [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md))
- **Specs & Inputs**: [`00-product-spec.md`](../product/00-product-spec.md) (§7.3), [`04-constraints-and-risks.md`](../product/04-constraints-and-risks.md) (§7.1–§7.2), [`valhalla-on-device-spike.md`](../research/tech/valhalla-on-device-spike.md), [`CONTEXT.md`](../../CONTEXT.md)
- **Verified `context7` Libraries (`2026-12-06`)**: `/jetbrains/kotlin-multiplatform-dev-docs`, `/websites/skie_touchlab_co`, `/websites/developer_apple_swiftui`, `/websites/developer_android_develop_ui_compose` (see [`docs/agents/toolbox.md`](../agents/toolbox.md))

---

## 1. Context

TraVerse `v1.0` launches simultaneously on **iOS (`16.4+`)** and **Android (`API 28+`)** as an offline-first, zero-backend cycling exploration atlas with four technically demanding requirements:
1. **100% On-Device C++ `Valhalla` routing** (`D-43 A`, verified in `#25`: `6.61 MiB` stripped iOS dynamic `XCFramework` with `0` leaked symbols, `7.24 MiB` stripped Android `.so`, `mmap` `tiles.tar`, dedicated 16 MB stack worker thread, `search_cutoff: 500`, minimum deployment target `iOS 16.4+`).
2. **Custom 60fps GPU `Fog of War` shader inside `MapLibre Native`** (`T-4`) with tilted 2.5D camera (`pitch 60°`) and 3D buildings (`fill-extrusion`) on Metal (iOS) and locked OpenGL ES (`android-sdk-opengl:13.8.0`, `#34`, [`ADR-002`](./002-map-fog-engine-and-region-pack-pipeline.md)) on Android.
3. **Uncompromising 1Hz background GPS recording (`T-1`)** (`CoreLocation` + `CLBackgroundActivitySession` on iOS; Foreground Service `location` on Android) and **Apple HealthKit** isolation (`Apple 5.1.3`).
4. **Enterprise Modularity & Autonomous Reusable SDKs (`PRD §7.3`, refined in [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md))**: strict Single Source of Truth (zero duplicated geospatial, recording, anti-cheat, parsing, design-token, or business logic), acyclic module dependency graph enforced in CI, and **four** standalone Layer-0 SDK packages — **`map-fog-engine`**, **`ride-recording-core`**, **`offline-routing-core`**, and **`design-system`** — published via Split-Push (`D-51 A`, `D-53 A`) with zero coupling to TraVerse domain entities.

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
3. **Pure `C++20` with Versioned `C11 ABI` Split Across Autonomous Native SDKs (NO Rust; refined in [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md))**:
   - The originally proposed monolithic `geo-routing-core` *(historical pre-ADR-005 name)* is split into two focused C++20/C11 SDKs — **`packages/ride-recording-core`** (`tv_rec_*`: 1Hz WAL, segment anti-cheat, clean-room FIT/GPX/TCX/ZIP parsers, Uber H3 v4 indexing/codec, geometric circle clipper — zero `Valhalla`) and **`packages/offline-routing-core`** (`tv_route_*`: `Valhalla` 3.9+ `Actor` + `#35` multi-pack tar assembler — zero H3/Fog) — while CPU `Fog of War` viewport culling (`fog-prep`, `tv_fog_*`) lives in **`packages/map-fog-engine`** (`B1-split`).
   - Inside `TraVerse`, all three C++20 `OBJECT` libraries link into **one unified app binary** (`TraVerseNativeCore.xcframework` on iOS; `libtraverse_native_core.so` on Android, zero duplicated `libc++`/`zstd`/`H3`, see [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) §3), while each SDK also builds standalone for external consumers.
   - Zero Rust introduced: avoids a second native toolchain, dual stdlib/allocators inside one dynamic library, and complex symbol-hiding/cross-compilation CI maintenance; memory safety on untrusted inputs is enforced via mandatory `libFuzzer + ASan/UBSan` CI gates (`ADR-003`).
4. **Autonomous Native GPU `map-fog-engine` (`B1-split`) & Cross-Platform `design-system`**:
   - **`packages/map-fog-engine`**: worker-thread C++20 `fog-prep` (`tv_fog_*`) paired with thin Swift/Metal (`MLNCustomStyleLayer`) and Android Kotlin + isolated `libtraverse_mapfog_gl.so` (`android-sdk-opengl:13.8.0` Prefab + NDK `GLESv3`, `#34`), with zero dependency on TraVerse domain types or `Valhalla`.
   - **`packages/design-system`**: Figma `01`-backed Token SSOT (`tokens/*.json`) + deterministic SwiftUI/Compose codegen + domain-neutral `Tv*` UI primitives + AST zero-hardcode CI gate ([`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) §5).

---

## 3. Considered Options & Trade-Off Matrix

### 3.1 Mobile UI & Shared Logic Stack

| Criterion | **KMP (`domain`+`presentation`+`storage`) + Native SwiftUI/Compose *(Chosen)*** | Flutter (`dart:ffi` + Impeller) | Pure Native (Swift + Kotlin) | React Native (JSI / Nitro) |
| --- | --- | --- | --- | --- |
| **Custom GPU `Fog of War` inside `MapLibre Native` (`T-4`)** | **First-class**: direct `MLNCustomStyleLayer` (Metal) & Android custom layer; zero `PlatformView` texture-copy penalty | **High Risk**: `maplibre_gl` lacks native custom shader hooks; requires forking plugin + bridging Metal/Vulkan through `PlatformView` | **First-class** | **Medium-High Friction**: native view wrappers + JSI bridge boilerplate |
| **iOS 26 Liquid Glass + Native Outdoor Feel (`E-2`)** | **True native**: `.glassEffect()` on iOS 26 + `Material` on 16.4–25; native Compose M3 on Android | Impeller approximation only (not real system Liquid Glass) | **True native** | Native wrappers lag new OS APIs |
| **C11 ABI Native Core Interop** (`ride-recording-core` / `offline-routing-core` / `fog-prep`) | **Direct**: Kotlin/Native `cinterop` (iOS) + bounds-checked JNI (Android) against unified `TraVerseNativeCore`; zero JSON/JS bridge | Very good (`dart:ffi`), but still requires native Swift/Kotlin glue for HealthKit, `CoreLocation`, Android FGS | **Direct** | Extra C++ JSI/Nitro + Hermes GC boundary |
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
├── cmake/
│   └── deps.lock.cmake              # Single pinned zstd / H3 / toolchain lock for unified app builds (ADR-005)
├── packages/
│   ├── map-fog-engine/              # Layer 0 — Autonomous Map + Fog SDK → iiiivaska/traverse-map-fog-engine
│   │   ├── fog-prep/                # C++20 / C11 ABI (tv_fog_core.h): worker-thread CPU viewport culling + LOD
│   │   ├── ios/                     # SwiftPM: MapLibre Metal + MLNCustomStyleLayer
│   │   ├── android/                 # Gradle: MapLibre android-sdk-opengl:13.8.0 + isolated libtraverse_mapfog_gl.so
│   │   └── examples/demo-app/       # Standalone 40K H3 FPS stress demo (synthetic data, 0 TraVerse deps)
│   ├── ride-recording-core/         # Layer 0 — Autonomous Lightweight Recording SDK → iiiivaska/traverse-ride-recording-core
│   │   ├── include/tv_rec_core.h    # Versioned C11 ABI (TV_REC_CORE_ABI_VERSION = 1, 0 Valhalla)
│   │   ├── src/recording/           # 1Hz fsync'd binary WAL (N-1 reader) + segment anti-cheat (DEM callback)
│   │   ├── src/parsers/             # Clean-room C++20 FIT / GPX / TCX / streaming ZIP + libFuzzer/ASan
│   │   ├── src/h3/                  # Sole owner of Uber H3 v4 indexing + ride_hex_set delta-varint+zstd codec
│   │   ├── src/geometry/            # Domain-neutral circle clipper (tv_rec_clip_circles, injected CSPRNG)
│   │   └── examples/demo-app/       # Standalone WAL recovery & parser demo (synthetic data, 0 TraVerse deps)
│   ├── offline-routing-core/        # Layer 0 — Autonomous Routing SDK → iiiivaska/traverse-offline-routing-core
│   │   ├── include/tv_route_core.h  # Versioned C11 ABI (TV_ROUTE_CORE_ABI_VERSION = 1, 0 H3/Fog)
│   │   ├── src/routing/             # Valhalla 3.9+ Actor (16 MB stack pthread, mmap tiles.tar, search_cutoff=500)
│   │   ├── src/multipack/           # #35 deterministic active_tiles_<sha256[:12]>.tar assembler + FD pinning
│   │   └── examples/demo-app/       # Standalone Pack A + Pack B cross-border off-route demo (0 TraVerse deps)
│   ├── design-system/               # Layer 0 — Autonomous Token SSOT & UI SDK → iiiivaska/traverse-design-system
│   │   ├── tokens/                  # Multi-file W3C DTCG JSON (147 Figma 01 vars) + figma-sync-manifest.json
│   │   ├── tools/generate_tokens.py # Deterministic SwiftUI + Compose + Map/Fog token generator (--check)
│   │   ├── ios/                     # SwiftPM: Generated DesignTokens.swift + TvTheme + neutral Tv* primitives
│   │   ├── android/                 # Gradle: Generated DesignTokens.kt (@Immutable) + neutral Tv* primitives
│   │   └── examples/catalog-app/    # Standalone theme switcher (AtlasLight/Dark/SunlightHUD) + RU/DE stress
│   ├── domain-core/                 # Layer 1 — Pure KMP commonMain (CONTEXT.md models, Privacy Zone policy & ports)
│   ├── storage/                     # Layer 2 — KMP SQLDelight (main.sqlite + hk.sqlite + .zip backup)
│   ├── platform-adapters/           # Layer 2 — KMP expect/actual bridges (cinterop/JNI, GPS, HK, RevenueCat, Redactor)
│   └── presentation-core/           # Layer 3 — KMP shared ViewModels + StateFlow (SKIE / Swift Export)
├── apps/
│   ├── native-core/                 # App-level unified CMake umbrella (TraVerseNativeCore.xcframework / libtraverse_native_core.so)
│   ├── ios/                         # Layer 4 — Thin SwiftUI app (iOS 16.4+, Liquid Glass iOS 26+) & Composition Root
│   └── android/                     # Layer 4 — Thin Jetpack Compose app (API 28+, Material 3) & Composition Root
└── pipelines/
    └── region-pack-builder/         # Offline R2 build scripts (PMTiles + unified Valhalla graph_epoch_id + hex_index)
```

### 4.2 Strictly Acyclic Dependency Graph (Zero Cycles)

Every compile-time dependency arrow points strictly **downward** from a higher layer to a lower layer. `domain-core` defines port interfaces (Dependency Inversion) and depends on **zero** concrete adapters, storage drivers, billing SDKs, or UI frameworks. All four Layer-0 SDKs are strictly independent siblings (`L0 → ∅`) with zero inter-SDK compile dependencies ([`ADR-005`](./005-split-push-sdk-repos-and-design-system.md)).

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

    subgraph L0["Layer 0: 4 Autonomous Split-Push SDKs (Zero TraVerse Coupling, Zero Inter-SDK Cycles)"]
        REC["packages/ride-recording-core (C++20/C11: WAL, Anti-Cheat, Parsers, H3 v4, Circle Clip)"]
        RTE["packages/offline-routing-core (C++20/C11: Valhalla + #35 Multi-Pack Assembler)"]
        MAP["packages/map-fog-engine (B1-split: fog-prep C++20 + Swift Metal + Android GLES)"]
        DS["packages/design-system (Token SSOT + Neutral SwiftUI/Compose Primitives)"]
    end

    IOS --> PRES
    IOS --> STOR
    IOS --> ADAP
    IOS --> MAP
    IOS --> DS
    AND --> PRES
    AND --> STOR
    AND --> ADAP
    AND --> MAP
    AND --> DS

    PRES --> DOM
    STOR --> DOM
    STOR --> REC
    ADAP --> DOM
    ADAP --> REC
    ADAP --> RTE
    ADAP --> MAP
```

> **Acyclicity Invariant**: Layer ordering is strictly `L4 → {L3, L2, L0}`, `L3 → L1`, `L2 → {L1, L0}`, `L1 → ∅`, `L0 → ∅`. Neither `L1` (`domain-core`) nor any `L0` SDK (`map-fog-engine`, `ride-recording-core`, `offline-routing-core`, `design-system`) ever imports `L2`, `L3`, `L4`, or a sibling `L0` SDK.

---

## 5. Single Source of Truth (SSOT) Ownership Table

No capability may be implemented twice across C++, Kotlin, and Swift:

| Responsibility | Canonical Owner Module | How Other Layers Consume It |
| --- | --- | --- |
| Offline cycling routing (`Valhalla` `mmap` `tiles.tar`, 16 MB stack thread, `locate`/`route`/`trace_attributes`) & `#35` multi-pack tar assembly | `packages/offline-routing-core` (C++20) | `platform-adapters` (`cinterop` / JNI via unified `TraVerseNativeCore`) implementing `RoutingEnginePort` |
| H3 Res 10/7/6 indexing, `gridPathCells`, `gridDisk`, delta-varint + zstd `ride_hex_set` codec (`N-1` format reader) | `packages/ride-recording-core` (C++20 + H3 v4 C) | `platform-adapters` & `storage` via KMP `expect/actual` (zero Kotlin/Swift H3 libraries!) |
| 1Hz fsync'd binary WAL GPS journal & `N-1` crash-recovery parser | `packages/ride-recording-core` (C++20) | OS location delegates (`CoreLocation` / Android FGS) push raw fixes directly into `tv_rec_*` C-ABI |
| Segment motorized-tail & GPS-teleport anti-cheat state machine (via generic `tv_rec_elevation_fn` DEM callback) & geometric circle clipper (`tv_rec_clip_circles`) | `packages/ride-recording-core` (C++20) | Invoked identically during live recording and `Activity Import`; `domain-core` supplies DEM callback and `Privacy Zone` policy |
| Clean-room FIT / GPX / TCX & streaming Bulk ZIP parser + decompression/bomb guards | `packages/ride-recording-core` (C++20) | `platform-adapters` streams `ParcelFileDescriptor` FD (Android) / POSIX FD (iOS) into `tv_rec_*` C-ABI |
| CPU `Fog of War` viewport culling (worker-thread H3 Res 6/7 buckets, corridor capsules, LOD, double-buffered `tv_fog_geometry_t`) | `packages/map-fog-engine` (`fog-prep`, C++20 `B1-split`) | Linked into `TraVerseNativeCore` in unified builds; passes flat C11 POD geometry handles to GPU renderer |
| GPU map tiles (`MapLibre Native` + `PMTiles`) & single-pass `Fog of War` shader | `packages/map-fog-engine` (Swift/Metal, Kotlin + isolated `libtraverse_mapfog_gl.so` GLES) | Hosted directly by `apps/ios` and `apps/android`; driven by generic viewport/overlay DTOs |
| Cross-platform design tokens (`147` Figma `01` vars, 3 themes + Map/Fog token bridge) & neutral `Tv*` UI primitives | `packages/design-system` (DTCG JSON + SwiftUI/Compose) | Consumed by `apps/ios` and `apps/android` thin domain adapters; zero hardcoded colors/fonts/spacing allowed |
| `Quest` H3 Frontier synthesis, `Achievement` rules, `Privacy Zone` policy, `Region Pack` catalog, `Entitlements` & Free quotas | `packages/domain-core` (KMP `commonMain`) | Called by `presentation-core` ViewModels; zero platform conditionals |
| Screen ViewModels, recording/quest/paywall UI state machines | `packages/presentation-core` (KMP `commonMain`) | Observed as `StateFlow` in Compose & typed `AsyncSequence` (SKIE) in SwiftUI |
| Dual SQLite persistence (`main.sqlite` / `hk.sqlite`), migrations, `.zip` Atlas Backup | `packages/storage` (KMP SQLDelight) | Implements `StoragePort` defined in `domain-core` |
| Telemetry & crash-log PII/GPS/HealthKit scrubbing | `packages/platform-adapters` (`Redactor`, implementing `RedactorPort`) | Single funnel for all logging, crash reporting, and analytics sinks |

---

## 6. Autonomous Reusable SDK Public Contracts *(Amended by [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md))*

All four Layer-0 packages follow `codebase-design` ("Deep Modules") and **MUST NEVER reference `Quest`, `Bike`, `Achievement`, `TraVersePro`, `Rider`, `Friend`, `Group Ride`, or TraVerse domain models** in their public headers, Swift/Kotlin packages, or tests.

### 6.1 Split Versioned C11 ABIs (`tv_rec_core.h`, `tv_route_core.h`, `tv_fog_core.h`)

Per [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) §2–§3, the historical single `tv_geo_core.h` header is split into three independent, prefixed C11 headers (`TV_REC_CORE_ABI_VERSION = 1u`, `TV_ROUTE_CORE_ABI_VERSION = 1u`, `TV_FOG_CORE_ABI_VERSION = 1u`), each owning its own prefixed POD types, `*_abi_version()`, and `*_buffer_free()` — linked as CMake `OBJECT` libraries into one unified `TraVerseNativeCore.xcframework` / `libtraverse_native_core.so` inside `TraVerse` (0 duplicated `libc++`/`zstd`/`H3`) while building standalone for published SDK repos:

- **Symbol & Exception Safety**: Internal symbols compile with `-fvisibility=hidden`; public entry points carry explicit `TV_REC_API` / `TV_ROUTE_API` / `TV_FOG_API` (`visibility("default")`). Linker exports are restricted via `-Wl,-exported_symbols_list` (iOS) and `--version-script` + third-party-only `--exclude-libs` (Android) to `tv_rec_*`, `tv_route_*`, `tv_fog_*`, `JNI_OnLoad`, and `Java_com_traverse_*`. **0** exported Valhalla, Boost, Protobuf, Abseil, LZ4, Zstd, or H3 symbols. Zero C++ exceptions cross the ABI; Android JNI wrappers follow `android-jni-security` (`ParcelFileDescriptor` integer `fd` via `pread`, `@Keep` R8 rules).
- **Split Public Surfaces**:
  1. **`packages/ride-recording-core` (`tv_rec_core.h`, `tv_rec_*`, ZERO `Valhalla`)**: Durable 1Hz WAL (`tv_rec_wal_open`, `tv_rec_wal_append_fix`, `tv_rec_wal_recover`, `tv_rec_wal_finalize`), segment anomaly classifier (`tv_rec_classify_segments` with generic `tv_rec_elevation_fn`), clean-room streaming parsers (`tv_rec_parse_fit_fd`, `tv_rec_parse_gpx_fd`, `tv_rec_parse_tcx_fd`, `tv_rec_stream_zip_fd`), H3 v4 indexing & delta-varint+zstd codec (`tv_rec_h3_*`), and domain-neutral circle clipper (`tv_rec_clip_circles` with injected CSPRNG/seed).
  2. **`packages/offline-routing-core` (`tv_route_core.h`, `tv_route_*`, ZERO H3/Fog)**: Serialized `Valhalla` Actor on dedicated 16 MB stack `pthread` (`tv_route_actor_open`, `tv_route_actor_close`, `tv_route_route`, `tv_route_locate`, `tv_route_trace_attributes`, `tv_route_trace_route`, mandatory `search_cutoff: 500`, `steps_factor: 50.0`) + `#35` deterministic multi-pack tar assembler (`tv_route_multipack_assemble`).
  3. **`packages/map-fog-engine/fog-prep` (`tv_fog_core.h`, `tv_fog_*`, `B1-split`)**: Worker-thread double-buffered CPU viewport culling (`tv_fog_prepare_viewport`) emitting flat generation-tagged `tv_fog_geometry_t` buffers directly to the GPU renderer.

### 6.2 `packages/map-fog-engine` & `packages/design-system` Public Contracts

- **`packages/map-fog-engine`** (identical semantic contract in Swift `MapFogEngine` SwiftPM module and Kotlin `com.traverse.mapfog` Gradle library backed by isolated `libtraverse_mapfog_gl.so` on `android-sdk-opengl:13.8.0`):
  - `MapEngineView` / `MapEngineController`: mounts `MapLibre Native` with offline `style.json`, local `glyphs`/`sprites`, bundled `z0–z6` overview, and versioned local `PMTiles` sources.
  - `updateFogGeometry(buffer: FogGeometryBuffer, dirtyRegion: BoundingBox?)`: uploads CPU-culled corridor capsules & H3 Res 10 boundaries into the GPU R8 visibility texture on dirty-flag only (supports isolated offscreen rendering for masked Atlas postcards without sharing the personal live R8 cache).
  - `setFogStyle(style: FogVisualConfig)`: opacity (`0.70–0.85`), edge softness, static vs. interactive shimmer flag (sourced from `design-system` Map/Fog token bridge).
  - `setRenderBudget(mode: RenderBudgetMode)`: `INTERACTIVE_60FPS` | `HUD_CRUISE_20FPS` | `BACKGROUND_0FPS`.
  - `setOverlays(polylines: List<StyledPolyline>, markers: List<GeoMarker>)`: generic map overlays (zero knowledge of `Quest` or `Bike`).
  - `setCamera(pose: CameraPose, animated: Boolean)`: supports tilted 2.5D (`pitch 0°–60°`), bearing, zoom, and 3D `fill-extrusion` layer toggle.
- **`packages/design-system`**: Token SSOT (`tokens/*.json`) + `TvTheme` + domain-neutral `Tv*` SwiftUI/Compose primitives (full contract in [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) §5).

---

## 7. Mandatory CI Enforcement Gates *(Extended in [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) §6)*

All gates below (plus Split-Push pre-publish, N-1 WAL compatibility, AST zero-hardcode token lint, and published consumer contract gates defined in [`ADR-005`](./005-split-push-sdk-repos-and-design-system.md) §6) must pass in GitHub Actions before merging any Stage 3 production PR:

1. **Static DAG & 4-SDK Forbidden-Import Gate**: Gradle module rules + SwiftPM target graph check + CI script asserting (a) zero cycles, (b) `domain-core` has zero platform/UI/SQLite/MapLibre/RevenueCat imports, and (c) none of the 4 Layer-0 SDKs (`map-fog-engine`, `ride-recording-core`, `offline-routing-core`, `design-system`) reference `domain-core`, sibling Layer-0 SDKs, or TraVerse domain types.
2. **Standalone 4-SDK Demo/Catalog App Gate**: Separate CI jobs compile and run `examples/demo-app/` (and `examples/catalog-app/` for `design-system`) across all 4 SDKs **without** checking out or linking `domain-core`, `presentation-core`, or `storage`.
3. **Android 16 KB Memory Page Alignment Gate**: Verify every 64-bit `.so` inside the final release `.aab`/`.apk` (`libtraverse_native_core.so`, `libtraverse_mapfog_gl.so`, `libmaplibre.so`, SQLite/NDK libs) is `LOAD`-segment aligned to **16 KB (`0x4000`)** per [Google Play 16 KB page-size requirements](https://developer.android.com/guide/practices/page-sizes) using `readelf -l` / `zipalign -c -P 16`.
4. **App Binary Size, Link-Map & Symbol Hygiene Gate**:
   - Unified link-map check confirms exactly 1 copy of `zstd` and `H3` inside `TraVerseNativeCore`; exported-symbol test (`nm -gU` on iOS `.framework`, `nm -D --defined-only` on Android `.so`) fails CI if any symbol outside `tv_rec_* | tv_route_* | tv_fog_* | JNI_OnLoad | Java_com_traverse_*` leaks.
   - Store download size budget tracked per PR: target **`≤ 70–90 MB`** installed / **`≤ 55 MB`** compressed IPA/AAB (including KMP runtime `~5–10 MB`, MapLibre GLES `3.68 MiB` compressed, Valhalla `6.6–7.2 MiB` stripped, and bundled `z0–z6` overview `15–25 MB`).

---

## 8. Consequences

- **Positive**: 100% native map/GPU/GPS/HealthKit/Liquid Glass fidelity; zero duplicated business, ViewModel, geospatial, parser, or design-token logic; four genuinely reusable, Private-now / Open-Source-Ready autonomous SDKs (`map-fog-engine`, `ride-recording-core`, `offline-routing-core`, `design-system`) with single-binary app linking; single C++20 native toolchain.
- **Trade-offs Accepted**: Thin UI screens, accessibility labels, and UI snapshot tests are implemented twice (SwiftUI + Jetpack Compose), mitigated by keeping all state, navigation logic, and ViewModels in KMP `presentation-core` and enforcing Figma `[READY FOR DEV]` token parity.
- **Minimum OS Floors**: **iOS `16.4+`** (required by Valhalla 3.9+ C++20 `std::to_chars`/`std::pmr`) and **Android `API 28+` (Android 9+)** (clean Vulkan/GLES, foreground service, and modern `ParcelFileDescriptor` baseline).
