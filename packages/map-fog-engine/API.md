# `map-fog-engine` API Contract (`B1-split`)

- **ABI Version**: `TV_FOG_CORE_ABI_VERSION = 1u`
- **Export Prefix**: `tv_fog_*` (compiled with `-fvisibility=hidden`; public entry points marked `TV_FOG_API`)
- **Cross-`.so` Boundary**: Only flat C11 POD `tv_fog_geometry_t` / `tv_fog_gl_geometry_view_t` handles cross into isolated `libtraverse_mapfog_gl.so` (`NDK r28`, `c++_static`, 16 KB `PT_LOAD`).
- **High-Zoom Precision**: `fog-prep` emits camera-anchor-relative `float32` Mercator coordinates paired with double-precision `(anchor_mercator_x, anchor_mercator_y)` to eliminate `z14–z18` vertex jitter.

## 1. C11 `fog-prep` ABI (`fog-prep/include/tv_fog_core.h`, `v0.2.0`)

| Symbol | Signature | Semantics |
| --- | --- | --- |
| `tv_fog_abi_version` | `uint32_t tv_fog_abi_version(void)` | Returns `TV_FOG_CORE_ABI_VERSION` (`1u`). |
| `tv_fog_h3_pin_major` | `uint32_t tv_fog_h3_pin_major(void)` | Returns pinned H3 major version (`4u`). |
| `tv_fog_buffer_alloc` | `tv_fog_status_t tv_fog_buffer_alloc(size_t len, tv_fog_buffer_t* out_buf)` | Allocates a zero-initialized byte buffer owned by `fog-prep`. |
| `tv_fog_buffer_free` | `void tv_fog_buffer_free(tv_fog_buffer_t* buf)` | Frees a buffer allocated by `tv_fog_*` and resets fields to zero. |
| `tv_fog_prep_create` | `tv_fog_status_t tv_fog_prep_create(tv_fog_prep_t** out_handle)` | Creates an isolated worker-thread double-buffered `fog-prep` instance. |
| `tv_fog_prep_destroy` | `void tv_fog_prep_destroy(tv_fog_prep_t* handle)` | Joins worker thread cleanly and releases all buffers. |
| `tv_fog_prep_set_explored_cells` | `tv_fog_status_t tv_fog_prep_set_explored_cells(tv_fog_prep_t* h, const tv_fog_cell_input_t* cells, size_t count)` | Replaces explored cells and rebuilds parent-bucket (`Res 6/7`) spatial AABB acceleration indices. |
| `tv_fog_prep_set_corridors` | `tv_fog_status_t tv_fog_prep_set_corridors(tv_fog_prep_t* h, const tv_fog_corridor_point_t* points, size_t count)` | Simplifies ordered polyline points into spatially bucketed `40–60 m` corridor capsules. |
| `tv_fog_prep_submit_viewport` | `tv_fog_status_t tv_fog_prep_submit_viewport(tv_fog_prep_t* h, const tv_fog_viewport_t* viewport)` | Submits monotonic `generation_id` viewport to worker thread; supersedes stale queued/in-flight work immediately. |
| `tv_fog_prep_acquire_latest` | `tv_fog_status_t tv_fog_prep_acquire_latest(tv_fog_prep_t* h, tv_fog_geometry_t* out_geom)` | Non-blocking acquire of latest ready buffer slot (increments explicit refcount). |
| `tv_fog_prep_wait_latest` | `tv_fog_status_t tv_fog_prep_wait_latest(tv_fog_prep_t* h, uint64_t min_gen, uint32_t timeout_ms, tv_fog_geometry_t* out_geom)` | Waits up to `timeout_ms` for a buffer with `generation_id >= min_gen` (increments explicit refcount). |
| `tv_fog_prep_release_buffer` | `void tv_fog_prep_release_buffer(tv_fog_prep_t* h, tv_fog_geometry_t* geom)` | Releases slot refcount and resets pointers in `geom`. |
| `tv_fog_prep_prepare_sync` | `tv_fog_status_t tv_fog_prep_prepare_sync(tv_fog_prep_t* h, const tv_fog_viewport_t* viewport, tv_fog_geometry_t* out_geom)` | Deterministic synchronous culling/LOD path for tests and isolated offscreen snapshots. |

### Zoom LOD Policy (`tv_fog_lod_mode_t`)

- `zoom < 10.0` (`TV_FOG_LOD_CLUSTERS`): emits aggregated parent-bucket cluster discs (`0` capsules).
- `zoom >= 10.0` (`TV_FOG_LOD_DETAIL`): emits frustum-culled Res 10 cell discs (`3 floats/cell`) + simplified corridor capsules (`5 floats/capsule`).

## 2. iOS Swift / Metal (`ios/Sources/MapFogEngine/`)

- `MapFogEngineController` (conforms to `FogVisibilityProducer`): manages live `fog-prep` worker handle, `MetalFogPipeline` (`Shaders/FogOfWar.metal` Pass 1 half-res `r8Unorm` cutout with `MTLBlendOperation.min` + Pass 2 fullscreen composite), `FogVisualConfig` (`opacity` clamped `0.70...0.85`, `isRecordingActive` forces static fog), `RenderBudgetMode` (`interactive60Fps` / `hudCruise20Fps` / `background0Fps`), `CameraPose` (`pitchDeg 0...60`), `StyledPolyline`, and `GeoMarker`.
- `OffscreenFogSnapshotRenderer`: owns an isolated `tv_fog_prep_t` handle and isolated `MetalFogPipeline`; never reads or mutates the live `FogVisibilityProducer` R8 texture cache.
- `FogOfWarStyleLayer` (`#if canImport(MapLibre) && canImport(Metal)`): `MLNCustomStyleLayer` adapter compositing above roads and 3D `fill-extrusion` buildings.

## 3. Android Kotlin / GLESv3 (`android/`)

- 1:1 semantic parity with Swift: `MapEngineController` (implements `FogVisibilityProducer`, `AutoCloseable`, defaults to `SurfaceView` via `MapLibreMapOptions().textureMode(false)` on `org.maplibre.gl:android-sdk-opengl:13.8.0`), `FogVisualConfig`, `RenderBudgetMode`, `CameraPose`, `StyledPolyline`, `GeoMarker`, `OffscreenFogSnapshotRenderer`.
- Isolated `libtraverse_mapfog_gl.so` (`android/src/main/cpp/mapfog_gl_adapter.cpp` + `shaders/fog_of_war_gles3.glsl`): GLSL ES 3.00 Pass 1 (`GL_R8` FBO with `GL_MIN` blending + explicit TBDR clear) + Pass 2 fullscreen triangle blend, bounds-checked `DirectByteBuffer` JNI POD handoff, and full lifecycle recovery across `initialize -> contextLost/surfaceRecreate -> styleReload -> deinitialize`.

## 4. Zero-Coupling Typed C11 Logging, MapLibre Clamp & Numeric GLES Diagnostics (`ADR-006`, added in `v0.2.0`)

### `fog-prep` Typed C11 Log Symbols (`tv_fog_core.h`)

| Symbol | Signature | Semantics |
| --- | --- | --- |
| `tv_fog_log_register_sink` | `tv_fog_status_t tv_fog_log_register_sink(tv_fog_log_sink_fn fn, void* ctx)` | Registers one-time immutable process-lifetime `128 B` POD log sink strictly before creating any `fog-prep` handle (`TV_FOG_ERR_INVALID_ARG` on repeat). |
| `tv_fog_log_set_channel_level` | `void tv_fog_log_set_channel_level(uint16_t channel_id, tv_fog_log_level_t min_level)` | Atomically updates minimum emit level per numeric `sdk.fog.*` channel (`sdk.fog.maplibre` enforces runtime profile floor). |
| `tv_fog_log_get_channel_level` | `tv_fog_log_level_t tv_fog_log_get_channel_level(uint16_t channel_id)` | Reads current effective atomic minimum emit level for a channel. |
| `tv_fog_log_set_runtime_profile` | `void tv_fog_log_set_runtime_profile(tv_fog_log_profile_t profile)` | Sets Release (`sdk.fog.maplibre` hard-clamped to `ERROR`), Beta/Diagnostic (`WARN`), or Debug (`DEBUG`). |
| `tv_fog_maplibre_ingest_event` | `void tv_fog_maplibre_ingest_event(tv_fog_log_level_t severity, uint32_t category_code, int32_t status_code)` | Emits typed numeric `sdk.fog.maplibre` events under the Release `ERROR` clamp with zero URLs, tile `z/x/y`, or free text. |
| `tv_fog_log_event_name` | `const char* tv_fog_log_event_name(uint16_t event_id)` | Static compile-time event dictionary decoder (zero allocation, never returns `NULL`). |
| `tv_fog_log_channel_name` | `const char* tv_fog_log_channel_name(uint16_t channel_id)` | Static compile-time channel dictionary decoder (zero allocation, never returns `NULL`). |
| `tv_fog_log_key_name` | `const char* tv_fog_log_key_name(uint16_t key_id)` | Static compile-time KV key dictionary decoder (zero allocation, never returns `NULL`; fields carry `sensitivity = NONE\|GEO\|PHI\|PATH`). |
| `tv_fog_log_dict_version` | `uint16_t tv_fog_log_dict_version(void)` | Returns `TV_FOG_LOG_DICT_VERSION` (`1u`). |

### Platform Clamp & Isolated Android GLES POD Bridge (`libtraverse_mapfog_gl.so`)

- iOS `MapLibreLogClamp` (`MLNLoggingConfiguration`) & Android `MapLibreLogClamp` (`Logger.setLoggerDefinition`): discard raw URLs, tile `z/x/y` coordinates, and free text; clamp Release to `ERROR`.
- `tv_fog_gl_register_log_sink(tv_fog_gl_log_sink_fn fn, void* ctx)` & `tv_fog_gl_get_diag_stats(void* state_handle, tv_fog_gl_diag_stats_t* out_stats)`: one-time immutable numeric-only `40 B` POD diagnostics bridge (`0` C++ strings, `0` `const char*`, `0` heap allocations on 60fps GL thread).

## 5. Cartography 3.5 Native Relief, Periodic Clouds & Sharp-Hex Union (`tv_fog_core.h`)

| Symbol | Signature | Semantics |
| --- | --- | --- |
| `tv_fog_dem_build_relief_v2` | `tv_fog_status_t tv_fog_dem_build_relief_v2(const tv_fog_dem_sample_t* samples, size_t n, const tv_fog_dem_v2_options_t* opts, tv_fog_dem_output_v2_t* out)` | Builds NW Imhof hillshade + optional hypsometric tint, `10/20 m` contours, and sentinel-bordered RFC 7946 `MultiPolygon` 3D maquette terraces (`0..9.6 m`). |
| `tv_fog_dem_output_v2_free` | `void tv_fog_dem_output_v2_free(tv_fog_dem_output_v2_t* relief)` | Frees all buffers in `tv_fog_dem_output_v2_t` and zeroes fields. |
| `tv_fog_cloud_tuning_init_default` | `void tv_fog_cloud_tuning_init_default(tv_fog_cloud_tuning_t* out_tuning)` | Initializes the 64-byte Cartography 3.5++ developer cloud tuning struct to empirically calibrated dense 3D canopy defaults (`~16.1%` visual clearings, `parallax_layers = 3`). |
| `tv_fog_build_cloud_tile_rgba_v2` | `tv_fog_status_t tv_fog_build_cloud_tile_rgba_v2(uint32_t size_px, uint32_t seed, tv_fog_cloud_preset_t preset, const tv_fog_cloud_tuning_t* tuning, uint8_t* out_rgba, size_t len)` | Generates strictly periodic $\mathbb{T}^2$ straight-RGBA tiles for all 20 presets (`MACRO`, `MICRO`, `STIPPLE`, concentric 3D `CROWN`, detached `z = 0 m` `GROUND_SHADOW` over Design System SSOT Rayleigh ground veil `0.22`/`0.21`/`0.38`) with NaN/Inf/range-clamped `tv_fog_cloud_tuning_t` (`nullptr` or `struct_size == 0` -> `parallax_layers = 3`; `0` heap allocs, `< 32 KB` stack, `0` in `SUNLIGHT`). |
| `tv_fog_build_cloud_tile_rgba` | `tv_fog_status_t tv_fog_build_cloud_tile_rgba(uint32_t size_pot, uint32_t seed, tv_fog_cloud_preset_t preset, uint8_t* out_rgba, size_t len)` | ABI-compatible 2D v1 wrapper delegating to `tv_fog_build_cloud_tile_rgba_v2` with defaults and `parallax_layers = 0` (preserves embedded `135°` SE cast shadow and non-3D-light-compensated Obsidian stops for flat `FillLayer` callers; `POT [16, 1024]` or `64-px` multiples `[192, 1024]`; `0` in `SUNLIGHT`). |
| `tv_fog_build_stipple_tile_rgba` | `tv_fog_status_t tv_fog_build_stipple_tile_rgba(uint32_t size_pot, uint32_t seed, uint32_t palette, uint8_t* out_rgba, size_t len)` | Convenience wrapper for periodic $\mathbb{T}^2$ `64×64` botanical park stipple tiles (`alpha 4–6%`, `0` in `SUNLIGHT`). |
| `tv_fog_union_set_style` | `tv_fog_status_t tv_fog_union_set_style(tv_fog_union_t* h, uint32_t style)` | Switches handle between `TV_FOG_UNION_STYLE_CHAIKIN_SMOOTH` (default) and `TV_FOG_UNION_STYLE_SHARP_HEX` (`0` Chaikin, exact `120°` hex vertices, zero H3 dependency). |
| `tv_fog_union_set_max_facets` | `tv_fog_status_t tv_fog_union_set_max_facets(tv_fog_union_t* h, uint32_t max_facets)` | Caps viewport-culled interior shared-edge hex facets emitted per build (`0` = default `4096`). |
| `tv_fog_union_get_facets` | `tv_fog_status_t tv_fog_union_get_facets(const tv_fog_union_t* h, tv_fog_union_facets_view_t* out)` | Returns flat `[lat_a, lon_a, lat_b, lon_b]` quads and GeoJSON `LineString` FeatureCollection for interior shared hex edges. |
| `tv_fog_union_build_exact_polygons` | `tv_fog_status_t tv_fog_union_build_exact_polygons(tv_fog_union_t* h, const double* lats, const double* lons, const uint32_t* offsets, uint32_t count, const tv_fog_viewport_bbox_t* vp_opt, tv_fog_union_view_t* out)` | Zero-H3 exact polygon union for caller-supplied cell boundaries (hexagons/pentagons): cancels opposite shared edges into viewport-culled interior facets and emits exact RFC 7946 outer/courtyard rings (`0` Chaikin, `0.0 m` drift, `±180°` safe). |
| `tv_fog_union_build_amphitheater` | `tv_fog_status_t tv_fog_union_build_amphitheater(tv_fog_union_t* h, const tv_fog_amphitheater_query_t* q, tv_fog_amphitheater_view_t* out)` | Cartography 3.5++ stepped 3D amphitheater builder (`0` H3): emits exact `120°` `M_0` (`base_mask`, `frontier`, interior facets), latitude-invariant metric outward-dilated `M_1` (`+inset_macro_m` at `RES10`, scaled at `RES8`, `0` at `RES7`) and `M_2` (`+inset_upper_m`), and exact disjoint jigsaw complement `M_collar = M_0 \ M_1` (`0` overlap with `M_1`) as packed `(lat, lon)` ring views and optional RFC 7946 GeoJSON strings. |

## 6. Live GPU 3D Volumetric Fog SDF, `64³` Perlin-Worley LUT & `float64` Ray Basis (`tv_fog_volumetric_sdf.h`)

| Symbol | Signature | Semantics |
| --- | --- | --- |
| `tv_fog_volumetric_sdf_abi_version` | `uint32_t tv_fog_volumetric_sdf_abi_version(void)` | Returns `TV_FOG_VOLUMETRIC_SDF_ABI_VERSION` (`1u`). |
| `tv_fog_volumetric_dissolve_width_meters` | `double tv_fog_volumetric_dissolve_width_meters(double zoom)` | Zoom-adaptive frontier dissolve width `W_dissolve(z)` in meters (`105 m` at `z15.6`). |
| `tv_fog_build_volumetric_noise_3d_rgba8` | `tv_fog_sdf_status_t tv_fog_build_volumetric_noise_3d_rgba8(uint32_t size_px, uint32_t seed, uint8_t* out_rgba8, size_t len)` | Deterministic periodic $\mathbb{T}^3$ `64×64×64` `RGBA8` (`1 MiB`) Perlin-Worley 3D noise LUT (`R`: Cumulus Base, `G`: Worley Medium, `B`: Worley Fine, `A`: Wisp Erosion). |
| `tv_fog_sdf_session_create` / `tv_fog_sdf_session_destroy` | `tv_fog_sdf_status_t tv_fog_sdf_session_create(tv_fog_sdf_session_t** out)` / `void tv_fog_sdf_session_destroy(tv_fog_sdf_session_t* s)` | Reusable session storage for the grid, exact rings and patch scratch space. |
| `tv_fog_sdf_session_current_view` | `tv_fog_sdf_status_t tv_fog_sdf_session_current_view(const tv_fog_sdf_session_t* s, tv_fog_sdf_view_t* out)` | Borrows the active standalone IEEE-754 `R16F` grid. Paired sessions reject this read. |
| `tv_fog_sdf_build_viewport_r16f` | `tv_fog_sdf_status_t tv_fog_sdf_build_viewport_r16f(tv_fog_sdf_session_t* s, tv_fog_union_t* u, const tv_fog_sdf_viewport_params_t* vp, tv_fog_sdf_view_t* out)` | Frustum-trapezoid-centered `1.6×` overscan + `W_dissolve` halo exact sub-texel Felzenszwalb-Huttenlocher 2D EDT (`0` H3, honors `privacy_circles`). |
| `tv_fog_sdf_patch_unlocked_hex_r16f` | `tv_fog_sdf_status_t tv_fog_sdf_patch_unlocked_hex_r16f(tv_fog_sdf_session_t* s, const tv_fog_union_t* u, double lat, double lon, const double* vlats, const double* vlons, uint32_t vcnt, tv_fog_sdf_dirty_rect_t* rect, tv_fog_sdf_view_t* out)` | Incremental 1-cell `R16F` patch with mandatory Privacy Zone `NO_OP` guard, `RES10` LOD guard, and dynamic `<= 192`-texel sub-rect guard. |
| `tv_fog_volumetric_theme_init_default` | `void tv_fog_volumetric_theme_init_default(uint32_t palette, tv_fog_volumetric_theme_t* out)` | Populates DesignTokens SSOT volumetric cloud lighting and Stage 2 parameters (`light_energy_floor >= 0.38`, `Obsidian <= 0.72`). |
| `tv_fog_compute_volumetric_frame_uniforms` | `tv_fog_sdf_status_t tv_fog_compute_volumetric_frame_uniforms(const tv_fog_sdf_grid_meta_t* meta, const tv_fog_camera_frame_t* cam, const tv_fog_volumetric_theme_t* theme, tv_fog_volumetric_uniforms_t* out)` | Bit-identical `float64` anchor-local ray basis, safe high-latitude/landscape slab scaling (`Z_top < O_z`), and `288 B` (`18×float4`) GPU UBO. |

Noise octaves use the nearest whole number of periods around the Mercator world to each nominal wavelength (`420 m × 2^k`). The two scale values in the uniform block are independent reciprocals. Use both as supplied, including at the antimeridian and across zoom transitions.

### SDF source and snapshot lifetime

The last successful `tv_fog_union_set_cells`, `tv_fog_union_set_exact_cells` or `tv_fog_union_build_exact_polygons` selects the SDF source, even for empty or repeated inputs. Legacy union and amphitheater reads always use the center cells. Reads and mask changes keep the selection. Exact input is copied and filtered by whole cell footprint before stitching. Supply non-overlapping H3 cells of one resolution, or already merged outlines for overlapping shapes.

Serialize operations on shared handles. An SDF session requires an explicitly installed valid mask. Set an empty list only when the policy has been loaded and contains no circles. Before the first mask, legacy contour reads remain available. A rejected mask suppresses all output. A failed geometry replacement blocks that source and the SDF. Every attempted replacement revokes earlier SDF views, even on failure. Correct each rejected input and rebuild before displaying another grid. Discard queued frames and clear any previously uploaded grid on invalidation. Publish texels, exact rings and metadata from the same current generation together.

Use `tv_fog_union_set_exact_cells` with a complete CSR array of exact boundaries for one active resolution (10, 8 or 7). The adapter methods `setExactH3Cells` and `patchPairedHexR16f` expand H3 indexes via `cellToBoundary` in Core. The engine indexes the supplied geometry in 0.08° × 0.12° buckets. AUTO retains the input resolution. A parent is valid only when explicitly supplied as explored in full. An incompatible override fails. Direct `build_exact_polygons` retains its RES10 contract.

`tv_fog_sdf_build_paired_viewport_r16f` and `tv_fog_sdf_current_paired_view` return a borrowed `tv_fog_sdf_paired_view_t`. The source identity, geometry revision, mask revision and LOD must match the current publication. Copy both members before the next mutation. `tv_fog_sdf_patch_paired_hex_r16f` requires the exact boundary of one RES10 cell. On success C exposes the complete pair and a dirty rectangle. Swift and Kotlin return the new complete rings and only the rectangle's texels for upload. A current paired read returns the whole grid. Apply a patch only to the immediately preceding generation of the same session and source.

Patches modify the session only. Keep the complete discovery set, including successful patches. Every `NEEDS_FULL_REBUILD` (including adjacent cells) revokes the current grid and returns an empty view and dirty rectangle. A patch from a different union revokes the grid even if validation fails. Switching back requires another successful build. Install the updated discovery set and rebuild. Pass exact vertices for exact patches. A masked patch returns `NO_OP` on a current grid and preserves it byte for byte. Neither rejection nor `NO_OP` produces an upload or an unlock animation.

### Sampling and fallback

Classify ground coverage using the closed, masked `exact_m0` rings in a continuous longitude copy near the anchor. Keep revealed ground clear. Use `aux_sdf` only for the exterior dissolve ramp. Bilinear samples can round a reflex corner or lose a sub-texel opening. The sign of this field alone cannot determine membership.

Both rebuilds and patches exclude whole cells touching a protected disk. After the distance transform a positive floor protects all texels that can contribute to bilinear sampling in the disk, including clamped edges and corners. The projected radius accounts for the maximum Mercator scale over the disk. Its support extends by a texel diagonal. The half-float floor rounds upward above the unchanged 0.35-texel guard.

Standalone builds return `TV_FOG_SDF_NEEDS_EXACT_M0` (5) for non-empty center-only input, reflex contours, enclosed fog islands, insufficient resolution or a privacy floor that interferes with coverage. Rebuild with the exact paired source or use a closed fallback. All rejected builds and patches clear both publications. Every non-OK result has zero output bytes, generation and dirty rectangle. A current `NO_OP` preserves the previously published generation for a separate read. Swift standalone builds throw `nativeStatus(5)`. The paired functions extend ABI 1 without changing existing layouts or the 288-byte uniform block.

For disjoint patches, compare signs at every texel center against a full build. With texel spacing `mpt`, dissolve width `W` and guard `g`, absolute error in `abs(d_full) <= W + g + 2*mpt` must stay within `max(0.125 m, 0.25*mpt)`. Outside this band, changed far-field distances on the fog side must both exceed `W + g`. Previously revealed cells and texels outside the dirty rectangle retain their bytes.
