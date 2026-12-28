#include "tv_fog_core.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>

#if defined(__clang__) || defined(__GNUC__)
#  define TV_FOG_NOINLINE __attribute__((noinline))
#elif defined(_MSC_VER)
#  define TV_FOG_NOINLINE __declspec(noinline)
#else
#  define TV_FOG_NOINLINE
#endif

static_assert(sizeof(tv_fog_cloud_tuning_t) == 64u, "tv_fog_cloud_tuning_t ABI size must stay 64 bytes");

namespace {

constexpr uint32_t kMinTileSize = 16u;
constexpr uint32_t kMaxStippleTileSize = 512u;
constexpr uint32_t kMinMultipleTileSize = 192u;
constexpr uint32_t kMaxCloudTileSize = 1024u;

constexpr uint32_t kLatticeDim = 80u;
constexpr size_t kLatticeArea = static_cast<size_t>(kLatticeDim) * static_cast<size_t>(kLatticeDim);

constexpr uint32_t kWispDim = 32u;
constexpr uint32_t kWispMask = kWispDim - 1u;
constexpr size_t kWispArea = static_cast<size_t>(kWispDim) * static_cast<size_t>(kWispDim);

// INVARIANT: 4-byte packed node keeps 80x80 PreLitLattice80 (25.0 KB) + 32x32 wisp LUT (2.0 KB)
// + 80-byte separable blur line buffer strictly under the 32 KB iOS secondary-thread stack frame
// budget with zero heap allocations.
struct alignas(4) LatticeNode {
    uint16_t h16;         // [0..65535] cloud silhouette & feathery dome height H
    uint8_t light_or_ao;  // Stage B1: low-pass 315-deg NW dome illumination [0..255]
    uint8_t shadow_a;     // Stage B0: low-pass H_lit; Stage B2: blurred 135-deg SE cast shadow [0..255]
};
static_assert(sizeof(LatticeNode) == 4u, "LatticeNode must stay 4 bytes for < 32 KB stack frame");

enum class CanopySliceKind : uint8_t {
    kMacro = 0u,
    kCrown = 1u,
    kGroundShadow = 2u
};

inline tv_fog_cloud_tuning_t default_cloud_tuning() noexcept {
    tv_fog_cloud_tuning_t t{};
    t.struct_size = static_cast<uint32_t>(sizeof(tv_fog_cloud_tuning_t));
    t.parallax_layers = 3u;
    t.clearing_threshold = 0.34f;
    t.clearing_softness = 0.30f;
    t.coverage_bias = 0.022f;
    t.trough_alpha_floor = 0.22f;
    t.puff_radius_scale = 1.03f;
    t.canopy_saturation_h = 0.78f;
    t.puff_contrast = 1.08f;
    t.underbelly_strength = 1.12f;
    t.lighting_gain = 1.12f;
    t.shadow_opacity_scale = 1.35f;
    t.shadow_offset_cells = 3.5f;
    t.crown_height_threshold = 0.74f;
    t.deck_base_height_m = 58.0f;
    t.deck_thickness_m = 24.0f;
    return t;
}

inline float sanitize_float(float v, float fallback, float lo, float hi) noexcept {
    if (!std::isfinite(v)) {
        return fallback;
    }
    return std::clamp(v, lo, hi);
}

inline bool resolve_and_sanitize_tuning(
    const tv_fog_cloud_tuning_t* input,
    tv_fog_cloud_tuning_t& out
) noexcept {
    const tv_fog_cloud_tuning_t def = default_cloud_tuning();
    if (input == nullptr || input->struct_size == 0u) {
        out = def;
        return true;
    }
    if (input->struct_size != sizeof(tv_fog_cloud_tuning_t)) {
        return false;
    }
    out.struct_size = static_cast<uint32_t>(sizeof(tv_fog_cloud_tuning_t));
    out.parallax_layers = std::min(input->parallax_layers, 3u);
    out.clearing_threshold = sanitize_float(input->clearing_threshold, def.clearing_threshold, 0.15f, 0.55f);
    out.clearing_softness = sanitize_float(input->clearing_softness, def.clearing_softness, 0.12f, 0.50f);
    out.coverage_bias = sanitize_float(input->coverage_bias, def.coverage_bias, -0.20f, 0.20f);
    out.trough_alpha_floor = sanitize_float(input->trough_alpha_floor, def.trough_alpha_floor, 0.00f, 0.55f);
    out.puff_radius_scale = sanitize_float(input->puff_radius_scale, def.puff_radius_scale, 0.80f, 1.15f);
    out.canopy_saturation_h = sanitize_float(input->canopy_saturation_h, def.canopy_saturation_h, 0.45f, 0.95f);
    out.puff_contrast = sanitize_float(input->puff_contrast, def.puff_contrast, 0.50f, 1.60f);
    out.underbelly_strength = sanitize_float(input->underbelly_strength, def.underbelly_strength, 0.40f, 1.60f);
    out.lighting_gain = sanitize_float(input->lighting_gain, def.lighting_gain, 0.50f, 1.80f);
    out.shadow_opacity_scale = sanitize_float(input->shadow_opacity_scale, def.shadow_opacity_scale, 0.00f, 2.50f);
    out.shadow_offset_cells = sanitize_float(input->shadow_offset_cells, def.shadow_offset_cells, 0.00f, 8.00f);
    out.crown_height_threshold = sanitize_float(input->crown_height_threshold, def.crown_height_threshold, 0.35f, 0.88f);
    out.deck_base_height_m = sanitize_float(input->deck_base_height_m, def.deck_base_height_m, 4.0f, 120.0f);
    out.deck_thickness_m = sanitize_float(input->deck_thickness_m, def.deck_thickness_m, 4.0f, 140.0f);
    return true;
}

inline bool is_power_of_two(uint32_t s) noexcept {
    return s != 0u && (s & (s - 1u)) == 0u;
}

inline bool is_valid_cloud_tile_size(uint32_t s) noexcept {
    return (is_power_of_two(s) && s >= kMinTileSize && s <= kMaxCloudTileSize) ||
           (s >= kMinMultipleTileSize && s <= kMaxCloudTileSize && (s % 64u) == 0u);
}

inline bool is_valid_stipple_tile_size(uint32_t s) noexcept {
    return is_power_of_two(s) && s >= kMinTileSize && s <= kMaxStippleTileSize;
}

inline uint32_t hash_lattice(uint32_t x, uint32_t y, uint32_t seed) noexcept {
    uint32_t h = (x * UINT32_C(0x27d4eb2d)) ^ (y * UINT32_C(0x165667b1)) ^ seed;
    h ^= h >> 15u;
    h *= UINT32_C(0x85ebca6b);
    h ^= h >> 13u;
    return h;
}

inline float hash_unit_f(uint32_t h) noexcept {
    return static_cast<float>(h & UINT32_C(0x00FFFFFF)) * (1.0f / 16777216.0f);
}

inline float grad_dot_base(uint32_t h, float dx, float dy) noexcept {
    constexpr float kInvSqrt2 = 0.70710678f;
    const uint32_t g = h & 7u;
    const float u = (g < 4u) ? dx : dy;
    const float v = (g < 4u) ? dy : dx;
    const float s0 = (g & 1u) ? -u : u;
    const float s1 = (g & 2u) ? -v : v;
    return (g >= 4u) ? (kInvSqrt2 * (s0 + s1)) : s0;
}

inline float grad_dot_rot37(uint32_t h, float dx, float dy) noexcept {
    constexpr float kCos37 = 0.79863551f;
    constexpr float kSin37 = 0.60181502f;
    const float rx = dx * kCos37 + dy * kSin37;
    const float ry = -dx * kSin37 + dy * kCos37;
    return grad_dot_base(h, rx, ry);
}

inline float quintic_fade(float t) noexcept {
    return t * t * t * (t * (t * 6.0f - 15.0f) + 10.0f);
}

inline float smoothstep_f(float edge0, float edge1, float x) noexcept {
    if (edge1 <= edge0) {
        return (x >= edge1) ? 1.0f : 0.0f;
    }
    const float t = std::clamp((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

inline float wrap_unit_fast(float u) noexcept {
    // Handles any u in [-16.0f, +inf) without std::floor libm call.
    const float shifted = u + 16.0f;
    return shifted - static_cast<float>(static_cast<uint32_t>(shifted));
}

inline float wrap_unit(float u) noexcept {
    if (u >= -16.0f && u < 1000000.0f) {
        return wrap_unit_fast(u);
    }
    float w = u - std::floor(u);
    if (w >= 1.0f) {
        w = 0.0f;
    }
    return w;
}

// Strictly periodic gradient noise on torus T^2 for any integer period >= 1.
template <bool kRot37>
inline float periodic_grad_noise(
    float u,
    float v,
    uint32_t period,
    uint32_t oct_seed
) noexcept {
    const float x = wrap_unit(u) * static_cast<float>(period);
    const float y = wrap_unit(v) * static_cast<float>(period);
    uint32_t ix0 = static_cast<uint32_t>(x);
    uint32_t iy0 = static_cast<uint32_t>(y);
    if (ix0 >= period) {
        ix0 = period - 1u;
    }
    if (iy0 >= period) {
        iy0 = period - 1u;
    }
    const float fx = x - static_cast<float>(ix0);
    const float fy = y - static_cast<float>(iy0);

    const uint32_t wx0 = ix0;
    const uint32_t wy0 = iy0;
    const uint32_t wx1 = (wx0 + 1u == period) ? 0u : (wx0 + 1u);
    const uint32_t wy1 = (wy0 + 1u == period) ? 0u : (wy0 + 1u);

    const uint32_t h00 = hash_lattice(wx0, wy0, oct_seed);
    const uint32_t h10 = hash_lattice(wx1, wy0, oct_seed);
    const uint32_t h01 = hash_lattice(wx0, wy1, oct_seed);
    const uint32_t h11 = hash_lattice(wx1, wy1, oct_seed);

    const float fx1 = fx - 1.0f;
    const float fy1 = fy - 1.0f;

    float d00 = 0.0f;
    float d10 = 0.0f;
    float d01 = 0.0f;
    float d11 = 0.0f;
    if constexpr (kRot37) {
        d00 = grad_dot_rot37(h00, fx, fy);
        d10 = grad_dot_rot37(h10, fx1, fy);
        d01 = grad_dot_rot37(h01, fx, fy1);
        d11 = grad_dot_rot37(h11, fx1, fy1);
    } else {
        d00 = grad_dot_base(h00, fx, fy);
        d10 = grad_dot_base(h10, fx1, fy);
        d01 = grad_dot_base(h01, fx, fy1);
        d11 = grad_dot_base(h11, fx1, fy1);
    }

    const float sx = quintic_fade(fx);
    const float sy = quintic_fade(fy);

    const float nx0 = d00 + sx * (d10 - d00);
    const float nx1 = d01 + sx * (d11 - d01);
    return nx0 + sy * (nx1 - nx0);
}

inline float silky_octave(float g) noexcept {
    const float t = 0.5f + 0.5f * std::clamp(g * 1.48f, -1.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

// INVARIANT: max_rad_cells <= 1.12 preserves exact 3x3 torus neighborhood with zero truncation seams.
// Precomputing the P*P cell table (P <= 7 -> <= 49 cells = 784 B) removes >99% of per-node hashing & divisions.
struct PuffCell {
    float jx;
    float jy;
    float inv_rad2;
    float amp;
};

template <uint32_t kPeriod>
struct PuffField {
    static_assert(kPeriod >= 1u && kPeriod <= 8u, "PuffField period kept small for < 1 KB stack");
    std::array<PuffCell, static_cast<size_t>(kPeriod) * kPeriod> cells{};
    float exp_gain{1.0f};

    void init(
        float min_rad_cells,
        float max_rad_cells,
        float min_amp,
        float gain,
        uint32_t seed
    ) noexcept {
        exp_gain = gain;
        const float safe_max = std::min(max_rad_cells, 1.12f);
        const float safe_min = std::min(min_rad_cells, safe_max - 0.02f);
        const float rad_span = safe_max - safe_min;
        const float amp_span = 1.0f - min_amp;
        for (uint32_t uy = 0u; uy < kPeriod; ++uy) {
            for (uint32_t ux = 0u; ux < kPeriod; ++ux) {
                const uint32_t hx = hash_lattice(ux, uy, seed);
                const uint32_t hy = hash_lattice(ux, uy, seed ^ UINT32_C(0x9e3779b9));
                const uint32_t ha = hash_lattice(ux, uy, seed ^ UINT32_C(0x517cc1b7));
                const uint32_t hr = hash_lattice(ux, uy, seed ^ UINT32_C(0x85ebca6b));
                const float rad = safe_min + rad_span * hash_unit_f(hr);
                PuffCell& c = cells[static_cast<size_t>(uy) * kPeriod + ux];
                c.jx = 0.18f + 0.64f * hash_unit_f(hx);
                c.jy = 0.18f + 0.64f * hash_unit_f(hy);
                c.inv_rad2 = 1.0f / (rad * rad);
                c.amp = min_amp + amp_span * hash_unit_f(ha);
            }
        }
    }

    float eval(float u, float v) const noexcept {
        constexpr float kPf = static_cast<float>(kPeriod);
        constexpr int kPi = static_cast<int>(kPeriod);
        const float x = wrap_unit_fast(u) * kPf;
        const float y = wrap_unit_fast(v) * kPf;
        int cx = static_cast<int>(x);
        int cy = static_cast<int>(y);
        const float fx = x - static_cast<float>(cx);
        const float fy = y - static_cast<float>(cy);
        if (cx >= kPi) {
            cx -= kPi;
        }
        if (cy >= kPi) {
            cy -= kPi;
        }

        const uint32_t nx0 = static_cast<uint32_t>(cx == 0 ? kPi - 1 : cx - 1);
        const uint32_t nx1 = static_cast<uint32_t>(cx);
        const uint32_t nx2 = static_cast<uint32_t>(cx + 1 == kPi ? 0 : cx + 1);
        const uint32_t ny0 = static_cast<uint32_t>(cy == 0 ? kPi - 1 : cy - 1);
        const uint32_t ny1 = static_cast<uint32_t>(cy);
        const uint32_t ny2 = static_cast<uint32_t>(cy + 1 == kPi ? 0 : cy + 1);

        const uint32_t nxs[3] = {nx0, nx1, nx2};
        const uint32_t nys[3] = {ny0, ny1, ny2};
        const float dxs[3] = {-1.0f - fx, -fx, 1.0f - fx};
        const float dys[3] = {-1.0f - fy, -fy, 1.0f - fy};

        float sum_meta = 0.0f;
        for (int iy = 0; iy < 3; ++iy) {
            const size_t row = static_cast<size_t>(nys[iy]) * kPeriod;
            const float dy_base = dys[iy];
            for (int ix = 0; ix < 3; ++ix) {
                const PuffCell& c = cells[row + nxs[ix]];
                const float px = dxs[ix] + c.jx;
                const float py = dy_base + c.jy;
                const float d2 = (px * px + py * py) * c.inv_rad2;
                if (d2 < 1.0f) {
                    const float one_minus = 1.0f - d2;
                    sum_meta += c.amp * one_minus * one_minus;
                }
            }
        }
        return 1.0f - std::exp(-exp_gain * sum_meta);
    }
};

struct RgbStop {
    float r;
    float g;
    float b;
};

struct VolumetricPalette {
    RgbStop sunlit_crest;
    RgbStop crown_crest;
    RgbStop midtone;
    RgbStop underbelly;
    RgbStop cast_shadow;
    RgbStop ground_veil;
    float ground_veil_alpha;
    float peak_macro_alpha;
    float peak_crown_alpha;
    float peak_micro_alpha;
    float peak_shadow_alpha;
};

// INVARIANT: In 3D mode (elevated_3d == true), MapLibre FillExtrusionPattern multiplies OBSIDIAN
// elevated cloud RGB by lunar light #8AB4F8 (0.563, 0.734, 1.000). Pre-compensating elevated stops
// yields exact calm post-light targets: CROWN #35496E (53,73,110), midtone #17233B (23,35,59),
// underbelly #0D1528 (13,21,40).
inline VolumetricPalette volumetric_palette_for(uint32_t theme_idx, bool elevated_3d) noexcept {
    switch (theme_idx) {
        case 0u: // ALABASTER: quilted sculptural MACRO body (#D0DFEE..#EDF3FA) + luminous #FFFFFF CROWN peaks
            return VolumetricPalette{
                {242.0f, 247.0f, 253.0f}, // #F2F7FD sculptural MACRO crest (avoids flat white blowout)
                {255.0f, 255.0f, 255.0f}, // #FFFFFF sunlit 3D CROWN peak
                {226.0f, 236.0f, 248.0f}, // #E2ECF8 pillowy midtone
                {194.0f, 211.0f, 232.0f}, // #C2D3E8 cool sky-blue valley / underbelly
                {82.0f, 104.0f, 134.0f},  // #526886 soft aerial sky cast shadow
                {216.0f, 228.0f, 244.0f}, // #D8E4F4 Rayleigh ground veil
                0.22f,
                0.92f,
                0.88f,
                0.34f,
                0.11f,
            };
        case 1u: // ALPINE: sculpted mist body (#C4D5CC..#EBF1EA) + warm #FFFDF7 sunlit CROWN peaks
            return VolumetricPalette{
                {240.0f, 245.0f, 239.0f}, // #F0F5EF sculptural MACRO crest
                {255.0f, 253.0f, 247.0f}, // #FFFDF7 sunlit 3D CROWN peak
                {222.0f, 232.0f, 225.0f}, // #DEE8E1 pillowy alpine midtone
                {184.0f, 203.0f, 193.0f}, // #B8CBC1 cool alpine pine-mist valley / underbelly
                {70.0f, 94.0f, 82.0f},    // #465E52 soft alpine mist cast shadow
                {214.0f, 226.0f, 217.0f}, // #D6E2D9 alpine Rayleigh ground veil
                0.21f,
                0.91f,
                0.88f,
                0.33f,
                0.115f,
            };
        case 2u: // OBSIDIAN: calm lunar hierarchy so explored city + #2DD4BF H3 + #4A90FF route dominate
        default:
            if (elevated_3d) {
                return VolumetricPalette{
                    {70.0f, 75.0f, 86.0f},    // -> x(0.563,0.734,1.0) = RGB(39,55,86)  #273756 MACRO crest
                    {94.0f, 99.5f, 110.0f},   // -> x(0.563,0.734,1.0) = RGB(53,73,110) #35496E CROWN crest
                    {41.0f, 48.0f, 59.0f},    // -> x(0.563,0.734,1.0) = RGB(23,35,59)  #17233B midtone
                    {23.0f, 29.0f, 40.0f},    // -> x(0.563,0.734,1.0) = RGB(13,21,40)  #0D1528 underbelly
                    {3.0f, 6.0f, 14.0f},      // #03060E nocturnal street shadow
                    {5.0f, 9.0f, 20.0f},      // #050914 Obsidian ground veil
                    0.38f,
                    0.64f,
                    0.52f,
                    0.21f,
                    0.1925f,                  // x 1.35 default shadow_opacity_scale = 0.260 peak shadow
                };
            }
            return VolumetricPalette{
                {39.0f, 55.0f, 86.0f},    // #273756 MACRO crest (2D flat FillLayer)
                {53.0f, 73.0f, 110.0f},   // #35496E CROWN crest
                {23.0f, 35.0f, 59.0f},    // #17233B midtone
                {13.0f, 21.0f, 40.0f},    // #0D1528 underbelly
                {3.0f, 6.0f, 14.0f},      // #03060E nocturnal street shadow
                {5.0f, 9.0f, 20.0f},      // #050914 Obsidian ground veil
                0.38f,
                0.64f,
                0.52f,
                0.21f,
                0.1925f,
            };
    }
}

struct StipplePaletteSpec {
    RgbStop valley;
    RgbStop crest;
};

inline StipplePaletteSpec stipple_palette_for(uint32_t theme_idx) noexcept {
    switch (theme_idx) {
        case 0u:
            return StipplePaletteSpec{{58.0f, 102.0f, 70.0f}, {82.0f, 128.0f, 92.0f}};
        case 1u:
            return StipplePaletteSpec{{44.0f, 88.0f, 58.0f}, {68.0f, 118.0f, 78.0f}};
        case 2u:
        default:
            return StipplePaletteSpec{{56.0f, 112.0f, 88.0f}, {84.0f, 148.0f, 118.0f}};
    }
}

inline uint8_t to_u8(float x) noexcept {
    const float clamped = std::clamp(x, 0.0f, 255.0f);
    return static_cast<uint8_t>(std::lroundf(clamped));
}

inline uint16_t to_u16(float x) noexcept {
    const float clamped = std::clamp(x, 0.0f, 65535.0f);
    return static_cast<uint16_t>(std::lroundf(clamped));
}

inline RgbStop eval_volumetric_color(const VolumetricPalette& pal, float light, bool use_crown_crest = false) noexcept {
    constexpr float kMidPivot = 0.62f;
    if (light < kMidPivot) {
        const float t = smoothstep_f(0.32f, kMidPivot, light);
        return RgbStop{
            pal.underbelly.r + (pal.midtone.r - pal.underbelly.r) * t,
            pal.underbelly.g + (pal.midtone.g - pal.underbelly.g) * t,
            pal.underbelly.b + (pal.midtone.b - pal.underbelly.b) * t,
        };
    }
    const RgbStop& top = use_crown_crest ? pal.crown_crest : pal.sunlit_crest;
    const float t = smoothstep_f(kMidPivot, 0.92f, light);
    return RgbStop{
        pal.midtone.r + (top.r - pal.midtone.r) * t,
        pal.midtone.g + (top.g - pal.midtone.g) * t,
        pal.midtone.b + (top.b - pal.midtone.b) * t,
    };
}

inline uint32_t wrap_lattice_coord(int c) noexcept {
    constexpr int kDim = static_cast<int>(kLatticeDim);
    int r = c % kDim;
    if (r < 0) {
        r += kDim;
    }
    return static_cast<uint32_t>(r);
}

inline void blur_shadow_channel_3x3(std::array<LatticeNode, kLatticeArea>& lattice) noexcept {
    std::array<uint8_t, kLatticeDim> line{};

    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const size_t row = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            line[gx] = lattice[row + gx].shadow_a;
        }
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const uint32_t xm = (gx == 0u) ? (kLatticeDim - 1u) : (gx - 1u);
            const uint32_t xp = (gx + 1u == kLatticeDim) ? 0u : (gx + 1u);
            const uint32_t s = static_cast<uint32_t>(line[xm]) +
                               2u * static_cast<uint32_t>(line[gx]) +
                               static_cast<uint32_t>(line[xp]);
            lattice[row + gx].shadow_a = static_cast<uint8_t>((s + 2u) >> 2u);
        }
    }

    for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
        for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
            line[gy] = lattice[static_cast<size_t>(gy) * kLatticeDim + gx].shadow_a;
        }
        for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
            const uint32_t ym = (gy == 0u) ? (kLatticeDim - 1u) : (gy - 1u);
            const uint32_t yp = (gy + 1u == kLatticeDim) ? 0u : (gy + 1u);
            const uint32_t s = static_cast<uint32_t>(line[ym]) +
                               2u * static_cast<uint32_t>(line[gy]) +
                               static_cast<uint32_t>(line[yp]);
            lattice[static_cast<size_t>(gy) * kLatticeDim + gx].shadow_a = static_cast<uint8_t>((s + 2u) >> 2u);
        }
    }
}

inline void blur_shadow_channel_5x5(std::array<LatticeNode, kLatticeArea>& lattice) noexcept {
    std::array<uint8_t, kLatticeDim> line{};

    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const size_t row = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            line[gx] = lattice[row + gx].shadow_a;
        }
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const uint32_t xm2 = (gx < 2u) ? (gx + kLatticeDim - 2u) : (gx - 2u);
            const uint32_t xm1 = (gx == 0u) ? (kLatticeDim - 1u) : (gx - 1u);
            const uint32_t xp1 = (gx + 1u == kLatticeDim) ? 0u : (gx + 1u);
            const uint32_t xp2 = (gx + 2u >= kLatticeDim) ? (gx + 2u - kLatticeDim) : (gx + 2u);
            const uint32_t s = static_cast<uint32_t>(line[xm2]) +
                               4u * static_cast<uint32_t>(line[xm1]) +
                               6u * static_cast<uint32_t>(line[gx]) +
                               4u * static_cast<uint32_t>(line[xp1]) +
                               static_cast<uint32_t>(line[xp2]);
            lattice[row + gx].shadow_a = static_cast<uint8_t>((s + 8u) >> 4u);
        }
    }

    for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
        for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
            line[gy] = lattice[static_cast<size_t>(gy) * kLatticeDim + gx].shadow_a;
        }
        for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
            const uint32_t ym2 = (gy < 2u) ? (gy + kLatticeDim - 2u) : (gy - 2u);
            const uint32_t ym1 = (gy == 0u) ? (kLatticeDim - 1u) : (gy - 1u);
            const uint32_t yp1 = (gy + 1u == kLatticeDim) ? 0u : (gy + 1u);
            const uint32_t yp2 = (gy + 2u >= kLatticeDim) ? (gy + 2u - kLatticeDim) : (gy + 2u);
            const uint32_t s = static_cast<uint32_t>(line[ym2]) +
                               4u * static_cast<uint32_t>(line[ym1]) +
                               6u * static_cast<uint32_t>(line[gy]) +
                               4u * static_cast<uint32_t>(line[yp1]) +
                               static_cast<uint32_t>(line[yp2]);
            lattice[static_cast<size_t>(gy) * kLatticeDim + gx].shadow_a = static_cast<uint8_t>((s + 8u) >> 4u);
        }
    }
}

inline void build_wisp32_lut(
    std::array<uint16_t, kWispArea>& wisp32,
    uint32_t seed
) noexcept {
    const uint32_t s0 = seed ^ UINT32_C(0x517cc1b7);
    const uint32_t s1 = seed ^ UINT32_C(0x7f4a7c15);
    const uint32_t s2 = seed ^ UINT32_C(0x37a5c1d9);
    constexpr float kInvDim = 1.0f / static_cast<float>(kWispDim);
    for (uint32_t y = 0u; y < kWispDim; ++y) {
        const float v = static_cast<float>(y) * kInvDim;
        const size_t row = static_cast<size_t>(y) * kWispDim;
        for (uint32_t x = 0u; x < kWispDim; ++x) {
            const float u = static_cast<float>(x) * kInvDim;
            const float n0 = 0.5f + 0.5f * std::clamp(periodic_grad_noise<true>(u, v, 2u, s0) * 1.45f, -1.0f, 1.0f);
            const float n1 = 0.5f + 0.5f * std::clamp(periodic_grad_noise<false>(u, v, 4u, s1) * 1.45f, -1.0f, 1.0f);
            const float n2 = 0.5f + 0.5f * std::clamp(periodic_grad_noise<true>(u, v, 8u, s2) * 1.45f, -1.0f, 1.0f);
            const float w = 0.52f * n0 + 0.30f * n1 + 0.18f * n2;
            wisp32[row + x] = to_u16(w * 65535.0f);
        }
    }
}

inline float sample_wisp32_bilinear(
    const std::array<uint16_t, kWispArea>& wisp32,
    float u_rep,
    float v_rep
) noexcept {
    // u_rep, v_rep are within [-2, +10]; adding 8.0f keeps values strictly positive without std::floor.
    const float fx = (u_rep + 8.0f) * static_cast<float>(kWispDim);
    const float fy = (v_rep + 8.0f) * static_cast<float>(kWispDim);
    const uint32_t ix = static_cast<uint32_t>(fx);
    const uint32_t iy = static_cast<uint32_t>(fy);
    const uint32_t x0 = ix & kWispMask;
    const uint32_t y0 = iy & kWispMask;
    const uint32_t x1 = (x0 + 1u) & kWispMask;
    const uint32_t y1 = (y0 + 1u) & kWispMask;
    const float tx = fx - static_cast<float>(ix);
    const float ty = fy - static_cast<float>(iy);
    const size_t r0 = static_cast<size_t>(y0) * kWispDim;
    const size_t r1 = static_cast<size_t>(y1) * kWispDim;
    const float v00 = static_cast<float>(wisp32[r0 + x0]);
    const float v10 = static_cast<float>(wisp32[r0 + x1]);
    const float v01 = static_cast<float>(wisp32[r1 + x0]);
    const float v11 = static_cast<float>(wisp32[r1 + x1]);
    const float nx0 = v00 + tx * (v10 - v00);
    const float nx1 = v01 + tx * (v11 - v01);
    return (nx0 + ty * (nx1 - nx0)) * (1.0f / 65535.0f);
}

inline float sample_shadow_bilinear(
    const std::array<LatticeNode, kLatticeArea>& lattice,
    float slfx,
    float slfy
) noexcept {
    constexpr float kLatScale = static_cast<float>(kLatticeDim);
    constexpr float kInv255 = 1.0f / 255.0f;
    if (slfx < 0.0f) {
        slfx += kLatScale;
    } else if (slfx >= kLatScale) {
        slfx -= kLatScale;
    }
    if (slfy < 0.0f) {
        slfy += kLatScale;
    } else if (slfy >= kLatScale) {
        slfy -= kLatScale;
    }
    uint32_t x0 = static_cast<uint32_t>(slfx);
    uint32_t y0 = static_cast<uint32_t>(slfy);
    if (x0 >= kLatticeDim) {
        x0 = kLatticeDim - 1u;
    }
    if (y0 >= kLatticeDim) {
        y0 = kLatticeDim - 1u;
    }
    const uint32_t x1 = (x0 + 1u == kLatticeDim) ? 0u : (x0 + 1u);
    const uint32_t y1 = (y0 + 1u == kLatticeDim) ? 0u : (y0 + 1u);
    const float tx = slfx - static_cast<float>(x0);
    const float ty = slfy - static_cast<float>(y0);
    const float itx = 1.0f - tx;
    const float ity = 1.0f - ty;
    const size_t r0 = static_cast<size_t>(y0) * kLatticeDim;
    const size_t r1 = static_cast<size_t>(y1) * kLatticeDim;
    return (itx * ity * static_cast<float>(lattice[r0 + x0].shadow_a) +
            tx * ity * static_cast<float>(lattice[r0 + x1].shadow_a) +
            itx * ty * static_cast<float>(lattice[r1 + x0].shadow_a) +
            tx * ty * static_cast<float>(lattice[r1 + x1].shadow_a)) * kInv255;
}

TV_FOG_NOINLINE void build_canopy_lattice_stage_a(
    std::array<LatticeNode, kLatticeArea>& lattice,
    uint32_t seed,
    const tv_fog_cloud_tuning_t& tuning
) noexcept {
    const uint32_t s_wu4 = seed ^ UINT32_C(0x9e3779b9);
    const uint32_t s_wv4 = seed ^ UINT32_C(0x85ebca6b);
    const uint32_t s_wu7 = seed ^ UINT32_C(0xc2b2ae35);
    const uint32_t s_wv7 = seed ^ UINT32_C(0x27d4eb2f);
    const uint32_t s_p4 = seed ^ UINT32_C(0x4cf5ad43);
    const uint32_t s_p5 = seed ^ UINT32_C(0x94d049bb);
    const uint32_t s_p7 = seed ^ UINT32_C(0xbf58476d);
    const uint32_t s_f4 = seed ^ UINT32_C(0x1b873593);
    const uint32_t s_f6 = seed ^ UINT32_C(0x632be59b);
    const uint32_t s_f9 = seed ^ UINT32_C(0x8a5cd789);

    const float rs = tuning.puff_radius_scale;
    const float w_domes = std::clamp(0.48f * tuning.puff_contrast, 0.24f, 0.76f);
    const float w_cushion = 1.0f - w_domes;
    const float clear_lo = tuning.clearing_threshold;
    const float clear_hi = clear_lo + tuning.clearing_softness;

    // Pairwise-coprime dome cluster periods (P = 4, 5, 7; zero P = 1..3 landmarks) break up
    // single repeating L-clearings into 3-5 varied soft misty valleys and 6-8 rounded domes per tile.
    PuffField<4u> pf4{};
    PuffField<5u> pf5{};
    PuffField<7u> pf7{};
    pf4.init(0.68f * rs, 1.04f * rs, 0.42f, 1.78f, s_p4);
    pf5.init(0.64f * rs, 0.98f * rs, 0.40f, 1.68f, s_p5);
    pf7.init(0.58f * rs, 0.90f * rs, 0.38f, 1.50f, s_p7);

    constexpr float kInvLat = 1.0f / static_cast<float>(kLatticeDim);
    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const float v = static_cast<float>(gy) * kInvLat;
        const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const float u = static_cast<float>(gx) * kInvLat;

            const float wu = u + 0.028f * periodic_grad_noise<true>(u + 0.17f, v + 0.43f, 4u, s_wu4) +
                             0.014f * periodic_grad_noise<false>(u + 0.53f, v + 0.11f, 7u, s_wu7);
            const float wv = v + 0.028f * periodic_grad_noise<true>(u + 0.61f, v + 0.29f, 4u, s_wv4) +
                             0.014f * periodic_grad_noise<false>(u + 0.23f, v + 0.71f, 7u, s_wv7);

            const float domes_lg = pf4.eval(wu + 0.14f, wv + 0.31f);
            const float domes_md = pf5.eval(wu + 0.41f, wv + 0.67f);
            const float domes_sm = pf7.eval(wu + 0.73f, wv + 0.19f);
            const float domes = 0.44f * domes_lg + 0.34f * domes_md + 0.22f * domes_sm;

            const float fb4 = silky_octave(periodic_grad_noise<true>(wu + 0.23f, wv + 0.51f, 4u, s_f4));
            const float fb6 = silky_octave(periodic_grad_noise<false>(wu + 0.57f, wv + 0.33f, 6u, s_f6));
            const float fb9 = silky_octave(periodic_grad_noise<true>(wu + 0.79f, wv + 0.87f, 9u, s_f9));
            const float cushion = 0.46f * fb4 + 0.34f * fb6 + 0.20f * fb9;

            const float combined = w_domes * domes + w_cushion * cushion + tuning.coverage_bias;
            const float h_lin = smoothstep_f(clear_lo, clear_hi, combined);
            const float h = std::clamp(h_lin * (1.16f - 0.16f * h_lin), 0.0f, 1.0f);

            // Preserve unsaturated convex dome relief inside dense cloud plateaus so 315-deg NW shading
            // sculpts quilted cumulus pillows and CROWN caps form solid rounded domes with zero donut holes.
            const float dome_peak = smoothstep_f(0.24f, 0.94f, domes);
            const float h_relief = std::clamp(h * (0.48f + 0.52f * dome_peak), 0.0f, 1.0f);

            LatticeNode& node = lattice[row_off + gx];
            node.h16 = to_u16(h * 65535.0f);
            node.light_or_ao = 0u;
            node.shadow_a = to_u8(h_relief * 255.0f);
        }
    }
}

// Unified tomographic 80x80 canopy synthesizer for MACRO (Plane 1), CROWN (Plane 2),
// and GROUND_SHADOW (Plane 0) sharing the exact same heightfield lattice and seed.
TV_FOG_NOINLINE void generate_cloud_canopy_slice(
    uint32_t size_px,
    uint32_t seed,
    uint32_t theme_idx,
    CanopySliceKind slice_kind,
    const tv_fog_cloud_tuning_t& tuning,
    uint8_t* out_rgba
) noexcept {
    const bool elevated_3d = (tuning.parallax_layers >= 2u);
    const bool is_ground_shadow = (slice_kind == CanopySliceKind::kGroundShadow);
    const bool is_crown = (slice_kind == CanopySliceKind::kCrown);
    const bool embed_shadow_in_macro = (slice_kind == CanopySliceKind::kMacro) && !elevated_3d;

    const VolumetricPalette pal = volumetric_palette_for(theme_idx, elevated_3d && !is_ground_shadow);

    std::array<LatticeNode, kLatticeArea> lattice{};
    std::array<uint16_t, kWispArea> wisp32{};
    if (!is_ground_shadow && !is_crown) {
        build_wisp32_lut(wisp32, seed ^ UINT32_C(0x6b2f91a3));
    }

    // Stage A: 80x80 periodic torus cumulus heightfield H.
    build_canopy_lattice_stage_a(lattice, seed, tuning);

    // Stage B0: 2 passes of periodic 3x3 Gaussian smooth -> smooth dome field H_lit in shadow_a.
    blur_shadow_channel_3x3(lattice);
    blur_shadow_channel_3x3(lattice);

    // Stage B1: Smooth 315-deg NW dome illumination strictly from low-pass H_lit (skipped for GROUND_SHADOW).
    if (!is_ground_shadow) {
        auto sample_h_lit = [&](int gx, int gy) noexcept -> float {
            const uint32_t ux = wrap_lattice_coord(gx);
            const uint32_t uy = wrap_lattice_coord(gy);
            return static_cast<float>(lattice[static_cast<size_t>(uy) * kLatticeDim + ux].shadow_a) * (1.0f / 255.0f);
        };

        const float lgain = tuning.lighting_gain;
        const float ustr = tuning.underbelly_strength;

        for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
            const int iy = static_cast<int>(gy);
            const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
            for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
                const int ix = static_cast<int>(gx);
                const float h = sample_h_lit(ix, iy);

                const float h_se1 = sample_h_lit(ix + 1, iy + 1);
                const float h_se2 = sample_h_lit(ix + 2, iy + 2);
                const float h_nw1 = sample_h_lit(ix - 1, iy - 1);
                const float h_nw2 = sample_h_lit(ix - 2, iy - 2);
                const float h_nw3 = sample_h_lit(ix - 3, iy - 3);
                const float h_nw4 = sample_h_lit(ix - 4, iy - 4);

                const float s_nw = std::clamp(
                    (0.62f * (h_se1 - h_nw1) + 0.44f * (h_se2 - h_nw2)) * lgain,
                    -1.0f,
                    1.0f);

                constexpr float kRaySlope = 0.026f;
                const float d_occ = 1.2f * std::max(0.0f, h_nw1 - (h + 1.0f * kRaySlope)) +
                                    1.0f * std::max(0.0f, h_nw2 - (h + 2.0f * kRaySlope)) +
                                    0.7f * std::max(0.0f, h_nw3 - (h + 3.0f * kRaySlope)) +
                                    0.4f * std::max(0.0f, h_nw4 - (h + 4.0f * kRaySlope));
                const float t_sun = std::exp(-0.92f * lgain * d_occ);

                const float n_dot_l = std::clamp(0.56f + 0.36f * s_nw, 0.32f, 1.0f);
                const float direct = n_dot_l * (0.45f + 0.55f * t_sun);
                const float crown_lift = 0.28f * h * (0.40f + 0.60f * t_sun);
                const float lee_soft = (0.11f * (1.0f - t_sun) + 0.08f * std::max(0.0f, -s_nw)) * ustr;
                const float light = std::clamp(direct + crown_lift - lee_soft, 0.32f, 1.0f);

                lattice[row_off + gx].light_or_ao = to_u8(light * 255.0f);
            }
        }
    }

    // Stage B2: Broad blurred cast shadow (only needed for GROUND_SHADOW or legacy 2D MACRO).
    if (is_ground_shadow || embed_shadow_in_macro) {
        blur_shadow_channel_5x5(lattice);
        blur_shadow_channel_5x5(lattice);
        const float peak_sh = std::clamp(pal.peak_shadow_alpha * tuning.shadow_opacity_scale, 0.0f, 0.72f);
        for (size_t i = 0u; i < kLatticeArea; ++i) {
            const float h_sh = static_cast<float>(lattice[i].shadow_a) * (1.0f / 255.0f);
            const float alpha_s = peak_sh * smoothstep_f(0.28f, 0.84f, h_sh);
            lattice[i].shadow_a = to_u8(alpha_s * 255.0f);
        }
    }

    // Stage C: Full-resolution bilinear upsampling & slice-specific shading/compositing.
    const float inv_size = 1.0f / static_cast<float>(size_px);
    constexpr float kLatScale = static_cast<float>(kLatticeDim);
    constexpr float kInv65535 = 1.0f / 65535.0f;
    constexpr float kInv255 = 1.0f / 255.0f;
    constexpr float kEps = 1e-3f;

    if (is_ground_shadow) {
        const float alpha_v = pal.ground_veil_alpha;
        const float vr = pal.ground_veil.r;
        const float vg = pal.ground_veil.g;
        const float vb = pal.ground_veil.b;
        const float sr = pal.cast_shadow.r;
        const float sg = pal.cast_shadow.g;
        const float sb = pal.cast_shadow.b;
        const float shift = tuning.shadow_offset_cells;
        const float lat_step = kLatScale * inv_size;

        for (uint32_t y = 0u; y < size_px; ++y) {
            float slfy = static_cast<float>(y) * lat_step - shift;
            if (slfy < 0.0f) {
                slfy += kLatScale;
            }
            uint32_t sy0 = static_cast<uint32_t>(slfy);
            if (sy0 >= kLatticeDim) {
                sy0 = kLatticeDim - 1u;
            }
            const uint32_t sy1 = (sy0 + 1u == kLatticeDim) ? 0u : (sy0 + 1u);
            const float sty = slfy - static_cast<float>(sy0);
            const float sity = 1.0f - sty;
            const size_t sr0 = static_cast<size_t>(sy0) * kLatticeDim;
            const size_t sr1 = static_cast<size_t>(sy1) * kLatticeDim;

            uint8_t* row = out_rgba + static_cast<size_t>(y) * static_cast<size_t>(size_px) * 4u;
            for (uint32_t x = 0u; x < size_px; ++x) {
                float slfx = static_cast<float>(x) * lat_step - shift;
                if (slfx < 0.0f) {
                    slfx += kLatScale;
                }
                uint32_t sx0 = static_cast<uint32_t>(slfx);
                if (sx0 >= kLatticeDim) {
                    sx0 = kLatticeDim - 1u;
                }
                const uint32_t sx1 = (sx0 + 1u == kLatticeDim) ? 0u : (sx0 + 1u);
                const float stx = slfx - static_cast<float>(sx0);
                const float sitx = 1.0f - stx;
                const float alpha_s = (sitx * sity * static_cast<float>(lattice[sr0 + sx0].shadow_a) +
                                       stx * sity * static_cast<float>(lattice[sr0 + sx1].shadow_a) +
                                       sitx * sty * static_cast<float>(lattice[sr1 + sx0].shadow_a) +
                                       stx * sty * static_cast<float>(lattice[sr1 + sx1].shadow_a)) * kInv255;

                // Associative Porter-Duff: Cast Shadow OVER Rayleigh Ground Veil
                const float eff_v = (1.0f - alpha_s) * alpha_v;
                const float alpha_out = alpha_s + eff_v;
                const float premul_r = alpha_s * sr + eff_v * vr;
                const float premul_g = alpha_s * sg + eff_v * vg;
                const float premul_b = alpha_s * sb + eff_v * vb;
                const float inv_a = 1.0f / (alpha_out + kEps);

                uint8_t* px = row + static_cast<size_t>(x) * 4u;
                px[0] = to_u8((premul_r + kEps * vr) * inv_a);
                px[1] = to_u8((premul_g + kEps * vg) * inv_a);
                px[2] = to_u8((premul_b + kEps * vb) * inv_a);
                px[3] = to_u8(alpha_out * 255.0f);
            }
        }
        return;
    }

    const float trough_a = std::min(
        tuning.trough_alpha_floor * (theme_idx == 2u ? 0.72f : 1.0f),
        pal.peak_macro_alpha * 0.95f);
    const float alpha_span = pal.peak_macro_alpha - trough_a;
    // Monotonic threshold on Gaussian-smoothed h_smooth (Stage B0 shadow_a) -> plump rounded domes,
    // zero donut holes and zero detached specks.
    const float crown_edge0 = std::clamp(tuning.crown_height_threshold - 0.19f, 0.15f, 0.78f);
    const float crown_edge1 = std::clamp(tuning.crown_height_threshold + 0.04f, crown_edge0 + 0.14f, 0.96f);
    const float lat_step = kLatScale * inv_size;

    // 768-byte packed RGB LUT over [0..255] illumination index eliminates per-pixel smoothstep/branching.
    std::array<uint8_t, static_cast<size_t>(256u) * 3u> rgb_lut{};
    for (size_t i = 0u; i < 256u; ++i) {
        const float l_in = static_cast<float>(i) * kInv255;
        const float l_eval = is_crown ? std::clamp(l_in * 1.10f + 0.12f, 0.66f, 1.0f) : l_in;
        const RgbStop c = eval_volumetric_color(pal, l_eval, is_crown);
        rgb_lut[i * 3u + 0u] = to_u8(c.r);
        rgb_lut[i * 3u + 1u] = to_u8(c.g);
        rgb_lut[i * 3u + 2u] = to_u8(c.b);
    }

    if (is_crown) {
        // Extra gentle 3x3 smooth pass on h_smooth (shadow_a) ensures ultra-clean convex dome caps
        // with zero isolated specks or ring cutouts.
        blur_shadow_channel_3x3(lattice);
        for (uint32_t y = 0u; y < size_px; ++y) {
            const float lfy = static_cast<float>(y) * lat_step;
            uint32_t ly0 = static_cast<uint32_t>(lfy);
            if (ly0 >= kLatticeDim) {
                ly0 = kLatticeDim - 1u;
            }
            const uint32_t ly1 = (ly0 + 1u == kLatticeDim) ? 0u : (ly0 + 1u);
            const float ty = lfy - static_cast<float>(ly0);
            const float ity = 1.0f - ty;
            const size_t r0 = static_cast<size_t>(ly0) * kLatticeDim;
            const size_t r1 = static_cast<size_t>(ly1) * kLatticeDim;

            uint8_t* row = out_rgba + static_cast<size_t>(y) * static_cast<size_t>(size_px) * 4u;
            for (uint32_t x = 0u; x < size_px; ++x) {
                const float lfx = static_cast<float>(x) * lat_step;
                uint32_t lx0 = static_cast<uint32_t>(lfx);
                if (lx0 >= kLatticeDim) {
                    lx0 = kLatticeDim - 1u;
                }
                const uint32_t lx1 = (lx0 + 1u == kLatticeDim) ? 0u : (lx0 + 1u);
                const float tx = lfx - static_cast<float>(lx0);
                const float itx = 1.0f - tx;

                const float w00 = itx * ity;
                const float w10 = tx * ity;
                const float w01 = itx * ty;
                const float w11 = tx * ty;

                const LatticeNode& n00 = lattice[r0 + lx0];
                const LatticeNode& n10 = lattice[r0 + lx1];
                const LatticeNode& n01 = lattice[r1 + lx0];
                const LatticeNode& n11 = lattice[r1 + lx1];

                const float h_smooth = (w00 * static_cast<float>(n00.shadow_a) +
                                        w10 * static_cast<float>(n10.shadow_a) +
                                        w01 * static_cast<float>(n01.shadow_a) +
                                        w11 * static_cast<float>(n11.shadow_a)) * kInv255;
                const float light255 = w00 * static_cast<float>(n00.light_or_ao) +
                                       w10 * static_cast<float>(n10.light_or_ao) +
                                       w01 * static_cast<float>(n01.light_or_ao) +
                                       w11 * static_cast<float>(n11.light_or_ao);

                const float alpha_c = pal.peak_crown_alpha * smoothstep_f(crown_edge0, crown_edge1, h_smooth);
                const size_t li = static_cast<size_t>(to_u8(light255)) * 3u;

                uint8_t* px = row + static_cast<size_t>(x) * 4u;
                px[0] = rgb_lut[li + 0u];
                px[1] = rgb_lut[li + 1u];
                px[2] = rgb_lut[li + 2u];
                px[3] = to_u8(alpha_c * 255.0f);
            }
        }
        return;
    }

    // MACRO slice (Plane 1): fast 3D path (detached shadow) vs legacy 2D embedded-shadow path
    if (!embed_shadow_in_macro) {
        for (uint32_t y = 0u; y < size_px; ++y) {
            const float v = static_cast<float>(y) * inv_size;
            const float lfy = static_cast<float>(y) * lat_step;
            uint32_t ly0 = static_cast<uint32_t>(lfy);
            if (ly0 >= kLatticeDim) {
                ly0 = kLatticeDim - 1u;
            }
            const uint32_t ly1 = (ly0 + 1u == kLatticeDim) ? 0u : (ly0 + 1u);
            const float ty = lfy - static_cast<float>(ly0);
            const float ity = 1.0f - ty;
            const size_t r0 = static_cast<size_t>(ly0) * kLatticeDim;
            const size_t r1 = static_cast<size_t>(ly1) * kLatticeDim;

            uint8_t* row = out_rgba + static_cast<size_t>(y) * static_cast<size_t>(size_px) * 4u;
            for (uint32_t x = 0u; x < size_px; ++x) {
                const float lfx = static_cast<float>(x) * lat_step;
                uint32_t lx0 = static_cast<uint32_t>(lfx);
                if (lx0 >= kLatticeDim) {
                    lx0 = kLatticeDim - 1u;
                }
                const uint32_t lx1 = (lx0 + 1u == kLatticeDim) ? 0u : (lx0 + 1u);
                const float tx = lfx - static_cast<float>(lx0);
                const float itx = 1.0f - tx;

                const float w00 = itx * ity;
                const float w10 = tx * ity;
                const float w01 = itx * ty;
                const float w11 = tx * ty;

                const LatticeNode& n00 = lattice[r0 + lx0];
                const LatticeNode& n10 = lattice[r0 + lx1];
                const LatticeNode& n01 = lattice[r1 + lx0];
                const LatticeNode& n11 = lattice[r1 + lx1];

                const float h_base = (w00 * static_cast<float>(n00.h16) +
                                      w10 * static_cast<float>(n10.h16) +
                                      w01 * static_cast<float>(n01.h16) +
                                      w11 * static_cast<float>(n11.h16)) * kInv65535;
                const float light255 = w00 * static_cast<float>(n00.light_or_ao) +
                                       w10 * static_cast<float>(n10.light_or_ao) +
                                       w01 * static_cast<float>(n01.light_or_ao) +
                                       w11 * static_cast<float>(n11.light_or_ao);

                float h_final = h_base;
                if (h_base > 0.02f && h_base < 0.80f) {
                    const float u = static_cast<float>(x) * inv_size;
                    const float wisp = sample_wisp32_bilinear(wisp32, u * 6.0f + v * 1.0f, v * 6.0f - u * 1.0f);
                    const float margin_band = smoothstep_f(0.02f, 0.24f, h_base) *
                                              (1.0f - smoothstep_f(0.42f, 0.80f, h_base));
                    h_final = std::clamp(h_base + margin_band * (wisp - 0.50f) * 0.20f, 0.0f, 1.0f);
                }

                const float canopy_t = smoothstep_f(0.05f, tuning.canopy_saturation_h, h_final);
                const float alpha_c = trough_a + alpha_span * canopy_t;
                const size_t li = static_cast<size_t>(to_u8(light255)) * 3u;

                uint8_t* px = row + static_cast<size_t>(x) * 4u;
                px[0] = rgb_lut[li + 0u];
                px[1] = rgb_lut[li + 1u];
                px[2] = rgb_lut[li + 2u];
                px[3] = to_u8(alpha_c * 255.0f);
            }
        }
        return;
    }

    // Legacy 2D MACRO path (parallax_layers <= 1): Cloud OVER Whisper Cast Shadow
    for (uint32_t y = 0u; y < size_px; ++y) {
        const float v = static_cast<float>(y) * inv_size;
        const float lfy = static_cast<float>(y) * lat_step;
        uint32_t ly0 = static_cast<uint32_t>(lfy);
        if (ly0 >= kLatticeDim) {
            ly0 = kLatticeDim - 1u;
        }
        const uint32_t ly1 = (ly0 + 1u == kLatticeDim) ? 0u : (ly0 + 1u);
        const float ty = lfy - static_cast<float>(ly0);
        const float ity = 1.0f - ty;
        const size_t r0 = static_cast<size_t>(ly0) * kLatticeDim;
        const size_t r1 = static_cast<size_t>(ly1) * kLatticeDim;
        const float slfy = lfy - tuning.shadow_offset_cells;

        uint8_t* row = out_rgba + static_cast<size_t>(y) * static_cast<size_t>(size_px) * 4u;
        for (uint32_t x = 0u; x < size_px; ++x) {
            const float lfx = static_cast<float>(x) * lat_step;
            uint32_t lx0 = static_cast<uint32_t>(lfx);
            if (lx0 >= kLatticeDim) {
                lx0 = kLatticeDim - 1u;
            }
            const uint32_t lx1 = (lx0 + 1u == kLatticeDim) ? 0u : (lx0 + 1u);
            const float tx = lfx - static_cast<float>(lx0);
            const float itx = 1.0f - tx;

            const float w00 = itx * ity;
            const float w10 = tx * ity;
            const float w01 = itx * ty;
            const float w11 = tx * ty;

            const LatticeNode& n00 = lattice[r0 + lx0];
            const LatticeNode& n10 = lattice[r0 + lx1];
            const LatticeNode& n01 = lattice[r1 + lx0];
            const LatticeNode& n11 = lattice[r1 + lx1];

            const float h_base = (w00 * static_cast<float>(n00.h16) +
                                  w10 * static_cast<float>(n10.h16) +
                                  w01 * static_cast<float>(n01.h16) +
                                  w11 * static_cast<float>(n11.h16)) * kInv65535;
            const float light = (w00 * static_cast<float>(n00.light_or_ao) +
                                 w10 * static_cast<float>(n10.light_or_ao) +
                                 w01 * static_cast<float>(n01.light_or_ao) +
                                 w11 * static_cast<float>(n11.light_or_ao)) * kInv255;

            float h_final = h_base;
            if (h_base > 0.02f && h_base < 0.80f) {
                const float u = static_cast<float>(x) * inv_size;
                const float wisp = sample_wisp32_bilinear(wisp32, u * 6.0f + v * 1.0f, v * 6.0f - u * 1.0f);
                const float margin_band = smoothstep_f(0.02f, 0.24f, h_base) *
                                          (1.0f - smoothstep_f(0.42f, 0.80f, h_base));
                h_final = std::clamp(h_base + margin_band * (wisp - 0.50f) * 0.20f, 0.0f, 1.0f);
            }

            const float canopy_t = smoothstep_f(0.05f, tuning.canopy_saturation_h, h_final);
            const float alpha_c = trough_a + alpha_span * canopy_t;
            const RgbStop cc = eval_volumetric_color(pal, light);

            const float alpha_s = sample_shadow_bilinear(lattice, lfx - tuning.shadow_offset_cells, slfy);
            const float eff_s = (1.0f - alpha_c) * alpha_s;
            const float alpha_out = alpha_c + eff_s;
            const float premul_r = alpha_c * cc.r + eff_s * pal.cast_shadow.r;
            const float premul_g = alpha_c * cc.g + eff_s * pal.cast_shadow.g;
            const float premul_b = alpha_c * cc.b + eff_s * pal.cast_shadow.b;
            const float inv_a = 1.0f / (alpha_out + kEps);

            uint8_t* px = row + static_cast<size_t>(x) * 4u;
            px[0] = to_u8((premul_r + kEps * cc.r) * inv_a);
            px[1] = to_u8((premul_g + kEps * cc.g) * inv_a);
            px[2] = to_u8((premul_b + kEps * cc.b) * inv_a);
            px[3] = to_u8(alpha_out * 255.0f);
        }
    }
}

TV_FOG_NOINLINE void generate_cloud_micro(
    uint32_t size_px,
    uint32_t seed,
    uint32_t theme_idx,
    const tv_fog_cloud_tuning_t& tuning,
    uint8_t* out_rgba
) noexcept {
    const bool elevated_3d = (tuning.parallax_layers >= 2u);
    const VolumetricPalette pal = volumetric_palette_for(theme_idx, elevated_3d);

    std::array<LatticeNode, kLatticeArea> lattice{};
    std::array<uint16_t, kWispArea> wisp32{};
    const uint32_t s_base = seed ^ UINT32_C(0x37a5c1d9);
    build_wisp32_lut(wisp32, s_base ^ UINT32_C(0x9e3779b9));

    const uint32_t s_wu = s_base ^ UINT32_C(0x4cf5ad43);
    const uint32_t s_wv = s_base ^ UINT32_C(0x94d049bb);
    const uint32_t s_p4 = s_base ^ UINT32_C(0xbf58476d);
    const uint32_t s_p7 = s_base ^ UINT32_C(0x8a5cd789);
    const uint32_t s_f3 = s_base ^ UINT32_C(0x1b873593);
    const uint32_t s_f6 = s_base ^ UINT32_C(0x27d4eb2f);

    constexpr float kPhaseU = 0.371f;
    constexpr float kPhaseV = 0.618f;
    constexpr float kInvLat = 1.0f / static_cast<float>(kLatticeDim);
    const float rs = tuning.puff_radius_scale;

    PuffField<4u> pf4{};
    PuffField<7u> pf7{};
    pf4.init(0.64f * rs, 0.94f * rs, 0.32f, 1.65f, s_p4);
    pf7.init(0.60f * rs, 0.88f * rs, 0.34f, 1.55f, s_p7);

    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const float v = static_cast<float>(gy) * kInvLat + kPhaseV;
        const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const float u = static_cast<float>(gx) * kInvLat + kPhaseU;

            const float wu = u + 0.036f * periodic_grad_noise<true>(u + 0.21f, v + 0.39f, 3u, s_wu);
            const float wv = v + 0.036f * periodic_grad_noise<true>(u + 0.67f, v + 0.13f, 3u, s_wv);

            const float p4 = pf4.eval(wu + 0.31f, wv + 0.17f);
            const float p7 = pf7.eval(wu + 0.67f, wv + 0.43f);
            const float puffs = 0.56f * p4 + 0.44f * p7;

            const float f3 = silky_octave(periodic_grad_noise<true>(wu + 0.17f, wv + 0.63f, 3u, s_f3));
            const float f6 = silky_octave(periodic_grad_noise<false>(wu + 0.71f, wv + 0.27f, 6u, s_f6));
            const float veil = 0.58f * f3 + 0.42f * f6;

            const float combined = 0.46f * puffs + 0.54f * veil;
            const float h = smoothstep_f(0.40f, 0.76f, combined);

            LatticeNode& node = lattice[row_off + gx];
            node.h16 = to_u16(h * 65535.0f);
            node.light_or_ao = 0u;
            node.shadow_a = to_u8(h * 255.0f);
        }
    }

    blur_shadow_channel_3x3(lattice);
    blur_shadow_channel_3x3(lattice);

    auto sample_h_lit = [&](int gx, int gy) noexcept -> float {
        const uint32_t ux = wrap_lattice_coord(gx);
        const uint32_t uy = wrap_lattice_coord(gy);
        return static_cast<float>(lattice[static_cast<size_t>(uy) * kLatticeDim + ux].shadow_a) * (1.0f / 255.0f);
    };

    const float lgain = tuning.lighting_gain;
    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const int iy = static_cast<int>(gy);
        const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const int ix = static_cast<int>(gx);
            const float h = sample_h_lit(ix, iy);
            const float h_se = sample_h_lit(ix + 1, iy + 1);
            const float h_nw = sample_h_lit(ix - 1, iy - 1);
            const float s_nw = std::clamp(0.65f * (h_se - h_nw) * lgain, -1.0f, 1.0f);
            const float light = std::clamp(0.74f + 0.16f * s_nw + 0.16f * h, 0.58f, 1.0f);
            lattice[row_off + gx].light_or_ao = to_u8(light * 255.0f);
        }
    }

    const float inv_size = 1.0f / static_cast<float>(size_px);
    constexpr float kLatScale = static_cast<float>(kLatticeDim);
    constexpr float kInv65535 = 1.0f / 65535.0f;
    constexpr float kInv255 = 1.0f / 255.0f;

    for (uint32_t y = 0u; y < size_px; ++y) {
        const float v = static_cast<float>(y) * inv_size;
        const float lfy = v * kLatScale;
        uint32_t ly0 = static_cast<uint32_t>(lfy);
        if (ly0 >= kLatticeDim) {
            ly0 = kLatticeDim - 1u;
        }
        const uint32_t ly1 = (ly0 + 1u == kLatticeDim) ? 0u : (ly0 + 1u);
        const float ty = lfy - static_cast<float>(ly0);
        const float ity = 1.0f - ty;
        const size_t r0 = static_cast<size_t>(ly0) * kLatticeDim;
        const size_t r1 = static_cast<size_t>(ly1) * kLatticeDim;

        uint8_t* row = out_rgba + static_cast<size_t>(y) * static_cast<size_t>(size_px) * 4u;
        for (uint32_t x = 0u; x < size_px; ++x) {
            const float u = static_cast<float>(x) * inv_size;
            const float lfx = u * kLatScale;
            uint32_t lx0 = static_cast<uint32_t>(lfx);
            if (lx0 >= kLatticeDim) {
                lx0 = kLatticeDim - 1u;
            }
            const uint32_t lx1 = (lx0 + 1u == kLatticeDim) ? 0u : (lx0 + 1u);
            const float tx = lfx - static_cast<float>(lx0);
            const float itx = 1.0f - tx;

            const float w00 = itx * ity;
            const float w10 = tx * ity;
            const float w01 = itx * ty;
            const float w11 = tx * ty;

            const LatticeNode& n00 = lattice[r0 + lx0];
            const LatticeNode& n10 = lattice[r0 + lx1];
            const LatticeNode& n01 = lattice[r1 + lx0];
            const LatticeNode& n11 = lattice[r1 + lx1];

            const float h_base = (w00 * static_cast<float>(n00.h16) +
                                  w10 * static_cast<float>(n10.h16) +
                                  w01 * static_cast<float>(n01.h16) +
                                  w11 * static_cast<float>(n11.h16)) * kInv65535;
            const float light = (w00 * static_cast<float>(n00.light_or_ao) +
                                 w10 * static_cast<float>(n10.light_or_ao) +
                                 w01 * static_cast<float>(n01.light_or_ao) +
                                 w11 * static_cast<float>(n11.light_or_ao)) * kInv255;

            float h_final = h_base;
            if (h_base > 0.005f) {
                const float wisp = sample_wisp32_bilinear(wisp32, u * 5.0f, v * 5.0f);
                const float edge_band = smoothstep_f(0.005f, 0.25f, h_base) *
                                        (1.0f - smoothstep_f(0.45f, 0.85f, h_base));
                h_final = std::clamp(h_base + edge_band * (wisp - 0.50f) * 0.22f, 0.0f, 1.0f);
            }

            const float alpha_c = pal.peak_micro_alpha * smoothstep_f(0.03f, 0.82f, h_final);
            const RgbStop cc = eval_volumetric_color(pal, light, true);

            uint8_t* px = row + static_cast<size_t>(x) * 4u;
            px[0] = to_u8(cc.r);
            px[1] = to_u8(cc.g);
            px[2] = to_u8(cc.b);
            px[3] = to_u8(alpha_c * 255.0f);
        }
    }
}

inline uint32_t clamp_stipple_period(uint32_t desired, uint32_t size_px) noexcept {
    uint32_t max_p = size_px / 2u;
    if (max_p < 2u) {
        max_p = 2u;
    }
    return std::min(desired, max_p);
}

TV_FOG_NOINLINE void generate_botanical_stipple(
    uint32_t size_px,
    uint32_t seed,
    uint32_t theme_idx,
    uint8_t* out_rgba
) noexcept {
    const StipplePaletteSpec pal = stipple_palette_for(theme_idx);
    const uint32_t p0 = clamp_stipple_period(8u, size_px);
    const uint32_t p1 = clamp_stipple_period(16u, size_px);
    const uint32_t s0 = seed ^ UINT32_C(0x6b2f91a3);
    const uint32_t s1 = seed ^ UINT32_C(0xa53c7e41);

    const float inv_size = 1.0f / static_cast<float>(size_px);
    const float dr = pal.crest.r - pal.valley.r;
    const float dg = pal.crest.g - pal.valley.g;
    const float db = pal.crest.b - pal.valley.b;

    for (uint32_t y = 0u; y < size_px; ++y) {
        const float v = static_cast<float>(y) * inv_size;
        uint8_t* row = out_rgba + static_cast<size_t>(y) * static_cast<size_t>(size_px) * 4u;
        for (uint32_t x = 0u; x < size_px; ++x) {
            const float u = static_cast<float>(x) * inv_size;
            const float g0 = 0.5f + 0.5f * std::clamp(periodic_grad_noise<false>(u, v, p0, s0) * 1.4f, -1.0f, 1.0f);
            const float g1 = 0.5f + 0.5f * std::clamp(periodic_grad_noise<false>(u, v, p1, s1) * 1.4f, -1.0f, 1.0f);
            const float grain = 0.45f * g0 + 0.55f * g1;
            const float t = smoothstep_f(0.18f, 0.85f, grain);
            const float alpha = 0.04f + 0.02f * t;

            uint8_t* px = row + static_cast<size_t>(x) * 4u;
            px[0] = to_u8(pal.valley.r + dr * t);
            px[1] = to_u8(pal.valley.g + dg * t);
            px[2] = to_u8(pal.valley.b + db * t);
            px[3] = to_u8(alpha * 255.0f);
        }
    }
}

} // namespace

extern "C" {

TV_FOG_API void tv_fog_cloud_tuning_init_default(tv_fog_cloud_tuning_t* out_tuning) {
    if (out_tuning == nullptr) {
        return;
    }
    *out_tuning = default_cloud_tuning();
}

TV_FOG_API tv_fog_status_t tv_fog_build_cloud_tile_rgba_v2(
    uint32_t size_px,
    uint32_t seed,
    tv_fog_cloud_preset_t preset,
    const tv_fog_cloud_tuning_t* tuning,
    uint8_t* out_rgba,
    size_t out_rgba_len
) {
    if (out_rgba == nullptr) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    if (!is_valid_cloud_tile_size(size_px)) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    static_assert(sizeof(tv_fog_cloud_preset_t) == sizeof(uint32_t),
                  "tv_fog_cloud_preset_t ABI width must match uint32_t");
    uint32_t preset_u32 = 0u;
    std::memcpy(&preset_u32, &preset, sizeof(preset_u32));
    if (preset_u32 > static_cast<uint32_t>(TV_FOG_CLOUD_PRESET_GROUND_SHADOW_SUNLIGHT)) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    tv_fog_cloud_tuning_t effective{};
    if (!resolve_and_sanitize_tuning(tuning, effective)) {
        return TV_FOG_ERR_INVALID_ARG;
    }

    const size_t required_bytes =
        static_cast<size_t>(size_px) * static_cast<size_t>(size_px) * 4u;
    if (out_rgba_len < required_bytes) {
        return TV_FOG_ERR_INVALID_ARG;
    }

    const uint32_t kind = preset_u32 / 4u;      // 0=MACRO, 1=MICRO, 2=STIPPLE, 3=CROWN, 4=GROUND_SHADOW
    const uint32_t theme_idx = preset_u32 % 4u; // 0=ALABASTER, 1=ALPINE, 2=OBSIDIAN, 3=SUNLIGHT

    if (theme_idx == 3u) {
        std::memset(out_rgba, 0, required_bytes);
        return TV_FOG_OK;
    }

    switch (kind) {
        case 0u:
            generate_cloud_canopy_slice(size_px, seed, theme_idx, CanopySliceKind::kMacro, effective, out_rgba);
            break;
        case 1u:
            generate_cloud_micro(size_px, seed, theme_idx, effective, out_rgba);
            break;
        case 2u:
            generate_botanical_stipple(size_px, seed, theme_idx, out_rgba);
            break;
        case 3u:
            generate_cloud_canopy_slice(size_px, seed, theme_idx, CanopySliceKind::kCrown, effective, out_rgba);
            break;
        case 4u:
            generate_cloud_canopy_slice(size_px, seed, theme_idx, CanopySliceKind::kGroundShadow, effective, out_rgba);
            break;
        default:
            return TV_FOG_ERR_INVALID_ARG;
    }
    return TV_FOG_OK;
}

TV_FOG_API tv_fog_status_t tv_fog_build_cloud_tile_rgba(
    uint32_t size_pot,
    uint32_t seed,
    tv_fog_cloud_preset_t preset,
    uint8_t* out_rgba,
    size_t out_rgba_len
) {
    // INVARIANT: Legacy v1 callers render flat 2D FillLayers (no FillExtrusion light mul or
    // detached z=0 GROUND_SHADOW layer), so pin parallax_layers = 0 for embedded SE shadow
    // and non-3D-light-compensated Obsidian stops.
    tv_fog_cloud_tuning_t defaults{};
    tv_fog_cloud_tuning_init_default(&defaults);
    defaults.parallax_layers = 0u;
    return tv_fog_build_cloud_tile_rgba_v2(size_pot, seed, preset, &defaults, out_rgba, out_rgba_len);
}

TV_FOG_API tv_fog_status_t tv_fog_build_stipple_tile_rgba(
    uint32_t size_pot,
    uint32_t seed,
    uint32_t palette,
    uint8_t* out_rgba,
    size_t out_rgba_len
) {
    if (!is_valid_stipple_tile_size(size_pot)) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    if (palette > static_cast<uint32_t>(TV_FOG_THEME_SUNLIGHT)) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    const auto preset = static_cast<tv_fog_cloud_preset_t>(
        static_cast<uint32_t>(TV_FOG_CLOUD_PRESET_STIPPLE_ALABASTER) + palette
    );
    return tv_fog_build_cloud_tile_rgba(size_pot, seed, preset, out_rgba, out_rgba_len);
}

} // extern "C"
