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
// + 80-byte separable blur line buffer strictly under the 32 KB iOS secondary-thread stack frame
// budget with zero heap allocations.
struct alignas(4) LatticeNode {
    uint16_t h16;         // [0..65535] cloud silhouette & feathery dome height H
    uint8_t light_or_ao;  // Stage B1: low-pass 315-deg NW dome illumination [0..255]
    uint8_t shadow_a;     // Stage B0: low-pass H_lit; Stage B2: blurred 135-deg SE cast shadow [0..255]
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

// Pure C^2 silky octave in [0, 1].
inline float silky_octave(float g) noexcept {
    const float t = 0.5f + 0.5f * std::clamp(g * 1.48f, -1.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

// Strictly periodic C^2 plump cumulus dome cluster field on torus T^2.
// Every cell emits a rounded convex metaball puff with jittered position, radius, and amplitude;
// radius <= 1.12 cells guarantees 100% exact 3x3 torus neighborhood with zero truncation seams.
inline float periodic_cumulus_puffs(
    float u,
    float v,
    uint32_t period,
    float min_rad_cells,
    float max_rad_cells,
    float min_amp,
    float exp_gain,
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
    const float rad_span = max_rad_cells - min_rad_cells;
    const float amp_span = 1.0f - min_amp;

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
            const float amp = min_amp + amp_span * hash_unit_f(ha);
            const float rad = min_rad_cells + rad_span * hash_unit_f(hr);

            const float px = static_cast<float>(dx) + jx - fx;
            const float py = static_cast<float>(dy) + jy - fy;
            const float d2 = (px * px + py * py) / (rad * rad);
            if (d2 < 1.0f) {
                const float one_minus = 1.0f - d2;
                sum_meta += amp * one_minus * one_minus;
            }
        }
    }

    return 1.0f - std::exp(-exp_gain * sum_meta);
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
        case 0u: // ALABASTER: luminous porcelain-white crests + airy sky-blue underside + whisper shadow
            return VolumetricPalette{
                {255.0f, 254.0f, 252.0f}, // #FFFEFC
                {241.0f, 246.0f, 252.0f}, // #F1F6FC
                {196.0f, 212.0f, 230.0f}, // #C4D4E6
                {96.0f, 118.0f, 146.0f},  // #607692 soft aerial sky shadow
                0.14f,
                0.92f,
                0.34f,
                0.10f,
            };
        case 1u: // ALPINE: warm sunlit cream crests + soft alpine pine-mist underside + whisper shadow
            return VolumetricPalette{
                {255.0f, 253.0f, 248.0f}, // #FFFDF8
                {239.0f, 244.0f, 238.0f}, // #EFF4EE
                {184.0f, 201.0f, 192.0f}, // #B8C9C0
                {82.0f, 106.0f, 94.0f},   // #526A5E soft alpine mist shadow
                0.14f,
                0.91f,
                0.33f,
                0.10f,
            };
        case 2u: // OBSIDIAN: calm lunar slate-indigo crests + deep night body dissolving into #050914 veil
        default:
            return VolumetricPalette{
                {62.0f, 84.0f, 125.0f},   // #3E547D calm lunar slate-indigo
                {26.0f, 38.0f, 64.0f},    // #1A2640 nocturnal indigo
                {11.0f, 18.0f, 34.0f},    // #0B1222 dissolves into veil
                {4.0f, 8.0f, 18.0f},      // #040812 whisper night shadow
                0.12f,
                0.68f,                    // x 0.93 token = ~0.64-0.66 effective peak with soft shadow
                0.23f,                    // x 0.68 token = 0.156 effective peak
                0.18f,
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
    // Smooth 3-zone cumulus ramp mapped to the crease-free [0.32..1.00] illumination range:
    // gentle sky-tinted undersides (0.32..0.60), pillowy midtones (0.60..0.78), sunlit crests (> 0.78).
    constexpr float kMidPivot = 0.62f;
    if (light < kMidPivot) {
        const float t = smoothstep_f(0.32f, kMidPivot, light);
        return RgbStop{
            pal.underbelly.r + (pal.midtone.r - pal.underbelly.r) * t,
            pal.underbelly.g + (pal.midtone.g - pal.underbelly.g) * t,
            pal.underbelly.b + (pal.midtone.b - pal.underbelly.b) * t,
        };
    }
    const float t = smoothstep_f(kMidPivot, 0.92f, light);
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

// In-place periodic separable 3x3 Gaussian blur ([1, 2, 1]/4 H then V) on lattice[].shadow_a.
// Uses only an 80-byte line buffer so total stack frame remains strictly < 32 KB.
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

// In-place periodic separable 5-tap Gaussian blur ([1, 4, 6, 4, 1]/16 H then V) on lattice[].shadow_a.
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

    const uint32_t s_wu3 = seed ^ UINT32_C(0x9e3779b9);
    const uint32_t s_wv3 = seed ^ UINT32_C(0x85ebca6b);
    const uint32_t s_wu6 = seed ^ UINT32_C(0xc2b2ae35);
    const uint32_t s_wv6 = seed ^ UINT32_C(0x27d4eb2f);
    const uint32_t s_p3 = seed ^ UINT32_C(0x4cf5ad43);
    const uint32_t s_p4 = seed ^ UINT32_C(0x94d049bb);
    const uint32_t s_p6 = seed ^ UINT32_C(0xbf58476d);
    const uint32_t s_f3 = seed ^ UINT32_C(0x1b873593);
    const uint32_t s_f5 = seed ^ UINT32_C(0x632be59b);
    const uint32_t s_f9 = seed ^ UINT32_C(0x8a5cd789);

    // Stage A: 80x80 periodic torus plump rounded cumulus dome clusters (P=3,4,6; zero P=1/P=2
    // landmarks so a 2x2 grid has zero repeating silhouettes, dark slits, or angular horns).
    // Restrained organic edge warp (~0.048 UV) preserves convex pillowy cumulus puffs.
    constexpr float kInvLat = 1.0f / static_cast<float>(kLatticeDim);
    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const float v = static_cast<float>(gy) * kInvLat;
        const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const float u = static_cast<float>(gx) * kInvLat;

            // Restrained organic edge warp (~0.048 UV total) softens circles without shearing horns/slits
            const float wu = u + 0.032f * periodic_grad_noise<true>(u + 0.17f, v + 0.43f, 3u, s_wu3) +
                             0.016f * periodic_grad_noise<false>(u + 0.53f, v + 0.11f, 6u, s_wu6);
            const float wv = v + 0.032f * periodic_grad_noise<true>(u + 0.61f, v + 0.29f, 3u, s_wv3) +
                             0.016f * periodic_grad_noise<false>(u + 0.23f, v + 0.71f, 6u, s_wv6);

            // Multi-scale plump rounded cumulus domes with generous overlap (prevents Swiss-cheese
            // triangular holes between tangent circles; all rad <= 1.06 < 1.15 exact 3x3 torus).
            const float domes_lg = periodic_cumulus_puffs(wu + 0.14f, wv + 0.31f, 3u, 0.72f, 1.06f, 0.44f, 1.85f, s_p3);
            const float domes_md = periodic_cumulus_puffs(wu + 0.41f, wv + 0.67f, 4u, 0.68f, 0.98f, 0.42f, 1.75f, s_p4);
            const float domes_sm = periodic_cumulus_puffs(wu + 0.73f, wv + 0.19f, 6u, 0.62f, 0.90f, 0.40f, 1.55f, s_p6);
            const float domes = 0.48f * domes_lg + 0.34f * domes_md + 0.18f * domes_sm;

            // Connected isotropic atmospheric billow cushion (P=3, 5, 8; zero P=2 giant valley landmark)
            const float fb3 = silky_octave(periodic_grad_noise<true>(wu + 0.23f, wv + 0.51f, 3u, s_f3));
            const float fb5 = silky_octave(periodic_grad_noise<false>(wu + 0.57f, wv + 0.33f, 5u, s_f5));
            const float fb8 = silky_octave(periodic_grad_noise<true>(wu + 0.79f, wv + 0.87f, 8u, s_f9));
            const float cushion = 0.50f * fb3 + 0.34f * fb5 + 0.16f * fb8;

            // Blend 48% plump rounded cumulus domes + 52% connected silky billow cushion ->
            // ~64-70% lush pillowy cumulus canopy + ~30-36% dreamy translucent sky-windows,
            // with ZERO enclosed pinhole pockets inside cloud banks.
            const float combined = 0.48f * domes + 0.52f * cushion;
            const float h_lin = smoothstep_f(0.36f, 0.69f, combined);
            const float h = std::clamp(h_lin * (1.16f - 0.16f * h_lin), 0.0f, 1.0f);

            LatticeNode& node = lattice[row_off + gx];
            node.h16 = to_u16(h * 65535.0f);
            node.light_or_ao = 0u;
            node.shadow_a = to_u8(h * 255.0f);
        }
    }

    // Stage B0: 2 passes of periodic 3x3 Gaussian smooth on H -> smooth sculptural dome field H_lit
    // stored in lattice[].shadow_a (preserves plump 3D dome curvature while eliminating all
    // high-frequency tie-dye creases!).
    blur_shadow_channel_3x3(lattice);
    blur_shadow_channel_3x3(lattice);

    // Stage B1: Smooth 315-deg NW pillowy dome illumination strictly from low-pass H_lit,
    // clamped into [0.32, 1.00] so zero dark folds or grey/black creases ever appear inside puffs.
    auto sample_h_lit = [&](int gx, int gy) noexcept -> float {
        const uint32_t ux = wrap_lattice_coord(gx);
        const uint32_t uy = wrap_lattice_coord(gy);
        return static_cast<float>(lattice[static_cast<size_t>(uy) * kLatticeDim + ux].shadow_a) * (1.0f / 255.0f);
    };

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

            // Gentle low-gain derivative (~50% lower than Round 1) across smooth H_lit dome
            const float s_nw = std::clamp(0.50f * (h_se1 - h_nw1) + 0.36f * (h_se2 - h_nw2), -1.0f, 1.0f);

            // Soft Beer-Lambert self-shadowing along ascending 38-deg NW sun ray
            constexpr float kRaySlope = 0.028f;
            const float d_occ = 1.2f * std::max(0.0f, h_nw1 - (h + 1.0f * kRaySlope)) +
                                1.0f * std::max(0.0f, h_nw2 - (h + 2.0f * kRaySlope)) +
                                0.7f * std::max(0.0f, h_nw3 - (h + 3.0f * kRaySlope)) +
                                0.4f * std::max(0.0f, h_nw4 - (h + 4.0f * kRaySlope));
            const float t_sun = std::exp(-0.85f * d_occ);

            // Pillowy dome shading + internal multiple-scattering lift clamped strictly to [0.32, 1.00]
            const float n_dot_l = std::clamp(0.60f + 0.32f * s_nw, 0.32f, 1.0f);
            const float direct = n_dot_l * (0.48f + 0.52f * t_sun);
            const float crown_lift = 0.25f * h * (0.42f + 0.58f * t_sun);
            const float lee_soft = 0.09f * (1.0f - t_sun) + 0.07f * std::max(0.0f, -s_nw);
            const float light = std::clamp(direct + crown_lift - lee_soft, 0.32f, 1.0f);

            lattice[row_off + gx].light_or_ao = to_u8(light * 255.0f);
        }
    }

    // Stage B2: Broad whisper-soft floating cast shadow (~16.5 px Gaussian blur radius on 704x704):
    // 2 wrapped 5-tap separable blur passes on H_lit (already in shadow_a); Stage C samples it
    // with exact (-3, -3) SE offset without any extra lattice copy or stack memory.
    blur_shadow_channel_5x5(lattice);
    blur_shadow_channel_5x5(lattice);
    for (size_t i = 0u; i < kLatticeArea; ++i) {
        const float h_sh = static_cast<float>(lattice[i].shadow_a) * (1.0f / 255.0f);
        const float alpha_s = pal.peak_shadow_alpha * smoothstep_f(0.30f, 0.84f, h_sh);
        lattice[i].shadow_a = to_u8(alpha_s * 255.0f);
    }

    // Stage C: Full-resolution bilinear upsampling + feathery edge-only vapor strands +
    // associative Porter-Duff (Cloud OVER Whisper-Shadow) -> smooth straight RGBA.
    const float inv_size = 1.0f / static_cast<float>(size_px);
    constexpr float kLatScale = static_cast<float>(kLatticeDim);
    constexpr float kInv65535 = 1.0f / 65535.0f;
    constexpr float kInv255 = 1.0f / 255.0f;
    constexpr float kEps = 1e-3f;
    constexpr uint32_t kShadowShift = 3u;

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

        // Shifted (-3, -3) lattice row indices for 135-deg SE floating cast shadow
        const uint32_t sly0 = (ly0 + kLatticeDim - kShadowShift) % kLatticeDim;
        const uint32_t sly1 = (sly0 + 1u == kLatticeDim) ? 0u : (sly0 + 1u);
        const size_t sr0 = static_cast<size_t>(sly0) * kLatticeDim;
        const size_t sr1 = static_cast<size_t>(sly1) * kLatticeDim;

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

            const uint32_t slx0 = (lx0 + kLatticeDim - kShadowShift) % kLatticeDim;
            const uint32_t slx1 = (slx0 + 1u == kLatticeDim) ? 0u : (slx0 + 1u);
            const float alpha_s = (w00 * static_cast<float>(lattice[sr0 + slx0].shadow_a) +
                                   w10 * static_cast<float>(lattice[sr0 + slx1].shadow_a) +
                                   w01 * static_cast<float>(lattice[sr1 + slx0].shadow_a) +
                                   w11 * static_cast<float>(lattice[sr1 + slx1].shadow_a)) * kInv255;

            // High-frequency feathery breakup ONLY on the alpha fringe (keeps dome lighting silky!)
            const float wisp = sample_wisp32_bilinear(wisp32, u * 6.0f + v * 1.0f, v * 6.0f - u * 1.0f);
            const float margin_band = smoothstep_f(0.02f, 0.24f, h_base) *
                                      (1.0f - smoothstep_f(0.42f, 0.80f, h_base));
            const float h_final = std::clamp(h_base + margin_band * (wisp - 0.50f) * 0.20f, 0.0f, 1.0f);

            // Airy translucent sky-windows (0.11..0.34) melting into plump cumulus crowns
            const float canopy_t = smoothstep_f(0.05f, 0.84f, h_final);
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
    const uint32_t s_p4 = s_base ^ UINT32_C(0xbf58476d);
    const uint32_t s_p7 = s_base ^ UINT32_C(0x8a5cd789);
    const uint32_t s_f3 = s_base ^ UINT32_C(0x1b873593);
    const uint32_t s_f6 = s_base ^ UINT32_C(0x27d4eb2f);

    constexpr float kPhaseU = 0.371f;
    constexpr float kPhaseV = 0.618f;
    constexpr float kInvLat = 1.0f / static_cast<float>(kLatticeDim);

    // Stage A: Scattered, delicate, softly feathered high-altitude wispy puffs (100% isotropic:
    // ZERO diagonal striping or S-ribbons, ZERO ground cast shadow).
    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const float v = static_cast<float>(gy) * kInvLat + kPhaseV;
        const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const float u = static_cast<float>(gx) * kInvLat + kPhaseU;

            const float wu = u + 0.036f * periodic_grad_noise<true>(u + 0.21f, v + 0.39f, 3u, s_wu);
            const float wv = v + 0.036f * periodic_grad_noise<true>(u + 0.67f, v + 0.13f, 3u, s_wv);

            const float p4 = periodic_cumulus_puffs(wu + 0.31f, wv + 0.17f, 4u, 0.64f, 0.94f, 0.32f, 1.65f, s_p4);
            const float p7 = periodic_cumulus_puffs(wu + 0.67f, wv + 0.43f, 7u, 0.60f, 0.88f, 0.34f, 1.55f, s_p7);
            const float puffs = 0.56f * p4 + 0.44f * p7;

            const float f3 = silky_octave(periodic_grad_noise<true>(wu + 0.17f, wv + 0.63f, 3u, s_f3));
            const float f6 = silky_octave(periodic_grad_noise<false>(wu + 0.71f, wv + 0.27f, 6u, s_f6));
            const float veil = 0.58f * f3 + 0.42f * f6;

            // Gentle, isotropic scattered wispy puffs (~45-55% soft feathered coverage, zero striping/columns)
            const float combined = 0.46f * puffs + 0.54f * veil;
            const float h = smoothstep_f(0.40f, 0.76f, combined);

            LatticeNode& node = lattice[row_off + gx];
            node.h16 = to_u16(h * 65535.0f);
            node.light_or_ao = 0u;
            node.shadow_a = to_u8(h * 255.0f);
        }
    }

    // Stage B: Smooth low-pass upper-air illumination (2x 3x3 Gaussian smooth -> zero creases, zero shadow).
    blur_shadow_channel_3x3(lattice);
    blur_shadow_channel_3x3(lattice);

    auto sample_h_lit = [&](int gx, int gy) noexcept -> float {
        const uint32_t ux = wrap_lattice_coord(gx);
        const uint32_t uy = wrap_lattice_coord(gy);
        return static_cast<float>(lattice[static_cast<size_t>(uy) * kLatticeDim + ux].shadow_a) * (1.0f / 255.0f);
    };

    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const int iy = static_cast<int>(gy);
        const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const int ix = static_cast<int>(gx);
            const float h = sample_h_lit(ix, iy);
            const float h_se = sample_h_lit(ix + 1, iy + 1);
            const float h_nw = sample_h_lit(ix - 1, iy - 1);
            const float s_nw = std::clamp(0.65f * (h_se - h_nw), -1.0f, 1.0f);
            // Airy, luminous upper-air wispy highlights (strictly >= 0.58, zero dark blotches)
            const float light = std::clamp(0.74f + 0.16f * s_nw + 0.16f * h, 0.58f, 1.0f);
            lattice[row_off + gx].light_or_ao = to_u8(light * 255.0f);
        }
    }

    // Stage C: Full-resolution bilinear upsampling + delicate feathery vapor edges.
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
