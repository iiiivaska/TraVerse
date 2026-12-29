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

void exact_neighbors() {
    const auto path = route();
    const auto& a = path[0];
    const auto& b = path[1];
    const auto& hidden = path[9];
    std::vector<double> lat, lon;
    std::vector<uint32_t> offsets{0};
    for (const auto& cell : {a, b, hidden}) {
        CellBoundary boundary{};
        REQUIRE(cellToBoundary(cell.cell_id, &boundary) == E_SUCCESS);
        for (int i = 0; i < boundary.numVerts; ++i) {
            lat.push_back(boundary.verts[i].lat / rad);
            lon.push_back(boundary.verts[i].lng / rad);
        }
        offsets.push_back(static_cast<uint32_t>(lat.size()));
    }

    tv_fog_union_t *masked{}, *reference{};
    tv_fog_sdf_session_t *session{}, *fresh{};
    REQUIRE(tv_fog_union_create(&masked) == TV_FOG_OK && tv_fog_union_create(&reference) == TV_FOG_OK);
    REQUIRE(tv_fog_sdf_session_create(&session) == TV_FOG_SDF_OK && tv_fog_sdf_session_create(&fresh) == TV_FOG_SDF_OK);
    const tv_fog_privacy_circle_t mask{hidden.lat_deg, hidden.lon_deg, 500.};
    REQUIRE(tv_fog_union_set_privacy_circles(masked, &mask, 1) == TV_FOG_OK);
    REQUIRE(tv_fog_union_set_privacy_circles(reference, nullptr, 0) == TV_FOG_OK);
    auto exact = [&](tv_fog_union_t* u, uint32_t count) {
        tv_fog_union_view_t rings{};
        REQUIRE(tv_fog_union_build_exact_polygons(u, lat.data(), lon.data(), offsets.data(), count, nullptr, &rings) == TV_FOG_OK);
        REQUIRE(rings.ring_count == 1 && rings.total_coord_pairs == (count == 1 ? 7u : 11u));
        return rings;
    };
    const auto rings = exact(masked, 3);
    const auto control = exact(reference, 2);
    REQUIRE(std::equal(rings.coords_lat_lon, rings.coords_lat_lon + 22, control.coords_lat_lon));
    tv_fog_union_facets_view_t facets{};
    REQUIRE(tv_fog_union_get_facets(masked, &facets) == TV_FOG_OK && facets.facet_segment_count == 1);
    size_t concave = 0;
    for (size_t i = 0; i < 10; ++i) {
        const auto* p = rings.coords_lat_lon + 2 * ((i + 9) % 10);
        const auto* q = rings.coords_lat_lon + 2 * i;
        const auto* r = rings.coords_lat_lon + 2 * ((i + 1) % 10);
        if ((q[1] - p[1]) * (r[0] - q[0]) < (q[0] - p[0]) * (r[1] - q[1])) ++concave;
    }
    REQUIRE(concave == 2);
    tv_fog_sdf_viewport_params_t vp{};
    vp.center_lat_deg = a.lat_deg;
    vp.center_lon_deg = a.lon_deg;
    vp.viewport_width_pt = 390;
    vp.viewport_height_pt = 844;
    vp.fov_rad = 2 * std::atan(1. / 3.);
    vp.lod_override = TV_FOG_UNION_LOD_RES10;
    for (const double zoom : {10., 11., 11.5, 12., 15.6}) {
        vp.zoom = zoom;
        vp.pitch_rad = (zoom == 11.5 ? 55. : 60.) * rad;
        for (const auto size : {256u, 512u}) {
            vp.grid_size_px = size;
            vp.bearing_rad = (size == 256 ? -90. : 37.) * rad;
            tv_fog_sdf_view_t view{}, expected{};
            const auto required = zoom <= 12 ? TV_FOG_SDF_NEEDS_EXACT_M0 : TV_FOG_SDF_OK;
            REQUIRE(tv_fog_sdf_build_viewport_r16f(session, masked, &vp, &view) == required);
            REQUIRE(tv_fog_sdf_build_viewport_r16f(fresh, reference, &vp, &expected) == required);
            REQUIRE(view.byte_len == expected.byte_len && view.meta.source_ring_count == 1);
            const size_t n = static_cast<size_t>(size) * size;
            REQUIRE(std::equal(view.r16f_texels, view.r16f_texels + n, expected.r16f_texels));
            const auto generation = view.meta.generation_id;
            tv_fog_sdf_dirty_rect_t dirty{};
            if (required == TV_FOG_SDF_NEEDS_EXACT_M0) {
                REQUIRE(!generation && tv_fog_sdf_session_current_view(session, &view) != TV_FOG_SDF_OK);
                REQUIRE(tv_fog_sdf_patch_unlocked_hex_r16f(session, masked, hidden.lat_deg, hidden.lon_deg,
                    lat.data() + offsets[2], lon.data() + offsets[2], offsets[3] - offsets[2], &dirty, &view)
                    == TV_FOG_SDF_NEEDS_FULL_REBUILD);
                REQUIRE(!view.r16f_texels && !dirty.width && !dirty.height);
                continue;
            }
            REQUIRE(tv_fog_sdf_patch_unlocked_hex_r16f(session, masked, hidden.lat_deg, hidden.lon_deg,
                lat.data() + offsets[2], lon.data() + offsets[2], offsets[3] - offsets[2], &dirty, &view) == TV_FOG_SDF_NO_OP);
            REQUIRE(!dirty.width && !dirty.height && view.meta.generation_id == generation);
            REQUIRE(std::equal(view.r16f_texels, view.r16f_texels + n, expected.r16f_texels));
            if (zoom == 15.6) {
                REQUIRE(revealed(view, a) && revealed(view, b));
                REQUIRE(!revealed(view, path[2]) && !revealed(view, hidden));
            }
        }
    }
    tv_fog_sdf_session_destroy(fresh);
    tv_fog_sdf_session_destroy(session);
    tv_fog_union_destroy(reference);
    tv_fog_union_destroy(masked);
}

void test_center_footprints() {
    for (double latitude : {52.515, 69.}) {
        for (double longitude : {13.36, 179.99995, -179.99995}) {
            const LatLng seed{latitude * rad, longitude * rad};
            H3Index id{};
            LatLng center{};
            CellBoundary boundary{};
            REQUIRE(latLngToCell(&seed, 10, &id) == E_SUCCESS && cellToLatLng(id, &center) == E_SUCCESS);
            REQUIRE(cellToBoundary(id, &boundary) == E_SUCCESS);
            const tv_fog_union_cell_t cell{id, 0, 0, center.lat / rad, center.lng / rad};
            tv_fog_union_t* u{};
            tv_fog_sdf_session_t* s{};
            REQUIRE(tv_fog_union_create(&u) == TV_FOG_OK && tv_fog_sdf_session_create(&s) == TV_FOG_SDF_OK);
            tv_fog_sdf_viewport_params_t vp{};
            vp.center_lat_deg = cell.lat_deg;
            vp.center_lon_deg = cell.lon_deg;
            vp.zoom = 15.6;
            vp.fov_rad = 2 * std::atan(1. / 3.);
            vp.viewport_width_pt = 390;
            vp.viewport_height_pt = 844;
            vp.grid_size_px = 256;
            tv_fog_sdf_view_t view{};
            tv_fog_sdf_dirty_rect_t dirty{};
            auto build = [&] { REQUIRE(tv_fog_sdf_build_viewport_r16f(s, u, &vp, &view) == TV_FOG_SDF_OK); };
            double lat[10]{}, lon[10]{};
            for (int i = 0; i < boundary.numVerts; ++i) {
                lat[i] = boundary.verts[i].lat / rad;
                lon[i] = boundary.verts[i].lng / rad;
            }
            const uint32_t offsets[] = {0, static_cast<uint32_t>(boundary.numVerts)};
            const tv_fog_privacy_circle_t coarse_zone{cell.lat_deg,
                std::remainder(cell.lon_deg + 700. / (6378137. * rad * std::cos(center.lat)), 360.), 500.};
            REQUIRE(tv_fog_union_set_privacy_circles(u, &coarse_zone, 1) == TV_FOG_OK);
            REQUIRE(tv_fog_union_set_cells(u, nullptr, 0) == TV_FOG_OK);
            vp.lod_override = TV_FOG_UNION_LOD_RES7;
            build();
            REQUIRE(tv_fog_sdf_patch_unlocked_hex_r16f(s, u, cell.lat_deg, cell.lon_deg, nullptr, nullptr, 0,
                                                        &dirty, &view) == TV_FOG_SDF_NO_OP);
            REQUIRE(!dirty.width && !dirty.height && view.r16f_texels);
            for (double shift : {-520., 520., 5000.}) {
                const bool blocked = std::abs(shift) < 1000;
                const tv_fog_privacy_circle_t circle{cell.lat_deg,
                    std::remainder(cell.lon_deg + shift / (6378137. * rad * std::cos(center.lat)), 360.), 500.};
                REQUIRE(tv_fog_union_set_privacy_circles(u, &circle, 1) == TV_FOG_OK);
                tv_fog_union_view_t exact{};
                REQUIRE(tv_fog_union_build_exact_polygons(u, lat, lon, offsets, 1, nullptr, &exact) == TV_FOG_OK);
                vp.lod_override = TV_FOG_UNION_LOD_RES10;
                build();
                REQUIRE(revealed(view, cell) != blocked);
                REQUIRE(tv_fog_union_set_cells(u, &cell, 1) == TV_FOG_OK);
                for (auto lod : {TV_FOG_UNION_LOD_RES10, TV_FOG_UNION_LOD_RES8, TV_FOG_UNION_LOD_RES7}) {
                    vp.lod_override = lod;
                    build();
                    REQUIRE(revealed(view, cell) != blocked);
                    if (blocked) REQUIRE(view.meta.source_ring_count == 0);
                }
                REQUIRE(tv_fog_union_set_cells(u, nullptr, 0) == TV_FOG_OK);
                vp.lod_override = TV_FOG_UNION_LOD_RES10;
                build();
                const auto gen = view.meta.generation_id;
                const auto status = tv_fog_sdf_patch_unlocked_hex_r16f(s, u, cell.lat_deg, cell.lon_deg,
                    nullptr, nullptr, 0, &dirty, &view);
                REQUIRE(status == (blocked ? TV_FOG_SDF_NO_OP : TV_FOG_SDF_OK));
                REQUIRE(revealed(view, cell) != blocked);
                if (blocked) REQUIRE(!dirty.width && !dirty.height && view.meta.generation_id == gen);
            }
            tv_fog_sdf_session_destroy(s);
            tv_fog_union_destroy(u);
        }
    }
}

double distance_m(uint16_t half) {
    const auto exponent = static_cast<int>((half >> 10) & 31u);
    REQUIRE(exponent != 31);
    const auto mantissa = static_cast<int>(half & 1023u);
    const double d = exponent ? std::ldexp(1024. + mantissa, exponent - 25) : std::ldexp(mantissa, -24);
    return (half & 0x8000u) ? -d : d;
}

void disjoint_patches(uint32_t size) {
    const auto path = route();
    tv_fog_sdf_viewport_params_t vp{};
    vp.center_lat_deg = path[6].lat_deg;
    vp.center_lon_deg = path[6].lon_deg;
    vp.zoom = 15.6;
    vp.pitch_rad = 55 * rad;
    vp.viewport_width_pt = 390;
    vp.viewport_height_pt = 844;
    vp.fov_rad = 2 * std::atan(1. / 3.);
    vp.grid_size_px = size;
    tv_fog_union_t* u{};
    tv_fog_sdf_session_t* s{};
    REQUIRE(tv_fog_union_create(&u) == TV_FOG_OK && tv_fog_sdf_session_create(&s) == TV_FOG_SDF_OK);
    REQUIRE(tv_fog_union_set_privacy_circles(u, nullptr, 0) == TV_FOG_OK);
    std::vector<uint32_t> offsets{0};
    std::vector<double> lat, lon;
    tv_fog_union_view_t rings{};
    REQUIRE(tv_fog_union_build_exact_polygons(u, nullptr, nullptr, offsets.data(), 0, nullptr, &rings) == TV_FOG_OK);
    tv_fog_sdf_view_t patched{};
    REQUIRE(tv_fog_sdf_build_viewport_r16f(s, u, &vp, &patched) == TV_FOG_SDF_OK);
    const size_t count = static_cast<size_t>(size) * size;
    const double step = patched.meta.meters_per_texel;
    const double halo = patched.meta.dissolve_width_meters + patched.meta.subtexel_guard_meters;
    double worst = 0, far = 0;
    for (size_t i = 0; i <= 12; i += 3) {
        const auto& cell = path[i];
        CellBoundary boundary{};
        REQUIRE(cellToBoundary(cell.cell_id, &boundary) == E_SUCCESS);
        const auto start = offsets.back();
        for (int j = 0; j < boundary.numVerts; ++j) {
            lat.push_back(boundary.verts[j].lat / rad);
            lon.push_back(boundary.verts[j].lng / rad);
        }
        offsets.push_back(static_cast<uint32_t>(lat.size()));
        std::vector<uint16_t> before(patched.r16f_texels, patched.r16f_texels + count);
        tv_fog_sdf_dirty_rect_t dirty{};
        REQUIRE(tv_fog_sdf_patch_unlocked_hex_r16f(s, u, cell.lat_deg, cell.lon_deg, lat.data() + start, lon.data() + start,
            offsets.back() - start, &dirty, &patched) == TV_FOG_SDF_OK);
        tv_fog_union_t* ref{};
        tv_fog_sdf_session_t* fresh{};
        REQUIRE(tv_fog_union_create(&ref) == TV_FOG_OK && tv_fog_sdf_session_create(&fresh) == TV_FOG_SDF_OK);
        REQUIRE(tv_fog_union_set_privacy_circles(ref, nullptr, 0) == TV_FOG_OK);
        REQUIRE(tv_fog_union_build_exact_polygons(ref, lat.data(), lon.data(), offsets.data(),
            static_cast<uint32_t>(offsets.size() - 1), nullptr, &rings) == TV_FOG_OK);
        tv_fog_sdf_view_t full{};
        REQUIRE(tv_fog_sdf_build_viewport_r16f(fresh, ref, &vp, &full) == TV_FOG_SDF_OK);
        for (size_t j = 0; j < count; ++j) {
            const auto x = j % size, y = j / size;
            const auto old = before[j], updated = patched.r16f_texels[j];
            if (x < dirty.x0 || x >= dirty.x0 + dirty.width || y < dirty.y0 || y >= dirty.y0 + dirty.height)
                REQUIRE(old == updated);
            const double a = distance_m(updated), b = distance_m(full.r16f_texels[j]);
            REQUIRE((a < 0.) == (b < 0.));
            if (old & 0x8000u) REQUIRE(updated == old);
            if (std::abs(b) <= halo + 2. * step) {
                worst = std::max(worst, std::abs(a - b));
                REQUIRE(std::abs(a - b) <= std::max(.125, .25 * step));
            } else if (a != b && b > 0) {
                REQUIRE(a > halo && b > halo);
                far = std::max(far, std::abs(a - b));
            }
        }
        tv_fog_sdf_session_destroy(fresh);
        tv_fog_union_destroy(ref);
    }
    std::printf("Disjoint %u, 5 patches: worst band=%.6f m, far=%.3f m\n", size, worst, far);
    tv_fog_sdf_session_destroy(s);
    tv_fog_union_destroy(u);
}

void ride(uint32_t size, size_t background, bool exact = false) {
    auto path = route();
    std::vector<uint32_t> offsets{0};
    std::vector<double> lat, lon;
    if (exact) {
        for (const auto& cell : path) {
            CellBoundary boundary{};
            REQUIRE(cellToBoundary(cell.cell_id, &boundary) == E_SUCCESS);
            for (int j = 0; j < boundary.numVerts; ++j) {
                lat.push_back(boundary.verts[j].lat / rad);
                lon.push_back(boundary.verts[j].lng / rad);
            }
            offsets.push_back(static_cast<uint32_t>(lat.size()));
        }
    }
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
    tv_fog_sdf_session_t* revision_control{};
    REQUIRE(tv_fog_union_create(&u) == TV_FOG_OK);
    REQUIRE(tv_fog_sdf_session_create(&s) == TV_FOG_SDF_OK);
    REQUIRE(tv_fog_sdf_session_create(&revision_control) == TV_FOG_SDF_OK);
    REQUIRE(tv_fog_union_set_privacy_circles(u, nullptr, 0) == TV_FOG_OK);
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
        const auto* lats = exact ? lat.data() + offsets[i] : nullptr;
        const auto* lons = exact ? lon.data() + offsets[i] : nullptr;
        const auto vertices = exact ? offsets[i + 1] - offsets[i] : 0u;
        vp.center_lat_deg = p.lat_deg;
        vp.center_lon_deg = p.lon_deg;
        const auto t0 = Clock::now();
        if (i) {
            tv_fog_sdf_dirty_rect_t dirty{};
            REQUIRE(tv_fog_sdf_patch_unlocked_hex_r16f(s, u, p.lat_deg, p.lon_deg, lats, lons, vertices,
                                                        &dirty, &view) == TV_FOG_SDF_NEEDS_FULL_REBUILD);
            REQUIRE(!view.r16f_texels && !dirty.width && !dirty.height && !view.meta.generation_id);
            REQUIRE(tv_fog_sdf_session_current_view(s, &view) != TV_FOG_SDF_OK);
        }
        const auto t1 = Clock::now();
        if (exact) {
            tv_fog_union_view_t rings{};
            REQUIRE(tv_fog_union_build_exact_polygons(u, lat.data(), lon.data(), offsets.data(),
                static_cast<uint32_t>(i + 1), nullptr, &rings) == TV_FOG_OK && rings.ring_count == 1);
        } else {
            cells.push_back(p);
            REQUIRE(tv_fog_union_set_cells(u, cells.data(), cells.size()) == TV_FOG_OK);
        }
        const auto t2 = Clock::now();
        if (i) {
            tv_fog_sdf_dirty_rect_t stale{};
            REQUIRE(tv_fog_sdf_patch_unlocked_hex_r16f(revision_control, u, p.lat_deg, p.lon_deg, lats, lons, vertices,
                                                        &stale, &view) == TV_FOG_SDF_NEEDS_FULL_REBUILD);
            REQUIRE(!view.r16f_texels && !view.meta.generation_id && !stale.width && !stale.height);
        }
        const auto rebuild_start = Clock::now();
        REQUIRE(tv_fog_sdf_build_viewport_r16f(s, u, &vp, &view) == TV_FOG_SDF_OK);
        const auto t3 = Clock::now();
        tv_fog_sdf_view_t control{};
        REQUIRE(tv_fog_sdf_build_viewport_r16f(revision_control, u, &vp, &control) == TV_FOG_SDF_OK);
        REQUIRE(std::equal(control.r16f_texels, control.r16f_texels + static_cast<size_t>(size) * size, view.r16f_texels));
        REQUIRE(revealed(view, p));
        if (i) {
            REQUIRE(revealed(view, path[i - 1]));
            if (exact) {
                const auto& prev = path[i - 1];
                REQUIRE(revealed(view, {0, 0, 0, (prev.lat_deg + p.lat_deg) / 2., (prev.lon_deg + p.lon_deg) / 2.}));
            }
            patch[i - 1] = ms(t0, t1);
            replace[i - 1] = ms(t1, t2);
            build[i - 1] = ms(rebuild_start, t3);
            total[i - 1] = ms(t0, t2) + ms(rebuild_start, t3);
        }
    }
    std::printf("H3 Res10 %s z15.6 55deg %u^2 +%zu: contact=%zu/%zu stale=%zu/%zu, ms p50/p95",
                exact ? "CSR" : "centers", size, background, steps, steps, steps, steps);
    print_times("patch", patch);
    print_times("set", replace);
    print_times("build", build);
    print_times("total", total);
    std::puts("");
    tv_fog_sdf_session_destroy(revision_control);
    tv_fog_sdf_session_destroy(s);
    tv_fog_union_destroy(u);
}
} // namespace

int main() {
    try {
        test_center_footprints();
        exact_neighbors();
        for (auto size : {256u, 512u}) {
            disjoint_patches(size);
            ride(size, 0);
            ride(size, 80547);
            ride(size, 0, true);
        }
    } catch (...) {
        return EXIT_FAILURE;
    }
}
