# Technical Spike: On-Device C++ Valhalla (iOS + Android), Region Pack Benchmarks & Multi-Geography Cycling Route Audit

- **Driving Issue**: [#25](https://github.com/iiiivaska/TraVerse/issues/25) (Part of [#22](https://github.com/iiiivaska/TraVerse/issues/22))
- **Unblocks**: [#28](https://github.com/iiiivaska/TraVerse/issues/28) (`ADR-001: Mobile Stack & Modular Workspace`, `ADR-002: Map & Fog Engine + Region Pack Pipeline`), Pre-Mortem Launch-Blocking Gates `T-2`, `T-3`, and Elephant `E-3` ([`docs/product/04-constraints-and-risks.md`](../../product/04-constraints-and-risks.md))
- **Status**: Complete — empirical benchmarks, real iOS/Android binary audits, and 9 validated `.gpx` Quest routes across 2 contrasting OSM geographies
- **Measurement & Source Verification Date**: `2026-12-06`
- **Local Testbed**: Apple Silicon (`arm64`, 18 cores, 48 GB RAM), macOS 27.0, Xcode 27.2 (`iphoneos27.2` + `iphonesimulator27.2`), OrbStack Docker 29.4.0 (`linux/arm64`), `ghcr.io/gis-ops/docker-valhalla/valhalla:latest` (`valhalla 3.5.1`), Uber `h3` `4.5.1`.
- **Upstream Mobile Reference Audited Locally**: `Rallista/valhalla-mobile` `v0.6.6` (MIT, built on `valhalla/valhalla` `3.9.2`, Android NDK r29, iOS 16.4+ SDK).
- **Artifacts**: [`docs/research/tech/artifacts/valhalla-spike/`](./artifacts/valhalla-spike/) (9 `.gpx` files, `audit_report.json`, and reproducible scripts).

---

## 1. Executive Summary & Recommendation

### 1.1 Question & Unblocked Decisions

> **Question**: Can TraVerse ship **100% on-device C++ `Valhalla`** on both **iOS (`XCFramework`)** and **Android (`arm64-v8a` NDK/JNI)** for `v1.0` within mobile binary-size, RAM (`mmap`), latency (`< 500 ms` for 3 `Quest` routes), and cycling safety (`≤ 20%` hazardous/dead-end segments across Tier-1 and Tier-2 OSM geographies) budgets — or should TraVerse trigger the agreed `D-15` fallback (1 self-hosted Hetzner `Valhalla` server + offline route cache)?

This spike settles three high-leverage Stage 2 decisions:
1. **Routing Runtime for `v1.0`**: On-device embedded C++ `Valhalla` vs. `D-15` 1-server Hetzner fallback.
2. **Mobile Stack Selection (`ADR-001`)**: How cleanly each candidate stack (Flutter FFI, React Native JSI/Nitro, KMP, Native Swift/Kotlin) wraps a shared C-ABI `Valhalla` core.
3. **`Region Pack` Pipeline & `Quest` Safety Design (`ADR-002`)**: Bicycle-only tile pruning, `mmap` tar layout, boundary `overlap buffer` (`E-1`), and multi-layer cycling safety guards (`T-3` / `E-3`).

### 1.2 Verdict: **GO — 100% On-Device C++ `Valhalla` in `v1.0`**

**Do NOT activate the `D-15` 1-server fallback for solo `v1.0`.** Every Launch-Blocking threshold (`T-2`, `T-3`, `E-3`) passed with wide empirical margins:

| Gate / Metric | Target / Kill Criterion | Empirical Measurement (`2026-12-06`) | Verdict |
| --- | --- | --- | --- |
| **iOS `arm64` Binary Delta** (`XCFramework`) | Practical mobile footprint (`< 15–20 MB` stripped) | **`6.61 MiB`** stripped Mach-O (**`1.62 MiB`** gzipped IPA delta), linked locally on Xcode 27.2 in `2s` | **PASS** |
| **Android `arm64-v8a` Binary Delta** (`.so`) | Practical mobile footprint (`< 15–20 MB` stripped) | **`7.24 MiB`** stripped `.so` (**`2.35 MiB`** gzipped AAB delta; `armeabi-v7a`: `5.80 MiB` / `2.21 MiB` gz) | **PASS** |
| **Symbol Isolation vs. MapLibre (H4)** | Zero Protobuf/Boost/Abseil symbol collisions | **`0`** leaked symbols on our linked iOS dynamic `XCFramework` (exact 6 C-ABI exports); Android `--version-script` achieves `0` leaks | **PASS** *(with mandatory dynamic C-ABI packaging)* |
| **Bicycle-Only `Region Pack` Size** | Compact LTE download (`< 100 MB` routing graph) | **Berlin** (3.8M metro): **`20.71 MiB`** `.tar.zst` (`63.73 MiB` `mmap` `.tar`, **-58.5%** vs multimodal). **All of Georgia** (69,700 km²): **`39.95 MiB`** `.tar.zst` (`105.54 MiB` `.tar`) | **PASS** |
| **Peak RAM (`mmap` vs. Android OOM, H1)** | `< 300–500 MB` RSS | Single serialized Actor (`mmap_tar`): **`+26.2 MiB` dirty `RssAnon`** (`+27.9 MiB` OS-reclaimable `RssFile`) in Berlin; **`+22.6 MiB` dirty `RssAnon`** in Georgia. True OS-parallel 3 Actors (`multiprocessing.Barrier(3)`): **`+65.3 MiB`** aggregate dirty `RssAnon` (`165.8 MiB` combined `PSS` across 3 processes) | **PASS** *(2–5× margin)* |
| **3-`Quest` Latency (Warm / Cold)** | `< 500 ms` | **Berlin**: `67.9 ms` cold 1st `Quest`; routing-only `33.3 ms` p50 / `33.7 ms` p95; **full E2E 3-`Quest` pipeline (`locate` + `route` + `trace_attributes`): `46.4 ms` p50 / `47.2 ms` p95** (`~185–190 ms` scaled 4× for budget Android). **Georgia**: routing-only `28.8 ms`; **full E2E 3-`Quest`: `41.6 ms` p50 / `41.7 ms` p95** | **PASS** *(10–12× margin on host; ~2.6× on budget phone)* |
| **Route Safety across 2 Geographies (`T-3`/`E-3`)** | `≤ 20%` hazardous + dead-end/backtrack segments | **9/9 `.gpx` routes PASS** (`5.65%` avg union total problematic: `0.21%` hard hazard + `1.74%` high-speed primary/undesirable ∪ `3.70%` same-`way_id` backtrack, vs `6.49%` naive). **5/5 Berlin PASS (`0.0%–10.8%`)**; **4/4 Tbilisi PASS (`5.6%–15.2%`)** | **PASS** *(automated pre-gate; human field ride remains final check)* |
| **Edge-of-`Region Pack` Stability (H3 / `E-1`)** | Zero C++ crashes | **`0` crashes**; **real UX bug caught & fixed**: default 35 km search snapped out-of-pack destination to border → setting `search_cutoff: 500` returns clean Valhalla error `171` in `0.2–1.1 ms` | **PASS** *(with mandatory `search_cutoff` + `overlap buffer`)* |

### 1.3 Six Mandatory Production Guardrails for `v1.0` Go

Our empirical tests uncovered concrete traps that would break a naive integration. Shipping on-device `Valhalla` cleanly requires all six guardrails in `ADR-001` / `ADR-002`:
1. **Dynamic C-ABI `XCFramework` on iOS + `--version-script` on Android**: Do **not** link raw upstream `libvalhalla_all.a` statically into the main app target (it exports `23,338` symbols including `2,320` Protobuf and `2,733` Boost symbols). Wrapping it in a dynamic C-ABI framework with `-Wl,-dead_strip` and `-Wl,-exported_symbols_list` cuts size from `22.02 MiB` to `6.61 MiB` stripped and drops leaked third-party symbols to **`0`**.
2. **`mmap` Uncompressed `tiles.tar` + Single Serialized Actor**: Download `.tar.zst` from Cloudflare R2, decompress once to uncompressed `tiles.tar` on device, and mount via `mjolnir.tile_extract` (never loose `tile_dir`, which consumed **2.8× more dirty anonymous heap** — `+72.7 MiB` vs `+26.2 MiB` — in our benchmark).
3. **Dedicated 16 MB Stack Worker Thread**: Follow `Rallista/valhalla-mobile` [#89](https://github.com/Rallista/valhalla-mobile/issues/89) — execute every `Valhalla` action on a dedicated `pthread` with `16 MB` stack size because `trace_attributes` / map-matching recurses per edge and overflows iOS/Android default `512 KB–1 MB` worker stacks.
4. **Explicit `search_cutoff: 500` + `15–20 km` `Region Pack` `overlap buffer`**: Eliminates silent border snapping (verified in Hypothesis 3) and ensures border-dwelling `Rider`s never hit a dead wall.
5. **3-Layer Cycling Safety Pipeline (`T-3` / `E-3`)**: (a) custom `graph.lua` blocking unprotected `highway=trunk` without cycleways at R2 build time, (b) pre-routing `locate` waypoint filter + strict costing (including `steps_factor: 50.0` in Valhalla 3.9+), (c) post-route `trace_attributes` quality gate rejecting candidate loops with hazards or dead-end lollipop spurs.
6. **Minimum iOS Deployment Target `iOS 16.4+`**: Required natively by Valhalla 3.9+ C++20 `std::to_chars` / `std::pmr` (verified in upstream `triplets/arm64-ios.cmake`).

---

## 2. Upstream Ecosystem Audit & Real Mobile Binary Builds (`T-2` & H4)

### 2.1 Primary-Source Ecosystem Status (`2026-12-06`)

| Project | Latest Version & Date | License | Role & Verified Primary Facts |
| --- | --- | --- | --- |
| [`valhalla/valhalla`](https://github.com/valhalla/valhalla/releases/tag/3.9.3) | `3.9.3` (`2026-11-17`) | MIT | Core C++20 routing engine. Mobile CMake flags confirmed in [`CMakeLists.txt`](https://github.com/valhalla/valhalla/blob/master/CMakeLists.txt): `ENABLE_SERVICES=OFF`, `ENABLE_TOOLS=OFF`, `ENABLE_DATA_TOOLS=OFF`, `ENABLE_PYTHON_BINDINGS=OFF`, `ENABLE_HTTP=OFF`, `ENABLE_TESTS=OFF`. Exposes `steps_factor` in `src/sif/bicyclecost.cc` (`kDefaultStepsFactor = 8.0f`). |
| [`Rallista/valhalla-mobile`](https://github.com/Rallista/valhalla-mobile/releases/tag/0.6.6) | `0.6.6` (`2026-11-16`, Valhalla `3.9.2`) | MIT | Production-maintained mobile build pipeline using `vcpkg` (`protobuf-lite`, `abseil`, header-only `boost-*`, `rapidjson`, `lz4`, `date`). Publishes iOS `valhalla-wrapper.xcframework.zip` (`21.40 MiB`) via SwiftPM and Android `io.github.rallista:valhalla-mobile:0.6.6` via Maven Central. Exposes `route`, `trace_route`, `trace_attributes`, `height`, `sources_to_targets` (not yet `locate` or `isochrone` — trivial 10-line addition in a thin TraVerse fork). |
| [`stadiamaps/ferrostar`](https://github.com/stadiamaps/ferrostar/releases/tag/0.60.0) | `0.60.0` (`2026-12-01`) | BSD-3-Clause | Cross-platform Rust turn-by-turn navigation state machine (Swift + Kotlin) with pluggable local `Valhalla` Route Providers; confirms active industry production use of `valhalla-mobile` on iOS + Android. |
| [`maplibre/maplibre-native`](https://github.com/maplibre/maplibre-native) | Current `main` | BSD-2-Clause | Uses vendored header-only `mbgl-vendor-boost` and `mbgl-vendor-protozero` (NOT `libprotobuf` / `libprotobuf-lite`), minimizing baseline link conflict surface with `Valhalla`. |

### 2.2 Empirical Binary Size, Linking & Build-Time Audit (iOS vs. Android)

**Methodology & Provenance Transparency**:
- **iOS (`arm64` device + `arm64` simulator)**: We downloaded the upstream `valhalla-wrapper.xcframework` (`v0.6.6`, Valhalla `3.9.2`), wrote a real C11 wrapper (`tv_routing_cabi.h` / `tv_routing_cabi.cpp`), and **compiled, linked, dead-stripped, and packaged a real dynamic `TraVerseRoutingCore.xcframework` locally on this Mac using Xcode 27.2** (`xcrun --sdk iphoneos clang++ -std=c++20 -O2 -arch arm64 -mios-version-min=16.4 -dynamiclib -Wl,-dead_strip -Wl,-exported_symbols_list,exports.txt -framework CoreFoundation -lz`, followed by `strip -x` and `xcodebuild -create-xcframework`).
- **Android (`arm64-v8a` & `armeabi-v7a`)**: We downloaded the upstream NDK r29 Maven Central artifact `io.github.rallista:valhalla-mobile:0.6.6` (`.aar`), extracted its real `libvalhalla-wrapper.so` binaries, **stripped them locally in Docker (`strip --strip-unneeded`)**, and inspected dynamic dependencies (`readelf -d`) and dynamic symbols (`nm -D --defined-only`).
- **From-Scratch Cold CI Build Times**: Measured directly from `Rallista/valhalla-mobile` GitHub Actions runs on `2026-12-02` (full cold `vcpkg` + Boost + Protobuf + Abseil + Valhalla `3.9.2` compilation, no cache):
  - Android 4-ABI matrix (`ubuntu-latest`, run [`46900750297`](https://github.com/Rallista/valhalla-mobile/actions/runs/46900750297)): **`31m 43s`** (`success`).
  - iOS 3-arch + `XCFramework` + Simulator test (`macos-15`, run [`46900749966`](https://github.com/Rallista/valhalla-mobile/actions/runs/46900749966)): **`31m 55s`** (`success`); Xcode 26 run [`46900749959`](https://github.com/Rallista/valhalla-mobile/actions/runs/46900749959): **`35m 05s`** (`success`).
  - **Incremental App-Dev Link Time**: **`2 seconds`** locally on Xcode 27.2 when consuming prebuilt versioned binary artifacts (rebuilt in CI only on Valhalla version bumps or C-ABI wrapper changes).

| Artifact / Platform | Unstripped Size | Stripped Binary Size | Gzipped Store Delta (IPA / AAB) | Dynamic System Dependencies | Exported Symbols |
| --- | --- | --- | --- | --- | --- |
| **iOS `arm64` raw upstream static archive** (`libvalhalla_all.a`) | `22.02 MiB` (`23,087,376 B`) | N/A (static archive) | N/A | Static archive | **`23,338`** (`2,320` Protobuf, `1,897` Abseil, `2,733` Boost, `103` LZ4) |
| **iOS `arm64` linked dynamic C-ABI framework** *(built locally, Xcode 27.2)* | `7.72 MiB` (`8,096,152 B`) | **`6.61 MiB`** (`6,929,976 B`) | **`1.62 MiB`** (`1,697,869 B`) | `CoreFoundation`, `libz.1`, `libc++.1`, `libSystem.B` (OS-only) | **`6`** (`_tv_router_*` only — **`0`** leaked third-party symbols!) |
| **iOS `TraVerseRoutingCore.xcframework`** *(device `arm64` + sim `arm64`)* | `16 MiB` total bundle | `~13.2 MiB` (2 slices) | **`1.62 MiB`** per device (App Thinning delivers 1 slice) | OS-only | **`6`** |
| **Android `arm64-v8a` `.so`** *(NDK r29, upstream `0.6.6`)* | `127.02 MiB` (`133,191,576 B`, full DWARF) | **`7.24 MiB`** (`7,593,200 B`) | **`2.35 MiB`** (`2,467,517 B`) | `liblog.so`, `libz.so`, `libm.so`, `libdl.so`, `libc.so` (`libc++` static) | **`19`** (7 JNI + 10 weak Boost RTTI + 2 `pb_defaults`; **`0`** with `--version-script`) |
| **Android `armeabi-v7a` `.so`** *(NDK r29, upstream `0.6.6`)* | `105 MiB` (full DWARF) | **`5.80 MiB`** (`6,082,872 B`) | **`2.21 MiB`** (`2,313,373 B`) | OS-only | Same as `arm64-v8a` |

### 2.3 Hypothesis 4 Audit: Protobuf / Boost / Abseil Symbol Collisions with MapLibre & Mobile SDKs

- **Hypothesis 4**: Linking `Valhalla` (which bundles `protobuf-lite`, `abseil`, `boost`, `lz4`) into iOS/Android alongside `MapLibre Native` or other SDKs (e.g., Firebase/Crashlytics/gRPC) causes duplicate symbol linker errors or silent ODR crashes.
- **Empirical Result**:
  - **MapLibre Native** uses header-only `mbgl-vendor-boost` and `mbgl-vendor-protozero` (zero `libprotobuf` dependency), so MapLibre itself does not collide on Protobuf.
  - **HOWEVER**, upstream `valhalla-wrapper.xcframework` ships a **static archive (`libvalhalla_all.a`)** exporting **`23,338` global symbols** (`2,320` Protobuf, `1,897` Abseil, `2,733` Boost, `103` LZ4). If TraVerse ever links another static SDK using a different `protobuf` or `abseil` version (e.g., Firebase, Sentry/gRPC, or a future C++ module), static linking `libvalhalla_all.a` directly **will** collide.
  - **Verified Fix**: Compiling our thin C-ABI facade as an **embedded dynamic framework** (`TraVerseRoutingCore.framework` inside `.xcframework`) with `-fvisibility=hidden -Wl,-dead_strip -Wl,-exported_symbols_list` reduced exported symbols from **`23,338` → `6`** (`0` Protobuf/Abseil/Boost/LZ4 symbols verified via `nm -gU`) AND simultaneously shrank the iOS `arm64` binary to **`6.61 MiB` stripped / `1.62 MiB` gzipped**. On Android, adding a 4-line linker `--version-script` (`{ global: tv_router_*; Java_*; local: *; };`) eliminates even the 10 weak Boost RTTI symbols.

---

## 3. Empirical `Region Pack` Size, Memory (`mmap` vs. LRU) & Latency Benchmarks (`T-2`, H1, H3)

All graph builds and runtime benchmarks were executed locally on native `linux/arm64` inside `ghcr.io/gis-ops/docker-valhalla/valhalla:latest` (`valhalla 3.5.1`) using in-process `valhalla.Actor` (direct C++ `valhalla::tyr::actor_t`, zero HTTP overhead) against two real Geofabrik OSM extracts downloaded on `2026-12-06`:
- **Geography 1 (Tier-1 Western Europe)**: **Berlin** (`berlin-latest.osm.pbf`, `95.8 MiB`, ~3.8M metro, dense cycleways/sidewalks/surfaces).
- **Geography 2 (Eastern Europe / Caucasus, `E-3`)**: **Georgia** (`georgia-latest.osm.pbf`, `98.4 MiB`, 69,700 km² entire country covering Tbilisi 1.2M metro + Batumi + Kutaisi + mountain passes, sparse OSM bicycle tags).

### 3.1 `Region Pack` Graph Size: Multimodal vs. TraVerse Bicycle-Only

TraVerse bicycle-only flags passed to `valhalla_build_config`:
`--mjolnir-include-driving False --mjolnir-include-pedestrian False --mjolnir-include-driveways False --mjolnir-shortcuts False --mjolnir-include-bicycle True` (no `admin.sqlite`, `tz_world.sqlite`, or `landmarks.sqlite` required for offline cycling).

| Region (Input `.osm.pbf`) | Graph Variant | Build Time (8 threads) | `.gph` Tiles | Uncompressed `tiles.tar` (On-Device `mmap`) | `.tar.gz` (`-6`) | **`.tar.zst` (`-15`, R2 Download)** | Savings vs. Multimodal |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **Berlin** (`95.8 MiB` PBF) | Multimodal (default) | `137 s` | `9` | `153.59 MiB` (`161.1 MB`) | `49.57 MiB` | `46.57 MiB` | Baseline |
| **Berlin** (`95.8 MiB` PBF) | **Bicycle-Only** | `127 s` | `9` | **`63.73 MiB`** (`66.8 MB`) | `21.79 MiB` | **`20.71 MiB`** | **`-58.5%` disk / `-55.5%` download** |
| **Georgia** (`98.4 MiB` PBF) | Multimodal (default) | `32 s` | `376` | `119.89 MiB` (`125.7 MB`) | `47.08 MiB` | `44.72 MiB` | Baseline |
| **Georgia** (`98.4 MiB` PBF) | **Bicycle-Only** | `32 s` | `359` | **`105.54 MiB`** (`110.7 MB`) | `42.01 MiB` | **`39.95 MiB`** | **`-12.0%` disk / `-10.7%` download** |

> **Key Finding (`T-6` Onboarding Download Budget)**: Pruning pedestrian sidewalks, driving-only motorways, private driveways, and auto hierarchy shortcuts removes **58.5%** of the routing graph in dense European metros! Combined with a `~120–200 MiB` regional `.pmtiles` basemap + `~2–4 MiB` rideable H3 Res 10 Hex index, a complete metro `Region Pack` stays well under `150–250 MiB` on LTE (`~21 MiB` for Valhalla routing alone).

### 3.2 Peak RAM / RSS: `mmap_tar` vs. `loose_lru64` (Hypothesis 1)

Measured directly via Linux `/proc/self/status` and `/proc/self/smaps_rollup` in isolated worker subprocesses (`scripts/benchmark_inprocess.py`). Because `pyvalhalla`'s C++ `route()` binding does not release the Python GIL, the 3-Actor concurrency stress test uses **3 true OS-parallel worker processes synchronized with `multiprocessing.Barrier(3)`** (holding all 3 live Actors simultaneously during the `smaps_rollup` snapshot). Baseline Python + `libvalhalla` overhead before `Actor` init was `VmRSS = 55.4 MiB` (`RssAnon = 21.0 MiB`, `RssFile = 34.4 MiB`). Table reports **incremental deltas above baseline** (and combined 3-process `PSS` + aggregate dirty `ΔAnon`):

| Region & Storage Mode | After Init (`ΔRSS` / `ΔAnon`) | After Cold 1st `Quest` (`ΔRSS` / `ΔAnon`) | After 80+ Warm `Quest`s, 1 Actor (`ΔRSS` / `ΔAnon` / `ΔFile`) | True OS-Parallel 3 Actors (`ΣΔAnon` / `ΣPSS` / Max Route ms) | OOM Risk (`< 300–500 MB`) |
| --- | --- | --- | --- | --- | --- |
| **Berlin — `mmap_tar` (Recommended)** | `+13.3` / `+12.6 MiB` | `+37.4` / `+22.5 MiB` | **`+54.0 MiB`** (`+26.2` dirty anon / `+27.9` reclaimable file) | **`+65.3 MiB` `ΣΔAnon`** / `165.8 MiB` `ΣPSS` (`41.1 ms`) | **SAFE (shared `mmap` page cache)** |
| **Berlin — `loose_lru64` (64 MB cap)** | `+5.1` / `+4.5 MiB` | `+65.2` / `+62.7 MiB` | `+75.1 MiB` (**`+72.6` dirty anon** / `+2.5` file) | **`+179.7 MiB` `ΣΔAnon`** / `264.7 MiB` `ΣPSS` (`52.4 ms`) | Higher dirty heap (**2.75× worse**) |
| **Georgia — `mmap_tar` (Recommended)** | `+13.3` / `+12.6 MiB` | `+31.5` / `+19.5 MiB` | **`+38.3 MiB`** (`+22.6` dirty anon / `+15.6` reclaimable file) | **`+61.7 MiB` `ΣΔAnon`** / `155.8 MiB` `ΣPSS` (`40.9 ms`) | **SAFE (only active tiles faulted in!)** |
| **Georgia — `loose_lru64` (64 MB cap)** | `+5.1` / `+4.5 MiB` | `+37.4` / `+34.9 MiB` | `+40.6 MiB` (`+38.1` dirty anon / `+2.5` file) | **`+107.9 MiB` `ΣΔAnon`** / `192.9 MiB` `ΣPSS` (`46.9 ms`) | 1.75× more dirty heap |

**Hypothesis 1 Verdict (REFUTED for `mmap_tar`)**: `mmap` of a `64–106 MiB` `Region Pack` does **not** trigger OOM spikes. Because the OS kernel pages in only touched 4 KB slices of `tiles.tar` into clean reclaimable `RssFile` (which iOS Jetsam and Android `lmkd` can evict cleanly without killing the app), TraVerse's true dirty anonymous heap (`RssAnon`) stays at **`~23–26 MiB`** with 1 serialized Actor — and even with **3 simultaneously executing OS-parallel Actors**, aggregate dirty heap stays at **`+61.7–65.3 MiB`** (`155.8–165.8 MiB` combined `PSS` including 3 full Python runtimes). By contrast, unpacking loose `.gph` tiles into `tile_dir` forces `libvalhalla` to heap-allocate tile buffers (`+72.6 MiB` for 1 Actor, **`+179.7 MiB`** dirty anon across 3 parallel Actors in Berlin — **2.75× worse**). **Decision**: Mandate `mmap_tar` + 1 serialized Actor.

### 3.3 Cold, Warm & Full End-to-End 3-`Quest` Pipeline Latency (vs. `< 500 ms` Target)

Measured in-process on `mmap_tar` bicycle-only graphs (20 warm iterations per single query; 10 iterations each for both **3× routing-only** and **full end-to-end 3-`Quest` pipeline** = `locate` safety snaps on frontier waypoints + `route` + `trace_attributes` post-route edge audit for all 3 `Quest`s):

| Region (`mmap_tar`) | Actor Init | Cold 1st `Quest` | Loop `Quest` 1 (`p50` / `p95`) | `A→B` `Quest` (`p50` / `p95`) | Off-Route Recalc (`p50` / `p95`) | 3-`Quest` Routing-Only (`p50` / `p95`) | **Full E2E 3-`Quest` (`locate`+`route`+`trace_attr`, `p50` / `p95`)** | Est. Budget Android E2E (4× `[estimate]`) |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| **Berlin** (`63.7 MiB`) | `3.40 ms` | `67.85 ms` | `12.71` / `13.32 ms` (`10.8 km`) | `11.06` / `12.21 ms` (`11.1 km`) | `13.30` / `15.36 ms` (`5.5 km`) | `33.29` / `33.67 ms` | **`46.40` / `47.18 ms`** | `~185–190 ms` (`< 500 ms`) |
| **Georgia** (`105.5 MiB`) | `2.56 ms` | `53.61 ms` | `9.42` / `10.05 ms` (`20.8 km`) | `6.40` / `7.54 ms` (`9.4 km`) | `6.56` / `7.67 ms` (`11.8 km`) | `28.77` / `28.89 ms` | **`41.55` / `41.70 ms`** | `~166–167 ms` (`< 500 ms`) |

> **Candidate-Sweep Latency Note**: Running the full `locate` + `route` + `trace_attributes` pipeline sequentially for all 3 `Quest`s on a single serialized Actor takes **`41.6–47.2 ms`** (**10–12× faster** than `< 500 ms`; `~166–190 ms` scaled 4× for budget Android). In production, early-exiting on the first candidate that passes the `≤ 20%` gate (retaining 2–3 fallback bearings only when a candidate fails — adding `~15 ms` host / `~60 ms` budget Android per retry) keeps even multi-candidate Quest generation comfortably inside the `< 500 ms` budget without multi-Actor RAM overhead.

### 3.4 Hypothesis 3 Audit: Edge of `Region Pack` Boundary Behavior (`E-1`)

| Boundary Scenario | Result Without `search_cutoff` (Default 35 km) | Result With `search_cutoff: 500` (m) | Crashes |
| --- | --- | --- | --- |
| **Berlin → Outside Brandenburg** (`22 km` past NE edge) | **BUG CAUGHT**: Silently snapped target 22 km back onto Berlin border and routed `18.43 km`! | **FIXED**: Clean HTTP 400 / `valhalla_exception_t` error `171` (`No suitable edges near location`) in `< 1 ms` | **`0`** |
| **Both points outside extract** (Munich on Berlin pack; Yerevan on Georgia pack) | Clean error `171` (`No suitable edges near location`) in `0.13–0.20 ms` | Clean error `171` | **`0`** |
| **Tbilisi → Yerevan across Georgia border** | Clean error `171` (`No suitable edges near location`) in `1.14 ms` | Clean error `171` | **`0`** |
| **Near SW Berlin border (Spandau → Potsdam edge)** | Routed cleanly (`23.06 km` in `15.19 ms`) inside pack | Routed cleanly | **`0`** |

**Hypothesis 3 Verdict**: C++ `Valhalla` never crashed or segfaulted on missing boundary tiles (`tile_url` unset → `tile_getter = nullptr` → `GraphReader::GetGraphTile` returns `nullptr` safely). However, our adversarial test uncovered a **real silent-snapping UX bug** when `search_cutoff` is omitted. **Mandate**: Every `Geo / Routing / Recording Core` request must inject `search_cutoff: 500` (500 m) per location, and the R2 `Region Pack` slicer (`ADR-002`) must include a **`15–20 km` `overlap buffer`** (`E-1`) so `Rider`s near administrative borders seamlessly route across edges.

---

## 4. Strict Cycling Costing, Smart Frontier Corridor & Audit of 9 `.gpx` `Quest` Routes (`T-3` & `E-3`)

### 4.1 Strict `Bike`-Type Costing Profiles (`City`, `Road`, `Gravel`)

Mapped automatically from the `Rider`'s active `Bike` in TraVerse:

| Parameter (`costing_options.bicycle`) | `City` (`hybrid`) | `Road` (`road`) | `Gravel` (`cross`) | Purpose & Safety Guard |
| --- | --- | --- | --- | --- |
| `bicycle_type` | `"hybrid"` | `"road"` | `"cross"` | Sets Valhalla base surface-tolerance table |
| `cycling_speed` (km/h) | `17.0` | `25.0` | `20.0` | Realistic ETA for 15–30 min `Quest` sizing |
| `use_roads` (`0.0–1.0`) | `0.10` | `0.35` | `0.08` | Strongly prefers dedicated cycleways/quiet streets on City & Gravel |
| `use_hills` (`0.0–1.0`) | `0.25` | `0.45` | `0.55` | Protects casual City riders from steep climbs |
| `avoid_bad_surfaces` (`0.0–1.0`) | `0.65` | **`1.00`** | `0.15` | Hard-forbids unpaved tracks on `Road` (`surface <= minimal_surface_penalized_`) |
| `use_ferry` (`0.0–1.0`) | **`0.00`** | **`0.00`** | **`0.00`** | Disables surprise paid/scheduled ferries |
| `use_living_streets` (`0.0–1.0`) | `0.85` | `0.40` | `0.70` | Favors traffic-calmed streets in cities |
| `private_access_penalty` (s) | **`4500.0`** | **`4500.0`** | **`4500.0`** | 75-min penalty blocks private courtyards/yards |
| `gate_penalty` (s) | `1800.0` | `1800.0` | `1200.0` | Avoids locked park/estate gates |
| `alley_penalty` (s) | `600.0` | `900.0` | `300.0` | Avoids service alleys & dead-end yards |
| `maneuver_penalty` (s) | `15.0` | `20.0` | `15.0` | Smooths turn-by-turn flow |
| `steps_factor` *(Valhalla 3.9+ / `valhalla-mobile 0.6.6`)* | **`50.0`** | **`50.0`** | **`50.0`** | 6.25× stronger staircase penalty than default `8.0` (verified in Valhalla 3.9 `src/sif/bicyclecost.cc`) |

### 4.2 Smart Frontier Corridor Algorithm (Solving the "Donut Problem")

Implemented and tested in [`scripts/generate_and_audit_quests.py`](./artifacts/valhalla-spike/scripts/generate_and_audit_quests.py) over real Uber **H3 Res 10** (`h3` `4.5.1`):
1. Model the `Rider`'s explored `Territory` around home as a solid Res 10 `grid_disk` ("donut" of radius `6–10` H3 rings = `1.0–1.6 km`, `127–331` already-explored `Hex`es).
2. Enumerate unexplored candidate `Hex`es on a frontier `grid_ring` beyond the donut (`15–20` rings = `2.3–3.2 km`), grouped into 3 angular sectors (`bearing - 32°`, `bearing`, `bearing + 32°`).
3. **Pre-Routing Waypoint Safety Gate (`locate`)**: Snap each candidate `Hex` centroid via Valhalla `locate` (`verbose: true`, `max_snap_m = 250 m`) and **reject** any `Hex` whose nearest edge has `classification` in `motorway`/`trunk`, `use` in `steps`/`ferry`/`alley`/`driveway`/`parking_aisle`, `edge.sac_scale != "none"` (string enum directly on `edge` in Valhalla `DirectedEdge::json()`), `deadend == true`, `not_thru == true`, `destination_only == true`, unprotected high-speed `primary` (`speed_limit >= 60 km/h` or untagged `>= 3` lanes), or unpaved surface (for `Road`).
4. **Candidate Loop Selection (`~40–60 ms` total on-device)**: Evaluate 4 frontier bearing/waypoint configurations (`Origin (break) → 2–3 frontier WPs (through, radius=200m) → Origin (break)` with `search_cutoff: 500` on every location) and select the loop minimizing combined road hazards + dead-end backtracking + U-turns.
5. Audit every traversed edge via `trace_attributes` (`edge_walk`) using vehicular **`edge.speed_limit`** and **`edge.lane_count`** (not bicycle costing `edge.speed`), measure bidirectional dead-end backtracking (`compute_backtrack_km`), and count exact newly unlocked **H3 Res 10 `Hex`es** (interpolating the decoded polyline6 every `35 m` and subtracting the explored donut).

### 4.3 Automated OSM Edge Safety & Dead-End Backtracking Audit Across 9 Validated `.gpx` Routes (Berlin & Tbilisi)

Full machine-readable report: [`audit_report.json`](./artifacts/valhalla-spike/audit_report.json) (regression-tested by [`scripts/test_quest_auditor.py`](./artifacts/valhalla-spike/scripts/test_quest_auditor.py)). All 9 `.gpx` files validated as well-formed GPX 1.1 XML (`0` `NaN`s, `>= 20` trackpoints, `>= 6.6 km`).

**Combined Problematic Classification (Checked Against `T-3` `≤ 20%` Kill Criterion)**:
- **Hard Hazard (`≤ 5%` sub-gate)**: unprotected `motorway`/`trunk` (no separated cycleway), `steps`, `ferry`, `sac_scale > 0`, or `impassable` surface.
- **Road-Attribute Problematic**: Hard Hazard + unprotected `primary` road with vehicular **`edge.speed_limit >= 60 km/h`** (or untagged `lane_count >= 3`) + `alley`/`driveway`/`parking_aisle` + unpaved surfaces on `Road` profile.
- **Dead-End / Same-Way Bidirectional Backtracking (`backtrack_pct`)**: Distance along the geometry traversed in both directions on the **same OSM graph `way_id`** (heading diff `>= 145°` within `22 m`), avoiding false positives on distinct parallel divided cycleways or opposite canal paths. `Total Problematic %` computes the exact segment-level **union** (`road_hazard ∪ backtrack`, using decoded `trace_attributes` response `shape` + `begin_shape_index`/`end_shape_index`) so hazardous dead-end spurs are never double-counted.

| # | Route `.gpx` File | Region (`E-3`) | Profile / Type | Dist / ETA | New H3 Res 10 `Hex`es | Hard Hazard % | Road-Attr Prob % | Backtrack % | **Total Problematic % (Union)** | Naive Control % | Cycle-Friendly Infra % | U-Turns | Kill Gate (`≤ 20%`) |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | [`01_berlin_city_donut_loop.gpx`](./artifacts/valhalla-spike/routes/01_berlin_city_donut_loop.gpx) | Berlin (DE) | `City` / Donut Loop | `7.13 km` / `30.1m` | **`+36` / `61`** | `0.00%` | `0.00%` | `0.00%` | **`0.00%`** | `0.00%` | `44.0%` | `0` | **PASS** |
| 2 | [`02_berlin_road_explorer_loop.gpx`](./artifacts/valhalla-spike/routes/02_berlin_road_explorer_loop.gpx) | Berlin (DE) | `Road` / Loop (near A100) | `8.19 km` / `24.5m` | **`+49` / `74`** | `0.00%` | `0.00%` | `0.00%` | **`0.00%`** | `0.00%` | `63.1%` | `0` | **PASS** |
| 3 | [`03_berlin_gravel_forest_loop.gpx`](./artifacts/valhalla-spike/routes/03_berlin_gravel_forest_loop.gpx) | Berlin (DE) | `Gravel` / Grunewald | `14.78 km` / `51.1m` | **`+99` / `126`** | `0.00%` | `0.00%` | `10.82%` | **`10.82%`** | `10.82%` | `46.2%` | `0` | **PASS** |
| 4 | [`04_berlin_city_a_to_b.gpx`](./artifacts/valhalla-spike/routes/04_berlin_city_a_to_b.gpx) | Berlin (DE) | `City` / `A→B` | `6.68 km` / `29.0m` | **`+68` / `68`** | `0.00%` | `0.00%` | `0.00%` | **`0.00%`** | `0.00%` | `95.2%` | `0` | **PASS** |
| 5 | [`05_berlin_city_offroute_recalc.gpx`](./artifacts/valhalla-spike/routes/05_berlin_city_offroute_recalc.gpx) | Berlin (DE) | `City` / Off-Route Recalc | `7.30 km` / `29.2m` | **`+54` / `69`** | `0.00%` | `0.00%` | `0.00%` | **`0.00%`** | `0.00%` | `74.9%` | `0` | **PASS** |
| 6 | [`06_tbilisi_city_donut_loop.gpx`](./artifacts/valhalla-spike/routes/06_tbilisi_city_donut_loop.gpx) | Tbilisi (GE) | `City` / Donut Loop | `9.07 km` / `35.0m` | **`+44` / `71`** | `0.00%` | `2.49%` | `6.46%` | **`8.95%`** | `8.95%` | `28.9%` | `2` | **PASS** |
| 7 | [`07_tbilisi_road_valley_loop.gpx`](./artifacts/valhalla-spike/routes/07_tbilisi_road_valley_loop.gpx) | Tbilisi (GE) | `Road` / Valley Loop | `14.85 km` / `38.4m` | **`+97` / `122`** | `1.18%` *(176m E117 trunk)* | `9.10%` *(+70 km/h primary)* | `1.21%` | **`10.31%`** | `16.33%` | `15.4%` | `0` | **PASS** |
| 8 | [`08_tbilisi_gravel_hills_loop.gpx`](./artifacts/valhalla-spike/routes/08_tbilisi_gravel_hills_loop.gpx) | Tbilisi (GE) | `Gravel` / Lisi Hills | `8.65 km` / `33.6m` | **`+46` / `67`** | `0.72%` *(62m `sac_scale=2`)* | `0.72%` | `14.45%` *(valley stem)* | **`15.17%`** | `15.17%` | `10.4%` | `0` | **PASS** |
| 9 | [`09_tbilisi_city_a_to_b_recalc.gpx`](./artifacts/valhalla-spike/routes/09_tbilisi_city_a_to_b_recalc.gpx) | Tbilisi (GE) | `City` / `A→B` + Recalc | `13.24 km` / `49.0m` | **`+88` / `114`** | `0.00%` | `5.28%` *(70 km/h primary)* | `0.33%` | **`5.60%`** | `7.15%` | `6.9%` | `0` | **PASS** |
| — | **9-Route Average** | **2 Geographies** | **3 `Bike` Profiles** | **`9.99 km`** | **`+64.6` new `Hex`es** | **`0.21%`** | **`1.95%`** | **`3.70%`** | **`5.65%`** | **`6.49%`** | **`42.8%`** *(DE: 64.7% / GE: 15.4%)* | **`0.22`** | **9 / 9 PASS (Berlin 5/5, Tbilisi 4/4)** |

### 4.4 Adversarial Hypothesis 2 Findings & Required Production Mitigations

Testing both contrasting geographies and our explicit adversarial trunk-corridor probe (`h2_tbilisi_trunk_corridor`) surfaced **three concrete cycling edge cases** that directly inform `ADR-002`:
1. **Unprotected `highway=trunk` & `70 km/h` `primary` Arterials in Non-Western OSM (`E-3`)**: In Berlin, `A100` (`highway=motorway`) was 100% excluded automatically (`0.00%` road-attribute hazards across all 5 Berlin routes). In Tbilisi, however, OSM tags `Marshal Gelovani Ave (E 117)` as `highway=trunk` without `bicycle=no` and several multi-lane urban arteries as `highway=primary` with `maxspeed=70` and `cycle_lane=none`. Our adversarial probe directly targeting that corridor hit **`24.3%` problematic (`620 m` unprotected `trunk` + `1,532 m` `70 km/h` `primary`)** under both naive and stock JSON costing (since Valhalla's runtime JSON costing has no hard `disallow_trunk` or `max_road_speed_limit` toggle).
   - **Production Fix (`ADR-002`)**: Customize Valhalla's `graph.lua` during R2 `Region Pack` generation to strip `bike_access` on `highway=trunk` edges lacking `bicycle=yes|designated` or `cycleway=*` and heavily penalize `maxspeed >= 60 km/h` roads without bike lanes, **and** run an on-device post-route `trace_attributes` safety gate (`< 5 ms`, reading `edge.speed_limit` — NOT bicycle `edge.speed`!).
2. **Dead-End Backtracking in Mountainous / Canal-Divided Geography**: Measuring same-`way_id` bidirectional backtracking directly inside the kill gate caught that single-shot naive frontier loops backtracked up to `31.6%` in Grunewald forest (`03`). Adding our 4-candidate Smart Frontier selector + rejecting `deadend`/`not_thru` edges in `locate` + distinguishing distinct parallel divided cycleways (`way_id` check) cut Grunewald backtracking to `10.8%` (`PASS`) and Lisi Hills to `14.5%` (`15.2%` union, `PASS` — structural valley-stem overlap where only one paved road climbs the ridge).
   - **Production Fix**: For hilly/valley topography, expand candidate search across 8 compass sectors (still `< 100 ms` total on-device!) and automatically drop any candidate exceeding `15%` backtrack before presenting the 3 `Quest` cards to the `Rider`.
3. **Human Field-Test Gate Still Applies**: Automated OSM edge + backtracking audits clear the engineering pre-gate (`5.65%` avg union vs `≤ 20%`, `0.21%` hard hazard, `9/9 PASS`), but cannot detect unmapped construction or stale surface tags. Riding 5–10 exported `.gpx` loops outdoors remains the final product sign-off for `T-3`.

---

## 5. Unit-Cost Model (1K / 10K / 100K MAU): On-Device `v1.0` vs. `D-15` 1-Server Fallback

### 5.1 Explicit Usage & Infrastructure Assumptions

Aligned with [`docs/research/tech/maps-routing-unit-economics.md`](./maps-routing-unit-economics.md) and [`docs/product/03-monetization-and-unit-economics.md`](../../product/03-monetization-and-unit-economics.md):
- **Routing demand (`[assumption]`)**: `8` `Route`/`Quest` generations per MAU/month (`8K` @ 1K, `80K` @ 10K, `800K` @ 100K MAU).
- **Incremental `Region Pack` storage for bicycle-only `Valhalla` on Cloudflare R2 (`[estimate]`)**: `1,000` global regional metro/state bicycle-only `.tar.zst` packs averaging `~35 MiB` each = **`35 GB`** extra R2 storage (`35 GB × $0.015/GB-mo = $0.53/mo`!). Because Cloudflare R2 charges **`$0.00/GB` egress** ([Cloudflare R2 Pricing](https://developers.cloudflare.com/r2/pricing/), accessed `2026-12-06`), distributing `20–40 MiB` bicycle-only routing packs alongside PMTiles adds **`$0.00`** bandwidth cost at every scale!
- **Monthly Region Pack rebuild compute (`[estimate]`)**: Ephemeral hourly Hetzner `AX42` (`€0.1586/hr` × `~10 hrs/mo` ≈ `$1.75/mo`) for bicycle-only planet tile refresh + `pmtiles` sync (already budgeted inside the `$5.00/mo` refresh allocation in `maps-routing-unit-economics.md`).
- **EUR/USD rate (`[assumption]`)**: `€1.00 = $1.10 USD`.

### 5.2 Monthly Routing Infrastructure Cost Comparison (1K / 10K / 100K MAU)

| Routing Architecture | 1K MAU (`$/MAU`) | 10K MAU (`$/MAU`) | 100K MAU (`$/MAU`) | Full Offline Rerouting? | Ops Burden | Line-Item Formula (Primary Sources Verified `2026-12-06`) |
| --- | --- | --- | --- | --- | --- | --- |
| **Option A — 100% On-Device C++ `Valhalla` on R2 *(Recommended `v1.0`)*** | **`$0.53`** (`$0.0005`) *(Total Solo MVP w/ PMTiles: `$16.00`)* | **`$0.53`** (`$0.0001`) *(Total Solo MVP: `$16.00`)* | **`$0.53`** (`$0.00001`) *(Total Solo MVP: `$25.86`)* | **100% True Offline** (zero cell signal needed for Quests & rerouting) | **Zero live servers** (static R2 only) | `35 GB` bicycle-only `.tar.zst` packs on R2 (`$0.015/GB-mo`) + `$0` egress + `$0` compute (`valhalla` runs on Rider's CPU). ([R2 Pricing](https://developers.cloudflare.com/r2/pricing/)) |
| **Option B — `D-15` 1-Server Self-Hosted Hetzner `Valhalla` Fallback** | `$33.54` (`$0.0335`) *(regional `CPX32`)* | `$108.90` (`$0.0109`) *(1× `AX42` planet)* | `$217.80` (`$0.0022`) *(2× `AX42` planet HA)* | **No** (pre-cached Routes only; off-route rerouting fails in forest/roaming) | **High for solo MVP** (24/7 uptime, TLS, monitoring, OOM/DDoS, tile hot-swap) | Hetzner `CPX32` (`€30.49/mo`), `AX42` `64 GB` NVMe (`€99/mo` + `€49` setup). ([Hetzner Cloud](https://www.hetzner.com/cloud/regular-performance/), [Hetzner AX](https://www.hetzner.com/dedicated-rootserver/matrix-ax/)) |
| **Option C — Stadia Maps Hosted `Valhalla` API** | `$20.00` (`$0.0200`) | `$38.00` (`$0.0038`) | `$250.00` (`$0.0025`) | **No** (online-only; `100 MB` cache cap; no custom `graph.lua`) | Low | `20` credits/route: Starter `$20` (`1M` cr) → `+$0.03/1K` → Pro `$250` (`25M` cr). ([Stadia Pricing](https://stadiamaps.com/pricing/)) |

> **Financial Takeaway**: Choosing On-Device `Valhalla` saves **`$108–$217/month`** vs. Hetzner servers AND eliminates 100% of live backend DevOps/on-call risk for solo `v1.0`, while delivering **true offline off-route rerouting** — a flagship differentiator over Komoot/Strava/Fog of World.

---

## 6. Trade-Off Matrix & Mobile Stack Compatibility for `ADR-001`

### 6.1 Routing Architecture Trade-Off Matrix

| Criterion | On-Device C++ `Valhalla` (Recommended) | `D-15` 1-Server Hetzner Fallback |
| --- | --- | --- |
| **100K MAU Routing Cost** | **`$0.53/mo`** (`$0` egress on R2) | `$217.80/mo` (2× `AX42` HA) |
| **True Offline `Quest` + Off-Route Recalc** | **Full** (works in forests, mountains, airplane mode) | **None** (cached Routes only) |
| **iOS & Android Parity** | **Identical** (shared C++20 `Valhalla` + C-ABI) | Identical (HTTP JSON) |
| **App Store / Play Binary Overhead** | **`+1.62 MiB` iOS / `+2.35 MiB` Android** (compressed) | `+0 MiB` |
| **Engineering & CI Complexity** | Moderate initial C-ABI + CI artifact pipeline (`~32m` rare rebuild), **zero** runtime ops | Low app code, **permanent** 24/7 server/infra ops + single-point-of-failure risk |
| **Vendor Lock-In** | **None** (MIT C++ + ODbL OSM + S3-compatible R2) | Low (self-hosted container) |

### 6.2 Mobile Stack Compatibility Matrix for `ADR-001` (C-ABI `Valhalla` + Custom GPU `Fog of War`)

Evaluating how cleanly each candidate stack integrates our autonomous C-ABI **`Geo / Routing / Recording Core`** (`Valhalla` + `H3` + WAL GPS) alongside **`Map & Fog Engine`** (`MapLibre Native` + Metal/Vulkan offscreen `Fog of War` shader, `T-4`):

| Candidate Stack (`ADR-001`) | C-ABI `Valhalla` Integration Mechanism | Marshalling & 16 MB Thread Ergonomics | Binary / Runtime Overhead | `MapLibre Native` + Custom Metal/Vulkan GPU `Fog of War` (`T-4`) | Reusable Internal SDK Fit (`PRD §7.3`) | Overall Fit for TraVerse |
| --- | --- | --- | --- | --- | --- | --- |
| **1. Native Swift (iOS) + Kotlin (Android)** *(with shared C++/Rust `Geo Core`)* | **Direct**: Swift imports C header via `XCFramework` modulemap; Kotlin via thin JNI (`< 120` LoC) or UniFFI | **Best**: zero bridge serialization overhead; direct Metal/Vulkan + native `CoreLocation`/`ForegroundService` + `HealthKit` | **Lowest** (`~8–10 MiB` total w/ MapLibre + Valhalla) | **Best (1st-class)**: Direct `MLNCustomStyleLayer` (Metal) & Android Vulkan/GLES custom layer — zero platform-view texture copy penalty | **Strongest** for native SDK reuse, **but** duplicates UI & ViewModel code across 2 platforms (`~1.6–1.8×` UI effort) | **High** *(best technical ceiling, highest solo UI cost)* |
| **2. Kotlin Multiplatform (KMP) + Native UI (SwiftUI / Compose)** *(or Compose Multiplatform)* | **Strong**: Native `cinterop` on iOS (`XCFramework`) + JNI on Android; shared Kotlin `Domain Core` + `Geo Core` facade | **Excellent**: shared Kotlin Coroutines calling C-ABI directly on background dispatchers; zero JS/Dart bridge | **Low** (`~10–13 MiB`) | **Best (1st-class)**: Native SwiftUI + Compose host native `MapLibre` Metal/Vulkan directly | **Excellent**: clean Gradle/SPM module boundaries, zero duplicated domain logic, 100% native GPS/HealthKit | **Top Contender** *(especially if SwiftUI + Compose UI is acceptable)* |
| **3. Flutter (`dart:ffi` + `ffigen`)** | **Very Good**: Direct zero-copy C-ABI calls via `dart:ffi` (`DynamicLibrary.open` on Android `.so` & iOS dynamic `.framework`!) | **Very Good**: Run C-ABI calls in a Dart `Isolate` (or C-side worker thread + `NativeCallable.listener` async callback) — zero JSON bridge penalty vs Platform Channels | Moderate (`+6–8 MiB` Flutter engine on top of Valhalla/MapLibre) | **Medium Risk (`T-4` watch)**: `maplibre_gl` / `maplibre` embeds native `MapLibre` via `PlatformView` (`UiKitView`/`AndroidView`); custom Metal/Vulkan `Fog of War` shader MUST live inside native iOS/Android `Map & Fog Engine` plugin, adding PlatformView compositing overhead to verify at 60fps | **Good**: single Dart UI codebase + native C-ABI `Geo Core` + native `Map & Fog Engine` plugin | **Strong Contender** *(fastest single-codebase UI, requires `T-4` 60fps PlatformView check in `ADR-002`)* |
| **4. React Native (New Architecture — JSI / Nitro Modules)** | **Good (via C++ JSI / Nitro)**: Direct C++ calls from JS via `TurboModules` / `NitroModules` without legacy async JSON bridge | **Good**, but adds C++ JSI glue + Hermes GC boundary + Obj-C++/JNI boilerplate for background GPS & HealthKit | Moderate (`+6–10 MiB` RN/Hermes) | **Medium-High Friction**: `@maplibre/maplibre-react-native` wraps native views; custom Metal/Vulkan Fog shader + 1Hz background GPS + HealthKit still require writing full native Swift/Kotlin modules anyway | **Moderate**: heavier glue tax across JS ↔ C++ ↔ Swift/Kotlin | **Lower Fit** *(3-language tax: TS + C++ + Swift/Kotlin)* |

> **Input to `ADR-001`**: Because our C-ABI `Valhalla` dynamic framework (`TraVerseRoutingCore.xcframework` + `libtraverse_routing_core.so`) exports **6 pure C symbols** with zero third-party symbol leakage, it is **100% stack-agnostic** and plugs cleanly into **Flutter (`dart:ffi`)**, **KMP (`cinterop` + JNI)**, **Native Swift/Kotlin**, and **React Native (JSI/Nitro)**. The decisive tie-breaker for `ADR-001` is therefore **NOT Valhalla** (risk retired!), but **`T-4` (60fps Metal/Vulkan GPU `Fog of War` inside MapLibre)** + **`T-1` (background GPS / HealthKit)** + solo cross-platform UI velocity.

---

## 7. Draft Public C-ABI Contract: Autonomous `Geo / Routing / Recording Core`

Designed as a **standalone, UI-agnostic, TraVerse-domain-agnostic** reusable C11 ABI (`geo_routing_core.h`) per `PRD §7.3`. No `Rider`, `Quest`, `Achievement`, or UI types leak into this boundary; higher layers compose `Quest` logic on top.

```c
/* geo_routing_core.h — Public C11 ABI (Draft for ADR-001 / ADR-002)
 *
 * Threading & Stack Contract:
 *  - Every tv_router_t handle internally serializes calls onto a dedicated worker
 *    thread configured with a 16 MB stack (avoiding mobile 1 MB stack overflows
 *    during deep map-matching recursion) and zero C++ exceptions ever cross the ABI.
 *  - All returned char* buffers are heap-allocated UTF-8 JSON/GPX strings owned by
 *    the caller and MUST be released via tv_core_string_free().
 *  - All internal Valhalla / Boost / Protobuf / Abseil / LZ4 symbols are hidden.
 */
#ifndef GEO_ROUTING_CORE_H
#define GEO_ROUTING_CORE_H

#include <stddef.h>
#include <stdint.h>

#if defined(__GNUC__) || defined(__clang__)
#define TV_CORE_EXPORT __attribute__((visibility("default")))
#else
#define TV_CORE_EXPORT
#endif

#ifdef __cplusplus
extern "C" {
#endif

typedef struct tv_router tv_router_t;

typedef enum tv_status {
    TV_OK                     = 0,
    TV_ERR_INVALID_ARG        = 1,
    TV_ERR_CONFIG_LOAD        = 2,
    TV_ERR_PACK_NOT_FOUND     = 3,
    TV_ERR_OUT_OF_REGION      = 171, /* Maps cleanly to Valhalla 171 (search_cutoff miss) */
    TV_ERR_NO_PATH            = 442, /* Maps cleanly to Valhalla 442 (disconnected graph) */
    TV_ERR_OOM                = 500,
    TV_ERR_INTERNAL           = 999
} tv_status_t;

typedef struct tv_router_config {
    const char* tiles_tar_path;        /* Required: uncompressed tiles.tar for mmap */
    uint32_t    default_search_cutoff_m; /* Recommended: 500 m (prevents silent border snap) */
    uint32_t    worker_stack_bytes;    /* Recommended: 16 * 1024 * 1024 (16 MiB) */
    uint8_t     enable_elevation;      /* 0 = off in v1.0, 1 = optional elevation dir */
    const char* elevation_dir_path;    /* Nullable */
} tv_router_config_t;

typedef struct tv_result {
    tv_status_t status;
    int32_t     engine_code;           /* Raw Valhalla error_code when status != TV_OK */
    char*       payload_utf8;          /* JSON/GPX result or error message; free with tv_core_string_free */
    size_t      payload_len;
} tv_result_t;

/* Lifecycle */
TV_CORE_EXPORT tv_status_t tv_router_open(const tv_router_config_t* cfg,
                                          tv_router_t** out_handle,
                                          char** out_error_utf8);
TV_CORE_EXPORT void        tv_router_close(tv_router_t* handle);

/* Core Synchronous Routing & Geospatial Primitives (safe to invoke from any host thread) */
TV_CORE_EXPORT tv_result_t tv_router_route(tv_router_t* handle, const char* request_json_utf8);
TV_CORE_EXPORT tv_result_t tv_router_locate(tv_router_t* handle, const char* request_json_utf8);
TV_CORE_EXPORT tv_result_t tv_router_trace_attributes(tv_router_t* handle, const char* request_json_utf8);
TV_CORE_EXPORT tv_result_t tv_router_trace_route(tv_router_t* handle, const char* request_json_utf8);
TV_CORE_EXPORT tv_result_t tv_router_isochrone(tv_router_t* handle, const char* request_json_utf8);

/* Deterministic Memory Reclamation & Diagnostics */
TV_CORE_EXPORT void        tv_core_result_free(tv_result_t* result);
TV_CORE_EXPORT void        tv_core_string_free(char* str);
TV_CORE_EXPORT const char* tv_core_version(void);

#ifdef __cplusplus
}
#endif

#endif /* GEO_ROUTING_CORE_H */
```

---

## 8. Primary Sources & Artifacts Inventory

### 8.1 Primary Sources (All Verified `2026-12-06`)
1. **Valhalla Routing Engine (`3.9.3`)**: [Releases](https://github.com/valhalla/valhalla/releases/tag/3.9.3), [CMakeLists.txt](https://github.com/valhalla/valhalla/blob/master/CMakeLists.txt), [Bicycle Costing (`src/sif/bicyclecost.cc`)](https://github.com/valhalla/valhalla/blob/master/src/sif/bicyclecost.cc), [Config Schema (`scripts/valhalla_build_config`)](https://github.com/valhalla/valhalla/blob/master/scripts/valhalla_build_config), [Turn-by-Turn API Reference](https://valhalla.github.io/valhalla/api/turn-by-turn/api-reference/).
2. **Valhalla Mobile (`0.6.6`, MIT)**: [Repository](https://github.com/Rallista/valhalla-mobile), [Release `0.6.6`](https://github.com/Rallista/valhalla-mobile/releases/tag/0.6.6), [Architecture Docs](https://github.com/Rallista/valhalla-mobile/blob/main/docs/src/architecture.md), [16 MB Stack Issue #89](https://github.com/Rallista/valhalla-mobile/issues/89), [Android CI Run `46900750297`](https://github.com/Rallista/valhalla-mobile/actions/runs/46900750297), [iOS CI Run `46900749966`](https://github.com/Rallista/valhalla-mobile/actions/runs/46900749966), [Maven Central `0.6.6`](https://repo1.maven.org/maven2/io/github/rallista/valhalla-mobile/0.6.6/).
3. **Ferrostar (`0.60.0`)**: [Releases](https://github.com/stadiamaps/ferrostar/releases/tag/0.60.0).
4. **MapLibre Native**: [CMakeLists.txt](https://github.com/maplibre/maplibre-native/blob/main/CMakeLists.txt).
5. **OSM Extracts (Geofabrik)**: [Berlin](https://download.geofabrik.de/europe/germany/berlin-latest.osm.pbf), [Georgia](https://download.geofabrik.de/europe/georgia-latest.osm.pbf).
6. **Infrastructure Pricing**: [Cloudflare R2](https://developers.cloudflare.com/r2/pricing/), [Hetzner Cloud](https://www.hetzner.com/cloud/regular-performance/), [Hetzner AX Dedicated](https://www.hetzner.com/dedicated-rootserver/matrix-ax/), [Stadia Maps Pricing](https://stadiamaps.com/pricing/).

### 8.2 Repository Artifacts (Lightweight Text & Scripts Only — Zero Binaries in Git)
- [`artifacts/valhalla-spike/README.md`](./artifacts/valhalla-spike/README.md) — full step-by-step reproduction guide.
- [`artifacts/valhalla-spike/audit_report.json`](./artifacts/valhalla-spike/audit_report.json) — machine-readable edge-by-edge OSM audit for all 9 routes + adversarial probes.
- [`artifacts/valhalla-spike/routes/`](./artifacts/valhalla-spike/routes/) — 9 validated GPX 1.1 files (`01`–`05` Berlin, `06`–`09` Tbilisi).
- [`artifacts/valhalla-spike/scripts/`](./artifacts/valhalla-spike/scripts/) — `build_graphs.sh`, `benchmark_inprocess.py`, `generate_and_audit_quests.py`, `test_quest_auditor.py`, `render_previews.py`.
