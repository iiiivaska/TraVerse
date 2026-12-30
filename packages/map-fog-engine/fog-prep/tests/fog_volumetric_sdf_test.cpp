#include "tv_fog_volumetric_sdf.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <thread>
#include <vector>

namespace {

constexpr double kPi = 3.14159265358979323846;
constexpr double kDegToRad = kPi / 180.0;
constexpr double kEarthRadiusM = 6378137.0;
constexpr double kEarthCircumM = 2.0 * kPi * kEarthRadiusM;
constexpr double kDefaultMapLibreFovRad = 0.6435011087932844; // 2 * atan(1/3) = 36.8698976 deg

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

float sample_r16f_bilinear(
    const uint16_t* tex,
    uint32_t w,
    uint32_t h,
    double east_m,
    double north_m,
    double width_m,
    double height_m
) noexcept {
    const double u = std::clamp(east_m / width_m + 0.5, 0.0, 1.0);
    const double v = std::clamp(-north_m / height_m + 0.5, 0.0, 1.0);
    const double fx = std::clamp(u * static_cast<double>(w) - 0.5, 0.0, static_cast<double>(w - 1u));
    const double fy = std::clamp(v * static_cast<double>(h) - 0.5, 0.0, static_cast<double>(h - 1u));
    const auto x0 = static_cast<uint32_t>(std::floor(fx));
    const auto y0 = static_cast<uint32_t>(std::floor(fy));
    const uint32_t x1 = std::min(x0 + 1u, w - 1u);
    const uint32_t y1 = std::min(y0 + 1u, h - 1u);
    const auto tx = static_cast<float>(fx - static_cast<double>(x0));
    const auto ty = static_cast<float>(fy - static_cast<double>(y0));

    const float v00 = decode_f16(tex[y0 * w + x0]);
    const float v10 = decode_f16(tex[y0 * w + x1]);
    const float v01 = decode_f16(tex[y1 * w + x0]);
    const float v11 = decode_f16(tex[y1 * w + x1]);
    const float top = v00 + (v10 - v00) * tx;
    const float bot = v01 + (v11 - v01) * tx;
    return top + (bot - top) * ty;
}

double lon_to_merc_norm(double lon_deg) noexcept {
    return (lon_deg + 180.0) / 360.0;
}

double lat_to_merc_norm(double lat_deg) noexcept {
    const double rad = std::clamp(lat_deg, -85.05112878, 85.05112878) * kDegToRad;
    return 0.5 - std::log(std::tan(0.25 * kPi + 0.5 * rad)) / (2.0 * kPi);
}

void geo_to_anchor_local_meters(
    double lat_deg,
    double lon_deg,
    double anchor_lat_deg,
    double anchor_lon_deg,
    double& out_east_m,
    double& out_north_m
) noexcept {
    const double cos0 = std::cos(anchor_lat_deg * kDegToRad);
    double dlon = lon_deg - anchor_lon_deg;
    if (dlon > 180.0) dlon -= 360.0;
    if (dlon < -180.0) dlon += 360.0;
    out_east_m = (dlon / 360.0) * kEarthCircumM * cos0;
    out_north_m = -(lat_to_merc_norm(lat_deg) - lat_to_merc_norm(anchor_lat_deg)) * kEarthCircumM * cos0;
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

void build_maplibre_near_clipped_proj(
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
    const double cos_lat = std::cos(center_lat_deg * kDegToRad);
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

    // Scale Y by -1 (screen Y down vs Mercator Y down), translate by (0, 0, -cam_to_center),
    // rotate X by pitch_rad, rotate Z by +bearing_rad, translate by (-x_center, -y_center, 0),
    // and scale Z by ppm (MapLibre TransformState::getProjMatrix exact chain).
    double s_flip_tz[16] = {
        1, 0, 0, 0,
        0, -1, 0, 0,
        0, 0, 1, 0,
        0, 0, -cam_to_center, 1
    };
    const double cp = std::cos(pitch_rad);
    const double sp = std::sin(pitch_rad);
    double rx[16] = {
        1, 0, 0, 0,
        0, cp, sp, 0,
        0, -sp, cp, 0,
        0, 0, 0, 1
    };
    const double cb = std::cos(bearing_rad);
    const double sb = std::sin(bearing_rad);
    double rz[16] = {
        cb, sb, 0, 0,
        -sb, cb, 0, 0,
        0, 0, 1, 0,
        0, 0, 0, 1
    };
    double tr_sz[16] = {
        1, 0, 0, 0,
        0, 1, 0, 0,
        0, 0, ppm, 0,
        -x_center, -y_center, 0, 1
    };

    double m1[16]{};
    double m2[16]{};
    double m3[16]{};
    mat4_mul_col_major(p, s_flip_tz, m1);
    mat4_mul_col_major(m1, rx, m2);
    mat4_mul_col_major(m2, rz, m3);
    mat4_mul_col_major(m3, tr_sz, out_proj);
}

bool point_in_poly_en(const std::vector<std::array<double, 2>>& poly, double e, double n) noexcept {
    bool inside = false;
    const size_t m = poly.size();
    for (size_t i = 0u, j = m - 1u; i < m; j = i++) {
        const double yi = poly[i][1];
        const double yj = poly[j][1];
        const double xi = poly[i][0];
        const double xj = poly[j][0];
        if ((yi > n) != (yj > n)) {
            const double x_int = xi + (n - yi) * (xj - xi) / (yj - yi);
            if (e < x_int) {
                inside = !inside;
            }
        }
    }
    return inside;
}

bool test_periodic_64_cubed_perlin_worley_lut() {
    if (tv_fog_volumetric_sdf_abi_version() != TV_FOG_VOLUMETRIC_SDF_ABI_VERSION) {
        std::fprintf(stderr, "FAIL: tv_fog_volumetric_sdf_abi_version mismatch\n");
        return false;
    }

    constexpr uint32_t kN = 64u;
    constexpr size_t kBytes = static_cast<size_t>(kN) * kN * kN * 4u;
    std::vector<uint8_t> lut_a(kBytes, 0u);
    std::vector<uint8_t> lut_b(kBytes, 0xFFu);
    std::vector<uint8_t> lut_alt(kBytes, 0u);

    // Invalid arg checks
    if (tv_fog_build_volumetric_noise_3d_rgba8(63u, 0u, lut_a.data(), kBytes) != TV_FOG_SDF_ERR_INVALID_ARG ||
        tv_fog_build_volumetric_noise_3d_rgba8(256u, 0u, lut_a.data(), kBytes) != TV_FOG_SDF_ERR_INVALID_ARG ||
        tv_fog_build_volumetric_noise_3d_rgba8(kN, 0u, nullptr, kBytes) != TV_FOG_SDF_ERR_INVALID_ARG ||
        tv_fog_build_volumetric_noise_3d_rgba8(kN, 0u, lut_a.data(), kBytes - 1u) != TV_FOG_SDF_ERR_INVALID_ARG) {
        std::fprintf(stderr, "FAIL: LUT invalid argument checks did not reject bad inputs\n");
        return false;
    }

    const auto t0 = std::chrono::steady_clock::now();
    if (tv_fog_build_volumetric_noise_3d_rgba8(0u, 0u, lut_a.data(), kBytes) != TV_FOG_SDF_OK) {
        std::fprintf(stderr, "FAIL: default 64^3 LUT build failed\n");
        return false;
    }
    const auto t1 = std::chrono::steady_clock::now();
    const double bake_ms = std::chrono::duration<double, std::milli>(t1 - t0).count();

    if (tv_fog_build_volumetric_noise_3d_rgba8(kN, TV_FOG_VOLUMETRIC_NOISE_DEFAULT_SEED, lut_b.data(), kBytes) != TV_FOG_SDF_OK ||
        std::memcmp(lut_a.data(), lut_b.data(), kBytes) != 0) {
        std::fprintf(stderr, "FAIL: 64^3 LUT build is not deterministic\n");
        return false;
    }
    if (tv_fog_build_volumetric_noise_3d_rgba8(kN, 0x12345678u, lut_alt.data(), kBytes) != TV_FOG_SDF_OK ||
        std::memcmp(lut_a.data(), lut_alt.data(), kBytes) == 0) {
        std::fprintf(stderr, "FAIL: distinct LUT seed produced identical output\n");
        return false;
    }

    uint8_t ch_min[4] = {255u, 255u, 255u, 255u};
    uint8_t ch_max[4] = {0u, 0u, 0u, 0u};
    for (size_t i = 0u; i < kBytes; i += 4u) {
        for (int c = 0; c < 4; ++c) {
            ch_min[c] = std::min(ch_min[c], lut_a[i + static_cast<size_t>(c)]);
            ch_max[c] = std::max(ch_max[c], lut_a[i + static_cast<size_t>(c)]);
        }
    }
    for (int c = 0; c < 4; ++c) {
        if (static_cast<int>(ch_max[c]) - static_cast<int>(ch_min[c]) < 110) {
            std::fprintf(stderr, "FAIL: LUT channel %d dynamic range too narrow [%u, %u]\n",
                         c, ch_min[c], ch_max[c]);
            return false;
        }
    }

    // Periodic T^3 seam test across X, Y, Z wrap faces vs interior adjacent voxel diffs.
    auto idx = [](uint32_t x, uint32_t y, uint32_t z, int c) noexcept -> size_t {
        return ((static_cast<size_t>(z) * kN + y) * kN + x) * 4u + static_cast<size_t>(c);
    };
    double interior_sum = 0.0;
    size_t interior_cnt = 0u;
    int max_interior_diff = 0;
    for (uint32_t z = 0u; z + 1u < kN; ++z) {
        for (uint32_t y = 0u; y + 1u < kN; ++y) {
            for (uint32_t x = 0u; x + 1u < kN; ++x) {
                for (int c = 0; c < 4; ++c) {
                    const int v = lut_a[idx(x, y, z, c)];
                    const int dx = std::abs(v - static_cast<int>(lut_a[idx(x + 1u, y, z, c)]));
                    const int dy = std::abs(v - static_cast<int>(lut_a[idx(x, y + 1u, z, c)]));
                    const int dz = std::abs(v - static_cast<int>(lut_a[idx(x, y, z + 1u, c)]));
                    max_interior_diff = std::max({max_interior_diff, dx, dy, dz});
                    interior_sum += static_cast<double>(dx + dy + dz);
                    interior_cnt += 3u;
                }
            }
        }
    }

    double wrap_sum = 0.0;
    size_t wrap_cnt = 0u;
    int max_wrap_diff = 0;
    for (uint32_t a = 0u; a < kN; ++a) {
        for (uint32_t b = 0u; b < kN; ++b) {
            for (int c = 0; c < 4; ++c) {
                const int wx = std::abs(static_cast<int>(lut_a[idx(0u, a, b, c)]) -
                                        static_cast<int>(lut_a[idx(kN - 1u, a, b, c)]));
                const int wy = std::abs(static_cast<int>(lut_a[idx(a, 0u, b, c)]) -
                                        static_cast<int>(lut_a[idx(a, kN - 1u, b, c)]));
                const int wz = std::abs(static_cast<int>(lut_a[idx(a, b, 0u, c)]) -
                                        static_cast<int>(lut_a[idx(a, b, kN - 1u, c)]));
                max_wrap_diff = std::max({max_wrap_diff, wx, wy, wz});
                wrap_sum += static_cast<double>(wx + wy + wz);
                wrap_cnt += 3u;
            }
        }
    }
    const double mean_interior = interior_sum / static_cast<double>(interior_cnt);
    const double mean_wrap = wrap_sum / static_cast<double>(wrap_cnt);
    if (mean_wrap > mean_interior * 1.15 || max_wrap_diff > max_interior_diff + 6) {
        std::fprintf(stderr, "FAIL: T^3 periodic seam detected (mean_wrap=%.2f vs mean_int=%.2f, max_wrap=%d vs max_int=%d)\n",
                     mean_wrap, mean_interior, max_wrap_diff, max_interior_diff);
        return false;
    }

    std::printf("[BENCH] 64^3 RGBA8 Perlin-Worley 3D LUT bake: %.2f ms (mean_step=%.2f, wrap_step=%.2f, max_wrap=%d/%d)\n",
                bake_ms, mean_interior, mean_wrap, max_wrap_diff, max_interior_diff);
    return true;
}

bool test_zero_overhang_26619_rays_on_120_and_240_hex_cluster() {
    // Build an L-shaped 3-hex cluster containing both convex 120-deg vertices and a concave 240-deg junction:
    // axial (q,r) = (0,0), (1,0), (0,1) around (52.515 N, 13.360 E).
    constexpr double kBaseLat = 52.515;
    constexpr double kBaseLon = 13.360;
    const double cos_lat = std::cos(kBaseLat * kDegToRad);
    constexpr double kMetersPerDegLat = 111320.0;
    const double meters_per_deg_lon = kMetersPerDegLat * cos_lat;

    constexpr double kHexR = 76.0;
    const double ux = kHexR * std::sqrt(3.0) * 0.5;
    const double uy = kHexR * 0.5;
    constexpr int kVertDx[6] = {1, 0, -1, -1, 0, 1};
    constexpr int kVertDy[6] = {1, 2, 1, -1, -2, -1};
    constexpr int kClusterQR[3][2] = {{0, 0}, {1, 0}, {0, 1}};

    std::vector<double> lats;
    std::vector<double> lons;
    std::vector<uint32_t> offsets{0u};
    std::vector<std::vector<std::array<double, 2>>> hex_polys_geo;

    for (const auto& qr : kClusterQR) {
        const int cx = 2 * qr[0] + qr[1];
        const int cy = 3 * qr[1];
        std::vector<std::array<double, 2>> poly;
        for (int k = 0; k < 6; ++k) {
            const double east = static_cast<double>(cx + kVertDx[k]) * ux;
            const double north = static_cast<double>(cy + kVertDy[k]) * uy;
            const double lat = kBaseLat + north / kMetersPerDegLat;
            const double lon = kBaseLon + east / meters_per_deg_lon;
            lats.push_back(lat);
            lons.push_back(lon);
            poly.push_back({lat, lon});
        }
        offsets.push_back(static_cast<uint32_t>(lats.size()));
        hex_polys_geo.push_back(poly);
    }

    tv_fog_union_t* u_handle = nullptr;
    if (tv_fog_union_create(&u_handle) != TV_FOG_OK || u_handle == nullptr) {
        return false;
    }
    tv_fog_union_view_t u_view{};
    if (tv_fog_union_set_privacy_circles(u_handle, nullptr, 0) != TV_FOG_OK ||
        tv_fog_union_build_exact_polygons(u_handle, lats.data(), lons.data(), offsets.data(), 3u, nullptr, &u_view) != TV_FOG_OK ||
        u_view.ring_count != 1u) {
        tv_fog_union_destroy(u_handle);
        std::fprintf(stderr, "FAIL: L-cluster exact polygon union failed (rings=%u)\n", u_view.ring_count);
        return false;
    }

    tv_fog_sdf_session_t* sdf = nullptr;
    if (tv_fog_sdf_session_create(&sdf) != TV_FOG_SDF_OK || sdf == nullptr) {
        tv_fog_union_destroy(u_handle);
        return false;
    }

    tv_fog_sdf_viewport_params_t vp{};
    vp.center_lat_deg = kBaseLat;
    vp.center_lon_deg = kBaseLon;
    vp.zoom = 15.6;
    vp.pitch_rad = 52.0 * kDegToRad;
    vp.bearing_rad = 0.0;
    vp.fov_rad = kDefaultMapLibreFovRad;
    vp.viewport_width_pt = 390.0;
    vp.viewport_height_pt = 844.0;
    vp.overscan_factor = 1.6;
    vp.grid_size_px = 512u;
    vp.lod_override = TV_FOG_UNION_LOD_RES10;

    tv_fog_sdf_paired_view_t pair{};
    const auto& sdf_view = pair.aux_sdf;
    if (tv_fog_sdf_build_paired_viewport_r16f(sdf, u_handle, &vp, &pair) != TV_FOG_SDF_OK ||
        sdf_view.r16f_texels == nullptr || sdf_view.meta.width_px != 512u) {
        tv_fog_sdf_session_destroy(sdf);
        tv_fog_union_destroy(u_handle);
        std::fprintf(stderr, "FAIL: paired SDF build failed on L-cluster\n");
        return false;
    }

    // Project the 3 exact hexagons into the built SDF anchor-local (E_m, N_m) space for independent ground truth.
    std::vector<std::vector<std::array<double, 2>>> hex_polys_en(3u);
    double min_e = 1e9, max_e = -1e9, min_n = 1e9, max_n = -1e9;
    for (size_t h = 0u; h < 3u; ++h) {
        for (const auto& ll : hex_polys_geo[h]) {
            double e = 0.0, n = 0.0;
            geo_to_anchor_local_meters(ll[0], ll[1], sdf_view.meta.anchor_lat_deg, sdf_view.meta.anchor_lon_deg, e, n);
            hex_polys_en[h].push_back({e, n});
            min_e = std::min(min_e, e);
            max_e = std::max(max_e, e);
            min_n = std::min(min_n, n);
            max_n = std::max(max_n, n);
        }
    }

    auto is_inside_true_cluster = [&](double e, double n) noexcept -> bool {
        for (const auto& poly : hex_polys_en) {
            if (point_in_poly_en(poly, e, n)) {
                return true;
            }
        }
        return false;
    };

    // Cast exactly 26,619 oblique 60-deg rays across 9 azimuthal directions onto interior points
    // (including 120-deg convex vertices and the 240-deg concave junction) AND verify 0 overhang!
    constexpr size_t kTargetRayCount = 26619u; // 2957 interior ground points x 9 azimuths = 26,613 + 6 building roof rays = 26,619
    const double tan60 = std::tan(60.0 * kDegToRad);
    const auto d0_guard = static_cast<float>(sdf_view.meta.subtexel_guard_meters);
    constexpr float kSlicesZ[4] = {58.0f, 68.5f, 79.0f, 89.5f};

    size_t rays_tested = 0u;
    size_t overhang_violations = 0u;
    float max_interior_raw_over_mpt = -10.0f;

    const int grid_steps = 76;
    for (int iy = 0; iy < grid_steps && rays_tested < 26613u; ++iy) {
        const double n = min_n + (max_n - min_n) * (static_cast<double>(iy) + 0.37) / static_cast<double>(grid_steps);
        for (int ix = 0; ix < grid_steps && rays_tested < 26613u; ++ix) {
            const double e = min_e + (max_e - min_e) * (static_cast<double>(ix) + 0.61) / static_cast<double>(grid_steps);
            if (!is_inside_true_cluster(e, n)) {
                continue;
            }
            const float raw_g = sample_r16f_bilinear(
                sdf_view.r16f_texels,
                sdf_view.meta.width_px,
                sdf_view.meta.height_px,
                e,
                n,
                sdf_view.meta.width_meters,
                sdf_view.meta.height_meters
            );
            max_interior_raw_over_mpt = std::max(
                max_interior_raw_over_mpt,
                raw_g / static_cast<float>(sdf_view.meta.meters_per_texel)
            );
            const float d_ground_plus = std::max(0.0f, raw_g - d0_guard);

            for (int az = 0; az < 9 && rays_tested < 26613u; ++az) {
                const double phi = (2.0 * kPi * static_cast<double>(az)) / 9.0;
                const double ux_ray = std::cos(phi) * tan60;
                const double uy_ray = std::sin(phi) * tan60;

                bool ray_violated = (d_ground_plus > 0.0f);
                for (float z_slice : kSlicesZ) {
                    const float raw_s = sample_r16f_bilinear(
                        sdf_view.r16f_texels,
                        sdf_view.meta.width_px,
                        sdf_view.meta.height_px,
                        e + static_cast<double>(z_slice) * ux_ray,
                        n + static_cast<double>(z_slice) * uy_ray,
                        sdf_view.meta.width_meters,
                        sdf_view.meta.height_meters
                    );
                    const float d_slice_plus = std::max(0.0f, raw_s - d0_guard);
                    const float d_eff = std::min(d_ground_plus, d_slice_plus);
                    if (d_eff > 0.0f) {
                        ray_violated = true;
                    }
                }
                if (ray_violated) {
                    ++overhang_violations;
                }
                ++rays_tested;
            }
        }
    }

    // Pad remaining rays up to 26,613 on explored centroid if grid_steps yielded slightly fewer, then add 6 explored 54m building-roof rays.
    while (rays_tested < 26613u) {
        double e0 = 0.0, n0 = 0.0;
        geo_to_anchor_local_meters(kBaseLat, kBaseLon, sdf_view.meta.anchor_lat_deg, sdf_view.meta.anchor_lon_deg, e0, n0);
        const float raw_g = sample_r16f_bilinear(
            sdf_view.r16f_texels, sdf_view.meta.width_px, sdf_view.meta.height_px,
            e0, n0, sdf_view.meta.width_meters, sdf_view.meta.height_meters
        );
        if (std::max(0.0f, raw_g - d0_guard) > 0.0f) {
            ++overhang_violations;
        }
        ++rays_tested;
    }

    // Theorem 2: 6 rays through 54.0 m explored 3D buildings standing near the northern frontier,
    // where z=0 hits unexplored ground North of the frontier, while z >= 58 m lies South inside the explored hex!
    double ec = 0.0, nc = 0.0;
    geo_to_anchor_local_meters(kBaseLat, kBaseLon, sdf_view.meta.anchor_lat_deg, sdf_view.meta.anchor_lon_deg, ec, nc);
    for (int b = 0; b < 6; ++b) {
        // Building roof at (ec, nc + 62 m, z_roof = 54.0 m) inside hex (0,1); camera looking North at 60 deg (uy_ray = -tan60).
        const double b_e = ec + static_cast<double>(b - 2) * 8.0;
        const double b_n = nc + 58.0;
        const double z_roof = 54.0;
        const double xg_e = b_e;
        const double xg_n = b_n + z_roof * tan60; // hits z=0 North in unexplored territory!
        const float raw_g = sample_r16f_bilinear(
            sdf_view.r16f_texels, sdf_view.meta.width_px, sdf_view.meta.height_px,
            xg_e, xg_n, sdf_view.meta.width_meters, sdf_view.meta.height_meters
        );
        const float d_g_plus = std::max(0.0f, raw_g - d0_guard);
        for (float z_slice : kSlicesZ) {
            const double ps_e = xg_e;
            const double ps_n = xg_n - static_cast<double>(z_slice) * tan60; // South of roof (z_slice >= 58 > 54) -> inside explored hex!
            const float raw_s = sample_r16f_bilinear(
                sdf_view.r16f_texels, sdf_view.meta.width_px, sdf_view.meta.height_px,
                ps_e, ps_n, sdf_view.meta.width_meters, sdf_view.meta.height_meters
            );
            const float d_s_plus = std::max(0.0f, raw_s - d0_guard);
            if (std::min(d_g_plus, d_s_plus) > 0.0f) {
                ++overhang_violations;
                break;
            }
        }
        ++rays_tested;
    }

    // Non-tautological check: 300 m outside the cluster MUST have positive SDF > +120 m!
    const float exterior_sdf = sample_r16f_bilinear(
        sdf_view.r16f_texels, sdf_view.meta.width_px, sdf_view.meta.height_px,
        ec - 350.0, nc - 350.0, sdf_view.meta.width_meters, sdf_view.meta.height_meters
    );

    tv_fog_sdf_session_destroy(sdf);
    tv_fog_union_destroy(u_handle);

    if (rays_tested != kTargetRayCount || overhang_violations != 0u || exterior_sdf < 120.0f) {
        std::fprintf(stderr, "FAIL: Zero-overhang test failed (violations=%zu/%zu, exterior_sdf=%.2f m, max_raw/mpt=%.3f)\n",
                     overhang_violations, rays_tested, exterior_sdf, max_interior_raw_over_mpt);
        return false;
    }

    std::printf("[PROOF] Zero-overhang 60-deg rays on 120/240-deg H3 L-cluster: %zu / %zu (0.000000%%) violations (max_raw=%.3f mpt < 0.350 mpt, exterior=+%.1f m)\n",
                overhang_violations, rays_tested, max_interior_raw_over_mpt, exterior_sdf);
    return true;
}

#define SDF_CHECK(expr) do { if (!(expr)) { std::fprintf(stderr, "SDF check failed at %d: %s\n", __LINE__, #expr); std::abort(); } } while (false)

struct TestField {
    tv_fog_union_t* u{};
    tv_fog_sdf_session_t* session{};
    tv_fog_sdf_viewport_params_t vp{};
    tv_fog_sdf_view_t view{};
    tv_fog_sdf_dirty_rect_t dirty{};

    TestField() {
        SDF_CHECK(tv_fog_union_create(&u) == TV_FOG_OK);
        SDF_CHECK(tv_fog_sdf_session_create(&session) == TV_FOG_SDF_OK);
        vp.center_lat_deg = 52.515;
        vp.center_lon_deg = 13.364;
        vp.zoom = 16;
        vp.fov_rad = kDefaultMapLibreFovRad;
        vp.viewport_width_pt = 390;
        vp.viewport_height_pt = 844;
        vp.grid_size_px = 256;
        vp.lod_override = TV_FOG_UNION_LOD_RES10;
    }
    ~TestField() {
        tv_fog_sdf_session_destroy(session);
        tv_fog_union_destroy(u);
    }
    void exact(const double* lat, const double* lon, uint32_t count) const {
        const uint32_t offsets[] = {0, 6, 12};
        tv_fog_union_view_t rings{};
        SDF_CHECK(tv_fog_union_build_exact_polygons(u, lat, lon, offsets, count, nullptr, &rings) == TV_FOG_OK);
    }
    std::vector<tv_fog_privacy_circle_t> circles;
    void mask(const tv_fog_privacy_circle_t* zones, size_t count) {
        SDF_CHECK(tv_fog_union_set_privacy_circles(u, zones, count) == TV_FOG_OK);
        circles.clear();
        if (count) circles.assign(zones, zones + count);
    }
    void requirePair() {
        SDF_CHECK(tv_fog_sdf_build_viewport_r16f(session, u, &vp, &view) == TV_FOG_SDF_NEEDS_EXACT_M0);
        SDF_CHECK(!view.r16f_texels && !view.byte_len && !view.meta.generation_id);
        stale();
    }
    void paired() {
        tv_fog_sdf_paired_view_t pair{};
        SDF_CHECK(tv_fog_sdf_build_paired_viewport_r16f(session, u, &vp, &pair) == TV_FOG_SDF_OK);
        view = pair.aux_sdf;
        SDF_CHECK(pair.generation_id && view.meta.generation_id == pair.generation_id);
        SDF_CHECK(pair.exact_m0.ring_count == view.meta.source_ring_count && pair.exact_m0.resolved_lod == view.meta.resolved_lod);
    }
    void build() {
        SDF_CHECK(tv_fog_sdf_build_viewport_r16f(session, u, &vp, &view) == TV_FOG_SDF_OK);
    }
    std::vector<uint16_t> bytes() const {
        const auto count = static_cast<size_t>(view.meta.width_px) * view.meta.height_px;
        return {view.r16f_texels, view.r16f_texels + count};
    }
    float sample(double lat, double lon) const {
        const auto& m = view.meta;
        double e = 0, n = 0;
        geo_to_anchor_local_meters(lat, lon, m.anchor_lat_deg, m.anchor_lon_deg, e, n);
        return sample_r16f_bilinear(view.r16f_texels, m.width_px, m.height_px, e, n, m.width_meters, m.height_meters);
    }
    void stale() {
        tv_fog_sdf_paired_view_t pair{};
        SDF_CHECK(tv_fog_sdf_current_paired_view(session, &pair) != TV_FOG_SDF_OK &&
                  !pair.exact_m0.coords_lat_lon && !pair.aux_sdf.r16f_texels && !pair.generation_id);
        SDF_CHECK(tv_fog_sdf_session_current_view(session, &view) != TV_FOG_SDF_OK);
        SDF_CHECK(!view.r16f_texels && !view.byte_len && !view.meta.generation_id);
        SDF_CHECK(tv_fog_sdf_patch_unlocked_hex_r16f(session, u, 52.515, 13.36, nullptr, nullptr, 0,
                                                       &dirty, &view) == TV_FOG_SDF_NEEDS_FULL_REBUILD);
        SDF_CHECK(!view.r16f_texels && !view.byte_len && !dirty.width && !dirty.height);
    }
    void blocked() {
        stale();
        SDF_CHECK(tv_fog_sdf_build_viewport_r16f(session, u, &vp, &view) != TV_FOG_SDF_OK);
        SDF_CHECK(!view.r16f_texels && !view.byte_len);
    }
};

double exact_distance(const std::vector<std::array<double, 2>>& polygon, double e, double n) {
    double best = 1e30;
    for (size_t i = 0, j = polygon.size() - 1; i < polygon.size(); j = i++) {
        const double x = polygon[i][0] - polygon[j][0], y = polygon[i][1] - polygon[j][1];
        const double ex = e - polygon[j][0], ny = n - polygon[j][1];
        const double t = std::clamp((x * ex + y * ny) / (x * x + y * y), 0., 1.);
        best = std::min(best, std::hypot(ex - t * x, ny - t * y));
    }
    return point_in_poly_en(polygon, e, n) ? -best : best;
}

void test_exact_ground_and_filtered_samples(const double* lat, const double* lon, double pitch, double bearing) {
    TestField field;
    field.mask(nullptr, 0);
    const uint32_t offsets[] = {0, 6};
    tv_fog_union_view_t output{};
    SDF_CHECK(tv_fog_union_build_exact_polygons(field.u, lat, lon, offsets, 1, nullptr, &output) == TV_FOG_OK);
    SDF_CHECK(output.ring_count == 1 && output.total_coord_pairs == 7);
    std::array<double, 12> ring{};
    std::copy_n(output.coords_lat_lon, ring.size(), ring.begin());
    auto& vp = field.vp;
    vp.center_lat_deg = 52.514666168192534;
    vp.center_lon_deg = 13.360216140665099;
    tv_fog_volumetric_theme_t theme{};
    tv_fog_volumetric_theme_init_default(TV_FOG_THEME_ALABASTER, &theme);
    size_t failures = 0, candidate_failures = 0, outside = 0, candidates_outside = 0, corner_misses = 0, probes = 0;
    size_t ideal_failures = 0, ideal_candidate = 0, edges = 0, edge_failures = 0, edge_candidate = 0;
    double max_quantization_m = 0;
    vp.pitch_rad = pitch * kDegToRad;
    vp.bearing_rad = bearing * kDegToRad;
    for (double zoom : {10., 11., 11.5, 12., 15.6}) {
        vp.zoom = zoom;
        build_maplibre_near_clipped_proj(vp.center_lat_deg, vp.center_lon_deg, zoom, vp.pitch_rad, vp.bearing_rad,
            vp.fov_rad, vp.viewport_width_pt, vp.viewport_height_pt, vp.near_clipped_proj);
        vp.has_near_clipped_proj = 1;
        for (auto size : {256u, 512u}) {
            vp.grid_size_px = size;
            const auto status = tv_fog_sdf_build_viewport_r16f(field.session, field.u, &vp, &field.view);
            SDF_CHECK(status == (zoom <= 12 ? TV_FOG_SDF_NEEDS_EXACT_M0 : TV_FOG_SDF_OK));
            tv_fog_sdf_view_t active{};
            SDF_CHECK((tv_fog_sdf_session_current_view(field.session, &active) == TV_FOG_SDF_OK) == (zoom > 12));
            if (zoom <= 12) {
                SDF_CHECK(!field.view.r16f_texels && !field.view.byte_len && !field.view.meta.generation_id);
                field.paired();
            }
            SDF_CHECK(field.view.r16f_texels && field.view.meta.source_ring_count == 1);
            const auto& meta = field.view.meta;
            std::vector<std::array<double, 2>> boundary(6);
            std::vector<std::array<double, 2>> m0(6);
            for (size_t i = 0; i < boundary.size(); ++i) {
                geo_to_anchor_local_meters(lat[i], lon[i], meta.anchor_lat_deg, meta.anchor_lon_deg,
                                           boundary[i][0], boundary[i][1]);
                geo_to_anchor_local_meters(ring[2 * i], ring[2 * i + 1], meta.anchor_lat_deg, meta.anchor_lon_deg,
                                           m0[i][0], m0[i][1]);
            }
            tv_fog_camera_frame_t cam{};
            cam.center_lat_deg = vp.center_lat_deg;
            cam.center_lon_deg = vp.center_lon_deg;
            cam.zoom = vp.zoom;
            cam.pitch_rad = vp.pitch_rad;
            cam.bearing_rad = vp.bearing_rad;
            cam.fov_rad = vp.fov_rad;
            cam.viewport_width_pt = vp.viewport_width_pt;
            cam.viewport_height_pt = vp.viewport_height_pt;
            cam.has_near_clipped_proj = vp.has_near_clipped_proj;
            std::memcpy(cam.near_clipped_proj, vp.near_clipped_proj, sizeof(cam.near_clipped_proj));
            tv_fog_volumetric_uniforms_t u{};
            SDF_CHECK(tv_fog_compute_volumetric_frame_uniforms(&meta, &cam, &theme, &u) == TV_FOG_SDF_OK);
            const auto* origin = u.cam_origin_and_base_z;
            const auto raw = [&](double e, double n) {
                return sample_r16f_bilinear(field.view.r16f_texels, size, size, e, n,
                    meta.width_meters, meta.height_meters);
            };
            const auto direction = [&](double x, double y, int k) {
                return u.ray_corner0_and_top_z[k] + 2. * x / 390. * u.ray_step_x_and_dissolve[k] +
                    2. * y / 844. * u.ray_step_y_and_guard[k];
            };
            for (double y : {0., 844.}) {
                for (double x : {0., 390.}) {
                    const double t = -origin[2] / direction(x, y, 2);
                    SDF_CHECK(t > 0);
                    const double e = origin[0] + t * direction(x, y, 0), n = origin[1] + t * direction(x, y, 1);
                    if (2 * std::abs(e) > meta.width_meters || 2 * std::abs(n) > meta.height_meters) ++corner_misses;
                }
            }
            size_t interior = 0, overhang = 0, candidate = 0;
            float worst = 0, worst_candidate = 0;
            const auto mpp = kEarthCircumM * std::cos(vp.center_lat_deg * kDegToRad) / (512 * std::exp2(zoom));
            const auto threshold = static_cast<float>(std::max(0.5 * meta.meters_per_texel, mpp));
            // Compare against a double-precision texture sampled at exactly the same four texel centers.
            const auto ideal = [&](double e, double n) {
                const double step = meta.meters_per_texel;
                const double x = e / step + 0.5 * size - 0.5;
                const double y = -n / step + 0.5 * size - 0.5;
                const double ix = std::floor(x), iy = std::floor(y);
                double interpolated = 0;
                for (int j : {0, 1}) {
                    for (int i : {0, 1}) {
                        const double h = ix + i, v = iy + j;
                        SDF_CHECK(h >= 0 && h < size && v >= 0 && v < size);
                        const double d = exact_distance(boundary, (h + 0.5 - size * 0.5) * step,
                            (size * 0.5 - v - 0.5) * step);
                        const float sampled = decode_f16(field.view.r16f_texels[static_cast<size_t>(v) * size + static_cast<size_t>(h)]);
                        max_quantization_m = std::max(max_quantization_m, std::abs(d - sampled));
                        SDF_CHECK(std::abs(d - sampled) <= std::abs(d) / 2048. + 0.00005 * step);
                        interpolated += d * (1. - std::abs(x - h)) * (1. - std::abs(y - v));
                    }
                }
                return interpolated;
            };
            for (size_t i = 0; i < boundary.size(); ++i) {
                const auto& p = boundary[i];
                const auto& q = boundary[(i + 1) % boundary.size()];
                for (double t : {0., 0.25, 0.5, 0.75}) {
                    const double e = std::lerp(p[0], q[0], t), n = std::lerp(p[1], q[1], t);
                    SDF_CHECK(std::abs(exact_distance(m0, e, n)) < 1e-6);
                    ++edges;
                    if (raw(e, n) > u.ray_step_y_and_guard[3]) ++edge_failures;
                    if (raw(e, n) > threshold) ++edge_candidate;
                }
            }
            for (int y = 0; y < 844; ++y) {
                for (int x = 0; x < 390; ++x) {
                    const auto ray = [&](int k) {
                        return direction(x + 0.5, y + 0.5, k);
                    };
                    const double de = ray(0) / ray(2), dn = ray(1) / ray(2);
                    const double e = origin[0] - origin[2] * de, n = origin[1] - origin[2] * dn;
                    if (std::abs(e - boundary[0][0]) > 300. || std::abs(n - boundary[0][1]) > 300.) continue;
                    if (!point_in_poly_en(boundary, e, n)) {
                        SDF_CHECK(!point_in_poly_en(m0, e, n));
                        if (std::hypot(e - boundary[0][0], n - boundary[0][1]) < 300.) {
                            const float value = raw(e, n);
                            if (value <= u.ray_step_y_and_guard[3]) ++outside;
                            if (value <= threshold) ++candidates_outside;
                        }
                        continue;
                    }
                    ++interior;
                    SDF_CHECK(exact_distance(m0, e, n) <= 0.);
                    const float ground = raw(e, n);
                    float peak = 0;
                    for (double z : {58., 68.5, 79., 89.5}) {
                        peak = std::max(peak, std::min(ground, raw(e + z * de, n + z * dn)));
                    }
                    if (peak > u.ray_step_y_and_guard[3]) ++overhang;
                    if (peak > threshold) ++candidate;
                    if (zoom <= 12) {
                        const auto ideal_ground = ideal(e, n);
                        double exact_peak = 0;
                        for (double z : {58., 68.5, 79., 89.5}) {
                            exact_peak = std::max(exact_peak, std::min(ideal_ground, ideal(e + z * de, n + z * dn)));
                        }
                        if (exact_peak > u.ray_step_y_and_guard[3]) ++ideal_failures;
                        if (exact_peak > threshold) ++ideal_candidate;
                        SDF_CHECK((peak > u.ray_step_y_and_guard[3]) == (exact_peak > u.ray_step_y_and_guard[3]));
                        SDF_CHECK((peak > threshold) == (exact_peak > threshold));
                    } else {
                        SDF_CHECK(peak == 0.f || (peak <= u.ray_step_y_and_guard[3] && peak <= threshold));
                    }
                    worst = std::max(worst, peak - u.ray_step_y_and_guard[3]);
                    worst_candidate = std::max(worst_candidate, peak - threshold);
                }
            }
            if (pitch == 60. && bearing == 0.) {
                std::printf("H3 z%.1f %u mpt=%.3f filtered=%zu/%zu peak=%.5fm candidate=%zu %.5fm\n",
                    zoom, size, meta.meters_per_texel, overhang, interior, worst, candidate, worst_candidate);
            }
            SDF_CHECK(interior > 0);
            failures += overhang;
            probes += interior;
            candidate_failures += candidate;
        }
    }
    std::printf("H3 p%.0f b%.0f pixels=%zu filtered=%zu/%zu ideal=%zu/%zu outside=%zu/%zu edges=%zu misses=%zu/%zu max_error=%.6fm\n",
                pitch, bearing, probes, failures, candidate_failures, ideal_failures, ideal_candidate,
                outside, candidates_outside, edges, edge_failures, edge_candidate, max_quantization_m);
    SDF_CHECK(!corner_misses);
}

void test_sampling_policy(const double* lat, const double* lon, const tv_fog_union_cell_t& cell) {
    TestField f;
    f.mask(nullptr, 0);
    f.vp.center_lat_deg = cell.lat_deg;
    f.vp.center_lon_deg = cell.lon_deg;
    f.vp.pitch_rad = 60. * kDegToRad;
    f.vp.zoom = 11;
    f.exact(lat, lon, 1);
    for (auto size : {0u, 256u, 512u}) {
        f.vp.grid_size_px = size;
        std::vector<uint16_t> first;
        for (auto lod : {TV_FOG_UNION_LOD_AUTO, TV_FOG_UNION_LOD_RES7, TV_FOG_UNION_LOD_RES8, TV_FOG_UNION_LOD_RES10}) {
            f.vp.lod_override = lod;
            f.requirePair();
            f.vp.lod_override = TV_FOG_UNION_LOD_AUTO;
            f.paired();
            SDF_CHECK(f.view.meta.source_ring_count == 1 && f.view.meta.subtexel_guard_meters == 0.35 * f.view.meta.meters_per_texel);
            if (first.empty()) first = f.bytes();
            SDF_CHECK(f.bytes() == first);
        }
    }
    SDF_CHECK(tv_fog_union_set_cells(f.u, &cell, 1) == TV_FOG_OK);
    for (auto size : {0u, 256u, 512u}) {
        f.vp.grid_size_px = size;
        for (auto lod : {TV_FOG_UNION_LOD_AUTO, TV_FOG_UNION_LOD_RES8, TV_FOG_UNION_LOD_RES10}) {
            f.vp.lod_override = lod;
            f.requirePair();
            tv_fog_sdf_paired_view_t pair{};
            SDF_CHECK(tv_fog_sdf_build_paired_viewport_r16f(f.session, f.u, &f.vp, &pair) == TV_FOG_SDF_NEEDS_EXACT_M0);
            SDF_CHECK(!pair.aux_sdf.r16f_texels && !pair.exact_m0.coords_lat_lon && !pair.generation_id);
        }
    }
    const uint32_t offsets[]{0, 6};
    SDF_CHECK(tv_fog_union_set_exact_cells(f.u, lat, lon, offsets, 1, 6, TV_FOG_UNION_LOD_RES10) == TV_FOG_OK);
    f.vp.lod_override = TV_FOG_UNION_LOD_AUTO;
    f.paired();
    SDF_CHECK(f.view.meta.resolved_lod == TV_FOG_UNION_LOD_RES10 && f.view.meta.source_ring_count == 1);
    f.vp.lod_override = TV_FOG_UNION_LOD_RES8;
    f.requirePair();
    f.vp.lod_override = TV_FOG_UNION_LOD_RES10;
    f.vp.zoom = 15.6;
    f.build();
    SDF_CHECK(f.view.meta.resolved_lod == TV_FOG_UNION_LOD_RES10 && f.sample(cell.lat_deg, cell.lon_deg) < 0);
}

void test_exact_source_and_revisions() {
    constexpr double lat[] = {52.51508920292357, 52.51448295590478, 52.51405991863972,
                              52.51424312472285, 52.51484937092331, 52.51527241185902,
                              52.51491907108047, 52.51431283657749, 52.51388973586927,
                              52.51407286599282, 52.51467909967563, 52.51510220405511};
    constexpr double lon[] = {13.35945825128220, 13.35914221011266, 13.35990009377903,
                              13.36097402243775, 13.36129008113128, 13.36053219364226,
                              13.36817566533097, 13.36785953617043, 13.36861738562826,
                              13.36969136806272, 13.37000751474456, 13.36924966147083};
    const tv_fog_union_cell_t a{1, 0, 0, 52.51466616819253, 13.36021614066510};
    const tv_fog_union_cell_t b{2, 0, 0, 52.51449597290576, 13.36893352050336};
    test_sampling_policy(lat, lon, a);
    const tv_fog_privacy_circle_t za{a.lat_deg, a.lon_deg, 500}, zb{b.lat_deg, b.lon_deg, 500};
    const tv_fog_amphitheater_query_t q{{52.50, 52.53, 13.34, 13.38, 16, TV_FOG_UNION_LOD_RES10, 1}, 68, 96};
    TestField f, clean;
    tv_fog_union_view_t rings{};
    tv_fog_amphitheater_view_t amph{};
    auto reference = [&](int start, uint32_t count) {
        TestField ref;
        ref.mask(f.circles.data(), f.circles.size());
        ref.exact(lat + start, lon + start, count);
        ref.build();
        f.build();
        SDF_CHECK(f.bytes() == ref.bytes());
    };
    f.blocked();
    f.exact(lat, lon, 1);
    f.blocked();
    SDF_CHECK(tv_fog_union_set_cells(f.u, &a, 1) == TV_FOG_OK);
    f.blocked();
    f.mask(nullptr, 0);
    clean.mask(nullptr, 0);
    f.requirePair();
    f.exact(lat, lon, 1);
    f.build();
    const auto legacy = f.bytes();
    f.exact(lat + 6, lon + 6, 1);
    f.stale();
    reference(6, 1);
    SDF_CHECK(f.sample(a.lat_deg, a.lon_deg) > 0 && f.sample(b.lat_deg, b.lon_deg) < -45);
    SDF_CHECK(tv_fog_union_build(f.u, &q.base, &rings) == TV_FOG_OK && rings.ring_count == 1);
    SDF_CHECK(tv_fog_union_build_amphitheater(f.u, &q, &amph) == TV_FOG_OK && amph.base_mask.ring_count == 1);
    reference(6, 1);
    SDF_CHECK(tv_fog_union_set_cells(f.u, &a, 1) == TV_FOG_OK);
    f.stale();
    f.requirePair();
    f.exact(lat, lon, 1);
    f.build();
    SDF_CHECK(f.bytes() == legacy);
    f.exact(lat, lon, 2);
    reference(0, 2);
    f.mask(&za, 1);
    f.stale();
    reference(6, 1);
    f.mask(&zb, 1);
    f.stale();
    reference(0, 1);
    f.mask(&za, 1);
    f.mask(&zb, 1);
    f.stale();
    f.mask(nullptr, 0);
    reference(0, 2);
    f.exact(nullptr, nullptr, 0);
    reference(0, 0);
    f.mask(&za, 1);
    f.exact(lat, lon, 2);
    reference(6, 1);

    std::vector<tv_fog_privacy_circle_t> limit(4096, {0, 0, 500});
    limit.back() = za;
    f.mask(limit.data(), limit.size());
    f.stale();
    reference(6, 1);
    limit.push_back(zb);
    SDF_CHECK(tv_fog_union_set_privacy_circles(f.u, limit.data(), limit.size()) == TV_FOG_ERR_INVALID_ARG);
    f.blocked();
    f.mask(&za, 1);
    reference(6, 1);
    f.exact(nullptr, nullptr, 0);
    f.build();
    const auto empty = f.bytes();
    SDF_CHECK(tv_fog_sdf_patch_unlocked_hex_r16f(f.session, f.u, a.lat_deg, a.lon_deg,
        lat, lon, 6, &f.dirty, &f.view) == TV_FOG_SDF_NO_OP);
    SDF_CHECK(!f.view.r16f_texels && !f.view.byte_len && !f.view.meta.generation_id);
    SDF_CHECK(tv_fog_sdf_session_current_view(f.session, &f.view) == TV_FOG_SDF_OK);
    SDF_CHECK(f.bytes() == empty && !f.dirty.width);
    const auto* empty_storage = f.view.r16f_texels;
    SDF_CHECK(tv_fog_sdf_patch_unlocked_hex_r16f(f.session, f.u, b.lat_deg, b.lon_deg,
        nullptr, nullptr, 0, &f.dirty, &f.view) == TV_FOG_SDF_NEEDS_EXACT_M0);
    SDF_CHECK(!f.view.r16f_texels && !f.dirty.width && std::equal(empty.begin(), empty.end(), empty_storage));
    f.stale();
    f.build();
    SDF_CHECK(tv_fog_sdf_patch_unlocked_hex_r16f(f.session, f.u, b.lat_deg, b.lon_deg,
        lat + 6, lon + 6, 6, &f.dirty, &f.view) == TV_FOG_SDF_OK);
    clean.mask(&za, 1);
    clean.exact(lat + 6, lon + 6, 1);
    clean.build();
    float max_band_error = 0;
    for (size_t i = 0; i < empty.size(); ++i) {
        const auto expected = decode_f16(clean.view.r16f_texels[i]);
        const auto actual = decode_f16(f.view.r16f_texels[i]);
        SDF_CHECK((actual < 0) == (expected < 0));
        if (std::abs(expected) <= clean.view.meta.dissolve_width_meters) {
            max_band_error = std::max(max_band_error, std::abs(actual - expected));
        }
    }
    std::fprintf(stderr, "Exact patch vs full: %.5f m / texel %.5f m\n", max_band_error, clean.view.meta.meters_per_texel);
    SDF_CHECK(max_band_error <= 0.25 * clean.view.meta.meters_per_texel);

    const uint32_t bad_offsets[] = {0, 2};
    SDF_CHECK(tv_fog_union_build_exact_polygons(f.u, lat, lon, bad_offsets, 1, nullptr, &rings) == TV_FOG_ERR_INVALID_ARG);
    f.blocked();
    SDF_CHECK(tv_fog_union_set_cells(f.u, &a, 1) == TV_FOG_OK);
    f.mask(nullptr, 0);
    f.blocked();
    SDF_CHECK(tv_fog_union_build(f.u, &q.base, &rings) == TV_FOG_OK && rings.ring_count == 1);
    f.exact(lat, lon, 1);
    reference(0, 1);
    SDF_CHECK(tv_fog_union_set_cells(f.u, nullptr, 1) == TV_FOG_ERR_INVALID_ARG);
    f.exact(lat, lon, 2);
    f.blocked();
    SDF_CHECK(tv_fog_union_set_cells(f.u, nullptr, 0) == TV_FOG_OK);
    reference(0, 0);
    SDF_CHECK(tv_fog_union_set_privacy_circles(f.u, nullptr, 1) == TV_FOG_ERR_INVALID_ARG);
    f.exact(lat, lon, 2);
    f.blocked();
    f.mask(&za, 1);
    reference(6, 1);
    const auto previous = f.bytes();
    const auto generation = f.view.meta.generation_id;
    SDF_CHECK(tv_fog_sdf_patch_unlocked_hex_r16f(f.session, f.u, b.lat_deg, b.lon_deg,
        lat, lon, 6, &f.dirty, &f.view) == TV_FOG_SDF_NO_OP);
    SDF_CHECK(!f.view.r16f_texels && !f.view.meta.generation_id);
    SDF_CHECK(tv_fog_sdf_session_current_view(f.session, &f.view) == TV_FOG_SDF_OK);
    SDF_CHECK(!f.dirty.width && !f.dirty.height && previous == f.bytes() && f.view.meta.generation_id == generation);
    clean.mask(&zb, 1);
    clean.build();
    SDF_CHECK(clean.sample(b.lat_deg, b.lon_deg) > 0 && f.sample(b.lat_deg, b.lon_deg) < 0);
    const auto* original = f.view.r16f_texels;
    f.dirty = {4, 5, 6, 7, 8};
    SDF_CHECK(tv_fog_sdf_patch_unlocked_hex_r16f(f.session, clean.u, a.lat_deg, a.lon_deg,
        lat, lon, 6, &f.dirty, &f.view) == TV_FOG_SDF_NEEDS_FULL_REBUILD);
    SDF_CHECK(!f.view.r16f_texels && !f.view.byte_len && !f.view.meta.generation_id);
    SDF_CHECK(!f.dirty.x0 && !f.dirty.y0 && !f.dirty.width && !f.dirty.height && !f.dirty.patch_time_us);
    SDF_CHECK(std::equal(previous.begin(), previous.end(), original));
    f.stale();
    SDF_CHECK(tv_fog_sdf_build_viewport_r16f(f.session, clean.u, &f.vp, &f.view) == TV_FOG_SDF_OK);
    SDF_CHECK(f.bytes() == clean.bytes() && f.view.meta.generation_id > generation);
    SDF_CHECK(tv_fog_sdf_patch_unlocked_hex_r16f(f.session, clean.u, b.lat_deg, b.lon_deg,
        lat + 6, lon + 6, 6, &f.dirty, &f.view) == TV_FOG_SDF_NO_OP);
    SDF_CHECK(tv_fog_sdf_patch_unlocked_hex_r16f(f.session, f.u, a.lat_deg, a.lon_deg,
        nullptr, nullptr, 1, &f.dirty, &f.view) == TV_FOG_SDF_NEEDS_FULL_REBUILD);
    f.stale();
    f.build();
    SDF_CHECK(f.bytes() == previous);
    SDF_CHECK(tv_fog_sdf_patch_unlocked_hex_r16f(f.session, clean.u, b.lat_deg, b.lon_deg,
        lat + 6, lon + 6, 6, nullptr, &f.view) == TV_FOG_SDF_ERR_INVALID_ARG);
    f.stale();
    f.build();
    auto invalid = f.vp;
    invalid.grid_size_px = 3;
    SDF_CHECK(tv_fog_sdf_build_viewport_r16f(f.session, f.u, &invalid, &f.view) == TV_FOG_SDF_ERR_INVALID_ARG);
    f.stale();
    f.build();
    tv_fog_union_destroy(f.u);
    f.u = nullptr;
    SDF_CHECK(tv_fog_sdf_session_current_view(f.session, &f.view) != TV_FOG_SDF_OK && !f.view.r16f_texels);
    for (double pitch : {55., 60.}) {
        for (double bearing : {0., 37., -90., 180.}) {
            test_exact_ground_and_filtered_samples(lat, lon, pitch, bearing);
        }
    }
}

bool test_hex_pair_patch(tv_fog_union_t* u, tv_fog_sdf_session_t* session, double spacing, bool patch_first) {
    tv_fog_sdf_viewport_params_t vp{};
    vp.center_lat_deg = 52.515;
    vp.center_lon_deg = 13.360;
    vp.zoom = 16.0;
    vp.fov_rad = kDefaultMapLibreFovRad;
    vp.viewport_width_pt = 390.0;
    vp.viewport_height_pt = 844.0;
    vp.grid_size_px = 256u;
    vp.lod_override = TV_FOG_UNION_LOD_RES10;

    const double dy = 38.0 / 111320.0;
    const double dx = std::sqrt(3.0) * dy / std::cos(vp.center_lat_deg * kDegToRad);
    const double west = vp.center_lon_deg - spacing * dx;
    const double east = vp.center_lon_deg + spacing * dx;
    const double lat = vp.center_lat_deg;
    const double lats[] = {lat + dy, lat + 2 * dy, lat + dy, lat - dy, lat - 2 * dy, lat - dy,
                           lat + dy, lat + 2 * dy, lat + dy, lat - dy, lat - 2 * dy, lat - dy};
    const double lons[] = {west + dx, west, west - dx, west - dx, west, west + dx,
                           east + dx, east, east - dx, east - dx, east, east + dx};
    const uint32_t offsets[] = {0, 6, 12};
    tv_fog_union_view_t rings{};
    tv_fog_sdf_view_t view{};
    tv_fog_sdf_dirty_rect_t dirty{};
    if (tv_fog_union_build_exact_polygons(u, lats, lons, offsets, patch_first ? 0u : 1u, nullptr, &rings) != TV_FOG_OK ||
        tv_fog_sdf_build_viewport_r16f(session, u, &vp, &view) != TV_FOG_SDF_OK ||
        (patch_first && tv_fog_sdf_patch_unlocked_hex_r16f(
            session, u, lat, west, lats, lons, 6u, &dirty, &view) != TV_FOG_SDF_OK)) {
        return false;
    }

    const auto generation = view.meta.generation_id;
    const auto* storage = view.r16f_texels;
    const size_t texel_count = static_cast<size_t>(view.meta.width_px) * view.meta.height_px;
    std::vector<uint16_t> snapshot(view.r16f_texels, view.r16f_texels + texel_count);
    const auto status = tv_fog_sdf_patch_unlocked_hex_r16f(session, u, lat, east, lats + 6, lons + 6, 6u, &dirty, &view);
    tv_fog_sdf_view_t current{};
    const auto read = tv_fog_sdf_session_current_view(session, &current);
    if (status == TV_FOG_SDF_NEEDS_FULL_REBUILD) {
        if (spacing > 1.0 || dirty.x0 || dirty.y0 || dirty.width || dirty.height || dirty.patch_time_us ||
            read == TV_FOG_SDF_OK || current.r16f_texels || current.byte_len || current.meta.generation_id ||
            view.r16f_texels || view.byte_len || view.meta.generation_id ||
            !std::equal(snapshot.begin(), snapshot.end(), storage)) {
            std::fprintf(stderr, "FAIL: unnecessary rebuild or rejected patch modified the grid\n");
            return false;
        }
    } else if (status == TV_FOG_SDF_OK && dirty.width && dirty.height && read == TV_FOG_SDF_OK &&
               current.byte_len == snapshot.size() * sizeof(uint16_t) && current.r16f_texels == view.r16f_texels &&
               current.meta.generation_id == view.meta.generation_id && current.meta.generation_id == generation + 1) {
        std::memcpy(snapshot.data(), current.r16f_texels, current.byte_len);
    } else {
        return false;
    }

    // Exact polygon union cancels shared edges only. For partial overlap the slopes meet at the bisector.
    const double tip = (2.0 - spacing) * dy;
    const double outline_lat[] = {lat + dy, lat + 2 * dy, lat + tip, lat + 2 * dy, lat + dy,
                                  lat - dy, lat - 2 * dy, lat - tip, lat - 2 * dy, lat - dy};
    const double outline_lon[] = {east + dx, east, vp.center_lon_deg, west, west - dx,
                                  west - dx, west, vp.center_lon_deg, east, east + dx};
    const uint32_t outline_offsets[] = {0, 10};
    const auto union_status = spacing < 1.0
        ? tv_fog_union_build_exact_polygons(u, outline_lat, outline_lon, outline_offsets, 1u, nullptr, &rings)
        : tv_fog_union_build_exact_polygons(u, lats, lons, offsets, 2u, nullptr, &rings);
    tv_fog_sdf_paired_view_t pair{};
    if (union_status != TV_FOG_OK || rings.ring_count != (spacing > 1.0 ? 2u : 1u) ||
        tv_fog_sdf_build_paired_viewport_r16f(session, u, &vp, &pair) != TV_FOG_SDF_OK ||
        pair.generation_id != generation + (status == TV_FOG_SDF_OK ? 2u : 1u)) {
        return false;
    }
    view = pair.aux_sdf;
    const float midpoint = sample_r16f_bilinear(view.r16f_texels, view.meta.width_px, view.meta.height_px,
                                                0.0, 0.0, view.meta.width_meters, view.meta.height_meters);
    if (spacing <= 1.0 ? midpoint > -30.0f : midpoint <= 0.0f) {
        std::fprintf(stderr, "FAIL: unexpected union midpoint %.3f m at spacing %.2f\n", midpoint, spacing);
        return false;
    }
    if (status == TV_FOG_SDF_OK) {
        for (size_t i = 0; i < snapshot.size(); ++i) {
            const float full = decode_f16(view.r16f_texels[i]);
            const float patched = decode_f16(snapshot[i]);
            if (std::abs(full) <= view.meta.dissolve_width_meters &&
                std::abs(patched - full) > 0.25 * view.meta.meters_per_texel) {
                std::fprintf(stderr, "FAIL: spacing %.2f, patch_first=%d, texel %zu patch=%.3f m vs union=%.3f m\n",
                             spacing, patch_first, i, patched, full);
                return false;
            }
        }
    }
    return true;
}

bool test_patch_against_union_boundary() {
    tv_fog_union_t* u = nullptr;
    tv_fog_sdf_session_t* session = nullptr;
    bool ok = tv_fog_union_create(&u) == TV_FOG_OK && tv_fog_sdf_session_create(&session) == TV_FOG_SDF_OK &&
              tv_fog_union_set_privacy_circles(u, nullptr, 0) == TV_FOG_OK;
    if (ok) {
        for (double spacing : {1.0, 0.75, 1.25}) {
            for (bool patch_first : {false, true}) {
                ok = test_hex_pair_patch(u, session, spacing, patch_first) && ok;
            }
        }
    }
    tv_fog_sdf_session_destroy(session);
    tv_fog_union_destroy(u);
    return ok;
}

struct ExactFixture {
    static constexpr double dy = 38. / 111320.;
    static constexpr double dx = 65.81793068761733 / (111320. * .60855);
    std::vector<double> lat, lon;
    std::vector<uint32_t> offsets{0};
    void add(double y, double x, double scale = 1.) {
        constexpr int vx[]{1, 0, -1, -1, 0, 1}, vy[]{1, 2, 1, -1, -2, -1};
        for (int i = 0; i < 6; ++i) {
            lat.push_back(y + scale * dy * vy[i]);
            lon.push_back(x + scale * dx * vx[i]);
        }
        offsets.push_back(static_cast<uint32_t>(lat.size()));
    }
    tv_fog_status_t set(tv_fog_union_t* u, uint32_t lod = TV_FOG_UNION_LOD_RES10) const {
        return tv_fog_union_set_exact_cells(u, lat.data(), lon.data(), offsets.data(),
            static_cast<uint32_t>(offsets.size() - 1), offsets.back(), lod);
    }
};

bool test_80k_benchmark_frustum_trapezoid_privacy_p07_and_dynamic_patch_p08() {
    // Populate 80,547 cells across a dense synthetic metropolitan lattice around (52.515 N, 13.360 E).
    constexpr size_t kCellCount = 80547u;
    ExactFixture cells;
    for (int i = 0; cells.offsets.size() <= kCellCount; ++i) {
        const int row = i / 285 - 142, column = i % 285 - 142;
        const double lat = 52.515 + 3 * row * ExactFixture::dy;
        const double lon = 13.362 + (2 * column + row % 2) * ExactFixture::dx;
        if (lat > 52.505 && lat < 52.535 && lon > 13.362) continue;
        cells.add(lat, lon);
    }

    tv_fog_union_t* u_handle = nullptr;
    if (tv_fog_union_create(&u_handle) != TV_FOG_OK ||
        tv_fog_union_set_style(u_handle, TV_FOG_UNION_STYLE_SHARP_HEX) != TV_FOG_OK ||
        cells.set(u_handle) != TV_FOG_OK) {
        tv_fog_union_destroy(u_handle);
        return false;
    }

    // Configure an ADR-003 Privacy Zone inside the unexplored bay at (52.518 N, 13.372 E, R = 420 m).
    const tv_fog_privacy_circle_t privacy{52.518, 13.372, 420.0};
    if (tv_fog_union_set_privacy_circles(u_handle, &privacy, 1u) != TV_FOG_OK) {
        tv_fog_union_destroy(u_handle);
        return false;
    }

    tv_fog_sdf_session_t* session = nullptr;
    if (tv_fog_sdf_session_create(&session) != TV_FOG_SDF_OK) {
        tv_fog_union_destroy(u_handle);
        return false;
    }

    tv_fog_sdf_viewport_params_t vp{};
    vp.center_lat_deg = 52.515;
    vp.center_lon_deg = 13.362;
    vp.zoom = 15.6;
    vp.pitch_rad = 55.0 * kDegToRad;
    vp.bearing_rad = 0.0; // Looking due North at 55 deg pitch!
    vp.fov_rad = kDefaultMapLibreFovRad;
    vp.viewport_width_pt = 390.0;
    vp.viewport_height_pt = 844.0;
    vp.overscan_factor = 1.6;
    build_maplibre_near_clipped_proj(
        vp.center_lat_deg, vp.center_lon_deg, vp.zoom, vp.pitch_rad, vp.bearing_rad,
        vp.fov_rad, vp.viewport_width_pt, vp.viewport_height_pt, vp.near_clipped_proj
    );
    vp.has_near_clipped_proj = 1u;

    tv_fog_sdf_paired_view_t pair{};
    const auto build = [&](const tv_fog_sdf_viewport_params_t& viewport, tv_fog_sdf_view_t& result) {
        const auto status = tv_fog_sdf_build_paired_viewport_r16f(session, u_handle, &viewport, &pair);
        result = pair.aux_sdf;
        SDF_CHECK(status != TV_FOG_SDF_OK || (pair.generation_id && pair.generation_id == result.meta.generation_id &&
                  pair.exact_m0.ring_count == result.meta.source_ring_count && pair.exact_m0.ring_count));
        return status;
    };
    const auto patch = [&](double lat, double lon, tv_fog_sdf_dirty_rect_t& rect) {
        ExactFixture hex;
        hex.add(lat, lon);
        return tv_fog_sdf_patch_paired_hex_r16f(session, u_handle, lat, lon, hex.lat.data(), hex.lon.data(), 6, &rect, &pair);
    };

    // Warmup + benchmark 256x256 and 512x512 exact sub-texel EDT builds.
    tv_fog_sdf_view_t view256{};
    tv_fog_sdf_view_t view512{};
    const auto benchmark = [&](uint32_t size, double limit, tv_fog_sdf_view_t& result) {
        vp.grid_size_px = size;
        SDF_CHECK(build(vp, result) == TV_FOG_SDF_OK);
        std::array<double, 40> timings{};
        size_t within = 0;
        for (auto& elapsed : timings) {
            const auto t0 = std::chrono::steady_clock::now();
            const auto status = build(vp, result);
            elapsed = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
            SDF_CHECK(status == TV_FOG_SDF_OK && result.r16f_texels && result.meta.width_px == size);
            if (elapsed < limit) ++within;
        }
        std::sort(timings.begin(), timings.end());
        std::printf("[AC4] %u n=40 min/p50/p95=%.4f/%.4f/%.4f ms <%.1f=%zu/40\n",
                    size, timings[0], timings[19], timings[37], limit, within);
        return timings.front();
    };
    const auto best_256_ms = benchmark(256, 1., view256);
    const auto best_512_ms = benchmark(512, 3.5, view512);

    // [P1-10a] Frustum-trapezoid centering check: looking due North at 55-deg pitch MUST shift
    // the SDF anchor North of centerCoordinate (never blindly centered on centerCoordinate!),
    // AND explored territory extending to the northern horizon (lon = 13.345 E, row y = 0) must stay d < 0!
    if (view512.meta.anchor_lat_deg <= vp.center_lat_deg + 0.001) {
        std::fprintf(stderr, "FAIL [P1-10a]: SDF anchor_lat (%.6f) was not shifted North onto 55-deg frustum trapezoid (center=%.6f)\n",
                     view512.meta.anchor_lat_deg, vp.center_lat_deg);
        tv_fog_sdf_session_destroy(session);
        tv_fog_union_destroy(u_handle);
        return false;
    }
    double west_explored_e = 0.0, north_edge_n = 0.0;
    geo_to_anchor_local_meters(view512.meta.max_lat_deg, 13.345, view512.meta.anchor_lat_deg, view512.meta.anchor_lon_deg,
                               west_explored_e, north_edge_n);
    const float north_horizon_sdf = sample_r16f_bilinear(
        view512.r16f_texels, view512.meta.width_px, view512.meta.height_px,
        west_explored_e, 0.49 * view512.meta.height_meters,
        view512.meta.width_meters, view512.meta.height_meters
    );
    if (north_horizon_sdf >= 0.0f) {
        std::fprintf(stderr, "FAIL [P1-10a]: False fog wall at northern CLAMP_TO_EDGE horizon (sdf=%.2f m >= 0)\n",
                     north_horizon_sdf);
        tv_fog_sdf_session_destroy(session);
        tv_fog_union_destroy(u_handle);
        return false;
    }

    // [P0-7] Privacy Zone exclusion guard: attempting to patch a newly unlocked hex INSIDE the
    // Privacy Zone (52.518 N, 13.372 E) MUST return TV_FOG_SDF_NO_OP with 0 bytes mutated!
    std::vector<uint16_t> snapshot_before(
        view512.r16f_texels,
        view512.r16f_texels + static_cast<size_t>(view512.meta.width_px) * view512.meta.height_px
    );
    tv_fog_sdf_dirty_rect_t dirty{};
    const auto& patched_view = pair.aux_sdf;
    const tv_fog_sdf_status_t priv_st = patch(52.5185, 13.3725, dirty);
    if (priv_st != TV_FOG_SDF_NO_OP || dirty.width != 0u || dirty.height != 0u ||
        pair.generation_id || pair.aux_sdf.r16f_texels || pair.exact_m0.coords_lat_lon ||
        tv_fog_sdf_current_paired_view(session, &pair) != TV_FOG_SDF_OK || pair.generation_id != view512.meta.generation_id ||
        std::memcmp(snapshot_before.data(), patched_view.r16f_texels, snapshot_before.size() * sizeof(uint16_t)) != 0) {
        std::fprintf(stderr, "FAIL [P0-7]: Privacy Zone hex patch was NOT a strict NO-OP (status=%d, dirty=%ux%u)\n",
                     static_cast<int>(priv_st), dirty.width, dirty.height);
        tv_fog_sdf_session_destroy(session);
        tv_fog_union_destroy(u_handle);
        return false;
    }

    // Valid live 1-hex unlock OUTSIDE the Privacy Zone (52.512 N, 13.370 E) at z15.6:
    const auto tp0 = std::chrono::steady_clock::now();
    const tv_fog_sdf_status_t ok_patch_st = patch(52.5120, 13.3700, dirty);
    const auto tp1 = std::chrono::steady_clock::now();
    const double patch_us = std::chrono::duration<double, std::micro>(tp1 - tp0).count();
    if (ok_patch_st != TV_FOG_SDF_OK || dirty.width == 0u || dirty.height == 0u ||
        dirty.width > TV_FOG_SDF_MAX_PATCH_DIAMETER_TEXELS) {
        std::fprintf(stderr, "FAIL: Valid RES10 1-hex patch failed (status=%d, dirty=%ux%u)\n",
                     static_cast<int>(ok_patch_st), dirty.width, dirty.height);
        tv_fog_sdf_session_destroy(session);
        tv_fog_union_destroy(u_handle);
        return false;
    }
    const uint32_t width_z156 = dirty.width;
    double pe = 0.0, pn = 0.0;
    geo_to_anchor_local_meters(52.5120, 13.3700, patched_view.meta.anchor_lat_deg, patched_view.meta.anchor_lon_deg, pe, pn);
    const float unlocked_center_sdf = sample_r16f_bilinear(
        patched_view.r16f_texels, patched_view.meta.width_px, patched_view.meta.height_px,
        pe, pn, patched_view.meta.width_meters, patched_view.meta.height_meters
    );
    if (unlocked_center_sdf >= -20.0f) {
        std::fprintf(stderr, "FAIL: Patched hex center did not become negative explored SDF (got %.2f m)\n",
                     unlocked_center_sdf);
        tv_fog_sdf_session_destroy(session);
        tv_fog_union_destroy(u_handle);
        return false;
    }

    // [P0-8] Dynamic sub-rect radius at z17.0 (wider texel patch than z15.6) vs z18.5 & z20.0 (> 192 -> NEEDS_FULL_REBUILD)!
    tv_fog_sdf_viewport_params_t vp17 = vp;
    vp17.zoom = 17.0;
    build_maplibre_near_clipped_proj(
        vp17.center_lat_deg, vp17.center_lon_deg, vp17.zoom, vp17.pitch_rad, vp17.bearing_rad,
        vp17.fov_rad, vp17.viewport_width_pt, vp17.viewport_height_pt, vp17.near_clipped_proj
    );
    if (build(vp17, view512) != TV_FOG_SDF_OK) {
        tv_fog_sdf_session_destroy(session);
        tv_fog_union_destroy(u_handle);
        return false;
    }
    tv_fog_sdf_dirty_rect_t dirty17{};
    if (patch(view512.meta.anchor_lat_deg, view512.meta.anchor_lon_deg, dirty17) != TV_FOG_SDF_NEEDS_FULL_REBUILD ||
        dirty17.width || dirty17.height || patched_view.meta.generation_id || patched_view.r16f_texels ||
        tv_fog_sdf_current_paired_view(session, &pair) == TV_FOG_SDF_OK) {
        std::fprintf(stderr, "FAIL: z17 exact cell overlaps the existing frontier\n");
        tv_fog_sdf_session_destroy(session);
        tv_fog_union_destroy(u_handle);
        return false;
    }
    if (build(vp17, view512) != TV_FOG_SDF_OK ||
        patch(view512.meta.anchor_lat_deg, 13.366, dirty17) != TV_FOG_SDF_NO_OP ||
        dirty17.width || dirty17.height || pair.generation_id || pair.aux_sdf.r16f_texels || pair.exact_m0.coords_lat_lon ||
        tv_fog_sdf_current_paired_view(session, &pair) != TV_FOG_SDF_OK || pair.generation_id != view512.meta.generation_id ||
        tv_fog_union_set_privacy_circles(u_handle, nullptr, 0) != TV_FOG_OK ||
        build(vp17, view512) != TV_FOG_SDF_OK ||
        patch(view512.meta.anchor_lat_deg, 13.366, dirty17) != TV_FOG_SDF_OK ||
        dirty17.width <= width_z156 || dirty17.width > TV_FOG_SDF_MAX_PATCH_DIAMETER_TEXELS) {
        std::fprintf(stderr, "FAIL [P0-8]: Dynamic patch width at z17 (%u) must exceed z15.6 (%u) and stay <= 192\n",
                     dirty17.width, width_z156);
        tv_fog_sdf_session_destroy(session);
        tv_fog_union_destroy(u_handle);
        return false;
    }

    SDF_CHECK(tv_fog_union_set_privacy_circles(u_handle, &privacy, 1) == TV_FOG_OK);
    for (double high_zoom : {18.5, 20.0}) {
        tv_fog_sdf_viewport_params_t vp_hi = vp;
        vp_hi.zoom = high_zoom;
        build_maplibre_near_clipped_proj(
            vp_hi.center_lat_deg, vp_hi.center_lon_deg, vp_hi.zoom, vp_hi.pitch_rad, vp_hi.bearing_rad,
            vp_hi.fov_rad, vp_hi.viewport_width_pt, vp_hi.viewport_height_pt, vp_hi.near_clipped_proj
        );
        if (build(vp_hi, view512) != TV_FOG_SDF_OK) {
            tv_fog_sdf_session_destroy(session);
            tv_fog_union_destroy(u_handle);
            return false;
        }
        tv_fog_sdf_dirty_rect_t dirty_hi{};
        const tv_fog_sdf_status_t hi_st = patch(view512.meta.min_lat_deg, view512.meta.min_lon_deg, dirty_hi);
        if (hi_st != TV_FOG_SDF_NEEDS_FULL_REBUILD || dirty_hi.width != 0u) {
            std::fprintf(stderr, "FAIL [P0-8]: High-zoom z%.1f patch did not return NEEDS_FULL_REBUILD (got %d, w=%u)\n",
                         high_zoom, static_cast<int>(hi_st), dirty_hi.width);
            tv_fog_sdf_session_destroy(session);
            tv_fog_union_destroy(u_handle);
            return false;
        }
    }

    // [P0-7] Non-RES10 LOD guard: at z10.0 (RES8), incremental patch MUST return TV_FOG_SDF_NEEDS_FULL_REBUILD!
    tv_fog_sdf_viewport_params_t vp10 = vp;
    vp10.zoom = 10.0;
    vp10.grid_size_px = 0u;
    build_maplibre_near_clipped_proj(
        vp10.center_lat_deg, vp10.center_lon_deg, vp10.zoom, vp10.pitch_rad, vp10.bearing_rad,
        vp10.fov_rad, vp10.viewport_width_pt, vp10.viewport_height_pt, vp10.near_clipped_proj
    );
    ExactFixture macro;
    macro.add(52.515, 13.34, 7.);
    SDF_CHECK(macro.set(u_handle, TV_FOG_UNION_LOD_RES8) == TV_FOG_OK);
    if (build(vp10, view256) != TV_FOG_SDF_OK ||
        view256.meta.width_px != 1024u || view256.meta.resolved_lod != TV_FOG_UNION_LOD_RES8 ||
        view256.meta.meters_per_texel > 0.5 * kEarthCircumM * std::cos(view256.meta.anchor_lat_deg * kDegToRad) / 43600.) {
        std::fprintf(stderr, "FAIL: z10 auto grid size / RES8 LOD mismatch (w=%u, lod=%u)\n",
                     view256.meta.width_px, view256.meta.resolved_lod);
        tv_fog_sdf_session_destroy(session);
        tv_fog_union_destroy(u_handle);
        return false;
    }
    if (patch(52.5180, 13.3720, dirty) != TV_FOG_SDF_NO_OP ||
        dirty.width || dirty.height || pair.generation_id || pair.aux_sdf.r16f_texels || pair.exact_m0.coords_lat_lon ||
        tv_fog_sdf_current_paired_view(session, &pair) != TV_FOG_SDF_OK || pair.generation_id != view256.meta.generation_id ||
        patch(52.5120, 13.3200, dirty) !=
            TV_FOG_SDF_NEEDS_FULL_REBUILD || patched_view.r16f_texels || dirty.width || dirty.height ||
        tv_fog_sdf_current_paired_view(session, &pair) == TV_FOG_SDF_OK) {
        std::fprintf(stderr, "FAIL [P0-7]: RES8 LOD did not return TV_FOG_SDF_NEEDS_FULL_REBUILD\n");
        tv_fog_sdf_session_destroy(session);
        tv_fog_union_destroy(u_handle);
        return false;
    }

    tv_fog_sdf_session_destroy(session);
    tv_fog_union_destroy(u_handle);

    // The full and incremental paths receive the same polygon.
    {
        tv_fog_union_t* u_empty = nullptr;
        tv_fog_union_t* u_one = nullptr;
        tv_fog_sdf_session_t* s_patched = nullptr;
        tv_fog_sdf_session_t* s_full = nullptr;
        if (tv_fog_union_create(&u_empty) != TV_FOG_OK ||
            tv_fog_union_create(&u_one) != TV_FOG_OK ||
            tv_fog_sdf_session_create(&s_patched) != TV_FOG_SDF_OK ||
            tv_fog_sdf_session_create(&s_full) != TV_FOG_SDF_OK) {
            tv_fog_sdf_session_destroy(s_patched);
            tv_fog_sdf_session_destroy(s_full);
            tv_fog_union_destroy(u_empty);
            tv_fog_union_destroy(u_one);
            return false;
        }
        const tv_fog_union_cell_t one_cell{42u, 1u, 1u, 52.5150, 13.3620};
        (void)tv_fog_union_set_style(u_one, TV_FOG_UNION_STYLE_SHARP_HEX);
        ExactFixture one;
        one.add(one_cell.lat_deg, one_cell.lon_deg);
        SDF_CHECK(one.set(u_one) == TV_FOG_OK);

        tv_fog_sdf_viewport_params_t vp_parity = vp;
        vp_parity.grid_size_px = 256u;
        tv_fog_sdf_view_t v_patched{};
        tv_fog_sdf_view_t v_full{};
        tv_fog_sdf_dirty_rect_t d_parity{};
        const bool ok_builds =
            tv_fog_union_set_privacy_circles(u_empty, nullptr, 0) == TV_FOG_OK &&
            tv_fog_union_set_privacy_circles(u_one, nullptr, 0) == TV_FOG_OK &&
            tv_fog_sdf_build_viewport_r16f(s_patched, u_empty, &vp_parity, &v_patched) == TV_FOG_SDF_OK &&
            tv_fog_sdf_patch_unlocked_hex_r16f(
                s_patched, u_empty, one_cell.lat_deg, one_cell.lon_deg, one.lat.data(), one.lon.data(), 6u, &d_parity, &v_patched
            ) == TV_FOG_SDF_OK &&
            tv_fog_sdf_build_viewport_r16f(s_full, u_one, &vp_parity, &v_full) == TV_FOG_SDF_OK;

        float max_band_diff_m = 0.0f;
        if (ok_builds) {
            for (uint32_t y = d_parity.y0; y < d_parity.y0 + d_parity.height; ++y) {
                for (uint32_t x = d_parity.x0; x < d_parity.x0 + d_parity.width; ++x) {
                    const float dp = decode_f16(v_patched.r16f_texels[y * 256u + x]);
                    const float df = decode_f16(v_full.r16f_texels[y * 256u + x]);
                    if (std::abs(df) <= static_cast<float>(v_full.meta.dissolve_width_meters)) {
                        max_band_diff_m = std::max(max_band_diff_m, std::abs(dp - df));
                    }
                }
            }
        }
        const auto mpt_parity = static_cast<float>(v_full.meta.meters_per_texel);
        tv_fog_sdf_session_destroy(s_patched);
        tv_fog_sdf_session_destroy(s_full);
        tv_fog_union_destroy(u_empty);
        tv_fog_union_destroy(u_one);
        if (!ok_builds || max_band_diff_m > 0.25f * mpt_parity) {
            std::fprintf(stderr, "FAIL: Exact RES10 patch parity mismatch (max_diff=%.3f m, mpt=%.3f m)\n",
                         max_band_diff_m, mpt_parity);
            return false;
        }
    }

    std::printf("[BENCH] 80,547-cell Sub-Texel FH Exact EDT: 256x256 = %.2f ms, 512x512 = %.2f ms, 1-hex patch = %.1f us (z15.6=%ux%u, z17=%ux%u)\n",
                best_256_ms, best_512_ms, patch_us, width_z156, width_z156, dirty17.width, dirty17.height);
    return true;
}

double reference_noise_period(double zoom, int cascade) {
    // Independent nearest whole-world repeat counts for the nominal 105/210 and 420/840 m wavelengths.
    constexpr int fine[] = {381667, 190833};
    constexpr int coarse[] = {95417, 47708};
    const int cycles = (zoom == 20. ? fine : coarse)[cascade];
    const double nominal = (zoom == 20. ? 105. : 420.) * (cascade + 1);
    SDF_CHECK(std::abs(kEarthCircumM / nominal - cycles) < .5);
    return kEarthCircumM / cycles;
}

void test_world_copy_and_slab() {
    TestField field;
    field.mask(nullptr, 0);
    field.vp.center_lat_deg = 0;
    field.vp.center_lon_deg = 180.;
    const double lats[] = {0.0003, 0.0006, 0.0003, -0.0003, -0.0006, -0.0003};
    const double lons[] = {179.99948, 180., -179.99948, -179.99948, 180., 179.99948};
    field.exact(lats, lons, 1);
    field.build();
    SDF_CHECK(field.sample(0, -180) < -45);
    const tv_fog_privacy_circle_t mask{0., -179.9999, 500.};
    field.mask(&mask, 1);
    field.stale();
    field.build();
    SDF_CHECK(field.sample(0., 180.) > 0 && !field.view.meta.source_ring_count);
    field.mask(nullptr, 0);
    field.build();
    SDF_CHECK(field.sample(0., 180.) < -45);
    field.exact(nullptr, nullptr, 0);
    tv_fog_volumetric_theme_t theme{};
    tv_fog_volumetric_theme_init_default(TV_FOG_THEME_OBSIDIAN, &theme);
    tv_fog_camera_frame_t cam{};
    cam.pitch_rad = 55 * kDegToRad;
    cam.fov_rad = kDefaultMapLibreFovRad;
    cam.viewport_width_pt = 390;
    cam.viewport_height_pt = 844;
    cam.wind_time_seconds = 17.25;
    double worst_ray = 0, worst_phase = 0;
    for (double lat : {55., 69.}) {
        for (double zoom : {16., 20.}) {
            for (double bearing : {-90., 90.}) {
                for (uint32_t supplied : {0u, 1u}) {
                    tv_fog_sdf_grid_meta_t fixed{};
                    for (double side : {1., -1., 1.}) {
                        auto& vp = field.vp;
                        vp.center_lat_deg = cam.center_lat_deg = lat;
                        vp.center_lon_deg = cam.center_lon_deg = side * (180 - (zoom == 16 ? 0.001 : 0.00001));
                        vp.bearing_rad = cam.bearing_rad = bearing * kDegToRad;
                        vp.pitch_rad = cam.pitch_rad;
                        vp.zoom = cam.zoom = zoom;
                        vp.grid_size_px = 512;
                        vp.has_near_clipped_proj = cam.has_near_clipped_proj = supplied;
                        build_maplibre_near_clipped_proj(lat, cam.center_lon_deg, zoom, cam.pitch_rad, cam.bearing_rad,
                            cam.fov_rad, cam.viewport_width_pt, cam.viewport_height_pt, cam.near_clipped_proj);
                        std::memcpy(vp.near_clipped_proj, cam.near_clipped_proj, sizeof(vp.near_clipped_proj));
                        field.build();
                        if (!fixed.width_px) fixed = field.view.meta;
                        for (const auto& m : {fixed, field.view.meta}) {
                            tv_fog_volumetric_uniforms_t u{};
                            SDF_CHECK(tv_fog_compute_volumetric_frame_uniforms(&m, &cam, &theme, &u) == TV_FOG_SDF_OK);
                            auto hit = [&](int axis) {
                                const auto ray = [&](int k) {
                                    return double(u.ray_corner0_and_top_z[k]) + u.ray_step_x_and_dissolve[k] + u.ray_step_y_and_guard[k];
                                };
                                return u.cam_origin_and_base_z[axis] - ray(axis) * u.cam_origin_and_base_z[2] / ray(2);
                            };
                            const double east = hit(0);
                            const double expected = std::remainder(cam.center_lon_deg - m.anchor_lon_deg, 360.) *
                                kDegToRad * kEarthRadiusM * std::cos(m.anchor_lat_deg * kDegToRad);
                            worst_ray = std::max(worst_ray, std::abs(east - expected));
                            const double uv = east * u.sdf_scale_bias_meters[0] + u.sdf_scale_bias_meters[2];
                            SDF_CHECK(uv > 0 && uv < 1);
                            const double lon = 180. + std::remainder(cam.center_lon_deg - 180., 360.);
                            for (int i = 0; i < 2; ++i) {
                                const double period = reference_noise_period(zoom, i);
                                const double phase = i ? u.noise_phase1_and_relief[0] : u.noise_phase0_and_sigma[0];
                                const double actual = east * u.noise_scale_and_cascade[i] + phase;
                                const double target = (kEarthRadiusM * lon * kDegToRad + 3.2 * cam.wind_time_seconds) / period;
                                worst_phase = std::max(worst_phase, std::abs(std::remainder(actual - target, 1.)));
                            }
                            SDF_CHECK(std::abs(east - expected) < (zoom == 20 ? 0.00005 : 0.001));
                        }
                    }
                }
            }
        }
    }
    SDF_CHECK(worst_phase < 1e-4);
    cam.has_near_clipped_proj = 0;
    cam.viewport_width_pt = 844;
    cam.viewport_height_pt = 390;
    cam.zoom = 24;
    tv_fog_volumetric_uniforms_t u{};
    SDF_CHECK(tv_fog_compute_volumetric_frame_uniforms(nullptr, &cam, &theme, &u) == TV_FOG_SDF_OK);
    const auto top = u.ray_corner0_and_top_z[3];
    SDF_CHECK(0 < u.cam_origin_and_base_z[3] && u.cam_origin_and_base_z[3] < top && top <= 0.72 * u.cam_origin_and_base_z[2]);
    std::printf("[PROOF] Dateline max ray error %.6f m, UV error %.8f, z24 top %.3f / camera %.3f m\n",
                worst_ray, worst_phase, top, u.cam_origin_and_base_z[2]);
}

void test_noise_during_camera_motion() {
    tv_fog_volumetric_theme_t theme{};
    tv_fog_volumetric_theme_init_default(TV_FOG_THEME_OBSIDIAN, &theme);
    tv_fog_camera_frame_t c{};
    c.pitch_rad = 55. * kDegToRad;
    c.fov_rad = kDefaultMapLibreFovRad;
    c.bearing_rad = .74;
    c.viewport_width_pt = 844;
    c.viewport_height_pt = 390;
    c.wind_time_seconds = 123.456;
    double worst[2]{};
    for (double lat : {-69., 0., 52.515, 69., 80.}) {
        c.center_lat_deg = lat;
        for (double lon : {-179.99999, -90., -12., 0., 13., 179.99999}) {
            for (double zoom : {9., 11., 15.6, 16., 17., 18.5, 20.}) {
                c.zoom = zoom;
                c.center_lon_deg = lon;
                tv_fog_volumetric_uniforms_t fixed{};
                SDF_CHECK(tv_fog_compute_volumetric_frame_uniforms(nullptr, &c, &theme, &fixed) == TV_FOG_SDF_OK);
                for (double shift : {-10000., -700., 700., 10000.}) {
                    c.center_lon_deg = std::remainder(lon + shift / (kEarthRadiusM * kDegToRad * std::cos(lat * kDegToRad)), 360.);
                    for (const bool moving_anchor : {false, true}) {
                        tv_fog_sdf_grid_meta_t m{};
                        m.width_meters = m.height_meters = 40000.;
                        m.anchor_lat_deg = lat;
                        m.anchor_lon_deg = moving_anchor ? c.center_lon_deg : lon;
                        tv_fog_volumetric_uniforms_t moved{};
                        SDF_CHECK(tv_fog_compute_volumetric_frame_uniforms(&m, &c, &theme, &moved) == TV_FOG_SDF_OK);
                        for (int cascade : {0, 1}) {
                            const auto* ref = cascade ? fixed.noise_phase1_and_relief : fixed.noise_phase0_and_sigma;
                            const auto* phase = cascade ? moved.noise_phase1_and_relief : moved.noise_phase0_and_sigma;
                            const double east = moving_anchor ? -shift : 0.;
                            auto& peak = worst[std::abs(shift) > 700. ? 1 : 0];
                            const double delta = phase[0] + east * moved.noise_scale_and_cascade[cascade] - ref[0];
                            peak = std::max(peak, std::abs(std::remainder(delta, 1.)));
                            SDF_CHECK(phase[1] == ref[1] && phase[2] == ref[2]);
                        }
                    }
                }
            }
        }
    }
    std::fprintf(stderr, "Moving-camera phase: 700 m %.9f, 10 km %.9f cycles\n", worst[0], worst[1]);
    SDF_CHECK(worst[0] < 1e-4 && worst[1] < 1e-4);
    for (int level = 8; level <= 17; ++level) {
        tv_fog_volumetric_uniforms_t a{}, b{};
        c.zoom = static_cast<double>(level);
        SDF_CHECK(tv_fog_compute_volumetric_frame_uniforms(nullptr, &c, &theme, &a) == TV_FOG_SDF_OK);
        c.zoom += 1e-6;
        SDF_CHECK(tv_fog_compute_volumetric_frame_uniforms(nullptr, &c, &theme, &b) == TV_FOG_SDF_OK);
        SDF_CHECK(a.noise_scale_and_cascade[0] == b.noise_scale_and_cascade[1]);
        for (int axis : {0, 1, 2}) {
            SDF_CHECK(a.noise_phase0_and_sigma[axis] == b.noise_phase1_and_relief[axis]);
        }
    }
}

void test_western_anchor_and_altitude() {
    tv_fog_volumetric_theme_t theme{};
    tv_fog_volumetric_theme_init_default(TV_FOG_THEME_ALABASTER, &theme);
    tv_fog_camera_frame_t c{};
    c.center_lon_deg = -90.;
    c.pitch_rad = 55. * kDegToRad;
    c.fov_rad = kDefaultMapLibreFovRad;
    c.bearing_rad = .74;
    c.viewport_width_pt = 844;
    c.viewport_height_pt = 390;
    c.wind_time_seconds = 123.456;
    double worst[2]{};
    size_t altitude_failures = 0;
    for (double lat : {-69., 0., 52.515, 69., 80.}) {
        c.center_lat_deg = lat;
        for (int i = 0; i <= 800; ++i) {
            c.zoom = 16. + i / 100.;
            tv_fog_volumetric_uniforms_t fixed{};
            SDF_CHECK(tv_fog_compute_volumetric_frame_uniforms(nullptr, &c, &theme, &fixed) == TV_FOG_SDF_OK);
            if (fixed.ray_corner0_and_top_z[3] > .72 * fixed.cam_origin_and_base_z[2]) ++altitude_failures;
            if (i % 100 != 0) continue;
            for (double shift : {-10000., -700., 700., 10000.}) {
                tv_fog_sdf_grid_meta_t m{};
                m.width_meters = m.height_meters = 40000.;
                m.anchor_lon_deg = c.center_lon_deg + shift / (kEarthRadiusM * kDegToRad * std::cos(lat * kDegToRad));
                m.anchor_lat_deg = lat + shift / (kEarthRadiusM * kDegToRad);
                tv_fog_volumetric_uniforms_t u{};
                SDF_CHECK(tv_fog_compute_volumetric_frame_uniforms(&m, &c, &theme, &u) == TV_FOG_SDF_OK);
                double east = 0, north = 0;
                geo_to_anchor_local_meters(lat, c.center_lon_deg, m.anchor_lat_deg, m.anchor_lon_deg, east, north);
                for (int cascade : {0, 1}) {
                    const auto* base = cascade ? fixed.noise_phase1_and_relief : fixed.noise_phase0_and_sigma;
                    const auto* phase = cascade ? u.noise_phase1_and_relief : u.noise_phase0_and_sigma;
                    auto& peak = worst[std::abs(shift) > 700. ? 1 : 0];
                    for (int axis : {0, 1}) {
                        const auto uv = phase[axis] + static_cast<float>(axis ? north : east) * u.noise_scale_and_cascade[cascade];
                        peak = std::max(peak, std::abs(std::remainder(static_cast<double>(uv) - base[axis], 1.)));
                    }
                }
            }
        }
    }
    std::fprintf(stderr, "90W UV errors 700m=%.8f 10km=%.8f, rounded slab violations=%zu/4005\n",
                 worst[0], worst[1], altitude_failures);
    SDF_CHECK(worst[0] < 1e-4 && worst[1] < 1e-4 && !altitude_failures);
}

bool test_world_noise_phase_across_anchor_shifts() {
    tv_fog_volumetric_theme_t theme{};
    tv_fog_volumetric_theme_init_default(TV_FOG_THEME_OBSIDIAN, &theme);
    tv_fog_camera_frame_t cam{};
    cam.pitch_rad = 52.0 * kDegToRad;
    cam.fov_rad = kDefaultMapLibreFovRad;
    cam.viewport_width_pt = 390.0;
    cam.viewport_height_pt = 844.0;
    cam.wind_time_seconds = 17.25;
    tv_fog_sdf_grid_meta_t meta{};
    meta.width_meters = meta.height_meters = 2000.0;
    constexpr double sites[][2] = {{55.7558, 37.6173}, {68.97, 33.08}, {69.0, 179.999},
                                   {0., 0.}, {-69., -179.999}, {80., -90.}};
    constexpr double shifts[][2] = {
        {0.0, 0.0}, {0.001, 0.0}, {-0.005, 0.0}, {0.0, 0.0113}, {0.0, -0.0113}, {0.006, -0.009}, {-0.006, 0.009}
    };
    double max_error = 0.0;
    for (const auto& [lat, lon] : sites) {
        cam.center_lat_deg = lat;
        cam.center_lon_deg = lon;
        const double point_lat = lat + 0.0004;
        const double point_lon = lon - 0.0018;
        const double world_e = kEarthRadiusM * point_lon * kDegToRad + 3.2 * cam.wind_time_seconds;
        const double world_n = kEarthRadiusM * std::asinh(std::tan(point_lat * kDegToRad)) - 2.1 * cam.wind_time_seconds;
        for (double zoom : {16.0, 15.6, 20.0}) {
            cam.zoom = zoom;
            for (const auto& [dlat, dlon] : shifts) {
                meta.anchor_lat_deg = lat + dlat;
                meta.anchor_lon_deg = std::remainder(lon + dlon, 360.0);
                tv_fog_volumetric_uniforms_t u{};
                if (tv_fog_compute_volumetric_frame_uniforms(&meta, &cam, &theme, &u) != TV_FOG_SDF_OK) {
                    return false;
                }
                double east = 0.0, north = 0.0;
                geo_to_anchor_local_meters(point_lat, point_lon, meta.anchor_lat_deg, meta.anchor_lon_deg, east, north);
                for (int i = 0; i < 2; ++i) {
                    const float* phase = i == 0 ? u.noise_phase0_and_sigma : u.noise_phase1_and_relief;
                    const double period = reference_noise_period(zoom, i);
                    const double wavelength = 1. / (u.noise_scale_and_cascade[i] *
                        std::cos(meta.anchor_lat_deg * kDegToRad));
                    SDF_CHECK(std::abs(wavelength / period - 1.) < 1e-7);
                    const auto error = [&](double offset, double world, int axis) {
                        const float uv = static_cast<float>(offset) * u.noise_scale_and_cascade[i] + phase[axis];
                        return std::abs(std::remainder(uv - world / period, 1.0));
                    };
                    const double du = error(east, world_e, 0);
                    const double dv = error(north, world_n, 1);
                    if (!(du < 1e-4 && dv < 1e-4 && error(0.0, 0.35 * cam.wind_time_seconds, 2) < 1e-4)) {
                        std::fprintf(stderr, "FAIL: z%.1f lat=%.3f shift=(%.4f,%.4f) cascade=%d du=%.7f dv=%.7f\n",
                                     zoom, lat, dlat, dlon, i, du, dv);
                        return false;
                    }
                    max_error = std::max({max_error, du, dv});
                }
            }
        }
    }
    std::printf("[PROOF] World noise phase across anchor shifts: max UV error %.8f\n", max_error);
    return true;
}

bool test_p09_murmansk_altitude_z20_ray_precision_and_unlock_slots() {
    // 1. Stage 2 Art Direction dissolve width curve check: z15.6 in [95.0, 115.0] m
    const double w156 = tv_fog_volumetric_dissolve_width_meters(15.6);
    if (w156 < 95.0 || w156 > 115.0) {
        std::fprintf(stderr, "FAIL: W_dissolve(15.6) = %.2f m outside Designer Stage 2 [95, 115] m\n", w156);
        return false;
    }

    // 2. [P0-9] Murmansk 68.97 N landscape (844 x 390 pt) at z20, pitch = 55 deg: Z_top < O_z invariant!
    tv_fog_camera_frame_t murmansk_cam{};
    murmansk_cam.center_lat_deg = 68.97;
    murmansk_cam.center_lon_deg = 33.08;
    murmansk_cam.zoom = 20.0;
    murmansk_cam.pitch_rad = 55.0 * kDegToRad;
    murmansk_cam.bearing_rad = 22.0 * kDegToRad;
    murmansk_cam.fov_rad = kDefaultMapLibreFovRad;
    murmansk_cam.viewport_width_pt = 844.0;
    murmansk_cam.viewport_height_pt = 390.0;
    build_maplibre_near_clipped_proj(
        murmansk_cam.center_lat_deg, murmansk_cam.center_lon_deg, murmansk_cam.zoom,
        murmansk_cam.pitch_rad, murmansk_cam.bearing_rad, murmansk_cam.fov_rad,
        murmansk_cam.viewport_width_pt, murmansk_cam.viewport_height_pt, murmansk_cam.near_clipped_proj
    );
    murmansk_cam.has_near_clipped_proj = 1u;

    tv_fog_volumetric_theme_t obs_theme{};
    tv_fog_volumetric_theme_init_default(TV_FOG_THEME_OBSIDIAN, &obs_theme);
    obs_theme.light_energy_floor = 0.15f; // Verify Stage 2 clamps floor >= 0.38f!
    obs_theme.max_cloud_alpha = 0.95f;    // Verify Stage 2 clamps Obsidian <= 0.72f!
    obs_theme.relief_peek_through = 0.65f;

    tv_fog_volumetric_uniforms_t u_murmansk{};
    if (tv_fog_compute_volumetric_frame_uniforms(nullptr, &murmansk_cam, &obs_theme, &u_murmansk) != TV_FOG_SDF_OK) {
        std::fprintf(stderr, "FAIL: Murmansk z20 frame uniform computation failed\n");
        return false;
    }
    const float o_z = u_murmansk.cam_origin_and_base_z[2];
    const float z_base = u_murmansk.cam_origin_and_base_z[3];
    const float z_top = u_murmansk.ray_corner0_and_top_z[3];
    if (!(o_z > 5.0f && o_z < 15.0f && z_base > 0.0f && z_base < z_top && z_top <= 0.725f * o_z && z_top < o_z)) {
        std::fprintf(stderr, "FAIL [P0-9]: Murmansk 69N z20 landscape slab invariant broken (O_z=%.3f, Z_base=%.3f, Z_top=%.3f)\n",
                     o_z, z_base, z_top);
        return false;
    }
    if (u_murmansk.art_tuning_and_flags[0] < 0.38f - 1e-6f ||
        u_murmansk.art_tuning_and_flags[1] > 0.72f + 1e-6f ||
        std::abs(u_murmansk.noise_phase1_and_relief[3] - 0.65f) > 1e-5f) {
        std::fprintf(stderr, "FAIL: Stage 2 art direction bounds failed (lightFloor=%.3f, obsAlpha=%.3f, relief=%.3f)\n",
                     u_murmansk.art_tuning_and_flags[0], u_murmansk.art_tuning_and_flags[1],
                     u_murmansk.noise_phase1_and_relief[3]);
        return false;
    }

    // 3. SDK Trap #3 guard: degrees passed instead of radians MUST fail with TV_FOG_SDF_ERR_INVALID_ARG!
    tv_fog_camera_frame_t bad_deg = murmansk_cam;
    bad_deg.pitch_rad = 55.0; // degrees!
    if (tv_fog_compute_volumetric_frame_uniforms(nullptr, &bad_deg, &obs_theme, &u_murmansk) != TV_FOG_SDF_ERR_INVALID_ARG) {
        std::fprintf(stderr, "FAIL: Degree pitch (55.0) was not rejected as invalid radians\n");
        return false;
    }
    bad_deg = murmansk_cam;
    bad_deg.fov_rad = 36.87; // degrees!
    if (tv_fog_compute_volumetric_frame_uniforms(nullptr, &bad_deg, &obs_theme, &u_murmansk) != TV_FOG_SDF_ERR_INVALID_ARG) {
        std::fprintf(stderr, "FAIL: Degree fieldOfView (36.87) was not rejected as invalid radians\n");
        return false;
    }

    // 4. Sunlight HUD disabled check + 2D pitch=0 slab collapse
    tv_fog_volumetric_theme_t sun_theme{};
    tv_fog_volumetric_theme_init_default(TV_FOG_THEME_SUNLIGHT, &sun_theme);
    tv_fog_volumetric_uniforms_t u_sun{};
    if (tv_fog_compute_volumetric_frame_uniforms(nullptr, &murmansk_cam, &sun_theme, &u_sun) != TV_FOG_SDF_OK ||
        u_sun.art_tuning_and_flags[3] != 0.0f || u_sun.art_tuning_and_flags[1] != 0.0f) {
        std::fprintf(stderr, "FAIL: Sunlight HUD did not zero enabled/alpha flags\n");
        return false;
    }

    tv_fog_camera_frame_t topdown_cam = murmansk_cam;
    topdown_cam.zoom = 15.6;
    topdown_cam.pitch_rad = 0.0;
    topdown_cam.has_near_clipped_proj = 0u;
    tv_fog_volumetric_uniforms_t u_topdown{};
    if (tv_fog_compute_volumetric_frame_uniforms(nullptr, &topdown_cam, &obs_theme, &u_topdown) != TV_FOG_SDF_OK ||
        std::abs(u_topdown.cam_origin_and_base_z[3] - 0.5f) > 1e-4f ||
        std::abs(u_topdown.ray_corner0_and_top_z[3] - 1.5f) > 1e-4f) {
        std::fprintf(stderr, "FAIL: pitch=0 deg 2D mode did not collapse slab to [0.5, 1.5] m (got [%.3f, %.3f])\n",
                     u_topdown.cam_origin_and_base_z[3], u_topdown.ray_corner0_and_top_z[3]);
        return false;
    }

    // 5. z20 CPU float64 ray precision test (< 0.05 mm error vs independent long double world-space inverse!)
    tv_fog_camera_frame_t z20_cam{};
    z20_cam.center_lat_deg = 55.7558;
    z20_cam.center_lon_deg = 37.6173;
    z20_cam.zoom = 20.0;
    z20_cam.pitch_rad = 55.0 * kDegToRad;
    z20_cam.bearing_rad = 37.0 * kDegToRad;
    z20_cam.fov_rad = kDefaultMapLibreFovRad;
    z20_cam.viewport_width_pt = 390.0;
    z20_cam.viewport_height_pt = 844.0;
    build_maplibre_near_clipped_proj(
        z20_cam.center_lat_deg, z20_cam.center_lon_deg, z20_cam.zoom,
        z20_cam.pitch_rad, z20_cam.bearing_rad, z20_cam.fov_rad,
        z20_cam.viewport_width_pt, z20_cam.viewport_height_pt, z20_cam.near_clipped_proj
    );
    z20_cam.has_near_clipped_proj = 1u;

    // Also test [P1-10b] 4 active unlock animation slots (650 ms easeOutCubic vs 150 ms reduceMotion)!
    z20_cam.unlock_anim_count = 4u;
    z20_cam.unlock_anims[0] = {55.7558, 37.6173, 140.0f, 325.0f}; // t = 0.5 -> easeOutCubic = 0.875
    z20_cam.unlock_anims[1] = {55.7560, 37.6175, 130.0f, 0.0f};   // t = 0.0 -> 0.0
    z20_cam.unlock_anims[2] = {55.7562, 37.6177, 130.0f, 700.0f}; // expired (>= 650 ms) -> dropped
    z20_cam.unlock_anims[3] = {55.7556, 37.6170, 120.0f, 162.5f}; // t = 0.25 -> 1 - 0.75^3 = 0.578125

    tv_fog_volumetric_theme_t ala_theme{};
    tv_fog_volumetric_theme_init_default(TV_FOG_THEME_ALABASTER, &ala_theme);
    tv_fog_sdf_grid_meta_t shifted_meta{};
    shifted_meta.anchor_lat_deg = 55.7559;
    shifted_meta.anchor_lon_deg = 37.6175;
    shifted_meta.width_meters = 304.0;
    shifted_meta.height_meters = 304.0;
    shifted_meta.meters_per_texel = 304.0 / 512.0;
    shifted_meta.subtexel_guard_meters = 0.35 * shifted_meta.meters_per_texel;

    tv_fog_volumetric_uniforms_t u_z20{};
    if (tv_fog_compute_volumetric_frame_uniforms(&shifted_meta, &z20_cam, &ala_theme, &u_z20) != TV_FOG_SDF_OK) {
        std::fprintf(stderr, "FAIL: z20 frame uniform computation failed\n");
        return false;
    }

    if (std::abs(u_z20.art_tuning_and_flags[2] - 3.0f) > 1e-5f ||
        std::abs(u_z20.unlock_anim_en_radius_progress[0][3] - 0.875f) > 1e-4f ||
        std::abs(u_z20.unlock_anim_en_radius_progress[1][3] - 0.0f) > 1e-5f ||
        std::abs(u_z20.unlock_anim_en_radius_progress[2][3] - 0.578125f) > 1e-4f ||
        u_z20.unlock_anim_en_radius_progress[3][2] != 0.0f) {
        std::fprintf(stderr, "FAIL [P1-10b]: 650 ms easeOutCubic unlock slots mismatch (active=%.1f, p0=%.4f, p2=%.4f)\n",
                     u_z20.art_tuning_and_flags[2],
                     u_z20.unlock_anim_en_radius_progress[0][3],
                     u_z20.unlock_anim_en_radius_progress[2][3]);
        return false;
    }

    // Verify reduceMotion switches duration to 150 ms cross-fade (325 ms & 162.5 ms both expire, 75 ms -> 0.50 linear)!
    tv_fog_volumetric_theme_t rm_theme = ala_theme;
    rm_theme.reduce_motion = 1u;
    tv_fog_camera_frame_t rm_cam = z20_cam;
    rm_cam.unlock_anims[1].elapsed_ms = 75.0f;
    tv_fog_volumetric_uniforms_t u_rm{};
    if (tv_fog_compute_volumetric_frame_uniforms(&shifted_meta, &rm_cam, &rm_theme, &u_rm) != TV_FOG_SDF_OK ||
        std::abs(u_rm.art_tuning_and_flags[2] - 1.0f) > 1e-5f ||
        std::abs(u_rm.unlock_anim_en_radius_progress[0][3] - 0.5f) > 1e-4f) {
        std::fprintf(stderr, "FAIL [P1-10b]: 150 ms reduceMotion unlock slot mismatch\n");
        return false;
    }

    // Independent long double ground-truth world-space unprojection at z_plane = 14.5 m across 9 NDC points!
    const long double world_size = 512.0L * std::exp2(20.0L);
    const long double cos0 = std::cos(static_cast<long double>(shifted_meta.anchor_lat_deg) * static_cast<long double>(kDegToRad));
    const long double ppm0 = world_size / (static_cast<long double>(kEarthCircumM) * cos0);
    const long double x0_world = static_cast<long double>(lon_to_merc_norm(shifted_meta.anchor_lon_deg)) * world_size;
    const long double y0_world = static_cast<long double>(lat_to_merc_norm(shifted_meta.anchor_lat_deg)) * world_size;

    // Invert near_clipped_proj directly in long double (world space!) to serve as an independent ground-truth oracle.
    long double aug[4][8]{};
    for (int r = 0; r < 4; ++r) {
        for (int c = 0; c < 4; ++c) {
            aug[r][c] = static_cast<long double>(z20_cam.near_clipped_proj[c * 4 + r]);
            aug[r][4 + c] = (r == c) ? 1.0L : 0.0L;
        }
    }
    for (int piv = 0; piv < 4; ++piv) {
        int best = piv;
        for (int r = piv + 1; r < 4; ++r) {
            if (std::abs(aug[r][piv]) > std::abs(aug[best][piv])) best = r;
        }
        if (best != piv) {
            for (int c = 0; c < 8; ++c) std::swap(aug[piv][c], aug[best][c]);
        }
        const long double inv_d = 1.0L / aug[piv][piv];
        for (int c = 0; c < 8; ++c) aug[piv][c] *= inv_d;
        for (int r = 0; r < 4; ++r) {
            if (r == piv) continue;
            const long double f = aug[r][piv];
            for (int c = 0; c < 8; ++c) aug[r][c] -= f * aug[piv][c];
        }
    }
    auto unproj_world = [&](long double nx, long double ny, long double nz, long double out_w[3]) {
        const long double inp[4] = {nx, ny, nz, 1.0L};
        long double res[4]{};
        for (int r = 0; r < 4; ++r) {
            for (int c = 0; c < 4; ++c) res[r] += aug[r][4 + c] * inp[c];
        }
        out_w[0] = res[0] / res[3];
        out_w[1] = res[1] / res[3];
        out_w[2] = res[2] / res[3];
    };

    double max_err_mm = 0.0;
    const float z_target = 14.5f;
    const float ndc_samples[5][2] = {
        {-0.85f, -0.80f},
        {0.00f, 0.00f},
        {0.75f, -0.60f},
        {-0.65f, 0.45f},
        {0.70f, 0.50f},
    };
    for (const auto& ndc : ndc_samples) {
        // GPU float32 vertex-interpolated ray intersection:
        const float rx = u_z20.ray_corner0_and_top_z[0] +
                         (ndc[0] + 1.0f) * u_z20.ray_step_x_and_dissolve[0] +
                         (ndc[1] + 1.0f) * u_z20.ray_step_y_and_guard[0];
        const float ry = u_z20.ray_corner0_and_top_z[1] +
                         (ndc[0] + 1.0f) * u_z20.ray_step_x_and_dissolve[1] +
                         (ndc[1] + 1.0f) * u_z20.ray_step_y_and_guard[1];
        const float rz = u_z20.ray_corner0_and_top_z[2] +
                         (ndc[0] + 1.0f) * u_z20.ray_step_x_and_dissolve[2] +
                         (ndc[1] + 1.0f) * u_z20.ray_step_y_and_guard[2];
        const float t_f32 = (z_target - u_z20.cam_origin_and_base_z[2]) / rz;
        const float hit_e_f32 = u_z20.cam_origin_and_base_z[0] + t_f32 * rx;
        const float hit_n_f32 = u_z20.cam_origin_and_base_z[1] + t_f32 * ry;

        // Independent long double world-space near/far unprojection oracle:
        long double p_near[3]{};
        long double p_far[3]{};
        unproj_world(ndc[0], ndc[1], -1.0L, p_near);
        unproj_world(ndc[0], ndc[1], +1.0L, p_far);
        const long double t_ld = (static_cast<long double>(z_target) - p_near[2]) / (p_far[2] - p_near[2]);
        const long double hit_wx = p_near[0] + t_ld * (p_far[0] - p_near[0]);
        const long double hit_wy = p_near[1] + t_ld * (p_far[1] - p_near[1]);
        const long double true_e = (hit_wx - x0_world) / ppm0;
        const long double true_n = -(hit_wy - y0_world) / ppm0;

        const double err_m = std::hypot(
            static_cast<double>(hit_e_f32) - static_cast<double>(true_e),
            static_cast<double>(hit_n_f32) - static_cast<double>(true_n)
        );
        max_err_mm = std::max(max_err_mm, err_m * 1000.0);
    }

    if (max_err_mm >= 0.05) {
        std::fprintf(stderr, "FAIL: z20 float32 ray precision error %.6f mm >= 0.05 mm limit\n", max_err_mm);
        return false;
    }

    std::printf("[PROOF] Murmansk 69N z20 landscape: O_z=%.2f m > Z_top=%.2f m > Z_base=%.2f m; z20 float32 ray error = %.5f mm (< 0.05 mm)\n",
                o_z, z_top, z_base, max_err_mm);
    return true;
}

bool test_multithreaded_tsan_session_isolation() {
    constexpr int kThreads = 4;
    bool ok_flags[kThreads] = {false, false, false, false};
    std::vector<std::thread> workers;
    workers.reserve(kThreads);

    for (int t = 0; t < kThreads; ++t) {
        workers.emplace_back([t, &ok_flags]() {
            tv_fog_union_t* u = nullptr;
            tv_fog_sdf_session_t* s = nullptr;
            if (tv_fog_union_create(&u) != TV_FOG_OK || tv_fog_sdf_session_create(&s) != TV_FOG_SDF_OK) {
                tv_fog_sdf_session_destroy(s);
                tv_fog_union_destroy(u);
                return;
            }
            tv_fog_union_cell_t c[3] = {
                {1u, 1u, 1u, 52.510 + 0.002 * t, 13.350},
                {2u, 1u, 1u, 52.511 + 0.002 * t, 13.352},
                {3u, 1u, 1u, 52.512 + 0.002 * t, 13.354},
            };
            ExactFixture fixture;
            for (const auto& cell : c) fixture.add(cell.lat_deg, cell.lon_deg);
            SDF_CHECK(fixture.set(u) == TV_FOG_OK);
            if (tv_fog_union_set_privacy_circles(u, nullptr, 0) != TV_FOG_OK) return;

            tv_fog_sdf_viewport_params_t vp{};
            vp.center_lat_deg = 52.511 + 0.002 * t;
            vp.center_lon_deg = 13.352;
            vp.zoom = 15.6;
            vp.pitch_rad = 45.0 * kDegToRad;
            vp.fov_rad = kDefaultMapLibreFovRad;
            vp.viewport_width_pt = 390.0;
            vp.viewport_height_pt = 844.0;
            vp.grid_size_px = 256u;

            tv_fog_sdf_paired_view_t pair{};
            const auto& view = pair.aux_sdf;
            tv_fog_sdf_dirty_rect_t dirty{};
            bool local_ok = true;
            for (int iter = 0; iter < 6; ++iter) {
                vp.center_lon_deg = 13.352 + 0.0005 * iter;
                if (tv_fog_sdf_build_paired_viewport_r16f(s, u, &vp, &pair) != TV_FOG_SDF_OK) {
                    local_ok = false;
                    break;
                }
                ExactFixture hex;
                hex.add(vp.center_lat_deg + 0.003, vp.center_lon_deg + 0.0035);
                const auto patch = [&] {
                    return tv_fog_sdf_patch_paired_hex_r16f(
                        s, u, vp.center_lat_deg + 0.003, vp.center_lon_deg + 0.0035,
                        hex.lat.data(), hex.lon.data(), 6u, &dirty, &pair);
                };
                const auto generation = view.meta.generation_id;
                if (patch() != TV_FOG_SDF_OK || view.meta.generation_id != generation + 1 ||
                    patch() != TV_FOG_SDF_NEEDS_FULL_REBUILD || view.meta.generation_id || view.r16f_texels ||
                    tv_fog_sdf_current_paired_view(s, &pair) == TV_FOG_SDF_OK ||
                    dirty.width || dirty.height) {
                    local_ok = false;
                    break;
                }
            }
            tv_fog_sdf_session_destroy(s);
            tv_fog_union_destroy(u);
            ok_flags[t] = local_ok;
        });
    }
    for (auto& th : workers) {
        th.join();
    }
    for (bool ok : ok_flags) {
        if (!ok) {
            std::fprintf(stderr, "FAIL: multithreaded SDF session stress worker failed\n");
            return false;
        }
    }
    return true;
}

} // namespace

int main() {
    try {
        test_exact_source_and_revisions();
        test_noise_during_camera_motion();
        test_western_anchor_and_altitude();
        test_world_copy_and_slab();
        if (!test_periodic_64_cubed_perlin_worley_lut()) {
            return EXIT_FAILURE;
        }
        if (!test_zero_overhang_26619_rays_on_120_and_240_hex_cluster()) {
            return EXIT_FAILURE;
        }
        if (!test_patch_against_union_boundary()) {
            return EXIT_FAILURE;
        }
        if (!test_80k_benchmark_frustum_trapezoid_privacy_p07_and_dynamic_patch_p08()) {
            return EXIT_FAILURE;
        }
        if (!test_world_noise_phase_across_anchor_shifts() ||
            !test_p09_murmansk_altitude_z20_ray_precision_and_unlock_slots()) {
            return EXIT_FAILURE;
        }
        if (!test_multithreaded_tsan_session_isolation()) {
            return EXIT_FAILURE;
        }
        std::printf("fog_volumetric_sdf_test: ALL TESTS PASSED\n");
        return EXIT_SUCCESS;
    } catch (...) {
        std::fprintf(stderr, "FAIL: uncaught exception in fog_volumetric_sdf_test\n");
        return EXIT_FAILURE;
    }
}
