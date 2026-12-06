# Technical Pre-Code Gate (ADR-002): Android MapLibre Native Vulkan Custom Layer vs. OpenGL ES & AAR Binary Budget

- **Driving Issue**: [#34](https://github.com/iiiivaska/TraVerse/issues/34) (Part of [#22](https://github.com/iiiivaska/TraVerse/issues/22))
- **Unblocks**: Stage 2 Android implementation of `packages/map-fog-engine` ([`ADR-001`](../../adr/001-mobile-stack-and-modular-workspace.md), [`ADR-002`](../../adr/002-map-fog-engine-and-region-pack-pipeline.md) §2.1 & §4)
- **Status**: Complete — primary-source code audit (`maplibre-native` tag `android-v13.8.0`), live Maven Central `.aar` binary measurements, and ELF64 16 KB page-alignment verification
- **Verification Date**: `2026-12-07`
- **Audited Upstream Release**: [`maplibre/maplibre-native`](https://github.com/maplibre/maplibre-native) `android-v13.8.0` (`2026-11-26`; also checked maintenance release `android-v13.5.5`, `2026-12-03`)

---

## 1. Executive Verdict: **`LOCK GLES`** for Android `v1.0`

### 1.1 Question & Unblocked Decision

> **Question**: Should TraVerse Android (`minSdk = 28`, `arm64-v8a`) ship its `packages/map-fog-engine` GPU **`Fog of War`** renderer (half-resolution `R8` offscreen cutout + single fullscreen pass over roads and 3D `fill-extrusion` buildings at `pitch 60°`) on the **Vulkan** `MapLibre Native` artifact (`org.maplibre.gl:android-sdk:13.8.0` / `android-sdk-vulkan:13.8.0`) or on the **single-backend OpenGL ES** artifact (`org.maplibre.gl:android-sdk-opengl:13.8.0`) — given `ADR-002`'s hard ban on dual Vulkan+GLES AAR bloat, Google Play's **16 KB ELF page alignment** mandate, and our `T-4` (`p95 ≤ 16.7 ms` at `pitch 60°`) and `T-2` binary/RAM budgets?

### 1.2 Decision

**Verdict: `LOCK GLES` — Pin Android `v1.0` to `org.maplibre.gl:android-sdk-opengl:13.8.0` (`minSdk = 28`).**

This unambiguously triggers the pre-approved `ADR-002` §2.1 fallback clause (*"If Vulkan custom layers exhibit driver/API gaps, `v1.0` ships the single-backend OpenGL ES (`GLES`) MapLibre Android artifact"*), without altering founder decision `D-46 A` (2.5D tilted camera up to `pitch 60°` + 3D `fill-extrusion` buildings + toggleable hillshade/contours).

- **Adopted Artifact**: `org.maplibre.gl:android-sdk-opengl:13.8.0` (single-backend OpenGL ES 3.0, BSD-2-Clause, `$0` licensing cost across 1K / 10K / 100K MAU).
- **Explicitly Rejected**:
  1. `org.maplibre.gl:android-sdk:13.8.0` and `org.maplibre.gl:android-sdk-vulkan:13.8.0` (byte-identical Vulkan-only artifacts) — **fails the Pre-Code Gate** on C++ Prefab ABI fragility (`vk::detail::DispatchLoaderDynamic&`), missing multi-frame synchronization/deletion APIs for 2-pass offscreen `R8` rendering, and five severe open Android GPU driver/runtime bugs affecting MediaTek Mali, PowerVR, hillshade (`T-4` violation), and `TextureView`.
  2. `org.maplibre.gl:android-sdk-vulkan-opengl:13.8.0` (dual Vulkan + OpenGL ES) — **rejected by `ADR-002` §2.1** (`+12.47 MiB` raw / `+4.36 MiB` compressed `arm64-v8a` bloat; `32.20 MiB` AAR vs `15.15 MiB` for GLES-only; still suffers runtime Vulkan mis-selection crashes on custom ROMs such as `#4771`).

### 1.3 Gate Summary Scorecard

| Gate Criterion | `android-sdk-opengl:13.8.0` *(Locked)* | `android-sdk` / `android-sdk-vulkan:13.8.0` *(Rejected)* | `android-sdk-vulkan-opengl:13.8.0` *(Rejected)* |
| --- | --- | --- | --- |
| **Prefab `CustomLayerHost` ABI Safety** | **PASS**: POD `double` + `std::array<double, 16>` + NDK C ABI `libGLESv3.so` | **FAIL**: Exposes non-ABI-stable `const vk::detail::DispatchLoaderDynamic&` (`Vulkan-Headers` `1.4.352` NOT bundled in `prefab/`) | **FAIL** (inherits Vulkan ABI + doubles maintenance) |
| **2-Pass Half-Res `R8` Cutout (`ADR-002` §2.2)** | **PASS**: Core ES 3.0 `GL_R8` FBO in `preRender()`/`render()`, automatic MapLibre state reset via `setDirtyState()` | **GAP**: `maxFrames = 2` in-flight, but no `currentFrameIndex`, `vk::Queue`, `vk::CommandPool`, or `enqueueDeletion()` exposed; manual clip-space pre-rotation required | **GAP** (requires maintaining 2 separate C++ GPU backends) |
| **Android GPU Stability (Adreno / Mali / PowerVR / Xclipse)** | **PASS (Bounded)**: Longest track record; open bugs limited to ancient Adreno 2xx–4xx VAOs (`#5199`) & legacy `LocationComponent` (`#5114`) | **FAIL**: Active MediaTek Mali crash loops (`#4464`, `#5018`), Mali hillshade pipeline-compile stutter `p95 = 34.3 ms` (`#5191`), PowerVR custom-layer panel corruption (`#4506`), `TextureView` `SIGSEGV` across 250+ devices (`#4911`) | **FAIL** (auto-selects Vulkan on affected devices) |
| **16 KB ELF Page Alignment (`arm64-v8a` & `x86_64`)** | **PASS**: All 3 `PT_LOAD` segments `p_align = 0x4000` (`16384`), `off ≡ vaddr (mod 0x4000)` | **PASS**: All 3 `PT_LOAD` segments `p_align = 0x4000` (`16384`) | **PASS** (both `.so`s `0x4000`) |
| **`arm64-v8a` Binary Footprint** | **BEST**: `10.56 MiB` raw / `3.68 MiB` AAR-zip (`15.15 MiB` total AAR) | `12.47 MiB` raw / `4.36 MiB` AAR-zip (`17.89 MiB` total AAR; `+1.91 MiB` raw) | **FAIL (`ADR-002`)**: `23.03 MiB` raw / `8.04 MiB` AAR-zip (`32.20 MiB` total AAR) |
| **Android API 28+ Device Coverage** | **100%**: No `<uses-feature android.hardware.vulkan.version required="true">` | **Restricted**: Manifest forces Vulkan 1.0.3 (`0x400003`) `required="true"` | 100% manifest, but runtime Vulkan selection crashes on broken ROMs (`#4771`) |

---

## 2. Maven Central Artifact Audit, Exact Byte Sizes & 16 KB ELF Alignment Check

### 2.1 Maven Central Catalog & Version Selection (`org.maplibre.gl`)

Verified live against [`https://repo1.maven.org/maven2/org/maplibre/gl/`](https://repo1.maven.org/maven2/org/maplibre/gl/) and [`platform/android/docs/artifacts.md`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/docs/artifacts.md) (`2026-12-07`):

- Since **`android-v13.0.0`**, the default Maven artifact `org.maplibre.gl:android-sdk` switched its rendering backend from OpenGL ES to **Vulkan** ([`android-v13.0.0` release notes](https://github.com/maplibre/maplibre-native/releases/tag/android-v13.0.0)).
- Latest stable releases as of `2026-12-07`:
  - **`13.8.0`** (`2026-11-26`, [release notes](https://github.com/maplibre/maplibre-native/releases/tag/android-v13.8.0)): Latest stable feature release. Includes `#4868` (unified constant layer depth range), `#4828` (frees CPU vertex/index copies after GPU upload — reduces `T-2` RSS), `#4765` (stops re-uploading `fill` vertices every frame), `#5001`/`#5052`/`#5053` (hillshade/color-relief per-frame perf fixes), `#4688` (smooth non-snapping hillshade pan), and `#4930` (actionable missing `file://`/`asset://` error messages).
  - **`13.5.5`** (`2026-12-03`, [release notes](https://github.com/maplibre/maplibre-native/releases/tag/android-v13.5.5)): Maintenance patch on the `13.5.x` line fixing a Vulkan stale buffer resource bug (`#5190`).
  - Pre-releases `2026.11.2-globe` / `13.7.0-pre-globe.0` are experimental Globe builds (explicitly deferred to `v1.1` per `D-46 A`).
- **Recommendation**: Pin **`13.8.0`** (`org.maplibre.gl:android-sdk-opengl:13.8.0`) for its `#4828` RAM savings and hillshade/fill performance wins.
- **Note on `-with-plugin-api` artifacts**: The experimental Plugin API (`mln/plugin/plugin_api.h`) is unnecessary for TraVerse; standard `CustomLayer` + `Prefab` headers are already included in the core `android-sdk-opengl:13.8.0` AAR. Legacy `CustomDrawableLayerHost` was **removed** upstream in PRs [`#4586`](https://github.com/maplibre/maplibre-native/pull/4586), [`#4587`](https://github.com/maplibre/maplibre-native/pull/4587), and [`#4588`](https://github.com/maplibre/maplibre-native/pull/4588).

### 2.2 Empirical Byte-Exact Measurements of Downloaded `13.8.0` AARs

All four `13.8.0` `.aar` packages were downloaded directly from Maven Central into `/tmp/maplibre-gate-34/` (untracked, never committed) and inspected on `2026-12-07`.

#### Package-Level Parity & Manifest Audit

| Maven Coordinate (`13.8.0`) | Total `.aar` Bytes (4 ABIs) | SHA-256 Prefix (`.aar` / `arm64 .so`) | `prefab/` Headers | `AndroidManifest.xml` Key Hardware Constraints |
| --- | --- | --- | --- | --- |
| **`org.maplibre.gl:android-sdk-opengl:13.8.0`** *(Locked)* | `15,891,139 B` (`15.15 MiB`) | `847e0bc714925496` / `afc899b956c15b17` | **Yes** (`schema_version: 2`) | `minSdkVersion="23"`, **no Vulkan requirement** |
| `org.maplibre.gl:android-sdk:13.8.0` *(Default = Vulkan)* | `18,755,312 B` (`17.89 MiB`) | `d6705cb8759117e0` / `89648f81fa8827cc` | **Yes** (`schema_version: 2`) | `minSdkVersion="23"`, `android.hardware.vulkan.version="0x400003" required="true"` |
| `org.maplibre.gl:android-sdk-vulkan:13.8.0` | `18,755,312 B` (`17.89 MiB`) | `d6705cb8759117e0` / `89648f81fa8827cc` *(byte-identical to `android-sdk`)* | **Yes** (`schema_version: 2`) | `minSdkVersion="23"`, `android.hardware.vulkan.version="0x400003" required="true"` |
| `org.maplibre.gl:android-sdk-vulkan-opengl:13.8.0` | `33,765,274 B` (`32.20 MiB`) | Dual `.so` (`libmaplibre.so` + `libmaplibre-opengl.so`) | **Yes** (`schema_version: 2`) | `minSdkVersion="23"`, `android.hardware.vulkan.version="0x400003" required="false"` |

#### Per-ABI Native Library Sizes (`libmaplibre.so`) & Toolchain Metadata

Compiler metadata extracted from `.comment` in `arm64-v8a/libmaplibre.so`:
`Android (13624864, +pgo, +bolt, +lto, +mlgo, based on r530567e) clang version 19.0.1 | Linker: LLD 19.0.1` (Android NDK r28).
Dynamic dependencies (`DT_NEEDED`): `libEGL.so`, `libGLESv3.so`, `libandroid.so`, `libjnigraphics.so`, `liblog.so`, `libz.so`, `libm.so`, `libdl.so`, `libc.so` *(Vulkan artifact loads `libvulkan.so` dynamically via `dlopen` using `vk::detail::DynamicLoader`)*.

| Artifact (`13.8.0`) | ABI | Native `.so` Filename | Uncompressed Raw Size | AAR ZIP Compressed Size | `zlib -9` Size | ELF Class & `PT_LOAD` `p_align` |
| --- | --- | --- | ---: | ---: | ---: | --- |
| **`android-sdk-opengl`** *(Locked)* | **`arm64-v8a`** | `libmaplibre.so` | **`11,072,808 B` (`10.56 MiB`)** | **`3,859,102 B` (`3.68 MiB`)** | `3,844,978 B` (`3.67 MiB`) | **ELF64 — `0x4000` (16 KB) PASS** |
| `android-sdk-opengl` | `armeabi-v7a` | `libmaplibre.so` | `8,078,160 B` (`7.70 MiB`) | `3,302,174 B` (`3.15 MiB`) | `3,296,933 B` (`3.14 MiB`) | ELF32 — `0x1000` (4 KB, 32-bit ABI) |
| `android-sdk-opengl` | `x86_64` | `libmaplibre.so` | `11,454,968 B` (`10.92 MiB`) | `3,881,484 B` (`3.70 MiB`) | `3,860,097 B` (`3.68 MiB`) | **ELF64 — `0x4000` (16 KB) PASS** |
| `android-sdk-opengl` | `x86` | `libmaplibre.so` | `11,219,092 B` (`10.70 MiB`) | `3,936,341 B` (`3.75 MiB`) | `3,918,195 B` (`3.74 MiB`) | ELF32 — `0x1000` (4 KB, 32-bit ABI) |
| `android-sdk` / `-vulkan` | **`arm64-v8a`** | `libmaplibre.so` | `13,072,936 B` (`12.47 MiB`) | `4,574,731 B` (`4.36 MiB`) | `4,558,797 B` (`4.35 MiB`) | **ELF64 — `0x4000` (16 KB) PASS** |
| `android-sdk` / `-vulkan` | `armeabi-v7a` | `libmaplibre.so` | `9,647,312 B` (`9.20 MiB`) | `3,991,542 B` (`3.81 MiB`) | `3,984,543 B` (`3.80 MiB`) | ELF32 — `0x1000` (4 KB, 32-bit ABI) |
| `android-sdk` / `-vulkan` | `x86_64` | `libmaplibre.so` | `13,659,152 B` (`13.03 MiB`) | `4,633,075 B` (`4.42 MiB`) | `4,611,004 B` (`4.40 MiB`) | **ELF64 — `0x4000` (16 KB) PASS** |
| `android-sdk-vulkan-opengl` | **`arm64-v8a`** | `libmaplibre.so` + `libmaplibre-opengl.so` | `24,145,744 B` (`23.03 MiB`) | `8,433,838 B` (`8.04 MiB`) | `8,403,773 B` (`8.01 MiB`) | **ELF64 — `0x4000` (16 KB) PASS** |

> **Key Size Findings**:
> - `android-sdk-opengl:13.8.0` saves **`2,000,128 B` (`1.91 MiB`) raw** and **`715,629 B` (`0.68 MiB`) compressed** on `arm64-v8a` compared to `android-sdk-vulkan:13.8.0` (which statically links `glslang` + `VMA` + Vulkan pipelines).
> - `android-sdk-vulkan-opengl:13.8.0` adds **`+13,072,936 B` (`+12.47 MiB`) raw** and **`+4,574,736 B` (`+4.36 MiB`) compressed** on `arm64-v8a` over GLES-only — confirming `ADR-002` §2.1's dual-backend bloat ban.

### 2.3 Exact 16 KB ELF64 `PT_LOAD` Page Alignment Verification (Google Play Android 15+ Gate)

Per [Google Play's 16 KB page size requirement](https://developer.android.com/guide/practices/page-sizes) (enforced for all new apps and updates targeting Android 15+ / API 35+), every 64-bit (`arm64-v8a`, `x86_64`) native shared library inside the release `.aab` must align all `PT_LOAD` ELF segments to at least `0x4000` (`16384` bytes) with `p_offset % 0x4000 == p_vaddr % 0x4000`.

Direct Python ELF64 Program Header audit output on the downloaded Maven Central `13.8.0` `.aar` binaries (`2026-12-07`):

```text
==================== android-sdk-opengl:13.8.0 (AAR = 15,891,139 B / 15.15 MiB) ====================
  SO: jni/arm64-v8a/libmaplibre.so [ELF64]
      raw=11,072,808 B (10.56 MiB) | aar_zip=3,859,102 B (3.68 MiB) | zlib9=3,844,978 B (3.67 MiB)
      PT_LOAD count=3 | aligns=['0x4000', '0x4000', '0x4000'] | >=16KB=True | offset==vaddr(mod 16KB)=True
        LOAD[0]: flags=0x5 off=0x0      vaddr=0x0      filesz=0xa4b960 memsz=0xa4b960 align=0x4000 (16384)
        LOAD[1]: flags=0x6 off=0xa4b960 vaddr=0xa4f960 filesz=0x3f648  memsz=0x3f6a0  align=0x4000 (16384)
        LOAD[2]: flags=0x6 off=0xa8afa8 vaddr=0xa92fa8 filesz=0x3c90   memsz=0xfd30   align=0x4000 (16384)
  SO: jni/x86_64/libmaplibre.so [ELF64]
      raw=11,454,968 B (10.92 MiB) | aar_zip=3,881,484 B (3.70 MiB) | zlib9=3,860,097 B (3.68 MiB)
      PT_LOAD count=3 | aligns=['0x4000', '0x4000', '0x4000'] | >=16KB=True | offset==vaddr(mod 16KB)=True
        LOAD[0]: flags=0x5 off=0x0      vaddr=0x0      filesz=0xaa8f10 memsz=0xaa8f10 align=0x4000 (16384)
        LOAD[1]: flags=0x6 off=0xaa8f10 vaddr=0xaacf10 filesz=0x3f538  memsz=0x400f0  align=0x4000 (16384)
        LOAD[2]: flags=0x6 off=0xae8450 vaddr=0xaf0450 filesz=0x3cb8   memsz=0xfda9   align=0x4000 (16384)

==================== android-sdk-vulkan:13.8.0 (AAR = 18,755,312 B / 17.89 MiB) ====================
  SO: jni/arm64-v8a/libmaplibre.so [ELF64]
      raw=13,072,936 B (12.47 MiB) | aar_zip=4,574,731 B (4.36 MiB) | zlib9=4,558,797 B (4.35 MiB)
      PT_LOAD count=3 | aligns=['0x4000', '0x4000', '0x4000'] | >=16KB=True | offset==vaddr(mod 16KB)=True
        LOAD[0]: flags=0x5 off=0x0      vaddr=0x0      filesz=0xc2b240 memsz=0xc2b240 align=0x4000 (16384)
        LOAD[1]: flags=0x6 off=0xc2b240 vaddr=0xc2f240 filesz=0x481e8  memsz=0x48dc0  align=0x4000 (16384)
        LOAD[2]: flags=0x6 off=0xc73428 vaddr=0xc7b428 filesz=0x3d10   memsz=0x207f8  align=0x4000 (16384)
```

**Result**: Both `android-sdk-opengl:13.8.0` and `android-sdk-vulkan:13.8.0` **PASS** Google Play's 16 KB ELF page alignment requirement on both `arm64-v8a` and `x86_64`. *(32-bit `armeabi-v7a` and `x86` remain `0x1000` ELF32 as expected; TraVerse `v1.0` should also strip `x86`/`x86_64` from Play release bundles and ensure TraVerse's own `libtraverse_geo_core.so` and `libtraverse_fog_gl.so` link with `-Wl,-z,max-page-size=16384` under NDK r28+/r29).*

---

## 3. Source-Code Audit: `CustomLayer` / `CustomLayerHost` (Vulkan vs. OpenGL ES)

All code references below were read directly from `maplibre/maplibre-native` tag `android-v13.8.0` and cross-checked against the `prefab/` headers packaged inside the `13.8.0` `.aar`s.

### 3.1 How Android `CustomLayer` Executes in `maplibre-native` `13.8.0`

1. **Java / JNI Entry Point** ([`CustomLayer.java`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/MapLibreAndroid/src/main/java/org/maplibre/android/style/layers/CustomLayer.java), [`custom_layer.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/MapLibreAndroid/src/cpp/style/layers/custom_layer.cpp)):
   - Kotlin constructs `CustomLayer(id, nativeHostPtr)` where `nativeHostPtr` (`jlong`) is a heap-allocated C++ subclass of `mln::style::CustomLayerHost` created by our JNI library. MapLibre takes `std::unique_ptr<mln::style::CustomLayerHost>` ownership immediately.
   - All `13.8.0` AARs ship **Prefab v2 header-only metadata** (`prefab/prefab.json` `name = "MapLibreAndroid"`, `module = "maplibre"`) containing:
     - `mln/style/layers/custom_layer_host.hpp`
     - `mln/style/layers/custom_layer_init_parameters.hpp`
     - `mln/style/layers/custom_layer_render_parameters.hpp`
     - `mln/style/layers/vulkan/custom_layer_init_parameters.hpp`
     - `mln/style/layers/vulkan/custom_layer_render_parameters.hpp`
2. **Exact Per-Frame Execution Order** ([`renderer_impl.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/src/mln/renderer/renderer_impl.cpp#L167-L469), [`render_custom_layer.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/src/mln/renderer/layers/render_custom_layer.cpp#L747-L875), [`drawable_custom_layer_host_tweaker.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/src/mln/gfx/drawable_custom_layer_host_tweaker.cpp#L20-L47)):
   - `context.beginFrame()` runs first (on Vulkan: waits for `frameResources[frameResourceIndex].flightFrameFence`, acquires swapchain image, begins recording the primary `vk::CommandBuffer`).
   - `orchestrator.updateLayers(...)` invokes `RenderCustomLayer::update(...)`:
     - Calls `host->initialize(initParams)` once before the first frame.
     - Calls **`host->preRender(context, renderParams)`** *before* `drawable3DPass()`, `drawableTargetsPass()`, and `commonClearPass()` (which opens the main swapchain/default framebuffer render pass).
   - `commonClearPass()` opens the main render pass (clear color/depth=1.0/stencil=0).
   - `drawableOpaquePass()` renders opaque layers top-to-bottom.
   - `drawableTranslucentPass()` renders translucent layers bottom-to-top in style layer order — **`RenderCustomLayer::evaluate()` unconditionally registers custom layers in `RenderPass::Translucent`**.
   - When the custom layer's turn arrives in style order, `DrawableCustomLayerHostTweaker::execute()` runs:
     1. Calls `context.resetState(depthModeForSublayer(0, ReadOnly), colorModeForRenderPass())`.
     2. Calls **`host->render(renderParams)`**.
     3. Rebinds MapLibre's default renderable (`backend.getDefaultRenderable().getResource<gfx::RenderableResource>().bind()`) in case the custom layer changed the FBO/viewport.
     4. Calls `context.setDirtyState()` (in OpenGL ES [`src/mln/gl/context.cpp:523–560`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/src/mln/gl/context.cpp#L523-L560), marks **every** cached GL state — stencil, depth, blend, scissor, program, active texture unit, all bound textures, VBO, VAO — dirty!) and rebinds global UBOs.

### 3.2 Three Structural Gaps That Disqualify Vulkan `CustomLayerHost` for `v1.0`

Even though MapLibre Native `13.8.0` *does* expose Vulkan `CustomLayerHost` headers (`vulkan/custom_layer_init_parameters.hpp` and `vulkan/custom_layer_render_parameters.hpp`) and a minimal 3-vertex example ([`example_vulkan_custom_layer.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/src/example_vulkan_custom_layer.cpp)), inspecting the actual source reveals **three concrete engineering blockers** for a production 2-pass offscreen `R8` `Fog of War` shader:

1. **Non-ABI-Stable `vk::detail::DispatchLoaderDynamic&` Coupling Across Shared Library Boundary (CRITICAL)**:
   - Both [`vulkan/custom_layer_init_parameters.hpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/include/mln/style/layers/vulkan/custom_layer_init_parameters.hpp#L21-L27) and [`vulkan/custom_layer_render_parameters.hpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/include/mln/style/layers/vulkan/custom_layer_render_parameters.hpp#L14-L28) pass **`const vk::detail::DispatchLoaderDynamic& dispatcher`** by reference.
   - `vk::detail::DispatchLoaderDynamic` is a header-generated Khronos `Vulkan-Hpp` C++ struct storing hundreds of function pointers whose size and field offsets change whenever Khronos adds/reorders Vulkan extensions.
   - `libmaplibre.so` (`13.8.0`) was compiled against submodule `vendor/Vulkan-Headers` pinned at commit `015e25c3c91b` (**Vulkan-Docs `1.4.352`**, `2026-05-15`), **which is NOT packaged inside the AAR's `prefab/` directory**. Compiling TraVerse's C++ custom layer against Android NDK's bundled `<vulkan/vulkan.hpp>` (a different Vulkan-Docs version) causes silent offset skew inside `dispatcher` → corrupted function pointer dispatch or `SIGSEGV`, and requires manually tracking and vendoring MapLibre's exact private `Vulkan-Headers` commit on every MapLibre minor upgrade.
   - **By contrast, OpenGL ES `CustomLayerHost`** passes only standard C++ POD/STL types (`double` camera fields + `std::array<double, 16> projectionMatrix, nearClippedProjectionMatrix`) and calls Android's ABI-stable NDK C library `libGLESv3.so` (`<GLES3/gl3.h>`).

2. **No Multi-Frame Synchronization, Queue, or Deferred-Deletion Contract for Dynamic 2-Pass Rendering (HIGH)**:
   - MapLibre Vulkan runs **`maxFrames = 2` frames in flight** on surface-backed Android views ([`src/mln/vulkan/renderer_backend.cpp:623`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/src/mln/vulkan/renderer_backend.cpp#L623)) using per-frame command buffers, fences, and `Context::enqueueDeletion(...)`.
   - Yet `vulkan::CustomLayerInitParameters` exposes only `(dispatcher, vk::Device, vk::PhysicalDevice)` and `vulkan::CustomLayerRenderParameters` exposes only `(dispatcher, vk::Device, vk::RenderPass, vk::CommandBuffer, screenPreRotationRadiansClockwise)`. It exposes **no `maxFramesInFlight`**, **no `currentFrameIndex`**, **no `vk::Queue` / `vk::CommandPool`**, and **no `enqueueDeletion()` callback**.
   - While `preRender()` runs after `vkBeginCommandBuffer` and before the main `vkCmdBeginRenderPass` (making an offscreen `VK_FORMAT_R8_UNORM` pass *theoretically* recordable in `preRender()`), a real dynamic `Fog of War` layer must resize its half-res `R8` image/framebuffer on viewport resize, stream updated `tv_fog_geometry_t` vertex buffers on camera pan/new GPS fixes, and recreate `VkPipeline` whenever `params.renderPass` changes on swapchain recreation. Without frame-index or deferred-deletion hooks from MapLibre, destroying or mutating GPU resources safely requires either hardcoding an undocumented `maxFrames` ring buffer or calling `device.waitIdle()` — stalling the render thread and causing dropped frames.
   - Tellingly, MapLibre's own [`example_vulkan_custom_layer.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/src/example_vulkan_custom_layer.cpp) avoids `preRender`, vertex buffers, textures, descriptor sets, and `renderPass` invalidation entirely (drawing a hardcoded 3-vertex push-constant triangle).

3. **Manual Surface Pre-Rotation (`screenPreRotationRadiansClockwise`) & SPIR-V Build Tax**:
   - On Android Vulkan, `vulkan::CustomLayerRenderParameters` requires custom vertex shaders to manually apply `screenPreRotationRadiansClockwise` (`VkSurfaceTransformFlagBitsKHR`) to clip-space MVP matrices and rotate fragment derivatives (`dFdx`/`dFdy`) on rotated screens.
   - OpenGL ES delegates display orientation transparently to EGL/SurfaceFlinger, and compiles compact GLSL ES 3.00 shaders at `initialize()` time with zero external `glslc`/SPIR-V offline build pipeline.

### 3.3 Projection Matrix, 3D `fill-extrusion` Z-Order at `pitch 60°`, Context Loss & `SurfaceView` vs. `TextureView`

1. **`projectionMatrix` Convention & Coordinate Precision**:
   - [`src/mln/style/layers/custom_layer_render_parameters.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/src/mln/style/layers/custom_layer_render_parameters.cpp) populates `projectionMatrix` via `TransformState::getProjMatrix(projMatrix)` (standard 2D/flat Mercator tile-world space `[0, 512 * 2^zoom]` with `nearZ = 1` tile unit) and `nearClippedProjectionMatrix` (for 3D geometry). Note open doc issue [`#5107`](https://github.com/maplibre/maplibre-native/issues/5107): unlike MapLibre GL JS (camera-relative), Native's `projectionMatrix` is full Mercator world-space.
   - **High-Zoom `float32` Jitter Guardrail (`z14–z18`)**: Because `512 * 2^18 ≈ 1.34 × 10^8` exceeds `float32` mantissa precision (`2^24`), **`packages/geo-routing-core`'s `tv_fog_prepare_viewport` MUST emit vertices in camera-anchor-relative coordinates** `(worldX - anchorX, worldY - anchorY)` (computed in `double` on CPU), and our custom layer pre-multiplies `projectionMatrix` by `Translate(anchorX, anchorY, 0)` in `double` before casting the final `mat4` uniform to `float32`! This eliminates vertex swimming at street zoom (`z16–z18`) on both iOS Metal and Android GLES.
2. **Z-Order Above 3D `fill-extrusion` Buildings at `pitch 60°` (`ADR-002` §2.2 & `D-46 A`)**:
   - In `style.json` / runtime style setup, we insert the `Fog of War` `CustomLayer` **above** all basemap roads, labels (or just below top navigation pins/active `Route` overlay), and 3D `fill-extrusion` building layers (`style.addLayerAbove(fogLayer, "buildings-3d")`).
   - Because `RenderCustomLayer` executes in `RenderPass::Translucent` in style order, and Pass 2 draws a fullscreen quad with `glDisable(GL_DEPTH_TEST)`, `glDisable(GL_STENCIL_TEST)`, and standard alpha blending (`glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA)`), the `Fog of War` (`alpha 0.70–0.85` modulated by the half-res `GL_R8` visibility texture) composites cleanly **over** pitched 3D buildings with zero z-fighting and zero road bleed-through!
3. **Lifecycle, Activity Recreation & `contextLost()`**:
   - Verified in [`platform/android/MapLibreAndroid/src/cpp/map_renderer.cpp:285–370`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/MapLibreAndroid/src/cpp/map_renderer.cpp#L285-L370): when the Android surface is destroyed and recreated (screen lock, backgrounding, rotation), `MapRenderer::onSurfaceCreated()` marks `backend->markContextLost()` and `renderer->markContextLost()`, destroys the old `Renderer` (triggering `RenderCustomLayer::~RenderCustomLayer()`, which calls **`host->contextLost()`** instead of `host->deinitialize()` when `contextDestroyed == true`), and creates a new GL context where `host->initialize()` is called cleanly on the next frame.
   - Therefore:
     - In `contextLost()`: zero out all GL object handles (`program = 0`, `r8Fbo = 0`, `r8Tex = 0`, `vbo = 0`, `vao = 0`) **without** calling `glDelete*` (the EGL context is already gone), and set `fogDirty = true` so Pass 1 immediately re-renders the `R8` texture after `initialize()`.
     - In `deinitialize()`: explicitly call `glDeleteFramebuffers`, `glDeleteTextures`, `glDeleteBuffers`, `glDeleteVertexArrays`, `glDeleteProgram` and zero all handles (safe even if `initialize()` was never called).
4. **`SurfaceView` vs. `TextureView` in Jetpack Compose (`AndroidView`)**:
   - **Lock `SurfaceView` (`MapLibreMapOptions.textureMode(false)`) as the default** for `MapEngineView`: lower frame latency, lower GPU memory bandwidth/battery drain during handlebar `Ride` HUD sessions (`T-5`), and avoids both `#4911` (Vulkan `TextureView` crash) and `#5114` (OpenGL `TextureView` + `useSpecializedLocationLayer` stale error).
   - Compose Material 3 overlays (HUD pills, bottom sheets, Quest cards) composite cleanly above `SurfaceView` via Android's Hardware Composer on API 28+. Only switch to `TextureView` for non-HUD preview cards if a Compose rounded-clip/transition requires it, and **never** enable MapLibre's deprecated `useSpecializedLocationLayer` (use our own `LocationIndicatorLayer` or overlay marker).

---

## 4. Android GPU Driver Risk Matrix & `PMTiles` Primary-Source Caveats

### 4.1 Android GPU Vendor Risk Matrix (Verified Open Issues, `2026-12-07`)

| Android GPU Family | Market Role | Vulkan (`android-sdk:13.8.0`) Observed Risk | OpenGL ES (`android-sdk-opengl:13.8.0`) Observed Risk |
| --- | --- | --- | --- |
| **ARM / MediaTek Mali** *(Exynos, Dimensity, Helio)* | Huge share of global mid-range & budget Android phones (`4 GB` target) | **CRITICAL**:<br>• [`#4464`](https://github.com/maplibre/maplibre-native/issues/4464) *(open)*: Fatal `SIGSEGV` crash loop in `vulkan.mtk.so` → `libufwriter.so` (`BILParseStream`) on Oppo Android 12 immediately after migrating from GL `11.x` → Vulkan `13.x`.<br>• [`#5018`](https://github.com/maplibre/maplibre-native/issues/5018) *(open)*: `SIGSEGV` in `MapRenderer::render` on Android 16 MediaTek Mali after `SurfaceView` destroy/recreate (background/rotate).<br>• [`#5191`](https://github.com/maplibre/maplibre-native/issues/5191) *(open, `13.8.0`)*: **Hillshade stutters badly** on Exynos/Mali (`117` frame gaps `> 50 ms`, `p95 = 34.3 ms`, `p99 = 81.2 ms`) due to per-tile `vkCreateGraphicsPipelines` (`26.5%` render-thread CPU) — directly breaks `ADR-002` `T-4` + `D-46 A`! | **LOW**:<br>• [`#4951`](https://github.com/maplibre/maplibre-native/pull/4951) *(open)* / [`#4956`](https://github.com/maplibre/maplibre-native/pull/4956) *(fixed)*: `mediump` vs `highp` precision in built-in pattern shaders on Mali. Zero impact on our custom `Fog of War` shader (we declare explicit `precision highp float;`). |
| **Qualcomm Adreno** *(Snapdragon)* | Dominant flagship & upper-mid Android | **MEDIUM**:<br>• [`#4130`](https://github.com/maplibre/maplibre-native/issues/4130) *(open)*: Reported Vulkan lag/jitter across Android devices.<br>• [`#4911`](https://github.com/maplibre/maplibre-native/issues/4911) *(open)*: `SIGSEGV` in `MapRenderer::actor()` on `TextureView` + `queryRenderedFeatures` across 250+ devices.<br>• [`#4150`](https://github.com/maplibre/maplibre-native/issues/4150) *(open)*: `RGBA32F` color-relief stops not mandatory in Vulkan 1.0. | **LOW (Mitigated)**:<br>• [`#5199`](https://github.com/maplibre/maplibre-native/issues/5199) *(open)* / [`#5200`](https://github.com/maplibre/maplibre-native/pull/5200) *(PR open)*: VAO crash only on legacy **Adreno 2xx/3xx/4xx** (2014–2016 SoCs, mostly pre-API 28).<br>• [`#5114`](https://github.com/maplibre/maplibre-native/issues/5114) *(open)*: Stale GL error thrown as `std::bad_alloc` with `TextureView` + `useSpecializedLocationLayer` (avoided by using `SurfaceView`, not using specialized location layer, and draining `glGetError()`). |
| **Imagination PowerVR** *(Google Tensor G5/G6 Pixel 10/11, MediaTek entry SoCs)* | Growing flagship share (Pixel 11 Pro) + entry Android | **HIGH**:<br>• [`#4506`](https://github.com/maplibre/maplibre-native/issues/4506) *(open)*: **Physical-panel vertical color-banding corruption** specifically with Vulkan `CustomLayer`s (invisible in `adb screencap`!).<br>• [`#5160`](https://github.com/maplibre/maplibre-native/pull/5160) *(fixed post-`13.8.0`)*: `vk::Device::createGraphicsPipelineUnique: ErrorUnknown` OOM crash loop on Pixel 11 Pro (`PowerVR CXTP-48-1536`). | **LOW**: PowerVR's OpenGL ES 3.0 TBDR driver is mature; note that `GL_R8` FBOs should be cleared explicitly (`glClearColor(1,0,0,1); glClear(GL_COLOR_BUFFER_BIT)`) at the start of Pass 1 so TBDR GPUs (Mali & PowerVR) avoid an unnecessary tile-memory load! |
| **Samsung Xclipse** *(Exynos 2200/2400/2500 AMD RDNA)* | Samsung Galaxy S/FE EU flagships | **LOW–MEDIUM**: No Xclipse-specific `maplibre-native` issues filed as of `2026-12-07`, but inherits generic Android Vulkan `TextureView` (`#4911`) and `CustomLayer` ABI/sync gaps. | **LOW**: Runs ANGLE / GLES 3.2 cleanly; zero Xclipse-specific OpenGL ES bugs open in `maplibre-native`. |

### 4.2 Backend-Independent `PMTiles` Risks Discovered During Audit (Track in Stage 2!)

Our audit of `maplibre/maplibre-native` uncovered three open `PMTilesFileSource` bugs that affect **both** OpenGL ES and Vulkan (and iOS Metal) and must be guarded in Stage 2:
1. **Stale Header Cache on In-Place Replace ([`#4786`](https://github.com/maplibre/maplibre-native/issues/4786), PR [`#4891`](https://github.com/maplibre/maplibre-native/pull/4891))**: `PMTilesFileSource` caches the first header forever if a `.pmtiles` file is overwritten at the same path. **TraVerse is already immunized by design**: `ADR-002` §2.3 stores every `Region Pack` under an immutable versioned directory (`<pack_id>/<ver>/basemap.pmtiles`) and swaps `active_version` atomically — never overwrite `.pmtiles` in place!
2. **Per-Tile `tasks` Map Memory Leak ([`#4852`](https://github.com/maplibre/maplibre-native/issues/4852), open)**: `PMTilesFileSource::Impl` inserts each tile request into `std::map<AsyncRequest*, std::unique_ptr<AsyncRequest>> tasks` and never erases completed entries, leaking a `Mailbox` block per loaded tile. **Stage 2 Mitigation**: Track upstream fix before beta; verify RSS growth over a 60-minute continuous pan/ride soak in the `ADR-002` §4 `T-2` physical-device benchmark (fallback if upstream hasn't merged: serve local `.pmtiles` via a tiny in-process local tile provider / `CustomVectorSource` or patch in a thin fork).
3. **Worker-Thread Null-Deref Crash ([`#4459`](https://github.com/maplibre/maplibre-native/issues/4459), open; related dir-cache eviction PR [`#4629`](https://github.com/maplibre/maplibre-native/pull/4629))**: Observed on rapid camera moves while remote PMTiles requests cancel. Monitor upstream `#4629` merge into `13.8.x` / `13.9.0`.

---

## 5. Android `packages/map-fog-engine` Architecture & C++/JNI Contract

### 5.1 Two-Pass OpenGL ES 3.0 `Fog of War` Render Pipeline

```mermaid
flowchart TD
    subgraph GEO["packages/geo-routing-core (C++20 / C11 ABI)"]
        CULL["tv_fog_prepare_viewport()\nH3 Res 6/7 spatial bucket cull + LOD\nCamera-anchor-relative float32 capsules & hex rings"]
    end

    subgraph JNI["packages/map-fog-engine/android (Kotlin + Bounds-Checked JNI)"]
        CTRL["MapEngineController (Kotlin)\nSurfaceView MapView + android-sdk-opengl:13.8.0\nRenderBudgetMode: 60fps / 20fps / 0fps"]
        SNAP["Lock-Free Double-Buffered Geometry Snapshot\n(JNI DirectByteBuffer / memcpy, zero C++ exceptions)"]
    end

    subgraph GL["FogCustomLayerHost : mln::style::CustomLayerHost (C++20 + GLES 3.0)"]
        PRE["preRender() / Pass 1 (Dirty-Flag Only)\nSave FBO & Viewport -> Bind Half-Res GL_R8 FBO\nglClear(1.0) -> Draw capsules/hexes with double->float MVP\nWrite soft radial falloff (0=revealed, 255=fog)\nRestore FBO & Viewport"]
        PASS2["render() / Pass 2 (Translucent Pass, Above Roads & 3D fill-extrusion)\nglDisable(DEPTH_TEST & STENCIL_TEST)\nBind Half-Res GL_R8 Texture (GL_LINEAR)\nDraw Fullscreen Triangle -> Atmospheric Fog (alpha 0.70-0.85)\nClear glGetError() -> MapLibre DrawableCustomLayerHostTweaker::setDirtyState()"]
    end

    subgraph V11["v1.1 Future-Proof Hook (ADR-002 §2.2)"]
        PROD["FogVisibilityProducer\nExposes R8 opacity buffer in tile/world space\nfor v1.1 draped 3D DEM terrain raster source"]
    end

    CULL -->|"tv_fog_geometry_t (camera-relative)"| SNAP
    CTRL -->|"updateFogGeometry() / triggerRepaint()"| SNAP
    SNAP --> PRE
    PRE -->|"Half-Res GL_R8 Opacity Texture"| PASS2
    PRE -.->|"v1.1 optional tile-space export"| PROD
```

### 5.2 Concrete Gradle, CMake (Prefab), and C++/JNI Implementation Contract

#### 1. Gradle Configuration (`packages/map-fog-engine/android/build.gradle.kts`)

```kotlin
android {
    compileSdk = 35
    defaultConfig {
        minSdk = 28 // Locked in ADR-001 / ADR-002
        ndk {
            // Ship 64-bit arm64-v8a (+ optional armeabi-v7a only if needed); drop x86 in Play AAB
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                arguments(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON" // 16 KB ELF alignment
                )
            }
        }
    }
    buildFeatures {
        prefab = true // Consumes mln/style/layers/custom_layer_host.hpp from android-sdk-opengl AAR
    }
}

dependencies {
    // Locked single-backend OpenGL ES 3.0 artifact (ADR-002 Pre-Code Gate #34)
    api("org.maplibre.gl:android-sdk-opengl:13.8.0")
}
```

#### 2. CMake Configuration (`packages/map-fog-engine/android/src/main/cpp/CMakeLists.txt`)

```cmake
cmake_minimum_required(VERSION 3.22.1)
project(traverse_fog_gl LANGUAGES CXX)

find_package(MapLibreAndroid REQUIRED CONFIG)

add_library(traverse_fog_gl SHARED
    fog_custom_layer_host.cpp
    fog_jni_bridge.cpp
)
target_compile_features(traverse_fog_gl PRIVATE cxx_std_20)
target_link_libraries(traverse_fog_gl PRIVATE
    MapLibreAndroid::maplibre   # Header-only Prefab include path for mln::style::CustomLayerHost
    GLESv3
    EGL
    log
)
# Enforce 16 KB ELF alignment + strict symbol hiding (ADR-001 §7)
target_link_options(traverse_fog_gl PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/fog_exports.map"
    "-Wl,--exclude-libs,ALL"
)
```

#### 3. JNI & `CustomLayerHost` Safety Contract (`android-jni-security` Compliant)

- **JNI Boundary (`FogLayerNative.kt` + `fog_jni_bridge.cpp`)**:
  - All `external` methods are `private` inside an internal `@Keep` bridge object (`FogLayerNative`) so R8 never strips JNI targets and no raw pointer escapes `packages/map-fog-engine`.
  - **UAF-Safe Shared-State Ownership**: Because `CustomLayer(id, hostPtr)` transfers sole ownership of `FogCustomLayerHost` to MapLibre's render thread (`std::unique_ptr`), Kotlin MUST NEVER pass a raw `FogCustomLayerHost*` back into `nativeUploadGeometry`. Instead, `nativeCreateSharedState(): Long` allocates a heap-owned `std::shared_ptr<FogSharedState>*` handle (freed deterministically by `nativeDestroySharedState(stateHandle)` in `MapEngineController.close()`), and `nativeCreateHost(stateHandle: Long): Long` constructs `new FogCustomLayerHost(sharedState)` holding a ref-counted copy of that `std::shared_ptr<FogSharedState>`. Even if MapLibre tears down `CustomLayer` asynchronously on the render thread during `style.removeLayer()` or `onDestroy()`, geometry uploads remain 100% memory-safe.
  - `nativeUploadGeometry(stateHandle: Long, vertices: ByteBuffer, vertexCount: Int, anchorX: Double, anchorY: Double)` validates `vertices.isDirect`, bounds-checks `capacity >= vertexCount * kVertexStrideBytes` before `memcpy` into the inactive slot of a lock-free double buffer (`std::atomic<uint32_t>` generation counter), and wraps every JNI entry point in `try { ... } catch (...)` so **zero C++ exceptions cross `JNIEXPORT`**.
- **OpenGL ES 3.0 `FogCustomLayerHost` Invariants**:
  - **Pass 1 (Dirty-Flag Only)**: Only runs when `(geometryGeneration != lastRenderedGen || cameraChanged || fboResized)`. Allocates a half-resolution `GL_R8` texture (`glTexStorage2D(GL_TEXTURE_2D, 1, GL_R8, halfW, halfH)`, `GL_LINEAR`, `GL_CLAMP_TO_EDGE` — both `GL_R8` color-renderability/linear-filtering and `GL_MIN` blending are mandatory core features in OpenGL ES 3.0) attached to an FBO (`GL_COLOR_ATTACHMENT0`). Saves and restores `GL_DRAW_FRAMEBUFFER_BINDING`, `GL_VIEWPORT`, and `GL_SCISSOR_TEST`. Always executes `glClearColor(1.0f, 0.0f, 0.0f, 1.0f); glClear(GL_COLOR_BUFFER_BIT)` first to guarantee zero TBDR tile-memory load on Mali/PowerVR. Renders capsules & explored H3 Res 10 `Hex` shapes using `GL_MIN` blending (`glBlendEquation(GL_MIN)`) so overlapping revealed corridors smoothly take the minimum opacity (`0.0 = revealed`, `1.0 = unexplored fog`) without additive dark seams!
  - **Pass 2 (Single Fullscreen Pass)**: Executed in `render()` above roads and 3D `fill-extrusion` buildings. Binds the half-res `GL_R8` texture, disables depth/stencil test, draws a single fullscreen triangle (`gl_VertexID` 0..2 — zero VBO allocation), and composites atmospheric `Fog of War` at `alpha 0.70–0.85` modulated by `texture(u_fogOpacityTex, uv).r`. Drains any local `glGetError()` in debug builds so no stale GL error leaks to MapLibre (`#5114`).
  - **Lifecycle**: `contextLost()` zeroes all GLuint handles without calling `glDelete*` and sets `dirty = true`; `deinitialize()` deletes all GL resources if non-zero.
  - **Adaptive FPS (`T-5`)**: During active `Ride` recording, `setFogStyle(shimmerEnabled = false)` keeps the `Fog of War` static and avoids calling `mapLibreMap.triggerRepaint()` except on GPS/camera changes (`15–20 fps` HUD cruise; `0 fps` when backgrounded/screen off).

---

## 6. Android `arm64-v8a` Binary Size & Play AAB Budget (`ADR-001` + `ADR-002`)

Reconciled against our empirical `Valhalla` Android `arm64-v8a` measurements ([`valhalla-on-device-spike.md`](./valhalla-on-device-spike.md) §2.2) and the downloaded `org.maplibre.gl:android-sdk-opengl:13.8.0` binary audit above:

| Android `arm64-v8a` Component | Uncompressed / On-Disk Size | Compressed Play AAB Download Delta | Source / Verification |
| --- | ---: | ---: | --- |
| **MapLibre Native Android (`android-sdk-opengl:13.8.0`)** | `10.56 MiB` (`libmaplibre.so`) + `0.78 MiB` (`classes.jar`/res) = **`11.34 MiB`** | **`4.36 MiB`** (`3.68 MiB` `.so` + `0.68 MiB` DEX/res) | Measured directly from Maven Central `13.8.0` `.aar` (`2026-12-07`) |
| **`packages/map-fog-engine` (`libtraverse_fog_gl.so`)** | `~0.15 MiB` `[estimate]` | `~0.06 MiB` `[estimate]` | Thin C++20 GLES 3.0 `CustomLayerHost` + JNI bridge |
| **`packages/geo-routing-core` (`libtraverse_geo_core.so`)**<br>*(Valhalla `7.24 MiB` + H3 v4 + WAL + FIT/GPX/TCX + Fog Prep)* | **`~8.04 MiB`** (`7.24 MiB` stripped Valhalla + `~0.80 MiB` H3/WAL/parsers) | **`~2.65 MiB`** (`2.35 MiB` gz Valhalla + `~0.30 MiB` H3/parsers) | Valhalla measured in `#25` (`valhalla-on-device-spike.md` §2.2); H3/WAL `[estimate]` |
| **KMP Runtime + Jetpack Compose + SQLDelight + RevenueCat + OkHttp** | `~10–14 MiB` `[estimate]` | `~4.5–6.5 MiB` `[estimate]` | R8-minified DEX + `libc++_shared.so` (`~0.9 MiB` raw / `~0.35 MiB` gz) |
| **Bundled Offline Cold-Start Assets (`ADR-002` §2.1)**<br>*(`z0–z6` world `PMTiles` + local `style.json` + SDF `glyphs` + `sprites`)* | **`15.0–25.0 MiB`** `[assumption]` | **`15.0–25.0 MiB`** *(PMTiles/PBF already pre-compressed)* | `ADR-001` §7 & `ADR-002` §2.1 airplane-mode cold-start budget |
| **TOTAL (`arm64-v8a` with `LOCK GLES`)** | **`~44.5–58.5 MiB`** | **`~26.6–38.6 MiB`** | **PASS** — wide margin under `ADR-001` §7 (`≤ 70–90 MB` installed / `≤ 55 MB` compressed AAB)! |
| *Delta if Vulkan-only were used (`android-sdk-vulkan`)* | `+1.91 MiB` (`~46.4–60.4 MiB`) | `+0.68 MiB` (`~27.3–39.3 MiB`) | Larger binary + fails API/driver gate |
| *Delta if Dual Vulkan+GLES were used (`android-sdk-vulkan-opengl`)* | **`+12.47 MiB`** (`~57.0–71.0 MiB`) | **`+4.36 MiB`** (`~31.0–43.0 MiB`) | **REJECTED by `ADR-002` §2.1** |

> **16 KB Packaging Note (`extractNativeLibs="false"`)**: Android 15+ 16 KB page-size devices require uncompressed, 16 KB-aligned `.so` files inside the installed split APK (`extractNativeLibs="false"` + AGP 8.5.1+ / `zipalign -c -P 16`). Google Play still compresses the split APK over the wire (Brotli/gzip), so user download size tracks the **Compressed Play AAB Download** column (`~27–39 MiB`), while on-device storage matches the **Uncompressed** column (`~45–59 MiB`) with zero duplicate extraction to `/data/app/.../lib/`.

### 6.1 Unit-Economics Impact (`1K / 10K / 100K MAU`)

Per `geo-tech-spike` guidelines: **both** `android-sdk-opengl:13.8.0` and `android-sdk-vulkan:13.8.0` are licensed under **BSD-2-Clause** (`$0.00` SDK fee at **1K, 10K, and 100K MAU**). Choosing `LOCK GLES` preserves `ADR-002`'s **`$15.47–$25.33/mo`** Cloudflare R2 + Workers `PMTiles` unit economics ([`maps-routing-unit-economics.md`](./maps-routing-unit-economics.md) §3.2) with **`$0.00/MAU`** incremental map-SDK cost, while reducing Play Store CDN/install drop-off via a `0.68 MiB` smaller compressed download and 100% Android API 28+ hardware eligibility.

---

## 7. Synchronization with `ADR-002` & `v1.1+` Re-Evaluation Triggers

### 7.1 Surgical `ADR-002` Sync (Applied in This PR)

Because this gate empirically resolves the pre-approved fallback condition already written into [`docs/adr/002-map-fog-engine-and-region-pack-pipeline.md`](../../adr/002-map-fog-engine-and-region-pack-pipeline.md) §2.1 & §4 (without modifying `D-46 A` or any other founder decision), `ADR-002` is updated cleanly in tandem with this report:
- **§2.1 (Android GPU Backend)**: Lock `v1.0` to **`org.maplibre.gl:android-sdk-opengl:13.8.0`** (OpenGL ES 3.0 single-backend, 16 KB ELF alignment verified, `SurfaceView` default, `GL_R8` offscreen FBO + fullscreen pass via Prefab `mln::style::CustomLayerHost`), citing this gate report (`#34`).
- **§4 (Verification Gate Table)**: Mark the Pre-Code Vulkan vs. GLES gate as **Closed (`LOCK GLES` via `#34`)** while retaining the mandatory physical-device OpenGL ES 3.0 smoke & `T-4` 60fps verification on Adreno, Mali, and PowerVR GPUs before closing the Walking Skeleton / Map milestone.

### 7.2 Concrete Re-Evaluation Criteria for Android Vulkan (`v1.1+`)

TraVerse should only reconsider migrating Android from `android-sdk-opengl` to `android-sdk-vulkan` in `v1.1+` when **all four** upstream conditions are met:
1. **ABI-Stable Vulkan Custom-Layer Contract**: MapLibre Native stops passing raw non-ABI-stable `vk::detail::DispatchLoaderDynamic&` across the Prefab boundary (switching to a C-ABI `PFN_vkGetDeviceProcAddr` + `VkDevice`/`VkCommandBuffer`/`VkRenderPass` struct or bundling exact headers) and exposes `currentFrameIndex`, `maxFramesInFlight`, and a deferred resource-deletion hook.
2. **Hillshade Pipeline-Caching Fix**: Upstream resolves [`#5191`](https://github.com/maplibre/maplibre-native/issues/5191) so Vulkan hillshade achieves `p95 ≤ 16.7 ms` on mid-range Mali GPUs.
3. **Mali & PowerVR Driver Stability**: Upstream closes or works around [`#4464`](https://github.com/maplibre/maplibre-native/issues/4464) (MediaTek Mali shader crash loop), [`#5018`](https://github.com/maplibre/maplibre-native/issues/5018) (MediaTek `SurfaceView` recreate `SIGSEGV`), [`#4506`](https://github.com/maplibre/maplibre-native/issues/4506) (PowerVR custom-layer panel banding), and [`#4911`](https://github.com/maplibre/maplibre-native/issues/4911) (`TextureView` crash).
4. **3D DEM Terrain Alignment**: If `v1.1` adopts MapLibre's upstream 3D DEM Terrain PR ([`#4190`](https://github.com/maplibre/maplibre-native/pull/4190)), evaluate `FogVisibilityProducer` draped raster/depth integration (see PR [`#5138`](https://github.com/maplibre/maplibre-native/pull/5138)) on both backends before choosing.

---

## 8. Primary Sources Index (All Verified `2026-12-07`)

1. Maven Central `org.maplibre.gl` artifact repository: [`https://repo1.maven.org/maven2/org/maplibre/gl/`](https://repo1.maven.org/maven2/org/maplibre/gl/) (`android-sdk:13.8.0`, `android-sdk-opengl:13.8.0`, `android-sdk-vulkan:13.8.0`, `android-sdk-vulkan-opengl:13.8.0`)
2. MapLibre Native Android Artifacts Documentation (`android-v13.8.0`): [`platform/android/docs/artifacts.md`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/docs/artifacts.md)
3. MapLibre Native Releases: [`android-v13.8.0`](https://github.com/maplibre/maplibre-native/releases/tag/android-v13.8.0), [`android-v13.5.5`](https://github.com/maplibre/maplibre-native/releases/tag/android-v13.5.5), [`android-v13.0.0`](https://github.com/maplibre/maplibre-native/releases/tag/android-v13.0.0)
4. MapLibre Native `CustomLayer` Source (`android-v13.8.0`):
   - [`CustomLayer.java`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/MapLibreAndroid/src/main/java/org/maplibre/android/style/layers/CustomLayer.java)
   - [`custom_layer_host.hpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/include/mln/style/layers/custom_layer_host.hpp)
   - [`vulkan/custom_layer_init_parameters.hpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/include/mln/style/layers/vulkan/custom_layer_init_parameters.hpp) & [`vulkan/custom_layer_render_parameters.hpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/include/mln/style/layers/vulkan/custom_layer_render_parameters.hpp)
   - [`example_custom_layer.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/src/example_custom_layer.cpp) & [`example_vulkan_custom_layer.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/src/example_vulkan_custom_layer.cpp)
   - [`render_custom_layer.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/src/mln/renderer/layers/render_custom_layer.cpp), [`drawable_custom_layer_host_tweaker.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/src/mln/gfx/drawable_custom_layer_host_tweaker.cpp), [`renderer_impl.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/src/mln/renderer/renderer_impl.cpp)
   - [`src/mln/gl/context.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/src/mln/gl/context.cpp), [`src/mln/vulkan/context.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/src/mln/vulkan/context.cpp), [`src/mln/vulkan/renderer_backend.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/src/mln/vulkan/renderer_backend.cpp), [`platform/android/MapLibreAndroid/src/cpp/map_renderer.cpp`](https://github.com/maplibre/maplibre-native/blob/android-v13.8.0/platform/android/MapLibreAndroid/src/cpp/map_renderer.cpp)
5. Khronos `Vulkan-Headers` pinned submodule commit in `android-v13.8.0`: [`015e25c3c91b`](https://github.com/KhronosGroup/Vulkan-Headers/commit/015e25c3c91b70eb1a754d36fb14c4ba6ad9b0b9) (Vulkan-Docs `1.4.352`)
6. Upstream Issues & PRs cited: `#4459`, `#4464`, `#4506`, `#4586`, `#4588`, `#4629`, `#4771`, `#4786`, `#4852`, `#4868`, `#4891`, `#4911`, `#4951`, `#4956`, `#5018`, `#5107`, `#5114`, `#5138`, `#5160`, `#5191`, `#5199`, `#5200`
7. Android Developers — Support 16 KB Page Sizes: [`https://developer.android.com/guide/practices/page-sizes`](https://developer.android.com/guide/practices/page-sizes)
