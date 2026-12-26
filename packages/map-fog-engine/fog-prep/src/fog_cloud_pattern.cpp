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
    uint8_t light_or_ao;  // Stage A: lobe AO [0..255]; Stage B: 315-deg NW illumination [0..255]
    uint8_t shadow_a;     // Stage B: 135-deg SE blurred cast shadow alpha [0..255]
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

struct CumulusCellSample {
    float metaball; // Smooth C^2 overlapping cumulus dome sum
    float peak;     // Smooth-max dome peak (sculpts cauliflower lobes without flat-top clipping)
    float crevice;  // Soft inter-lobe fold occlusion
};

// Strictly periodic C^2 cumulus metaball + soft Worley cauliflower lobe field on torus T^2.
inline CumulusCellSample periodic_cumulus_puffs(
    float u,
    float v,
    uint32_t period,
    float base_radius,
    float min_keep_prob,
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
    float max_lobe = 0.0f;
    float second_lobe = 0.0f;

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
            const uint32_t hw = hash_lattice(ux, uy, seed ^ UINT32_C(0x517cc1b7));
            const float prob = hash_unit_f(hw);
            if (prob < min_keep_prob) {
                continue;
            }

            const uint32_t hx = hash_lattice(ux, uy, seed);
            const uint32_t hy = hash_lattice(ux, uy, seed ^ UINT32_C(0x9e3779b9));
            const uint32_t hr = hash_lattice(ux, uy, seed ^ UINT32_C(0x85ebca6b));

            const float jx = 0.12f + 0.76f * hash_unit_f(hx);
            const float jy = 0.12f + 0.76f * hash_unit_f(hy);
            const float r_scale = 0.78f + 0.42f * hash_unit_f(hr);
            const float rad = base_radius * r_scale;
            const float amp = 0.65f + 0.35f * ((prob - min_keep_prob) / std::max(0.05f, 1.0f - min_keep_prob));

            const float px = static_cast<float>(dx) + jx - fx;
            const float py = static_cast<float>(dy) + jy - fy;
            const float d2 = (px * px + py * py) / (rad * rad);
            if (d2 < 1.0f) {
                const float one_minus = 1.0f - d2;
                const float k = amp * one_minus * one_minus;
                sum_meta += k;
                const float lobe = amp * one_minus;
                if (lobe > max_lobe) {
                    second_lobe = max_lobe;
                    max_lobe = lobe;
                } else if (lobe > second_lobe) {
                    second_lobe = lobe;
                }
            }
        }
    }

    const float meta_norm = 1.0f - std::exp(-1.45f * sum_meta);
    const float crevice = smoothstep_f(0.0f, 0.34f, max_lobe - second_lobe);
    return CumulusCellSample{meta_norm, std::clamp(max_lobe, 0.0f, 1.0f), crevice};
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
    float peak_macro_alpha;
    float peak_micro_alpha;
    float peak_shadow_alpha;
};

inline VolumetricPalette volumetric_palette_for(uint32_t theme_idx) noexcept {
    switch (theme_idx) {
        case 0u: // ALABASTER: warm sunlit porcelain crest + cool sky-slate underside + slate ground shadow
            return VolumetricPalette{
                {255.0f, 254.0f, 251.0f},
                {238.0f, 244.0f, 251.0f},
                {175.0f, 194.0f, 218.0f},
                {77.0f, 98.0f, 125.0f},
                0.94f,
                0.36f,
                0.22f,
            };
        case 1u: // ALPINE: warm alpine cream crest + cool pine-slate underside + pine ground shadow
            return VolumetricPalette{
                {255.0f, 253.0f, 247.0f},
                {237.0f, 243.0f, 236.0f},
                {163.0f, 184.0f, 174.0f},
                {63.0f, 87.0f, 74.0f},
                0.93f,
                0.34f,
                0.22f,
            };
        case 2u: // OBSIDIAN: luminous lunar silver-blue crest + deep nocturnal indigo body + velvet underside
        default:
            return VolumetricPalette{
                {116.0f, 146.0f, 196.0f},
                {44.0f, 64.0f, 102.0f},
                {14.0f, 23.0f, 43.0f},
                {2.0f, 4.0f, 10.0f},
                0.88f,
                0.28f,
                0.42f,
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
    // 3-zone cumulus shading: SE undersides & deep folds (< 0.48) show cool underbelly,
    // billowing middle body (0.48..0.74) reads airy midtone, sunlit NW crowns (> 0.74) glow crisp crest.
    constexpr float kMidPivot = 0.48f;
    if (light < kMidPivot) {
        const float t = smoothstep_f(0.10f, kMidPivot, light);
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

    const uint32_t s_wu3 = seed ^ UINT32_C(0x9e3779b9);
    const uint32_t s_wv3 = seed ^ UINT32_C(0x85ebca6b);
    const uint32_t s_wu6 = seed ^ UINT32_C(0xc2b2ae35);
    const uint32_t s_wv6 = seed ^ UINT32_C(0x27d4eb2f);
    const uint32_t s_p3 = seed ^ UINT32_C(0x4cf5ad43);
    const uint32_t s_p5 = seed ^ UINT32_C(0x94d049bb);
    const uint32_t s_p9 = seed ^ UINT32_C(0xbf58476d);
    const uint32_t s_f7 = seed ^ UINT32_C(0x1b873593);
    const uint32_t s_f13 = seed ^ UINT32_C(0xa53c7e41);

    // Stage A: 80x80 periodic torus volumetric cumulus height field (non-clipping 3D cauliflower domes).
    // Cohesive multi-lobed cumulus clusters (P=3 main banks + P=5 billowing towers + P=9 cauliflower tufts)
    // with margin-only fBM ruffling so cloud interiors stay solid & puffy with zero donut pinholes,
    // separated by ~38-42% wide airy open sky clearings.
    constexpr float kInvLat = 1.0f / static_cast<float>(kLatticeDim);
    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const float v = static_cast<float>(gy) * kInvLat;
        const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const float u = static_cast<float>(gx) * kInvLat;

            const float wu = u + 0.056f * periodic_grad_noise<true>(u, v, 3u, s_wu3) +
                             0.024f * periodic_grad_noise<false>(u, v, 6u, s_wu6);
            const float wv = v + 0.056f * periodic_grad_noise<true>(u, v, 3u, s_wv3) +
                             0.024f * periodic_grad_noise<false>(u, v, 6u, s_wv6);

            // Cohesive convex P=3 cumulus banks (min_keep_prob=0.34 carves ~40% wide open sky clearings)
            const CumulusCellSample c3 = periodic_cumulus_puffs(wu, wv, 3u, 0.90f, 0.34f, s_p3);
            // P=5 & P=9 cauliflower billows have 0% dropped cells so they sculpt continuous domes without craters
            const CumulusCellSample c5 = periodic_cumulus_puffs(wu + 0.17f, wv + 0.31f, 5u, 0.86f, 0.0f, s_p5);
            const CumulusCellSample c9 = periodic_cumulus_puffs(wu + 0.41f, wv + 0.13f, 9u, 0.84f, 0.0f, s_p9);

            const float f7 = 0.5f + 0.5f * std::clamp(periodic_grad_noise<true>(wu, wv, 7u, s_f7) * 1.45f, -1.0f, 1.0f);
            const float f13 = 0.5f + 0.5f * std::clamp(periodic_grad_noise<false>(wu, wv, 13u, s_f13) * 1.45f, -1.0f, 1.0f);

            const float c3_anchor = smoothstep_f(0.06f, 0.42f, c3.metaball);
            const float core = 0.66f * c3.metaball + 0.25f * (c5.metaball * c3_anchor) + 0.09f * (c9.metaball * c3_anchor);
            // Margin-only fBM ruffling: ruffles outer silhouette without punching holes in solid cloud cores
            const float margin_w = 1.0f - smoothstep_f(0.36f, 0.68f, core);
            const float footprint = core + margin_w * (0.14f * (f7 - 0.5f) + 0.08f * (f13 - 0.5f));
            const float mask = smoothstep_f(0.24f, 0.66f, footprint);

            // Multi-dome cauliflower elevation (peaks ~0.95, internal valleys 0.32..0.60)
            // so individual billows show rich NW sunlit crowns + soft SE shaded pockets!
            const float relief = 0.34f * c3.peak + 0.36f * c5.peak + 0.22f * c9.peak + 0.08f * f7;
            const float h = std::clamp(mask * (0.22f + 0.90f * relief), 0.0f, 1.0f);
            const float crevice = 0.35f * c3.crevice + 0.38f * c5.crevice + 0.27f * c9.crevice;

            LatticeNode& node = lattice[row_off + gx];
            node.h16 = to_u16(h * 65535.0f);
            node.light_or_ao = to_u8(crevice * 255.0f);
            node.shadow_a = 0u;
        }
    }

    // Stage B: Physically grounded 315-deg NW (38-deg elevation) Beer-Lambert self-shadowing
    // & 135-deg SE 5-tap ground cast shadow on the 80x80 periodic torus.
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
            const float h2 = sample_h(ix - 2, iy - 2);
            const float h3 = sample_h(ix - 3, iy - 3);
            const float h4 = sample_h(ix - 4, iy - 4);

            // Directional NW slope facing 315-deg sun: positive on sunlit NW billow face, negative on SE lee face.
            const float s_nw = std::clamp(2.5f * (h_se - h1) + 0.9f * (h - h1), -1.0f, 1.0f);

            // Ascending 38-deg sun raymarch toward 315-deg NW: upstream cauliflower towers cast soft
            // volumetric self-shadows into SE valleys & folds while sunlit summits stay crisp & luminous.
            constexpr float kRaySlope = 0.036f;
            const float d_occ = 2.0f * std::max(0.0f, h1 - (h + 1.0f * kRaySlope)) +
                                1.5f * std::max(0.0f, h2 - (h + 2.0f * kRaySlope)) +
                                1.1f * std::max(0.0f, h3 - (h + 3.0f * kRaySlope)) +
                                0.7f * std::max(0.0f, h4 - (h + 4.0f * kRaySlope));
            const float t_sun = std::exp(-3.6f * d_occ);

            const float p_powder = 1.0f - 0.16f * std::exp(-5.0f * h);
            const float a_crev = 0.78f + 0.22f * crev;

            const float n_dot_l = std::clamp(0.56f + 0.44f * s_nw, 0.08f, 1.0f);
            const float direct = n_dot_l * t_sun * p_powder * a_crev;
            const float sky_bounce = 0.24f * h * (0.28f + 0.72f * t_sun);
            const float light = std::clamp(direct + sky_bounce - 0.28f * (1.0f - t_sun), 0.0f, 1.0f);

            // Soft 5-tap blurred 135-deg SE ground cast shadow shifted (-4, -4) on 80x80 torus
            // (5.0% UV = ~11.7 pt floating height above 3D buildings on @3x).
            const float h_sh = 0.32f * sample_h(ix - 4, iy - 4) +
                               0.17f * (sample_h(ix - 6, iy - 4) +
                                        sample_h(ix - 4, iy - 6) +
                                        sample_h(ix - 2, iy - 4) +
                                        sample_h(ix - 4, iy - 2));
            const float alpha_s = pal.peak_shadow_alpha * smoothstep_f(0.05f, 0.56f, h_sh);

            node.light_or_ao = to_u8(light * 255.0f);
            node.shadow_a = to_u8(alpha_s * 255.0f);
        }
    }

    // Stage C: Full-resolution bilinear upsampling + 32x32 feathery vapor edge wisps +
    // associative Porter-Duff (Cloud OVER Shadow) in premultiplied space -> straight RGBA.
    const float inv_size = 1.0f / static_cast<float>(size_px);
    constexpr float kLatScale = static_cast<float>(kLatticeDim);
    constexpr float kInv65535 = 1.0f / 65535.0f;
    constexpr float kInv255 = 1.0f / 255.0f;
    constexpr float kEps = 6e-3f;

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
        const float wisp_v = v * 7.0f;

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

            float h_final = h_base;
            if (h_base > 0.004f) {
                const float wisp = sample_wisp32_bilinear(wisp32, u * 7.0f, wisp_v);
                if (h_base < 0.56f) {
                    const float edge_band = smoothstep_f(0.004f, 0.14f, h_base) *
                                            (1.0f - smoothstep_f(0.28f, 0.56f, h_base));
                    h_final = std::clamp(h_base + edge_band * (wisp - 0.50f) * 0.34f, 0.0f, 1.0f);
                }
                light = std::clamp(light + (wisp - 0.50f) * 0.13f, 0.0f, 1.0f);
            }

            // Airy feathered skirts rising smoothly into plush sunlit crowns
            const float alpha_c = pal.peak_macro_alpha * smoothstep_f(0.015f, 0.68f, h_final);
            const RgbStop cc = eval_volumetric_color(pal, light);

            const float eff_s = (1.0f - alpha_c) * alpha_s;
            const float alpha_out = alpha_c + eff_s;
            const float premul_r = alpha_c * cc.r + eff_s * pal.cast_shadow.r;
            const float premul_g = alpha_c * cc.g + eff_s * pal.cast_shadow.g;
            const float premul_b = alpha_c * cc.b + eff_s * pal.cast_shadow.b;

            // Smooth neutral carrier glides continuously from cast_shadow (at h_final == 0, SE shadow edge)
            // to cloud color cc (before alpha_c turns on at h_final > 0.015, NW cloud edge) so straight RGB
            // has zero discontinuous jumps across alpha 0 <-> 1 while GPU premultiplication zeroes a_u8 == 0.
            const float carrier_t = smoothstep_f(0.002f, 0.014f, h_final);
            const float neut_r = pal.cast_shadow.r + (cc.r - pal.cast_shadow.r) * carrier_t;
            const float neut_g = pal.cast_shadow.g + (cc.g - pal.cast_shadow.g) * carrier_t;
            const float neut_b = pal.cast_shadow.b + (cc.b - pal.cast_shadow.b) * carrier_t;
            const float inv_a = 1.0f / (alpha_out + kEps);
            uint8_t* px = row + static_cast<size_t>(x) * 4u;
            px[0] = to_u8((premul_r + kEps * neut_r) * inv_a);
            px[1] = to_u8((premul_g + kEps * neut_g) * inv_a);
            px[2] = to_u8((premul_b + kEps * neut_b) * inv_a);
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
    const uint32_t s_p3 = s_base ^ UINT32_C(0x1b873593);
    const uint32_t s_p6 = s_base ^ UINT32_C(0x27d4eb2f);
    const uint32_t s_f10 = s_base ^ UINT32_C(0x517cc1b7);

    constexpr float kPhaseU = 0.371f;
    constexpr float kPhaseV = 0.618f;
    constexpr float kInvLat = 1.0f / static_cast<float>(kLatticeDim);

    // Stage A: Sparse drifting high-altitude fair-weather cumulus wisps & fine cirrus puffs
    // (strictly zero ground shadow so shadows never double-stack).
    for (uint32_t gy = 0u; gy < kLatticeDim; ++gy) {
        const float v = static_cast<float>(gy) * kInvLat + kPhaseV;
        const size_t row_off = static_cast<size_t>(gy) * kLatticeDim;
        for (uint32_t gx = 0u; gx < kLatticeDim; ++gx) {
            const float u = static_cast<float>(gx) * kInvLat + kPhaseU;

            const float wu = u + 0.060f * periodic_grad_noise<true>(u, v, 3u, s_wu);
            const float wv = v + 0.060f * periodic_grad_noise<true>(u, v, 3u, s_wv);

            const CumulusCellSample c3 = periodic_cumulus_puffs(wu, wv, 3u, 0.84f, 0.54f, s_p3);
            const CumulusCellSample c6 = periodic_cumulus_puffs(wu + 0.23f, wv + 0.47f, 6u, 0.80f, 0.38f, s_p6);
            const float wisp10 = 0.5f + 0.5f * std::clamp(
                periodic_grad_noise<true>(wu, wv, 10u, s_f10) * 1.45f,
                -1.0f,
                1.0f
            );

            const float core = 0.60f * c3.metaball + 0.30f * c6.metaball + 0.10f * wisp10;
            const float mask = smoothstep_f(0.24f, 0.72f, core);
            const float h = std::clamp(mask * (0.28f + 0.74f * (0.55f * c3.peak + 0.45f * c6.peak)), 0.0f, 1.0f);

            LatticeNode& node = lattice[row_off + gx];
            node.h16 = to_u16(h * 65535.0f);
            node.light_or_ao = to_u8((0.55f * c3.crevice + 0.45f * c6.crevice) * 255.0f);
            node.shadow_a = 0u;
        }
    }

    // Stage B: Bright airy high-altitude 315-deg NW illumination (strictly zero ground shadow).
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
            const float h2 = sample_h(ix - 2, iy - 2);
            const float s_nw = std::clamp(1.6f * (h_se - h1) + 0.6f * (h - h1), -1.0f, 1.0f);
            constexpr float kRaySlope = 0.055f;
            const float d_occ = 1.4f * std::max(0.0f, h1 - (h + kRaySlope)) +
                                0.9f * std::max(0.0f, h2 - (h + 2.0f * kRaySlope));
            const float t_sun = std::exp(-2.5f * d_occ);
            const float light = std::clamp(
                (0.68f + 0.30f * s_nw) * t_sun * (0.88f + 0.12f * crev) + 0.22f * h * t_sun,
                0.0f,
                1.0f
            );
            node.light_or_ao = to_u8(light * 255.0f);
        }
    }

    // Stage C: Full-resolution bilinear upsampling + feathery vapor strands.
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
        const float wisp_v = v * 6.0f;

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
            if (h_base > 0.004f) {
                const float wisp = sample_wisp32_bilinear(wisp32, u * 6.0f, wisp_v);
                if (h_base < 0.52f) {
                    const float edge_band = smoothstep_f(0.004f, 0.14f, h_base) *
                                            (1.0f - smoothstep_f(0.24f, 0.52f, h_base));
                    h_final = std::clamp(h_base + edge_band * (wisp - 0.50f) * 0.32f, 0.0f, 1.0f);
                }
                light = std::clamp(light + (wisp - 0.50f) * 0.08f, 0.0f, 1.0f);
            }

            const float alpha_c = pal.peak_micro_alpha * smoothstep_f(0.02f, 0.68f, h_final);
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
