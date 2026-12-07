# ADR-005: Split-Push Topology for 4 Autonomous Layer-0 SDKs & Design System Token SSOT

- **Status**: Accepted *(Founder Decisions `D-51 A`, `D-53 A`, `D-54 A`; amended by `D-59 A`; Dual-Model Architecture Council verified — all `[P0]`/`[P1]` resolved)*
- **Date**: `2026-12-07`
- **Driving Issue**: [#43](https://github.com/iiiivaska/TraVerse/issues/43) (Part of [#42](https://github.com/iiiivaska/TraVerse/issues/42))
- **Founder Decisions**:
  - **`D-51 A`**: Monorepo (`iiiivaska/TraVerse`) remains the single Source of Truth while 4 autonomous Layer-0 SDKs are automatically published via **Split-Push / Subtree Publish** into 4 dedicated GitHub repositories with clean history, docs, automated tests, SemVer tags, and mocked `examples/demo-app/` (or `examples/catalog-app/`).
  - **`D-53 A`**: All 4 target repositories (`iiiivaska/traverse-map-fog-engine`, `iiiivaska/traverse-ride-recording-core`, `iiiivaska/traverse-offline-routing-core`, `iiiivaska/traverse-design-system`) start as **Private** with an internal proprietary license (`All Rights Reserved` by `iiiivaska`) while maintaining strict **`Open-Source-Ready`** cleanliness (zero secrets, zero real GPS/PII fixtures, clean headers/notices) so any SDK can be flipped to Public under `Apache-2.0` later without rewriting Git history.
  - **`D-59 A` (`2026-12-07`, amends `D-53 A` visibility)**: All 4 target SDK repositories are created as **Public** (`"visibility": "public"` in `packages/*/publish-manifest.json`), keeping the current `LICENSE` unchanged until a separate Founder decision on switching to `Apache-2.0`. Migrating Android AAR distribution from GitHub Packages to **Maven Central** remains open prior to the first public AAR publication (§4.3, §7).
- **Amends / Supersedes**:
  - [`ADR-001`](./001-mobile-stack-and-modular-workspace.md) §2.3, §4.1–§4.2, §5, §6.1, and §7 (items 1–2, 4): splits historical `packages/geo-routing-core` (`TraVerseGeoCore` / `tv_geo_*`) into `packages/ride-recording-core` (`tv_rec_*`) + `packages/offline-routing-core` (`tv_route_*`), moves CPU `Fog of War` viewport culling (`tv_fog_*`) into `packages/map-fog-engine` (`B1-split`), and adds `packages/design-system` as the 4th Layer-0 autonomous SDK.
  - [`ADR-002`](./002-map-fog-engine-and-region-pack-pipeline.md) §2.2, §2.3, §3, §4, and §6: updates CPU fog culling ownership to `packages/map-fog-engine` (`fog-prep`), updates routing ownership to `packages/offline-routing-core`, and formally closes Pre-Code Gate 2 ([#35](https://github.com/iiiivaska/TraVerse/issues/35)).
  - [`ADR-003`](./003-local-storage-wal-gps-provenance-and-imports.md) §2.3–§2.5 and §3: updates native recording/import/H3 owner from historical `packages/geo-routing-core` to `packages/ride-recording-core`.
- **Specs & Inputs**: [`00-product-spec.md`](../product/00-product-spec.md) (§7.3), [`04-constraints-and-risks.md`](../product/04-constraints-and-risks.md) (§7), [`ADR-001`](./001-mobile-stack-and-modular-workspace.md)–[`ADR-004`](./004-billing-entitlements-and-offline-grace.md), [`android-maplibre-vulkan-vs-gles-gate.md`](../research/tech/android-maplibre-vulkan-vs-gles-gate.md) ([#34](https://github.com/iiiivaska/TraVerse/issues/34)), [`valhalla-multipack-border-gate.md`](../research/tech/valhalla-multipack-border-gate.md) ([#35](https://github.com/iiiivaska/TraVerse/issues/35)), [`design-system-and-prototype.md`](../design/design-system-and-prototype.md) ([#29](https://github.com/iiiivaska/TraVerse/issues/29)), [`docs/design/README.md`](../design/README.md), [`CONTEXT.md`](../../CONTEXT.md)

---

## 1. Context

`ADR-001` originally grouped all C++20 native responsibilities (`Valhalla`, `Uber H3`, 1Hz WAL GPS recording, segment anti-cheat, clean-room FIT/GPX/TCX/ZIP parsers, and CPU `Fog of War` viewport culling) into one `packages/geo-routing-core` module alongside `packages/map-fog-engine`, without an autonomous cross-platform design-system package.

Entering Stage 3 (`#42`), four architectural drivers (codified in `D-51 A` and `D-53 A`) require refining Layer 0 before Track 1 scaffolding begins:

1. **Decouple Lightweight GPS Recording from Heavy On-Device `Valhalla`**: An external app or future `iiiivaska` product needing durable 1Hz WAL GPS recording, clean-room FIT/GPX/TCX ingestion, and H3 v4 indexing should consume a compact (`< 1.5 MiB`) SDK without inheriting `Valhalla`, Boost, and Protobuf (`~6.6–7.2 MiB` stripped).
2. **Isolate Multi-Pack On-Device `Valhalla` Routing**: With Pre-Code Gate 2 ([#35](https://github.com/iiiivaska/TraVerse/issues/35)) cleared (`PASS`), `offline-routing-core` owns `Valhalla` Actor lifecycle + deterministic multi-pack tar assembly (`active_tiles_<sha256[:12]>.tar`) with zero coupling to H3 or `Fog of War` camera culling.
3. **Cohesive, Reusable Map + Fog SDK (`B1-split`)**: `map-fog-engine` needs integrated CPU frustum culling to power both TraVerse and its standalone `40K H3` stress demo cleanly, while isolating MapLibre's C++ `CustomLayerHost` boundary on Android (`#34` `android-sdk-opengl:13.8.0`).
4. **Cross-Platform Design System Token SSOT**: Keeping SwiftUI (`iOS 16.4+`) and Jetpack Compose (`API 28+`) visually identical across 147 Figma `01` variables (`AtlasLight`, `AtlasDark`, `SunlightHUD`) requires a single generated Token SSOT and an automated zero-hardcode CI gate — without violating the `#29 Stage B [READY FOR DEV]` design gate.

Splitting into 4 published SDKs introduces four concrete engineering hazards that this ADR explicitly retires: (H1) C++ STL / `zstd` / `H3` duplication and linker/runtime conflicts; (H2) cyclic DAG dependencies or domain leakage; (H3) broken standalone SPM/Gradle/CMake manifests or secret/GPS leaks during Split-Push; and (H4) token drift between Figma `01` and code or bypassing `#29 Stage B`.

---

## 2. Decision: Four Autonomous Layer-0 SDKs & Strict Ownership Boundaries

### 2.1 SDK Portfolio & Target Repositories (`D-51 A`, `D-53 A`)

Every Layer-0 package lives under `packages/<sdk>` in the `TraVerse` monorepo (single Source of Truth), has **zero** compile-time or conceptual coupling to `domain-core`, `presentation-core`, `storage`, or TraVerse domain terms (`Quest`, `Bike`, `Achievement`, `TraVersePro`, `Rider`, `Friend`, `Group Ride`), and is published one-way to a dedicated **Private** GitHub repository (`Open-Source-Ready`):

| Layer-0 Package (Monorepo SSOT) | Published GitHub Repo (`D-53 A`: Private) | Runtime / Language | Canonical Owned Capabilities | Standalone Demo / Showcase (`examples/`) |
| --- | --- | --- | --- | --- |
| **`packages/map-fog-engine`** | `iiiivaska/traverse-map-fog-engine` | **`B1-split`**: C++20/C11 `fog-prep` (`tv_fog_*`) + Swift/Metal (`MLNCustomStyleLayer`) + Android Kotlin & isolated `libtraverse_mapfog_gl.so` (`android-sdk-opengl:13.8.0` Prefab + NDK `GLESv3`) | Offline `MapLibre Native` + `PMTiles` host; worker-thread CPU viewport culling (`H3` Res 6/7 buckets, `cellToBoundary`/`cellToLatLng`, corridor capsule packing, LOD); half-res `R8` offscreen cutout + single fullscreen `Fog of War` shader; adaptive FPS (`60`/`15–20`/`0`); generic polyline/marker overlays | `examples/demo-app/` (iOS + Android): interactive `40K` synthetic H3 Res 10 + `500K` point `pitch 60°` FPS stress harness |
| **`packages/ride-recording-core`** | `iiiivaska/traverse-ride-recording-core` | Pure `C++20 / C11 ABI` (`tv_rec_*`) + thin Swift & Kotlin/JNI wrappers (**ZERO `Valhalla`**) | Confirmed 1Hz fsync'd binary append-only WAL + crash recovery (`N-1` format reader); segment speed/teleport anomaly classifier (via generic `tv_rec_elevation_fn` callback); clean-room C++20 FIT/GPX/TCX/streaming ZIP parsers (`libFuzzer + ASan/UBSan` + bomb/path guards); **sole owner of H3 v4 indexing** (`latLngToCell`, `gridPathCells`, `gridDisk`) & `ride_hex_set` delta-varint+zstd codec; domain-neutral geometric circle clipper (`tv_rec_clip_circles` with injected CSPRNG/seed) | `examples/demo-app/` (iOS + Android + C++ CLI): synthetic WAL crash-recovery simulation, synthetic FIT/GPX/ZIP ingest & geometric circle-clip visualizer |
| **`packages/offline-routing-core`** | `iiiivaska/traverse-offline-routing-core` | Pure `C++20 / C11 ABI` (`tv_route_*`) + thin Swift & Kotlin/JNI wrappers (**ZERO `H3`, ZERO `Fog of War`**) | On-device `Valhalla` 3.9+ `Actor` on dedicated 16 MB stack `pthread`, `mmap` `tiles.tar`, `search_cutoff: 500`, `steps_factor: 50.0`, generic bicycle costing; deterministic `#35` multi-pack tar assembler (`active_tiles_<sha256[:12]>.tar`, unified `index.bin`, `graph_epoch_id` + shared L0/L1 SHA-256 verification, incremental copy-from-active, `ENOSPC` + `150 MiB` WAL safety reserve, atomic `active_version` swap, active-session `mmap` FD pinning `0 SIGBUS`) | `examples/demo-app/` (iOS + Android + C++ CLI): synthetic Pack A + Pack B cross-border routing & off-route recalc (`< 500 ms`, error `171` isolation) |
| **`packages/design-system`** | `iiiivaska/traverse-design-system` | Token SSOT (`tokens/*.json`) + deterministic Python 3 codegen + SwiftUI (`iOS 16.4+`) + Jetpack Compose (`API 28+`, M3) | 147 Figma `01` variables across 3 themes (`AtlasLight`, `AtlasDark`, `SunlightHUD`), `Metrics`, `Typography`, `Elevation`, plus Map/Fog token bridge (`map/fog`, `map/privacy-zone`); `TvTheme` providers (`@Environment(\.tvTheme)` / `staticCompositionLocalOf` `@Immutable`); domain-neutral `Tv*` UI primitives & patterns; AST zero-hardcode linter | `examples/catalog-app/` (iOS + Android): interactive theme switcher (`AtlasLight`/`AtlasDark`/`SunlightHUD`), iOS 16.4 `Material` vs iOS 26 Glass + Reduce Transparency toggle, RU/DE & Dynamic Type / 200% scale stress viewer |

### 2.2 H3 v4 Ownership & CPU `Fog of War` Culling (`B1-split` — Settling Hypothesis 2)

We explicitly **reject** keeping CPU `Fog of War` viewport culling inside `packages/offline-routing-core` (Option B3: forces a 7 MiB routing engine to link H3 and couples fog browsing to `Valhalla`'s background-unload lifecycle) and **reject** placing camera frustum projection/LOD inside `packages/ride-recording-core` (Option B2: leaks camera/GPU concepts into a recording SDK and turns `map-fog-engine`'s standalone 40K H3 demo into a pre-baked stub).

Instead, we adopt **`B1-split`**:

1. **Clear Separation of Geospatial Responsibilities (Zero Cycles)**:
   - **`packages/ride-recording-core`** is the **sole owner** of H3 v4 exploration indexing (`latLngToCell`, `gridPathCells`, `gridDisk`), the binary `ride_hex_set` / `ride_res7_set` delta-varint+zstd codec, WAL persistence, anti-cheat (consuming elevation purely via an injected `tv_rec_elevation_fn` callback — never parsing `Region Pack` `hex_index.bin.zst`), and pure geometric circle clipping (`tv_rec_clip_circles`).
   - **`packages/offline-routing-core`** is **100% pure routing & multi-pack tar assembly** (zero H3, zero `Fog of War`).
   - **`packages/map-fog-engine`** contains **two internally decoupled artifacts**:
     1. **`fog-prep`** (pure C++20 with C11 ABI `tv_fog_*`, zero MapLibre dependency): performs CPU frustum culling (H3 Res 6/7 buckets, `cellToParent`/`cellToBoundary`/`cellToLatLng`, corridor capsule packing, zoom LOD) on a **dedicated worker thread using double-buffered, generation-tagged `tv_fog_geometry_t` buffers**. Stale culling results are discarded immediately on camera changes, and buffer ownership/release is tracked explicitly so the GPU render thread never reads a buffer being rewritten by CPU.
     2. **Platform GPU Renderer** (`ios/` Swift + Metal `MLNCustomStyleLayer`; `android/` Kotlin + isolated `libtraverse_mapfog_gl.so` using `android-sdk-opengl:13.8.0` Prefab `mln::style::CustomLayerHost` + NDK `GLESv3`): accepts **only** flat POD `FogGeometryBuffer` pointers over the C11 ABI — zero H3 dependency and zero C++ objects crossing between `libtraverse_native_core.so` and `libtraverse_mapfog_gl.so`.
2. **H3 v4 Version Pin Parity**: Both `ride-recording-core` and `map-fog-engine/fog-prep` pin the exact same Uber H3 v4 version via the root `cmake/deps.lock.cmake` manifest (enforced in CI via a golden `cellToBoundary`/`cellToParent` parity test across both standalone builds and a unified link-map check proving a single `libh3.a` copy inside `TraVerseNativeCore`).
3. **Domain Policy vs. Neutral Geometry (`Privacy Zone` Unified Export Snapshot)**:
   - `Privacy Zone` business policy (`500 m` minimum Home radius, persisted deterministic `jitter`, Pro → Free preservation per `ADR-003` §2.5 & `ADR-004`) lives strictly in **`packages/domain-core`** (`L1`).
   - For any share/export/postcard operation, `domain-core` computes **one unified masked snapshot** (applying the single per-export random `50–150 m` trim via `tv_rec_clip_circles` with an injected CSPRNG/test seed across `Track` segments, `Fog of War` corridors, and `Hex` IDs together) and passes that masked snapshot to an **isolated offscreen postcard renderer** in `map-fog-engine` — **never** reusing the `Rider`'s live personal `R8` texture cache.

### 2.3 On-Disk Binary Format Compatibility Contract (Decoupled from SDK SemVer)

Because `packages/ride-recording-core` owns persistent on-disk binary formats (`active_ride_<uuidv7>.wal`, `ride_hex_set`, `ride_res7_set`, `track_blob`) while shipping independent SemVer tags (`vX.Y.Z`), **data format versioning is strictly decoupled from SDK API SemVer**:

- Every binary blob/stream begins with an explicit `format_version` header byte (plus `h3_library_version` on `ride_hex_set`, per `ADR-003` §2.2).
- **Mandatory `N-1` Backward-Read Guarantee**: Every release of `ride-recording-core` MUST retain decoders capable of reading format `v(N-1)` cleanly (so an app update occurring mid-`Ride` recovers an in-flight WAL written by the previous SDK version with zero point loss) and MUST read persisted H3 Res 10 cell IDs verbatim without recomputing via newer `gridPathCells`.
- **Golden Fixture CI Gate**: Versioned golden binary fixtures (`wal_v1.bin`, `hexset_v1.bin`, `track_v1.bin`) live in the monorepo and run on every PR in an automated `WAL vN → recovery under SDK v(N+1)` test.

---

## 3. Unified Single-Binary C++20 Linking vs. Standalone SDK Builds (Closing Hypothesis 1)

Splitting native C++20 code into multiple autonomous SDKs must **not** ship duplicate `libc++`, `zstd`, or `H3` copies inside `TraVerse`, nor introduce C++ STL boundary crashes against `libmaplibre.so`.

```mermaid
flowchart TB
    subgraph STANDALONE["Standalone SDK Mode (TRAVERSE_UNIFIED_BUILD=OFF — External Consumers & SDK CI)"]
        S_REC["packages/ride-recording-core\nTraVerseRideRecordingCore.xcframework\nlibtraverse_ride_recording_core.so\n(exports: tv_rec_*)"]
        S_RTE["packages/offline-routing-core\nTraVerseOfflineRoutingCore.xcframework\nlibtraverse_offline_routing_core.so\n(exports: tv_route_*)"]
        S_FOG["packages/map-fog-engine\nfog-prep (tv_fog_*) + Metal / libtraverse_mapfog_gl.so"]
    end

    subgraph UNIFIED["Unified TraVerse App Mode (TRAVERSE_UNIFIED_BUILD=ON — Monorepo App Packaging)"]
        LOCK["Root cmake/deps.lock.cmake + Unified Toolchain\n(1x libzstd.a, 1x libh3.a, system libz, identical C++20/RTTI/exceptions flags)"]
        OBJ_REC["OBJECT: traverse_ride_recording_obj\n(TV_REC_API default visibility)"]
        OBJ_RTE["OBJECT: traverse_offline_routing_obj\n(TV_ROUTE_API default visibility)"]
        OBJ_FOG["OBJECT: traverse_fog_prep_obj\n(TV_FOG_API default visibility)"]
        CORE["Single App Native Binary:\n• iOS: TraVerseNativeCore.xcframework (system libc++.1.dylib)\n• Android: libtraverse_native_core.so (1x libc++_static, 16 KB PT_LOAD)\nExports ONLY: tv_rec_* | tv_route_* | tv_fog_* | JNI_OnLoad | Java_com_traverse_*"]
        ML_GL["Isolated Android MapLibre GL Adapter:\nlibtraverse_mapfog_gl.so (NDK r28, c++_static matching libmaplibre.so)\nReads flat C11 tv_fog_geometry_t POD pointers only"]
        ML["org.maplibre.gl:android-sdk-opengl:13.8.0\nlibmaplibre.so (NDK r28, c++_static, 16 KB PT_LOAD)"]

        LOCK --> OBJ_REC & OBJ_RTE & OBJ_FOG
        OBJ_REC & OBJ_RTE & OBJ_FOG --> CORE
        CORE -.->|"Flat C11 POD FogGeometryBuffer handle\n(0 C++ objects cross .so boundary)"| ML_GL
        ML_GL -->|"mln::style::CustomLayerHost (NDK r28, POD params)"| ML
    end
```

### 3.1 Exact Linker, Visibility & ODR Invariants

1. **CMake `OBJECT` Libraries + Explicit Export Macros (Zero Linker Stripping Bugs)**:
   - In unified mode (`TRAVERSE_UNIFIED_BUILD=ON`), `ride-recording-core`, `offline-routing-core`, and `map-fog-engine/fog-prep` compile as CMake **`OBJECT` libraries** linked into one app-level packaging target (`apps/native-core/`, **never** published as an SDK).
   - Every public C11 ABI entry point carries an explicit export macro (`TV_REC_API`, `TV_ROUTE_API`, `TV_FOG_API` expanding to `__attribute__((visibility("default")))`), while all internal code compiles with `-fvisibility=hidden -fvisibility-inlines-hidden`.
   - **Critical Linker Rules**:
     - **Android (`libtraverse_native_core.so`)**: Apply `-Wl,--exclude-libs` **only** to third-party static libraries (`libvalhalla.a`, `libzstd.a`, `libh3.a`, `libprotobuf-lite.a`, `liblz4.a`, etc.) — **never** `-Wl,--exclude-libs,ALL` across our own static archives (which would strip `tv_*` symbols before `--version-script` runs!). Enforce final exports via `--version-script` allowing strictly `tv_rec_*`, `tv_route_*`, `tv_fog_*`, `JNI_OnLoad`, and `Java_com_traverse_*` (preferring `RegisterNatives` in `JNI_OnLoad`), plus `-Wl,--gc-sections` and `-Wl,-z,max-page-size=16384`.
     - **iOS (`TraVerseNativeCore.xcframework`)**: Dynamic framework linked against system `/usr/lib/libc++.1.dylib` with `-Wl,-dead_strip` and `-Wl,-exported_symbols_list` allowing strictly `_tv_rec_*`, `_tv_route_*`, and `_tv_fog_*` (which requires `visibility("default")` on those symbols under `ld64`). One single iOS target owns linking `TraVerseNativeCore.xcframework` for both Swift and KMP `cinterop` (preventing duplicate framework embedding).
2. **Single Dependency Graph & Unified Toolchain (Zero ODR / Duplicate Libs)**:
   - In unified mode, root `cmake/deps.lock.cmake` executes **first** with `FETCHCONTENT_TRY_FIND_PACKAGE_MODE=ALWAYS`, declaring the single canonical `zstd::libzstd_static`, `h3::h3`, and system `ZLIB::ZLIB` targets (preventing `FetchContent` first-declaration shadowing across SDKs).
   - A single unified CMake toolchain file enforces identical `-std=c++20`, `-fexceptions`/`-frtti` (matching Valhalla), `_LIBCPP_HARDENING_MODE`, and preprocessor defines across all unified `OBJECT` targets.
   - CI audits the generated **linker map (`-Wl,-Map` / `-Wl,-map`)** to prove exactly one copy of `zstd` and `h3` is linked.
3. **Android `libmaplibre.so` Runtime Boundary (`B1-split`, Verified in `#34`)**:
   - Empirical ELF audit in [`android-maplibre-vulkan-vs-gles-gate.md`](../research/tech/android-maplibre-vulkan-vs-gles-gate.md) (§2.2) confirmed `org.maplibre.gl:android-sdk-opengl:13.8.0`'s `arm64-v8a/libmaplibre.so` is compiled with **Android NDK r28 (Clang 19.0.1)** using **`c++_static`** (`DT_NEEDED` contains no `libc++_shared.so`).
   - By isolating `libtraverse_mapfog_gl.so` from `libtraverse_native_core.so`, compiling `libtraverse_mapfog_gl.so` with matching **NDK r28 + `c++_static` + `-Wl,-z,max-page-size=16384`**, keeping `CustomLayerHost` parameters strictly POD (`double`, `std::array<double, 16>`, `GLESv3` C API), and passing `tv_fog_geometry_t` across `.so` boundaries purely as a flat C11 POD handle, zero C++ STL objects cross between `libtraverse_native_core.so` and `libtraverse_mapfog_gl.so`.
   - Mandatory Track 1 verification: release APK instrumentation test exercising `CustomLayerHost` create → style reload → surface recreate → destroy on physical Android hardware.
4. **Separate C11 Headers, Namespaces & Independent Lifecycles**:
   - `tv_rec_core.h` (`TV_REC_CORE_ABI_VERSION = 1u`), `tv_route_core.h` (`TV_ROUTE_CORE_ABI_VERSION = 1u`), and `tv_fog_core.h` (`TV_FOG_CORE_ABI_VERSION = 1u`) each define their **own** prefixed status/buffer types (`tv_rec_status_t`/`tv_rec_buffer_free`, `tv_route_status_t`/`tv_route_buffer_free`, `tv_fog_status_t`/`tv_fog_buffer_free`) — **no** shared `#ifdef`-guarded structs that could mask layout drift. Internal C++ namespaces are strictly `traverse::rec::detail`, `traverse::route::detail`, and `traverse::fog::detail`.
   - **Independent Lifecycle Invariant (`ADR-003`)**: Calling `tv_route_actor_close()` to unload `Valhalla` on background transition destroys the `Actor`, stops its 16 MB worker `pthread`, and releases its `mmap` FD with **zero** shared mutex or initialization coupling against active 1Hz WAL `fsync()` in `ride-recording-core`.
5. **Standalone vs. Unified Native Loader Indirection**:
   - Kotlin SDK wrappers resolve the native library name via a tiny `NativeLoader` config hook (`traverse_native_core` when `traverse.unifiedNative=true`, else `traverse_ride_recording_core` / `traverse_offline_routing_core`).
   - Under monorepo Gradle `includeBuild("packages/<sdk>")`, setting `-Ptraverse.unifiedNative=true` disables each SDK's local `externalNativeBuild` so Gradle never produces duplicate `.so` packaging collisions (`2 files found with path lib/arm64-v8a/...`).

---

## 4. Split-Push Publishing Pipeline, Private Repo Auth (`D-53 A`) & Package Consumption (Closing Hypothesis 3)

### 4.1 Publishing Mechanism Trade-Off Matrix

| Mechanism | Monorepo History Leakage Risk | Performance & Runner Reliability | Allowlist / Removed-File Cleanliness | Verdict |
| --- | --- | --- | --- | --- |
| **`git subtree split`** | **High**: preserves raw monorepo commit messages touching `docs/` + `packages/<sdk>/` | O(N) replay slows as monorepo grows | Directory prefix only; cannot filter subpaths cleanly | **Rejected** |
| **`splitsh-lite`** | **High**: preserves raw monorepo commit messages | Upstream unmaintained since 2020; `libgit2` runner friction | Directory prefix only | **Rejected** |
| **Deterministic Allowlist Snapshot-Publish Action *(Chosen)*** | **Zero**: sanitized commit message (`chore(sync): publish <sdk> from TraVerse@<sha>`); zero internal docs or history ever enter downstream repo | **O(1)** fast, pure Git + Python/rsync, zero third-party binaries | **Exact positive `publish-manifest.json` allowlist** + `rsync --delete` (removed files disappear) | **Chosen (`D-51 A`, `D-53 A`)** |

### 4.2 Two-Stage Isolated Publish Workflow & Pre-Publish Privacy Gate

To guarantee that **nothing** compromising ever enters a downstream repo's Git history (critical for future Private → Public conversion under `D-53 A`), publishing runs in **two strictly isolated GitHub Actions jobs** serialized per SDK (`concurrency: group: split-push-<sdk>, cancel-in-progress: false`):

1. **Job 1 — `verify-stage` (ZERO Write Credentials)**:
   - Builds the staged directory strictly from `packages/<sdk>/publish-manifest.json` (positive allowlist; `.publishignore` is **rejected** because deny-lists silently leak newly added internal files) using `rsync --delete`.
   - Runs **four blocking pre-publish checks on BOTH the staged tree and any release archives**:
     1. `python3 scripts/check-secrets.py` (0 tokens, keys, certs, emails).
     2. **Synthetic-Only Geo/PII Fixture Scanner** (`scripts/check-sdk-fixtures.py`): parses `.fit`/`.gpx`/`.tcx`/`.json`/image EXIF inside the staged tree, verifies every fixture is registered in `fixtures/PROVENANCE.md` and falls strictly within allowlisted synthetic coordinate bounding boxes (e.g., synthetic Berlin Tiergarten / procedural grid), and **hard-bans** libFuzzer crash artifacts and personal founder/tester tracks.
     3. **Zero-Coupling & Path-Escape Scan**: asserts `0` occurrences of `../../` escapes in `Package.swift`/Gradle/CMake and `0` forbidden TraVerse domain identifiers (`Quest`, `Bike`, `Achievement`, `TraVersePro`, `Rider`, `Friend`, `Group Ride`).
     4. **Legal & Quality Hygiene Check**: verifies root `README.md`, `API.md`, `CHANGELOG.md`, `LICENSE` (`All Rights Reserved — Proprietary Internal SDK of iiiivaska, Open-Source-Ready for future Apache-2.0 release`), `THIRD_PARTY_NOTICES.md` (Valhalla MIT, Uber H3 Apache-2.0, zstd BSD-3-Clause, MapLibre Native BSD-2-Clause, OSM/ODbL attribution for `examples/demo-app/`), and passes standalone build + unit tests.
   - Uploads the verified staged snapshot as a workflow artifact.
2. **Job 2 — `publish` (Scoped Write Credential, Zero Untrusted Code Execution)**:
   - Downloads the verified artifact from Job 1, checks out `iiiivaska/traverse-<sdk>` (`main`), mirrors files cleanly (`rsync --delete`), creates one deterministic commit (`chore(sync): publish <sdk> from TraVerse@<short-sha>`), and pushes one-way to protected `main` (downstream branch protection allows pushes **only** from the publish bot; direct human/agent pushes to downstream repos are blocked).

### 4.3 Private Repository Auth (`D-53 A`) & Package Distribution

1. **Split-Push Write Authentication Comparison**:
   - **Recommended — Dedicated Fine-Grained GitHub App** (owned by `iiiivaska`, installed strictly on the 4 `traverse-*` repos with `contents: write` and `packages: write`): mints short-lived 1-hour installation tokens per workflow run, supports `git push`, GitHub Release creation/asset upload, and GitHub Packages AAR publishing with full auditability and zero long-lived personal PAT risk.
   - **Minimal Fallback — Per-Repo SSH Deploy Keys (`write`)**: acceptable only for git-push-only mirrors without Release asset uploads or GitHub Packages.
   - **Rejected — Classic/Personal Fine-Grained PAT**: user-scoped blast radius and manual rotation burden.
2. **Private External Consumption (`D-53 A`)**:
   - **iOS (SwiftPM)**:
     - **`design-system`**, **`map-fog-engine`** (Swift/Metal + tiny C `fog-prep` + vendored H3), and **`ride-recording-core`** (lightweight C++20 + vendored H3/zstd, **no Valhalla**) distribute as **SwiftPM source packages** (`cxxLanguageStandard: .cxx20`) via Private SSH URL (`git@github.com:iiiivaska/traverse-<sdk>.git`), eliminating `.binaryTarget` checksum friction on 3 of 4 SDKs.
     - **`offline-routing-core`** (`Valhalla` + Boost/Protobuf) distributes on SemVer tags via prebuilt `TraVerseOfflineRoutingCore.xcframework.zip` attached to the Private GitHub Release (consumed via authenticated `.netrc` for `github.com` / release asset download, verified by our Private Consumer Contract CI job).
   - **Immutable SemVer Release Sequence (`<sdk>-vX.Y.Z` → downstream `vX.Y.Z`, Solving `.binaryTarget` Chicken-and-Egg)**:
     1. Triggered strictly on monorepo annotated tag `<sdk>-vX.Y.Z` (e.g., `offline-routing-core-v0.1.0`) — building from that exact commit SHA.
     2. For binary releases (`offline-routing-core`): build deterministic `XCFramework.zip` **once**, compute SHA-256, create a **Draft GitHub Release** and upload the `.zip` asset.
     3. Generate and commit the finalized `Package.swift` referencing the exact release URL + SHA-256 checksum on the downstream release commit.
     4. Create immutable annotated tag `vX.Y.Z` on **that exact commit** and publish the Draft Release. Tags are **never** force-moved (any fix ships as `vX.Y.(Z+1)`). Re-running the workflow is idempotent (verifies tree, tag, and asset bytes). On downstream `main` between tags, `offline-routing-core/Package.swift` points to the latest released tag's checksum and documents source-build instructions via CMake.
   - **Android (Gradle / Maven)**:
     - Inside the monorepo: root `settings.gradle.kts` consumes each SDK via **Gradle Composite Builds (`includeBuild("packages/<sdk>")`)** with `-Ptraverse.unifiedNative=true`.
     - For Private `v0.x` external consumption (`D-53 A`): publish AARs (with `consumerProguardFiles` / R8 `@Keep` rules and Prefab metadata) to **GitHub Packages** (`https://maven.pkg.github.com/iiiivaska/traverse-*`).
     - *Pre-Public Escalation*: Because GitHub Packages requires authentication even for Public repositories, migrating public Android artifacts to **Maven Central** is flagged as a Founder decision prior to flipping any Android SDK from Private to Public.
3. **Standalone Manifest Autonomy**:
   - Every `packages/<sdk>/` contains root `Package.swift` (zero `../`), standalone Gradle `settings.gradle.kts`, dual-mode `CMakeLists.txt`, and nested `.github/workflows/ci.yml` (ignored by GitHub Actions inside the monorepo, automatically executed at root once published to `iiiivaska/traverse-<sdk>`).

---

## 5. `packages/design-system`: Token SSOT, 2-Tier Component Boundary & AST Zero-Hardcode CI Gate (Closing Hypothesis 4)

### 5.1 Multi-File W3C DTCG Token SSOT & Figma `01` Sync Contract

Because W3C DTCG has limited native multi-mode semantics and Figma's Variables REST API is restricted to Enterprise plans, `packages/design-system/tokens/` uses a clean multi-file W3C DTCG layout synced via Figma MCP `get_variable_defs` (or Figma plugin export) and audited against [`docs/design/CHANGELOG.md`](../design/CHANGELOG.md):

```text
packages/design-system/tokens/
├── primitives.json           # 37 private Color/Primitives (never exposed directly to apps)
├── themes/
│   ├── atlas-light.json      # 27 semantic tokens (Theme/AtlasLight)
│   ├── atlas-dark.json       # 27 mirror semantic tokens (Theme/AtlasDark)
│   └── sunlight-hud.json     # 27 high-contrast opaque tokens (Theme/SunlightHUD, >= 12:1)
├── metrics.json              # 18 Metrics (spacing, radius, touch 44/52/64pt, safe-area 59/34/20pt)
├── typography.json           # 11 Typography variables + 11 semantic Text Styles (Oswald/JetBrains Mono/Inter)
├── elevation.json            # 3 Elevation effect styles + surface.glass platform recipes
├── tokens.json               # Deterministic compiled bundle of all 147 Figma variables (generated)
└── figma-sync-manifest.json  # Exact mapping: fileKey, changelog_rev (rev-004), Figma variableId/collectionId/mode/alias/styleId
```

- **Sync Authority**: Figma `01 · Дизайн-токены` (canonical document pointer in [`docs/design/README.md`](../design/README.md)) is the visual design authority; `tokens/` is the code SSOT. Every token change PR must update `tokens/`, `figma-sync-manifest.json`, and `docs/design/CHANGELOG.md` in lockstep.
- **Deterministic Codegen (`tools/generate_tokens.py`)**: Pure Python 3 stdlib script (zero Node/npm CI tax) that:
  1. Validates **100% key parity** across `atlas-light.json`, `atlas-dark.json`, and `sunlight-hud.json`, full alias resolution against `primitives.json`, and Figma ID/mode/style completeness for all 147 entries.
  2. Verifies **WCAG contrast pairs** against worst-case opaque backing surfaces (`>= 4.5:1` muted labels, `>= 7:1` secondary text, `>= 12:1` `SunlightHUD` maneuver banner — where **`SunlightHUD` surfaces are strictly opaque**, never translucent glass).
  3. Emits `// DO NOT EDIT — GENERATED FROM tokens/` artifacts (checked in CI via `--check` + `git diff --exit-code`):
     - **SwiftUI** (`ios/Sources/TraVerseDesignSystem/Generated/DesignTokens.swift`): `TVTheme`, `@Environment(\.tvTheme)`, `Font.custom(_:size:relativeTo:)` supporting Dynamic Type (with explicit upper scale cap strictly on handlebar HUD numeric readouts in `Oswald Bold` to prevent RU/DE clipping), and semantic `surface.glass` recipes (`@available(iOS 26.0, *) .glassEffect()` / iOS `16.4–25` `.ultraThinMaterial` / `UIAccessibility.isReduceTransparencyEnabled` opaque fallback).
     - **Jetpack Compose** (`android/src/main/kotlin/com/traverse/designsystem/generated/DesignTokens.kt`): genuinely `@Immutable` theme data classes provided via `staticCompositionLocalOf` (`LocalTvTheme`), `sp` typography with `PlatformTextStyle(includeFontPadding = false)` and explicit `LineHeightStyle` for cross-platform baseline parity.
     - **Map & Fog Token Bridge** (`Generated/map-tokens.json` + `TvMapFogTokens` Swift/Kotlin structs): exports `map/fog` tint+alpha (`0.72–0.80`) and `map/privacy-zone` directly for `map-fog-engine` and offline `style.json` — eliminating Figma ↔ map color drift.

### 5.2 AST-Based Zero-Hardcode CI Gate

Brittle regex linters produce false positives on `Color.clear`, `0` padding, opacity ratios, or SF Symbol sizes while missing indirections (`let c = Color(hex: ...)`). Therefore, CI enforces **AST-level rules** across `packages/design-system/**` (and `apps/ios`, `apps/android` UI layers) outside `Generated/` and test/preview fixtures:
- **iOS**: **SwiftLint custom/AST rule** (or `SwiftSyntax` verifier) forbidding raw color initializers (`Color(red:|hue:|white:|hex:)`, `UIColor(`, `Color.black`/`.white`/`.gray`/`.blue`/`.red`/`.orange`/`.green`, `#colorLiteral`), raw font constructors (`.font(.system(size:)`, `Font.custom(`), and raw spacing/radius numeric literals in SwiftUI layout modifiers (`padding`, `cornerRadius`, `RoundedRectangle(cornerRadius:)`) — with explicit semantic allowlist (`Color.clear`, `0`, opacity ratios, `Generated/`).
- **Android**: **Detekt / Android Lint custom AST rule** forbidding `Color(0x...)`, `Color.Black`/`.White`/`.Gray`/`.Red`/`.Blue`, raw `TextStyle(fontSize = ...)` / `FontFamily(...)`, and raw `.dp`/`.sp` literals inside Compose UI API call sites (`padding`, `size`, `RoundedCornerShape`, `fontSize`, `background`) — allowing `Color.Transparent`, `0.dp`, opacity floats, and `Generated/`.

### 5.3 Two-Tier Domain-Neutral Component Split & Granular `#29 Stage B` Gate

- **Tier A — Domain-Neutral Primitives & Patterns (`packages/design-system`)**: Generic, reusable `Tv*` components (`TvPrimaryButton`, `TvSecondaryButton`, `TvHudRoundButton`, `TvPillSwitcher`, `TvTactileScrubber`, `TvInverseHeaderPill`, `TvLeaderRow`, `TvTactileDock`, `TvTopFloatingBar`, `TvManeuverBanner`, `TvMetricCell`, `TvStatusBanner`, `TvMediaPreviewCard`, `TvDownloadableItemRow`, `TvSelectableTierCard`, `TvWarningActionCard`, `TvEmptyStateCard`, `TvToast`, `TvLoadingSkeleton`, `TvBadge`) accepting pure generic props (text, icon token, state enum, callbacks) with **zero** `Quest`/`Bike`/`Entitlement`/`PrivacyZone` domain imports.
- **Tier B — Thin Domain Adapters (`apps/ios` & `apps/android`, Layer 4)**: 10–30 line composables/views binding `presentation-core` `UiState` onto Tier A components and carrying Figma Code Connect mappings for `02` component sets (`Card/QuestPreview`, `Card/BikeSummary`, `Card/RegionPackRow`, `Card/PaywallTier`, `Card/AntiCheatQuarantine`).
- **Strict `#29 Stage B [READY FOR DEV]` Gate Enforcement**:
  - **Phase 1 (Track 1 — Unblocked Immediately)**: Build `tokens/`, `generate_tokens.py`, `DesignTokens.swift`/`.kt`, `TvTheme`, AST zero-hardcode linter, and `examples/catalog-app/` token/theme/typography showcase (RU/DE + extreme Dynamic Type / 200% font scale + Cyrillic glyph check + iOS 16.4 Material / iOS 26 Glass / Reduce Transparency).
  - **Phase 2 (Post-`#29 Stage B` — Granular Unlock)**: Production UI components and `apps/*` screens unlock **per approved component/section** strictly as each section moves to `[READY FOR DEV]` on Figma page `03 · Готово к разработке` (never a bulk unapproved unlock).

---

## 6. Extended Mandatory CI Enforcement Gates (Superseding `ADR-001` §7 items 1–2, 4)

All eight gates must pass in GitHub Actions on Stage 3 PRs:

1. **Static DAG & 4-SDK Zero-Domain Gate**: Verifies `L4 → {L3, L2, L0}`, `L3 → L1`, `L2 → {L1, L0}`, `L1 → ∅`, `L0 → ∅`, zero cycles, zero inter-SDK compile dependencies among the 4 Layer-0 packages, and zero TraVerse domain references inside any Layer-0 SDK.
2. **Unified Native Link-Map & Symbol Hygiene Gate**: Audits linker map (1 copy of `zstd` and `h3` in `TraVerseNativeCore`), runs `nm -gU` (iOS) and `nm -D --defined-only` (Android) failing on any exported symbol outside `tv_rec_* | tv_route_* | tv_fog_* | JNI_OnLoad | Java_com_traverse_*`, and checks unified toolchain flag parity.
3. **Android 16 KB `PT_LOAD`, APK `zipalign` & Binary Budget Gate**: Verifies `p_align >= 0x4000` (`16384`) on **every** 64-bit `.so` in the deliverable bundle (`libtraverse_native_core.so`, `libtraverse_mapfog_gl.so`, `libmaplibre.so`, SQLite/NDK libs), `zipalign -c -P 16` on delivered APKs, and `≤ 55 MB` compressed / `≤ 70–90 MB` installed size budget.
4. **On-Disk `N-1` Durability & Cross-Boundary Integration Gate**: Runs 3 mandatory integration scenarios: (a) `WAL vN → recovery under SDK v(N+1)` + `ride_hex_set` verbatim decode; (b) `Valhalla Actor` unload (`tv_route_actor_close`) during active 1Hz WAL recording + in-flight route completion; and (c) `Privacy Zone` unified export snapshot (segment starts/ends outside zone while midpoint crosses through it; personal map → postcard switch; verifies GPX, Fog corridors, and H3 Hexes match identically).
5. **Standalone 4-SDK `examples/demo-app/` & `catalog-app/` Build Gate**: Compiles and tests all 4 SDKs and their mocked demo/catalog apps **without** checking out `domain-core`, `presentation-core`, or `storage`.
6. **Design System Token SSOT & AST Zero-Hardcode Gate**: Runs `tools/generate_tokens.py --check` (parity, aliases, WCAG contrast, zero diff), AST zero-hardcode rules (SwiftLint/SwiftSyntax + Detekt/Android Lint), and RU/DE + extreme Dynamic Type / Reduce Transparency catalog checks.
7. **Pre-Publish Security & Synthetic Coordinate/PII Fixture Gate**: Runs `scripts/check-secrets.py` + `scripts/check-sdk-fixtures.py` (`fixtures/PROVENANCE.md` synthetic bounding-box check + zero fuzz crash artifacts) on the exact staged tree and release archives in an unprivileged job before any push credential is granted.
8. **Published Consumer Contract Gate**: Consumes published downstream SDK tags from a **clean external checkout** (outside monorepo `includeBuild`) via SwiftPM SSH/tag and Gradle Maven coordinates — testing a standalone dual-SDK process (`ride-recording-core` + `offline-routing-core`), Android R8 minification, Private `.binaryTarget` `.netrc` fetch, and release APK `CustomLayerHost` style-reload + surface-recreate lifecycle.

---

## 7. Dual-Model Architecture Advisory Council Synthesis

`ADR-005` was independently reviewed on `2026-12-07` via `scripts/arch-council.py` by **Claude Opus 5.5 (`medium`)** and **ChatGPT Astra 6.2 (`high`)**. Both advisors returned **`APPROVE WITH CHANGES`** confirming the 4-SDK split, `B1` (`map-fog-engine` owning CPU fog culling), single-binary unified linking, allowlist snapshot-publish, and 2-tier Design System split — while surfacing critical `[P0]` and `[P1]` hazards now resolved directly in §§2–6:

| Council Finding | Source | Decision | Resolution / Rationale |
| --- | --- | --- | --- |
| Android C++ STL / ABI boundary between `CustomLayerHost` (`libmaplibre.so`) and `libtraverse_native_core.so` (`[P0]`) | **Both** | **Accept** | Adopted **`B1-split`** (§2.2, §3.1): `fog-prep` (`tv_fog_*`) links into `TraVerseNativeCore`; Android GL adapter lives in isolated `libtraverse_mapfog_gl.so` matching `libmaplibre.so`'s verified NDK r28 `c++_static` (`#34`) with POD-only C11 handoff + release APK style-reload/surface-recreate gate. |
| On-disk binary format compatibility (`WAL`, `ride_hex_set`, `track_blob`) decoupled from SDK SemVer (`[P0]` Claude / `[P1]` Astra) | **Both** | **Accept** | Added §2.3 & Gate 4: independent `format_version` + `h3_library_version` bytes, mandatory `N-1` backward-read guarantee (mid-`Ride` app updates), verbatim H3 ID decode, and committed golden binary fixtures + `vN → v(N+1)` CI test. |
| Real GPS coordinates in FIT/GPX/TCX/fuzz fixtures leaking permanently if Private repo flips Public (`[P0]`) | **Both** | **Accept** | Replaced `.publishignore` with positive `publish-manifest.json` allowlist + `rsync --delete`, mandatory synthetic-only `fixtures/PROVENANCE.md`, blocking coordinate/EXIF/fuzz-crash scanner on staged trees & archives, and 2-job credential isolation (§4.2). |
| `Privacy Zone` leakage across uncoordinated GPX / Fog corridor / Hex inputs or personal R8 cache reuse (`[P0]` Astra / `[P1]` Claude) | **Both** | **Accept** | `Privacy Zone` policy stays in `domain-core`, `ride-recording-core` exposes pure `tv_rec_clip_circles` with injected CSPRNG/seed, host builds one unified masked snapshot per export + isolated offscreen postcard renderer + midpoint-crossing test (§2.2, Gate 4). |
| Linker traps (`--exclude-libs,ALL` stripping own exports, iOS `visibility("default")`, `FetchContent` shadowing, ODR flags, `NativeLoader`, Gradle `includeBuild` duplicate `.so`, independent `Valhalla` unload lifecycle) (`[P1]`) | **Both** | **Accept** | Adopted CMake `OBJECT` libs + `TV_*_API` default visibility, root `deps.lock.cmake` + unified toolchain + link-map audit, `NativeLoader` + `-Ptraverse.unifiedNative=true`, separate per-header POD types, DEM `tv_rec_elevation_fn` callback, and background unload integration test (§3.1, Gate 2 & 4). |
| Formal `Supersedes` clauses for `ADR-001`..`003` so Codex review & symbol gates stay consistent (`[P1]`) | **Both** | **Accept** | Added explicit `Amends / Supersedes` header and synchronized `ADR-001`, `ADR-002`, `ADR-003`, `docs/adr/README.md`, `AGENTS.md`, and `docs/agents/toolbox.md` in the same PR. |
| Split-Push concurrency, immutable `.binaryTarget` tag sequence, SPM source distribution for `ride-recording-core`, `THIRD_PARTY_NOTICES.md`, & Published Consumer Contract CI (`[P1]`) | **Both** | **Accept** | Serialized per-SDK `concurrency`, SwiftPM source packages for 3/4 SDKs (`ride-recording-core` included), atomic Draft-Release → checksum commit → immutable tag sequence for `offline-routing-core`, `THIRD_PARTY_NOTICES.md`, and clean external consumer CI gate (§4.2–§4.3, Gate 8). |
| Design System: multi-file DTCG themes, map/fog token bridge, opaque `SunlightHUD`, Dynamic Type + `LineHeightStyle`, `@Immutable` `staticCompositionLocalOf`, AST linter (not regex), granular `#29 Stage B` unlock (`[P1]`) | **Both** | **Accept** | Incorporated every item directly into §5.1–§5.3 and Gate 6. |
| Worker-thread double-buffered `fog-prep` with explicit buffer ownership & stale-frame discard (`[P1]`) | **Both** | **Accept** | Codified in §2.2 (`B1-split` worker-thread generation-tagged double buffer). |
| Hand-rolling raw bit math for H3 `cellToParent` to drop `libh3` from `fog-prep` | Claude *(minor note)* | **Reject** | `fog-prep` still needs `cellToBoundary` and `cellToLatLng` from `libh3` (`~70 KB`, linked once in `TraVerseNativeCore`); hand-rolling H3 bit logic invites pentagon/resolution bugs with zero binary win. |
| **Android Public Registry (`GitHub Packages` vs `Maven Central`)** when flipping any SDK from Private → Public (`D-53 A`) | **Both** | **Escalate to Founder *(pre-Public)*** | Default to **GitHub Packages** during Private `v0.x` (`D-53 A`, zero setup delay). Confirm Maven Central namespace migration (`io.github.iiiivaska` / `bike.traverse`) before switching any Android SDK to Public, since GitHub Packages requires auth even for public repos. |
| **Release APK `CustomLayerHost` Lifecycle Verification on Physical Android** | **Both** | **Escalate / Track in Track 1** | `#34` empirically confirmed `libmaplibre.so` NDK r28 + `c++_static` + 16 KB `PT_LOAD`; Track 1 must execute the physical release APK style-reload + surface-recreate test (`Gate 8`) before cutting `map-fog-engine-v0.1.0`. |

---

## 8. Consequences

- **Positive**:
  - Four genuinely reusable, clean-boundary, Private-now / Open-Source-Ready SDKs (`D-51 A`, `D-53 A`) with zero TraVerse domain leakage, zero history/secret/GPS leaks, and mocked interactive demo/catalog apps.
  - Zero duplicate `libc++`, `zstd`, or `H3` inside TraVerse via `OBJECT`-library unified linking (`TraVerseNativeCore`), while eliminating MapLibre Android C++ STL boundary risk via `B1-split`.
  - Guaranteed `N-1` on-disk WAL/Hex recovery across independent SDK SemVer bumps and unified `Privacy Zone` safety across GPX, Fog corridors, and Atlas postcards.
  - Zero-hardcode Figma-backed Token SSOT across SwiftUI, Jetpack Compose, and MapLibre `style.json` while strictly respecting `#29 Stage B [READY FOR DEV]`.
- **Trade-offs Accepted**:
  - Maintaining dual-mode CMake (`TRAVERSE_UNIFIED_BUILD=OFF|ON`) and a clean external consumer contract CI job adds initial Track 1 build-engineering work, paid back immediately by preventing subtle consumer breakage and keeping app binary size within `≤ 55 MB`.
  - Consuming Private `offline-routing-core` `.binaryTarget` releases via SwiftPM requires `.netrc` auth in external Private projects until/unless `offline-routing-core` flips Public under `D-53 A`.
