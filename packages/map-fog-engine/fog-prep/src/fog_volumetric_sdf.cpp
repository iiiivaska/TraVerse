#include "tv_fog_volumetric_sdf.h"
#include "fog_volumetric_internal.hpp"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <limits>
#include <new>
#include <vector>

namespace {

constexpr double kPi = 3.14159265358979323846;
constexpr double kDegToRad = kPi / 180.0;
constexpr double kRadToDeg = 180.0 / kPi;
constexpr double kSqrt3 = 1.73205080756887729352;
constexpr double kEarthRadiusM = 6378137.0;
constexpr double kEarthCircumM = 2.0 * kPi * kEarthRadiusM;
constexpr double kMaxMercatorLat = 85.05112878;
constexpr float kSdfClampMeters = 4096.0f;
constexpr float kNoSiteCoord = 1.0e20f;
constexpr float kInfDistSq = 1.0e30f;

static_assert(sizeof(tv_fog_sdf_viewport_params_t) == 248u, "tv_fog_sdf_viewport_params_t ABI size");
static_assert(sizeof(tv_fog_sdf_grid_meta_t) == 120u, "tv_fog_sdf_grid_meta_t ABI size");
static_assert(sizeof(tv_fog_sdf_dirty_rect_t) == 24u, "tv_fog_sdf_dirty_rect_t ABI size");
static_assert(sizeof(tv_fog_unlock_anim_input_t) == 24u, "tv_fog_unlock_anim_input_t ABI size");
static_assert(sizeof(tv_fog_volumetric_theme_t) == 112u, "tv_fog_volumetric_theme_t ABI size");
static_assert(sizeof(tv_fog_camera_frame_t) == 304u, "tv_fog_camera_frame_t ABI size");
#if INTPTR_MAX == INT64_MAX
static_assert(sizeof(tv_fog_sdf_view_t) == 136u, "tv_fog_sdf_view_t LP64 ABI size");
#endif

inline bool is_pow2_u32(uint32_t v) noexcept {
    return v != 0u && (v & (v - 1u)) == 0u;
}

inline double clamp_lat(double lat_deg) noexcept {
    return std::clamp(lat_deg, -kMaxMercatorLat, kMaxMercatorLat);
}

inline double normalize_lon(double lon_deg) noexcept {
    if (lon_deg >= -180.0 && lon_deg <= 180.0) {
        return lon_deg;
    }
    double x = std::fmod(lon_deg + 180.0, 360.0);
    if (x < 0.0) {
        x += 360.0;
    }
    return x - 180.0;
}

inline double wrap_lon_delta(double dlon_deg) noexcept {
    if (dlon_deg > 180.0) {
        return dlon_deg - 360.0;
    }
    if (dlon_deg < -180.0) {
        return dlon_deg + 360.0;
    }
    return dlon_deg;
}

inline double lon_to_merc_norm(double lon_deg) noexcept {
    return (lon_deg + 180.0) / 360.0;
}

inline double lat_to_merc_norm(double lat_deg) noexcept {
    const double rad = clamp_lat(lat_deg) * kDegToRad;
    return 0.5 - std::log(std::tan(0.25 * kPi + 0.5 * rad)) / (2.0 * kPi);
}

inline double merc_norm_to_lat(double y_norm) noexcept {
    const double yc = std::clamp(y_norm, 1.0e-7, 1.0 - 1.0e-7);
    const double lat = (2.0 * std::atan(std::exp((0.5 - yc) * 2.0 * kPi)) - 0.5 * kPi) * kRadToDeg;
    return clamp_lat(lat);
}

inline double lon_to_merc_m(double lon_deg) noexcept {
    return (lon_deg / 360.0) * kEarthCircumM;
}

inline void geo_to_anchor_local_m(
    double lat_deg,
    double lon_deg,
    double anchor_merc_y,
    double anchor_lon_deg,
    double circum_cos_anchor,
    double& out_east_m,
    double& out_north_m
) noexcept {
    const double dlon = wrap_lon_delta(normalize_lon(lon_deg) - anchor_lon_deg);
    out_east_m = (dlon / 360.0) * circum_cos_anchor;
    out_north_m = -(lat_to_merc_norm(lat_deg) - anchor_merc_y) * circum_cos_anchor;
}

uint16_t encode_f16(float value) noexcept {
    uint32_t fbits = 0u;
    std::memcpy(&fbits, &value, sizeof(float));
    const uint32_t sign = (fbits >> 16u) & 0x8000u;
    const int32_t exp = static_cast<int32_t>((fbits >> 23u) & 0xFFu) - 127 + 15;
    uint32_t mant = fbits & 0x007FFFFFu;

    if (exp <= 0) {
        if (exp < -10) {
            return static_cast<uint16_t>(sign);
        }
        mant |= 0x00800000u;
        const auto shift = static_cast<uint32_t>(14 - exp);
        const uint32_t half_bit = 1u << (shift - 1u);
        const uint32_t odd_bit = (mant >> shift) & 1u;
        const uint32_t rounded = (mant + half_bit - 1u + odd_bit) >> shift;
        return static_cast<uint16_t>(sign | rounded);
    }
    if (exp >= 31) {
        return static_cast<uint16_t>(sign | 0x7BFFu);
    }
    const uint32_t odd_bit = (mant >> 13u) & 1u;
    mant += 0x00000FFFu + odd_bit;
    int32_t adj_exp = exp;
    if ((mant & 0x00800000u) != 0u) {
        mant = 0u;
        ++adj_exp;
        if (adj_exp >= 31) {
            return static_cast<uint16_t>(sign | 0x7BFFu);
        }
    }
    return static_cast<uint16_t>(sign | (static_cast<uint32_t>(adj_exp) << 10u) | (mant >> 13u));
}

float decode_f16(uint16_t h) noexcept {
    const uint32_t sign = static_cast<uint32_t>(h & 0x8000u) << 16u;
    const uint32_t exp = (h >> 10u) & 0x1Fu;
    const uint32_t mant = h & 0x03FFu;
    uint32_t bits = 0u;
    if (exp == 0u) {
        if (mant == 0u) {
            bits = sign;
        } else {
            uint32_t m = mant;
            uint32_t e = 127u - 14u;
            while ((m & 0x0400u) == 0u) {
                m <<= 1u;
                --e;
            }
            m &= 0x03FFu;
            bits = sign | (e << 23u) | (m << 13u);
        }
    } else if (exp == 31u) {
        bits = sign | 0x7F800000u | (mant << 13u);
    } else {
        bits = sign | ((exp + (127u - 15u)) << 23u) | (mant << 13u);
    }
    float out = 0.0f;
    std::memcpy(&out, &bits, sizeof(float));
    return out;
}

inline uint32_t hash_u32(uint32_t x) noexcept {
    x ^= x >> 16u;
    x *= 0x7feb352du;
    x ^= x >> 15u;
    x *= 0x846ca68bu;
    x ^= x >> 16u;
    return x;
}

inline uint32_t hash_cell_3d(uint32_t ix, uint32_t iy, uint32_t iz, uint32_t seed) noexcept {
    uint32_t h = seed;
    h = hash_u32(h ^ (ix * 0x9e3779b1u));
    h = hash_u32(h ^ (iy * 0x85ebca77u));
    h = hash_u32(h ^ (iz * 0xc2b2ae3du));
    return h;
}

inline float u32_to_unit_float(uint32_t h) noexcept {
    return static_cast<float>(h >> 8u) * (1.0f / 16777216.0f);
}

inline float quintic_fade(float t) noexcept {
    return t * t * t * (t * (t * 6.0f - 15.0f) + 10.0f);
}

inline float smoothstep01(float lo, float hi, float x) noexcept {
    const float t = std::clamp((x - lo) / (hi - lo), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

// INVARIANT: Keep 3D noise LUT tables on the heap so stack frames stay < 2 KB (-Wframe-larger-than=32768).
struct PeriodicNoiseTables {
    std::vector<float> grad_m4;
    std::vector<float> grad_m8;
    std::vector<float> grad_m16;
    std::vector<float> grad_wisp8;
    std::vector<float> feat_m4;
    std::vector<float> feat_m8;
    std::vector<float> feat_m16;
    std::vector<float> feat_alt16;

    static void init_gradients(std::vector<float>& out, uint32_t m, uint32_t seed) {
        const size_t total = static_cast<size_t>(m) * m * m * 3u;
        out.resize(total);
        for (uint32_t z = 0u; z < m; ++z) {
            for (uint32_t y = 0u; y < m; ++y) {
                for (uint32_t x = 0u; x < m; ++x) {
                    const uint32_t h0 = hash_cell_3d(x, y, z, seed);
                    const uint32_t h1 = hash_u32(h0 ^ 0xA5A5F00Du);
                    const float z_cos = 2.0f * u32_to_unit_float(h0) - 1.0f;
                    const float phi = 2.0f * static_cast<float>(kPi) * u32_to_unit_float(h1);
                    const float r_xy = std::sqrt(std::max(0.0f, 1.0f - z_cos * z_cos));
                    const size_t idx = ((static_cast<size_t>(z) * m + y) * m + x) * 3u;
                    out[idx + 0u] = r_xy * std::cos(phi);
                    out[idx + 1u] = r_xy * std::sin(phi);
                    out[idx + 2u] = z_cos;
                }
            }
        }
    }

    static void init_worley_features(std::vector<float>& out, uint32_t m, uint32_t seed) {
        const size_t total = static_cast<size_t>(m) * m * m * 3u;
        out.resize(total);
        for (uint32_t z = 0u; z < m; ++z) {
            for (uint32_t y = 0u; y < m; ++y) {
                for (uint32_t x = 0u; x < m; ++x) {
                    const uint32_t h0 = hash_cell_3d(x, y, z, seed);
                    const uint32_t h1 = hash_u32(h0 + 0x6D2B79F5u);
                    const uint32_t h2 = hash_u32(h1 + 0x9E3779B9u);
                    const size_t idx = ((static_cast<size_t>(z) * m + y) * m + x) * 3u;
                    out[idx + 0u] = 0.10f + 0.80f * u32_to_unit_float(h0);
                    out[idx + 1u] = 0.10f + 0.80f * u32_to_unit_float(h1);
                    out[idx + 2u] = 0.10f + 0.80f * u32_to_unit_float(h2);
                }
            }
        }
    }
};

float sample_periodic_perlin_3d(
    const std::vector<float>& grads,
    uint32_t m,
    float ux,
    float uy,
    float uz
) noexcept {
    const uint32_t mask = m - 1u;
    const float fx0 = std::floor(ux);
    const float fy0 = std::floor(uy);
    const float fz0 = std::floor(uz);
    const uint32_t x0 = static_cast<uint32_t>(static_cast<int32_t>(fx0)) & mask;
    const uint32_t y0 = static_cast<uint32_t>(static_cast<int32_t>(fy0)) & mask;
    const uint32_t z0 = static_cast<uint32_t>(static_cast<int32_t>(fz0)) & mask;
    const uint32_t x1 = (x0 + 1u) & mask;
    const uint32_t y1 = (y0 + 1u) & mask;
    const uint32_t z1 = (z0 + 1u) & mask;

    const float dx = ux - fx0;
    const float dy = uy - fy0;
    const float dz = uz - fz0;
    const float wx = quintic_fade(dx);
    const float wy = quintic_fade(dy);
    const float wz = quintic_fade(dz);

    auto dot_corner = [&](uint32_t cx, uint32_t cy, uint32_t cz, float ox, float oy, float oz) noexcept -> float {
        const size_t idx = ((static_cast<size_t>(cz) * m + cy) * m + cx) * 3u;
        return grads[idx + 0u] * ox + grads[idx + 1u] * oy + grads[idx + 2u] * oz;
    };

    const float c000 = dot_corner(x0, y0, z0, dx, dy, dz);
    const float c100 = dot_corner(x1, y0, z0, dx - 1.0f, dy, dz);
    const float c010 = dot_corner(x0, y1, z0, dx, dy - 1.0f, dz);
    const float c110 = dot_corner(x1, y1, z0, dx - 1.0f, dy - 1.0f, dz);
    const float c001 = dot_corner(x0, y0, z1, dx, dy, dz - 1.0f);
    const float c101 = dot_corner(x1, y0, z1, dx - 1.0f, dy, dz - 1.0f);
    const float c011 = dot_corner(x0, y1, z1, dx, dy - 1.0f, dz - 1.0f);
    const float c111 = dot_corner(x1, y1, z1, dx - 1.0f, dy - 1.0f, dz - 1.0f);

    const float x00 = c000 + wx * (c100 - c000);
    const float x10 = c010 + wx * (c110 - c010);
    const float x01 = c001 + wx * (c101 - c001);
    const float x11 = c011 + wx * (c111 - c011);
    const float y_lo = x00 + wy * (x10 - x00);
    const float y_hi = x01 + wy * (x11 - x01);
    return y_lo + wz * (y_hi - y_lo);
}

float sample_periodic_worley_inv_3d(
    const std::vector<float>& feats,
    uint32_t m,
    float ux,
    float uy,
    float uz
) noexcept {
    const int32_t mask = static_cast<int32_t>(m - 1u);
    const float fx0 = std::floor(ux);
    const float fy0 = std::floor(uy);
    const float fz0 = std::floor(uz);
    const auto ix0 = static_cast<int32_t>(fx0);
    const auto iy0 = static_cast<int32_t>(fy0);
    const auto iz0 = static_cast<int32_t>(fz0);
    const float lx = ux - fx0;
    const float ly = uy - fy0;
    const float lz = uz - fz0;

    float min_d2 = 9.0f;
    for (int32_t dz = -1; dz <= 1; ++dz) {
        const auto cz = static_cast<uint32_t>((iz0 + dz) & mask);
        const float fz_base = static_cast<float>(dz) - lz;
        for (int32_t dy = -1; dy <= 1; ++dy) {
            const auto cy = static_cast<uint32_t>((iy0 + dy) & mask);
            const float fy_base = static_cast<float>(dy) - ly;
            const size_t row_base = (static_cast<size_t>(cz) * m + cy) * m;
            for (int32_t dx = -1; dx <= 1; ++dx) {
                const auto cx = static_cast<uint32_t>((ix0 + dx) & mask);
                const size_t idx = (row_base + cx) * 3u;
                const float ox = static_cast<float>(dx) - lx + feats[idx + 0u];
                const float oy = fy_base + feats[idx + 1u];
                const float oz = fz_base + feats[idx + 2u];
                const float d2 = ox * ox + oy * oy + oz * oz;
                if (d2 < min_d2) {
                    min_d2 = d2;
                }
            }
        }
    }
    return std::clamp(1.0f - std::sqrt(min_d2) * 0.92f, 0.0f, 1.0f);
}

void mat4_mul_col_major(const double a[16], const double b[16], double out[16]) noexcept {
    double tmp[16]{};
    for (int col = 0; col < 4; ++col) {
        for (int row = 0; row < 4; ++row) {
            double s = 0.0;
            for (int k = 0; k < 4; ++k) {
                s += a[k * 4 + row] * b[col * 4 + k];
            }
            tmp[col * 4 + row] = s;
        }
    }
    std::memcpy(out, tmp, sizeof(tmp));
}

bool invert_mat4_col_major(const double m[16], double out_inv[16]) noexcept {
    double aug[4][8]{};
    for (int r = 0; r < 4; ++r) {
        for (int c = 0; c < 4; ++c) {
            aug[r][c] = m[c * 4 + r];
            aug[r][4 + c] = (r == c) ? 1.0 : 0.0;
        }
    }
    for (int piv = 0; piv < 4; ++piv) {
        int best = piv;
        double max_abs = std::abs(aug[piv][piv]);
        for (int r = piv + 1; r < 4; ++r) {
            const double v = std::abs(aug[r][piv]);
            if (v > max_abs) {
                max_abs = v;
                best = r;
            }
        }
        if (!(max_abs > 1.0e-18)) {
            return false;
        }
        if (best != piv) {
            for (int c = 0; c < 8; ++c) {
                std::swap(aug[piv][c], aug[best][c]);
            }
        }
        const double inv_diag = 1.0 / aug[piv][piv];
        for (int c = 0; c < 8; ++c) {
            aug[piv][c] *= inv_diag;
        }
        for (int r = 0; r < 4; ++r) {
            if (r == piv) {
                continue;
            }
            const double factor = aug[r][piv];
            for (int c = 0; c < 8; ++c) {
                aug[r][c] -= factor * aug[piv][c];
            }
        }
    }
    for (int c = 0; c < 4; ++c) {
        for (int r = 0; r < 4; ++r) {
            out_inv[c * 4 + r] = aug[r][4 + c];
        }
    }
    return true;
}

void build_analytical_near_clipped_proj(
    double center_lat_deg,
    double center_lon_deg,
    double zoom,
    double pitch_rad,
    double bearing_rad,
    double fov_rad,
    double width_pt,
    double height_pt,
    double out_proj[16]
) noexcept {
    const double world_size = 512.0 * std::exp2(zoom);
    const double x_center = lon_to_merc_norm(center_lon_deg) * world_size;
    const double y_center = lat_to_merc_norm(center_lat_deg) * world_size;
    const double cos_lat = std::max(0.05, std::cos(clamp_lat(center_lat_deg) * kDegToRad));
    const double ppm = world_size / (kEarthCircumM * cos_lat);

    const double half_fov = 0.5 * fov_rad;
    const double cam_to_center = 0.5 * height_pt / std::tan(half_fov);
    const double near_z = std::max(1.0, std::floor(0.1 * cam_to_center));
    const double ground_angle = 0.5 * kPi + pitch_rad;
    const double top_half_surface =
        std::sin(half_fov) * cam_to_center /
        std::sin(std::clamp(kPi - ground_angle - half_fov, 0.01, kPi - 0.01));
    const double furthest_dist =
        std::cos(0.5 * kPi - pitch_rad) * top_half_surface + cam_to_center;
    const double far_z = furthest_dist * 1.01;

    const double f = 1.0 / std::tan(half_fov);
    const double aspect = width_pt / height_pt;
    const double nf = 1.0 / (near_z - far_z);

    double p[16]{};
    p[0] = f / aspect;
    p[5] = f;
    p[10] = (far_z + near_z) * nf;
    p[11] = -1.0;
    p[14] = (2.0 * far_z * near_z) * nf;

    const double s_flip_tz[16] = {
        1.0, 0.0, 0.0, 0.0,
        0.0, -1.0, 0.0, 0.0,
        0.0, 0.0, 1.0, 0.0,
        0.0, 0.0, -cam_to_center, 1.0
    };
    const double cp = std::cos(pitch_rad);
    const double sp = std::sin(pitch_rad);
    const double rx[16] = {
        1.0, 0.0, 0.0, 0.0,
        0.0, cp, sp, 0.0,
        0.0, -sp, cp, 0.0,
        0.0, 0.0, 0.0, 1.0
    };
    const double cb = std::cos(bearing_rad);
    const double sb = std::sin(bearing_rad);
    const double rz[16] = {
        cb, sb, 0.0, 0.0,
        -sb, cb, 0.0, 0.0,
        0.0, 0.0, 1.0, 0.0,
        0.0, 0.0, 0.0, 1.0
    };
    const double tr_sz[16] = {
        1.0, 0.0, 0.0, 0.0,
        0.0, 1.0, 0.0, 0.0,
        0.0, 0.0, ppm, 0.0,
        -x_center, -y_center, 0.0, 1.0
    };

    double m1[16]{};
    double m2[16]{};
    double m3[16]{};
    mat4_mul_col_major(p, s_flip_tz, m1);
    mat4_mul_col_major(m1, rx, m2);
    mat4_mul_col_major(m2, rz, m3);
    mat4_mul_col_major(m3, tr_sz, out_proj);
}

struct LocalRayBasis64 {
    double origin[3];
    double corner0[3];
    double step_x[3];
    double step_y[3];
};

// INVARIANT: Solves M_local = P_nearClip * S_local in float64 and cancels C_{0,w}/C_{1,w}
// along C_2 so interpolated screen rays stay affine-exact even under Lengyel oblique near-clip.
bool solve_anchor_local_ray_basis_f64(
    const double near_clipped_proj[16],
    double anchor_lat_deg,
    double anchor_lon_deg,
    double zoom,
    LocalRayBasis64& out_basis
) noexcept {
    const double world_size = 512.0 * std::exp2(zoom);
    const double cos0 = std::max(0.05, std::cos(clamp_lat(anchor_lat_deg) * kDegToRad));
    const double ppm0 = world_size / (kEarthCircumM * cos0);
    const double x0_world = lon_to_merc_norm(anchor_lon_deg) * world_size;
    const double y0_world = lat_to_merc_norm(anchor_lat_deg) * world_size;

    const double s_local[16] = {
        ppm0, 0.0, 0.0, 0.0,
        0.0, -ppm0, 0.0, 0.0,
        0.0, 0.0, 1.0, 0.0,
        x0_world, y0_world, 0.0, 1.0
    };
    double m_local[16]{};
    mat4_mul_col_major(near_clipped_proj, s_local, m_local);

    double inv[16]{};
    if (!invert_mat4_col_major(m_local, inv)) {
        return false;
    }

    const double c0w = inv[3];
    const double c1w = inv[7];
    const double c2w = inv[11];
    const double c3w = inv[15];
    if (std::abs(c2w) < 1.0e-15 || std::abs(c3w) < 1.0e-15) {
        return false;
    }

    const double inv_c2w = 1.0 / c2w;
    const double inv_c3w = 1.0 / c3w;
    double rc[3]{};
    for (int i = 0; i < 3; ++i) {
        out_basis.origin[i] = inv[8 + i] * inv_c2w;
        rc[i] = inv[12 + i] * inv_c3w - out_basis.origin[i];
        out_basis.step_x[i] = (inv[0 + i] - (c0w * inv_c2w) * inv[8 + i]) * inv_c3w;
        out_basis.step_y[i] = (inv[4 + i] - (c1w * inv_c2w) * inv[8 + i]) * inv_c3w;
        out_basis.corner0[i] = rc[i] - out_basis.step_x[i] - out_basis.step_y[i];
    }
    return std::isfinite(out_basis.origin[0]) &&
           std::isfinite(out_basis.origin[1]) &&
           std::isfinite(out_basis.origin[2]) &&
           std::isfinite(out_basis.corner0[0]);
}

inline bool validate_radians_camera(
    double lat_deg,
    double lon_deg,
    double zoom,
    double pitch_rad,
    double bearing_rad,
    double fov_rad,
    double width_pt,
    double height_pt
) noexcept {
    if (!std::isfinite(lat_deg) || !std::isfinite(lon_deg) ||
        !std::isfinite(zoom) || !std::isfinite(pitch_rad) ||
        !std::isfinite(bearing_rad) || !std::isfinite(fov_rad) ||
        !std::isfinite(width_pt) || !std::isfinite(height_pt)) {
        return false;
    }
    if (std::abs(lat_deg) > 90.0 || zoom < 0.0 || zoom > 24.0 ||
        width_pt <= 1.0 || height_pt <= 1.0) {
        return false;
    }
    // INVARIANT (MapLibre SDK Trap #3): Reject degree-valued pitch or fieldOfView immediately.
    if (pitch_rad < -1.0e-3 || pitch_rad > 1.40 || fov_rad < 0.05 || fov_rad > 2.60) {
        return false;
    }
    return true;
}

struct ParabolaSite {
    float mu;
    float h;
    float sx;
    float sy;
};

struct GridPt2 {
    double x;
    double y;
};

struct GridSeg2 {
    GridPt2 a;
    GridPt2 b;
};

} // namespace

struct tv_fog_sdf_session_t {
    std::vector<uint16_t> r16f_texels;
    std::vector<uint16_t> unclamped, patch_texels;
    std::vector<double> coordinates;
    std::vector<uint32_t> starts, counts;
    std::vector<uint8_t> kinds;
    bool paired{false};
    std::vector<uint8_t> row_parity;
    std::vector<uint8_t> diff_parity;
    std::vector<uint8_t> inside_mask;
    std::vector<float> best_d2;
    std::vector<float> site_x;
    std::vector<float> site_y;
    std::vector<float> col_sx;
    std::vector<float> col_sy;
    std::vector<ParabolaSite> cands;
    std::vector<ParabolaSite> env;
    std::vector<float> env_z;
    std::vector<GridPt2> ring_pts;
    std::vector<GridSeg2> patch_outer_segs;
    tv_fog_sdf_grid_meta_t meta{};
    uint64_t next_generation{1u};
    std::weak_ptr<const traverse::fog::detail::UnionRevision> source;
    uint64_t geometry_revision{};
    uint64_t mask_revision{};

    bool is_current(const tv_fog_union_t* handle = nullptr) const noexcept {
        const auto live = source.lock();
        return live && (!handle || live == traverse::fog::detail::union_revision(handle)) &&
            live->geometry == geometry_revision && live->mask == mask_revision;
    }
    bool has_geometry{false};

    void fill_view(tv_fog_sdf_view_t* out_view) const noexcept {
        out_view->r16f_texels = r16f_texels.empty() ? nullptr : r16f_texels.data();
        out_view->byte_len = r16f_texels.size() * sizeof(uint16_t);
        out_view->meta = meta;
    }

    void fill_pair(tv_fog_sdf_paired_view_t& out) const noexcept {
        fill_view(&out.aux_sdf);
        out.generation_id = meta.generation_id;
        out.geometry_revision = geometry_revision;
        out.mask_revision = mask_revision;
        auto& m = out.exact_m0;
        m.resolved_lod = meta.resolved_lod;
        m.build_time_us = meta.build_time_us;
        m.total_coord_pairs = static_cast<uint32_t>(coordinates.size() / 2);
        m.ring_count = static_cast<uint32_t>(starts.size());
        if (m.ring_count) {
            m.coords_lat_lon = coordinates.data();
            m.ring_start_indices = starts.data();
            m.ring_point_counts = counts.data();
            m.ring_kinds = kinds.data();
        }
    }

    size_t max_coord_pairs() const noexcept {
        // The C view counts pairs in uint32_t, but storage and pointer offsets must fit the host.
        return std::min<size_t>({UINT32_MAX, PTRDIFF_MAX / (2 * sizeof(double)), coordinates.max_size() / 2});
    }

    bool copy_rings(const tv_fog_union_view_t& rings) {
        coordinates.clear();
        starts.clear();
        counts.clear();
        kinds.clear();
        size_t remaining = max_coord_pairs();
        for (uint32_t i = 0; i < rings.ring_count; ++i) {
            const auto* begin = rings.coords_lat_lon + size_t{2} * rings.ring_start_indices[i];
            const size_t count = rings.ring_point_counts[i];
            const auto* end = begin + 2 * count;
            const bool close = begin[0] != end[-2] || begin[1] != end[-1];
            if (count > remaining || (close && count == remaining)) return false;
            remaining -= count + static_cast<size_t>(close);
            starts.push_back(static_cast<uint32_t>(coordinates.size() / 2));
            coordinates.insert(coordinates.end(), begin, end);
            if (close) coordinates.insert(coordinates.end(), begin, begin + 2);
            counts.push_back(static_cast<uint32_t>(coordinates.size() / 2) - starts.back());
            kinds.push_back(rings.ring_kinds[i]);
        }
        return true;
    }

    bool protect(const tv_fog_union_t* handle, uint16_t* texels, int x0, int y0, int w, int h) const noexcept {
        const auto circles = traverse::fog::detail::union_mask(handle);
        if (circles.empty()) return false;
        const double step = meta.meters_per_texel;
        const double cos_a = std::cos(meta.anchor_lat_deg * kDegToRad);
        const double world = kEarthCircumM * cos_a;
        const double edge = (meta.width_meters - step) * .5;
        const int last = static_cast<int>(meta.width_px) - 1;
        const auto bound = [last](double q) { return std::clamp(q, 0., static_cast<double>(last)); };
        // Distance to the texel's CLAMP_TO_EDGE preimage. Only border rows/columns extend to infinity.
        const auto delta = [last](int index, double center) {
            if ((index == 0 && center < 0.) || (index == last && center > last)) return 0.;
            return index - center;
        };
        const double anchor_y = lat_to_merc_norm(meta.anchor_lat_deg);
        bool interferes = false;
        for (const auto& c : circles) {
            double east = 0., north = 0.;
            geo_to_anchor_local_m(c.effective_lat_deg, c.effective_lon_deg, anchor_y, meta.anchor_lon_deg, world, east, north);
            const double arc = std::min(c.effective_radius_m, kEarthCircumM) / 6371000.;
            const double max_lat = std::min(kMaxMercatorLat * kDegToRad, std::abs(c.effective_lat_deg) * kDegToRad + arc);
            const double radius = kEarthRadiusM * cos_a * arc / std::cos(max_lat);
            const double reach = radius + std::sqrt(2.) * step + 1.e-6;
            const auto apply = [&](double cx) {
                const double x = (cx + edge) / step;
                const double y = (edge - north) / step;
                const double span = reach / step;
                const int left = std::max(x0, static_cast<int>(std::floor(bound(x - span))));
                const int right = std::min(x0 + w - 1, static_cast<int>(std::ceil(bound(x + span))));
                const int top = std::max(y0, static_cast<int>(std::floor(bound(y - span))));
                const int bottom = std::min(y0 + h - 1, static_cast<int>(std::ceil(bound(y + span))));
                for (int j = top; j <= bottom; ++j) {
                    const double dy = delta(j, y);
                    for (int i = left; i <= right; ++i) {
                        const double d = std::hypot(delta(i, x), dy) * step;
                        if (d > reach) continue;
                        auto& bits = texels[static_cast<size_t>(j - y0) * static_cast<size_t>(w) + static_cast<size_t>(i - x0)];
                        const double floor = std::min<double>(kSdfClampMeters, reach - d + meta.subtexel_guard_meters + 1.e-6);
                        const double old = decode_f16(bits);
                        if (old >= floor) continue;
                        interferes |= old <= meta.subtexel_guard_meters;
                        bits = encode_f16(static_cast<float>(floor));
                        if (decode_f16(bits) < floor) ++bits;
                    }
                }
            };
            apply(east);
            if (std::abs(east) + reach >= world * .5) apply(east - std::copysign(world, east));
        }
        return interferes;
    }

    static size_t build_lower_envelope(
        std::vector<ParabolaSite>& cands_buf,
        std::vector<ParabolaSite>& env_buf,
        std::vector<float>& z_buf
    ) noexcept {
        const size_t n = cands_buf.size();
        if (n == 0u) {
            return 0u;
        }
        bool sorted = true;
        for (size_t i = 1u; i < n; ++i) {
            if (cands_buf[i].mu < cands_buf[i - 1u].mu) {
                sorted = false;
                break;
            }
        }
        if (!sorted) {
            std::sort(
                cands_buf.begin(),
                cands_buf.end(),
                [](const ParabolaSite& a, const ParabolaSite& b) noexcept {
                    return (a.mu != b.mu) ? (a.mu < b.mu) : (a.h < b.h);
                }
            );
        }

        auto intersect = [](const ParabolaSite& a, const ParabolaSite& b) noexcept -> float {
            const float denom = 2.0f * (b.mu - a.mu);
            return ((b.mu * b.mu + b.h) - (a.mu * a.mu + a.h)) / denom;
        };

        size_t m = 0u;
        for (size_t i = 0u; i < n; ++i) {
            const ParabolaSite cur = cands_buf[i];
            if (m > 0u && std::abs(cur.mu - env_buf[m - 1u].mu) <= 1.0e-5f) {
                if (cur.h >= env_buf[m - 1u].h) {
                    continue;
                }
                --m;
            }
            while (m >= 2u && intersect(env_buf[m - 2u], env_buf[m - 1u]) >= intersect(env_buf[m - 1u], cur)) {
                --m;
            }
            env_buf[m] = cur;
            if (m == 0u) {
                z_buf[0u] = -1.0e30f;
            } else {
                z_buf[m] = intersect(env_buf[m - 1u], env_buf[m]);
            }
            z_buf[m + 1u] = 1.0e30f;
            ++m;
        }
        return m;
    }
};

extern "C" {

TV_FOG_API uint32_t tv_fog_volumetric_sdf_abi_version(void) {
    return TV_FOG_VOLUMETRIC_SDF_ABI_VERSION;
}

TV_FOG_API double tv_fog_volumetric_dissolve_width_meters(double zoom) {
    if (!std::isfinite(zoom)) {
        return 105.0;
    }
    struct Keyframe {
        double z;
        double width_m;
    };
    constexpr std::array<Keyframe, 8> kCurve = {{
        {9.0, 2400.0},
        {11.0, 680.0},
        {13.0, 210.0},
        {14.0, 150.0},
        {15.6, 105.0},
        {17.0, 88.0},
        {18.5, 68.0},
        {20.0, 48.0},
    }};
    if (zoom <= kCurve.front().z) {
        return kCurve.front().width_m;
    }
    if (zoom >= kCurve.back().z) {
        return kCurve.back().width_m;
    }
    for (size_t i = 0u; i + 1u < kCurve.size(); ++i) {
        if (zoom <= kCurve[i + 1u].z) {
            const double t = (zoom - kCurve[i].z) / (kCurve[i + 1u].z - kCurve[i].z);
            return kCurve[i].width_m + t * (kCurve[i + 1u].width_m - kCurve[i].width_m);
        }
    }
    return 105.0;
}

TV_FOG_API tv_fog_sdf_status_t tv_fog_build_volumetric_noise_3d_rgba8(
    uint32_t size_px,
    uint32_t seed,
    uint8_t* out_rgba8,
    size_t out_rgba8_len
) {
    const uint32_t n = (size_px == 0u) ? TV_FOG_VOLUMETRIC_NOISE_DEFAULT_SIZE : size_px;
    if (out_rgba8 == nullptr || n < 16u || n > 128u || !is_pow2_u32(n)) {
        return TV_FOG_SDF_ERR_INVALID_ARG;
    }
    const size_t required_bytes = static_cast<size_t>(n) * n * n * 4u;
    if (out_rgba8_len < required_bytes) {
        return TV_FOG_SDF_ERR_INVALID_ARG;
    }

    const uint32_t eff_seed = (seed == 0u) ? TV_FOG_VOLUMETRIC_NOISE_DEFAULT_SEED : seed;
    const uint32_t m4 = 4u;
    const uint32_t m8 = 8u;
    const uint32_t m16 = std::min<uint32_t>(16u, n / 2u);

    try {
        PeriodicNoiseTables tables;
        PeriodicNoiseTables::init_gradients(tables.grad_m4, m4, eff_seed ^ 0x13579BDFu);
        PeriodicNoiseTables::init_gradients(tables.grad_m8, m8, eff_seed ^ 0x2468ACE0u);
        PeriodicNoiseTables::init_gradients(tables.grad_m16, m16, eff_seed ^ 0x517CC1B7u);
        PeriodicNoiseTables::init_gradients(tables.grad_wisp8, m8, eff_seed ^ 0x9E3779B9u);

        PeriodicNoiseTables::init_worley_features(tables.feat_m4, m4, eff_seed ^ 0xA1B2C3D4u);
        PeriodicNoiseTables::init_worley_features(tables.feat_m8, m8, eff_seed ^ 0xF0E1D2C3u);
        PeriodicNoiseTables::init_worley_features(tables.feat_m16, m16, eff_seed ^ 0x3C6EF372u);
        PeriodicNoiseTables::init_worley_features(tables.feat_alt16, m16, eff_seed ^ 0xBB67AE85u);

        const float inv_n = 1.0f / static_cast<float>(n);
        const float s4 = static_cast<float>(m4) * inv_n;
        const float s8 = static_cast<float>(m8) * inv_n;
        const float s16 = static_cast<float>(m16) * inv_n;

        auto to_u8 = [](float v) noexcept -> uint8_t {
            const float c = std::clamp(v, 0.0f, 1.0f);
            return static_cast<uint8_t>(std::lround(c * 255.0f));
        };

        for (uint32_t z = 0u; z < n; ++z) {
            const float fz = static_cast<float>(z) + 0.5f;
            const float uz4 = fz * s4;
            const float uz8 = fz * s8;
            const float uz16 = fz * s16;
            for (uint32_t y = 0u; y < n; ++y) {
                const float fy = static_cast<float>(y) + 0.5f;
                const float uy4 = fy * s4;
                const float uy8 = fy * s8;
                const float uy16 = fy * s16;
                size_t dst = (static_cast<size_t>(z) * n + y) * n * 4u;
                for (uint32_t x = 0u; x < n; ++x) {
                    const float fx = static_cast<float>(x) + 0.5f;
                    const float ux4 = fx * s4;
                    const float ux8 = fx * s8;
                    const float ux16 = fx * s16;

                    const float p4 = sample_periodic_perlin_3d(tables.grad_m4, m4, ux4, uy4, uz4);
                    const float p8 = sample_periodic_perlin_3d(tables.grad_m8, m8, ux8, uy8, uz8);
                    const float p16 = sample_periodic_perlin_3d(tables.grad_m16, m16, ux16, uy16, uz16);
                    const float p_fbm = std::clamp(0.5f + 0.85f * (0.58f * p4 + 0.28f * p8 + 0.14f * p16), 0.0f, 1.0f);

                    const float w4 = sample_periodic_worley_inv_3d(tables.feat_m4, m4, ux4, uy4, uz4);
                    const float w8 = sample_periodic_worley_inv_3d(tables.feat_m8, m8, ux8, uy8, uz8);
                    const float w16 = sample_periodic_worley_inv_3d(tables.feat_m16, m16, ux16, uy16, uz16);
                    const float w_alt16 = sample_periodic_worley_inv_3d(tables.feat_alt16, m16, ux16, uy16, uz16);

                    const float w_base = 0.60f * w4 + 0.27f * w8 + 0.13f * w16;
                    const float remap_lo = -(1.0f - w_base) * 0.80f;
                    const float pw_raw = (p_fbm - remap_lo) / (1.0f - remap_lo);
                    const float ch_r = smoothstep01(0.22f, 0.88f, pw_raw);

                    const float ch_g = smoothstep01(0.16f, 0.84f, 0.55f * w8 + 0.30f * w16 + 0.15f * w4);
                    const float ch_b = smoothstep01(0.16f, 0.84f, 0.62f * w16 + 0.38f * w8);

                    const float p_wisp = sample_periodic_perlin_3d(tables.grad_wisp8, m8, ux8, uy8, uz8);
                    const float ridge = 1.0f - std::sqrt(p_wisp * p_wisp + 0.0025f);
                    const float ch_a = smoothstep01(0.24f, 0.88f, 0.55f * ridge + 0.45f * w_alt16);

                    out_rgba8[dst + 0u] = to_u8(ch_r);
                    out_rgba8[dst + 1u] = to_u8(ch_g);
                    out_rgba8[dst + 2u] = to_u8(ch_b);
                    out_rgba8[dst + 3u] = to_u8(ch_a);
                    dst += 4u;
                }
            }
        }
        return TV_FOG_SDF_OK;
    } catch (const std::bad_alloc&) {
        return TV_FOG_SDF_ERR_OUT_OF_MEMORY;
    }
}

TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_session_create(tv_fog_sdf_session_t** out_session) {
    if (out_session == nullptr) {
        return TV_FOG_SDF_ERR_INVALID_ARG;
    }
    *out_session = nullptr;
    auto* s = new (std::nothrow) tv_fog_sdf_session_t();
    if (s == nullptr) {
        return TV_FOG_SDF_ERR_OUT_OF_MEMORY;
    }
    *out_session = s;
    return TV_FOG_SDF_OK;
}

TV_FOG_API void tv_fog_sdf_session_destroy(tv_fog_sdf_session_t* session) {
    delete session;
}

TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_session_current_view(
    const tv_fog_sdf_session_t* session,
    tv_fog_sdf_view_t* out_view
) {
    if (out_view) *out_view = tv_fog_sdf_view_t{};
    if (session == nullptr || out_view == nullptr || session->paired || !session->is_current()) {
        return TV_FOG_SDF_ERR_INVALID_ARG;
    }
    session->fill_view(out_view);
    return TV_FOG_SDF_OK;
}

static tv_fog_sdf_status_t build_viewport(
    tv_fog_sdf_session_t* session,
    tv_fog_union_t* union_handle,
    const tv_fog_sdf_viewport_params_t* viewport,
    tv_fog_sdf_view_t* out_view, bool paired
) {
    if (out_view) *out_view = tv_fog_sdf_view_t{};
    if (session) session->source.reset();
    const auto source = traverse::fog::detail::union_revision(union_handle);
    if (!session || !source || !viewport || !out_view) return TV_FOG_SDF_ERR_INVALID_ARG;
    if (traverse::fog::detail::union_has_unpaired_centers(union_handle)) return TV_FOG_SDF_NEEDS_EXACT_M0;

    if (!validate_radians_camera(
            viewport->center_lat_deg,
            viewport->center_lon_deg,
            viewport->zoom,
            viewport->pitch_rad,
            viewport->bearing_rad,
            viewport->fov_rad,
            viewport->viewport_width_pt,
            viewport->viewport_height_pt
        )) {
        return TV_FOG_SDF_ERR_INVALID_ARG;
    }

    uint32_t grid_n = viewport->grid_size_px;
    if (grid_n == 0u) {
        grid_n = (viewport->zoom <= 11.5)
            ? TV_FOG_SDF_LOW_POWER_GRID_SIZE
            : TV_FOG_SDF_DEFAULT_GRID_SIZE;
    }
    if (grid_n < 64u || grid_n > TV_FOG_SDF_MAX_GRID_SIZE || !is_pow2_u32(grid_n) ||
        viewport->lod_override > TV_FOG_UNION_LOD_RES10) {
        return TV_FOG_SDF_ERR_INVALID_ARG;
    }

    try {
        const auto t0 = std::chrono::steady_clock::now();
        const double center_lat = clamp_lat(viewport->center_lat_deg);
        const double center_lon = normalize_lon(viewport->center_lon_deg);
        const double center_merc_y = lat_to_merc_norm(center_lat);
        const double cos_c = std::max(0.05, std::cos(center_lat * kDegToRad));
        const double circum_cos_c = kEarthCircumM * cos_c;
        const double world_size = 512.0 * std::exp2(viewport->zoom);
        const double ppm_c = world_size / circum_cos_c;
        const double cam_dist_m = (0.5 * viewport->viewport_height_pt / std::tan(0.5 * viewport->fov_rad)) / ppm_c;
        const double max_horizon_m = std::max(64.0, 3.5 * cam_dist_m);

        double proj_mat[16]{};
        if (viewport->has_near_clipped_proj != 0u) {
            std::memcpy(proj_mat, viewport->near_clipped_proj, sizeof(proj_mat));
        } else {
            build_analytical_near_clipped_proj(
                center_lat,
                center_lon,
                viewport->zoom,
                viewport->pitch_rad,
                viewport->bearing_rad,
                viewport->fov_rad,
                viewport->viewport_width_pt,
                viewport->viewport_height_pt,
                proj_mat
            );
        }

        LocalRayBasis64 center_basis{};
        if (!solve_anchor_local_ray_basis_f64(proj_mat, center_lat, center_lon, viewport->zoom, center_basis)) {
            build_analytical_near_clipped_proj(
                center_lat,
                center_lon,
                viewport->zoom,
                viewport->pitch_rad,
                viewport->bearing_rad,
                viewport->fov_rad,
                viewport->viewport_width_pt,
                viewport->viewport_height_pt,
                proj_mat
            );
            if (!solve_anchor_local_ray_basis_f64(proj_mat, center_lat, center_lon, viewport->zoom, center_basis)) {
                return TV_FOG_SDF_ERR_INVALID_ARG;
            }
        }

        // INVARIANT: Center the 1.6x overscan box on the projected frustum trapezoid to prevent horizon CLAMP_TO_EDGE walls.
        double min_e = 1.0e18;
        double max_e = -1.0e18;
        double min_n = 1.0e18;
        double max_n = -1.0e18;
        constexpr double kCornersNdc[4][2] = {{-1.0, -1.0}, {1.0, -1.0}, {1.0, 1.0}, {-1.0, 1.0}};
        for (const auto& ndc : kCornersNdc) {
            const double rx = center_basis.corner0[0] +
                              (ndc[0] + 1.0) * center_basis.step_x[0] +
                              (ndc[1] + 1.0) * center_basis.step_y[0];
            const double ry = center_basis.corner0[1] +
                              (ndc[0] + 1.0) * center_basis.step_x[1] +
                              (ndc[1] + 1.0) * center_basis.step_y[1];
            const double rz = center_basis.corner0[2] +
                              (ndc[0] + 1.0) * center_basis.step_x[2] +
                              (ndc[1] + 1.0) * center_basis.step_y[2];
            const double len_xy = std::max(1.0e-9, std::hypot(rx, ry));
            double hit_e = center_basis.origin[0];
            double hit_n = center_basis.origin[1];
            if (rz < -1.0e-6 && center_basis.origin[2] > 0.0) {
                const double t_g = -center_basis.origin[2] / rz;
                const double t_cap = max_horizon_m / len_xy;
                const double t_eff = std::min(t_g, t_cap);
                hit_e += t_eff * rx;
                hit_n += t_eff * ry;
            } else {
                const double scale = max_horizon_m / len_xy;
                hit_e += scale * rx;
                hit_n += scale * ry;
            }
            min_e = std::min(min_e, hit_e);
            max_e = std::max(max_e, hit_e);
            min_n = std::min(min_n, hit_n);
            max_n = std::max(max_n, hit_n);
        }

        if (viewport->has_explicit_frustum_bbox != 0u &&
            std::isfinite(viewport->frustum_min_lat_deg) &&
            std::isfinite(viewport->frustum_max_lat_deg) &&
            std::isfinite(viewport->frustum_min_lon_deg) &&
            std::isfinite(viewport->frustum_max_lon_deg) &&
            viewport->frustum_min_lat_deg <= viewport->frustum_max_lat_deg) {
            const double lats[2] = {viewport->frustum_min_lat_deg, viewport->frustum_max_lat_deg};
            const double lons[2] = {viewport->frustum_min_lon_deg, viewport->frustum_max_lon_deg};
            for (double la : lats) {
                for (double lo : lons) {
                    double be = 0.0;
                    double bn = 0.0;
                    geo_to_anchor_local_m(la, lo, center_merc_y, center_lon, circum_cos_c, be, bn);
                    min_e = std::min(min_e, be);
                    max_e = std::max(max_e, be);
                    min_n = std::min(min_n, bn);
                    max_n = std::max(max_n, bn);
                }
            }
        }

        const double mid_e = 0.5 * (min_e + max_e);
        const double mid_n = 0.5 * (min_n + max_n);
        const double anchor_lon = normalize_lon(center_lon + (mid_e / circum_cos_c) * 360.0);
        const double anchor_merc_y = std::clamp(center_merc_y - mid_n / circum_cos_c, 1.0e-6, 1.0 - 1.0e-6);
        const double anchor_lat = merc_norm_to_lat(anchor_merc_y);
        const double cos_a = std::max(0.05, std::cos(anchor_lat * kDegToRad));
        const double circum_cos_a = kEarthCircumM * cos_a;

        const double scale_ca = cos_a / cos_c;
        const double span_e = (max_e - min_e) * scale_ca;
        const double span_n = (max_n - min_n) * scale_ca;
        const double overscan = (std::isfinite(viewport->overscan_factor) && viewport->overscan_factor > 0.0)
            ? std::clamp(viewport->overscan_factor, 1.05, 4.0)
            : 1.6;
        const double w_dissolve = tv_fog_volumetric_dissolve_width_meters(viewport->zoom);
        const double box_m = std::clamp(
            std::max({span_e, span_n, 32.0}) * overscan + 2.0 * w_dissolve,
            64.0,
            2500000.0
        );
        const bool exact = traverse::fog::detail::union_uses_exact_cells(union_handle);
        const auto input_lod = traverse::fog::detail::union_input_lod(union_handle);
        if (input_lod && viewport->lod_override && input_lod != viewport->lod_override) return TV_FOG_SDF_NEEDS_EXACT_M0;
        auto lod = input_lod ? input_lod : traverse::fog::detail::union_sdf_lod(union_handle, viewport->zoom, viewport->lod_override);
        if (viewport->lod_override == TV_FOG_UNION_LOD_AUTO && (!exact || input_lod < TV_FOG_UNION_LOD_RES10)) {
            const auto max_size = viewport->grid_size_px ? grid_n : TV_FOG_SDF_MAX_GRID_SIZE;
            while (!exact && lod > TV_FOG_UNION_LOD_RES7 &&
                   box_m / max_size > traverse::fog::detail::lattice_inradius_merc(lod) * cos_a) {
                --lod;
            }
            while (grid_n < max_size && box_m / grid_n > traverse::fog::detail::lattice_inradius_merc(lod) * cos_a) {
                grid_n *= 2;
            }
        }
        const double mpt = box_m / static_cast<double>(grid_n);
        const double inv_mpt = 1.0 / mpt;
        const double subtexel_guard_m = 0.35 * mpt;

        const double half_dy_norm = (0.5 * box_m) / circum_cos_a;
        const double max_lat_deg = merc_norm_to_lat(anchor_merc_y - half_dy_norm);
        const double min_lat_deg = merc_norm_to_lat(anchor_merc_y + half_dy_norm);
        const double half_dlon_deg = ((0.5 * box_m) / circum_cos_a) * 360.0;
        const double min_lon_deg = (half_dlon_deg >= 179.9) ? -180.0 : normalize_lon(anchor_lon - half_dlon_deg);
        const double max_lon_deg = (half_dlon_deg >= 179.9) ? 180.0 : normalize_lon(anchor_lon + half_dlon_deg);

        tv_fog_union_query_t u_query{};
        u_query.min_lat = min_lat_deg;
        u_query.max_lat = max_lat_deg;
        u_query.min_lon = min_lon_deg;
        u_query.max_lon = max_lon_deg;
        u_query.zoom = viewport->zoom;
        u_query.lod_override = lod;
        u_query.emit_geojson = 0u;

        tv_fog_union_view_t u_view{};
        const tv_fog_status_t u_st = traverse::fog::detail::union_build_sharp_rings_for_sdf(
            union_handle,
            &u_query,
            w_dissolve + 4.0 * mpt,
            &u_view
        );
        if (u_st == TV_FOG_ERR_OUT_OF_MEMORY) {
            return TV_FOG_SDF_ERR_OUT_OF_MEMORY;
        }
        if (u_st != TV_FOG_OK) {
            return TV_FOG_SDF_ERR_INVALID_ARG;
        }

        const auto w = static_cast<int32_t>(grid_n);
        const auto h = static_cast<int32_t>(grid_n);
        const int32_t pad = std::clamp<int32_t>(
            static_cast<int32_t>(std::ceil(w_dissolve * inv_mpt)) + 2,
            4,
            48
        );
        const int32_t pw = w + 2 * pad;
        const int32_t ph = h + 2 * pad;
        const size_t total_vis = static_cast<size_t>(w) * static_cast<size_t>(h);
        const size_t total_pad = static_cast<size_t>(pw) * static_cast<size_t>(ph);

        const double inradius = cos_a * traverse::fog::detail::union_exact_inradius_merc(union_handle);
        if (subtexel_guard_m >= kSdfClampMeters || (!paired && u_view.ring_count && inradius < mpt))
            return TV_FOG_SDF_NEEDS_EXACT_M0;
        session->r16f_texels.resize(total_vis);

        if (u_view.ring_count == 0u) {
            const uint16_t pos_inf_h = encode_f16(kSdfClampMeters);
            std::fill(session->r16f_texels.begin(), session->r16f_texels.end(), pos_inf_h);
        } else {
            if (!u_view.coords_lat_lon || !u_view.ring_start_indices || !u_view.ring_point_counts ||
                !u_view.ring_kinds || u_view.total_coord_pairs > session->max_coord_pairs() ||
                u_view.ring_count > u_view.total_coord_pairs / 3u)
                return TV_FOG_SDF_ERR_INVALID_ARG;
            session->row_parity.assign(static_cast<size_t>(h), 0u);
            session->diff_parity.assign(total_vis, 0u);
            session->inside_mask.resize(total_vis);
            session->best_d2.assign(total_pad, kInfDistSq);
            session->site_x.assign(total_pad, kNoSiteCoord);
            session->site_y.resize(total_pad);

            const double half_w_off = 0.5 * static_cast<double>(w) - 0.5;
            const double half_h_off = 0.5 * static_cast<double>(h) - 0.5;
            size_t seeded_cells = 0u;
            double min_global_d2_grid = 1.0e30;
            const double grid_cx = 0.5 * static_cast<double>(w - 1);
            const double grid_cy = 0.5 * static_cast<double>(h - 1);
            // Oblique H3 edges can lose their closest site in the column pass. Seed the visible dissolve band directly.
            const int32_t band = traverse::fog::detail::union_uses_exact_cells(union_handle)
                ? std::max(2, static_cast<int32_t>(std::ceil(w_dissolve * inv_mpt)) + 1)
                : 2;

            for (uint32_t r = 0u; r < u_view.ring_count; ++r) {
                const uint32_t start = u_view.ring_start_indices[r];
                const uint32_t count = u_view.ring_point_counts[r];
                if (count < 3u || start > u_view.total_coord_pairs || count > u_view.total_coord_pairs - start ||
                    count > session->ring_pts.max_size())
                    return TV_FOG_SDF_ERR_INVALID_ARG;
                session->ring_pts.resize(count);
                const double lon0 = u_view.coords_lat_lon[static_cast<size_t>(start) * 2u + 1u];
                const double delta0 = wrap_lon_delta(normalize_lon(lon0) - anchor_lon);
                for (uint32_t i = 0u; i < count; ++i) {
                    const double lat = u_view.coords_lat_lon[(static_cast<size_t>(start) + i) * 2u + 0u];
                    const double lon = u_view.coords_lat_lon[(static_cast<size_t>(start) + i) * 2u + 1u];
                    // Pick the nearest copy once per ring so a distant polygon cannot span the camera's antipode.
                    const double em = ((delta0 + (lon - lon0)) / 360.0) * circum_cos_a;
                    const double nm = -(lat_to_merc_norm(lat) - anchor_merc_y) * circum_cos_a;
                    session->ring_pts[i] = GridPt2{em * inv_mpt + half_w_off, -nm * inv_mpt + half_h_off};
                }
                const bool closed =
                    std::abs(session->ring_pts.front().x - session->ring_pts.back().x) < 1.0e-9 &&
                    std::abs(session->ring_pts.front().y - session->ring_pts.back().y) < 1.0e-9;
                const size_t vert_count = closed ? (static_cast<size_t>(count) - 1u) : static_cast<size_t>(count);
                if (vert_count < 3u) return TV_FOG_SDF_ERR_INVALID_ARG;
                if (!paired) {
                    if (u_view.ring_kinds[r] != TV_FOG_RING_REVEALED_HOLE) return TV_FOG_SDF_NEEDS_EXACT_M0;
                    for (size_t i = 0; i < vert_count; ++i) {
                        const auto a = session->ring_pts[i], b = session->ring_pts[(i + 1) % vert_count];
                        const auto c = session->ring_pts[(i + 2) % vert_count];
                        // Grid Y points south. A left turn in texture space is a reflex ground corner.
                        if ((b.x - a.x) * (c.y - b.y) > (b.y - a.y) * (c.x - b.x))
                            return TV_FOG_SDF_NEEDS_EXACT_M0;
                    }
                }

                for (size_t i = 0u; i < vert_count; ++i) {
                    const GridPt2 a = session->ring_pts[i];
                    const GridPt2 b = session->ring_pts[(i + 1u == vert_count) ? 0u : (i + 1u)];

                    const double ymin = std::min(a.y, b.y);
                    const double ymax = std::max(a.y, b.y);
                    if (ymin < ymax) {
                        const int32_t ry0 = std::max<int32_t>(0, static_cast<int32_t>(std::ceil(ymin)));
                        const int32_t ry1 = std::min<int32_t>(h - 1, static_cast<int32_t>(std::ceil(ymax)) - 1);
                        if (ry0 <= ry1) {
                            const double slope_x = (b.x - a.x) / (b.y - a.y);
                            for (int32_t ry = ry0; ry <= ry1; ++ry) {
                                const double x_int = a.x + (static_cast<double>(ry) - a.y) * slope_x;
                                const int32_t ix_flip = static_cast<int32_t>(std::floor(x_int)) + 1;
                                if (ix_flip <= 0) {
                                    session->row_parity[static_cast<size_t>(ry)] ^= 1u;
                                } else if (ix_flip < w) {
                                    session->diff_parity[static_cast<size_t>(ry) * static_cast<size_t>(w) +
                                                         static_cast<size_t>(ix_flip)] ^= 1u;
                                }
                            }
                        }
                    }

                    const double pax = a.x + static_cast<double>(pad);
                    const double pay = a.y + static_cast<double>(pad);
                    const double pbx = b.x + static_cast<double>(pad);
                    const double pby = b.y + static_cast<double>(pad);
                    const double sdx = pbx - pax;
                    const double sdy = pby - pay;
                    const double len_sq = sdx * sdx + sdy * sdy;

                    {
                        const double t_c = (len_sq > 1.0e-12)
                            ? std::clamp(((grid_cx - a.x) * sdx + (grid_cy - a.y) * sdy) / len_sq, 0.0, 1.0)
                            : 0.0;
                        const double dx_c = grid_cx - (a.x + t_c * sdx);
                        const double dy_c = grid_cy - (a.y + t_c * sdy);
                        min_global_d2_grid = std::min(min_global_d2_grid, dx_c * dx_c + dy_c * dy_c);
                    }

                    if (std::max(pax, pbx) < -band - 0.5 || std::min(pax, pbx) > pw + band - 0.5 ||
                        std::max(pay, pby) < -band - 0.5 || std::min(pay, pby) > ph + band - 0.5) {
                        continue;
                    }

                    const int32_t py_lo = std::max<int32_t>(0, static_cast<int32_t>(std::floor(std::min(pay, pby))) - band);
                    const int32_t py_hi = std::min<int32_t>(ph - 1, static_cast<int32_t>(std::ceil(std::max(pay, pby))) + band);
                    const double inv_len_sq = (len_sq > 1.0e-12) ? (1.0 / len_sq) : 0.0;

                    for (int32_t py = py_lo; py <= py_hi; ++py) {
                        const auto fpy = static_cast<double>(py);
                        double x_band_lo = std::min(pax, pbx);
                        double x_band_hi = std::max(pax, pbx);
                        if (std::abs(sdy) > 1.0e-6) {
                            const double t_a = std::clamp((fpy - (band + 0.2) - pay) / sdy, 0.0, 1.0);
                            const double t_b = std::clamp((fpy + (band + 0.2) - pay) / sdy, 0.0, 1.0);
                            const double xa = pax + t_a * sdx;
                            const double xb = pax + t_b * sdx;
                            x_band_lo = std::min(xa, xb);
                            x_band_hi = std::max(xa, xb);
                        }
                        const int32_t px_lo = std::max<int32_t>(0, static_cast<int32_t>(std::floor(x_band_lo)) - band);
                        const int32_t px_hi = std::min<int32_t>(pw - 1, static_cast<int32_t>(std::ceil(x_band_hi)) + band);
                        const size_t row_off = static_cast<size_t>(py) * static_cast<size_t>(pw);

                        for (int32_t px = px_lo; px <= px_hi; ++px) {
                            const auto fpx = static_cast<double>(px);
                            const double t = (inv_len_sq > 0.0)
                                ? std::clamp(((fpx - pax) * sdx + (fpy - pay) * sdy) * inv_len_sq, 0.0, 1.0)
                                : 0.0;
                            const auto sx = static_cast<float>(pax + t * sdx);
                            const auto sy = static_cast<float>(pay + t * sdy);
                            const float ox = static_cast<float>(px) - sx;
                            const float oy = static_cast<float>(py) - sy;
                            const float d2 = ox * ox + oy * oy;
                            const size_t idx = row_off + static_cast<size_t>(px);
                            if (d2 < session->best_d2[idx]) {
                                if (session->best_d2[idx] >= kInfDistSq * 0.5f) {
                                    ++seeded_cells;
                                }
                                session->best_d2[idx] = d2;
                                session->site_x[idx] = sx;
                                session->site_y[idx] = sy;
                            }
                        }
                    }
                }
            }

            for (int32_t y = 0; y < h; ++y) {
                uint8_t p = session->row_parity[static_cast<size_t>(y)];
                const size_t row_off = static_cast<size_t>(y) * static_cast<size_t>(w);
                for (int32_t x = 0; x < w; ++x) {
                    p ^= session->diff_parity[row_off + static_cast<size_t>(x)];
                    session->inside_mask[row_off + static_cast<size_t>(x)] = p;
                }
            }

            if (seeded_cells == 0u) {
                const float far_m = std::min(
                    kSdfClampMeters,
                    static_cast<float>(std::max(w_dissolve * 2.0, (std::sqrt(min_global_d2_grid) - 0.71 * grid_n) * mpt))
                );
                const uint16_t neg_h = encode_f16(-far_m);
                const uint16_t pos_h = encode_f16(+far_m);
                for (size_t i = 0u; i < total_vis; ++i) {
                    session->r16f_texels[i] = (session->inside_mask[i] != 0u) ? neg_h : pos_h;
                }
            } else {
                session->col_sx.resize(static_cast<size_t>(pw) * static_cast<size_t>(h));
                session->col_sy.resize(session->col_sx.size());
                const size_t max_dim = static_cast<size_t>(std::max(pw, ph));
                session->cands.reserve(max_dim);
                session->env.resize(max_dim + 1u);
                session->env_z.resize(max_dim + 2u);

                // Every nonempty column covers all visible rows. Preserve its true site coordinates in the packed prefix.
                size_t columns = 0;
                for (int32_t px = 0; px < pw; ++px) {
                    session->cands.clear();
                    const auto fpx = static_cast<float>(px);
                    for (int32_t py = 0; py < ph; ++py) {
                        const size_t idx = static_cast<size_t>(py) * static_cast<size_t>(pw) + static_cast<size_t>(px);
                        const float sx = session->site_x[idx];
                        if (sx < kNoSiteCoord * 0.5f) {
                            const float sy = session->site_y[idx];
                            const float dx = fpx - sx;
                            session->cands.push_back(ParabolaSite{sy, dx * dx, sx, sy});
                        }
                    }
                    const size_t m = tv_fog_sdf_session_t::build_lower_envelope(
                        session->cands, session->env, session->env_z
                    );
                    if (m == 0u) {
                        continue;
                    }
                    size_t k = 0u;
                    for (int32_t py = pad; py < pad + h; ++py) {
                        const auto fpy = static_cast<float>(py);
                        while (k + 1u < m && session->env_z[k + 1u] < fpy) {
                            ++k;
                        }
                        const size_t idx = static_cast<size_t>(py - pad) * static_cast<size_t>(pw) + columns;
                        session->col_sx[idx] = session->env[k].sx;
                        session->col_sy[idx] = session->env[k].sy;
                    }
                    ++columns;
                }

                const auto f_mpt = static_cast<float>(mpt);
                for (int32_t y = 0; y < h; ++y) {
                    const int32_t py = y + pad;
                    const auto fpy = static_cast<float>(py);
                    const size_t pad_row = static_cast<size_t>(py) * static_cast<size_t>(pw);
                    session->cands.clear();
                    const size_t row = static_cast<size_t>(y) * static_cast<size_t>(pw);
                    for (size_t column = 0; column < columns; ++column) {
                        const float sx = session->col_sx[row + column];
                        const float sy = session->col_sy[row + column];
                        const float dy = fpy - sy;
                        session->cands.push_back(ParabolaSite{sx, dy * dy, sx, sy});
                    }
                    const size_t m = tv_fog_sdf_session_t::build_lower_envelope(
                        session->cands, session->env, session->env_z
                    );
                    const size_t vis_row = static_cast<size_t>(y) * static_cast<size_t>(w);
                    if (m == 0u) {
                        for (int32_t x = 0; x < w; ++x) {
                            const float s = (session->inside_mask[vis_row + static_cast<size_t>(x)] != 0u)
                                ? -kSdfClampMeters
                                : +kSdfClampMeters;
                            session->r16f_texels[vis_row + static_cast<size_t>(x)] = encode_f16(s);
                        }
                        continue;
                    }
                    size_t k = 0u;
                    for (int32_t x = 0; x < w; ++x) {
                        const int32_t px = x + pad;
                        const auto fpx = static_cast<float>(px);
                        while (k + 1u < m && session->env_z[k + 1u] < fpx) {
                            ++k;
                        }
                        const float dx = fpx - session->env[k].sx;
                        const float dy = fpy - session->env[k].sy;
                        const float env_d2 = dx * dx + dy * dy;
                        const float seed_d2 = session->best_d2[pad_row + static_cast<size_t>(px)];
                        const float d_meters = std::sqrt(std::min(env_d2, seed_d2)) * f_mpt;
                        const float signed_m =
                            (session->inside_mask[vis_row + static_cast<size_t>(x)] != 0u)
                                ? -d_meters
                                : +d_meters;
                        session->r16f_texels[vis_row + static_cast<size_t>(x)] =
                            encode_f16(std::clamp(signed_m, -kSdfClampMeters, kSdfClampMeters));
                    }
                }
            }
        }

        session->meta.anchor_lat_deg = anchor_lat;
        session->meta.anchor_lon_deg = anchor_lon;
        session->meta.width_meters = box_m;
        session->meta.height_meters = box_m;
        session->meta.meters_per_texel = mpt;
        session->meta.dissolve_width_meters = w_dissolve;
        session->meta.subtexel_guard_meters = subtexel_guard_m;
        session->meta.min_lat_deg = min_lat_deg;
        session->meta.max_lat_deg = max_lat_deg;
        session->meta.min_lon_deg = min_lon_deg;
        session->meta.max_lon_deg = max_lon_deg;
        session->meta.width_px = grid_n;
        session->meta.height_px = grid_n;
        session->meta.resolved_lod = u_view.resolved_lod;
        session->meta.source_ring_count = u_view.ring_count;
        if (paired && !session->copy_rings(u_view)) return TV_FOG_SDF_ERR_INVALID_ARG;
        if (traverse::fog::detail::union_mask(union_handle).empty()) session->unclamped.clear();
        else session->unclamped = session->r16f_texels;
        if (session->protect(union_handle, session->r16f_texels.data(), 0, 0, w, h) && !paired)
            return TV_FOG_SDF_NEEDS_EXACT_M0;
        const auto t1 = std::chrono::steady_clock::now();
        session->meta.generation_id = session->next_generation++;
        session->meta.build_time_us = static_cast<uint64_t>(
            std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count()
        );
        session->paired = paired;
        session->source = source;
        session->geometry_revision = source->geometry.load();
        session->mask_revision = source->mask.load();
        session->has_geometry = u_view.ring_count != 0u;
        session->fill_view(out_view);
        return TV_FOG_SDF_OK;
    } catch (const std::bad_alloc&) {
        return TV_FOG_SDF_ERR_OUT_OF_MEMORY;
    }
}

TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_build_viewport_r16f(
    tv_fog_sdf_session_t* session, tv_fog_union_t* source, const tv_fog_sdf_viewport_params_t* vp,
    tv_fog_sdf_view_t* out
) {
    return build_viewport(session, source, vp, out, false);
}

TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_build_paired_viewport_r16f(
    tv_fog_sdf_session_t* session, tv_fog_union_t* source, const tv_fog_sdf_viewport_params_t* vp,
    tv_fog_sdf_paired_view_t* out
) {
    if (out) *out = {};
    const auto status = build_viewport(session, source, vp, out ? &out->aux_sdf : nullptr, true);
    if (!out) return TV_FOG_SDF_ERR_INVALID_ARG;
    if (status == TV_FOG_SDF_OK) session->fill_pair(*out);
    return status;
}

TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_current_paired_view(
    const tv_fog_sdf_session_t* session, tv_fog_sdf_paired_view_t* out
) {
    if (out) *out = {};
    if (!session || !out || !session->paired || !session->is_current()) return TV_FOG_SDF_ERR_INVALID_ARG;
    session->fill_pair(*out);
    return TV_FOG_SDF_OK;
}

static tv_fog_sdf_status_t patch_hex(
    tv_fog_sdf_session_t* session,
    const tv_fog_union_t* union_handle,
    double center_lat_deg,
    double center_lon_deg,
    const double* opt_vertex_lats_deg,
    const double* opt_vertex_lons_deg,
    uint32_t opt_vertex_count,
    tv_fog_sdf_dirty_rect_t* out_dirty_rect,
    tv_fog_sdf_view_t* out_view, bool paired
) {
    if (out_dirty_rect) *out_dirty_rect = tv_fog_sdf_dirty_rect_t{};
    if (out_view) *out_view = tv_fog_sdf_view_t{};
    if (!session) return TV_FOG_SDF_ERR_INVALID_ARG;
    if (!union_handle || !session->is_current(union_handle)) {
        session->source.reset();
        return union_handle && out_dirty_rect && out_view ? TV_FOG_SDF_NEEDS_FULL_REBUILD : TV_FOG_SDF_ERR_INVALID_ARG;
    }
    const auto source = session->source;
    session->source.reset();
    if (!out_dirty_rect || !out_view) return TV_FOG_SDF_ERR_INVALID_ARG;
    if (session->paired != paired) return TV_FOG_SDF_NEEDS_EXACT_M0;

    if (!std::isfinite(center_lat_deg) || !std::isfinite(center_lon_deg) ||
        std::abs(center_lat_deg) > 90.0 || std::abs(center_lon_deg) > 180.0) {
        return TV_FOG_SDF_ERR_INVALID_ARG;
    }
    if (opt_vertex_count != 0u &&
        (opt_vertex_count < 3u || opt_vertex_count > 16u ||
         opt_vertex_lats_deg == nullptr || opt_vertex_lons_deg == nullptr)) {
        return TV_FOG_SDF_ERR_INVALID_ARG;
    }
    if (opt_vertex_count == 0u && (opt_vertex_lats_deg || opt_vertex_lons_deg)) return TV_FOG_SDF_ERR_INVALID_ARG;
    if (paired && !opt_vertex_count) return TV_FOG_SDF_NEEDS_EXACT_M0;
    for (uint32_t i = 0; i < opt_vertex_count; ++i) {
        if (!std::isfinite(opt_vertex_lats_deg[i]) || std::abs(opt_vertex_lats_deg[i]) > 90.0 ||
            !std::isfinite(opt_vertex_lons_deg[i]) || std::abs(opt_vertex_lons_deg[i]) > 360.0) {
            return TV_FOG_SDF_ERR_INVALID_ARG;
        }
    }
    const auto rebuild = [&]() noexcept {
        session->source.reset();
        return TV_FOG_SDF_NEEDS_FULL_REBUILD;
    };
    const auto no_op = [&]() noexcept {
        session->source = source;
        return TV_FOG_SDF_NO_OP;
    };

    // INVARIANT: ADR-003 Privacy Zone coordinates must never punch holes in the live SDF texture.
    if (traverse::fog::detail::union_is_privacy_excluded(
            union_handle, session->meta.resolved_lod, center_lat_deg, center_lon_deg,
            opt_vertex_lats_deg, opt_vertex_lons_deg, opt_vertex_count)) {
        return no_op();
    }
    if (opt_vertex_count == 0u) return TV_FOG_SDF_NEEDS_EXACT_M0;
    if (session->meta.resolved_lod != TV_FOG_UNION_LOD_RES10) return rebuild();

    try {
        const auto t0 = std::chrono::steady_clock::now();
        const double anchor_merc_y = lat_to_merc_norm(session->meta.anchor_lat_deg);
        const double cos_a = std::max(0.05, std::cos(session->meta.anchor_lat_deg * kDegToRad));
        const double circum_cos_a = kEarthCircumM * cos_a;

        double ce = 0.0;
        double cn = 0.0;
        geo_to_anchor_local_m(
            center_lat_deg,
            center_lon_deg,
            anchor_merc_y,
            session->meta.anchor_lon_deg,
            circum_cos_a,
            ce,
            cn
        );

        session->patch_outer_segs.clear();
        double r_hex_m = 1.0;

        {
            std::array<GridPt2, 16> poly{};
            for (uint32_t i = 0u; i < opt_vertex_count; ++i) {
                double ve = 0.0;
                double vn = 0.0;
                geo_to_anchor_local_m(
                    opt_vertex_lats_deg[i],
                    opt_vertex_lons_deg[i],
                    anchor_merc_y,
                    session->meta.anchor_lon_deg,
                    circum_cos_a,
                    ve,
                    vn
                );
                poly[i] = GridPt2{ve, vn};
                r_hex_m = std::max(r_hex_m, std::hypot(ve - ce, vn - cn));
            }
            session->patch_outer_segs.reserve(opt_vertex_count);
            for (uint32_t i = 0u, j = opt_vertex_count - 1u; i < opt_vertex_count; j = i++) {
                session->patch_outer_segs.push_back(GridSeg2{poly[j], poly[i]});
            }
        }

        const double mpt = session->meta.meters_per_texel;
        double orientation = 0.;
        for (size_t i = 0; i < session->patch_outer_segs.size(); ++i) {
            const auto& seg = session->patch_outer_segs[i];
            const auto& next = session->patch_outer_segs[(i + 1) % opt_vertex_count];
            const double turn = (seg.b.x - seg.a.x) * (next.b.y - seg.b.y) -
                                (seg.b.y - seg.a.y) * (next.b.x - seg.b.x);
            if (turn * orientation < 0.) return rebuild();
            if (turn != 0.) orientation = turn;
        }
        if (orientation == 0.) return TV_FOG_SDF_ERR_INVALID_ARG;
        {
            GridPt2 centroid{};
            for (const auto& seg : session->patch_outer_segs) {
                centroid.x += seg.a.x / opt_vertex_count;
                centroid.y += seg.a.y / opt_vertex_count;
            }
            for (const auto& seg : session->patch_outer_segs) {
                const double dx = seg.b.x - seg.a.x, dy = seg.b.y - seg.a.y;
                const double x = centroid.x - seg.a.x, y = centroid.y - seg.a.y;
                const double len2 = dx * dx + dy * dy;
                const double t = len2 > 0 ? std::clamp((x * dx + y * dy) / len2, 0., 1.) : 0.;
                if (std::hypot(x - t * dx, y - t * dy) < mpt) return rebuild();
            }
        }
        const double w_dissolve = session->meta.dissolve_width_meters;
        // INVARIANT: Reject patches > 192 texels wide BEFORE viewport clamping so z18.5..z20 never truncates a hex.
        const auto r_tex = static_cast<int32_t>(std::ceil((r_hex_m + w_dissolve + 2.0 * mpt) / mpt));
        if (r_tex <= 0 || (2 * r_tex + 1) > static_cast<int32_t>(TV_FOG_SDF_MAX_PATCH_DIAMETER_TEXELS)) {
            return rebuild();
        }

        const auto w = static_cast<int32_t>(session->meta.width_px);
        const auto h = static_cast<int32_t>(session->meta.height_px);
        const auto cx = static_cast<int32_t>(std::llround(ce / mpt + 0.5 * static_cast<double>(w) - 0.5));
        const auto cy = static_cast<int32_t>(std::llround(-cn / mpt + 0.5 * static_cast<double>(h) - 0.5));

        const int32_t x0 = std::max<int32_t>(0, cx - r_tex);
        const int32_t x1 = std::min<int32_t>(w - 1, cx + r_tex);
        const int32_t y0 = std::max<int32_t>(0, cy - r_tex);
        const int32_t y1 = std::min<int32_t>(h - 1, cy + r_tex);
        if (x0 > x1 || y0 > y1) {
            return no_op();
        }

        const double half_w = 0.5 * static_cast<double>(w);
        const double half_h = 0.5 * static_cast<double>(h);

        const auto patch_distance = [&](int32_t x, int32_t y) noexcept {
            const double te = ((static_cast<double>(x) + 0.5) - half_w) * mpt;
            const double tn = (half_h - (static_cast<double>(y) + 0.5)) * mpt;
            bool inside = false;
            double min_d2 = 1.0e30;
            for (const GridSeg2& seg : session->patch_outer_segs) {
                const GridPt2 a = seg.a;
                const GridPt2 b = seg.b;
                if ((a.y > tn) != (b.y > tn)) {
                    const double x_int = a.x + (tn - a.y) * (b.x - a.x) / (b.y - a.y);
                    if (te < x_int) {
                        inside = !inside;
                    }
                }
                const double sdx = b.x - a.x;
                const double sdy = b.y - a.y;
                const double len_sq = sdx * sdx + sdy * sdy;
                const double t = (len_sq > 1.0e-12)
                    ? std::clamp(((te - a.x) * sdx + (tn - a.y) * sdy) / len_sq, 0.0, 1.0)
                    : 0.0;
                const double ox = te - (a.x + t * sdx);
                const double oy = tn - (a.y + t * sdy);
                min_d2 = std::min(min_d2, ox * ox + oy * oy);
            }
            return static_cast<float>((inside ? -1.0 : 1.0) * std::sqrt(min_d2));
        };

        // min(d_old, d_hex) is a union SDF only for disjoint interiors with no shared edges.
        const auto& previous = session->unclamped.empty() ? session->r16f_texels : session->unclamped;
        if (session->has_geometry) {
            const auto radius = static_cast<int32_t>(std::ceil(r_hex_m / mpt));
            if (cx - radius < 0 || cy - radius < 0 || cx + radius >= w || cy + radius >= h) {
                return rebuild();
            }
            // Any contact has a texel center within sqrt(0.5) texels, even on a subtexel corner.
            for (int32_t y = cy - radius; y <= cy + radius; ++y) {
                const size_t row = static_cast<size_t>(y) * static_cast<size_t>(w);
                for (int32_t x = cx - radius; x <= cx + radius; ++x) {
                    if (decode_f16(previous[row + static_cast<size_t>(x)]) <= mpt &&
                        patch_distance(x, y) <= mpt) {
                        return rebuild();
                    }
                }
            }
        }

        const int rect_w = x1 - x0 + 1, rect_h = y1 - y0 + 1;
        const size_t stride = static_cast<size_t>(rect_w);
        const size_t rect_size = stride * static_cast<size_t>(rect_h);
        const bool masked = !session->unclamped.empty();
        session->patch_texels.resize(masked ? 2 * rect_size : rect_size);
        for (int32_t y = y0; y <= y1; ++y) {
            const size_t row_off = static_cast<size_t>(y) * static_cast<size_t>(w);
            for (int32_t x = x0; x <= x1; ++x) {
                const float d_poly = patch_distance(x, y);
                const auto old = previous[row_off + static_cast<size_t>(x)];
                const size_t idx = static_cast<size_t>(y - y0) * stride + static_cast<size_t>(x - x0);
                session->patch_texels[idx] = d_poly < decode_f16(old)
                    ? encode_f16(std::clamp(d_poly, -kSdfClampMeters, kSdfClampMeters)) : old;
            }
        }
        auto* patch = session->patch_texels.data();
        if (masked) {
            std::copy_n(patch, rect_size, patch + rect_size);
            if (session->protect(union_handle, patch, x0, y0, rect_w, rect_h) && !paired)
                return TV_FOG_SDF_NEEDS_EXACT_M0;
        }
        if (paired) {
            const size_t start = session->coordinates.size() / 2;
            const size_t added = static_cast<size_t>(opt_vertex_count) + 1;
            const size_t limit = session->max_coord_pairs();
            if (start > limit || added > limit - start) return TV_FOG_SDF_ERR_INVALID_ARG;
            session->coordinates.reserve(2 * (start + added));
            session->starts.reserve(session->starts.size() + 1);
            session->counts.reserve(session->counts.size() + 1);
            session->kinds.reserve(session->kinds.size() + 1);
            const double base_lon = normalize_lon(opt_vertex_lons_deg[0]);
            for (uint32_t k = 0; k <= opt_vertex_count; ++k) {
                const auto j = (orientation > 0. ? k : opt_vertex_count - k) % opt_vertex_count;
                session->coordinates.push_back(opt_vertex_lats_deg[j]);
                session->coordinates.push_back(base_lon + wrap_lon_delta(normalize_lon(opt_vertex_lons_deg[j]) - base_lon));
            }
            session->starts.push_back(static_cast<uint32_t>(start));
            session->counts.push_back(opt_vertex_count + 1);
            session->kinds.push_back(TV_FOG_RING_REVEALED_HOLE);
            session->meta.source_ring_count = static_cast<uint32_t>(session->starts.size());
        }
        for (int y = y0; y <= y1; ++y) {
            const auto dst = static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x0);
            const auto* src = patch + static_cast<size_t>(y - y0) * stride;
            std::copy_n(src, stride, session->r16f_texels.data() + dst);
            if (masked) std::copy_n(src + rect_size, stride, session->unclamped.data() + dst);
        }

        const auto t1 = std::chrono::steady_clock::now();
        session->source = source;
        session->has_geometry = true;
        session->meta.generation_id = session->next_generation++;
        out_dirty_rect->x0 = static_cast<uint32_t>(x0);
        out_dirty_rect->y0 = static_cast<uint32_t>(y0);
        out_dirty_rect->width = static_cast<uint32_t>(x1 - x0 + 1);
        out_dirty_rect->height = static_cast<uint32_t>(y1 - y0 + 1);
        out_dirty_rect->patch_time_us = static_cast<uint64_t>(
            std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count()
        );
        session->fill_view(out_view);
        return TV_FOG_SDF_OK;
    } catch (const std::bad_alloc&) {
        return TV_FOG_SDF_ERR_OUT_OF_MEMORY;
    }
}

TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_patch_unlocked_hex_r16f(
    tv_fog_sdf_session_t* session, const tv_fog_union_t* source, double lat, double lon,
    const double* lats, const double* lons, uint32_t count, tv_fog_sdf_dirty_rect_t* rect, tv_fog_sdf_view_t* out
) {
    return patch_hex(session, source, lat, lon, lats, lons, count, rect, out, false);
}

TV_FOG_API tv_fog_sdf_status_t tv_fog_sdf_patch_paired_hex_r16f(
    tv_fog_sdf_session_t* session, const tv_fog_union_t* source, double lat, double lon,
    const double* lats, const double* lons, uint32_t count, tv_fog_sdf_dirty_rect_t* rect, tv_fog_sdf_paired_view_t* out
) {
    if (out) *out = {};
    const auto status = patch_hex(session, source, lat, lon, lats, lons, count, rect, out ? &out->aux_sdf : nullptr, true);
    if (!out) return TV_FOG_SDF_ERR_INVALID_ARG;
    if (status == TV_FOG_SDF_OK) session->fill_pair(*out);
    return status;
}

TV_FOG_API void tv_fog_volumetric_theme_init_default(
    uint32_t palette,
    tv_fog_volumetric_theme_t* out_theme
) {
    if (out_theme == nullptr) {
        return;
    }
    *out_theme = tv_fog_volumetric_theme_t{};
    out_theme->clearing_threshold = 0.34f;
    out_theme->clearing_softness = 0.30f;
    out_theme->trough_alpha_floor = 0.22f;
    out_theme->deck_base_height_m = 58.0f;
    out_theme->deck_top_height_m = 90.0f;
    out_theme->sigma_extinction = 0.048f;
    out_theme->light_energy_floor = 0.38f;
    out_theme->relief_peek_through = 0.0f;
    out_theme->palette = palette;
    out_theme->raymarch_steps = 4u;

    switch (palette) {
        case TV_FOG_THEME_ALPINE:
            out_theme->sunlit_crest_rgb[0] = 1.0f;
            out_theme->sunlit_crest_rgb[1] = 253.0f / 255.0f;
            out_theme->sunlit_crest_rgb[2] = 247.0f / 255.0f;
            out_theme->midtone_body_rgb[0] = 238.0f / 255.0f;
            out_theme->midtone_body_rgb[1] = 243.0f / 255.0f;
            out_theme->midtone_body_rgb[2] = 236.0f / 255.0f;
            out_theme->shaded_underbelly_rgb[0] = 184.0f / 255.0f;
            out_theme->shaded_underbelly_rgb[1] = 203.0f / 255.0f;
            out_theme->shaded_underbelly_rgb[2] = 193.0f / 255.0f;
            out_theme->ground_veil_rgba[0] = 214.0f / 255.0f;
            out_theme->ground_veil_rgba[1] = 226.0f / 255.0f;
            out_theme->ground_veil_rgba[2] = 217.0f / 255.0f;
            out_theme->ground_veil_rgba[3] = 54.0f / 255.0f;
            out_theme->max_cloud_alpha = 0.94f;
            break;

        case TV_FOG_THEME_OBSIDIAN:
            out_theme->sunlit_crest_rgb[0] = 53.0f / 255.0f;
            out_theme->sunlit_crest_rgb[1] = 73.0f / 255.0f;
            out_theme->sunlit_crest_rgb[2] = 110.0f / 255.0f;
            out_theme->midtone_body_rgb[0] = 23.0f / 255.0f;
            out_theme->midtone_body_rgb[1] = 35.0f / 255.0f;
            out_theme->midtone_body_rgb[2] = 59.0f / 255.0f;
            out_theme->shaded_underbelly_rgb[0] = 13.0f / 255.0f;
            out_theme->shaded_underbelly_rgb[1] = 21.0f / 255.0f;
            out_theme->shaded_underbelly_rgb[2] = 40.0f / 255.0f;
            out_theme->ground_veil_rgba[0] = 5.0f / 255.0f;
            out_theme->ground_veil_rgba[1] = 9.0f / 255.0f;
            out_theme->ground_veil_rgba[2] = 20.0f / 255.0f;
            out_theme->ground_veil_rgba[3] = 92.0f / 255.0f;
            out_theme->max_cloud_alpha = 0.72f;
            break;

        case TV_FOG_THEME_SUNLIGHT:
            out_theme->max_cloud_alpha = 0.0f;
            out_theme->is_sunlight_hud = 1u;
            out_theme->raymarch_steps = 0u;
            break;

        case TV_FOG_THEME_ALABASTER:
        default:
            out_theme->palette = TV_FOG_THEME_ALABASTER;
            out_theme->sunlit_crest_rgb[0] = 1.0f;
            out_theme->sunlit_crest_rgb[1] = 1.0f;
            out_theme->sunlit_crest_rgb[2] = 1.0f;
            out_theme->midtone_body_rgb[0] = 238.0f / 255.0f;
            out_theme->midtone_body_rgb[1] = 244.0f / 255.0f;
            out_theme->midtone_body_rgb[2] = 252.0f / 255.0f;
            out_theme->shaded_underbelly_rgb[0] = 194.0f / 255.0f;
            out_theme->shaded_underbelly_rgb[1] = 211.0f / 255.0f;
            out_theme->shaded_underbelly_rgb[2] = 232.0f / 255.0f;
            out_theme->ground_veil_rgba[0] = 216.0f / 255.0f;
            out_theme->ground_veil_rgba[1] = 228.0f / 255.0f;
            out_theme->ground_veil_rgba[2] = 244.0f / 255.0f;
            out_theme->ground_veil_rgba[3] = 56.0f / 255.0f;
            out_theme->max_cloud_alpha = 0.94f;
            break;
    }
}

TV_FOG_API tv_fog_sdf_status_t tv_fog_compute_volumetric_frame_uniforms(
    const tv_fog_sdf_grid_meta_t* sdf_meta_opt,
    const tv_fog_camera_frame_t* camera,
    const tv_fog_volumetric_theme_t* theme,
    tv_fog_volumetric_uniforms_t* out_uniforms
) {
    if (camera == nullptr || theme == nullptr || out_uniforms == nullptr) {
        return TV_FOG_SDF_ERR_INVALID_ARG;
    }
    *out_uniforms = tv_fog_volumetric_uniforms_t{};

    if (!validate_radians_camera(
            camera->center_lat_deg,
            camera->center_lon_deg,
            camera->zoom,
            camera->pitch_rad,
            camera->bearing_rad,
            camera->fov_rad,
            camera->viewport_width_pt,
            camera->viewport_height_pt
        )) {
        return TV_FOG_SDF_ERR_INVALID_ARG;
    }

    const bool has_meta =
        sdf_meta_opt != nullptr &&
        std::isfinite(sdf_meta_opt->anchor_lat_deg) &&
        std::isfinite(sdf_meta_opt->anchor_lon_deg) &&
        sdf_meta_opt->width_meters > 1.0 &&
        sdf_meta_opt->height_meters > 1.0;

    const double anchor_lat = has_meta
        ? clamp_lat(sdf_meta_opt->anchor_lat_deg)
        : clamp_lat(camera->center_lat_deg);
    const double anchor_lon = has_meta
        ? normalize_lon(sdf_meta_opt->anchor_lon_deg)
        : normalize_lon(camera->center_lon_deg);
    const double world_lon = camera->center_lon_deg +
        wrap_lon_delta(anchor_lon - normalize_lon(camera->center_lon_deg));

    double proj_mat[16]{};
    if (camera->has_near_clipped_proj != 0u) {
        std::memcpy(proj_mat, camera->near_clipped_proj, sizeof(proj_mat));
    } else {
        build_analytical_near_clipped_proj(
            camera->center_lat_deg,
            camera->center_lon_deg,
            camera->zoom,
            camera->pitch_rad,
            camera->bearing_rad,
            camera->fov_rad,
            camera->viewport_width_pt,
            camera->viewport_height_pt,
            proj_mat
        );
    }

    LocalRayBasis64 basis{};
    if (!solve_anchor_local_ray_basis_f64(proj_mat, anchor_lat, world_lon, camera->zoom, basis) ||
        !(basis.origin[2] > 0.0)) {
        return TV_FOG_SDF_ERR_INVALID_ARG;
    }

    // INVARIANT: Taper 3D slab across pitch (4..30 deg) and street zoom (z17..z20), then clamp Z_top <= 0.72 * O_z.
    const double z_base_nom = (theme->deck_base_height_m > 0.0f && std::isfinite(theme->deck_base_height_m))
        ? static_cast<double>(theme->deck_base_height_m)
        : 58.0;
    const double z_top_nom = (theme->deck_top_height_m > static_cast<float>(z_base_nom) &&
                              std::isfinite(theme->deck_top_height_m))
        ? static_cast<double>(theme->deck_top_height_m)
        : std::max(90.0, z_base_nom + 16.0);
    const double pitch_deg = std::max(0.0, camera->pitch_rad * kRadToDeg);
    const double p_pitch = std::clamp((pitch_deg - 4.0) / 26.0, 0.0, 1.0);
    double s_3d = 1.0;
    if (camera->zoom >= 20.0) {
        s_3d = 0.25;
    } else if (camera->zoom > 18.5) {
        s_3d = 0.50 + ((camera->zoom - 18.5) / 1.5) * (0.25 - 0.50);
    } else if (camera->zoom > 17.0) {
        s_3d = 1.0 + ((camera->zoom - 17.0) / 1.5) * (0.50 - 1.0);
    }
    const double z_base_target = 0.5 * (1.0 - p_pitch) + z_base_nom * s_3d * p_pitch;
    const double z_top_target = 1.5 * (1.0 - p_pitch) + z_top_nom * s_3d * p_pitch;
    const auto camera_z = static_cast<float>(basis.origin[2]);
    const double ceiling = 0.72 * camera_z;
    const double alt_scale = std::min(1.0, ceiling / z_top_target);
    const auto z_base_scaled = static_cast<float>(z_base_target * alt_scale);
    auto z_top_scaled = static_cast<float>(z_top_target * alt_scale);
    if (z_top_scaled > ceiling) z_top_scaled = std::nextafter(z_top_scaled, 0.f);

    const double cos_a = std::max(0.05, std::cos(anchor_lat * kDegToRad));
    const double circum_cos_a = kEarthCircumM * cos_a;
    const double anchor_merc_y = lat_to_merc_norm(anchor_lat);
    const double fallback_grid_m = std::max(64.0, 2.5 * std::max(16.0, basis.origin[2]));
    const double grid_w_m = has_meta ? sdf_meta_opt->width_meters : fallback_grid_m;
    const double grid_h_m = has_meta ? sdf_meta_opt->height_meters : fallback_grid_m;
    const double w_dissolve = (has_meta && sdf_meta_opt->dissolve_width_meters > 0.0)
        ? sdf_meta_opt->dissolve_width_meters
        : tv_fog_volumetric_dissolve_width_meters(camera->zoom);
    const double d0_guard = (has_meta && sdf_meta_opt->subtexel_guard_meters > 0.0)
        ? sdf_meta_opt->subtexel_guard_meters
        : (0.35 * (grid_w_m / 512.0));

    out_uniforms->cam_origin_and_base_z[0] = static_cast<float>(basis.origin[0]);
    out_uniforms->cam_origin_and_base_z[1] = static_cast<float>(basis.origin[1]);
    out_uniforms->cam_origin_and_base_z[2] = camera_z;
    out_uniforms->cam_origin_and_base_z[3] = z_base_scaled;

    out_uniforms->ray_corner0_and_top_z[0] = static_cast<float>(basis.corner0[0]);
    out_uniforms->ray_corner0_and_top_z[1] = static_cast<float>(basis.corner0[1]);
    out_uniforms->ray_corner0_and_top_z[2] = static_cast<float>(basis.corner0[2]);
    out_uniforms->ray_corner0_and_top_z[3] = z_top_scaled;

    out_uniforms->ray_step_x_and_dissolve[0] = static_cast<float>(basis.step_x[0]);
    out_uniforms->ray_step_x_and_dissolve[1] = static_cast<float>(basis.step_x[1]);
    out_uniforms->ray_step_x_and_dissolve[2] = static_cast<float>(basis.step_x[2]);
    out_uniforms->ray_step_x_and_dissolve[3] = static_cast<float>(w_dissolve);

    out_uniforms->ray_step_y_and_guard[0] = static_cast<float>(basis.step_y[0]);
    out_uniforms->ray_step_y_and_guard[1] = static_cast<float>(basis.step_y[1]);
    out_uniforms->ray_step_y_and_guard[2] = static_cast<float>(basis.step_y[2]);
    out_uniforms->ray_step_y_and_guard[3] = static_cast<float>(d0_guard);

    out_uniforms->sdf_scale_bias_meters[0] = static_cast<float>(1.0 / grid_w_m);
    out_uniforms->sdf_scale_bias_meters[1] = static_cast<float>(-1.0 / grid_h_m);
    out_uniforms->sdf_scale_bias_meters[2] = 0.5f;
    out_uniforms->sdf_scale_bias_meters[3] = 0.5f;

    const bool is_sunlight =
        theme->is_sunlight_hud != 0u || theme->palette == TV_FOG_THEME_SUNLIGHT;
    const double kf = std::clamp(16.0 - camera->zoom, -2.0, 8.0);
    const double k0 = std::floor(kf);
    // Each octave must complete an integer number of turns around the world, independently of camera and anchor.
    const auto world_period = [](double octave) noexcept {
        const double nominal = 420.0 * std::exp2(octave);
        return kEarthCircumM / std::round(kEarthCircumM / nominal);
    };
    const double l0_merc_m = world_period(k0);
    const double l1_merc_m = world_period(k0 + 1.0);
    const uint32_t steps_u32 = is_sunlight
        ? 0u
        : (theme->raymarch_steps == 0u ? 4u : std::clamp(theme->raymarch_steps, 2u, 4u));

    // Only local offsets carry the anchor's cos(latitude); the world noise lattice stays in Mercator meters.
    out_uniforms->noise_scale_and_cascade[0] = static_cast<float>(1.0 / (l0_merc_m * cos_a));
    out_uniforms->noise_scale_and_cascade[1] = static_cast<float>(1.0 / (l1_merc_m * cos_a));
    out_uniforms->noise_scale_and_cascade[2] = static_cast<float>(kf - k0);
    out_uniforms->noise_scale_and_cascade[3] = static_cast<float>(steps_u32);

    const bool freeze =
        theme->reduce_motion != 0u || theme->freeze_wind != 0u || !std::isfinite(camera->wind_time_seconds);
    const double wind_t = freeze ? 0.0 : camera->wind_time_seconds;
    auto wrap01 = [](double v) noexcept -> float {
        return static_cast<float>(v - std::floor(v));
    };
    const float sigma_ext = (theme->sigma_extinction > 0.0f && std::isfinite(theme->sigma_extinction))
        ? theme->sigma_extinction
        : 0.048f;
    const float relief_peek = std::isfinite(theme->relief_peek_through)
        ? std::clamp(theme->relief_peek_through, 0.0f, 1.0f)
        : 0.0f;

    const double noise_e = lon_to_merc_m(anchor_lon) + wind_t * 3.2;
    const double noise_n = (0.5 - anchor_merc_y) * kEarthCircumM - wind_t * 2.1;
    const double noise_z = wind_t * 0.35;

    out_uniforms->noise_phase0_and_sigma[0] = wrap01(noise_e / l0_merc_m);
    out_uniforms->noise_phase0_and_sigma[1] = wrap01(noise_n / l0_merc_m);
    out_uniforms->noise_phase0_and_sigma[2] = wrap01(noise_z / l0_merc_m);
    out_uniforms->noise_phase0_and_sigma[3] = sigma_ext;

    out_uniforms->noise_phase1_and_relief[0] = wrap01(noise_e / l1_merc_m);
    out_uniforms->noise_phase1_and_relief[1] = wrap01(noise_n / l1_merc_m);
    out_uniforms->noise_phase1_and_relief[2] = wrap01(noise_z / l1_merc_m);
    out_uniforms->noise_phase1_and_relief[3] = relief_peek;

    const float clear_lo = (theme->clearing_threshold > 0.0f && std::isfinite(theme->clearing_threshold))
        ? theme->clearing_threshold
        : 0.34f;
    const float clear_soft = (theme->clearing_softness > 0.0f && std::isfinite(theme->clearing_softness))
        ? theme->clearing_softness
        : 0.30f;
    const float trough = (theme->trough_alpha_floor >= 0.0f && std::isfinite(theme->trough_alpha_floor))
        ? std::clamp(theme->trough_alpha_floor, 0.0f, 0.85f)
        : 0.22f;

    for (int c = 0; c < 3; ++c) {
        out_uniforms->sunlit_crest_and_clear_lo[c] = is_sunlight ? 0.0f : theme->sunlit_crest_rgb[c];
        out_uniforms->midtone_and_clear_hi[c] = is_sunlight ? 0.0f : theme->midtone_body_rgb[c];
        out_uniforms->underbelly_and_trough[c] = is_sunlight ? 0.0f : theme->shaded_underbelly_rgb[c];
        out_uniforms->ground_veil_rgba[c] = is_sunlight ? 0.0f : theme->ground_veil_rgba[c];
    }
    out_uniforms->sunlit_crest_and_clear_lo[3] = clear_lo;
    out_uniforms->midtone_and_clear_hi[3] = clear_lo + clear_soft;
    out_uniforms->underbelly_and_trough[3] = trough;
    out_uniforms->ground_veil_rgba[3] = is_sunlight ? 0.0f : std::clamp(theme->ground_veil_rgba[3], 0.0f, 0.90f);

    out_uniforms->sun_dir_and_cone_slope[0] = -0.52548275f;
    out_uniforms->sun_dir_and_cone_slope[1] = 0.52548275f;
    out_uniforms->sun_dir_and_cone_slope[2] = 0.66913061f;
    out_uniforms->sun_dir_and_cone_slope[3] = static_cast<float>(1.0 / kSqrt3);

    const float light_e_floor = std::isfinite(theme->light_energy_floor)
        ? std::clamp(std::max(theme->light_energy_floor, 0.38f), 0.38f, 0.95f)
        : 0.38f;
    const float alpha_cap = (theme->palette == TV_FOG_THEME_OBSIDIAN) ? 0.72f : 0.96f;
    const float raw_alpha = (theme->max_cloud_alpha > 0.0f && std::isfinite(theme->max_cloud_alpha))
        ? theme->max_cloud_alpha
        : alpha_cap;
    const float max_alpha = is_sunlight ? 0.0f : std::clamp(raw_alpha, 0.0f, alpha_cap);

    const float duration_ms = (theme->reduce_motion != 0u) ? 150.0f : 650.0f;
    const uint32_t slot_limit = std::min<uint32_t>(camera->unlock_anim_count, TV_FOG_VOLUMETRIC_MAX_UNLOCK_SLOTS);
    uint32_t active_slots = 0u;

    for (uint32_t i = 0u; i < slot_limit; ++i) {
        const auto& anim = camera->unlock_anims[i];
        if (!std::isfinite(anim.lat_deg) || !std::isfinite(anim.lon_deg) ||
            !std::isfinite(anim.elapsed_ms) || anim.elapsed_ms < 0.0f || anim.elapsed_ms >= duration_ms ||
            std::abs(anim.lat_deg) > 90.0) {
            continue;
        }
        double ue = 0.0;
        double un = 0.0;
        geo_to_anchor_local_m(anim.lat_deg, anim.lon_deg, anchor_merc_y, anchor_lon, circum_cos_a, ue, un);
        const float radius_m = (std::isfinite(anim.radius_meters) && anim.radius_meters > 0.0f)
            ? anim.radius_meters
            : 140.0f;
        const float t = std::clamp(anim.elapsed_ms / duration_ms, 0.0f, 1.0f);
        float progress = t;
        if (theme->reduce_motion == 0u) {
            const float inv = 1.0f - t;
            progress = 1.0f - inv * inv * inv;
        }
        out_uniforms->unlock_anim_en_radius_progress[active_slots][0] = static_cast<float>(ue);
        out_uniforms->unlock_anim_en_radius_progress[active_slots][1] = static_cast<float>(un);
        out_uniforms->unlock_anim_en_radius_progress[active_slots][2] = radius_m;
        out_uniforms->unlock_anim_en_radius_progress[active_slots][3] = progress;
        ++active_slots;
    }

    out_uniforms->art_tuning_and_flags[0] = light_e_floor;
    out_uniforms->art_tuning_and_flags[1] = max_alpha;
    out_uniforms->art_tuning_and_flags[2] = static_cast<float>(active_slots);
    out_uniforms->art_tuning_and_flags[3] = is_sunlight ? 0.0f : 1.0f;

    return TV_FOG_SDF_OK;
}

} // extern "C"
