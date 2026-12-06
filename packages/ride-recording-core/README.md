# `ride-recording-core`

Autonomous C++20 / C11 ABI SDK for durable 1Hz append-only GPS WAL recording,
segment anomaly classification, clean-room FIT/GPX/TCX/ZIP parsing, Uber H3 v4
spatial indexing & delta-varint+zstd encoding, and geometric circle clipping.

- **Zero routing engine dependency**: compiles cleanly without Valhalla, Boost, or Protobuf.
- **Dual-mode CMake**: builds standalone (`TRAVERSE_UNIFIED_BUILD=OFF`) or as an `OBJECT` library (`traverse_ride_recording_obj`) for unified host linking (`TRAVERSE_UNIFIED_BUILD=ON`).
- **SwiftPM & Gradle**: root `Package.swift` (source distribution) and standalone `settings.gradle.kts` with `NativeLoader` indirection.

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
