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
// strictly under the 32 KB iOS secondary-thread stack frame budget with zero heap allocations.
struct alignas(4) LatticeNode {
    uint16_t h16;         // [0..65535] cloud dome height H (read-only during Stage B)
    uint8_t light_or_ao;  // Stage A: gentle lobe AO [0..255]; Stage B: 315-deg NW illumination [0..255]
    uint8_t shadow_a;     // Stage B: 135-deg SE whisper-soft cast shadow alpha [0..255]
};
static_assert(sizeof(LatticeNode) == 4u, "LatticeNode must stay 4 bytes for < 32 KB stack frame");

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
    const float t = std::clamp((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

inline float wrap_unit(float u) noexcept {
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

// Anisotropic strictly periodic gradient noise on T^2 (distinct integer U/V periods for sweeping wisps).
inline float periodic_grad_noise_aniso(
    float u,
    float v,
    uint32_t period_u,
    uint32_t period_v,
    uint32_t oct_seed
) noexcept {
    const float x = wrap_unit(u) * static_cast<float>(period_u);
    const float y = wrap_unit(v) * static_cast<float>(period_v);
    uint32_t ix0 = static_cast<uint32_t>(x);
    uint32_t iy0 = static_cast<uint32_t>(y);
    if (ix0 >= period_u) {
        ix0 = period_u - 1u;
    }
    if (iy0 >= period_v) {
        iy0 = period_v - 1u;
    }
    const float fx = x - static_cast<float>(ix0);
    const float fy = y - static_cast<float>(iy0);

    const uint32_t wx1 = (ix0 + 1u == period_u) ? 0u : (ix0 + 1u);
    const uint32_t wy1 = (iy0 + 1u == period_v) ? 0u : (iy0 + 1u);

    const float fx1 = fx - 1.0f;
    const float fy1 = fy - 1.0f;

    const float d00 = grad_dot_rot37(hash_lattice(ix0, iy0, oct_seed), fx, fy);
    const float d10 = grad_dot_rot37(hash_lattice(wx1, iy0, oct_seed), fx1, fy);
    const float d01 = grad_dot_rot37(hash_lattice(ix0, wy1, oct_seed), fx, fy1);
    const float d11 = grad_dot_rot37(hash_lattice(wx1, wy1, oct_seed), fx1, fy1);

    const float sx = quintic_fade(fx);
    const float sy = quintic_fade(fy);

    const float nx0 = d00 + sx * (d10 - d00);
    const float nx1 = d01 + sx * (d11 - d01);
    return nx0 + sy * (nx1 - nx0);
}

// Pure C^2 silky cloud octave in [0, 1] (no |g| zero-crossing troughs or dimple creases).
inline float silky_octave(float g) noexcept {
    const float t = 0.5f + 0.5f * std::clamp(g * 1.50f, -1.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

struct SwellSample {
    float swell;   // Smooth C^2 overlapping cumulus dome swell (100% continuous, zero eye-socket holes)
    float crevice; // Gentle inter-lobe softness for subtle shading nuance
};

// Strictly periodic C^2 cumulus swell field on torus T^2 (guaranteed pocket-free continuous swells).
inline SwellSample periodic_cumulus_swell(
    float u,
    float v,
    uint32_t period,
    float base_radius,
    uint32_t seed
) noexcept {
    const float p_f = static_cast<float>(period);
    const float x = wrap_unit(u) * p_f;
    const float y = wrap_unit(v) * p_f;
    const int p_i = static_cast<int>(period);
    int cx = static_cast<int>(std::floor(x));
    int cy = static_cast<int>(std::floor(y));
    const float fx = x - static_cast<float>(cx);
    const float fy = y - static_cast<float>(cy);
    if (cx >= p_i) {
        cx -= p_i;
    }
    if (cy >= p_i) {
        cy -= p_i;
    }

    float sum_meta = 0.0f;
    float f1_sq = 100.0f;
    float f2_sq = 100.0f;

    for (int dy = -1; dy <= 1; ++dy) {
        int ny = cy + dy;
        if (ny < 0) {
            ny += p_i;
        } else if (ny >= p_i) {
            ny -= p_i;
        }
        const auto uy = static_cast<uint32_t>(ny);
        for (int dx = -1; dx <= 1; ++dx) {
            int nx = cx + dx;
            if (nx < 0) {
                nx += p_i;
            } else if (nx >= p_i) {
                nx -= p_i;
            }
            const auto ux = static_cast<uint32_t>(nx);

            const uint32_t hx = hash_lattice(ux, uy, seed);
            const uint32_t hy = hash_lattice(ux, uy, seed ^ UINT32_C(0x9e3779b9));
            const uint32_t ha = hash_lattice(ux, uy, seed ^ UINT32_C(0x517cc1b7));
            const uint32_t hr = hash_lattice(ux, uy, seed ^ UINT32_C(0x85ebca6b));

            const float jx = 0.18f + 0.64f * hash_unit_f(hx);
            const float jy = 0.18f + 0.64f * hash_unit_f(hy);
            const float amp = 0.60f + 0.40f * hash_unit_f(ha);
            const float rad = base_radius * (0.88f + 0.22f * hash_unit_f(hr));

            const float px = static_cast<float>(dx) + jx - fx;
            const float py = static_cast<float>(dy) + jy - fy;
            const float raw_d2 = px * px + py * py;
            if (raw_d2 < f1_sq) {
                f2_sq = f1_sq;
                f1_sq = raw_d2;
            } else if (raw_d2 < f2_sq) {
                f2_sq = raw_d2;
            }
            const float d2 = raw_d2 / (rad * rad);
            if (d2 < 1.0f) {
                const float one_minus = 1.0f - d2;
                sum_meta += amp * one_minus * one_minus;
            }
        }
    }

    const float f1 = std::sqrt(f1_sq);
    const float f2 = std::sqrt(f2_sq);
    // Combine smooth metaball sum with pocket-free inverted Worley dome (1 - (F1/1.08)^2)
    // so cloud interiors stay lush and pillowy with ZERO punched-out oval gaps.
    const float meta_s = 1.0f - std::exp(-1.25f * sum_meta);
    const float worley_s = std::clamp(1.0f - (f1 * f1) * (1.0f / 1.15f), 0.0f, 1.0f);
    const float swell = 0.55f * meta_s + 0.45f * worley_s;
    const float crevice = smoothstep_f(0.0f, 0.30f, f2 - f1);
    return SwellSample{swell, crevice};
}

struct RgbStop {
    float r;
    float g;
    float b;
};

struct VolumetricPalette {
    RgbStop sunlit_crest;
    RgbStop midtone;
    RgbStop underbelly;
    RgbStop cast_shadow;
    float min_trough_alpha;
    float peak_macro_alpha;
    float peak_micro_alpha;
    float peak_shadow_alpha;
};

inline VolumetricPalette volumetric_palette_for(uint32_t theme_idx) noexcept {
    switch (theme_idx) {
        case 0u: // ALABASTER: luminous porcelain-white crests + delicate sky-blue underside + whisper shadow
            return VolumetricPalette{
                {255.0f, 254.0f, 251.0f}, // #FFFEFB
                {238.0f, 244.0f, 251.0f}, // #EEF4FB
                {181.0f, 200.0f, 224.0f}, // #B5C8E0
                {77.0f, 98.0f, 125.0f},   // #4D627D
                0.15f,
                0.92f,
                0.46f,
                0.12f,
            };
        case 1u: // ALPINE: warm sunlit cream crests + soft alpine pine-mist underside + whisper shadow
            return VolumetricPalette{
                {255.0f, 253.0f, 247.0f}, // #FFFDF7
                {237.0f, 243.0f, 236.0f}, // #EDF3EC
                {172.0f, 192.0f, 182.0f}, // #ACC0B6
                {63.0f, 87.0f, 74.0f},    // #3F574A
                0.15f,
                0.91f,
                0.44f,
                0.12f,
            };
        case 2u: // OBSIDIAN: silky moonlit silver-blue glow + deep nocturnal indigo body + velvet underside
        default:
            return VolumetricPalette{
                {124.0f, 156.0f, 208.0f}, // #7C9CD0 pearlescent moonlit crest
                {46.0f, 68.0f, 110.0f},   // #2E446E silky nocturnal indigo
                {20.0f, 32.0f, 56.0f},    // #142038 velvet night underside
                {2.0f, 4.0f, 10.0f},      // #02040A whisper eclipse shadow
                0.16f,
                0.88f,
                0.38f,
                0.24f,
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
    const int v = static_cast<int>(std::lroundf(x));
    return static_cast<uint8_t>(std::clamp(v, 0, 255));
}

inline uint16_t to_u16(float x) noexcept {
    const int v = static_cast<int>(std::lroundf(x));
    return static_cast<uint16_t>(std::clamp(v, 0, 65535));
}

inline RgbStop eval_volumetric_color(const VolumetricPalette& pal, float light) noexcept {
    // Silky 3-zone aerial cumulus ramp: delicate cool undersides (< 0.50), luminous billowing
    // midtones (0.50..0.76), and airy sunlit/moonlit crowns (> 0.76).
    constexpr float kMidPivot = 0.50f;
    if (light < kMidPivot) {
        const float t = smoothstep_f(0.14f, kMidPivot, light);
        return RgbStop{
            pal.underbelly.r + (pal.midtone.r - pal.underbelly.r) * t,
            pal.underbelly.g + (pal.midtone.g - pal.underbelly.g) * t,
            pal.underbelly.b + (pal.midtone.b - pal.underbelly.b) * t,
        };
    }
    const float t = smoothstep_f(kMidPivot, 0.90f, light);
    return RgbStop{
        pal.midtone.r + (pal.sunlit_crest.r - pal.midtone.r) * t,
        pal.midtone.g + (pal.sunlit_crest.g - pal.midtone.g) * t,
        pal.midtone.b + (pal.sunlit_crest.b - pal.midtone.b) * t,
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
    const float fx = wrap_unit(u_rep) * static_cast<float>(kWispDim);
    const float fy = wrap_unit(v_rep) * static_cast<float>(kWispDim);
    const uint32_t x0 = static_cast<uint32_t>(fx) & kWispMask;
    const uint32_t y0 = static_cast<uint32_t>(fy) & kWispMask;
    const uint32_t x1 = (x0 + 1u) & kWispMask;
    const uint32_t y1 = (y0 + 1u) & kWispMask;
    const float tx = fx - std::floor(fx);
    const float ty = fy - std::floor(fy);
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

TV_FOG_NOINLINE void generate_cloud_macro(
    uint32_t size_px,
    uint32_t seed,
    uint32_t theme_idx,
    uint8_t* out_rgba
) noexcept {
    const VolumetricPalette pal = volumetric_palette_for(theme_idx);

    std::array<LatticeNode, kLatticeArea> lattice{};
    std::array<uint16_t, kWispArea> wisp32{};
    build_wisp32_lut(wisp32, seed ^ UINT32_C(0x6b2f91a3));

    const uint32_t s_wu2 = seed ^ UINT32_C(0x9e3779b9);
    const uint32_t s_wv2 = seed ^ UINT32_C(0x85ebca6b);
    const uint32_t s_wu4 = seed ^ UINT32_C(0xc2b2ae35);
    const uint32_t s_wv4 = seed ^ UINT32_C(0x27d4eb2f);
    const uint32_t s_f2 = seed ^ UINT32_C(0x1b873593);
    const uint32_t s_f4 = seed ^ UINT32_C(0x632be59b);
    const uint32_t s_f8 = seed ^ UINT32_C(0x8a5cd789);
    const uint32_t s_f14 = seed ^ UINT32_C(0xa53c7e41);
    const uint32_t s_w3 = seed ^ UINT32_C(0x4cf5ad43);
    const uint32_t s_w5 = seed ^ UINT32_C(0x94d049bb);
    const uint32_t s_w8 = seed ^ UINT32_C(0xbf58476d);

    // Stage A: 80x80 periodic torus continuous undulating sea of billowing stratocumulus + fluffy cumulus crests.
    // ~58% multi-octave billow fBM (P=2,4,8,14) + ~42% smooth C^2 Worley cumulus swells (P=3,5,8)
    // with ~0.11 wind-shear domain warp distributes 5-7 organically flowing cloud billows with zero
    // isolated sticker lumps and silky translucent sky-window troughs.
    constexpr float kInvLat = 1.0f / static_cast<float>(kLatticeDim);
    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const float v = static_cast<float>(gy) * kInvLat;
        const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const float u = static_cast<float>(gx) * kInvLat;

            // Organic wind-shear domain warp (~0.11 UV total, rotated basis prevents grid alignment)
            const float wu = u + 0.076f * periodic_grad_noise<true>(u + 0.17f, v + 0.43f, 2u, s_wu2) +
                             0.036f * periodic_grad_noise<false>(u + 0.53f, v + 0.11f, 4u, s_wu4);
            const float wv = v + 0.076f * periodic_grad_noise<true>(u + 0.61f, v + 0.29f, 2u, s_wv2) +
                             0.036f * periodic_grad_noise<false>(u + 0.23f, v + 0.71f, 4u, s_wv4);

            // Multi-octave silky billow fBM (P=2, 4, 8, 14) weighted toward lush large/medium billows
            const float fb2 = silky_octave(periodic_grad_noise<true>(wu + 0.13f, wv + 0.37f, 2u, s_f2));
            const float fb4 = silky_octave(periodic_grad_noise<false>(wu + 0.41f, wv + 0.73f, 4u, s_f4));
            const float fb8 = silky_octave(periodic_grad_noise<true>(wu + 0.67f, wv + 0.19f, 8u, s_f8));
            const float fb14 = silky_octave(periodic_grad_noise<false>(wu + 0.29f, wv + 0.83f, 14u, s_f14));
            const float fbm = 0.44f * fb2 + 0.36f * fb4 + 0.14f * fb8 + 0.06f * fb14;

            // Smooth C^2 Worley cumulus swells (P=3, 5, 8; pocket-free large & medium pillows)
            const SwellSample sw3 = periodic_cumulus_swell(wu + 0.07f, wv + 0.19f, 3u, 0.96f, s_w3);
            const SwellSample sw5 = periodic_cumulus_swell(wu + 0.31f, wv + 0.53f, 5u, 0.94f, s_w5);
            const SwellSample sw8 = periodic_cumulus_swell(wu + 0.59f, wv + 0.11f, 8u, 0.92f, s_w8);
            const float swells = 0.56f * sw3.swell + 0.34f * sw5.swell + 0.10f * sw8.swell;
            const float crevice = 0.50f * sw3.crevice + 0.35f * sw5.crevice + 0.15f * sw8.crevice;

            // Blend 58% silky billow fBM + 42% smooth Worley cumulus swells into full-range 3D cloud height:
            // ~68-74% lush billowing cloud canopy seamlessly melting into ~26-32% dreamy misty sky-windows.
            const float combined = 0.58f * fbm + 0.42f * swells;
            const float h_lin = smoothstep_f(0.39f, 0.75f, combined);
            const float h = std::clamp(h_lin * (1.16f - 0.16f * h_lin), 0.0f, 1.0f);

            LatticeNode& node = lattice[row_off + gx];
            node.h16 = to_u16(h * 65535.0f);
            node.light_or_ao = to_u8(crevice * 255.0f);
            node.shadow_a = 0u;
        }
    }

    // Stage B: Silky, light-filled 315-deg NW multiple-scattering illumination & whisper-soft 9-tap
    // 135-deg SE floating cast shadow (zero brain creases, zero hard dark pinhole dimples).
    auto sample_h = [&](int gx, int gy) noexcept -> float {
        const uint32_t ux = wrap_lattice_coord(gx);
        const uint32_t uy = wrap_lattice_coord(gy);
        return static_cast<float>(lattice[static_cast<size_t>(uy) * kLatticeDim + ux].h16) * (1.0f / 65535.0f);
    };

    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const int iy = static_cast<int>(gy);
        const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const int ix = static_cast<int>(gx);
            LatticeNode& node = lattice[row_off + gx];
            const float h = static_cast<float>(node.h16) * (1.0f / 65535.0f);
            const float crev = static_cast<float>(node.light_or_ao) * (1.0f / 255.0f);

            const float h_se = sample_h(ix + 1, iy + 1);
            const float h_se2 = sample_h(ix + 2, iy + 2);
            const float h1 = sample_h(ix - 1, iy - 1);
            const float h2 = sample_h(ix - 2, iy - 2);
            const float h3 = sample_h(ix - 3, iy - 3);
            const float h4 = sample_h(ix - 4, iy - 4);

            // Broad silky 315-deg NW slope (smooth pillowy dome gradients, zero harsh creases)
            const float s_nw = std::clamp(0.95f * (h_se - h1) + 0.75f * (h_se2 - h2), -1.0f, 1.0f);

            // Soft Beer-Lambert self-shadowing along ascending 38-deg NW sun ray
            constexpr float kRaySlope = 0.026f;
            const float d_occ = 1.4f * std::max(0.0f, h1 - (h + 1.0f * kRaySlope)) +
                                1.1f * std::max(0.0f, h2 - (h + 2.0f * kRaySlope)) +
                                0.8f * std::max(0.0f, h3 - (h + 3.0f * kRaySlope)) +
                                0.5f * std::max(0.0f, h4 - (h + 4.0f * kRaySlope));
            const float t_sun = std::exp(-1.15f * d_occ);

            // Delicate crevice AO (0.92..1.00) eliminates dark pinhole dimples & stony brain creases
            const float a_crev = 0.92f + 0.08f * crev;
            const float p_powder = 1.0f - 0.08f * std::exp(-4.5f * h);

            // Luminous multiple-scattering inside thick crowns + velvety cool sky-slate SE undersides
            const float n_dot_l = std::clamp(0.54f + 0.38f * s_nw, 0.16f, 1.0f);
            const float direct = n_dot_l * t_sun * p_powder * a_crev;
            const float multi_scatter = 0.30f * h * (0.38f + 0.62f * t_sun);
            const float lee_cool = 0.14f * (1.0f - t_sun) + 0.13f * std::max(0.0f, -s_nw);
            const float light = std::clamp(direct + multi_scatter - lee_cool, 0.12f, 1.0f);

            // Broad 9-tap whisper-soft 135-deg SE floating cast shadow shifted (-4, -4) on 80x80 torus
            // Only thick billowing crowns (h > 0.42) cast delicate ground shadow into misty valleys.
            const float h_sh = 0.24f * sample_h(ix - 4, iy - 4) +
                               0.11f * (sample_h(ix - 6, iy - 4) + sample_h(ix - 2, iy - 4) +
                                        sample_h(ix - 4, iy - 6) + sample_h(ix - 4, iy - 2)) +
                               0.08f * (sample_h(ix - 6, iy - 6) + sample_h(ix - 2, iy - 6) +
                                        sample_h(ix - 6, iy - 2) + sample_h(ix - 2, iy - 2));
            const float alpha_s = pal.peak_shadow_alpha * smoothstep_f(0.40f, 0.88f, h_sh);

            node.light_or_ao = to_u8(light * 255.0f);
            node.shadow_a = to_u8(alpha_s * 255.0f);
        }
    }

    // Stage C: Full-resolution bilinear upsampling + feathery wind-brushed vapor strands +
    // associative Porter-Duff (Cloud OVER Whisper-Shadow) -> smooth straight RGBA.
    const float inv_size = 1.0f / static_cast<float>(size_px);
    constexpr float kLatScale = static_cast<float>(kLatticeDim);
    constexpr float kInv65535 = 1.0f / 65535.0f;
    constexpr float kInv255 = 1.0f / 255.0f;
    constexpr float kEps = 1e-3f;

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
            float light = (w00 * static_cast<float>(n00.light_or_ao) +
                           w10 * static_cast<float>(n10.light_or_ao) +
                           w01 * static_cast<float>(n01.light_or_ao) +
                           w11 * static_cast<float>(n11.light_or_ao)) * kInv255;
            const float alpha_s = (w00 * static_cast<float>(n00.shadow_a) +
                                   w10 * static_cast<float>(n10.shadow_a) +
                                   w01 * static_cast<float>(n01.shadow_a) +
                                   w11 * static_cast<float>(n11.shadow_a)) * kInv255;

            // Fine multi-scale wispy vapor strands gently feather cloud transitions & billow tops
            const float wisp = sample_wisp32_bilinear(wisp32, u * 6.0f + v * 2.0f, v * 6.0f - u * 2.0f);
            const float margin_band = smoothstep_f(0.02f, 0.25f, h_base) *
                                      (1.0f - smoothstep_f(0.45f, 0.88f, h_base));
            const float h_final = std::clamp(h_base + margin_band * (wisp - 0.50f) * 0.22f, 0.0f, 1.0f);
            light = std::clamp(light + (wisp - 0.50f) * 0.07f, 0.08f, 1.0f);

            // Continuous airy canopy: dreamy misty troughs (0.15..0.32) -> luminous billowing crowns (0.65..0.92)
            const float canopy_t = smoothstep_f(0.04f, 0.86f, h_final);
            const float alpha_c = pal.min_trough_alpha + (pal.peak_macro_alpha - pal.min_trough_alpha) * canopy_t;
            const RgbStop cc = eval_volumetric_color(pal, light);

            // Associative Porter-Duff: Cloud OVER Whisper Ground Cast Shadow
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
    uint8_t* out_rgba
) noexcept {
    const VolumetricPalette pal = volumetric_palette_for(theme_idx);

    std::array<LatticeNode, kLatticeArea> lattice{};
    std::array<uint16_t, kWispArea> wisp32{};
    const uint32_t s_base = seed ^ UINT32_C(0x37a5c1d9);
    build_wisp32_lut(wisp32, s_base ^ UINT32_C(0x9e3779b9));

    const uint32_t s_wu = s_base ^ UINT32_C(0x4cf5ad43);
    const uint32_t s_wv = s_base ^ UINT32_C(0x94d049bb);
    const uint32_t s_a1 = s_base ^ UINT32_C(0x1b873593);
    const uint32_t s_a2 = s_base ^ UINT32_C(0x27d4eb2f);
    const uint32_t s_a3 = s_base ^ UINT32_C(0x517cc1b7);
    const uint32_t s_sw4 = s_base ^ UINT32_C(0xbf58476d);
    const uint32_t s_sw7 = s_base ^ UINT32_C(0x8a5cd789);

    constexpr float kPhaseU = 0.371f;
    constexpr float kPhaseV = 0.618f;
    constexpr float kInvLat = 1.0f / static_cast<float>(kLatticeDim);

    // Stage A: Sweeping high-altitude wind-brushed cirrus/cumulus wisps (~26.6-deg diagonal wind stretch
    // via strictly integer-periodic torus coordinates (wu + wv, wu - 2*wv) + soft cumulus fluff;
    // coverage ~50-55%, strictly zero ground cast shadow).
    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const float v = static_cast<float>(gy) * kInvLat + kPhaseV;
        const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const float u = static_cast<float>(gx) * kInvLat + kPhaseU;

            const float wu = u + 0.068f * periodic_grad_noise<true>(u + 0.21f, v + 0.39f, 2u, s_wu);
            const float wv = v + 0.068f * periodic_grad_noise<true>(u + 0.67f, v + 0.13f, 2u, s_wv);

            // Strictly 1-periodic gentle diagonal wind-brushed coordinates (soft sweeping wisps, zero striping)
            const float s_along = wu + wv;
            const float s_across = wu - wv;

            const float w1 = silky_octave(periodic_grad_noise_aniso(s_along, s_across, 2u, 3u, s_a1));
            const float w2 = silky_octave(periodic_grad_noise_aniso(s_along + 0.31f, s_across + 0.57f, 3u, 5u, s_a2));
            const float w3 = silky_octave(periodic_grad_noise_aniso(s_along + 0.63f, s_across + 0.19f, 5u, 8u, s_a3));
            const float wisps = 0.48f * w1 + 0.36f * w2 + 0.16f * w3;

            const SwellSample sw4 = periodic_cumulus_swell(wu + 0.19f, wv + 0.43f, 3u, 0.94f, s_sw4);
            const SwellSample sw7 = periodic_cumulus_swell(wu + 0.53f, wv + 0.11f, 6u, 0.90f, s_sw7);
            const float fluff = 0.62f * sw4.swell + 0.38f * sw7.swell;

            const float combined = 0.62f * wisps + 0.38f * fluff;
            const float h = smoothstep_f(0.49f, 0.84f, combined);

            LatticeNode& node = lattice[row_off + gx];
            node.h16 = to_u16(h * 65535.0f);
            node.light_or_ao = to_u8((0.60f * sw4.crevice + 0.40f * sw7.crevice) * 255.0f);
            node.shadow_a = 0u; // Strictly zero ground cast shadow on micro layer.
        }
    }

    // Stage B: Luminous high-altitude 315-deg NW highlight shading (no ground shadow).
    auto sample_h = [&](int gx, int gy) noexcept -> float {
        const uint32_t ux = wrap_lattice_coord(gx);
        const uint32_t uy = wrap_lattice_coord(gy);
        return static_cast<float>(lattice[static_cast<size_t>(uy) * kLatticeDim + ux].h16) * (1.0f / 65535.0f);
    };

    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const int iy = static_cast<int>(gy);
        const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const int ix = static_cast<int>(gx);
            LatticeNode& node = lattice[row_off + gx];
            const float h = static_cast<float>(node.h16) * (1.0f / 65535.0f);
            const float crev = static_cast<float>(node.light_or_ao) * (1.0f / 255.0f);
            const float h_se = sample_h(ix + 1, iy + 1);
            const float h1 = sample_h(ix - 1, iy - 1);
            const float s_nw = std::clamp(1.25f * (h_se - h1) + 0.55f * (h - h1), -1.0f, 1.0f);
            // High-altitude wispy crests catch warm/lunar upper-air light cleanly
            const float light = std::clamp(
                (0.72f + 0.24f * s_nw) * (0.93f + 0.07f * crev) + 0.22f * h,
                0.35f,
                1.0f
            );
            node.light_or_ao = to_u8(light * 255.0f);
        }
    }

    // Stage C: Full-resolution bilinear upsampling + wind-brushed vapor strands.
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
            float light = (w00 * static_cast<float>(n00.light_or_ao) +
                           w10 * static_cast<float>(n10.light_or_ao) +
                           w01 * static_cast<float>(n01.light_or_ao) +
                           w11 * static_cast<float>(n11.light_or_ao)) * kInv255;

            float h_final = h_base;
            if (h_base > 0.005f) {
                const float wisp = sample_wisp32_bilinear(wisp32, u * 4.0f + v * 2.0f, v * 5.0f - u * 3.0f);
                const float edge_band = smoothstep_f(0.005f, 0.22f, h_base) *
                                        (1.0f - smoothstep_f(0.45f, 0.85f, h_base));
                h_final = std::clamp(h_base + edge_band * (wisp - 0.50f) * 0.28f, 0.0f, 1.0f);
                light = std::clamp(light + (wisp - 0.50f) * 0.06f, 0.35f, 1.0f);
            }

            const float alpha_c = pal.peak_micro_alpha * smoothstep_f(0.02f, 0.78f, h_final);
            const RgbStop cc = eval_volumetric_color(pal, light);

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

TV_FOG_API tv_fog_status_t tv_fog_build_cloud_tile_rgba(
    uint32_t size_pot,
    uint32_t seed,
    tv_fog_cloud_preset_t preset,
    uint8_t* out_rgba,
    size_t out_rgba_len
) {
    if (out_rgba == nullptr) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    if (!is_valid_cloud_tile_size(size_pot)) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    static_assert(sizeof(tv_fog_cloud_preset_t) == sizeof(uint32_t),
                  "tv_fog_cloud_preset_t ABI width must match uint32_t");
    uint32_t preset_u32 = 0u;
    std::memcpy(&preset_u32, &preset, sizeof(preset_u32));
    if (preset_u32 > static_cast<uint32_t>(TV_FOG_CLOUD_PRESET_STIPPLE_SUNLIGHT)) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    const size_t required_bytes =
        static_cast<size_t>(size_pot) * static_cast<size_t>(size_pot) * 4u;
    if (out_rgba_len < required_bytes) {
        return TV_FOG_ERR_INVALID_ARG;
    }

    const uint32_t kind = preset_u32 / 4u;      // 0 = MACRO, 1 = MICRO, 2 = STIPPLE
    const uint32_t theme_idx = preset_u32 % 4u; // 0 = ALABASTER, 1 = ALPINE, 2 = OBSIDIAN, 3 = SUNLIGHT

    if (theme_idx == 3u) {
        std::memset(out_rgba, 0, required_bytes);
        return TV_FOG_OK;
    }

    if (kind == 0u) {
        generate_cloud_macro(size_pot, seed, theme_idx, out_rgba);
    } else if (kind == 1u) {
        generate_cloud_micro(size_pot, seed, theme_idx, out_rgba);
    } else {
        generate_botanical_stipple(size_pot, seed, theme_idx, out_rgba);
    }
    return TV_FOG_OK;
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
