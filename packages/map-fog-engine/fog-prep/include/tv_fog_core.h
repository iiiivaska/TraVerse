#ifndef TV_FOG_CORE_H
#define TV_FOG_CORE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define TV_FOG_CORE_ABI_VERSION 1u
#define TV_FOG_H3_PIN_MAJOR 4u

/* Packed float32 stride per cell/cluster disc: [rel_merc_x, rel_merc_y, radius_merc]. */
#define TV_FOG_CELL_FLOAT_STRIDE 3u
/* Packed float32 stride per corridor capsule: [ax, ay, bx, by, radius_merc]. */
#define TV_FOG_CAPSULE_FLOAT_STRIDE 5u

#if defined(_WIN32) || defined(__CYGWIN__)
#  define TV_FOG_API __declspec(dllexport)
#elif defined(__GNUC__) || defined(__clang__)
#  define TV_FOG_API __attribute__((visibility("default")))
#else
#  define TV_FOG_API
#endif

typedef enum tv_fog_status_t {
    TV_FOG_OK = 0,
    TV_FOG_ERR_INVALID_ARG = 1,
    TV_FOG_ERR_OUT_OF_MEMORY = 2,
    TV_FOG_ERR_STALE_GENERATION = 3,
    TV_FOG_ERR_NO_BUFFER_READY = 4,
    TV_FOG_ERR_BUSY = 5
} tv_fog_status_t;

typedef enum tv_fog_lod_mode_t {
    TV_FOG_LOD_CLUSTERS = 0, /* z0..z9: aggregated Res 4..6 parent-bucket glow clusters */
    TV_FOG_LOD_DETAIL = 1    /* z10+: frustum-culled Res 10 cells + corridor capsules (40-60 m) */
} tv_fog_lod_mode_t;

typedef struct tv_fog_buffer_t {
    uint8_t* data;
    size_t len;
} tv_fog_buffer_t;

/* Explored H3 cell input with parent spatial bucket ID (Res 6/7) and center coordinates. */
typedef struct tv_fog_cell_input_t {
    uint64_t cell_id;
    uint64_t parent_bucket_id;
    double center_lat;
    double center_lon;
    float radius_m;
    uint32_t reserved;
} tv_fog_cell_input_t;

/* Ordered polyline point used to build simplified corridor capsules (40-60 m default). */
typedef struct tv_fog_corridor_point_t {
    double lat;
    double lon;
    float radius_m;
    uint32_t segment_break; /* Non-zero starts a new disconnected corridor strip */
} tv_fog_corridor_point_t;

/* Camera frustum / viewport parameters submitted to the fog-prep worker thread. */
typedef struct tv_fog_viewport_t {
    double min_lat;
    double max_lat;
    double min_lon;
    double max_lon;
    double zoom;
    float pitch_deg;        /* Clamped to [0.0, 60.0] */
    float pad_ratio;        /* Extra frustum margin ratio, e.g. 0.15 */
    uint64_t generation_id; /* Strictly monotonic per camera or dataset update */
} tv_fog_viewport_t;

/* Flat POD viewport geometry handle handed across C11 ABI to Metal / isolated GLES adapter.
 * All vertex coordinates are camera-anchor-relative normalized Mercator float32 values to
 * prevent high-zoom (z14-z18) float32 precision jitter.
 */
typedef struct tv_fog_geometry_t {
    uint64_t generation_id;
    double anchor_mercator_x;
    double anchor_mercator_y;
    double zoom;
    const float* cell_vertices_xyr; /* culled_cell_count * TV_FOG_CELL_FLOAT_STRIDE floats */
    const float* capsule_vertices;  /* culled_capsule_count * TV_FOG_CAPSULE_FLOAT_STRIDE floats */
    uint32_t culled_cell_count;
    uint32_t culled_capsule_count;
    uint32_t lod_mode;              /* tv_fog_lod_mode_t */
    uint32_t dirty;                 /* 1 if R8 Pass 1 redraw is required, 0 if unchanged */
    uint32_t slot_index;            /* Buffer slot identifier for tv_fog_prep_release_buffer */
    uint32_t stale_discarded_count; /* Cumulative stale viewport jobs discarded by worker */
    uint64_t data_version;          /* Monotonic explored cell / corridor dataset version */
    uint64_t prep_time_us;          /* CPU culling + packing duration in microseconds */
} tv_fog_geometry_t;

/* Opaque worker-thread double-buffered fog-prep instance. */
typedef struct tv_fog_prep_t tv_fog_prep_t;

/* Returns the compiled C11 ABI version for map-fog-engine/fog-prep. */
TV_FOG_API uint32_t tv_fog_abi_version(void);

/* Returns the pinned Uber H3 major version (4) for cross-SDK parity checks. */
TV_FOG_API uint32_t tv_fog_h3_pin_major(void);

/* Allocates a zero-initialized byte buffer owned by fog-prep. */
TV_FOG_API tv_fog_status_t tv_fog_buffer_alloc(size_t len, tv_fog_buffer_t* out_buf);

/* Releases a buffer allocated by tv_fog_* APIs and resets its fields to zero. */
TV_FOG_API void tv_fog_buffer_free(tv_fog_buffer_t* buf);

/* Creates an isolated fog-prep instance with a dedicated culling worker thread. */
TV_FOG_API tv_fog_status_t tv_fog_prep_create(tv_fog_prep_t** out_handle);

/* Stops the worker thread cleanly and releases all resources owned by the instance. */
TV_FOG_API void tv_fog_prep_destroy(tv_fog_prep_t* handle);

/* Replaces the explored cell dataset and rebuilds parent-bucket spatial acceleration indices. */
TV_FOG_API tv_fog_status_t tv_fog_prep_set_explored_cells(
    tv_fog_prep_t* handle,
    const tv_fog_cell_input_t* cells,
    size_t count
);

/* Replaces the explored corridor point stream, simplifying and bucketing 40-60 m capsules. */
TV_FOG_API tv_fog_status_t tv_fog_prep_set_corridors(
    tv_fog_prep_t* handle,
    const tv_fog_corridor_point_t* points,
    size_t count
);

/* Submits a viewport to the worker thread; supersedes any older pending or in-flight generation. */
TV_FOG_API tv_fog_status_t tv_fog_prep_submit_viewport(
    tv_fog_prep_t* handle,
    const tv_fog_viewport_t* viewport
);

/* Non-blocking acquire of the latest prepared geometry buffer (increments slot refcount).
 * Caller MUST pair every TV_FOG_OK return with tv_fog_prep_release_buffer().
 */
TV_FOG_API tv_fog_status_t tv_fog_prep_acquire_latest(
    tv_fog_prep_t* handle,
    tv_fog_geometry_t* out_geom
);

/* Waits up to timeout_ms for a geometry buffer with generation_id >= min_generation_id.
 * Caller MUST pair every TV_FOG_OK return with tv_fog_prep_release_buffer().
 */
TV_FOG_API tv_fog_status_t tv_fog_prep_wait_latest(
    tv_fog_prep_t* handle,
    uint64_t min_generation_id,
    uint32_t timeout_ms,
    tv_fog_geometry_t* out_geom
);

/* Releases an acquired geometry buffer slot so the worker may safely reuse it. */
TV_FOG_API void tv_fog_prep_release_buffer(
    tv_fog_prep_t* handle,
    tv_fog_geometry_t* geom
);

/* Deterministic synchronous preparation path for unit tests and isolated offscreen snapshots.
 * Caller MUST pair every TV_FOG_OK return with tv_fog_prep_release_buffer().
 */
TV_FOG_API tv_fog_status_t tv_fog_prep_prepare_sync(
    tv_fog_prep_t* handle,
    const tv_fog_viewport_t* viewport,
    tv_fog_geometry_t* out_geom
);

/* -------------------------------------------------------------------------- */
/* Zero-Coupling Typed C11 Log Contract & MapLibre Clamp (ADR-006)            */
/* -------------------------------------------------------------------------- */

#define TV_FOG_LOG_ABI_VERSION 1u
#define TV_FOG_LOG_DICT_VERSION 1u
#define TV_FOG_LOG_MAX_KV 6u

typedef enum tv_fog_log_level_t {
    TV_FOG_LOG_TRACE = 0,
    TV_FOG_LOG_DEBUG = 1,
    TV_FOG_LOG_INFO = 2,
    TV_FOG_LOG_WARN = 3,
    TV_FOG_LOG_ERROR = 4,
    TV_FOG_LOG_FATAL = 5,
    TV_FOG_LOG_OFF = 6
} tv_fog_log_level_t;

typedef enum tv_fog_log_kv_type_t {
    TV_FOG_KV_NONE = 0,
    TV_FOG_KV_I64 = 1,
    TV_FOG_KV_U64 = 2,
    TV_FOG_KV_F64 = 3,
    TV_FOG_KV_BOOL = 4,
    TV_FOG_KV_ENUM_U32 = 5
} tv_fog_log_kv_type_t;

typedef enum tv_fog_log_sensitivity_t {
    TV_FOG_SENS_NONE = 0,
    TV_FOG_SENS_GEO = 1,
    TV_FOG_SENS_PHI = 2,
    TV_FOG_SENS_PATH = 3
} tv_fog_log_sensitivity_t;

typedef enum tv_fog_log_profile_t {
    TV_FOG_PROFILE_RELEASE = 0,
    TV_FOG_PROFILE_BETA_DIAGNOSTIC = 1,
    TV_FOG_PROFILE_DEBUG = 2
} tv_fog_log_profile_t;

typedef enum tv_fog_log_channel_t {
    TV_FOG_LOG_CH_PREP = 0,
    TV_FOG_LOG_CH_METAL = 1,
    TV_FOG_LOG_CH_GLES = 2,
    TV_FOG_LOG_CH_MAPLIBRE = 3,
    TV_FOG_LOG_CH_COUNT = 4
} tv_fog_log_channel_t;

typedef enum tv_fog_log_event_t {
    TV_FOG_EV_UNKNOWN = 0,
    TV_FOG_EV_PREP_CREATE = 1,
    TV_FOG_EV_PREP_DESTROY = 2,
    TV_FOG_EV_DATASET_CELLS = 3,
    TV_FOG_EV_DATASET_CORRIDORS = 4,
    TV_FOG_EV_PREP_FRAME = 5,
    TV_FOG_EV_PREP_STALE_DROP = 6,
    TV_FOG_EV_METAL_FRAME = 10,
    TV_FOG_EV_METAL_ERR = 11,
    TV_FOG_EV_GLES_FRAME = 20,
    TV_FOG_EV_GLES_ERR = 21,
    TV_FOG_EV_GLES_CONTEXT_LOST = 22,
    TV_FOG_EV_GLES_STYLE_RELOAD = 23,
    TV_FOG_EV_MAPLIBRE_LOG = 30,
    TV_FOG_EV_MAPLIBRE_TILE_ERR = 31,
    TV_FOG_EV_MAPLIBRE_STYLE_ERR = 32,
    TV_FOG_EV_MAPLIBRE_GL_ERR = 33
} tv_fog_log_event_t;

typedef enum tv_fog_log_key_t {
    TV_FOG_KEY_NONE = 0,
    TV_FOG_KEY_CELL_COUNT = 1,
    TV_FOG_KEY_BUCKET_COUNT = 2,
    TV_FOG_KEY_CAPSULE_COUNT = 3,
    TV_FOG_KEY_PREP_US = 4,
    TV_FOG_KEY_LOD_MODE = 5,
    TV_FOG_KEY_SLOT_INDEX = 6,
    TV_FOG_KEY_STALE_DROPS = 7,
    TV_FOG_KEY_GL_ERROR = 8,
    TV_FOG_KEY_FRAME_US = 9,
    TV_FOG_KEY_MAPLIBRE_CAT = 10,
    TV_FOG_KEY_ZOOM = 11,
    TV_FOG_KEY_ANCHOR_X = 12
} tv_fog_log_key_t;

typedef struct tv_fog_log_kv_t {
    uint16_t key_id;
    uint8_t type;
    uint8_t sensitivity;
    uint32_t reserved;
    union {
        int64_t i64;
        uint64_t u64;
        double f64;
    } value;
} tv_fog_log_kv_t;

typedef struct tv_fog_log_record_t {
    uint32_t struct_size;
    uint16_t abi_version;
    uint16_t dict_version;
    uint16_t channel_id;
    uint16_t event_id;
    uint8_t level;
    uint8_t kv_count;
    uint16_t reserved;
    int32_t status_code;
    uint32_t tid_hash;
    uint64_t mono_ns;
    tv_fog_log_kv_t kvs[TV_FOG_LOG_MAX_KV];
} tv_fog_log_record_t;

#ifdef __cplusplus
static_assert(sizeof(tv_fog_log_kv_t) == 16u, "tv_fog_log_kv_t ABI layout must stay 16 bytes");
static_assert(sizeof(tv_fog_log_record_t) == 128u, "tv_fog_log_record_t ABI layout must stay 128 bytes");
#elif defined(__STDC_VERSION__) && __STDC_VERSION__ >= 201112L
_Static_assert(sizeof(tv_fog_log_kv_t) == 16u, "tv_fog_log_kv_t ABI layout must stay 16 bytes");
_Static_assert(sizeof(tv_fog_log_record_t) == 128u, "tv_fog_log_record_t ABI layout must stay 128 bytes");
#endif

typedef void (*tv_fog_log_sink_fn)(const tv_fog_log_record_t* record, void* ctx);

/* INVARIANT (ADR-006 §3.1): register immutable process-lifetime sink strictly before creating any fog-prep handle. */
TV_FOG_API tv_fog_status_t tv_fog_log_register_sink(tv_fog_log_sink_fn fn, void* ctx);
TV_FOG_API void tv_fog_log_set_channel_level(uint16_t channel_id, tv_fog_log_level_t min_level);
TV_FOG_API tv_fog_log_level_t tv_fog_log_get_channel_level(uint16_t channel_id);
/* INVARIANT (ADR-006 §3.3): Release profile hard-clamps sdk.fog.maplibre threshold to >= ERROR. */
TV_FOG_API void tv_fog_log_set_runtime_profile(tv_fog_log_profile_t profile);
TV_FOG_API void tv_fog_maplibre_ingest_event(
    tv_fog_log_level_t severity,
    uint32_t category_code,
    int32_t status_code
);
TV_FOG_API const char* tv_fog_log_event_name(uint16_t event_id);
TV_FOG_API const char* tv_fog_log_channel_name(uint16_t channel_id);
TV_FOG_API const char* tv_fog_log_key_name(uint16_t key_id);
TV_FOG_API uint16_t tv_fog_log_dict_version(void);

/* -------------------------------------------------------------------------- */
/* 3-Tier Zoom-LOD Chaikin Fog Union Engine (v2.2.0, ADR-005 zero-H3 L0)      */
/* -------------------------------------------------------------------------- */

typedef enum tv_fog_union_lod_t {
    TV_FOG_UNION_LOD_AUTO = 0,
    TV_FOG_UNION_LOD_RES7 = 1,
    TV_FOG_UNION_LOD_RES8 = 2,
    TV_FOG_UNION_LOD_RES10 = 3
} tv_fog_union_lod_t;

typedef enum tv_fog_ring_kind_t {
    TV_FOG_RING_REVEALED_HOLE = 0,       /* CCW in planar -> CW GeoJSON hole in world fog polygon */
    TV_FOG_RING_ENCLOSED_FOG_ISLAND = 1  /* CW in planar -> CCW standalone fog courtyard polygon */
} tv_fog_ring_kind_t;

typedef struct tv_fog_union_cell_t {
    uint64_t cell_id;
    uint64_t res7_parent;
    uint64_t res8_parent;
    double lat_deg;
    double lon_deg;
} tv_fog_union_cell_t;

typedef struct tv_fog_privacy_circle_t {
    double effective_lat_deg;
    double effective_lon_deg;
    double effective_radius_m;
} tv_fog_privacy_circle_t;

typedef struct tv_fog_union_query_t {
    double min_lat;
    double max_lat;
    double min_lon;
    double max_lon;
    double zoom;
    uint32_t lod_override;    /* tv_fog_union_lod_t (0 = AUTO with +/-0.15 z hysteresis: 8.35/8.65, 10.85/11.15) */
    uint32_t emit_geojson;    /* 1 = populate mask_geojson_utf8 & frontier_geojson_utf8 */
} tv_fog_union_query_t;

typedef struct tv_fog_union_view_t {
    /* Packed [lat_deg, lon_deg] pairs matching 16-byte CLLocationCoordinate2D layout on arm64. */
    const double* coords_lat_lon;
    uint32_t total_coord_pairs;
    const uint32_t* ring_start_indices; /* length = ring_count */
    const uint32_t* ring_point_counts;  /* length = ring_count (closed rings, >= 4 pts) */
    const uint8_t* ring_kinds;          /* length = ring_count (tv_fog_ring_kind_t) */
    uint32_t ring_count;
    uint32_t resolved_lod;              /* tv_fog_union_lod_t */
    uint64_t build_time_us;
    const char* mask_geojson_utf8;      /* NUL-terminated GeoJSON FeatureCollection if emit_geojson == 1 */
    size_t mask_geojson_len;
    const char* frontier_geojson_utf8;  /* NUL-terminated GeoJSON FeatureCollection if emit_geojson == 1 */
    size_t frontier_geojson_len;
} tv_fog_union_view_t;

typedef struct tv_fog_union_t tv_fog_union_t;

TV_FOG_API tv_fog_status_t tv_fog_union_create(tv_fog_union_t** out_handle);
TV_FOG_API void tv_fog_union_destroy(tv_fog_union_t* handle);

TV_FOG_API tv_fog_status_t tv_fog_union_set_cells(
    tv_fog_union_t* handle,
    const tv_fog_union_cell_t* cells,
    size_t count
);

/* Copies a complete CSR set at one authoritative LOD. AUTO never promotes a partial set to parent cells. */
TV_FOG_API tv_fog_status_t tv_fog_union_set_exact_cells(
    tv_fog_union_t* handle,
    const double* vertex_lats_deg,
    const double* vertex_lons_deg,
    const uint32_t* cell_vertex_offsets,
    uint32_t cell_count,
    uint32_t vertex_count,
    uint32_t source_lod
);

/* Up to 4096 circles. Replacing the mask invalidates all borrowed union views. A rejected mask suppresses
 * all geometry until a valid replacement (including an explicit empty mask). */
TV_FOG_API tv_fog_status_t tv_fog_union_set_privacy_circles(
    tv_fog_union_t* handle,
    const tv_fog_privacy_circle_t* circles,
    size_t count
);

/* Builds contour rings into handle's internal reusable arena. Pointer fields in out_view remain
 * valid until the next build, input replacement, or destruction of the same handle.
 */
TV_FOG_API tv_fog_status_t tv_fog_union_build(
    tv_fog_union_t* handle,
    const tv_fog_union_query_t* query,
    tv_fog_union_view_t* out_view
);

/* Cartography 3.5 sharp geometric H3 hexagon union mode & interior shared-edge facets. */
typedef enum tv_fog_union_style_t {
    TV_FOG_UNION_STYLE_CHAIKIN_SMOOTH = 0, /* Legacy smooth SDF + Chaikin (default) */
    TV_FOG_UNION_STYLE_SHARP_HEX = 1       /* Exact 120-deg hex vertices, 0 Chaikin + interior facets */
} tv_fog_union_style_t;

typedef struct tv_fog_union_facets_view_t {
    /* Packed [lat_a, lon_a, lat_b, lon_b] quads per interior shared hex edge. */
    const double* facet_segments_lat_lon;
    uint32_t facet_segment_count;
    uint32_t reserved;
    const char* facets_geojson_utf8;       /* NUL-terminated FeatureCollection of LineStrings if emit_geojson == 1 */
    size_t facets_geojson_len;
} tv_fog_union_facets_view_t;

TV_FOG_API tv_fog_status_t tv_fog_union_set_style(
    tv_fog_union_t* handle,
    uint32_t style
);

TV_FOG_API tv_fog_status_t tv_fog_union_set_max_facets(
    tv_fog_union_t* handle,
    uint32_t max_facets
);

TV_FOG_API tv_fog_status_t tv_fog_union_get_facets(
    const tv_fog_union_t* handle,
    tv_fog_union_facets_view_t* out_facets
);

typedef struct tv_fog_viewport_bbox_t {
    double min_lat;
    double max_lat;
    double min_lon;
    double max_lon;
} tv_fog_viewport_bbox_t;

/* Exact zero-H3 polygon union for caller-supplied cell boundaries (e.g. 6-vertex H3 hexagons
 * or 5-vertex pentagons). Cancels shared opposite edges into deduplicated interior facets,
 * stitches exact 120-deg outer/courtyard rings (0 Chaikin, 0.0 m phase drift, +/-180 deg safe),
 * and populates out_view + handle facets arena. Any cell touching a privacy circle is omitted.
 * Supply non-overlapping cells or a pre-unioned outline. The handle copies the CSR input for remasking.
 */
TV_FOG_API tv_fog_status_t tv_fog_union_build_exact_polygons(
    tv_fog_union_t* handle,
    const double* vertex_lats_deg,
    const double* vertex_lons_deg,
    const uint32_t* cell_vertex_offsets,
    uint32_t cell_count,
    const tv_fog_viewport_bbox_t* viewport_opt,
    tv_fog_union_view_t* out_view
);

/* Stepped 3D Amphitheater fog query & view (Cartography 3.5++ Option 4 Hybrid).
 * Emits 4 topologically consistent 120-deg sharp-hex masks from one viewport/cluster pass:
 *   - base_mask (M_0): exact explored boundary (0 m dilation) + frontier + interior facets
 *   - macro_mask (M_1): metric outward dilation (+inset_macro_m at RES10, scaled at RES8, 0 at RES7)
 *   - upper_mask (M_2): metric outward dilation (+inset_upper_m at RES10, scaled at RES8, 0 at RES7)
 *   - collar_mask (M_collar = M_0 \ M_1): exact disjoint complement (0 overlap with M_1;
 *     kind 0 = CCW outer ring, kind 1 = CW inner hole) for seamless 2D/3D transition.
 */
typedef struct tv_fog_amphitheater_query_t {
    tv_fog_union_query_t base; /* viewport bbox, zoom, lod_override, emit_geojson */
    double inset_macro_m;      /* RES10 outward metric dilation B1 >= 0 (default 68.0 m) */
    double inset_upper_m;      /* RES10 outward metric dilation B2 >= inset_macro_m (default 96.0 m) */
} tv_fog_amphitheater_query_t;

typedef struct tv_fog_ring_layer_view_t {
    /* Packed [lat_deg, lon_deg] pairs matching 16-byte CLLocationCoordinate2D layout on arm64. */
    const double* coords_lat_lon;
    uint32_t total_coord_pairs;
    uint32_t ring_count;
    const uint32_t* ring_start_indices; /* length = ring_count */
    const uint32_t* ring_point_counts;  /* length = ring_count (closed rings, >= 4 pts) */
    const uint8_t* ring_kinds;          /* length = ring_count (tv_fog_ring_kind_t; collar: 0=outer, 1=hole) */
} tv_fog_ring_layer_view_t;

typedef struct tv_fog_amphitheater_view_t {
    tv_fog_ring_layer_view_t base_mask;   /* M_0: exact 120-deg explored boundary */
    tv_fog_ring_layer_view_t collar_mask; /* M_collar = M_0 \ M_1: exact disjoint collar */
    tv_fog_ring_layer_view_t macro_mask;  /* M_1: +inset_macro_m dilated boundary */
    tv_fog_ring_layer_view_t upper_mask;  /* M_2: +inset_upper_m dilated boundary */
    uint32_t resolved_lod;                /* tv_fog_union_lod_t */
    uint32_t reserved;
    uint64_t build_time_us;
    const char* mask_geojson_utf8;        /* M_0 world fog FeatureCollection if emit_geojson == 1 */
    size_t mask_geojson_len;
    const char* frontier_geojson_utf8;    /* M_0 frontier LineStrings if emit_geojson == 1 */
    size_t frontier_geojson_len;
    const char* collar_geojson_utf8;      /* M_collar bounded Polygons if emit_geojson == 1 */
    size_t collar_geojson_len;
    const char* macro_geojson_utf8;       /* M_1 world fog FeatureCollection if emit_geojson == 1 */
    size_t macro_geojson_len;
    const char* upper_geojson_utf8;       /* M_2 world fog FeatureCollection if emit_geojson == 1 */
    size_t upper_geojson_len;
} tv_fog_amphitheater_view_t;

/* Builds M_0, M_collar, M_1, M_2 + interior facets into handle's reusable arenas.
 * Pointer fields remain valid until the next build, input replacement, or destruction of the handle.
 */
TV_FOG_API tv_fog_status_t tv_fog_union_build_amphitheater(
    tv_fog_union_t* handle,
    const tv_fog_amphitheater_query_t* query,
    tv_fog_amphitheater_view_t* out_view
);

/* -------------------------------------------------------------------------- */
/* On-Device DEM Hillshade, Contours & 3D Maquette Relief Terraces (v2.2/3.5) */
/* -------------------------------------------------------------------------- */

typedef struct tv_fog_dem_sample_t {
    double lat_deg;
    double lon_deg;
    int16_t elevation_m;
    int16_t reserved;
} tv_fog_dem_sample_t;

typedef struct tv_fog_dem_bbox_t {
    double min_lat;
    double max_lat;
    double min_lon;
    double max_lon;
    uint32_t max_dimension_px; /* clamped to [64, 1536] */
    uint32_t minor_step_m;     /* e.g. 10; 0 in v2 auto-selects from P95-P05 relief span */
    uint32_t major_step_m;     /* e.g. 20 or 50; 0 in v2 auto-selects from P95-P05 relief span */
} tv_fog_dem_bbox_t;

typedef struct tv_fog_dem_output_t {
    uint8_t* rgba_pixels;      /* width * height * 4 straight RGBA bytes */
    uint32_t width;
    uint32_t height;
    char* contours_geojson_utf8;
    size_t contours_geojson_len;
} tv_fog_dem_output_t;

typedef enum tv_fog_dem_palette_t {
    TV_FOG_DEM_PALETTE_NEUTRAL = 0,   /* Pure NW Imhof hillshade (v1 parity) */
    TV_FOG_DEM_PALETTE_ALABASTER = 1, /* Warm sunlit porcelain + subtle hypsometric tint */
    TV_FOG_DEM_PALETTE_ALPINE = 2,    /* Swisstopo warm-alps hypsometric tint */
    TV_FOG_DEM_PALETTE_OBSIDIAN = 3,  /* Cool lunar indigo hillshade */
    TV_FOG_DEM_PALETTE_SUNLIGHT = 4   /* High-contrast HUD: transparent no-op relief */
} tv_fog_dem_palette_t;

typedef struct tv_fog_dem_v2_options_t {
    tv_fog_dem_bbox_t bbox;
    uint32_t palette;              /* tv_fog_dem_palette_t */
    uint32_t terrace_band_count;   /* 0 disables terraces (empty FeatureCollection, zero extra cost); >0 clamped to [1, 8] */
    uint32_t terrace_max_dim_px;   /* 0 -> default 512; clamped to [64, 512] */
    float terrace_step_height_m;   /* <= 0 -> default 1.6f; clamped to [0.2f, 4.0f] */
    float min_elevation_step_m;    /* <= 0 -> default 8.0f; clamped to [1.0f, 200.0f] */
} tv_fog_dem_v2_options_t;

typedef struct tv_fog_dem_output_v2_t {
    uint8_t* rgba_pixels;          /* width * height * 4 straight RGBA bytes */
    uint32_t width;
    uint32_t height;
    char* contours_geojson_utf8;
    size_t contours_geojson_len;
    char* terraces_geojson_utf8;   /* FeatureCollection of RFC 7946 MultiPolygon features */
    size_t terraces_geojson_len;
    uint32_t terrace_band_count;   /* Actual emitted band count (0 on flat/empty/sunlight) */
    uint32_t reserved;
} tv_fog_dem_output_v2_t;

TV_FOG_API tv_fog_status_t tv_fog_dem_build_relief(
    const tv_fog_dem_sample_t* samples,
    size_t sample_count,
    const tv_fog_dem_bbox_t* bbox,
    tv_fog_dem_output_t* out_relief
);

TV_FOG_API void tv_fog_dem_output_free(tv_fog_dem_output_t* relief);

TV_FOG_API tv_fog_status_t tv_fog_dem_build_relief_v2(
    const tv_fog_dem_sample_t* samples,
    size_t sample_count,
    const tv_fog_dem_v2_options_t* options,
    tv_fog_dem_output_v2_t* out_relief
);

TV_FOG_API void tv_fog_dem_output_v2_free(tv_fog_dem_output_v2_t* relief);

/* -------------------------------------------------------------------------- */
/* Periodic Torus (T^2) Cloud/Mist & Botanical Stipple Tile Generator (v3.5+) */
/* -------------------------------------------------------------------------- */

typedef enum tv_fog_cloud_preset_t {
    TV_FOG_CLOUD_PRESET_MACRO_ALABASTER = 0,
    TV_FOG_CLOUD_PRESET_MACRO_ALPINE = 1,
    TV_FOG_CLOUD_PRESET_MACRO_OBSIDIAN = 2,
    TV_FOG_CLOUD_PRESET_MACRO_SUNLIGHT = 3,
    TV_FOG_CLOUD_PRESET_MICRO_ALABASTER = 4,
    TV_FOG_CLOUD_PRESET_MICRO_ALPINE = 5,
    TV_FOG_CLOUD_PRESET_MICRO_OBSIDIAN = 6,
    TV_FOG_CLOUD_PRESET_MICRO_SUNLIGHT = 7,
    TV_FOG_CLOUD_PRESET_STIPPLE_ALABASTER = 8,
    TV_FOG_CLOUD_PRESET_STIPPLE_ALPINE = 9,
    TV_FOG_CLOUD_PRESET_STIPPLE_OBSIDIAN = 10,
    TV_FOG_CLOUD_PRESET_STIPPLE_SUNLIGHT = 11,
    /* Cartography 3.5++ 3D Tomographic Upper Dome Caps (704x704, concentric with MACRO) */
    TV_FOG_CLOUD_PRESET_CROWN_ALABASTER = 12,
    TV_FOG_CLOUD_PRESET_CROWN_ALPINE = 13,
    TV_FOG_CLOUD_PRESET_CROWN_OBSIDIAN = 14,
    TV_FOG_CLOUD_PRESET_CROWN_SUNLIGHT = 15,
    /* Cartography 3.5++ Detached z=0m Ground Veil + 135-deg SE Cloud Cast Shadow (704x704) */
    TV_FOG_CLOUD_PRESET_GROUND_SHADOW_ALABASTER = 16,
    TV_FOG_CLOUD_PRESET_GROUND_SHADOW_ALPINE = 17,
    TV_FOG_CLOUD_PRESET_GROUND_SHADOW_OBSIDIAN = 18,
    TV_FOG_CLOUD_PRESET_GROUND_SHADOW_SUNLIGHT = 19
} tv_fog_cloud_preset_t;

typedef enum tv_fog_theme_palette_t {
    TV_FOG_THEME_ALABASTER = 0,
    TV_FOG_THEME_ALPINE = 1,
    TV_FOG_THEME_OBSIDIAN = 2,
    TV_FOG_THEME_SUNLIGHT = 3
} tv_fog_theme_palette_t;

/* 64-byte developer code-level tuning parameters for Cartography 3.5++ 3D cloud canopy. */
typedef struct tv_fog_cloud_tuning_t {
    uint32_t struct_size;          /* sizeof(tv_fog_cloud_tuning_t) == 64 (0 -> defaults) */
    uint32_t parallax_layers;      /* 0 = flat 2D, 2 = Base+Micro 3D, 3 = Base+Crown+Micro 3D (default: 3) */

    float clearing_threshold;      /* [0.15..0.55] smoothstep low edge; default 0.34f */
    float clearing_softness;       /* [0.12..0.50] smoothstep span; default 0.30f */
    float coverage_bias;           /* [-0.20..+0.20] additive canopy density bias; default +0.022f */
    float trough_alpha_floor;      /* [0.00..0.55] minimum mist alpha inside gaps; default 0.22f */

    float puff_radius_scale;       /* [0.80..1.15] metaball radius multiplier (clamped max_rad <= 1.12); default 1.03f */
    float canopy_saturation_h;     /* [0.45..0.95] h upper saturation knee for plump puffs; default 0.78f */
    float puff_contrast;           /* [0.50..1.60] dome vs cushion weight multiplier; default 1.08f */
    float underbelly_strength;     /* [0.40..1.60] shaded SE underside depth multiplier; default 1.12f */
    float lighting_gain;           /* [0.50..1.80] 315-deg NW slope & Beer-Lambert gain; default 1.12f */

    float shadow_opacity_scale;    /* [0.00..2.50] multiplier on theme peak_shadow_alpha; default 1.35f */
    float shadow_offset_cells;     /* [0.00..8.00] 135-deg SE shift in 80x80 lattice cells; default 3.5f */
    float crown_height_threshold;  /* [0.35..0.88] normalized H threshold for CROWN 3D cap; default 0.74f */

    float deck_base_height_m;      /* [4.0..120.0] full-3D (z14..z17) Plane 1 base altitude in meters; default 58.0f */
    float deck_thickness_m;        /* [4.0..140.0] full-3D (z14..z17) vertical 3D stack thickness in meters; default 24.0f */
} tv_fog_cloud_tuning_t;

#ifdef __cplusplus
static_assert(sizeof(tv_fog_cloud_tuning_t) == 64u, "tv_fog_cloud_tuning_t ABI layout must stay 64 bytes");
#elif defined(__STDC_VERSION__) && __STDC_VERSION__ >= 201112L
_Static_assert(sizeof(tv_fog_cloud_tuning_t) == 64u, "tv_fog_cloud_tuning_t ABI layout must stay 64 bytes");
#endif

/* Populates out_tuning with the Cartography 3.5++ default cloud parameters (null-safe). */
TV_FOG_API void tv_fog_cloud_tuning_init_default(tv_fog_cloud_tuning_t* out_tuning);

/* Generates a strictly periodic T^2 straight-RGBA tile into caller-owned out_rgba using
 * developer tuning parameters (nullptr or struct_size == 0 selects defaults with parallax_layers = 3;
 * GROUND_SHADOW composites SE cast shadow over Design System SSOT Rayleigh ground veil 0.22/0.21/0.38).
 * Cloud presets accept power-of-two sizes in [16, 1024] OR 64-px multiples in [192, 1024]
 * (e.g. coprime 704x704 macro/crown/ground-shadow and 448x448 micro); out_rgba_len >= size_px^2 * 4.
 */
TV_FOG_API tv_fog_status_t tv_fog_build_cloud_tile_rgba_v2(
    uint32_t size_px,
    uint32_t seed,
    tv_fog_cloud_preset_t preset,
    const tv_fog_cloud_tuning_t* tuning,
    uint8_t* out_rgba,
    size_t out_rgba_len
);

/* Legacy 2D v1 wrapper delegating to tv_fog_build_cloud_tile_rgba_v2 with default tuning and
 * parallax_layers = 0 (preserves embedded 135-deg SE cast shadow and non-3D-light-compensated
 * Obsidian stops for flat FillLayer callers).
 * tv_fog_build_stipple_tile_rgba remains strictly power-of-two in [16, 512].
 */
TV_FOG_API tv_fog_status_t tv_fog_build_cloud_tile_rgba(
    uint32_t size_pot,
    uint32_t seed,
    tv_fog_cloud_preset_t preset,
    uint8_t* out_rgba,
    size_t out_rgba_len
);

TV_FOG_API tv_fog_status_t tv_fog_build_stipple_tile_rgba(
    uint32_t size_pot,
    uint32_t seed,
    uint32_t palette,
    uint8_t* out_rgba,
    size_t out_rgba_len
);

#ifdef __cplusplus
}
#endif

#endif /* TV_FOG_CORE_H */
