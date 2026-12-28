#include "tv_fog_core.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <memory>
#include <new>
#include <string>
#include <vector>

namespace {

constexpr double kPi = 3.14159265358979323846;
constexpr double kDegToRad = kPi / 180.0;
constexpr double kRadToDeg = 180.0 / kPi;
constexpr double kEarthCircumferenceMeters = 40075016.68557849;
constexpr double kMaxMercatorLat = 85.05112878;
constexpr int16_t kElevationVoid = std::numeric_limits<int16_t>::min(); // -32768
constexpr float kDistInf = 1e20f;
constexpr float kMaxInfluenceMeters = 650.0f;
constexpr float kFullCoverageMeters = 450.0f;
constexpr double kFlatBaselineI0 = 0.7071067811865475; // cos(45 deg) == sin(45 deg)

inline double lon_to_merc_x(double lon_deg) noexcept {
    const double clamped = std::clamp(lon_deg, -180.0, 180.0);
    return (clamped + 180.0) / 360.0;
}

inline double lat_to_merc_y(double lat_deg) noexcept {
    const double clamped = std::clamp(lat_deg, -kMaxMercatorLat, kMaxMercatorLat);
    const double rad = clamped * kDegToRad;
    const double sin_lat = std::sin(rad);
    return 0.5 - std::log((1.0 + sin_lat) / (1.0 - sin_lat)) / (4.0 * kPi);
}

inline double merc_y_to_lat(double my) noexcept {
    const double clamped = std::clamp(my, 0.0, 1.0);
    const double exp_term = std::exp((0.5 - clamped) * (2.0 * kPi));
    return (2.0 * std::atan(exp_term) - 0.5 * kPi) * kRadToDeg;
}

inline void edt_1d(
    const float* f,
    size_t n,
    float* d,
    std::vector<int32_t>& v,
    std::vector<float>& z
) noexcept {
    int32_t k = -1;
    for (size_t q = 0u; q < n; ++q) {
        const float fq = f[q];
        if (fq >= kDistInf * 0.5f) {
            continue;
        }
        const auto qi = static_cast<int32_t>(q);
        const auto qf = static_cast<float>(qi);
        if (k < 0) {
            k = 0;
            v[0u] = qi;
            z[0u] = -kDistInf;
            z[1u] = kDistInf;
            continue;
        }
        float s = 0.0f;
        while (k >= 0) {
            const int32_t vk = v[static_cast<size_t>(k)];
            const auto vkf = static_cast<float>(vk);
            s = ((fq + qf * qf) - (f[static_cast<size_t>(vk)] + vkf * vkf)) /
                (2.0f * (qf - vkf));
            if (s <= z[static_cast<size_t>(k)]) {
                --k;
            } else {
                break;
            }
        }
        ++k;
        v[static_cast<size_t>(k)] = qi;
        z[static_cast<size_t>(k)] = (k == 0) ? -kDistInf : s;
        z[static_cast<size_t>(k) + 1u] = kDistInf;
    }

    if (k < 0) {
        for (size_t q = 0u; q < n; ++q) {
            d[q] = kDistInf;
        }
        return;
    }

    int32_t cur = 0;
    for (size_t q = 0u; q < n; ++q) {
        const auto qf = static_cast<float>(q);
        while (z[static_cast<size_t>(cur) + 1u] < qf) {
            ++cur;
        }
        const int32_t vc = v[static_cast<size_t>(cur)];
        const float diff = qf - static_cast<float>(vc);
        d[q] = diff * diff + f[static_cast<size_t>(vc)];
    }
}

void compute_squared_edt_2d(
    uint32_t w,
    uint32_t h,
    const std::vector<float>& conf,
    std::vector<float>& out_dist_sq_px
) {
    const size_t total = static_cast<size_t>(w) * static_cast<size_t>(h);
    out_dist_sq_px.assign(total, kDistInf);
    std::vector<float> tmp(total, kDistInf);

    const size_t max_dim = std::max<size_t>(w, h);
    std::vector<float> line_in(max_dim, kDistInf);
    std::vector<float> line_out(max_dim, kDistInf);
    std::vector<int32_t> v(max_dim, 0);
    std::vector<float> z(max_dim + 1u, 0.0f);

    // Horizontal pass
    for (uint32_t r = 0u; r < h; ++r) {
        const size_t row_off = static_cast<size_t>(r) * static_cast<size_t>(w);
        for (uint32_t c = 0u; c < w; ++c) {
            line_in[c] = (conf[row_off + c] > 0.0f) ? 0.0f : kDistInf;
        }
        edt_1d(line_in.data(), w, line_out.data(), v, z);
        for (uint32_t c = 0u; c < w; ++c) {
            tmp[row_off + c] = line_out[c];
        }
    }

    // Vertical pass
    for (uint32_t c = 0u; c < w; ++c) {
        for (uint32_t r = 0u; r < h; ++r) {
            line_in[r] = tmp[static_cast<size_t>(r) * static_cast<size_t>(w) + c];
        }
        edt_1d(line_in.data(), h, line_out.data(), v, z);
        for (uint32_t r = 0u; r < h; ++r) {
            out_dist_sq_px[static_cast<size_t>(r) * static_cast<size_t>(w) + c] = line_out[r];
        }
    }
}

struct PyramidLevel {
    uint32_t w{0u};
    uint32_t h{0u};
    std::vector<float> val;
    std::vector<float> conf;
};

void run_push_pull_inpainting(
    uint32_t w,
    uint32_t h,
    float px_m_avg,
    std::vector<float>& elev,
    std::vector<float>& conf
) {
    const int max_levels = std::clamp(
        static_cast<int>(std::ceil(std::log2(
            std::max(16.0f, kMaxInfluenceMeters / std::max(0.5f, px_m_avg))
        ))),
        4,
        11
    );
    std::vector<PyramidLevel> levels;
    levels.reserve(static_cast<size_t>(max_levels) + 1u);

    PyramidLevel base;
    base.w = w;
    base.h = h;
    base.val.swap(elev);
    base.conf.swap(conf);
    levels.push_back(std::move(base));

    // Push (downsample dynamically to cover <= 650 m influence radius in pixels)
    for (int lvl = 0; lvl < max_levels; ++lvl) {
        const auto& prev = levels.back();
        if (prev.w <= 2u && prev.h <= 2u) {
            break;
        }
        PyramidLevel next;
        next.w = std::max<uint32_t>(1u, (prev.w + 1u) / 2u);
        next.h = std::max<uint32_t>(1u, (prev.h + 1u) / 2u);
        const size_t n_px = static_cast<size_t>(next.w) * static_cast<size_t>(next.h);
        next.val.assign(n_px, 0.0f);
        next.conf.assign(n_px, 0.0f);

        for (uint32_t r = 0u; r < next.h; ++r) {
            const uint32_t pr0 = r * 2u;
            const uint32_t pr1 = std::min(prev.h - 1u, pr0 + 1u);
            for (uint32_t c = 0u; c < next.w; ++c) {
                const uint32_t pc0 = c * 2u;
                const uint32_t pc1 = std::min(prev.w - 1u, pc0 + 1u);

                float sum_v = 0.0f;
                float sum_c = 0.0f;
                const uint32_t rows[2] = {pr0, pr1};
                const uint32_t cols[2] = {pc0, pc1};
                for (int dy = 0; dy < 2; ++dy) {
                    if (dy == 1 && pr1 == pr0) {
                        continue;
                    }
                    const size_t row_off = static_cast<size_t>(rows[dy]) * static_cast<size_t>(prev.w);
                    for (int dx = 0; dx < 2; ++dx) {
                        if (dx == 1 && pc1 == pc0) {
                            continue;
                        }
                        const size_t idx = row_off + cols[dx];
                        const float cc = prev.conf[idx];
                        if (cc > 0.0f) {
                            sum_v += prev.val[idx] * cc;
                            sum_c += cc;
                        }
                    }
                }
                const size_t dst = static_cast<size_t>(r) * static_cast<size_t>(next.w) + c;
                if (sum_c > 1e-6f) {
                    next.val[dst] = sum_v / sum_c;
                    next.conf[dst] = std::min(1.0f, sum_c);
                }
            }
        }
        levels.push_back(std::move(next));
    }

    // Pull (bilinear upsample from coarsest back to level 0)
    for (size_t lvl = levels.size() - 1u; lvl > 0u; --lvl) {
        const auto& coarse = levels[lvl];
        auto& fine = levels[lvl - 1u];

        for (uint32_t r = 0u; r < fine.h; ++r) {
            const float fy = (static_cast<float>(r) + 0.5f) * 0.5f - 0.5f;
            const int32_t cy0 = std::clamp(
                static_cast<int32_t>(std::floor(fy)), 0, static_cast<int32_t>(coarse.h) - 1
            );
            const int32_t cy1 = std::min(cy0 + 1, static_cast<int32_t>(coarse.h) - 1);
            const float ty = std::clamp(fy - static_cast<float>(cy0), 0.0f, 1.0f);

            const size_t fine_row = static_cast<size_t>(r) * static_cast<size_t>(fine.w);
            const size_t c_row0 = static_cast<size_t>(cy0) * static_cast<size_t>(coarse.w);
            const size_t c_row1 = static_cast<size_t>(cy1) * static_cast<size_t>(coarse.w);

            for (uint32_t c = 0u; c < fine.w; ++c) {
                const size_t f_idx = fine_row + c;
                const float fc = fine.conf[f_idx];
                if (fc >= 0.9999f) {
                    continue;
                }
                const float fx = (static_cast<float>(c) + 0.5f) * 0.5f - 0.5f;
                const int32_t cx0 = std::clamp(
                    static_cast<int32_t>(std::floor(fx)), 0, static_cast<int32_t>(coarse.w) - 1
                );
                const int32_t cx1 = std::min(cx0 + 1, static_cast<int32_t>(coarse.w) - 1);
                const float tx = std::clamp(fx - static_cast<float>(cx0), 0.0f, 1.0f);

                const float w00 = (1.0f - tx) * (1.0f - ty);
                const float w10 = tx * (1.0f - ty);
                const float w01 = (1.0f - tx) * ty;
                const float w11 = tx * ty;

                const size_t i00 = c_row0 + static_cast<size_t>(cx0);
                const size_t i10 = c_row0 + static_cast<size_t>(cx1);
                const size_t i01 = c_row1 + static_cast<size_t>(cx0);
                const size_t i11 = c_row1 + static_cast<size_t>(cx1);

                const float c00 = w00 * coarse.conf[i00];
                const float c10 = w10 * coarse.conf[i10];
                const float c01 = w01 * coarse.conf[i01];
                const float c11 = w11 * coarse.conf[i11];
                const float sum_c = c00 + c10 + c01 + c11;
                if (sum_c > 1e-6f) {
                    const float c_val = (c00 * coarse.val[i00] + c10 * coarse.val[i10] +
                                         c01 * coarse.val[i01] + c11 * coarse.val[i11]) /
                                        sum_c;
                    const float c_conf = std::min(1.0f, sum_c);
                    const float blended_c = fc + (1.0f - fc) * c_conf;
                    if (blended_c > 1e-6f) {
                        fine.val[f_idx] =
                            (fine.val[f_idx] * fc + c_val * (1.0f - fc) * c_conf) / blended_c;
                        fine.conf[f_idx] = blended_c;
                    }
                }
            }
        }
    }

    elev.swap(levels[0u].val);
    conf.swap(levels[0u].conf);
}

void run_separable_gaussian_5x5(
    uint32_t w,
    uint32_t h,
    std::vector<float>& elev,
    const std::vector<float>& conf,
    int passes
) {
    constexpr float kWeights[5] = {1.0f / 16.0f, 4.0f / 16.0f, 6.0f / 16.0f, 4.0f / 16.0f, 1.0f / 16.0f};
    const size_t total = static_cast<size_t>(w) * static_cast<size_t>(h);
    std::vector<float> tmp(total, 0.0f);
    std::vector<uint8_t> valid(total, 0u);
    for (size_t i = 0u; i < total; ++i) {
        valid[i] = conf[i] > 1e-4f ? 1u : 0u;
    }

    for (int p = 0; p < passes; ++p) {
        // Horizontal pass
        for (uint32_t r = 0u; r < h; ++r) {
            const size_t row_off = static_cast<size_t>(r) * static_cast<size_t>(w);
            for (uint32_t c = 0u; c < w; ++c) {
                if (valid[row_off + c] == 0u) {
                    tmp[row_off + c] = elev[row_off + c];
                    continue;
                }
                float sum_v = 0.0f;
                float sum_w = 0.0f;
                for (int k = -2; k <= 2; ++k) {
                    const int32_t nc = std::clamp(
                        static_cast<int32_t>(c) + k, 0, static_cast<int32_t>(w) - 1
                    );
                    const size_t n_idx = row_off + static_cast<size_t>(nc);
                    if (valid[n_idx] != 0u) {
                        const float kw = kWeights[k + 2];
                        sum_v += elev[n_idx] * kw;
                        sum_w += kw;
                    }
                }
                tmp[row_off + c] = sum_w > 0.0f ? (sum_v / sum_w) : elev[row_off + c];
            }
        }

        // Vertical pass
        for (uint32_t r = 0u; r < h; ++r) {
            const size_t row_off = static_cast<size_t>(r) * static_cast<size_t>(w);
            for (uint32_t c = 0u; c < w; ++c) {
                if (valid[row_off + c] == 0u) {
                    elev[row_off + c] = tmp[row_off + c];
                    continue;
                }
                float sum_v = 0.0f;
                float sum_w = 0.0f;
                for (int k = -2; k <= 2; ++k) {
                    const int32_t nr = std::clamp(
                        static_cast<int32_t>(r) + k, 0, static_cast<int32_t>(h) - 1
                    );
                    const size_t n_idx = static_cast<size_t>(nr) * static_cast<size_t>(w) + c;
                    if (valid[n_idx] != 0u) {
                        const float kw = kWeights[k + 2];
                        sum_v += tmp[n_idx] * kw;
                        sum_w += kw;
                    }
                }
                elev[row_off + c] = sum_w > 0.0f ? (sum_v / sum_w) : tmp[row_off + c];
            }
        }
    }
}

void append_fixed6(std::string& out, double value) {
    if (!std::isfinite(value)) {
        out.push_back('0');
        return;
    }
    const double clamped = std::clamp(value, -180.0, 180.0);
    int64_t scaled = static_cast<int64_t>(std::llround(clamped * 1000000.0));
    if (scaled == 0) {
        out.push_back('0');
        return;
    }
    if (scaled < 0) {
        out.push_back('-');
        scaled = -scaled;
    }
    const int64_t int_part = scaled / 1000000;
    int64_t frac_part = scaled % 1000000;

    char int_buf[24];
    int int_len = 0;
    int64_t tmp = int_part;
    do {
        int_buf[int_len++] = static_cast<char>('0' + (tmp % 10));
        tmp /= 10;
    } while (tmp > 0);
    for (int i = int_len - 1; i >= 0; --i) {
        out.push_back(int_buf[i]);
    }
    if (frac_part == 0) {
        return;
    }
    out.push_back('.');
    char frac_buf[6];
    for (int i = 5; i >= 0; --i) {
        frac_buf[i] = static_cast<char>('0' + (frac_part % 10));
        frac_part /= 10;
    }
    int frac_len = 6;
    while (frac_len > 0 && frac_buf[frac_len - 1] == '0') {
        --frac_len;
    }
    out.append(frac_buf, static_cast<size_t>(frac_len));
}

void append_int64(std::string& out, int64_t value) {
    uint64_t mag = 0u;
    if (value < 0) {
        out.push_back('-');
        mag = static_cast<uint64_t>(-(value + 1)) + 1u;
    } else {
        mag = static_cast<uint64_t>(value);
    }
    char buf[24];
    int len = 0;
    do {
        buf[len++] = static_cast<char>('0' + (mag % 10u));
        mag /= 10u;
    } while (mag > 0u);
    for (int i = len - 1; i >= 0; --i) {
        out.push_back(buf[i]);
    }
}

void append_fixed2_unclamped(std::string& out, double value) {
    if (!std::isfinite(value)) {
        out.push_back('0');
        return;
    }
    int64_t scaled = static_cast<int64_t>(std::llround(value * 100.0));
    if (scaled == 0) {
        out.push_back('0');
        return;
    }
    if (scaled < 0) {
        out.push_back('-');
        scaled = -scaled;
    }
    append_int64(out, scaled / 100);
    int64_t frac = scaled % 100;
    if (frac == 0) {
        return;
    }
    out.push_back('.');
    const char d0 = static_cast<char>('0' + (frac / 10));
    const char d1 = static_cast<char>('0' + (frac % 10));
    out.push_back(d0);
    if (d1 != '0') {
        out.push_back(d1);
    }
}

struct PxVec2 {
    double x;
    double y;
};

struct ContourEdge {
    uint64_t start_key;
    uint64_t end_key;
    PxVec2 start_pt;
    PxVec2 end_pt;
    int32_t next_out;
    uint8_t used;
};

inline uint64_t mix_u64(uint64_t x) noexcept {
    x ^= x >> 30u;
    x *= UINT64_C(0xbf58476d1ce4e5b9);
    x ^= x >> 27u;
    x *= UINT64_C(0x94d049bb133111eb);
    x ^= x >> 31u;
    return x;
}

inline uint32_t next_pow2_u32(size_t n) noexcept {
    size_t v = n < 64u ? 64u : n;
    --v;
    v |= v >> 1u;
    v |= v >> 2u;
    v |= v >> 4u;
    v |= v >> 8u;
    v |= v >> 16u;
    ++v;
    constexpr size_t kMaxCap = static_cast<size_t>(1u) << 24u;
    return static_cast<uint32_t>(v > kMaxCap ? kMaxCap : v);
}

inline uint64_t pack_contour_edge_key(uint32_t x, uint32_t y, bool vertical) noexcept {
    return (static_cast<uint64_t>(x) << 33u) |
           (static_cast<uint64_t>(y) << 1u) |
           (vertical ? UINT64_C(1) : UINT64_C(0));
}

inline double interp_level(double a, double b, double level) noexcept {
    const double denom = b - a;
    if (std::abs(denom) < 1e-9) {
        return 0.5;
    }
    return std::clamp((level - a) / denom, 0.01, 0.99);
}

inline double pt_seg_dist_sq(PxVec2 p, PxVec2 a, PxVec2 b) noexcept {
    const double vx = b.x - a.x;
    const double vy = b.y - a.y;
    const double len_sq = vx * vx + vy * vy;
    if (len_sq < 1e-12) {
        const double dx = p.x - a.x;
        const double dy = p.y - a.y;
        return dx * dx + dy * dy;
    }
    const double t = std::clamp(((p.x - a.x) * vx + (p.y - a.y) * vy) / len_sq, 0.0, 1.0);
    const double dx = p.x - (a.x + t * vx);
    const double dy = p.y - (a.y + t * vy);
    return dx * dx + dy * dy;
}

void simplify_polyline_dp(
    const std::vector<PxVec2>& pts,
    double tol_px,
    std::vector<PxVec2>& out,
    std::vector<uint8_t>& keep,
    std::vector<size_t>& st_start,
    std::vector<size_t>& st_end
) {
    out.clear();
    const size_t n = pts.size();
    if (n <= 2u) {
        out = pts;
        return;
    }
    const double tol_sq = tol_px * tol_px;
    keep.assign(n, 0u);
    keep[0u] = 1u;
    keep[n - 1u] = 1u;
    st_start.clear();
    st_end.clear();
    st_start.push_back(0u);
    st_end.push_back(n - 1u);

    while (!st_start.empty()) {
        const size_t s = st_start.back();
        const size_t e = st_end.back();
        st_start.pop_back();
        st_end.pop_back();
        if (e <= s + 1u) {
            continue;
        }
        size_t best_idx = 0u;
        double best_d2 = -1.0;
        for (size_t i = s + 1u; i < e; ++i) {
            const double d2 = pt_seg_dist_sq(pts[i], pts[s], pts[e]);
            if (d2 > best_d2) {
                best_d2 = d2;
                best_idx = i;
            }
        }
        if (best_d2 > tol_sq && best_idx > s && best_idx < e) {
            keep[best_idx] = 1u;
            st_start.push_back(s);
            st_end.push_back(best_idx);
            st_start.push_back(best_idx);
            st_end.push_back(e);
        }
    }
    out.reserve(n);
    for (size_t i = 0u; i < n; ++i) {
        if (keep[i] != 0u) {
            out.push_back(pts[i]);
        }
    }
}

void chaikin_smooth_polyline(
    const std::vector<PxVec2>& pts,
    bool closed,
    std::vector<PxVec2>& out
) {
    out.clear();
    const size_t n = pts.size();
    if (n < 3u) {
        out = pts;
        return;
    }
    if (!closed) {
        out.reserve(n * 2u);
        out.push_back(pts[0u]);
        for (size_t i = 0u; i + 1u < n; ++i) {
            const PxVec2 a = pts[i];
            const PxVec2 b = pts[i + 1u];
            out.push_back(PxVec2{0.75 * a.x + 0.25 * b.x, 0.75 * a.y + 0.25 * b.y});
            out.push_back(PxVec2{0.25 * a.x + 0.75 * b.x, 0.25 * a.y + 0.75 * b.y});
        }
        out.push_back(pts[n - 1u]);
    } else {
        // pts[0] == pts[n-1] for closed contour; unique vertices are [0..n-2]
        const size_t m = (pts.front().x == pts.back().x && pts.front().y == pts.back().y) ? (n - 1u) : n;
        if (m < 3u) {
            out = pts;
            return;
        }
        out.reserve(m * 2u + 1u);
        for (size_t i = 0u; i < m; ++i) {
            const PxVec2 a = pts[i];
            const PxVec2 b = pts[(i + 1u) == m ? 0u : (i + 1u)];
            out.push_back(PxVec2{0.75 * a.x + 0.25 * b.x, 0.75 * a.y + 0.25 * b.y});
            out.push_back(PxVec2{0.25 * a.x + 0.75 * b.x, 0.25 * a.y + 0.75 * b.y});
        }
        out.push_back(out[0u]);
    }
}

struct ContourGraph {
    std::vector<uint64_t> keys;
    std::vector<int32_t> heads;
    std::vector<uint32_t> in_degree;
    std::vector<uint32_t> stamps;
    std::vector<ContourEdge> edges;
    uint32_t capacity{0u};
    uint32_t mask{0u};
    uint32_t current_stamp{1u};
    uint32_t key_count{0u};

    void reset(size_t expected_keys) {
        const uint32_t req = next_pow2_u32(expected_keys * 2u + 64u);
        edges.clear();
        key_count = 0u;
        if (capacity < req) {
            keys.assign(req, 0u);
            heads.assign(req, -1);
            in_degree.assign(req, 0u);
            stamps.assign(req, 0u);
            capacity = req;
            mask = req - 1u;
            current_stamp = 1u;
            return;
        }
        ++current_stamp;
        if (current_stamp == 0u) {
            std::fill(stamps.begin(), stamps.end(), 0u);
            current_stamp = 1u;
        }
    }

    void rehash(uint32_t new_cap) {
        std::vector<uint64_t> n_keys(new_cap, 0u);
        std::vector<int32_t> n_heads(new_cap, -1);
        std::vector<uint32_t> n_indeg(new_cap, 0u);
        std::vector<uint32_t> n_stamps(new_cap, 0u);
        const uint32_t n_mask = new_cap - 1u;
        uint32_t n_kcount = 0u;

        auto find_or_insert = [&](uint64_t k) -> uint32_t {
            uint32_t slot = static_cast<uint32_t>(mix_u64(k)) & n_mask;
            while (n_stamps[slot] == 1u) {
                if (n_keys[slot] == k) {
                    return slot;
                }
                slot = (slot + 1u) & n_mask;
            }
            n_keys[slot] = k;
            n_heads[slot] = -1;
            n_indeg[slot] = 0u;
            n_stamps[slot] = 1u;
            ++n_kcount;
            return slot;
        };

        for (size_t i = 0u; i < edges.size(); ++i) {
            const uint32_t s_slot = find_or_insert(edges[i].start_key);
            edges[i].next_out = n_heads[s_slot];
            n_heads[s_slot] = static_cast<int32_t>(i);
            const uint32_t e_slot = find_or_insert(edges[i].end_key);
            ++n_indeg[e_slot];
        }

        keys.swap(n_keys);
        heads.swap(n_heads);
        in_degree.swap(n_indeg);
        stamps.swap(n_stamps);
        capacity = new_cap;
        mask = n_mask;
        current_stamp = 1u;
        key_count = n_kcount;
    }

    uint32_t find_or_insert_slot_no_rehash(uint64_t k) noexcept {
        uint32_t slot = static_cast<uint32_t>(mix_u64(k)) & mask;
        while (stamps[slot] == current_stamp) {
            if (keys[slot] == k) {
                return slot;
            }
            slot = (slot + 1u) & mask;
        }
        keys[slot] = k;
        heads[slot] = -1;
        in_degree[slot] = 0u;
        stamps[slot] = current_stamp;
        ++key_count;
        return slot;
    }

    void add_edge(uint64_t sk, uint64_t ek, PxVec2 sp, PxVec2 ep) {
        while ((key_count + 2u) * 2u >= capacity) {
            rehash(capacity == 0u ? 1024u : capacity * 2u);
        }
        const uint32_t s_slot = find_or_insert_slot_no_rehash(sk);
        const uint32_t e_slot = find_or_insert_slot_no_rehash(ek);
        const auto idx = static_cast<int32_t>(edges.size());
        edges.push_back(ContourEdge{sk, ek, sp, ep, heads[s_slot], 0u});
        heads[s_slot] = idx;
        ++in_degree[e_slot];
    }

    uint32_t get_in_degree(uint64_t k) const noexcept {
        if (capacity == 0u) {
            return 0u;
        }
        uint32_t slot = static_cast<uint32_t>(mix_u64(k)) & mask;
        while (stamps[slot] == current_stamp) {
            if (keys[slot] == k) {
                return in_degree[slot];
            }
            slot = (slot + 1u) & mask;
        }
        return 0u;
    }

    int32_t pop_unused(uint64_t k) noexcept {
        if (capacity == 0u) {
            return -1;
        }
        uint32_t slot = static_cast<uint32_t>(mix_u64(k)) & mask;
        while (stamps[slot] == current_stamp) {
            if (keys[slot] == k) {
                int32_t idx = heads[slot];
                while (idx >= 0) {
                    const int32_t nxt = edges[static_cast<size_t>(idx)].next_out;
                    heads[slot] = nxt;
                    if (edges[static_cast<size_t>(idx)].used == 0u) {
                        edges[static_cast<size_t>(idx)].used = 1u;
                        return idx;
                    }
                    idx = nxt;
                }
                return -1;
            }
            slot = (slot + 1u) & mask;
        }
        return -1;
    }
};

void build_contours_geojson(
    uint32_t w,
    uint32_t h,
    const std::vector<float>& elev,
    const std::vector<float>& conf,
    const std::vector<float>& cov_alpha,
    double mx_min,
    double span_mx,
    double my_top,
    double span_my,
    uint32_t minor_step_m,
    uint32_t major_step_m,
    std::string& out_geojson
) {
    out_geojson.clear();
    out_geojson.append("{\"type\":\"FeatureCollection\",\"features\":[");

    float min_z = std::numeric_limits<float>::infinity();
    float max_z = -std::numeric_limits<float>::infinity();
    const size_t total = static_cast<size_t>(w) * static_cast<size_t>(h);
    for (size_t i = 0u; i < total; ++i) {
        if (cov_alpha[i] >= 0.5f && conf[i] > 1e-4f) {
            const float z = elev[i];
            min_z = std::min(min_z, z);
            max_z = std::max(max_z, z);
        }
    }

    if (!std::isfinite(min_z) || !std::isfinite(max_z) || (max_z - min_z) < 1e-2f ||
        w < 2u || h < 2u) {
        out_geojson.append("]}");
        return;
    }

    const int64_t step = static_cast<int64_t>(minor_step_m);
    const int64_t major_step = static_cast<int64_t>(major_step_m);

    const int64_t first_level =
        static_cast<int64_t>(std::ceil(static_cast<double>(min_z) / static_cast<double>(step))) * step;
    const int64_t last_level =
        static_cast<int64_t>(std::floor(static_cast<double>(max_z) / static_cast<double>(step))) * step;
    if (first_level > last_level) {
        out_geojson.append("]}");
        return;
    }

    // Guard against extreme synthetic vertical spans producing thousands of levels.
    constexpr int64_t kMaxLevels = 500;
    const int64_t level_count = (last_level - first_level) / step + 1;
    const int64_t eff_step = level_count > kMaxLevels
        ? step * ((level_count + kMaxLevels - 1) / kMaxLevels)
        : step;

    ContourGraph graph;
    std::vector<PxVec2> traced;
    std::vector<PxVec2> simplified;
    std::vector<PxVec2> smoothed;
    std::vector<uint8_t> dp_keep;
    std::vector<size_t> dp_s;
    std::vector<size_t> dp_e;

    bool first_feature = true;
    const double inv_w = 1.0 / static_cast<double>(w);
    const double inv_h = 1.0 / static_cast<double>(h);

    auto emit_feature = [&](const std::vector<PxVec2>& line, int64_t ele_m, bool is_major) {
        if (line.size() < 2u) {
            return;
        }
        if (!first_feature) {
            out_geojson.push_back(',');
        }
        first_feature = false;
        out_geojson.append("{\"type\":\"Feature\",\"properties\":{\"ele\":");
        append_int64(out_geojson, ele_m);
        out_geojson.append(",\"major\":");
        out_geojson.push_back(is_major ? '1' : '0');
        out_geojson.append("},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
        for (size_t k = 0u; k < line.size(); ++k) {
            if (k > 0u) {
                out_geojson.push_back(',');
            }
            const double mx = mx_min + ((line[k].x + 0.5) * inv_w) * span_mx;
            const double my = my_top + ((line[k].y + 0.5) * inv_h) * span_my;
            const double lon = std::clamp(mx * 360.0 - 180.0, -180.0, 180.0);
            const double lat = merc_y_to_lat(my);
            out_geojson.push_back('[');
            append_fixed6(out_geojson, lon);
            out_geojson.push_back(',');
            append_fixed6(out_geojson, lat);
            out_geojson.push_back(']');
        }
        out_geojson.append("]}}");
    };

    for (int64_t level_m = first_level; level_m <= last_level; level_m += eff_step) {
        const auto level_f = static_cast<float>(level_m);
        const auto level_d = static_cast<double>(level_m);
        const bool is_major = (major_step > 0) && ((level_m % major_step) == 0);

        graph.reset(static_cast<size_t>(w) + static_cast<size_t>(h));

        for (uint32_t r = 0u; r + 1u < h; ++r) {
            const size_t row0 = static_cast<size_t>(r) * static_cast<size_t>(w);
            const size_t row1 = static_cast<size_t>(r + 1u) * static_cast<size_t>(w);
            for (uint32_t c = 0u; c + 1u < w; ++c) {
                const size_t i_tl = row0 + c;
                const size_t i_tr = row0 + c + 1u;
                const size_t i_br = row1 + c + 1u;
                const size_t i_bl = row1 + c;
                if (cov_alpha[i_tl] < 0.5f || cov_alpha[i_tr] < 0.5f ||
                    cov_alpha[i_br] < 0.5f || cov_alpha[i_bl] < 0.5f ||
                    conf[i_tl] <= 1e-4f || conf[i_tr] <= 1e-4f ||
                    conf[i_br] <= 1e-4f || conf[i_bl] <= 1e-4f) {
                    continue;
                }
                const float z_tl = elev[i_tl];
                const float z_tr = elev[i_tr];
                const float z_br = elev[i_br];
                const float z_bl = elev[i_bl];

                const unsigned mask = (z_bl >= level_f ? 1u : 0u) |
                                      (z_br >= level_f ? 2u : 0u) |
                                      (z_tr >= level_f ? 4u : 0u) |
                                      (z_tl >= level_f ? 8u : 0u);
                if (mask == 0u || mask == 15u) {
                    continue;
                }

                const auto x0 = static_cast<double>(c);
                const auto y0 = static_cast<double>(r);
                const double x1 = x0 + 1.0;
                const double y1 = y0 + 1.0;

                const uint64_t k_top = pack_contour_edge_key(c, r, false);
                const uint64_t k_bot = pack_contour_edge_key(c, r + 1u, false);
                const uint64_t k_left = pack_contour_edge_key(c, r, true);
                const uint64_t k_right = pack_contour_edge_key(c + 1u, r, true);

                const PxVec2 p_top{x0 + interp_level(z_tl, z_tr, level_d), y0};
                const PxVec2 p_bot{x0 + interp_level(z_bl, z_br, level_d), y1};
                const PxVec2 p_left{x0, y0 + interp_level(z_tl, z_bl, level_d)};
                const PxVec2 p_right{x1, y0 + interp_level(z_tr, z_br, level_d)};

                auto emit = [&](uint64_t fk, PxVec2 fp, uint64_t tk, PxVec2 tp) {
                    graph.add_edge(fk, tk, fp, tp);
                };

                // Consistent directed orientation (higher terrain on left in image space).
                switch (mask) {
                    case 1u:
                        emit(k_bot, p_bot, k_left, p_left);
                        break;
                    case 2u:
                        emit(k_right, p_right, k_bot, p_bot);
                        break;
                    case 3u:
                        emit(k_right, p_right, k_left, p_left);
                        break;
                    case 4u:
                        emit(k_top, p_top, k_right, p_right);
                        break;
                    case 5u: {
                        const float z_mid = 0.25f * (z_bl + z_br + z_tr + z_tl);
                        if (z_mid >= level_f) {
                            emit(k_bot, p_bot, k_right, p_right);
                            emit(k_top, p_top, k_left, p_left);
                        } else {
                            emit(k_bot, p_bot, k_left, p_left);
                            emit(k_top, p_top, k_right, p_right);
                        }
                        break;
                    }
                    case 6u:
                        emit(k_top, p_top, k_bot, p_bot);
                        break;
                    case 7u:
                        emit(k_top, p_top, k_left, p_left);
                        break;
                    case 8u:
                        emit(k_left, p_left, k_top, p_top);
                        break;
                    case 9u:
                        emit(k_bot, p_bot, k_top, p_top);
                        break;
                    case 10u: {
                        const float z_mid = 0.25f * (z_bl + z_br + z_tr + z_tl);
                        if (z_mid >= level_f) {
                            emit(k_left, p_left, k_bot, p_bot);
                            emit(k_right, p_right, k_top, p_top);
                        } else {
                            emit(k_right, p_right, k_bot, p_bot);
                            emit(k_left, p_left, k_top, p_top);
                        }
                        break;
                    }
                    case 11u:
                        emit(k_right, p_right, k_top, p_top);
                        break;
                    case 12u:
                        emit(k_left, p_left, k_right, p_right);
                        break;
                    case 13u:
                        emit(k_bot, p_bot, k_right, p_right);
                        break;
                    case 14u:
                        emit(k_left, p_left, k_bot, p_bot);
                        break;
                    default:
                        break;
                }
            }
        }

        if (graph.edges.empty()) {
            continue;
        }

        auto trace_from = [&](size_t start_edge_idx) {
            if (graph.edges[start_edge_idx].used != 0u) {
                return;
            }
            graph.edges[start_edge_idx].used = 1u;
            const uint64_t start_key = graph.edges[start_edge_idx].start_key;
            uint64_t curr_key = graph.edges[start_edge_idx].end_key;

            traced.clear();
            traced.push_back(graph.edges[start_edge_idx].start_pt);
            traced.push_back(graph.edges[start_edge_idx].end_pt);

            const size_t max_steps = graph.edges.size() + 2u;
            size_t steps = 0u;
            while (curr_key != start_key && steps < max_steps) {
                const int32_t next_idx = graph.pop_unused(curr_key);
                if (next_idx < 0) {
                    break;
                }
                const auto& ne = graph.edges[static_cast<size_t>(next_idx)];
                traced.push_back(ne.end_pt);
                curr_key = ne.end_key;
                ++steps;
            }

            const bool is_closed = (curr_key == start_key && traced.size() >= 4u);
            if (!is_closed && traced.size() < 3u) {
                return;
            }

            simplify_polyline_dp(traced, 0.75, simplified, dp_keep, dp_s, dp_e);
            chaikin_smooth_polyline(simplified, is_closed, smoothed);
            if (smoothed.size() >= 2u) {
                emit_feature(smoothed, level_m, is_major);
            }
        };

        // Pass 1: open polylines starting at boundary vertices (in_degree == 0).
        for (size_t i = 0u; i < graph.edges.size(); ++i) {
            if (graph.edges[i].used == 0u && graph.get_in_degree(graph.edges[i].start_key) == 0u) {
                trace_from(i);
            }
        }
        // Pass 2: remaining closed contour loops.
        for (size_t i = 0u; i < graph.edges.size(); ++i) {
            if (graph.edges[i].used == 0u) {
                trace_from(i);
            }
        }
    }

    out_geojson.append("]}");
}

struct GeoCoord2 {
    double lon;
    double lat;
};

struct TerraceRing {
    std::vector<GeoCoord2> pts; // Closed: pts.front() == pts.back()
    double min_lon{180.0};
    double max_lon{-180.0};
    double min_lat{90.0};
    double max_lat{-90.0};
    double abs_area{0.0};
    bool is_outer{true};
    std::vector<size_t> hole_indices;
};

bool point_in_terrace_ring(double px_lon, double py_lat, const std::vector<GeoCoord2>& ring) noexcept {
    bool inside = false;
    const size_t n = ring.size();
    for (size_t k = 0u; k + 1u < n; ++k) {
        const double y1 = ring[k].lat;
        const double x1 = ring[k].lon;
        const double y2 = ring[k + 1u].lat;
        const double x2 = ring[k + 1u].lon;
        if ((y1 > py_lat) != (y2 > py_lat)) {
            const double x_int = x1 + (py_lat - y1) * (x2 - x1) / (y2 - y1);
            if (px_lon < x_int) {
                inside = !inside;
            }
        }
    }
    return inside;
}

void simplify_closed_px_ring(
    const std::vector<PxVec2>& ring,
    double tol_px,
    std::vector<PxVec2>& out,
    std::vector<PxVec2>& half_a,
    std::vector<PxVec2>& half_b,
    std::vector<PxVec2>& simp_a,
    std::vector<PxVec2>& simp_b,
    std::vector<uint8_t>& dp_keep,
    std::vector<size_t>& dp_s,
    std::vector<size_t>& dp_e
) {
    out.clear();
    const size_t n = ring.size();
    if (n <= 4u) {
        out = ring;
        return;
    }
    size_t split_idx = 1u;
    double max_d2 = -1.0;
    const PxVec2 p0 = ring[0u];
    for (size_t i = 1u; i < n; ++i) {
        const double dx = ring[i].x - p0.x;
        const double dy = ring[i].y - p0.y;
        const double d2 = dx * dx + dy * dy;
        if (d2 > max_d2) {
            max_d2 = d2;
            split_idx = i;
        }
    }

    half_a.assign(ring.begin(), ring.begin() + static_cast<std::ptrdiff_t>(split_idx + 1u));
    half_b.clear();
    half_b.reserve(n - split_idx + 1u);
    for (size_t i = split_idx; i < n; ++i) {
        half_b.push_back(ring[i]);
    }
    half_b.push_back(ring[0u]);

    simplify_polyline_dp(half_a, tol_px, simp_a, dp_keep, dp_s, dp_e);
    simplify_polyline_dp(half_b, tol_px, simp_b, dp_keep, dp_s, dp_e);

    out.reserve(simp_a.size() + simp_b.size());
    for (const PxVec2& p : simp_a) {
        out.push_back(p);
    }
    for (size_t i = 1u; i + 1u < simp_b.size(); ++i) {
        out.push_back(simp_b[i]);
    }
}

void append_terrace_ring_geojson(std::string& dst, const std::vector<GeoCoord2>& ring) {
    dst.push_back('[');
    for (size_t k = 0u; k < ring.size(); ++k) {
        if (k > 0u) {
            dst.push_back(',');
        }
        dst.push_back('[');
        append_fixed6(dst, ring[k].lon);
        dst.push_back(',');
        append_fixed6(dst, ring[k].lat);
        dst.push_back(']');
    }
    dst.push_back(']');
}

struct DemGrid {
    uint32_t width{0u};
    uint32_t height{0u};
    double clamped_min_lat{0.0};
    double clamped_max_lat{0.0};
    double mx_min{0.0};
    double span_mx{0.0};
    double my_top{0.0};
    double span_my{0.0};
    size_t valid_samples{0u};
    std::vector<float> elev;
    std::vector<float> conf;
    std::vector<float> cov_alpha;
};

inline double smoothstep(double edge0, double edge1, double x) noexcept {
    if (edge1 <= edge0) {
        return x >= edge1 ? 1.0 : 0.0;
    }
    const double t = std::clamp((x - edge0) / (edge1 - edge0), 0.0, 1.0);
    return t * t * (3.0 - 2.0 * t);
}

struct ReliefStats {
    double p05{0.0};
    double p95{0.0};
    double relief_span{0.0};
};

ReliefStats compute_relief_stats(const DemGrid& grid) {
    ReliefStats result{};
    const size_t total_px = static_cast<size_t>(grid.width) * static_cast<size_t>(grid.height);
    std::vector<float> stats;
    stats.reserve(std::min<size_t>(total_px, 65536u));
    const size_t stride = std::max<size_t>(1u, total_px / 65536u);
    for (size_t i = 0u; i < total_px; i += stride) {
        if (grid.cov_alpha[i] > 0.0f && grid.conf[i] > 1e-4f) {
            stats.push_back(grid.elev[i]);
        }
    }
    if (stats.size() >= 2u) {
        const size_t idx05 = (stats.size() - 1u) * 5u / 100u;
        const size_t idx95 = (stats.size() - 1u) * 95u / 100u;
        std::nth_element(stats.begin(), stats.begin() + static_cast<std::ptrdiff_t>(idx05), stats.end());
        result.p05 = static_cast<double>(stats[idx05]);
        std::nth_element(stats.begin(), stats.begin() + static_cast<std::ptrdiff_t>(idx95), stats.end());
        result.p95 = static_cast<double>(stats[idx95]);
        result.relief_span = std::max(0.0, result.p95 - result.p05);
    }
    return result;
}

void resolve_contour_steps(
    uint32_t requested_minor_m,
    uint32_t requested_major_m,
    double relief_span,
    uint32_t& out_minor_m,
    uint32_t& out_major_m
) noexcept {
    uint32_t auto_minor = 10u;
    uint32_t auto_major = 20u;
    if (relief_span >= 650.0) {
        auto_minor = 50u;
        auto_major = 200u;
    } else if (relief_span >= 220.0) {
        auto_minor = 20u;
        auto_major = 100u;
    }
    out_minor_m = (requested_minor_m == 0u) ? auto_minor : requested_minor_m;
    out_major_m = (requested_major_m == 0u) ? auto_major : requested_major_m;
}

bool validate_dem_bbox(const tv_fog_dem_bbox_t* bbox, bool allow_adaptive_steps) noexcept {
    constexpr uint32_t kMaxContourStepMeters = 10000u;
    if (bbox == nullptr) {
        return false;
    }
    const bool invalid_steps = allow_adaptive_steps
        ? (bbox->minor_step_m > kMaxContourStepMeters || bbox->major_step_m > kMaxContourStepMeters)
        : (bbox->minor_step_m == 0u || bbox->minor_step_m > kMaxContourStepMeters ||
           bbox->major_step_m == 0u || bbox->major_step_m > kMaxContourStepMeters);
    if (!std::isfinite(bbox->min_lat) || !std::isfinite(bbox->max_lat) ||
        !std::isfinite(bbox->min_lon) || !std::isfinite(bbox->max_lon) ||
        bbox->min_lat < -90.0 || bbox->max_lat > 90.0 ||
        bbox->min_lat >= bbox->max_lat ||
        bbox->min_lon < -180.0 || bbox->max_lon > 180.0 ||
        bbox->min_lon >= bbox->max_lon ||
        invalid_steps) {
        return false;
    }
    const double clamped_min_lat = std::clamp(bbox->min_lat, -kMaxMercatorLat, kMaxMercatorLat);
    const double clamped_max_lat = std::clamp(bbox->max_lat, -kMaxMercatorLat, kMaxMercatorLat);
    return (clamped_max_lat - clamped_min_lat >= 1e-6) && (bbox->max_lon - bbox->min_lon >= 1e-6);
}

tv_fog_status_t build_dem_grid(
    const tv_fog_dem_sample_t* samples,
    size_t sample_count,
    const tv_fog_dem_bbox_t& bbox,
    DemGrid& out_grid
) {
    out_grid.clamped_min_lat = std::clamp(bbox.min_lat, -kMaxMercatorLat, kMaxMercatorLat);
    out_grid.clamped_max_lat = std::clamp(bbox.max_lat, -kMaxMercatorLat, kMaxMercatorLat);
    out_grid.mx_min = lon_to_merc_x(bbox.min_lon);
    const double mx_max = lon_to_merc_x(bbox.max_lon);
    out_grid.my_top = lat_to_merc_y(out_grid.clamped_max_lat);
    const double my_bot = lat_to_merc_y(out_grid.clamped_min_lat);
    out_grid.span_mx = mx_max - out_grid.mx_min;
    out_grid.span_my = my_bot - out_grid.my_top;
    if (out_grid.span_mx <= 1e-12 || out_grid.span_my <= 1e-12) {
        return TV_FOG_ERR_INVALID_ARG;
    }

    const uint32_t max_dim = std::clamp(
        bbox.max_dimension_px == 0u ? 1024u : bbox.max_dimension_px,
        64u,
        1536u
    );
    out_grid.width = (out_grid.span_mx >= out_grid.span_my)
        ? max_dim
        : std::clamp(
              static_cast<uint32_t>(std::llround(static_cast<double>(max_dim) * (out_grid.span_mx / out_grid.span_my))),
              16u,
              max_dim
          );
    out_grid.height = (out_grid.span_mx >= out_grid.span_my)
        ? std::clamp(
              static_cast<uint32_t>(std::llround(static_cast<double>(max_dim) * (out_grid.span_my / out_grid.span_mx))),
              16u,
              max_dim
          )
        : max_dim;

    const size_t total_px = static_cast<size_t>(out_grid.width) * static_cast<size_t>(out_grid.height);
    std::vector<float> sum_z(total_px, 0.0f);
    std::vector<float> weight(total_px, 0.0f);
    out_grid.valid_samples = 0u;

    const double scale_x = static_cast<double>(out_grid.width) / out_grid.span_mx;
    const double scale_y = static_cast<double>(out_grid.height) / out_grid.span_my;

    for (size_t i = 0u; i < sample_count; ++i) {
        const auto& s = samples[i];
        if (s.elevation_m == kElevationVoid ||
            !std::isfinite(s.lat_deg) || !std::isfinite(s.lon_deg)) {
            continue;
        }
        const double mx = lon_to_merc_x(s.lon_deg);
        const double my = lat_to_merc_y(s.lat_deg);
        const double fx = (mx - out_grid.mx_min) * scale_x - 0.5;
        const double fy = (my - out_grid.my_top) * scale_y - 0.5;
        if (fx < -1.0 || fx > static_cast<double>(out_grid.width) ||
            fy < -1.0 || fy > static_cast<double>(out_grid.height)) {
            continue;
        }
        const auto c0 = static_cast<int32_t>(std::floor(fx));
        const auto r0 = static_cast<int32_t>(std::floor(fy));
        const float tx = static_cast<float>(fx - static_cast<double>(c0));
        const float ty = static_cast<float>(fy - static_cast<double>(r0));
        const auto elev_f = static_cast<float>(s.elevation_m);

        const float wts[4] = {
            (1.0f - tx) * (1.0f - ty),
            tx * (1.0f - ty),
            (1.0f - tx) * ty,
            tx * ty
        };
        const int32_t cs[4] = {c0, c0 + 1, c0, c0 + 1};
        const int32_t rs[4] = {r0, r0, r0 + 1, r0 + 1};

        bool splatted = false;
        for (int k = 0; k < 4; ++k) {
            if (wts[k] > 0.0f &&
                cs[k] >= 0 && cs[k] < static_cast<int32_t>(out_grid.width) &&
                rs[k] >= 0 && rs[k] < static_cast<int32_t>(out_grid.height)) {
                const size_t idx =
                    static_cast<size_t>(rs[k]) * static_cast<size_t>(out_grid.width) +
                    static_cast<size_t>(cs[k]);
                sum_z[idx] += wts[k] * elev_f;
                weight[idx] += wts[k];
                splatted = true;
            }
        }
        if (splatted) {
            ++out_grid.valid_samples;
        }
    }

    if (out_grid.valid_samples == 0u) {
        return TV_FOG_OK;
    }

    out_grid.elev.assign(total_px, 0.0f);
    out_grid.conf.assign(total_px, 0.0f);
    for (size_t i = 0u; i < total_px; ++i) {
        if (weight[i] > 0.0f) {
            out_grid.elev[i] = sum_z[i] / weight[i];
            out_grid.conf[i] = 1.0f;
        }
    }
    sum_z.clear();
    sum_z.shrink_to_fit();
    weight.clear();
    weight.shrink_to_fit();

    std::vector<float> dist_sq_px;
    compute_squared_edt_2d(out_grid.width, out_grid.height, out_grid.conf, dist_sq_px);

    const double mid_lat = 0.5 * (out_grid.clamped_min_lat + out_grid.clamped_max_lat);
    const double cos_mid = std::max(0.05, std::cos(mid_lat * kDegToRad));
    const double px_m_x = (out_grid.span_mx / static_cast<double>(out_grid.width)) * kEarthCircumferenceMeters * cos_mid;
    const double px_m_y = (out_grid.span_my / static_cast<double>(out_grid.height)) * kEarthCircumferenceMeters * cos_mid;
    const auto px_m_avg = static_cast<float>(0.5 * (px_m_x + px_m_y));

    out_grid.cov_alpha.assign(total_px, 0.0f);
    for (size_t i = 0u; i < total_px; ++i) {
        const float d_m = std::sqrt(dist_sq_px[i]) * px_m_avg;
        if (d_m <= kFullCoverageMeters) {
            out_grid.cov_alpha[i] = 1.0f;
        } else if (d_m < kMaxInfluenceMeters) {
            const float t = (kMaxInfluenceMeters - d_m) / (kMaxInfluenceMeters - kFullCoverageMeters);
            out_grid.cov_alpha[i] = t * t * (3.0f - 2.0f * t);
        } else {
            out_grid.cov_alpha[i] = 0.0f;
        }
    }
    dist_sq_px.clear();
    dist_sq_px.shrink_to_fit();

    run_push_pull_inpainting(out_grid.width, out_grid.height, px_m_avg, out_grid.elev, out_grid.conf);

    for (size_t i = 0u; i < total_px; ++i) {
        if (out_grid.cov_alpha[i] <= 0.0f) {
            out_grid.conf[i] = 0.0f;
        }
    }

    run_separable_gaussian_5x5(out_grid.width, out_grid.height, out_grid.elev, out_grid.conf, 2);
    return TV_FOG_OK;
}

void render_hillshade_rgba(
    const DemGrid& grid,
    tv_fog_dem_palette_t palette,
    const ReliefStats& stats,
    uint8_t* rgba
) {
    if (palette == TV_FOG_DEM_PALETTE_SUNLIGHT || grid.valid_samples == 0u) {
        return;
    }

    const double p05 = stats.p05;
    const double relief_span = stats.relief_span;
    // Adaptive z-exaggeration: rolling cities (Moscow 80m -> 8.5, Minsk 60m -> 11.33),
    // foothills (350m -> 1.94), high mountains (1500m+ -> 1.8).
    const double k_z = std::clamp(680.0 / std::max(45.0, relief_span), 1.8, 12.0);
    const bool apply_hypsometric = (palette != TV_FOG_DEM_PALETTE_NEUTRAL) && (relief_span >= 8.0);
    const double inv_span = apply_hypsometric ? (1.0 / std::max(8.0, relief_span)) : 0.0;

    const double inv_h_d = 1.0 / static_cast<double>(grid.height);
    for (uint32_t r = 0u; r < grid.height; ++r) {
        const double my_row = grid.my_top + (static_cast<double>(r) + 0.5) * inv_h_d * grid.span_my;
        const double row_lat = merc_y_to_lat(my_row);
        const double cos_row = std::max(0.05, std::cos(row_lat * kDegToRad));
        const double dx_m = (grid.span_mx / static_cast<double>(grid.width)) * kEarthCircumferenceMeters * cos_row;
        const double dy_m = (grid.span_my / static_cast<double>(grid.height)) * kEarthCircumferenceMeters * cos_row;
        const double inv_8dx = 1.0 / (8.0 * std::max(1.0, dx_m));
        const double inv_8dy = 1.0 / (8.0 * std::max(1.0, dy_m));

        const uint32_t r_prev = r > 0u ? (r - 1u) : 0u;
        const uint32_t r_next = (r + 1u < grid.height) ? (r + 1u) : (grid.height - 1u);
        const size_t off_prev = static_cast<size_t>(r_prev) * static_cast<size_t>(grid.width);
        const size_t off_curr = static_cast<size_t>(r) * static_cast<size_t>(grid.width);
        const size_t off_next = static_cast<size_t>(r_next) * static_cast<size_t>(grid.width);

        for (uint32_t c = 0u; c < grid.width; ++c) {
            const size_t idx = off_curr + c;
            const float ca = grid.cov_alpha[idx];
            if (ca <= 0.0f || grid.conf[idx] <= 1e-4f) {
                continue;
            }
            const uint32_t c_prev = c > 0u ? (c - 1u) : 0u;
            const uint32_t c_next = (c + 1u < grid.width) ? (c + 1u) : (grid.width - 1u);
            const float z_center = grid.elev[idx];

            auto sample_z = [&](size_t n_idx) noexcept -> double {
                return (grid.cov_alpha[n_idx] > 0.0f && grid.conf[n_idx] > 1e-4f)
                    ? static_cast<double>(grid.elev[n_idx])
                    : static_cast<double>(z_center);
            };

            const double z00 = sample_z(off_prev + c_prev);
            const double z01 = sample_z(off_prev + c);
            const double z02 = sample_z(off_prev + c_next);
            const double z10 = sample_z(off_curr + c_prev);
            const double z12 = sample_z(off_curr + c_next);
            const double z20 = sample_z(off_next + c_prev);
            const double z21 = sample_z(off_next + c);
            const double z22 = sample_z(off_next + c_next);

            const double gx = ((z02 + 2.0 * z12 + z22) - (z00 + 2.0 * z10 + z20)) * inv_8dx;
            const double gy = -((z20 + 2.0 * z21 + z22) - (z00 + 2.0 * z01 + z02)) * inv_8dy;

            // Physical slope noise gate (0.35..1.25 deg) suppresses 1 m SRTM steps on flat districts.
            const double slope = std::hypot(gx, gy);
            const double slope_w = smoothstep(0.006, 0.022, slope);

            const double nx = -k_z * gx;
            const double ny = -k_z * gy;
            const double inv_len = 1.0 / std::sqrt(nx * nx + ny * ny + 1.0);
            const double unx = nx * inv_len;
            const double uny = ny * inv_len;
            const double unz = inv_len;

            const double i315 = std::max(0.0, -0.5 * unx + 0.5 * uny + kFlatBaselineI0 * unz);
            const double i270 = std::max(0.0, -kFlatBaselineI0 * unx + kFlatBaselineI0 * unz);
            const double i360 = std::max(0.0, kFlatBaselineI0 * uny + kFlatBaselineI0 * unz);
            const double illum = 0.60 * i315 + 0.20 * i270 + 0.20 * i360;
            const double diff = illum - kFlatBaselineI0;

            uint8_t* px = rgba + idx * 4u;
            if (palette == TV_FOG_DEM_PALETTE_NEUTRAL) {
                if (std::abs(diff) <= 0.010 || slope_w <= 0.0) {
                    continue;
                }
                if (diff < 0.0) {
                    const double a = std::clamp(((-diff) - 0.010) * 0.42, 0.0, 0.24) * slope_w * static_cast<double>(ca);
                    const auto a_u8 = static_cast<uint8_t>(std::clamp(std::llround(a * 255.0), 0LL, 255LL));
                    if (a_u8 == 0u) {
                        continue;
                    }
                    px[0] = 14u;
                    px[1] = 20u;
                    px[2] = 30u;
                    px[3] = a_u8;
                } else {
                    const double a = std::clamp((diff - 0.010) * 0.34, 0.0, 0.16) * slope_w * static_cast<double>(ca);
                    const auto a_u8 = static_cast<uint8_t>(std::clamp(std::llround(a * 255.0), 0LL, 255LL));
                    if (a_u8 == 0u) {
                        continue;
                    }
                    px[0] = 255u;
                    px[1] = 252u;
                    px[2] = 245u;
                    px[3] = a_u8;
                }
                continue;
            }

            // 1. Continuous valley-to-ridge hypsometric tint (destination layer).
            double hr = 0.0;
            double hg = 0.0;
            double hb = 0.0;
            double ha = 0.0;
            if (apply_hypsometric) {
                const double t_elev = std::clamp((static_cast<double>(z_center) - p05) * inv_span, 0.0, 1.0);
                if (t_elev < 0.35) {
                    const double valley_w = smoothstep(0.0, 0.35, 0.35 - t_elev);
                    if (palette == TV_FOG_DEM_PALETTE_ALABASTER) {
                        hr = 140.0;
                        hg = 184.0;
                        hb = 174.0;
                        ha = 0.16 * valley_w;
                    } else if (palette == TV_FOG_DEM_PALETTE_ALPINE) {
                        hr = 126.0;
                        hg = 178.0;
                        hb = 150.0;
                        ha = 0.18 * valley_w;
                    } else { // TV_FOG_DEM_PALETTE_OBSIDIAN
                        hr = 20.0;
                        hg = 56.0;
                        hb = 82.0;
                        ha = 0.20 * valley_w;
                    }
                } else if (t_elev > 0.65) {
                    const double ridge_w = smoothstep(0.65, 1.0, t_elev);
                    if (palette == TV_FOG_DEM_PALETTE_ALABASTER) {
                        hr = 212.0;
                        hg = 168.0;
                        hb = 118.0;
                        ha = 0.18 * ridge_w;
                    } else if (palette == TV_FOG_DEM_PALETTE_ALPINE) {
                        hr = 206.0;
                        hg = 160.0;
                        hb = 108.0;
                        ha = 0.22 * ridge_w;
                    } else { // TV_FOG_DEM_PALETTE_OBSIDIAN
                        hr = 108.0;
                        hg = 146.0;
                        hb = 210.0;
                        ha = 0.24 * ridge_w;
                    }
                }
            }

            // 2. Multi-directional Imhof slope shading (source layer), modulated by slope_w.
            double sr = 0.0;
            double sg = 0.0;
            double sb = 0.0;
            double sa = 0.0;
            if (slope_w > 0.0) {
                if (diff < -0.010) {
                    const double mag = (-diff) - 0.010;
                    if (palette == TV_FOG_DEM_PALETTE_ALABASTER) {
                        sr = 34.0;
                        sg = 46.0;
                        sb = 66.0;
                        sa = std::clamp(mag * 1.45, 0.0, 0.52) * slope_w;
                    } else if (palette == TV_FOG_DEM_PALETTE_ALPINE) {
                        sr = 28.0;
                        sg = 46.0;
                        sb = 42.0;
                        sa = std::clamp(mag * 1.55, 0.0, 0.56) * slope_w;
                    } else { // TV_FOG_DEM_PALETTE_OBSIDIAN
                        sr = 2.0;
                        sg = 5.0;
                        sb = 14.0;
                        sa = std::clamp(mag * 1.65, 0.0, 0.68) * slope_w;
                    }
                } else if (diff > 0.010) {
                    const double mag = diff - 0.010;
                    if (palette == TV_FOG_DEM_PALETTE_ALABASTER) {
                        sr = 255.0;
                        sg = 248.0;
                        sb = 228.0;
                        sa = std::clamp(mag * 1.25, 0.0, 0.36) * slope_w;
                    } else if (palette == TV_FOG_DEM_PALETTE_ALPINE) {
                        sr = 255.0;
                        sg = 250.0;
                        sb = 224.0;
                        sa = std::clamp(mag * 1.30, 0.0, 0.40) * slope_w;
                    } else { // TV_FOG_DEM_PALETTE_OBSIDIAN
                        sr = 156.0;
                        sg = 196.0;
                        sb = 255.0;
                        sa = std::clamp(mag * 1.55, 0.0, 0.46) * slope_w;
                    }
                }
            }

            // 3. Porter-Duff source-over composite (directional shading OVER hypsometric tint).
            const double out_a = sa + ha * (1.0 - sa);
            const double final_a = std::clamp(out_a * static_cast<double>(ca), 0.0, 1.0);
            const auto a_u8 = static_cast<uint8_t>(std::clamp(std::llround(final_a * 255.0), 0LL, 255LL));
            if (out_a <= 1e-6 || a_u8 == 0u) {
                continue;
            }
            const double inv_a = 1.0 / out_a;
            const double out_r = (sr * sa + hr * ha * (1.0 - sa)) * inv_a;
            const double out_g = (sg * sa + hg * ha * (1.0 - sa)) * inv_a;
            const double out_b = (sb * sa + hb * ha * (1.0 - sa)) * inv_a;

            px[0] = static_cast<uint8_t>(std::clamp(std::llround(out_r), 0LL, 255LL));
            px[1] = static_cast<uint8_t>(std::clamp(std::llround(out_g), 0LL, 255LL));
            px[2] = static_cast<uint8_t>(std::clamp(std::llround(out_b), 0LL, 255LL));
            px[3] = a_u8;
        }
    }
}

uint32_t build_terraces_geojson(
    const DemGrid& grid,
    uint32_t requested_bands,
    uint32_t terrace_max_dim_px,
    float step_height_m,
    float min_elev_step_m,
    std::string& out_geojson
) {
    out_geojson.clear();
    out_geojson.append("{\"type\":\"FeatureCollection\",\"features\":[");

    if (grid.valid_samples == 0u || grid.width < 4u || grid.height < 4u) {
        out_geojson.append("]}");
        return 0u;
    }

    // 1. Downsample smoothed DEM to max_dim <= terrace_max_dim_px (default 512) for sculptural maquette curves.
    const uint32_t src_max = std::max(grid.width, grid.height);
    uint32_t tw = grid.width;
    uint32_t th = grid.height;
    if (src_max > terrace_max_dim_px) {
        const double scale = static_cast<double>(terrace_max_dim_px) / static_cast<double>(src_max);
        tw = std::clamp(static_cast<uint32_t>(std::llround(static_cast<double>(grid.width) * scale)), 16u, terrace_max_dim_px);
        th = std::clamp(static_cast<uint32_t>(std::llround(static_cast<double>(grid.height) * scale)), 16u, terrace_max_dim_px);
    }

    const size_t t_total = static_cast<size_t>(tw) * static_cast<size_t>(th);
    std::vector<float> t_elev(t_total, 0.0f);
    std::vector<float> t_conf(t_total, 0.0f);
    std::vector<float> t_cov(t_total, 0.0f);

    if (tw == grid.width && th == grid.height) {
        t_elev = grid.elev;
        t_conf = grid.conf;
        t_cov = grid.cov_alpha;
    } else {
        const double rx = static_cast<double>(grid.width) / static_cast<double>(tw);
        const double ry = static_cast<double>(grid.height) / static_cast<double>(th);
        for (uint32_t r = 0u; r < th; ++r) {
            const uint32_t y0 = static_cast<uint32_t>(std::floor(static_cast<double>(r) * ry));
            const uint32_t y1 = std::min(grid.height, std::max(y0 + 1u, static_cast<uint32_t>(std::ceil(static_cast<double>(r + 1u) * ry))));
            for (uint32_t c = 0u; c < tw; ++c) {
                const uint32_t x0 = static_cast<uint32_t>(std::floor(static_cast<double>(c) * rx));
                const uint32_t x1 = std::min(grid.width, std::max(x0 + 1u, static_cast<uint32_t>(std::ceil(static_cast<double>(c + 1u) * rx))));
                float sum_e = 0.0f;
                float sum_w = 0.0f;
                float sum_cov = 0.0f;
                uint32_t cnt = 0u;
                for (uint32_t sy = y0; sy < y1; ++sy) {
                    const size_t srow = static_cast<size_t>(sy) * static_cast<size_t>(grid.width);
                    for (uint32_t sx = x0; sx < x1; ++sx) {
                        const size_t si = srow + sx;
                        const float ca = grid.cov_alpha[si];
                        sum_cov += ca;
                        ++cnt;
                        if (ca > 0.15f && grid.conf[si] > 1e-4f) {
                            sum_e += grid.elev[si] * ca;
                            sum_w += ca;
                        }
                    }
                }
                const size_t di = static_cast<size_t>(r) * static_cast<size_t>(tw) + c;
                t_cov[di] = cnt > 0u ? (sum_cov / static_cast<float>(cnt)) : 0.0f;
                if (sum_w > 1e-4f && t_cov[di] > 0.15f) {
                    t_elev[di] = sum_e / sum_w;
                    t_conf[di] = 1.0f;
                }
            }
        }
    }

    // Mask out pixels outside valid coverage before 3-pass 5x5 Gaussian smoothing.
    for (size_t i = 0u; i < t_total; ++i) {
        if (t_cov[i] <= 0.15f || t_conf[i] <= 1e-4f) {
            t_conf[i] = 0.0f;
        }
    }
    run_separable_gaussian_5x5(tw, th, t_elev, t_conf, 3);

    // 2. Compute quantile elevation thresholds across P15..P92 enforcing step >= min_elev_step_m.
    std::vector<float> valid_z;
    valid_z.reserve(std::min<size_t>(t_total, 65536u));
    float min_z = std::numeric_limits<float>::infinity();
    const size_t stride = std::max<size_t>(1u, t_total / 65536u);
    for (size_t i = 0u; i < t_total; ++i) {
        if (t_cov[i] > 0.15f && t_conf[i] > 1e-4f) {
            const float z = t_elev[i];
            min_z = std::min(min_z, z);
            if ((i % stride) == 0u) {
                valid_z.push_back(z);
            }
        }
    }
    if (!std::isfinite(min_z) || valid_z.size() < 16u) {
        out_geojson.append("]}");
        return 0u;
    }

    std::sort(valid_z.begin(), valid_z.end());
    auto quantile_val = [&](double q) noexcept -> float {
        const size_t idx = std::min(
            valid_z.size() - 1u,
            static_cast<size_t>(std::llround(q * static_cast<double>(valid_z.size() - 1u)))
        );
        return valid_z[idx];
    };

    const float p15 = quantile_val(0.15);
    const float p92 = quantile_val(0.92);
    const float span = p92 - p15;
    if (span < min_elev_step_m) {
        out_geojson.append("]}");
        return 0u;
    }

    const uint32_t max_fit = 1u + static_cast<uint32_t>(std::floor(span / min_elev_step_m));
    const uint32_t target_bands = std::min(requested_bands, max_fit);
    std::vector<float> levels;
    levels.reserve(target_bands);
    for (uint32_t i = 0u; i < target_bands; ++i) {
        const double frac = (target_bands <= 1u)
            ? 0.50
            : (static_cast<double>(i) / static_cast<double>(target_bands - 1u));
        const double q = 0.15 + (0.92 - 0.15) * frac;
        const float q_lvl = quantile_val(q);
        const float lin_lvl = p15 + static_cast<float>(frac) * span;
        // Blend empirical quantile with linear spacing so flat valley floors never collapse bands.
        float lvl = 0.5f * q_lvl + 0.5f * lin_lvl;
        if (!levels.empty()) {
            const float lo = levels.back() + min_elev_step_m;
            const float hi = p92 - static_cast<float>(target_bands - 1u - i) * min_elev_step_m;
            lvl = std::clamp(lvl, lo, std::max(lo, hi));
        }
        levels.push_back(lvl);
    }
    if (levels.empty()) {
        out_geojson.append("]}");
        return 0u;
    }

    // 3. Apply 1-pixel outer boundary sentinel (z_border = min_z - 100 m) to guarantee 100% closed Jordan loops.
    const uint32_t pw = tw + 2u;
    const uint32_t ph = th + 2u;
    const float z_sentinel = min_z - 100.0f;
    std::vector<float> padded(static_cast<size_t>(pw) * static_cast<size_t>(ph), z_sentinel);
    for (uint32_t r = 0u; r < th; ++r) {
        const size_t srow = static_cast<size_t>(r) * static_cast<size_t>(tw);
        const size_t drow = static_cast<size_t>(r + 1u) * static_cast<size_t>(pw) + 1u;
        for (uint32_t c = 0u; c < tw; ++c) {
            if (t_cov[srow + c] > 0.15f && t_conf[srow + c] > 1e-4f) {
                padded[drow + c] = t_elev[srow + c];
            }
        }
    }

    ContourGraph graph;
    std::vector<PxVec2> traced;
    std::vector<PxVec2> half_a;
    std::vector<PxVec2> half_b;
    std::vector<PxVec2> simp_a;
    std::vector<PxVec2> simp_b;
    std::vector<PxVec2> simplified;
    std::vector<PxVec2> smoothed;
    std::vector<uint8_t> dp_keep;
    std::vector<size_t> dp_s;
    std::vector<size_t> dp_e;

    const double inv_tw = 1.0 / static_cast<double>(tw);
    const double inv_th = 1.0 / static_cast<double>(th);
    uint32_t emitted_bands = 0u;

    for (float level_f : levels) {
        const auto level_d = static_cast<double>(level_f);
        graph.reset(static_cast<size_t>(pw) + static_cast<size_t>(ph));

        for (uint32_t r = 0u; r + 1u < ph; ++r) {
            const size_t row0 = static_cast<size_t>(r) * static_cast<size_t>(pw);
            const size_t row1 = static_cast<size_t>(r + 1u) * static_cast<size_t>(pw);
            for (uint32_t c = 0u; c + 1u < pw; ++c) {
                const float z_tl = padded[row0 + c];
                const float z_tr = padded[row0 + c + 1u];
                const float z_br = padded[row1 + c + 1u];
                const float z_bl = padded[row1 + c];

                const unsigned mask = (z_bl >= level_f ? 1u : 0u) |
                                      (z_br >= level_f ? 2u : 0u) |
                                      (z_tr >= level_f ? 4u : 0u) |
                                      (z_tl >= level_f ? 8u : 0u);
                if (mask == 0u || mask == 15u) {
                    continue;
                }

                const auto x0 = static_cast<double>(c);
                const auto y0 = static_cast<double>(r);
                const double x1 = x0 + 1.0;
                const double y1 = y0 + 1.0;

                const uint64_t k_top = pack_contour_edge_key(c, r, false);
                const uint64_t k_bot = pack_contour_edge_key(c, r + 1u, false);
                const uint64_t k_left = pack_contour_edge_key(c, r, true);
                const uint64_t k_right = pack_contour_edge_key(c + 1u, r, true);

                const PxVec2 p_top{x0 + interp_level(z_tl, z_tr, level_d), y0};
                const PxVec2 p_bot{x0 + interp_level(z_bl, z_br, level_d), y1};
                const PxVec2 p_left{x0, y0 + interp_level(z_tl, z_bl, level_d)};
                const PxVec2 p_right{x1, y0 + interp_level(z_tr, z_br, level_d)};

                auto emit = [&](uint64_t fk, PxVec2 fp, uint64_t tk, PxVec2 tp) {
                    graph.add_edge(fk, tk, fp, tp);
                };

                // Directed orientation: higher terrain (>= level_f) on left in image space ->
                // CCW outer rings & CW depression holes in geographic (lon, lat) space (RFC 7946).
                switch (mask) {
                    case 1u:
                        emit(k_bot, p_bot, k_left, p_left);
                        break;
                    case 2u:
                        emit(k_right, p_right, k_bot, p_bot);
                        break;
                    case 3u:
                        emit(k_right, p_right, k_left, p_left);
                        break;
                    case 4u:
                        emit(k_top, p_top, k_right, p_right);
                        break;
                    case 5u: {
                        const float z_mid = 0.25f * (z_bl + z_br + z_tr + z_tl);
                        if (z_mid >= level_f) {
                            emit(k_bot, p_bot, k_right, p_right);
                            emit(k_top, p_top, k_left, p_left);
                        } else {
                            emit(k_bot, p_bot, k_left, p_left);
                            emit(k_top, p_top, k_right, p_right);
                        }
                        break;
                    }
                    case 6u:
                        emit(k_top, p_top, k_bot, p_bot);
                        break;
                    case 7u:
                        emit(k_top, p_top, k_left, p_left);
                        break;
                    case 8u:
                        emit(k_left, p_left, k_top, p_top);
                        break;
                    case 9u:
                        emit(k_bot, p_bot, k_top, p_top);
                        break;
                    case 10u: {
                        const float z_mid = 0.25f * (z_bl + z_br + z_tr + z_tl);
                        if (z_mid >= level_f) {
                            emit(k_left, p_left, k_bot, p_bot);
                            emit(k_right, p_right, k_top, p_top);
                        } else {
                            emit(k_right, p_right, k_bot, p_bot);
                            emit(k_left, p_left, k_top, p_top);
                        }
                        break;
                    }
                    case 11u:
                        emit(k_right, p_right, k_top, p_top);
                        break;
                    case 12u:
                        emit(k_left, p_left, k_right, p_right);
                        break;
                    case 13u:
                        emit(k_bot, p_bot, k_right, p_right);
                        break;
                    case 14u:
                        emit(k_left, p_left, k_bot, p_bot);
                        break;
                    default:
                        break;
                }
            }
        }

        if (graph.edges.empty()) {
            continue;
        }

        std::vector<TerraceRing> rings;
        for (size_t i = 0u; i < graph.edges.size(); ++i) {
            if (graph.edges[i].used != 0u) {
                continue;
            }
            graph.edges[i].used = 1u;
            const uint64_t start_key = graph.edges[i].start_key;
            uint64_t curr_key = graph.edges[i].end_key;

            traced.clear();
            traced.push_back(graph.edges[i].start_pt);
            const size_t max_steps = graph.edges.size() + 2u;
            size_t steps = 0u;
            while (curr_key != start_key && steps < max_steps) {
                const int32_t next_idx = graph.pop_unused(curr_key);
                if (next_idx < 0) {
                    break;
                }
                const auto& ne = graph.edges[static_cast<size_t>(next_idx)];
                traced.push_back(ne.start_pt);
                curr_key = ne.end_key;
                ++steps;
            }
            if (curr_key != start_key || traced.size() < 3u) {
                continue;
            }

            // Compute raw pixel-space signed area to filter tiny noise specks.
            double raw_px_area2 = 0.0;
            for (size_t k = 0u; k < traced.size(); ++k) {
                const PxVec2& a = traced[k];
                const PxVec2& b = traced[(k + 1u) == traced.size() ? 0u : (k + 1u)];
                raw_px_area2 += a.x * b.y - b.x * a.y;
            }
            if (std::abs(raw_px_area2) < 3.0) {
                continue;
            }

            simplify_closed_px_ring(traced, 0.65, simplified, half_a, half_b, simp_a, simp_b, dp_keep, dp_s, dp_e);
            if (simplified.size() < 3u) {
                continue;
            }
            chaikin_smooth_polyline(simplified, true, smoothed);
            if (smoothed.size() < 4u) {
                continue;
            }

            TerraceRing tr;
            tr.pts.reserve(smoothed.size());
            for (size_t k = 0u; k + 1u < smoothed.size(); ++k) {
                const double ux = std::clamp((smoothed[k].x - 1.0 + 0.5) * inv_tw, 0.0, 1.0);
                const double uy = std::clamp((smoothed[k].y - 1.0 + 0.5) * inv_th, 0.0, 1.0);
                const double lon = std::clamp((grid.mx_min + ux * grid.span_mx) * 360.0 - 180.0, -180.0, 180.0);
                const double lat = merc_y_to_lat(grid.my_top + uy * grid.span_my);
                tr.min_lon = std::min(tr.min_lon, lon);
                tr.max_lon = std::max(tr.max_lon, lon);
                tr.min_lat = std::min(tr.min_lat, lat);
                tr.max_lat = std::max(tr.max_lat, lat);
                tr.pts.push_back(GeoCoord2{lon, lat});
            }
            if (tr.pts.size() < 3u) {
                continue;
            }
            tr.pts.push_back(tr.pts.front());

            double geo_area2 = 0.0;
            for (size_t k = 0u; k + 1u < tr.pts.size(); ++k) {
                geo_area2 += tr.pts[k].lon * tr.pts[k + 1u].lat - tr.pts[k + 1u].lon * tr.pts[k].lat;
            }
            if (std::abs(geo_area2) < 1e-13) {
                continue;
            }
            // In image space, y increases downward so raw_px_area2 < 0 corresponds to geo_area2 > 0 (CCW outer).
            const bool expected_outer = (raw_px_area2 < 0.0);
            const bool actual_ccw = (geo_area2 > 0.0);
            if (expected_outer != actual_ccw) {
                std::reverse(tr.pts.begin(), tr.pts.end());
            }
            tr.is_outer = expected_outer;
            tr.abs_area = 0.5 * std::abs(geo_area2);
            rings.push_back(std::move(tr));
        }

        // Nest each CW depression hole inside its tightest enclosing CCW outer ring.
        size_t outer_count = 0u;
        for (size_t r_idx = 0u; r_idx < rings.size(); ++r_idx) {
            if (rings[r_idx].is_outer) {
                ++outer_count;
                continue;
            }
            const GeoCoord2 probe = rings[r_idx].pts[0u];
            int64_t best_parent = -1;
            double best_area = std::numeric_limits<double>::infinity();
            for (size_t p_idx = 0u; p_idx < rings.size(); ++p_idx) {
                if (!rings[p_idx].is_outer || rings[p_idx].abs_area <= rings[r_idx].abs_area ||
                    rings[p_idx].abs_area >= best_area) {
                    continue;
                }
                if (probe.lon < rings[p_idx].min_lon || probe.lon > rings[p_idx].max_lon ||
                    probe.lat < rings[p_idx].min_lat || probe.lat > rings[p_idx].max_lat) {
                    continue;
                }
                if (point_in_terrace_ring(probe.lon, probe.lat, rings[p_idx].pts)) {
                    best_area = rings[p_idx].abs_area;
                    best_parent = static_cast<int64_t>(p_idx);
                }
            }
            if (best_parent >= 0) {
                rings[static_cast<size_t>(best_parent)].hole_indices.push_back(r_idx);
            }
        }

        if (outer_count == 0u) {
            continue;
        }

        if (emitted_bands > 0u) {
            out_geojson.push_back(',');
        }
        ++emitted_bands;
        const double base_m = static_cast<double>(emitted_bands - 1u) * static_cast<double>(step_height_m);
        const double height_m = static_cast<double>(emitted_bands) * static_cast<double>(step_height_m);
        const int64_t ele_m = static_cast<int64_t>(std::llround(level_d));

        out_geojson.append("{\"type\":\"Feature\",\"properties\":{\"band\":");
        append_int64(out_geojson, static_cast<int64_t>(emitted_bands));
        out_geojson.append(",\"base_m\":");
        append_fixed2_unclamped(out_geojson, base_m);
        out_geojson.append(",\"height_m\":");
        append_fixed2_unclamped(out_geojson, height_m);
        out_geojson.append(",\"ele\":");
        append_int64(out_geojson, ele_m);
        out_geojson.append("},\"geometry\":{\"type\":\"MultiPolygon\",\"coordinates\":[");

        bool first_poly = true;
        for (const auto& ring : rings) {
            if (!ring.is_outer) {
                continue;
            }
            if (!first_poly) {
                out_geojson.push_back(',');
            }
            first_poly = false;
            out_geojson.push_back('[');
            append_terrace_ring_geojson(out_geojson, ring.pts);
            for (size_t h_idx : ring.hole_indices) {
                out_geojson.push_back(',');
                append_terrace_ring_geojson(out_geojson, rings[h_idx].pts);
            }
            out_geojson.push_back(']');
        }
        out_geojson.append("]}}");
    }

    out_geojson.append("]}");
    return emitted_bands;
}

} // namespace

extern "C" {

TV_FOG_API tv_fog_status_t tv_fog_dem_build_relief(
    const tv_fog_dem_sample_t* samples,
    size_t sample_count,
    const tv_fog_dem_bbox_t* bbox,
    tv_fog_dem_output_t* out_relief
) {
    if (out_relief == nullptr) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    *out_relief = tv_fog_dem_output_t{};

    if (!validate_dem_bbox(bbox, false) || (sample_count > 0u && samples == nullptr)) {
        return TV_FOG_ERR_INVALID_ARG;
    }

    try {
        DemGrid grid;
        const tv_fog_status_t grid_st = build_dem_grid(samples, sample_count, *bbox, grid);
        if (grid_st != TV_FOG_OK) {
            return grid_st;
        }

        using FreeDeleter = decltype(&std::free);
        const size_t total_px = static_cast<size_t>(grid.width) * static_cast<size_t>(grid.height);
        std::unique_ptr<uint8_t, FreeDeleter> rgba(
            static_cast<uint8_t*>(std::calloc(total_px * 4u, sizeof(uint8_t))),
            &std::free
        );
        if (!rgba) {
            return TV_FOG_ERR_OUT_OF_MEMORY;
        }

        std::string geojson;
        if (grid.valid_samples == 0u) {
            geojson = "{\"type\":\"FeatureCollection\",\"features\":[]}";
        } else {
            const ReliefStats stats = compute_relief_stats(grid);
            render_hillshade_rgba(grid, TV_FOG_DEM_PALETTE_NEUTRAL, stats, rgba.get());
            build_contours_geojson(
                grid.width,
                grid.height,
                grid.elev,
                grid.conf,
                grid.cov_alpha,
                grid.mx_min,
                grid.span_mx,
                grid.my_top,
                grid.span_my,
                bbox->minor_step_m,
                bbox->major_step_m,
                geojson
            );
        }

        std::unique_ptr<char, FreeDeleter> gj_buf(
            static_cast<char*>(std::malloc(geojson.size() + 1u)),
            &std::free
        );
        if (!gj_buf) {
            return TV_FOG_ERR_OUT_OF_MEMORY;
        }
        std::memcpy(gj_buf.get(), geojson.data(), geojson.size() + 1u);

        out_relief->rgba_pixels = rgba.release();
        out_relief->width = grid.width;
        out_relief->height = grid.height;
        out_relief->contours_geojson_utf8 = gj_buf.release();
        out_relief->contours_geojson_len = geojson.size();
        return TV_FOG_OK;
    } catch (...) {
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

TV_FOG_API void tv_fog_dem_output_free(tv_fog_dem_output_t* relief) {
    if (relief == nullptr) {
        return;
    }
    std::free(relief->rgba_pixels);
    std::free(relief->contours_geojson_utf8);
    *relief = tv_fog_dem_output_t{};
}

TV_FOG_API tv_fog_status_t tv_fog_dem_build_relief_v2(
    const tv_fog_dem_sample_t* samples,
    size_t sample_count,
    const tv_fog_dem_v2_options_t* options,
    tv_fog_dem_output_v2_t* out_relief
) {
    if (out_relief == nullptr) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    *out_relief = tv_fog_dem_output_v2_t{};

    if (options == nullptr || !validate_dem_bbox(&options->bbox, true) ||
        (sample_count > 0u && samples == nullptr) ||
        options->palette > static_cast<uint32_t>(TV_FOG_DEM_PALETTE_SUNLIGHT) ||
        !std::isfinite(options->terrace_step_height_m) ||
        !std::isfinite(options->min_elevation_step_m)) {
        return TV_FOG_ERR_INVALID_ARG;
    }

    try {
        const auto palette = static_cast<tv_fog_dem_palette_t>(options->palette);
        const uint32_t requested_bands = options->terrace_band_count == 0u
            ? 0u
            : std::clamp(options->terrace_band_count, 1u, 8u);
        const uint32_t terrace_max_dim = options->terrace_max_dim_px == 0u
            ? 512u
            : std::clamp(options->terrace_max_dim_px, 64u, 512u);
        const float step_height_m = options->terrace_step_height_m <= 0.0f
            ? 1.6f
            : std::clamp(options->terrace_step_height_m, 0.2f, 4.0f);
        const float min_elev_step_m = options->min_elevation_step_m <= 0.0f
            ? 8.0f
            : std::clamp(options->min_elevation_step_m, 1.0f, 200.0f);

        DemGrid grid;
        const tv_fog_status_t grid_st = build_dem_grid(
            palette == TV_FOG_DEM_PALETTE_SUNLIGHT ? nullptr : samples,
            palette == TV_FOG_DEM_PALETTE_SUNLIGHT ? 0u : sample_count,
            options->bbox,
            grid
        );
        if (grid_st != TV_FOG_OK) {
            return grid_st;
        }

        using FreeDeleter = decltype(&std::free);
        const size_t total_px = static_cast<size_t>(grid.width) * static_cast<size_t>(grid.height);
        std::unique_ptr<uint8_t, FreeDeleter> rgba(
            static_cast<uint8_t*>(std::calloc(total_px * 4u, sizeof(uint8_t))),
            &std::free
        );
        if (!rgba) {
            return TV_FOG_ERR_OUT_OF_MEMORY;
        }

        std::string contours_gj;
        std::string terraces_gj;
        uint32_t emitted_bands = 0u;

        if (grid.valid_samples == 0u || palette == TV_FOG_DEM_PALETTE_SUNLIGHT) {
            contours_gj = "{\"type\":\"FeatureCollection\",\"features\":[]}";
            terraces_gj = "{\"type\":\"FeatureCollection\",\"features\":[]}";
        } else {
            const ReliefStats stats = compute_relief_stats(grid);
            render_hillshade_rgba(grid, palette, stats, rgba.get());

            uint32_t eff_minor_m = 0u;
            uint32_t eff_major_m = 0u;
            resolve_contour_steps(
                options->bbox.minor_step_m,
                options->bbox.major_step_m,
                stats.relief_span,
                eff_minor_m,
                eff_major_m
            );
            build_contours_geojson(
                grid.width,
                grid.height,
                grid.elev,
                grid.conf,
                grid.cov_alpha,
                grid.mx_min,
                grid.span_mx,
                grid.my_top,
                grid.span_my,
                eff_minor_m,
                eff_major_m,
                contours_gj
            );
            if (requested_bands == 0u) {
                terraces_gj = "{\"type\":\"FeatureCollection\",\"features\":[]}";
                emitted_bands = 0u;
            } else {
                emitted_bands = build_terraces_geojson(
                    grid,
                    requested_bands,
                    terrace_max_dim,
                    step_height_m,
                    min_elev_step_m,
                    terraces_gj
                );
            }
        }

        std::unique_ptr<char, FreeDeleter> contours_buf(
            static_cast<char*>(std::malloc(contours_gj.size() + 1u)),
            &std::free
        );
        std::unique_ptr<char, FreeDeleter> terraces_buf(
            static_cast<char*>(std::malloc(terraces_gj.size() + 1u)),
            &std::free
        );
        if (!contours_buf || !terraces_buf) {
            return TV_FOG_ERR_OUT_OF_MEMORY;
        }
        std::memcpy(contours_buf.get(), contours_gj.data(), contours_gj.size() + 1u);
        std::memcpy(terraces_buf.get(), terraces_gj.data(), terraces_gj.size() + 1u);

        out_relief->rgba_pixels = rgba.release();
        out_relief->width = grid.width;
        out_relief->height = grid.height;
        out_relief->contours_geojson_utf8 = contours_buf.release();
        out_relief->contours_geojson_len = contours_gj.size();
        out_relief->terraces_geojson_utf8 = terraces_buf.release();
        out_relief->terraces_geojson_len = terraces_gj.size();
        out_relief->terrace_band_count = emitted_bands;
        out_relief->reserved = 0u;
        return TV_FOG_OK;
    } catch (...) {
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

TV_FOG_API void tv_fog_dem_output_v2_free(tv_fog_dem_output_v2_t* relief) {
    if (relief == nullptr) {
        return;
    }
    std::free(relief->rgba_pixels);
    std::free(relief->contours_geojson_utf8);
    std::free(relief->terraces_geojson_utf8);
    *relief = tv_fog_dem_output_v2_t{};
}

} // extern "C"
