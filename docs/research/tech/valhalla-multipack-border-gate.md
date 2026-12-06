# Technical Gate Spike: Valhalla Multi-Pack Tile-Grid Concatenation & Cross-Border Off-Route Recalculation (`ADR-002` Pre-Code Gate 2)

- **Driving Issue**: [#35](https://github.com/iiiivaska/TraVerse/issues/35) (Part of [#22](https://github.com/iiiivaska/TraVerse/issues/22))
- **Unblocks**: Production Cloudflare R2 `Region Pack` pipeline (`pipelines/region-pack-builder/`) and on-device multi-pack routing runtime (`packages/geo-routing-core`), closing the mandatory **Multi-Pack Border Routing (`E-1`)** Pre-Publication / Pre-Code Gate from [`ADR-002`](../../adr/002-map-fog-engine-and-region-pack-pipeline.md) (§2.3, §4)
- **Status**: **PASS — Gate Cleared** (9/9 automated empirical assertions green, exit code `0`)
- **Measurement & Primary-Source Verification Date**: `2026-12-06`
- **Local Testbed**: Apple Silicon (`arm64`, macOS 27.0), Docker 29.4.0 (`linux/arm64`), `ghcr.io/gis-ops/docker-valhalla/valhalla:latest` (`valhalla 3.5.1` in-process C++ `valhalla.Actor`), upstream `valhalla/valhalla` `3.9.3` & `3.5.1` C++ source audited directly, `zstd` (`-15`), `osmium` (PBF splitting for C2).
- **Reproducible Artifacts**: [`docs/research/tech/artifacts/valhalla-multipack-gate/`](./artifacts/valhalla-multipack-gate/) (`multipack_assembler.py`, `run_gate_experiments.py`, `prepare_datasets.sh`, `split_pbf_for_c2.py`, `test_multipack_assembler.py`, `gate_results.json` — zero `.pbf`/`.tar` binaries in Git).

---

## 1. Executive Verdict & Unblocked Decision

### 1.1 Question & Unblocked Decisions

> **Question**: How can a single serialized on-device C++ `Valhalla Actor` load `2+` installed canonical tile-grid `Region Pack`s (`ADR-002` §2.3) while preserving `mmap` memory efficiency (`AVERAGE_MM_TILE_SIZE = 1024 B`), zero `SIGBUS` during mid-`Ride` pack updates, zero silent border snaps (`search_cutoff: 500`), and `< 500 ms` cross-border `Quest` + off-route recalculation latency — and what hard invariants must `pipelines/region-pack-builder/` enforce?

### 1.2 Verdict: **GO — Deterministic On-Device Tar Concatenation with Unified `index.bin` + Versioned Atomic Swap (`active_tiles_<hash>.tar`)**

1. **Selected Multi-Pack Mount Mechanism (`packages/geo-routing-core`)**:
   - Upstream `Valhalla` (`3.5.1` and `3.9.3`) has **no native multi-extract config**: `GraphReader` accepts exactly one `mjolnir.tile_extract` path and forces `tile_dir_ = ""` whenever `tile_extract` is populated ([`src/baldr/graphreader.cc:500-501`](https://github.com/valhalla/valhalla/blob/3.9.3/src/baldr/graphreader.cc)).
   - We therefore lock **deterministic on-device tar assembly (`assemble_combined_tar`)**: when installed `Region Pack`s change, `packages/geo-routing-core` streams all installed packs' `.gph` tiles into **one immutable, 512-byte-aligned POSIX `ustar` archive** (`active_tiles_<sha256[:12]>.tar`) with **one unified `index.bin` (`<QII`, 16 B/tile) as member #0**, deduplicating shared Level 0/1 ancestor tiles by canonical `GraphId` with mandatory **SHA-256 byte-equality verification**, then swaps an atomic `active_version` pointer while keeping any active `Ride`'s `mmap` FD pinned to its previous version.
   - **Why NOT `symlinked_tile_dir` + LRU**: In Berlin (`63.7 MiB`), `symlinked_tile_dir_lru64` consumed **`+76.36 MiB` dirty anonymous heap (`ΔRssAnon`) vs `+27.82 MiB` for `combined_mmap_indexed` (2.74× worse)** because loose files charge `AVERAGE_TILE_SIZE = 2 MiB` heap buffers instead of `AVERAGE_MM_TILE_SIZE = 1024 B` page-cache pointers. In Georgia (`359` tiles), `combined_mmap_indexed` also cut `Actor` init latency **2.8×** (`1.92 ms` vs `5.35 ms`) and avoided `+8.73 MiB` of upfront `RssFile` header-scan paging vs index-less tar (`combined_mmap_noindex`).
2. **Three Critical Hidden Traps Caught & Retired Empirically**:
   - **Trap 1 — `index.bin` Short-Circuit (`C4` / Hypothesis 3)**: Raw `cat pack_a.tar pack_b.tar` on `valhalla_build_extract` archives **silently drops 100% of Pack B** (`tile count: 287` instead of `359`!) because `midgard::tar` / `load_tiles` bails immediately upon reading Pack A's member #0 `index.bin`. Individual R2 packs MUST ship index-less POSIX `ustar` archives (or have `index.bin` stripped) and the device assembler MUST generate ONE fresh unified `index.bin`.
   - **Trap 2 — Silent 7.8–19.4 km Route Teleportation Across Independent Builds (`C2` / Hypothesis 1)**: Even with a **`4.1 km` OSM PBF overlap buffer** across a zero-shared-tile Level 0/1/2 seam (`lon = 44.0°`), stitching two independently built `valhalla_build_tiles` graphs returned **HTTP 200 OK with `7.83–19.42 km` straight-line teleport jumps on `6/6` cross-border routes** (and `14.57 km` teleportation on a forced Berlin merge) due to divergent local `GraphId` node indices on cross-tile `DirectedEdge::endnode()` pointers. This proves ironclad that `pipelines/region-pack-builder/` **MUST slice all packs from a single unified continental/global `valhalla_build_tiles` build sharing a `graph_epoch_id`**.
   - **Trap 3 — Level 0/1 Ancestor Hierarchy (`Exp A` & `C1`)**: Omitting covering Level 0 (`4°`) / Level 1 (`1°`) ancestor tiles from a pack caused **`+34.5%` to `+51.3%` arterial detours** in Berlin (`14.65 km → 22.17 km`). Conversely, including read-only covering L0/L1 ancestors in each pack causes **zero location-snap leakage** into un-installed neighbor packs (`6/6` clean Valhalla error `171` in `0.54–2.96 ms`!) because upstream `loki::Search` **only** searches Level 2 (`0.25°`) spatial bins ([`src/loki/search.cc:137,268`](https://github.com/valhalla/valhalla/blob/3.9.3/src/loki/search.cc)).

### 1.3 Gate Summary Scorecard

| Gate Check (`ADR-002` §2.3 & §4 / Issue #35) | Acceptance Threshold | Empirical Result (`2026-12-06`) | Verdict |
| --- | --- | --- | --- |
| **Exp A: Multi-Pack `mmap` Assembly & RSS** | Preserves `mmap` (`1024 B`/tile), fast assembly | Berlin: `73.3 ms` assembly, `1.17 ms` init, `+27.82 MiB` `ΔAnon` (`2.74×` less than `tile_dir`). Georgia (359 tiles): `112.7 ms` assembly, `1.92 ms` init, `+22.79 MiB` `ΔAnon` | **PASS** |
| **Exp B: Berlin Cross-Border (`lat = 52.50°`, L2 seam)** | `≥ 5` routes + `≥ 5` off-route, `0` crashes, `0` silent snaps, `< 500 ms` | **6/6** cross-border (`p50 5.54 / p95 12.14 ms`), **6/6** off-route (`p50 4.24 / p95 5.56 ms`), `0.000 km` delta vs monolith, `0` crashes, `0` silent snaps | **PASS** |
| **Exp B: Georgia Cross-Border (`lon = 44.0°`, L0/L1/L2 seam)** | `≥ 5` routes + `≥ 5` off-route, `0` crashes, `0` silent snaps, `< 500 ms` | **6/6** cross-border (`p50 3.56 / p95 8.79 ms`), **6/6** off-route (`p50 2.50 / p95 4.68 ms`), `0.000 km` delta vs monolith, `0` crashes, `0` silent snaps | **PASS** |
| **Exp B: Georgia L1 Seam (`lon = 45.0°`, shared L0 only)** | Valid cross-border routing | **3/3** routes (`p50 19.08 / p95 20.97 ms`), `0.000 km` delta vs monolith | **PASS** |
| **Exp C1: Only Pack A Installed (`search_cutoff: 500`)** | Predictable error, `0` crashes, `0` silent snaps | Clean Valhalla error **`171`** in `0.03–2.96 ms` across **all 3 seam topologies** (`0` L0/L1 snap leakage); control without cutoff silently snapped **`9.75 km`** back to border | **PASS** |
| **Exp C2 (H1): Independent Builds vs Unified Graph** | Prove cross-tile `GraphId` contract | **6/6** Georgia routes hit silent **`7.83–19.42 km` teleport jumps**; Berlin SHA-256 epoch guard blocked merge (`EpochMismatchError`), forced merge diverged up to **`14.57 km`** | **PASS** *(Contract Proven)* |
| **Exp C3 (H2): `mmap` / `SIGBUS` & Active `Ride` Pinning** | Prove `SIGBUS` hazard & atomic swap safety | In-place truncate killed child with **`SIGBUS` (`-7`)**; versioned `active_tiles_<ver>.tar` + unlink while pinned passed **`10/10` v1 + `10/10` v2** same-process interleaved routes with **`0` `SIGBUS`** | **PASS** |
| **Exp C4 (H3): Tar Alignment / `index.bin` / Checksum** | Prove tar invariants & `0` corrupt blocks | Naive `cat` dropped all 72 Pack B tiles; unaligned tail threw `invalid archive size`; corrupt checksum logged `2 corrupt blocks`; `assemble_combined_tar()` loaded `359/359` tiles with **`0` corrupt blocks** | **PASS** |

---

## 2. Primary-Source Valhalla Internals Audit (`3.5.1` & `3.9.3`)

Direct inspection of `ghcr.io/gis-ops/docker-valhalla/valhalla:latest` (`/usr/local/include/valhalla/midgard/sequence.h`, `/usr/local/bin/valhalla_build_extract`) and upstream `valhalla/valhalla` `3.9.3` ([`src/baldr/graphreader.cc`](https://github.com/valhalla/valhalla/blob/3.9.3/src/baldr/graphreader.cc), [`src/baldr/tilehierarchy.cc`](https://github.com/valhalla/valhalla/blob/3.9.3/src/baldr/tilehierarchy.cc), [`src/loki/search.cc`](https://github.com/valhalla/valhalla/blob/3.9.3/src/loki/search.cc), accessed `2026-12-06`) establishes six hard runtime constraints:

1. **Single Tile Source per `GraphReader` (No Multi-Extract Config)**:
   - `GraphReader::GraphReader` instantiates `tile_extract_(new tile_extract_t(pt, traffic_readonly))` and sets `tile_dir_(tile_extract_->tiles.empty() ? pt.get<std::string>("tile_dir", "") : "")` (`src/baldr/graphreader.cc:500-501`).
   - Implication: `tile_extract` and `tile_dir` are **mutually exclusive**, and `mjolnir.tile_extract` takes a single file path. However, `tile_extract_` is **per-`GraphReader` (`std::shared_ptr`), NOT a process-wide static singleton** — allowing two `Actor` instances (`v1` pinned for an active `Ride`, `v2` mounted on a newly assembled pack set) to coexist cleanly in the same process (empirically verified in C3).
2. **`mmap` Cache Accounting (`AVERAGE_MM_TILE_SIZE = 1024 B`)**:
   - `midgard::tar` maps the entire `.tar` read-only via `mm.map(tar_file, s.st_size, POSIX_MADV_NORMAL, true)` after enforcing `(s.st_size > 0) && (s.st_size % 512 == 0)` (`valhalla/midgard/sequence.h:678-685`).
   - `GraphReader::GetGraphTile` constructs `TarballGraphMemory` views directly over the `mmap` address space and inserts tiles into `cache_` charged at **`AVERAGE_MM_TILE_SIZE = 1024 B`** vs **`AVERAGE_TILE_SIZE = 2,097,152 B` (2 MiB)** for loose `tile_dir` files (`src/baldr/graphreader.cc:24-25`).
3. **`index.bin` Fast-Path & Short-Circuit Behavior**:
   - `valhalla_build_extract` writes member #0 named `"index.bin"` containing packed 16-byte little-endian `tile_index_entry` structs (`<QII`: `uint64_t offset`, `uint32_t tile_id` where `tile_id = (tile_index << 3) | level`, `uint32_t size`).
   - When `load_tiles()` (`3.9.3`, `src/baldr/graphreader.cc:50-65`) or `midgard::tar` (`3.5.1`, `sequence.h:711-717`) encounters `"index.bin"`, it populates `tiles` from `tar.mm.get() + entry.offset` and **immediately returns (`return false` / `return`) without scanning subsequent tar members**. In `3.9.3`, encountering an `"index.bin"` mid-archive even executes `tiles.clear()`, wiping previously scanned tiles!
   - Implication: Concatenated multi-pack tars MUST strip all per-pack `index.bin` members and prepend **one unified `index.bin`** at byte `0` with recomputed 64-bit offsets.
4. **Canonical Global Tile Hierarchy (`TileHierarchy::levels()`)**:
   - Fixed world-wide grid over `(-180, -90)` to `(180, 90)` (`src/baldr/tilehierarchy.cc`):
     - **Level 0 (`4°`)**: Highways (`Motorway`, `Trunk`, `Primary`)
     - **Level 1 (`1°`)**: Arterials (`Secondary`, `Tertiary`)
     - **Level 2 (`0.25°`)**: Local roads (`Unclassified`, `Residential`, `ServiceOther`, cycleways, paths)
5. **`loki::Search` Spatial Binning Lives Strictly on Level 2 (`0.25°`)**:
   - Both `make_binner()` and tile lookup in `src/loki/search.cc:137,268` hardcode `TileHierarchy::levels().back()` (Level 2, `5×5` spatial bins per `0.25°` tile).
   - Implication: Higher-level roads (L0/L1) are **never** snapped to directly by `loki::Search` — they are only reached via upward `NodeTransition` edges from Level 2 tiles! Therefore, shipping shared covering L0/L1 ancestor tiles inside a pack never leaks location snaps into an un-installed neighboring pack's Level 2 footprint.
6. **Cross-Tile `GraphId` Coupling (`DirectedEdge::endnode()`)**:
   - Every cross-tile `DirectedEdge` embeds the exact `(level, tileid, local_node_index)` of its destination node in the adjacent tile. Because `valhalla_build_tiles` assigns `local_node_index` sequentially based on the full set of ways/nodes present during that build run, two independent builds over different OSM extracts (even with a multi-kilometer PBF overlap buffer) assign **different local node indices** to identical physical intersections — causing silent pointer corruption when tiles from two builds are mixed.

---

## 3. Empirical Results (Live Valhalla 3.5.1 in Docker)

All measurements below come verbatim from [`gate_results.json`](./artifacts/valhalla-multipack-gate/gate_results.json) produced by `run_gate_experiments.py` against real Geofabrik extracts (**Berlin** `95.8 MiB` PBF and **Georgia** `98.4 MiB` PBF, bicycle-only pruned graphs matching Issue [#25](./valhalla-on-device-spike.md)).

### 3.1 Experiment A: Single-Graph Slicing across 3 Hierarchy Topologies & Mount-Mode Benchmarks

We tested all three possible canonical tile-grid seam topologies:

| Topology / Dataset | Seam Boundary | Pack A Tiles (`L0 / L1 / L2`) | Pack B Tiles (`L0 / L1 / L2`) | Shared Ancestors (Deduplicated) | Combined Tar Size (`512 B` aligned) | Assembly Time (`indexed` / `noindex`) | `.tar.zst (-15)` Pack A+B Download / Stream Decompress *(host `zstd`)* |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **1. Berlin (`lat = 52.50°`)** *(L2 `0.25°` seam, shared L0+L1)* | Cuts central Berlin (Kreuzberg ↔ Mitte) | `6` (`1 / 1 / 4`, `36.06 MiB`) | `5` (`1 / 1 / 3`, `36.89 MiB`) | **`2`** (`0/003/198.gph`, `1/051/313.gph`) | `63.72 MiB` (`9` tiles) | **`73.3 ms`** / `52.2 ms` | `23.78 MiB` / **`59.4 ms`** |
| **2. Georgia (`lon = 45.0°`)** *(L1 `1°` seam, shared L0 only)* | Tbilisi (`44–45°`) ↔ Kakheti (`45–46°`) | `321` (`8 / 12 / 301`, `89.55 MiB`) | `40` (`2 / 3 / 35`, `17.07 MiB`) | **`2`** (`0/002/936.gph`, `0/003/026.gph`) | `105.20 MiB` (`359` tiles) | **`123.9 ms`** / — | — |
| **3. Georgia (`lon = 44.0°`)** *(Full L0+L1+L2 disjoint seam)* | West Georgia/Kareli ↔ East Georgia/Gori | `287` (`6 / 10 / 271`, `54.80 MiB`) | `72` (`2 / 5 / 65`, `50.40 MiB`) | **`0`** *(100% strictly disjoint)* | `105.20 MiB` (`359` tiles) | **`112.7 ms`** / `84.8 ms` | `39.93 MiB` / **`88.8 ms`** |

#### Isolated Subprocess Mount-Mode Benchmark (`combined_mmap_indexed` vs. `combined_mmap_noindex` vs. `symlinked_tile_dir_lru64`)

Measured in fresh spawned subprocesses via `/proc/self/status` and `/proc/self/smaps_rollup` after cold 1st route + 30 warm cross-border routes:

| Dataset & Mount Mode | Assembly / Setup | Actor Init | Cold 1st Route | Warm `p50` / `p95` | **Dirty Heap `ΔRssAnon`** | Reclaimable `ΔRssFile` | Total `ΔVmRSS` | Peak `PSS` |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| **Berlin — `combined_mmap_indexed` *(Selected)*** | `73.3 ms` | **`1.17 ms`** | **`33.50 ms`** | **`5.82` / `13.24 ms`** | **`+27.82 MiB`** | `+30.15 MiB` | `+57.98 MiB` | `97.79 MiB` |
| **Berlin — `combined_mmap_noindex`** | `52.2 ms` | `1.21 ms` | `35.34 ms` | `5.81` / `12.80 ms` | `+27.77 MiB` | `+30.32 MiB` | `+58.09 MiB` | `97.90 MiB` |
| **Berlin — `symlinked_tile_dir_lru64`** | `2.35 ms` | `0.94 ms` | `40.90 ms` | `5.60` / `12.43 ms` | **`+76.36 MiB`** *(**2.74× worse!**)* | `+2.48 MiB` | `+78.84 MiB` | `118.65 MiB` |
| **Georgia 44° — `combined_mmap_indexed` *(Selected)*** | `112.7 ms` | **`1.92 ms`** | `28.02 ms` | **`3.81` / `9.24 ms`** | **`+22.79 MiB`** | **`+12.38 MiB`** | `+35.16 MiB` | `73.72 MiB` |
| **Georgia 44° — `combined_mmap_noindex`** | `84.8 ms` | `5.35 ms` *(**2.8× slower**)* | `28.05 ms` | `3.64` / `8.83 ms` | `+22.80 MiB` | `+21.11 MiB` *(+8.7 MiB header scan)* | `+43.91 MiB` | `82.47 MiB` |
| **Georgia 44° — `symlinked_tile_dir_lru64`** | `29.9 ms` | `2.17 ms` | `31.94 ms` | `4.18` / `10.35 ms` | `+29.82 MiB` *(+31% worse)* | `+2.48 MiB` | `+32.30 MiB` | `70.86 MiB` |

> **Level 0/1 Hierarchy Necessity Proof (Berlin Pack B Standalone)**: Removing covering L0 (`0/003/198.gph`) and L1 (`1/051/313.gph`) from Pack B (leaving only Level 2 tiles) broke arterial connectivity and caused massive cycling detours on intra-Pack-B routes: `north_02_charlottenburg_to_lichtenberg` jumped from **`14.654 km` → `22.169 km` (`+51.3%`)** and `north_03_tiergarten_to_prenzlauerberg` jumped from **`6.931 km` → `9.322 km` (`+34.5%`)**. Every `Region Pack` MUST include its covering L0/L1 ancestor tiles.

### 3.2 Experiment B: Cross-Border `Quest` & Off-Route Recalculation (`search_cutoff: 500`, `steps_factor: 50.0`)

Every route was verified against the monolithic unified `tiles.tar` (`delta_vs_unified_km`), decoded from `polyline6` to prove genuine seam crossing, and checked for snap distance `≤ 500 m` on both endpoints (10 warm iterations each):

| Seam & Workload | Passed / Total | Crashes | Silent Snaps (`> 500 m`) | Max Delta vs. Monolith | Warm `p50` | **Warm `p95` (`< 500 ms` Gate)** | Est. Budget Android `p95` (`4×` `[estimate]`) |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **Berlin `lat = 52.50°` — Cross-Border (A→B, B→A, 2×-crossing Loop)** | **`6 / 6`** | **`0`** | **`0`** *(max snap `30.0 m`)* | **`0.000 km`** | `5.54 ms` | **`12.14 ms`** | `~49 ms` (**10.3× margin**) |
| **Berlin `lat = 52.50°` — Off-Route Recalc (3 South + 3 North near seam)** | **`6 / 6`** | **`0`** | **`0`** *(max snap `43.3 m`)* | **`0.000 km`** | `4.24 ms` | **`5.56 ms`** | `~22 ms` (**22.5× margin**) |
| **Georgia `lon = 44.0°` — Cross-Border (A→B, B→A, 2×-crossing Loop)** | **`6 / 6`** | **`0`** | **`0`** *(max snap `80.7 m`)* | **`0.000 km`** | `3.56 ms` | **`8.79 ms`** | `~35 ms` (**14.2× margin**) |
| **Georgia `lon = 44.0°` — Off-Route Recalc (3 West + 3 East near seam)** | **`6 / 6`** | **`0`** | **`0`** *(max snap `282.9 m`)* | **`0.000 km`** | `2.50 ms` | **`4.68 ms`** | `~19 ms` (**26.7× margin**) |
| **Georgia `lon = 45.0°` — Cross-Border (`L1` seam, shared `L0`)** | **`3 / 3`** | **`0`** | **`0`** *(max snap `26.4 m`)* | **`0.000 km`** | `19.08 ms` | **`20.97 ms`** | `~84 ms` (**6.0× margin**) |

All **27 / 27** cross-border & off-route trajectories produced **bit-for-bit identical route distances (`0.000 km` delta)** compared to the single monolithic graph!

### 3.3 Experiment C: Negative & Adversarial Bug-Hypothesis Verification

#### C1: Only Pack A Installed (Boundary Isolation & L0/L1 Leakage Audit)

| Topology (Only Pack A Installed) | Scenario | `search_cutoff` | Observed Behavior | Elapsed | Verdict |
| --- | --- | --- | --- | --- | --- |
| **Georgia `lon = 44.0°`** *(disjoint L0/L1/L2)* | Pack A → Pack B (`Kareli → Gori`) | `500 m` | Clean error **`171`** (`No suitable edges near location`) | `0.77 ms` | **PASS** |
| **Georgia `lon = 44.0°`** | Off-route `2.5 km` past seam into Pack B | `500 m` | Clean error **`171`** (`No suitable edges near location`) | `0.24 ms` | **PASS** |
| **Georgia `lon = 44.0°`** | Both endpoints in Pack B | `500 m` | Clean error **`171`** (`No suitable edges near location`) | `0.03 ms` | **PASS** |
| **Georgia `lon = 44.0°`** *(Control)* | Pack A → Pack B **WITHOUT `search_cutoff`** | *omitted (35 km default)* | **Silent snap `9,754 m` (`9.75 km`)** back onto Pack A border (`11.94 km`) | `1.28 ms` | **Confirmed `search_cutoff: 500` Mandatory** |
| **Georgia `lon = 44.0°`** | Strictly inside Pack A near seam (`lon = 43.982°`) | `500 m` | Routed cleanly (`10.852 km`, snap `80.7 m`) | `1.38 ms` | **PASS** |
| **Berlin `lat = 52.50°`** *(shared L0+L1)* | 3 probes into Pack B (`Mitte`, `Pankow`, `Grunewald`) | `500 m` | **3/3 clean error `171`** (`0` L0/L1 snap leakage!) | `0.96–2.96 ms` | **PASS** |
| **Georgia `lon = 45.0°`** *(shared L0)* | 3 probes into Pack B (`Rustavi`, `Sartichala`, `Martkopi`) | `500 m` | **3/3 clean error `171`** (`0` L0 snap leakage!) | `0.54–1.10 ms` | **PASS** |

#### C2 (Hypothesis 1): Two Independent `valhalla_build_tiles` Builds vs. Single Unified Graph

We split both OSM extracts with generous overlap buffers (`georgia_west/east` `±0.05° ≈ 4.1 km` around `lon = 44.0°`; `berlin_south/north` `±0.03° ≈ 3.3 km` around `lat = 52.50°`) so **every road crossing the border existed in both independent builds**, then built each side independently and sliced canonical tiles:

| Independent Build Test | Shared Tiles | Guard Result | Cross-Border Routing Outcome | Max Silent Teleport Jump | Root Cause |
| --- | --- | --- | --- | --- | --- |
| **Georgia `lon = 44.0°`** *(±4.1 km PBF overlap)* | `0` (disjoint L0/L1/L2) | No shared tile to hash-check (requires `graph_epoch_id`!) | **6/6 SILENTLY CORRUPTED (HTTP 200 OK!)** — e.g. `Khashuri→Gori` reported `30.89 km` vs real `51.77 km`; `Kareli→Gori` reported `16.18 km` vs `26.03 km` | **`19,416.4 m` (`19.42 km`)** (`7.83–19.42 km` across all 6 routes; intra-pack controls had `0` jumps!) | Identical tile node/edge counts on L0/L1 (`nodecount_delta=0`), **different SHA-256 bytes** (`46c14a9df619` vs `f691a55d15ac`): cross-tile `DirectedEdge::endnode()` local node index from Build A resolves to an unrelated node in Build B's tile! |
| **Berlin `lat = 52.50°`** *(±3.3 km PBF overlap)* | `2` (`0/003/198.gph`, `1/051/313.gph`) | **BLOCKED** by `EpochMismatchError` (`d50c4fe94a48` vs `db3fa9c8ae0e`) | Forced merge (`verify=False`): **3/13 diverged**, including `Spandau→Pankow` collapsing from **`16.648 km` → `2.083 km` (`-14.565 km` teleport!)** | **`14.57 km` distance collapse** | Shared L0/L1 tile from Build A lacks Build B's `NodeTransition` mapping north of buffer |

> **Ironclad R2 Pipeline Verdict**: Even with a `4 km` OSM overlap buffer and zero shared tiles, independent regional `valhalla_build_tiles` builds cause **catastrophic silent teleportation** on `100%` of cross-border routes. Every set of stitchable `Region Pack`s **MUST** be sliced from a single unified continental/global `valhalla_build_tiles` graph tagged with an immutable `graph_epoch_id`.

#### C3 (Hypothesis 2): `mmap` / `SIGBUS` Safety & Active `Ride` FD Pinning

- **Negative Proof (`in_place_truncate_negative`)**: A child process holding a live `valhalla.Actor` `mmap` over `mutable_inplace.tar` was immediately terminated by the Linux kernel with **`SIGBUS` (`exit_code = -7`)** when the parent simulated an in-place rebuild (`ftruncate(0)`) before routing touched unmapped pages.
- **Positive Proof (`versioned_atomic_swap_positive`)**:
  1. `Actor v1` mounted `active_tiles_ec05e7087a5e.tar` (Pack A only, simulating an active `Ride`).
  2. Mid-`Ride`, `assemble_combined_tar()` built `active_tiles_325122ade2d3.tar.tmp` (Pack A + Pack B), `fsync()`ed, atomically `rename()`d to `active_tiles_325122ade2d3.tar`, atomically swapped `active_version`, and immediately `unlink()`ed `v1` (Unix inode stays alive until `Actor v1` closes its `mmap` FD).
  3. Opening `Actor v2` on `v2` in the **same process** and running 10 interleaved routes on BOTH actors yielded **`10/10` OK on pinned `Actor v1`** (still cleanly returning error `171` on Pack B), **`10/10` OK cross-border on `Actor v2`**, and **`0` `SIGBUS`**.

#### C4 (Hypothesis 3): Tar Header, `index.bin`, and 512-Byte Alignment Hazards

| Test Archive (Georgia `lon = 44.0°`, 287 + 72 = 359 tiles) | Valhalla Log Output | Loaded Tiles | Cross-Border Route | Verdict |
| --- | --- | --- | --- | --- |
| **`naive_cat_with_index.tar`** *(raw `cat` of two `valhalla_build_extract` tars)* | `Tile extract successfully loaded with tile count: 287` | `287 / 359` *(**all 72 Pack B tiles dropped!**)* | **Error `171`** (`No suitable edges near location`) | Hazard Reproduced |
| **`unaligned_tail.tar`** *(+137 bytes, `size % 512 != 0`)* | `[ERROR] ... invalid archive size 57467017 with header size 512` / `Tile extract could not be loaded` | `0 / 359` | **Error `171`** | Hazard Reproduced |
| **`corrupt_header_checksum.tar`** *(1 corrupted ustar header)* | `Tile extract successfully loaded with tile count: 358` / `[WARN] Tile extract had 2 corrupt blocks` | `358 / 359` *(tile silently dropped)* | Routed (`26.034 km`, corrupted tile elsewhere) | Hazard Reproduced |
| **`active_tiles_<ver>.tar`** *(`assemble_combined_tar()`)* | `Tile extract successfully loaded with tile count: 359` *(**`0` corrupt blocks**)* | **`359 / 359`** | **PASS (`26.034 km`, exact match)** | **Verified Clean** |

---

## 4. Architecture & Lifecycle Diagram (`packages/geo-routing-core`)

```mermaid
flowchart TD
    subgraph R2["Cloudflare R2 ($0 Egress) — Single Unified Build Epoch"]
        UNI["Unified Continental/Global valhalla_build_tiles (graph_epoch_id = E1)"]
        UNI --> PA["Pack A: manifest.json + routing.tar.zst (Index-less USTAR: Disjoint L2 + Covering L0/L1)"]
        UNI --> PB["Pack B: manifest.json + routing.tar.zst (Index-less USTAR: Disjoint L2 + Covering L0/L1)"]
    end

    subgraph ASM["On-Device Atomic Tar Assembler (packages/geo-routing-core)"]
        CHK{"Preflight Gate:\n1. pack_a.graph_epoch_id == pack_b.graph_epoch_id\n2. Free disk >= staging + 150 MB WAL reserve"}
        CHK -->|Epoch mismatch| REJECT["Refuse silent cross-epoch stitch;\nprompt stale neighbor refresh"]
        CHK -->|OK| MERGE["Stream Pack A + Pack B .gph tiles:\n- Strip any stale index.bin & EOF trailers\n- Deduplicate shared L0/L1 by GraphId + verify SHA-256\n- Prepend unified index.bin (<QII, 16B/tile) at byte 0\n- Write 512B-aligned USTAR + 1024B EOF"]
        MERGE --> TMP["Write active_tiles_<hash_v2>.tar.tmp -> fsync()"]
        TMP --> REN["Atomic rename() -> active_tiles_<hash_v2>.tar"]
        REN --> PTR["Atomic active_version pointer swap\n(fsync temp + rename + fsync dir)"]
    end

    subgraph RT["Runtime Actor & Active Ride Pinning (Zero SIGBUS)"]
        V1["Active Ride: Actor v1 pinned via mmap FD\nto active_tiles_<hash_v1>.tar (uninterrupted)"]
        V2["New/Idle Actor v2 opens active_tiles_<hash_v2>.tar\n(AVERAGE_MM_TILE_SIZE = 1024 B, search_cutoff = 500)"]
        GC["Deferred GC deletes active_tiles_<hash_v1>.tar\nonly after Actor v1 releases mmap FD"]
    end

    PA --> CHK
    PB --> CHK
    PTR --> V2
    V1 -.->|"Ride completes / Actor reloads"| GC
```

### On-Device Disk Footprint Optimization (Avoiding 2× Permanent Storage)

Naively keeping BOTH uncompressed per-pack `pack_k/tiles.tar` AND `active_tiles_<ver>.tar` doubles flash usage (`2.0×` uncompressed). Instead, `packages/geo-routing-core` uses **Incremental Copy-From-Active + Stream-New-Pack**:
- **Single pack installed (`N = 1`)**: Decompress `pack_1/routing.tar.zst` straight into `active_tiles_<v1>.tar` (with `index.bin`), delete `routing.tar.zst` → **`1.0×` steady-state disk**.
- **Adding Pack `N+1`**: Stream retained tiles of existing packs directly out of `active_tiles_<vN>.tar` (selected via each installed pack's `manifest.json` `valhalla_tile_ids[]`) + stream-decompress ONLY the new `pack_{N+1}/routing.tar.zst` into `active_tiles_<vN+1>.tar.tmp` (takes `~80–150 ms` for `~100 MiB`), swap atomically, then delete `routing.tar.zst` and GC `active_tiles_<vN>.tar` once no `Ride` pins it → **`1.0×` steady-state disk** (peak `2.0×` only transiently during atomic swap, guarded by `ADR-002`'s `ENOSPC` + `150 MB` GPS WAL safety reserve!).
- **Removing a pack**: Copy only the union of `valhalla_tile_ids[]` belonging to remaining packs out of `active_tiles_<vN>.tar` into `active_tiles_<vN+1>.tar.tmp` and swap atomically.

---

## 5. Production Contracts

### 5.1 Contract for `pipelines/region-pack-builder/` (R2 Build Pipeline)

1. **Unified Build Epoch (Mandatory)**: Run `valhalla_build_tiles` once per continental/global build snapshot (bicycle-only pruning + custom `graph.lua` per `ADR-002` §2.3) producing an immutable **`graph_epoch_id`** (e.g., `2026-12-01-eu-v1` + SHA-256 of build config & `graph.lua`). **Never** build adjacent `Region Pack`s from separate `valhalla_build_tiles` invocations.
2. **Canonical Tile-Grid Assignment**:
   - Assign every `Region Pack` a **strictly disjoint set of canonical Level 2 (`0.25°`) tile IDs** (`owned_l2_tile_ids[]`).
   - **Recommended Regional Granularity**: Align regional pack boundaries to **Level 1 (`1.0°`, ~111 × 68–85 km in mid-latitudes)** boundaries wherever practical so adjacent regional packs share **zero** Level 2 AND **zero** Level 1 tiles (sharing at most one `4°` Level 0 highway tile of `~0.6–1.5 MiB`). Sub-1° metro splits (like Berlin's `0.25°` seam) remain 100% supported when needed.
   - Bundle each pack's covering read-only Level 1 and Level 0 ancestor tiles (`ancestor_l0_l1_tile_ids[]`) from the same unified build so every pack routes cleanly standalone without `+34–51%` arterial detours.
3. **Pack Archive & Manifest Schema (`manifest.json`)**:
   - Package `routing.tar.zst` as **index-less POSIX `USTAR_FORMAT` `.tar`** compressed with `zstd -15` (no `index.bin` inside individual pack archives; no PAX extended headers; canonical sorted `(level, tile_id)` order).
   - Required `manifest.json` fields:
     ```json
     {
       "pack_id": "eu-de-berlin-south",
       "pack_version": "2026.12.01",
       "graph_epoch_id": "2026-12-01-eu-bicycle-v1",
       "valhalla_graph_schema_version": "3.9",
       "osm_timestamp": "2026-12-01T00:00:00Z",
       "owned_l2_tile_ids": [820132, 820133, 820134, 820135],
       "ancestor_l0_l1_tile_ids": ["0/003/198", "1/051/313"],
       "ancestor_sha256": {
         "0/003/198.gph": "<sha256>",
         "1/051/313.gph": "<sha256>"
       },
       "routing_tar_zst_bytes": 12450000,
       "routing_tar_uncompressed_bytes": 37816320,
       "routing_tar_zst_sha256": "<sha256>"
     }
     ```
4. **Epoch Coherency Across Monthly Refreshes**: All packs in a connected continent share the same `graph_epoch_id` per release cycle. R2 retains the previous epoch's packs for 30 days so a `Rider` adding a neighbor pack can either fetch the matching-epoch neighbor or trigger a clean batch epoch upgrade of installed adjacent packs.

### 5.2 Contract for `packages/geo-routing-core` (C++20 / C11 ABI)

1. **Deterministic Tar Assembler (`tv_multipack_assemble`)**:
   - Verify `graph_epoch_id` equality across all packs being stitched (plus `ancestor_sha256` byte-equality on any shared L0/L1 tiles); return `TV_ERR_EPOCH_MISMATCH` rather than ever stitching cross-epoch tiles.
   - Preflight disk check: free space `≥ (staging_tar_bytes + 150 MiB GPS_WAL_SAFETY_RESERVE)`.
   - Strip any `index.bin` / EOF trailers from inputs, deduplicate by canonical `(level, tile_id)`, prepend one unified `index.bin` (`<QII`, 16 B/entry) at byte `0`, enforce `(total_bytes % 512) == 0` with standard 1024 B zero EOF trailer, `fsync()`, atomically `rename()` to `active_tiles_<sha256[:12]>.tar`, and atomically swap `active_version` (`fsync` temp + `rename` + `fsync` dir).
2. **Runtime `Valhalla Actor` Configuration**:
   - Mount strictly via `mjolnir.tile_extract = <active_tiles_path>`, `mjolnir.tile_dir = ""`, `mjolnir.use_lru_mem_cache = false` (uses `FlatTileCache` + `AVERAGE_MM_TILE_SIZE = 1024 B` over OS page cache).
   - Inject `search_cutoff: 500` on every location and `steps_factor: 50.0` in `costing_options.bicycle`.
   - Pin the active `Actor`'s `shared_ptr<valhalla::tyr::actor_t>` (and backing `mmap` FD) for the lifetime of an active `Ride`; never overwrite or truncate an active `.tar` path in place; defer unlinking/GC of old `active_tiles_<old>.tar` until the pinned `Actor` is released.

---

## 6. Unit-Cost Impact (1K / 10K / 100K MAU) & Trade-Off Matrix

### 6.1 Unit-Cost Model (Cloudflare R2, Verified `2026-12-06`)

Building on [`valhalla-on-device-spike.md`](./valhalla-on-device-spike.md) §5 and [`ADR-002`](../../adr/002-map-fog-engine-and-region-pack-pipeline.md) §5 ([Cloudflare R2 Pricing](https://developers.cloudflare.com/r2/pricing/): `$0.015/GB-mo` storage, `$0.00/GB` egress, `$0.36/1M` Class B reads; [Hetzner AX42](https://www.hetzner.com/dedicated-rootserver/matrix-ax/): `€0.1586/hr` ephemeral):

- **Assumptions (`[estimate]`)**: `1,000` global canonical tile-grid `Region Pack`s averaging `35 MiB` `.tar.zst` (`35 GB` per epoch), `2` concurrent epochs retained for 30-day seamless neighbor stitching (`70 GB` total R2 storage), `2.5` pack downloads/updates per MAU/month (`2.5K` / `25K` / `250K` Class B reads), monthly unified continental `valhalla_build_tiles` + slicing run (`~10 hrs/mo` on ephemeral Hetzner `AX42`).

| Cost Line Item | 1K MAU | 10K MAU | 100K MAU | Formula / Primary Source |
| --- | --- | --- | --- | --- |
| **R2 Storage (2 Retained Epochs for Safe Stitching)** | `$1.05/mo` | `$1.05/mo` | `$1.05/mo` | `70 GB × $0.015/GB-mo` (vs `$0.53/mo` single epoch) |
| **R2 Egress (Pack Downloads)** | `$0.00/mo` | `$0.00/mo` | `$0.00/mo` | Cloudflare R2 `$0/GB` egress |
| **R2 Class B Requests (Resumable Range Chunks)** | `$0.01/mo` | `$0.09/mo` | `$0.90/mo` | `~10` range reqs/pack × `2.5` packs/MAU (`$0.36/1M`, first `10M` free) |
| **Unified Continental Build Compute (Hetzner `AX42`)** | `$1.75/mo` | `$1.75/mo` | `$1.75/mo` | `10 hrs/mo × €0.1586/hr × $1.10/€` |
| **Total Incremental Multi-Pack Routing Pipeline Cost** | **`$2.81/mo`** | **`$2.89/mo`** | **`$3.70/mo`** | Well inside `ADR-002`'s `$16–$26/mo` total map+routing budget |

### 6.2 Multi-Pack Mount Mechanism Trade-Off Matrix

| Mechanism | `ΔRssAnon` Dirty Heap (Berlin / Georgia) | Actor Init (359 tiles) | Cross-Border Latency (`p95`) | Atomic Mid-`Ride` Swap (`0` `SIGBUS`) | Upstream Fork Burden | Steady-State Disk | Verdict |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **1. Deterministic Tar Concat + Unified `index.bin` *(Selected)*** | **`+27.8` / `+22.8 MiB`** (`mmap` `1024 B`/tile) | **`1.92 ms`** (O(1) page fault) | **`4.7–12.1 ms`** (`0.000 km` delta) | **Native** (`active_tiles_<ver>.tar` + FD pinning) | **Zero** (100% vanilla Valhalla) | **`1.0×`** *(incremental copy-from-active)* | **RECOMMENDED (`v1.0`)** |
| **2. Deterministic Tar Concat without `index.bin`** | `+27.8` / `+22.8 MiB` | `5.35 ms` (`2.8×` slower, `+8.7 MiB` `RssFile`) | `8.8–12.8 ms` | Native | Zero | `1.0×` | Inferior startup & page-fault overhead |
| **3. `symlinked_tile_dir` + LRU (`64 MiB` cap)** | **`+76.4` / `+29.8 MiB`** (**2.74× worse** in metros) | `2.17 ms` | `10.4–12.4 ms` | Hard (hundreds of symlinks, no single atomic file swap) | Zero | `1.0×` | **REJECTED** (OOM risk on 4 GB Android) |
| **4. Fork Valhalla `GraphReader` for Native Multi-`mmap`** | `~+27.8` / `+22.8 MiB` | `~1.5 ms` | `~10–15 ms` | Complex (multi-FD lifecycle inside fork) | **High** (permanent C++ fork maintenance across Valhalla upgrades) | `1.0×` | **REJECTED** (`~100 ms` concat eliminates fork permanently) |

---

## 7. Recommendation & ADR Alignment

This gate **fully retires `E-1` (Multi-Pack Border Routing)** and validates `ADR-002` §2.3 without requiring any changes to the accepted architecture — while adding three concrete implementation requirements directly into the `pipelines/region-pack-builder/` and `packages/geo-routing-core` specs:
1. Enforce a single unified continental/global `valhalla_build_tiles` epoch (`graph_epoch_id`) + shared L0/L1 ancestor SHA-256 verification before stitching.
2. Ship index-less POSIX `ustar` `.tar.zst` per pack (disjoint Level 2 + covering Level 0/1 ancestors) and synthesize one unified `index.bin` at byte `0` inside `active_tiles_<sha256[:12]>.tar` on device.
3. Enforce versioned filenames + atomic `active_version` pointer swap + active `Ride` `mmap` FD pinning (`0` `SIGBUS`) alongside mandatory `search_cutoff: 500` and `steps_factor: 50.0`.
