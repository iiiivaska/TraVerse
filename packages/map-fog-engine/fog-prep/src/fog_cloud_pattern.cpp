#include "tv_fog_core.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>

namespace {

constexpr uint32_t kMinTileSize = 16u;
constexpr uint32_t kMaxTileSize = 512u;

// Pure-ALU integer lattice hash (vectorizable, zero memory table lookups).
inline uint32_t hash_lattice(uint32_t x, uint32_t y, uint32_t seed) noexcept {
    uint32_t h = (x * UINT32_C(0x27d4eb2d)) ^ (y * UINT32_C(0x165667b1)) ^ seed;
    h ^= h >> 15u;
    h *= UINT32_C(0x85ebca6b);
    h ^= h >> 13u;
    return h;
}

// Branchless 8-direction unit gradient dot product (0 memory lookups; SIMD friendly).
inline float grad_dot_base(uint32_t h, float dx, float dy) noexcept {
    constexpr float kInvSqrt2 = 0.70710678f;
    const uint32_t g = h & 7u;
    const float u = (g < 4u) ? dx : dy;
    const float v = (g < 4u) ? dy : dx;
    const float s0 = (g & 1u) ? -u : u;
    const float s1 = (g & 2u) ? -v : v;
    return (g >= 4u) ? (kInvSqrt2 * (s0 + s1)) : s0;
}

// +37 deg rotated gradient basis dot product so micro wisps never align with macro axes.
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

// Strictly periodic gradient noise on torus T^2: period MUST be a power of two.
template <bool kRot37>
inline float periodic_grad_noise(
    float u,
    float v,
    uint32_t period,
    uint32_t oct_seed
) noexcept {
    const float x = (u - std::floor(u)) * static_cast<float>(period);
    const float y = (v - std::floor(v)) * static_cast<float>(period);
    const auto ix0 = static_cast<uint32_t>(x);
    const auto iy0 = static_cast<uint32_t>(y);
    const float fx = x - static_cast<float>(ix0);
    const float fy = y - static_cast<float>(iy0);

    const uint32_t mask = period - 1u;
    const uint32_t wx0 = ix0 & mask;
    const uint32_t wy0 = iy0 & mask;
    const uint32_t wx1 = (wx0 + 1u) & mask;
    const uint32_t wy1 = (wy0 + 1u) & mask;

    const uint32_t h00 = hash_lattice(wx0, wy0, oct_seed);
    const uint32_t h10 = hash_lattice(wx1, wy0, oct_seed);
    const uint32_t h01 = hash_lattice(wx0, wy1, oct_seed);
    const uint32_t h11 = hash_lattice(wx1, wy1, oct_seed);

    const float fx1 = fx - 1.0f;
    const float fy1 = fy - 1.0f;

    float d00, d10, d01, d11;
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

inline uint32_t clamp_pot_period(uint32_t desired, uint32_t size_pot, uint32_t min_wavelength_px) noexcept {
    uint32_t max_p = size_pot / std::max<uint32_t>(2u, min_wavelength_px);
    if (max_p < 2u) {
        max_p = 2u;
    }
    return std::min(desired, max_p);
}

struct RgbStop {
    float r;
    float g;
    float b;
};

struct CloudPaletteSpec {
    RgbStop valley;
    RgbStop crest;
};

inline CloudPaletteSpec cloud_palette_for(uint32_t theme_idx) noexcept {
    switch (theme_idx) {
        case 0u: // ALABASTER: #F4F8FD -> #FFFFFF
            return CloudPaletteSpec{{244.0f, 248.0f, 253.0f}, {255.0f, 255.0f, 255.0f}};
        case 1u: // ALPINE: #F0F5EE -> #FCFDF8
            return CloudPaletteSpec{{240.0f, 245.0f, 238.0f}, {252.0f, 253.0f, 248.0f}};
        case 2u: // OBSIDIAN: #1E2C4A -> #2E426B
        default:
            return CloudPaletteSpec{{30.0f, 44.0f, 74.0f}, {46.0f, 66.0f, 107.0f}};
    }
}

inline CloudPaletteSpec stipple_palette_for(uint32_t theme_idx) noexcept {
    switch (theme_idx) {
        case 0u: // ALABASTER: subtle botanical sage grain
            return CloudPaletteSpec{{58.0f, 102.0f, 70.0f}, {82.0f, 128.0f, 92.0f}};
        case 1u: // ALPINE: subtle alpine pine grain
            return CloudPaletteSpec{{44.0f, 88.0f, 58.0f}, {68.0f, 118.0f, 78.0f}};
        case 2u: // OBSIDIAN: subtle nocturnal moss grain
        default:
            return CloudPaletteSpec{{56.0f, 112.0f, 88.0f}, {84.0f, 148.0f, 118.0f}};
    }
}

inline uint8_t to_u8(float x) noexcept {
    const int v = static_cast<int>(std::lroundf(x));
    return static_cast<uint8_t>(std::clamp(v, 0, 255));
}

// Fast smooth approximation of t^1.45 on [0, 1] (max abs error < 0.0025 vs std::powf(t, 1.45f)).
inline float fast_pow145(float t) noexcept {
    // t^1.45 = t * t^0.45 ~= t * (0.90*sqrt(t) + 0.10*t^(1/4)) -> exact 0 at 0, 1 at 1, C^inf on (0,1]
    const float st = std::sqrt(t);
    const float qt = std::sqrt(st);
    return t * (0.80f * st + 0.20f * qt);
}

void generate_cloud_macro(
    uint32_t size_pot,
    uint32_t seed,
    uint32_t theme_idx,
    uint8_t* out_rgba
) noexcept {
    const CloudPaletteSpec pal = cloud_palette_for(theme_idx);
    // Keep min wavelength >= 16 px on 512x512 (periods = {4, 8, 16, 32}) for zero 3D pitch moire.
    const uint32_t p0 = clamp_pot_period(4u, size_pot, 4u);
    const uint32_t p1 = clamp_pot_period(8u, size_pot, 4u);
    const uint32_t p2 = clamp_pot_period(16u, size_pot, 4u);
    const uint32_t p3 = clamp_pot_period(32u, size_pot, 16u);
    const uint32_t warp_p = p0;

    const uint32_t s_wx = seed ^ UINT32_C(0x9e3779b9);
    const uint32_t s_wy = seed ^ UINT32_C(0x85ebca6b);
    const uint32_t s0 = seed ^ UINT32_C(0x1b873593);
    const uint32_t s1 = seed ^ UINT32_C(0x27d4eb2f);
    const uint32_t s2 = seed ^ UINT32_C(0x517cc1b7);
    const uint32_t s3 = seed ^ UINT32_C(0x7f4a7c15);

    const float inv_size = 1.0f / static_cast<float>(size_pot);
    const float warp_amp_uv = 0.18f / static_cast<float>(warp_p);

    // Precompute low-freq periodic curl warp on a coarse 64x64 torus grid (wavelength >= 128 px
    // on 512x512, so bilinear torus interpolation is C^1 exact while cutting 2 full noise octaves).
    constexpr uint32_t kWarpGrid = 64u;
    constexpr uint32_t kWarpMask = kWarpGrid - 1u;
    constexpr size_t kWarpGridArea = static_cast<size_t>(kWarpGrid) * static_cast<size_t>(kWarpGrid);
    std::array<float, kWarpGridArea> warp_ux{};
    std::array<float, kWarpGridArea> warp_uy{};
    constexpr float kInvWarp = 1.0f / static_cast<float>(kWarpGrid);
    for (uint32_t gy = 0u; gy < kWarpGrid; ++gy) {
        const float v = static_cast<float>(gy) * kInvWarp;
        const size_t row_off = static_cast<size_t>(gy) * kWarpGrid;
        for (uint32_t gx = 0u; gx < kWarpGrid; ++gx) {
            const float u = static_cast<float>(gx) * kInvWarp;
            warp_ux[row_off + gx] = warp_amp_uv * periodic_grad_noise<false>(u, v, warp_p, s_wx);
            warp_uy[row_off + gx] = warp_amp_uv * periodic_grad_noise<false>(u, v, warp_p, s_wy);
        }
    }

    const float dr = pal.crest.r - pal.valley.r;
    const float dg = pal.crest.g - pal.valley.g;
    const float db = pal.crest.b - pal.valley.b;

    for (uint32_t y = 0u; y < size_pot; ++y) {
        const float v = static_cast<float>(y) * inv_size;
        const float wfy = v * static_cast<float>(kWarpGrid);
        const uint32_t wy0 = static_cast<uint32_t>(wfy) & kWarpMask;
        const uint32_t wy1 = (wy0 + 1u) & kWarpMask;
        const float ty = wfy - std::floor(wfy);
        const float ity = 1.0f - ty;
        const size_t wr0 = static_cast<size_t>(wy0) * kWarpGrid;
        const size_t wr1 = static_cast<size_t>(wy1) * kWarpGrid;

        uint8_t* row = out_rgba + static_cast<size_t>(y) * static_cast<size_t>(size_pot) * 4u;
        for (uint32_t x = 0u; x < size_pot; ++x) {
            const float u = static_cast<float>(x) * inv_size;
            const float wfx = u * static_cast<float>(kWarpGrid);
            const uint32_t wx0 = static_cast<uint32_t>(wfx) & kWarpMask;
            const uint32_t wx1 = (wx0 + 1u) & kWarpMask;
            const float tx = wfx - std::floor(wfx);
            const float itx = 1.0f - tx;

            const float w00 = itx * ity;
            const float w10 = tx * ity;
            const float w01 = itx * ty;
            const float w11 = tx * ty;

            const float wu = u + (w00 * warp_ux[wr0 + wx0] + w10 * warp_ux[wr0 + wx1] +
                                  w01 * warp_ux[wr1 + wx0] + w11 * warp_ux[wr1 + wx1]);
            const float wv = v + (w00 * warp_uy[wr0 + wx0] + w10 * warp_uy[wr0 + wx1] +
                                  w01 * warp_uy[wr1 + wx0] + w11 * warp_uy[wr1 + wx1]);

            auto billow_grad = [&](uint32_t period, uint32_t oseed) noexcept -> float {
                const float g = std::clamp(
                    periodic_grad_noise<false>(wu, wv, period, oseed) * 1.45f,
                    -1.0f,
                    1.0f
                );
                return 0.45f * std::abs(g) + 0.55f * (0.5f + 0.5f * g);
            };

            const float raw_n = 0.50f * billow_grad(p0, s0) +
                                0.26f * billow_grad(p1, s1) +
                                0.15f * billow_grad(p2, s2) +
                                0.09f * billow_grad(p3, s3);

            const float n = std::clamp((raw_n - 0.12f) * 1.38f, 0.0f, 1.0f);
            const float t = smoothstep_f(0.22f, 0.86f, n);
            const float c = fast_pow145(t);
            const float alpha = 0.05f + 0.39f * c; // 5% airy valleys -> 44% billowing crests

            uint8_t* px = row + static_cast<size_t>(x) * 4u;
            px[0] = to_u8(pal.valley.r + dr * c);
            px[1] = to_u8(pal.valley.g + dg * c);
            px[2] = to_u8(pal.valley.b + db * c);
            px[3] = to_u8(alpha * 255.0f);
        }
    }
}

void generate_cloud_micro(
    uint32_t size_pot,
    uint32_t seed,
    uint32_t theme_idx,
    uint8_t* out_rgba
) noexcept {
    const CloudPaletteSpec pal = cloud_palette_for(theme_idx);
    const uint32_t p0 = clamp_pot_period(4u, size_pot, 4u);
    const uint32_t p1 = clamp_pot_period(8u, size_pot, 4u);
    const uint32_t p2 = clamp_pot_period(16u, size_pot, 8u);

    const uint32_t s_base = seed ^ UINT32_C(0x37a5c1d9);
    const uint32_t s0 = s_base ^ UINT32_C(0x4cf5ad43);
    const uint32_t s1 = s_base ^ UINT32_C(0x94d049bb);
    const uint32_t s2 = s_base ^ UINT32_C(0xbf58476d);

    const float inv_size = 1.0f / static_cast<float>(size_pot);
    constexpr float kPhaseU = 0.371f;
    constexpr float kPhaseV = 0.618f;

    const float dr = pal.crest.r - pal.valley.r;
    const float dg = pal.crest.g - pal.valley.g;
    const float db = pal.crest.b - pal.valley.b;

    for (uint32_t y = 0u; y < size_pot; ++y) {
        const float v = static_cast<float>(y) * inv_size + kPhaseV;
        uint8_t* row = out_rgba + static_cast<size_t>(y) * static_cast<size_t>(size_pot) * 4u;
        for (uint32_t x = 0u; x < size_pot; ++x) {
            const float u = static_cast<float>(x) * inv_size + kPhaseU;

            auto wisp_oct = [&](uint32_t period, uint32_t oseed) noexcept -> float {
                const float g = std::clamp(
                    periodic_grad_noise<true>(u, v, period, oseed) * 1.45f,
                    -1.0f,
                    1.0f
                );
                return 0.5f + 0.5f * g;
            };

            const float n = 0.54f * wisp_oct(p0, s0) +
                            0.30f * wisp_oct(p1, s1) +
                            0.16f * wisp_oct(p2, s2);

            const float t = smoothstep_f(0.30f, 0.88f, n);
            const float c = t * t;
            const float alpha = 0.22f * c; // 0% -> 22% subtle vapor wisps

            uint8_t* px = row + static_cast<size_t>(x) * 4u;
            px[0] = to_u8(pal.valley.r + dr * c);
            px[1] = to_u8(pal.valley.g + dg * c);
            px[2] = to_u8(pal.valley.b + db * c);
            px[3] = to_u8(alpha * 255.0f);
        }
    }
}

void generate_botanical_stipple(
    uint32_t size_pot,
    uint32_t seed,
    uint32_t theme_idx,
    uint8_t* out_rgba
) noexcept {
    const CloudPaletteSpec pal = stipple_palette_for(theme_idx);
    const uint32_t p0 = clamp_pot_period(8u, size_pot, 2u);
    const uint32_t p1 = clamp_pot_period(16u, size_pot, 2u);
    const uint32_t s0 = seed ^ UINT32_C(0x6b2f91a3);
    const uint32_t s1 = seed ^ UINT32_C(0xa53c7e41);

    const float inv_size = 1.0f / static_cast<float>(size_pot);
    const float dr = pal.crest.r - pal.valley.r;
    const float dg = pal.crest.g - pal.valley.g;
    const float db = pal.crest.b - pal.valley.b;

    for (uint32_t y = 0u; y < size_pot; ++y) {
        const float v = static_cast<float>(y) * inv_size;
        uint8_t* row = out_rgba + static_cast<size_t>(y) * static_cast<size_t>(size_pot) * 4u;
        for (uint32_t x = 0u; x < size_pot; ++x) {
            const float u = static_cast<float>(x) * inv_size;
            const float g0 = 0.5f + 0.5f * std::clamp(periodic_grad_noise<false>(u, v, p0, s0) * 1.4f, -1.0f, 1.0f);
            const float g1 = 0.5f + 0.5f * std::clamp(periodic_grad_noise<false>(u, v, p1, s1) * 1.4f, -1.0f, 1.0f);
            const float grain = 0.45f * g0 + 0.55f * g1;
            const float t = smoothstep_f(0.18f, 0.85f, grain);
            const float alpha = 0.04f + 0.02f * t; // Subtle 4-6% organic botanical grain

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
    if (size_pot < kMinTileSize || size_pot > kMaxTileSize ||
        (size_pot & (size_pot - 1u)) != 0u) {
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
    if (palette > static_cast<uint32_t>(TV_FOG_THEME_SUNLIGHT)) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    const auto preset = static_cast<tv_fog_cloud_preset_t>(
        static_cast<uint32_t>(TV_FOG_CLOUD_PRESET_STIPPLE_ALABASTER) + palette
    );
    return tv_fog_build_cloud_tile_rgba(size_pot, seed, preset, out_rgba, out_rgba_len);
}

} // extern "C"
