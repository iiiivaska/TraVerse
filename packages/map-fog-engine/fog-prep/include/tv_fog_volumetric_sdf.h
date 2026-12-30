#ifndef TV_FOG_VOLUMETRIC_SDF_H
#define TV_FOG_VOLUMETRIC_SDF_H

#include "tv_fog_core.h"

#ifdef __cplusplus
extern "C" {
#endif

#define TV_FOG_VOLUMETRIC_SDF_ABI_VERSION 1u
#define TV_FOG_VOLUMETRIC_NOISE_DEFAULT_SIZE 64u
#define TV_FOG_VOLUMETRIC_NOISE_DEFAULT_SEED 0x54564647u
#define TV_FOG_SDF_DEFAULT_GRID_SIZE 512u
#define TV_FOG_SDF_LOW_POWER_GRID_SIZE 256u
#define TV_FOG_SDF_MAX_GRID_SIZE 1024u
#define TV_FOG_SDF_MAX_PATCH_DIAMETER_TEXELS 192u
#define TV_FOG_VOLUMETRIC_MAX_UNLOCK_SLOTS 4u

typedef enum tv_fog_sdf_status_t {
    TV_FOG_SDF_OK = 0,
    TV_FOG_SDF_NO_OP = 1,
    TV_FOG_SDF_NEEDS_FULL_REBUILD = 2,
    TV_FOG_SDF_ERR_INVALID_ARG = 3,
    TV_FOG_SDF_ERR_OUT_OF_MEMORY = 4,
    TV_FOG_SDF_NEEDS_EXACT_M0 = 5
} tv_fog_sdf_status_t;

/* INVARIANT (MapLibre SDK Trap #3): pitch_rad in [-1e-3, 1.40] and fov_rad in [0.05, 2.60] MUST be in radians. */
typedef struct tv_fog_sdf_viewport_params_t {
    double center_lat_deg;
    double center_lon_deg;
    double zoom;
    double pitch_rad;
    double bearing_rad;
    double fov_rad;
    double viewport_width_pt;
    double viewport_height_pt;
    double overscan_factor;             /* <= 0 selects default 1.6x frustum trapezoid overscan */
    double near_clipped_proj[16];       /* Column-major MapLibre nearClippedProjectionMatrix */
    uint32_t has_near_clipped_proj;     /* 1 = unproject frustum trapezoid from near_clipped_proj */
    uint32_t grid_size_px;              /* 0 -> adaptive, starts at 512 (256 when z <= 11.5); otherwise power-of-two in [64, 1024] */
    uint32_t lod_override;              /* tv_fog_union_lod_t (0 = AUTO) */
    uint32_t has_explicit_frustum_bbox; /* 1 = union/override with frustum_min/max_lat/lon below */
    double frustum_min_lat_deg;
    double frustum_max_lat_deg;
    double frustum_min_lon_deg;
    double frustum_max_lon_deg;
} tv_fog_sdf_viewport_params_t;

typedef struct tv_fog_sdf_grid_meta_t {
    double anchor_lat_deg;
    double anchor_lon_deg;
    double width_meters;
    double height_meters;
    double meters_per_texel;
    double dissolve_width_meters;
    double subtexel_guard_meters;       /* d0 = 0.35 * meters_per_texel */
    double min_lat_deg;
    double max_lat_deg;
    double min_lon_deg;
    double max_lon_deg;
    uint32_t width_px;
    uint32_t height_px;
    uint32_t resolved_lod;              /* tv_fog_union_lod_t */
    uint32_t source_ring_count;
    uint64_t generation_id;
    uint64_t build_time_us;
} tv_fog_sdf_grid_meta_t;

typedef struct tv_fog_sdf_view_t {
    /* Borrow until the next build, successful patch, union input replacement or destruction of either handle. */
    const uint16_t* r16f_texels;
    size_t byte_len;
    tv_fog_sdf_grid_meta_t meta;
} tv_fog_sdf_view_t;

/* Both members borrow session storage for one generation. Only exact_m0 classifies ground coverage. */
typedef struct tv_fog_sdf_paired_view_t {
    tv_fog_sdf_view_t aux_sdf;
    tv_fog_union_view_t exact_m0;
    uint64_t generation_id;
    uint64_t geometry_revision;
    uint64_t mask_revision;
} tv_fog_sdf_paired_view_t;

typedef struct tv_fog_sdf_dirty_rect_t {
    uint32_t x0;
    uint32_t y0;
    uint32_t width;
    uint32_t height;
    uint64_t patch_time_us;
} tv_fog_sdf_dirty_rect_t;

typedef struct tv_fog_unlock_anim_input_t {
    double lat_deg;
    double lon_deg;
    float radius_meters;    /* <= 0 selects default Res-10 dissolve radius (~140 m) */
    float elapsed_ms;       /* >= 0; active while elapsed_ms < (reduce_motion ? 150 ms : 650 ms) */
} tv_fog_unlock_anim_input_t;

/* INVARIANT: All cloud lighting and veil colors come from DesignTokens SSOT (0 shader hardcodes). */
typedef struct tv_fog_volumetric_theme_t {
    float sunlit_crest_rgb[3];
    float midtone_body_rgb[3];
    float shaded_underbelly_rgb[3];
    float ground_veil_rgba[4];
    float clearing_threshold;     /* <= 0 -> 0.34f */
    float clearing_softness;      /* <= 0 -> 0.30f */
    float trough_alpha_floor;     /* <  0 -> 0.22f */
    float deck_base_height_m;     /* <= 0 -> 58.0f (> 54.0 m max building soft-cap) */
    float deck_top_height_m;      /* <= deck_base -> 90.0f */
    float sigma_extinction;       /* <= 0 -> 0.048f */
    float light_energy_floor;     /* Clamped >= 0.38f per Stage 2 Art Direction */
    float max_cloud_alpha;        /* Clamped <= 0.72f for Obsidian, <= 0.96f for daylight */
    float relief_peek_through;    /* Clamped to [0.0f, 1.0f] */
    uint32_t palette;             /* tv_fog_theme_palette_t */
    uint32_t is_sunlight_hud;     /* 1 = disable GPU passes (0 draw calls) */
    uint32_t raymarch_steps;      /* 0 -> 4; clamped to [2, 4] when enabled */
    uint32_t reduce_motion;       /* 1 = freeze wind drift & use 150 ms unlock cross-fade */
    uint32_t freeze_wind;         /* 1 = freeze wind drift during active recording */
    uint32_t reserved;
} tv_fog_volumetric_theme_t;

/* INVARIANT (MapLibre SDK Trap #3): pitch_rad in [-1e-3, 1.40] and fov_rad in [0.05, 2.60] MUST be in radians. */
typedef struct tv_fog_camera_frame_t {
    double center_lat_deg;
    double center_lon_deg;
    double zoom;
    double pitch_rad;
    double bearing_rad;
    double fov_rad;
    double viewport_width_pt;
    double viewport_height_pt;
    double wind_time_seconds;
    double near_clipped_proj[16];
    uint32_t has_near_clipped_proj;
    uint32_t unlock_anim_count;
    tv_fog_unlock_anim_input_t unlock_anims[TV_FOG_VOLUMETRIC_MAX_UNLOCK_SLOTS];
} tv_fog_camera_frame_t;

#if defined(__GNUC__) || defined(__clang__)
#define TV_FOG_ALIGN16 __attribute__((aligned(16)))
#elif defined(_MSC_VER)
#define TV_FOG_ALIGN16 __declspec(align(16))
#else
#define TV_FOG_ALIGN16
#endif

/* INVARIANT: 16-byte aligned 288 B POD block (18 x float4) matching Metal & GLSL std140 UBO layout 1:1. */
typedef struct TV_FOG_ALIGN16 tv_fog_volumetric_uniforms_t {
    float cam_origin_and_base_z[4];     /* xyz = O_local (m), w = Z_base (m, [P0-9] scaled) */
    float ray_corner0_and_top_z[4];     /* xyz = V0 at NDC(-1,-1), w = Z_top (m, [P0-9] scaled) */
    float ray_step_x_and_dissolve[4];   /* xyz = 0.5*(V1 - V0) per +1 NDC_x, w = W_dissolve (m) */
    float ray_step_y_and_guard[4];      /* xyz = 0.5*(V2 - V0) per +1 NDC_y, w = d0_guard (m) */

    float sdf_scale_bias_meters[4];     /* xy = (1/W_grid_m, -1/H_grid_m), zw = (0.5, 0.5) */
    float noise_scale_and_cascade[4];   /* x = 1/L0_m, y = 1/L1_m, z = cascade_blend, w = ray_steps */
    float noise_phase0_and_sigma[4];    /* xyz = wrapped phase0 [0,1), w = sigma_ext */
    float noise_phase1_and_relief[4];   /* xyz = wrapped phase1 [0,1), w = relief_peek_through [0,1] */

    float sunlit_crest_and_clear_lo[4]; /* rgb = sunlit_crest, w = clearing_lo */
    float midtone_and_clear_hi[4];      /* rgb = midtone_body, w = clearing_hi */
    float underbelly_and_trough[4];     /* rgb = shaded_underbelly, w = trough_floor */
    float ground_veil_rgba[4];          /* rgb = ground_veil, a = veil_alpha */
    float sun_dir_and_cone_slope[4];    /* xyz = normalized 315-deg NW sun, w = cot(60 deg) */

    float art_tuning_and_flags[4];      /* x = light_e_floor (>=0.38), y = max_alpha, z = active_unlocks, w = enabled */
    float unlock_anim_en_radius_progress[TV_FOG_VOLUMETRIC_MAX_UNLOCK_SLOTS][4]; /* xy = (E_m, N_m), z = R_m, w = progress */
} tv_fog_volumetric_uniforms_t;

#ifdef __cplusplus
#if UINTPTR_MAX == UINT64_MAX
static_assert(offsetof(tv_fog_sdf_paired_view_t, exact_m0) == 136 &&
              offsetof(tv_fog_sdf_paired_view_t, generation_id) == 224 &&
              sizeof(tv_fog_sdf_paired_view_t) == 248, "Swift LP64 paired SDF layout");
#endif
static_assert(sizeof(tv_fog_volumetric_uniforms_t) == 288u,
              "tv_fog_volumetric_uniforms_t std140/Metal UBO size must stay 288 bytes (18 x float4)");
static_assert(alignof(tv_fog_volumetric_uniforms_t) == 16u,
              "tv_fog_volumetric_uniforms_t alignment must stay 16 bytes");
#elif defined(__STDC_VERSION__) && __STDC_VERSION__ >= 201112L
_Static_assert(sizeof(tv_fog_volumetric_uniforms_t) == 288u,
               "tv_fog_volumetric_uniforms_t std140/Metal UBO size must stay 288 bytes (18 x float4)");
_Static_assert(_Alignof(tv_fog_volumetric_uniforms_t) == 16u,
               "tv_fog_volumetric_uniforms_t alignment must stay 16 bytes");
#endif

typedef struct tv_fog_sdf_session_t tv_fog_sdf_session_t;

TV_FOG_API uint32_t tv_fog_volumetric_sdf_abi_version(void);

TV_FOG_API double tv_fog_volumetric_dissolve_width_meters(double zoom);

/* INVARIANT: Periodic T^3 Perlin-Worley RGBA8 LUT; size_px must be power-of-two in [16, 128] (0 -> 64). */
TV_FOG_API tv_fog_sdf_status_t tv_fog_build_volumetric_noise_3d_rgba8(
    uint32_t size_px,
    uint32_t seed,
    uint8_t* out_rgba8,
    size_t out_rgba8_len
);

TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_session_create(tv_fog_sdf_session_t** out_session);
TV_FOG_API void tv_fog_sdf_session_destroy(tv_fog_sdf_session_t* session);

TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_session_current_view(
    const tv_fog_sdf_session_t* session,
    tv_fog_sdf_view_t* out_view
);

/* Requires an explicitly installed mask. NEEDS_EXACT_M0 returns no bytes and revokes both views. */
TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_build_viewport_r16f(
    tv_fog_sdf_session_t* session,
    tv_fog_union_t* union_handle,
    const tv_fog_sdf_viewport_params_t* viewport,
    tv_fog_sdf_view_t* out_view
);

/* Updates the session only. On contact, overlap, missing exact vertices or stale inputs, rebuild from
 * the complete updated source. A masked patch on a current grid is NO_OP and has no dirty rectangle. */
TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_patch_unlocked_hex_r16f(
    tv_fog_sdf_session_t* session,
    const tv_fog_union_t* union_handle,
    double center_lat_deg,
    double center_lon_deg,
    const double* opt_vertex_lats_deg,
    const double* opt_vertex_lons_deg,
    uint32_t opt_vertex_count,
    tv_fog_sdf_dirty_rect_t* out_dirty_rect,
    tv_fog_sdf_view_t* out_view
);

TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_build_paired_viewport_r16f(
    tv_fog_sdf_session_t* session, tv_fog_union_t* source,
    const tv_fog_sdf_viewport_params_t* viewport, tv_fog_sdf_paired_view_t* out_view
);
TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_current_paired_view(
    const tv_fog_sdf_session_t* session, tv_fog_sdf_paired_view_t* out_view
);
TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_patch_paired_hex_r16f(
    tv_fog_sdf_session_t* session, const tv_fog_union_t* source,
    double center_lat_deg, double center_lon_deg,
    const double* vertex_lats_deg, const double* vertex_lons_deg, uint32_t vertex_count,
    tv_fog_sdf_dirty_rect_t* out_rect, tv_fog_sdf_paired_view_t* out_view
);

TV_FOG_API void tv_fog_volumetric_theme_init_default(
    uint32_t palette,
    tv_fog_volumetric_theme_t* out_theme
);

TV_FOG_API tv_fog_sdf_status_t tv_fog_compute_volumetric_frame_uniforms(
    const tv_fog_sdf_grid_meta_t* sdf_meta_opt,
    const tv_fog_camera_frame_t* camera,
    const tv_fog_volumetric_theme_t* theme,
    tv_fog_volumetric_uniforms_t* out_uniforms
);

#ifdef __cplusplus
}
#endif

#endif /* TV_FOG_VOLUMETRIC_SDF_H */
