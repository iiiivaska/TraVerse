#include "h3api.h"
#include "tv_fog_volumetric_sdf.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <numbers>
#include <vector>

namespace {
using Clock = std::chrono::steady_clock;
constexpr double rad = std::numbers::pi / 180.;
constexpr size_t steps = 33;
using Times = std::array<double, steps>;

void check(bool valid, int line) {
    if (!valid) {
        std::fprintf(stderr, "Synthetic ride failed at line %d\n", line);
        std::abort();
    }
}
#define REQUIRE(expr) check((expr), __LINE__)

double ms(Clock::time_point start, Clock::time_point stop) {
    return std::chrono::duration<double, std::milli>(stop - start).count();
}

void print_times(const char* label, Times times) {
    std::sort(times.begin(), times.end());
    std::printf(" %s=%.4f/%.4f", label, times[steps / 2], times[31]);
}

std::array<tv_fog_union_cell_t, steps + 1> route() {
    const LatLng start{52.511 * rad, 13.368 * rad}, end{52.511 * rad, 13.424 * rad};
    H3Index first{}, last{};
    int64_t count{};
    REQUIRE(latLngToCell(&start, 10, &first) == E_SUCCESS);
    REQUIRE(latLngToCell(&end, 10, &last) == E_SUCCESS);
    REQUIRE(gridPathCellsSize(first, last, &count) == E_SUCCESS && count == steps + 1);
    std::array<H3Index, steps + 1> path{};
    REQUIRE(gridPathCells(first, last, path.data()) == E_SUCCESS);
    std::array<tv_fog_union_cell_t, steps + 1> cells{};
    for (size_t i = 0; i < path.size(); ++i) {
        LatLng center{};
        REQUIRE(cellToLatLng(path[i], &center) == E_SUCCESS);
        cells[i] = {path[i], 0, 0, center.lat / rad, center.lng / rad};
    }
    return cells;
}

bool revealed(const tv_fog_sdf_view_t& view, const tv_fog_union_cell_t& p) {
    const auto& m = view.meta;
    const double scale = 6378137. * std::cos(m.anchor_lat_deg * rad) / m.meters_per_texel;
    const auto north = [](double lat) { return std::asinh(std::tan(lat * rad)); };
    const double x = m.width_px * 0.5 + std::remainder(p.lon_deg - m.anchor_lon_deg, 360.) * rad * scale;
    const double y = m.height_px * 0.5 - (north(p.lat_deg) - north(m.anchor_lat_deg)) * scale;
    REQUIRE(x >= 0 && x < m.width_px && y >= 0 && y < m.height_px);
    return (view.r16f_texels[static_cast<size_t>(y) * m.width_px + static_cast<size_t>(x)] & 0x8000u) != 0;
}

void ride(uint32_t size, size_t background) {
    auto path = route();
    std::vector<tv_fog_union_cell_t> cells;
    cells.reserve(background + path.size());
    for (size_t i = 0; i < background; ++i) {
        const auto row = i / 285, col = i % 285;
        double lat = 52.35 + static_cast<double>(row) * .00115;
        double lon = 13.10 + static_cast<double>(col) * .00185 + (row % 2 ? .00092 : 0.);
        if (lat > 52.505 && lat < 52.535 && lon > 13.362) {
            lat = 52.35;
            lon = 13.10;
        }
        cells.push_back({i + 1, i / 49 + 1, i / 7 + 1, lat, lon});
    }
    tv_fog_union_t* u{};
    tv_fog_sdf_session_t* s{};
    REQUIRE(tv_fog_union_create(&u) == TV_FOG_OK);
    REQUIRE(tv_fog_sdf_session_create(&s) == TV_FOG_SDF_OK);
    tv_fog_sdf_viewport_params_t vp{};
    vp.zoom = 15.6;
    vp.pitch_rad = 55 * rad;
    vp.fov_rad = 2 * std::atan(1. / 3.);
    vp.viewport_width_pt = 390;
    vp.viewport_height_pt = 844;
    vp.grid_size_px = size;
    vp.lod_override = TV_FOG_UNION_LOD_RES10;
    tv_fog_sdf_view_t view{};
    Times patch{}, replace{}, build{}, total{};
    for (size_t i = 0; i < path.size(); ++i) {
        const auto& p = path[i];
        vp.center_lat_deg = p.lat_deg;
        vp.center_lon_deg = p.lon_deg;
        const auto generation = view.meta.generation_id;
        const auto t0 = Clock::now();
        if (i) {
            tv_fog_sdf_dirty_rect_t dirty{};
            REQUIRE(tv_fog_sdf_patch_unlocked_hex_r16f(s, u, p.lat_deg, p.lon_deg, nullptr, nullptr, 0,
                                                        &dirty, &view) == TV_FOG_SDF_NEEDS_FULL_REBUILD);
            REQUIRE(!dirty.width && !dirty.height && view.meta.generation_id == generation);
        }
        const auto t1 = Clock::now();
        cells.push_back(p);
        REQUIRE(tv_fog_union_set_cells(u, cells.data(), cells.size()) == TV_FOG_OK);
        const auto t2 = Clock::now();
        REQUIRE(tv_fog_sdf_build_viewport_r16f(s, u, &vp, &view) == TV_FOG_SDF_OK);
        const auto t3 = Clock::now();
        REQUIRE(revealed(view, p));
        if (i) {
            REQUIRE(revealed(view, path[i - 1]));
            patch[i - 1] = ms(t0, t1);
            replace[i - 1] = ms(t1, t2);
            build[i - 1] = ms(t2, t3);
            total[i - 1] = ms(t0, t3);
        }
    }
    std::printf("H3 Res10 z15.6 55deg %u^2 +%zu: %zu/%zu rebuilds, ms p50/p95", size, background, steps, steps);
    print_times("patch", patch);
    print_times("set", replace);
    print_times("build", build);
    print_times("total", total);
    std::puts("");
    tv_fog_sdf_session_destroy(s);
    tv_fog_union_destroy(u);
}
} // namespace

int main() {
    try {
        for (auto size : {256u, 512u}) {
            ride(size, 0);
            ride(size, 80547);
        }
    } catch (...) {
        return EXIT_FAILURE;
    }
}
