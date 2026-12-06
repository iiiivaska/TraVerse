# `map-fog-engine` (`B1-split`)

Autonomous MapLibre Native + Fog of War rendering SDK combining:

1. **`fog-prep`** (`C++20 / C11 ABI`, `tv_fog_*`): worker-thread double-buffered CPU viewport culling and LOD emitting flat POD `tv_fog_geometry_t` buffers.
2. **iOS / macOS (`ios/`, SwiftPM root `Package.swift`)**: `CFogPrep` + `MapFogEngine` Swift wrapper (Metal `MLNCustomStyleLayer` host in Track 2).
3. **Android (`android/`)**: `org.maplibre.gl:android-sdk-opengl:13.8.0` + isolated `libtraverse_mapfog_gl.so` compiled with NDK r28 `c++_static` and 16 KB `PT_LOAD` alignment.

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
