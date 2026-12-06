# `offline-routing-core`

Autonomous C++20 / C11 ABI SDK for on-device Valhalla 3.9+ bicycle routing
(`mmap` `tiles.tar`, dedicated 16 MB stack worker thread, `search_cutoff: 500`,
`steps_factor: 50.0`) and deterministic multi-pack tar assembly (`active_tiles_<sha256[:12]>.tar`).

- **Pure routing engine**: zero H3 spatial indexing and zero fog rendering dependencies.
- **Dual-mode CMake**: builds standalone (`TRAVERSE_UNIFIED_BUILD=OFF`) or as an `OBJECT` library (`traverse_offline_routing_obj`) for unified host linking (`TRAVERSE_UNIFIED_BUILD=ON`).

## Standalone Build & Smoke Test

```bash
cmake -S . -B build -DTRAVERSE_UNIFIED_BUILD=OFF
cmake --build build
ctest --test-dir build --output-on-failure
```

## SwiftPM Verification (macOS / iOS)

```bash
swift test
```
