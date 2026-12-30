#include "h3api.h"
#include "tv_fog_volumetric_sdf.h"
#include "../src/fog_h3_inputs.hpp"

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
using traverse::adapters::fog::set_h3_cells;
using traverse::adapters::fog::patch_h3;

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
    REQUIRE(tv_fog_union_set_privacy_circles(reference, &mask, 1) == TV_FOG_OK);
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
            tv_fog_sdf_paired_view_t pair{}, control{};
            tv_fog_sdf_view_t rejected{};
            REQUIRE(tv_fog_sdf_build_viewport_r16f(session, masked, &vp, &rejected) == TV_FOG_SDF_NEEDS_EXACT_M0);
            REQUIRE(!rejected.r16f_texels && !rejected.byte_len && !rejected.meta.generation_id);
            REQUIRE(tv_fog_sdf_build_paired_viewport_r16f(session, masked, &vp, &pair) == TV_FOG_SDF_OK);
            REQUIRE(tv_fog_sdf_build_paired_viewport_r16f(fresh, reference, &vp, &control) == TV_FOG_SDF_OK);
            REQUIRE(pair.exact_m0.ring_count == 1 && pair.exact_m0.total_coord_pairs == 11);
            REQUIRE(std::equal(pair.exact_m0.coords_lat_lon, pair.exact_m0.coords_lat_lon + 22, control.exact_m0.coords_lat_lon));
            const auto generation = pair.generation_id;
            tv_fog_sdf_dirty_rect_t dirty{};
            const size_t n = static_cast<size_t>(size) * size;
            const auto* data = pair.aux_sdf.r16f_texels;
            const std::vector<uint16_t> before(data, data + n);
            REQUIRE(patch_h3(session, masked, hidden.cell_id, &dirty, &pair) == TV_FOG_SDF_NO_OP);
            REQUIRE(!dirty.width && !dirty.height && !pair.generation_id && !pair.aux_sdf.r16f_texels && !pair.exact_m0.coords_lat_lon);
            REQUIRE(tv_fog_sdf_current_paired_view(session, &pair) == TV_FOG_SDF_OK && pair.generation_id == generation);
            const auto& view = pair.aux_sdf;
            REQUIRE(std::equal(before.begin(), before.end(), view.r16f_texels));
            REQUIRE(std::equal(view.r16f_texels, view.r16f_texels + n, control.aux_sdf.r16f_texels));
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
            REQUIRE(!dirty.width && !dirty.height && !view.r16f_texels);
            REQUIRE(tv_fog_sdf_session_current_view(s, &view) == TV_FOG_SDF_OK);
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
                    REQUIRE(tv_fog_sdf_build_viewport_r16f(s, u, &vp, &view) == TV_FOG_SDF_NEEDS_EXACT_M0);
                    REQUIRE(!view.r16f_texels && !view.byte_len && !view.meta.generation_id);
                    REQUIRE(tv_fog_sdf_session_current_view(s, &view) != TV_FOG_SDF_OK);
                }
                REQUIRE(tv_fog_union_set_cells(u, nullptr, 0) == TV_FOG_OK);
                vp.lod_override = TV_FOG_UNION_LOD_RES10;
                build();
                const auto gen = view.meta.generation_id;
                const auto status = tv_fog_sdf_patch_unlocked_hex_r16f(s, u, cell.lat_deg, cell.lon_deg,
                    lat, lon, offsets[1], &dirty, &view);
                REQUIRE(status == (blocked ? TV_FOG_SDF_NO_OP : TV_FOG_SDF_OK));
                if (blocked) {
                    REQUIRE(!view.r16f_texels && !view.byte_len);
                    REQUIRE(tv_fog_sdf_session_current_view(s, &view) == TV_FOG_SDF_OK);
                }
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

double sample_ground(const tv_fog_sdf_view_t& view, LatLng p) {
    const auto& m = view.meta;
    const double scale = 6378137. * std::cos(m.anchor_lat_deg * rad) / m.meters_per_texel;
    const double x = std::clamp(.5 * m.width_px - .5 + std::remainder(p.lng - m.anchor_lon_deg * rad,
        2. * std::numbers::pi) * scale, 0., m.width_px - 1.);
    const double y = std::clamp(.5 * m.height_px - .5 - scale * (std::asinh(std::tan(p.lat)) -
        std::asinh(std::tan(m.anchor_lat_deg * rad))), 0., m.height_px - 1.);
    const auto ix = static_cast<uint32_t>(x), iy = static_cast<uint32_t>(y);
    auto row = [&](uint32_t j) {
        const auto* start = view.r16f_texels + static_cast<size_t>(j) * m.width_px;
        return std::lerp(distance_m(start[ix]), distance_m(start[std::min(ix + 1, m.width_px - 1)]), x - ix);
    };
    return std::lerp(row(iy), row(std::min(iy + 1, m.height_px - 1)), y - iy);
}

bool in_m0(const tv_fog_union_view_t& mask, LatLng p) {
    bool inside = false;
    for (uint32_t r = 0; r < mask.ring_count; ++r) {
        const auto* ring = mask.coords_lat_lon + size_t{2} * mask.ring_start_indices[r];
        for (uint32_t i = 1; i < mask.ring_point_counts[r]; ++i) {
            const auto* a = ring + size_t{2} * (i - 1);
            const auto* b = a + 2;
            const double x = std::remainder(a[1] * rad - p.lng, 2 * std::numbers::pi);
            const double y = a[0] * rad - p.lat;
            const double yb = b[0] * rad - p.lat;
            const double dx = std::remainder((b[1] - a[1]) * rad, 2 * std::numbers::pi);
            if ((y > 0) != (yb > 0) && x - y * dx / (yb - y) > 0) inside = !inside;
        }
    }
    return inside;
}

void check_protected_disk(const tv_fog_sdf_paired_view_t& pair, const tv_fog_privacy_circle_t& zone) {
    const double lat = zone.effective_lat_deg * rad, lon = zone.effective_lon_deg * rad;
    for (int angle = 0; angle < 360; angle += 2) {
        for (double fraction : {0., .5, .99, 1.}) {
            const double arc = fraction * zone.effective_radius_m / 6371008.8;
            const double y = std::asin(std::sin(lat) * std::cos(arc) +
                std::cos(lat) * std::sin(arc) * std::cos(angle * rad));
            const double x = lon + std::atan2(std::sin(angle * rad) * std::sin(arc) * std::cos(lat),
                std::cos(arc) - std::sin(lat) * std::sin(y));
            REQUIRE(!in_m0(pair.exact_m0, {y, x}));
            REQUIRE(sample_ground(pair.aux_sdf, {y, x}) > pair.aux_sdf.meta.subtexel_guard_meters);
        }
    }
}

void test_ground_authority() {
    const LatLng seed{52.515 * rad, 13.36 * rad};
    H3Index h{};
    LatLng a{};
    REQUIRE(latLngToCell(&seed, 10, &h) == E_SUCCESS && cellToLatLng(h, &a) == E_SUCCESS);
    const tv_fog_union_cell_t center{h, 7, 8, a.lat / rad, a.lng / rad};
    tv_fog_union_t* u{};
    tv_fog_sdf_session_t* s{};
    REQUIRE(tv_fog_union_create(&u) == TV_FOG_OK && tv_fog_sdf_session_create(&s) == TV_FOG_SDF_OK);
    REQUIRE(tv_fog_union_set_cells(u, &center, 1) == TV_FOG_OK);
    tv_fog_sdf_viewport_params_t vp{};
    vp.center_lat_deg = center.lat_deg;
    vp.center_lon_deg = center.lon_deg;
    vp.viewport_width_pt = 390;
    vp.viewport_height_pt = 844;
    vp.fov_rad = 2 * std::atan(1. / 3.);
    vp.zoom = 11;
    vp.pitch_rad = 60 * rad;
    tv_fog_sdf_view_t view{};
    auto build = [&] {
        const auto status = tv_fog_sdf_build_viewport_r16f(s, u, &vp, &view);
        if (status == TV_FOG_SDF_OK) return true;
        REQUIRE(status == TV_FOG_SDF_NEEDS_EXACT_M0 && !view.r16f_texels && !view.byte_len && !view.meta.generation_id);
        REQUIRE(tv_fog_sdf_session_current_view(s, &view) != TV_FOG_SDF_OK && !view.r16f_texels);
        tv_fog_sdf_dirty_rect_t dirty{1, 2, 3, 4, 5};
        REQUIRE(tv_fog_sdf_patch_unlocked_hex_r16f(s, u, center.lat_deg, center.lon_deg, nullptr, nullptr, 0,
            &dirty, &view) == TV_FOG_SDF_NEEDS_FULL_REBUILD);
        REQUIRE(!dirty.x0 && !dirty.y0 && !dirty.width && !dirty.height && !dirty.patch_time_us && !view.r16f_texels);
        return false;
    };
    struct Gap {
        uint32_t size;
        tv_fog_privacy_circle_t mask;
        LatLng interior;
    };
    const Gap gaps[] = {
        {256, {52.500996035965272, 13.358353510895883, 500.}, {52.505152027612823 * rad, 13.361111975801784 * rad}},
        {512, {52.521498238432436, 13.359633027522936, 250.}, {52.519327822431464 * rad, 13.360522369175403 * rad}},
    };
    unsigned violations = 0;
    for (const auto& test : gaps) {
        vp.grid_size_px = test.size;
        REQUIRE(tv_fog_union_set_privacy_circles(u, &test.mask, 1) == TV_FOG_OK);
        const LatLng zone{test.mask.effective_lat_deg * rad, test.mask.effective_lon_deg * rad};
        REQUIRE(greatCircleDistanceM(&zone, &test.interior) < test.mask.effective_radius_m);
        const bool legacy = build();
        if (legacy) {
            const auto value = sample_ground(view, test.interior);
            std::fprintf(stderr, "Protected control %u: %.6f m\n", test.size, value);
            violations += value < 0;
        }
        REQUIRE(!legacy);
        REQUIRE(set_h3_cells(u, &h, 1) == TV_FOG_OK);
        tv_fog_sdf_paired_view_t pair{};
        REQUIRE(tv_fog_sdf_build_paired_viewport_r16f(s, u, &vp, &pair) == TV_FOG_SDF_OK);
        REQUIRE(pair.generation_id && pair.exact_m0.ring_count == 1 && in_m0(pair.exact_m0, a));
        check_protected_disk(pair, test.mask);
        const auto guarded = sample_ground(pair.aux_sdf, test.interior);
        REQUIRE(guarded > pair.aux_sdf.meta.subtexel_guard_meters);
        std::printf("Protected sample %u: %.6f m, guard %.6f m\n", test.size, guarded, pair.aux_sdf.meta.subtexel_guard_meters);
        REQUIRE(tv_fog_union_set_cells(u, &center, 1) == TV_FOG_OK);
    }
    REQUIRE(tv_fog_union_set_privacy_circles(u, nullptr, 0) == TV_FOG_OK);
    vp.zoom = 15.6;
    vp.pitch_rad = 55 * rad;
    const LatLng inside{52.515263849414644 * rad, 13.36052772975325 * rad};
    const LatLng outside{52.51426978272441 * rad, 13.359518657484509 * rad};
    H3Index check_cell{};
    REQUIRE(latLngToCell(&inside, 10, &check_cell) == E_SUCCESS && check_cell == h);
    REQUIRE(latLngToCell(&outside, 10, &check_cell) == E_SUCCESS && check_cell != h);
    const bool approximate = build();
    if (approximate) {
        const auto open = sample_ground(view, inside) - view.meta.subtexel_guard_meters;
        const auto closed = sample_ground(view, outside);
        std::fprintf(stderr, "Center vs H3: inside (guarded)=%.6f m, exterior=%.6f m\n", open, closed);
        violations += open > 0 || closed < 0;
    }
    REQUIRE(!approximate);
    std::vector<double> lat, lon;
    std::vector<uint32_t> offsets{0};
    tv_fog_union_view_t rings{};
    const H3Index neighbor = 0x8a1f1d4884b7fffULL;
    for (const auto id : {h, neighbor}) {
        CellBoundary boundary{};
        REQUIRE(cellToBoundary(id, &boundary) == E_SUCCESS);
        for (int i = 0; i < boundary.numVerts; ++i) {
            lat.push_back(boundary.verts[i].lat / rad);
            lon.push_back(boundary.verts[i].lng / rad);
        }
        offsets.push_back(static_cast<uint32_t>(lat.size()));
        REQUIRE(tv_fog_union_build_exact_polygons(u, lat.data(), lon.data(), offsets.data(),
            static_cast<uint32_t>(offsets.size() - 1), nullptr, &rings) == TV_FOG_OK && rings.ring_count == 1);
        if (id == h) {
            REQUIRE(build());
            REQUIRE(sample_ground(view, inside) <= view.meta.subtexel_guard_meters && sample_ground(view, outside) > 0);
        }
    }
    LatLng b{};
    REQUIRE(cellToLatLng(neighbor, &b) == E_SUCCESS);
    vp.center_lat_deg = std::atan(std::sinh(.5 * (std::asinh(std::tan(a.lat)) + std::asinh(std::tan(b.lat))))) / rad;
    vp.center_lon_deg = (a.lng + b.lng) / (2 * rad);
    vp.pitch_rad = 60 * rad;
    vp.bearing_rad = 83 * rad;
    const LatLng notch{52.515080409490103 * rad, 13.359449795525313 * rad};
    REQUIRE(latLngToCell(&notch, 10, &check_cell) == E_SUCCESS && check_cell != h && check_cell != neighbor);
    if (build()) {
        const auto value = sample_ground(view, notch);
        std::fprintf(stderr, "Concave exterior: %.6f m\n", value);
        violations += value < 0;
    }
    tv_fog_sdf_paired_view_t pair{};
    REQUIRE(tv_fog_sdf_build_paired_viewport_r16f(s, u, &vp, &pair) == TV_FOG_SDF_OK);
    REQUIRE(pair.exact_m0.ring_count == 1 && pair.exact_m0.total_coord_pairs == 11);
    REQUIRE(in_m0(pair.exact_m0, a) && in_m0(pair.exact_m0, b));
    REQUIRE(in_m0(pair.exact_m0, {vp.center_lat_deg * rad, vp.center_lon_deg * rad}));
    REQUIRE(!in_m0(pair.exact_m0, notch));
    REQUIRE(tv_fog_sdf_session_current_view(s, &view) != TV_FOG_SDF_OK && !view.r16f_texels);
    REQUIRE(tv_fog_sdf_current_paired_view(s, &pair) == TV_FOG_SDF_OK);
    REQUIRE(tv_fog_sdf_build_viewport_r16f(s, u, &vp, &view) == TV_FOG_SDF_NEEDS_EXACT_M0);
    REQUIRE(!view.r16f_texels && tv_fog_sdf_current_paired_view(s, &pair) != TV_FOG_SDF_OK);
    REQUIRE(!pair.generation_id && !pair.exact_m0.coords_lat_lon && !pair.aux_sdf.r16f_texels);
    tv_fog_sdf_session_destroy(s);
    tv_fog_union_destroy(u);
    REQUIRE(violations == 0);
}

void test_h3_edge_oracle() {
    tv_fog_union_t* u{};
    tv_fog_sdf_session_t* s{};
    REQUIRE(tv_fog_union_create(&u) == TV_FOG_OK && tv_fog_sdf_session_create(&s) == TV_FOG_SDF_OK);
    REQUIRE(tv_fog_union_set_privacy_circles(u, nullptr, 0) == TV_FOG_OK);
    tv_fog_sdf_viewport_params_t vp{};
    vp.viewport_width_pt = 390;
    vp.viewport_height_pt = 844;
    vp.fov_rad = 2 * std::atan(1. / 3.);
    size_t probes = 0;
    for (double lat : {-69., 0., 52.515, 69.}) {
        for (double lon : {13.36, -179.99999, 179.99999}) {
            const LatLng seed{lat * rad, lon * rad};
            H3Index disk[7]{}, origin{};
            REQUIRE(latLngToCell(&seed, 10, &origin) == E_SUCCESS && gridDisk(origin, 1, disk) == E_SUCCESS);
            const auto next = std::find_if(disk, disk + 7, [&](auto id) { return id && id != origin; });
            REQUIRE(next != disk + 7);
            const uint64_t ids[]{origin, *next};
            LatLng a{}, b{};
            CellBoundary cell{};
            REQUIRE(cellToLatLng(origin, &a) == E_SUCCESS && cellToLatLng(ids[1], &b) == E_SUCCESS);
            REQUIRE(cellToBoundary(origin, &cell) == E_SUCCESS);
            for (size_t count : {1u, 2u}) {
                REQUIRE(set_h3_cells(u, ids, count) == TV_FOG_OK);
                for (double zoom : {11., 12., 15.6, 17., 20.}) {
                    vp.zoom = zoom;
                    vp.pitch_rad = (zoom < 15. ? 60. : 55.) * rad;
                    vp.bearing_rad = (zoom * 37. - 540.) * rad;
                    vp.grid_size_px = zoom > 16. ? 512 : 256;
                    vp.center_lat_deg = a.lat / rad;
                    vp.center_lon_deg = std::remainder(a.lng / rad + (zoom - 15.) * .00001, 360.);
                    tv_fog_sdf_paired_view_t pair{};
                    REQUIRE(tv_fog_sdf_build_paired_viewport_r16f(s, u, &vp, &pair) == TV_FOG_SDF_OK);
                    const auto& mask = pair.exact_m0;
                    REQUIRE(mask.ring_count == 1 && mask.resolved_lod == TV_FOG_UNION_LOD_RES10);
                    REQUIRE(in_m0(mask, a) && in_m0(mask, b) == (count == 2));
                    const auto probe = [&](LatLng p, LatLng toward) {
                        const double dy = toward.lat - p.lat;
                        const double dx = std::remainder(toward.lng - p.lng, 2 * std::numbers::pi);
                        const double scale = .25 / (6371008.8 * std::hypot(dy, dx * std::cos(p.lat)));
                        for (double sign : {-1., 1.}) {
                            LatLng q{p.lat + sign * dy * scale, std::remainder(p.lng + sign * dx * scale, 2 * std::numbers::pi)};
                            H3Index expected{};
                            REQUIRE(latLngToCell(&q, 10, &expected) == E_SUCCESS);
                            REQUIRE(in_m0(mask, q) == (expected == origin || (count == 2 && expected == ids[1])));
                            ++probes;
                        }
                    };
                    int concave = 0;
                    for (int i = 0; i < cell.numVerts; ++i) {
                        const auto p = cell.verts[i], q = cell.verts[(i + 1) % cell.numVerts];
                        probe({(p.lat + q.lat) * .5, p.lng + .5 * std::remainder(q.lng - p.lng, 2 * std::numbers::pi)}, a);
                        if (count == 2 && greatCircleDistanceM(&p, &b) < 100.) {
                            probe(p, {(a.lat + b.lat) * .5, a.lng + .5 * std::remainder(b.lng - a.lng, 2 * std::numbers::pi)});
                            ++concave;
                        } else {
                            probe(p, a);
                        }
                    }
                    REQUIRE(concave == (count == 2 ? 2 : 0));
                }
            }
        }
    }
    std::printf("Independent H3 edge/vertex probes: %zu\n", probes);
    tv_fog_sdf_session_destroy(s);
    tv_fog_union_destroy(u);
}

void test_sampling_footprint() {
    tv_fog_union_t* u{};
    tv_fog_sdf_session_t* s{};
    REQUIRE(tv_fog_union_create(&u) == TV_FOG_OK && tv_fog_sdf_session_create(&s) == TV_FOG_SDF_OK);
    tv_fog_sdf_viewport_params_t vp{};
    vp.viewport_width_pt = 390;
    vp.viewport_height_pt = 844;
    vp.fov_rad = 2 * std::atan(1. / 3.);
    for (double latitude : {0., 52.515, 69.}) {
        for (double longitude : {13.36, 179.99999, -179.99999}) {
            for (int resolution : {7, 8, 10}) {
                const LatLng seed{latitude * rad, longitude * rad};
                H3Index h{};
                CellBoundary polygon{};
                LatLng center{};
                REQUIRE(latLngToCell(&seed, resolution, &h) == E_SUCCESS && cellToBoundary(h, &polygon) == E_SUCCESS);
                REQUIRE(cellToLatLng(h, &center) == E_SUCCESS);
                const auto top = *std::max_element(polygon.verts, polygon.verts + polygon.numVerts,
                    [](LatLng a, LatLng b) { return a.lat < b.lat; });
                vp.center_lat_deg = center.lat / rad;
                vp.center_lon_deg = center.lng / rad;
                for (double zoom : {11., 15.6, 20.}) {
                    vp.zoom = zoom;
                    vp.pitch_rad = (zoom == 15.6 ? 55. : 60.) * rad;
                    vp.bearing_rad = (zoom == 11. ? 0. : 83.) * rad;
                    vp.grid_size_px = zoom == 20. ? 512 : 256;
                    const double gap = zoom == 11. ? 1.13 : 3.93;
                    const tv_fog_privacy_circle_t zone{(top.lat + (100. + gap) / 6371008.8) / rad, top.lng / rad, 100.};
                    REQUIRE(tv_fog_union_set_privacy_circles(u, &zone, 1) == TV_FOG_OK);
                    REQUIRE(set_h3_cells(u, &h, 1) == TV_FOG_OK);
                    tv_fog_sdf_paired_view_t pair{};
                    REQUIRE(tv_fog_sdf_build_paired_viewport_r16f(s, u, &vp, &pair) == TV_FOG_SDF_OK);
                    REQUIRE(pair.exact_m0.ring_count == 1 && in_m0(pair.exact_m0, center));
                    check_protected_disk(pair, zone);
                    if (resolution == 10 && zoom == 15.6) {
                        REQUIRE(set_h3_cells(u, nullptr, 0) == TV_FOG_OK);
                        REQUIRE(tv_fog_sdf_build_paired_viewport_r16f(s, u, &vp, &pair) == TV_FOG_SDF_OK);
                        const auto generation = pair.generation_id;
                        tv_fog_sdf_dirty_rect_t dirty{};
                        REQUIRE(patch_h3(s, u, h, &dirty, &pair) == TV_FOG_SDF_OK);
                        REQUIRE(pair.generation_id == generation + 1 && dirty.width && dirty.height);
                        REQUIRE(in_m0(pair.exact_m0, center));
                        check_protected_disk(pair, zone);
                        REQUIRE(tv_fog_sdf_patch_paired_hex_r16f(s, u, vp.center_lat_deg, vp.center_lon_deg,
                            nullptr, nullptr, 0, &dirty, &pair) == TV_FOG_SDF_NEEDS_EXACT_M0);
                        REQUIRE(!dirty.width && !pair.generation_id && !pair.exact_m0.coords_lat_lon);
                        REQUIRE(tv_fog_sdf_current_paired_view(s, &pair) != TV_FOG_SDF_OK);
                    }
                }
            }
        }
    }
    tv_fog_sdf_session_destroy(s);
    tv_fog_union_destroy(u);
}

// The camera frame is unpitched, so the grid center coincides with the anchor.
void test_clamped_zone_support() {
    tv_fog_union_t* u{};
    tv_fog_sdf_session_t* s{};
    REQUIRE(tv_fog_union_create(&u) == TV_FOG_OK && tv_fog_sdf_session_create(&s) == TV_FOG_SDF_OK);
    tv_fog_sdf_viewport_params_t vp{};
    vp.viewport_width_pt = 390;
    vp.viewport_height_pt = 844;
    vp.fov_rad = 2 * std::atan(1. / 3.);
    vp.zoom = 15.6;
    size_t checks = 0;
    for (double side : {-1., 1.}) {
        const LatLng seed{side * 69. * rad, side * 179.99999 * rad};
        H3Index h{};
        CellBoundary polygon{};
        LatLng center{};
        REQUIRE(latLngToCell(&seed, 10, &h) == E_SUCCESS && cellToBoundary(h, &polygon) == E_SUCCESS);
        REQUIRE(cellToLatLng(h, &center) == E_SUCCESS);
        const double scale = 6378137. * std::cos(center.lat);
        const double merc_y = std::asinh(std::tan(center.lat));
        const auto offset = [&](double east, double north) {
            return LatLng{std::atan(std::sinh(merc_y + north / scale)),
                          std::remainder(center.lng + east / scale, 2 * std::numbers::pi)};
        };
        for (auto size : {256u, 512u}) {
            vp.grid_size_px = size;
            vp.overscan_factor = size == 256 ? 1.6 : 2.2;
            const double meters_per_pt = 2 * std::numbers::pi * scale / (512. * std::exp2(vp.zoom));
            const double width = vp.overscan_factor * vp.viewport_height_pt * meters_per_pt + 2 * 105.;
            const double edge = .5 * width * (1. - 1. / size);
            for (int x : {-1, 0, 1}) for (int y : {-1, 0, 1}) {
                if (!x && !y) continue;
                const double ex = x / std::hypot(x, y), ny = y / std::hypot(x, y);
                double extent = 0., vertex_e = 0., vertex_n = 0.;
                for (int i = 0; i < polygon.numVerts; ++i) {
                    const auto& v = polygon.verts[i];
                    const double east = std::remainder(v.lng - center.lng, 2 * std::numbers::pi) * scale;
                    const double north = (std::asinh(std::tan(v.lat)) - merc_y) * scale;
                    if (const double projection = ex * east + ny * north; projection > extent) {
                        extent = projection;
                        vertex_e = east;
                        vertex_n = north;
                    }
                }
                for (bool far : {false, true}) {
                    const double radius = far ? 500. : 100.;
                    const double distance = far ? 5000. : radius + (size == 256 ? 1.13 : 3.93);
                    const double east = (far ? 0. : vertex_e) + ex * distance;
                    const double north = (far ? 0. : vertex_n) + ny * distance;
                    const auto zone_center = offset(east, north);
                    const tv_fog_privacy_circle_t zone{zone_center.lat / rad, zone_center.lng / rad, radius};
                    // Place the circle across the edge/corner, or place the open cell just inside it.
                    const auto camera = offset((far ? 20. * ex : east - ex * .25 * radius) - x * edge,
                                               (far ? 20. * ny : north - ny * .25 * radius) - y * edge);
                    vp.center_lat_deg = camera.lat / rad;
                    vp.center_lon_deg = camera.lng / rad;
                    for (bool patch : {false, true}) {
                        tv_fog_sdf_paired_view_t pair{};
                        const auto& view = pair.aux_sdf;
                        const auto build = [&](bool protect) {
                            REQUIRE(tv_fog_union_set_privacy_circles(u, protect ? &zone : nullptr, protect ? 1 : 0) == TV_FOG_OK);
                            REQUIRE(set_h3_cells(u, patch ? nullptr : &h, patch ? 0 : 1) == TV_FOG_OK);
                            REQUIRE(tv_fog_sdf_build_paired_viewport_r16f(s, u, &vp, &pair) == TV_FOG_SDF_OK);
                            if (patch) {
                                tv_fog_sdf_dirty_rect_t dirty{};
                                REQUIRE(patch_h3(s, u, h, &dirty, &pair) == TV_FOG_SDF_OK);
                                REQUIRE(dirty.width && dirty.height);
                            }
                            REQUIRE(pair.exact_m0.ring_count == 1 && in_m0(pair.exact_m0, center));
                            REQUIRE(pair.generation_id && pair.generation_id == view.meta.generation_id);
                        };
                        build(false);
                        const std::vector<uint16_t> before(view.r16f_texels, view.r16f_texels + static_cast<size_t>(size) * size);
                        if (far) REQUIRE(sample_ground(view, zone_center) < 0.);
                        build(true);
                        REQUIRE(sample_ground(view, center) < 0.);
                        check_protected_disk(pair, zone);
                        const auto& m = view.meta;
                        const double unit = 6378137. * std::cos(m.anchor_lat_deg * rad) / m.meters_per_texel;
                        const double cx = (size - 1) * .5 + unit * std::remainder(zone_center.lng - m.anchor_lon_deg * rad,
                                                                                2 * std::numbers::pi);
                        const double cy = (size - 1) * .5 - unit * (std::asinh(std::tan(zone_center.lat)) -
                                                                    std::asinh(std::tan(m.anchor_lat_deg * rad)));
                        const double disk = unit * radius / (6371008.8 * std::cos(zone_center.lat));
                        const auto outside = [size](double c) { return std::max({0., -c, c - (size - 1)}); };
                        const double over = std::hypot(outside(cx), outside(cy));
                        REQUIRE(far ? over > disk : (over > 0. && over < disk));
                        if (x && y) {
                            const auto corner = (y > 0 ? 0u : (size - 1) * size) + (x < 0 ? 0u : size - 1);
                            const double arc = radius / 6371000.;
                            const double projected = 6378137. * std::cos(m.anchor_lat_deg * rad) * arc /
                                                     std::cos(std::abs(zone_center.lat) + arc);
                            const double minimum = projected + std::sqrt(2.) * m.meters_per_texel + m.subtexel_guard_meters;
                            REQUIRE(distance_m(view.r16f_texels[corner]) >= minimum);
                        }
                        // Independent bilinear support oracle. Border texels cover an unbounded interval.
                        const auto separation = [size](double c, uint32_t i) {
                            if (i == 0) return std::max(0., c - 1.);
                            if (i == size - 1) return std::max(0., i - 1. - c);
                            return std::max(0., std::abs(c - i) - 1.);
                        };
                        size_t influenced = 0, changed = 0;
                        for (uint32_t j = 0; j < size; ++j) for (uint32_t i = 0; i < size; ++i) {
                            const auto k = j * size + i;
                            if (far && i && i + 1 < size && j && j + 1 < size) REQUIRE(before[k] == view.r16f_texels[k]);
                            if (std::hypot(separation(cx, i), separation(cy, j)) > disk) continue;
                            REQUIRE(distance_m(view.r16f_texels[k]) > m.subtexel_guard_meters);
                            ++influenced;
                            changed += before[k] != view.r16f_texels[k];
                        }
                        REQUIRE(influenced && changed);
                        ++checks;
                    }
                }
            }
        }
    }
    std::printf("Clamped full/patch edge and corner controls: %zu\n", checks);
    tv_fog_sdf_session_destroy(s);
    tv_fog_union_destroy(u);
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

std::vector<uint64_t> background_cells() {
    const LatLng seed{52.515 * rad, 13.362 * rad};
    H3Index h{};
    int64_t n{};
    REQUIRE(latLngToCell(&seed, 10, &h) == E_SUCCESS && maxGridDiskSize(200, &n) == E_SUCCESS);
    std::vector<uint64_t> disk(static_cast<size_t>(n));
    REQUIRE(gridDisk(h, 200, disk.data()) == E_SUCCESS);
    std::vector<uint64_t> result;
    result.reserve(80547);
    for (auto id : disk) {
        LatLng p{};
        if (!id) continue;
        REQUIRE(cellToLatLng(id, &p) == E_SUCCESS);
        if (p.lat > 52.505 * rad && p.lat < 52.535 * rad && p.lng > 13.362 * rad) continue;
        result.push_back(id);
        if (result.size() == 80547) break;
    }
    REQUIRE(result.size() == 80547);
    return result;
}

void ride(uint32_t size, size_t background, bool exact = false) {
    const auto path = route();
    std::vector<uint64_t> cells = background ? background_cells() : std::vector<uint64_t>{};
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
    tv_fog_sdf_paired_view_t pair{};
    const auto& view = pair.aux_sdf;
    if (background) {
        const tv_fog_privacy_circle_t mask{52.518, 13.372, 420.};
        REQUIRE(tv_fog_union_set_privacy_circles(u, &mask, 1) == TV_FOG_OK);
        const auto begin = Clock::now();
        REQUIRE(set_h3_cells(u, cells.data(), cells.size()) == TV_FOG_OK);
        const auto installed = Clock::now();
        vp.center_lat_deg = 52.515;
        vp.center_lon_deg = 13.362;
        REQUIRE(tv_fog_sdf_build_paired_viewport_r16f(s, u, &vp, &pair) == TV_FOG_SDF_OK);
        REQUIRE(pair.exact_m0.ring_count && pair.generation_id == view.meta.generation_id);
        check_protected_disk(pair, mask);
        std::array<double, 40> timings{};
        const double limit = size == 256 ? 1. : 3.5;
        size_t within = 0;
        for (auto& sample : timings) {
            const auto t = Clock::now();
            const auto status = tv_fog_sdf_build_paired_viewport_r16f(s, u, &vp, &pair);
            sample = ms(t, Clock::now());
            REQUIRE(status == TV_FOG_SDF_OK && pair.generation_id && pair.exact_m0.ring_count && view.r16f_texels);
            within += sample < limit;
        }
        std::sort(timings.begin(), timings.end());
        std::printf("[AC4 H3] %u n=80547 install=%.3f ms min/p50/p95=%.4f/%.4f/%.4f ms <%.1f=%zu/40\n",
            size, ms(begin, installed), timings.front(), timings[19], timings[37], limit, within);
        REQUIRE(tv_fog_union_set_privacy_circles(u, nullptr, 0) == TV_FOG_OK);
    }
    Times patch{}, replace{}, build{}, total{};
    for (size_t i = 0; i < path.size(); ++i) {
        const auto& p = path[i];
        vp.center_lat_deg = p.lat_deg;
        vp.center_lon_deg = p.lon_deg;
        const auto t0 = Clock::now();
        if (i) {
            tv_fog_sdf_dirty_rect_t dirty{};
            REQUIRE(patch_h3(s, u, p.cell_id, &dirty, &pair) == TV_FOG_SDF_NEEDS_FULL_REBUILD);
            REQUIRE(!view.r16f_texels && !dirty.width && !dirty.height && !view.meta.generation_id);
            REQUIRE(tv_fog_sdf_current_paired_view(s, &pair) != TV_FOG_SDF_OK);
        }
        const auto t1 = Clock::now();
        if (exact) {
            tv_fog_union_view_t rings{};
            REQUIRE(tv_fog_union_build_exact_polygons(u, lat.data(), lon.data(), offsets.data(),
                static_cast<uint32_t>(i + 1), nullptr, &rings) == TV_FOG_OK && rings.ring_count == 1);
        } else {
            cells.push_back(p.cell_id);
            REQUIRE(set_h3_cells(u, cells.data(), cells.size()) == TV_FOG_OK);
        }
        const auto t2 = Clock::now();
        if (i) {
            tv_fog_sdf_dirty_rect_t stale{};
            REQUIRE(patch_h3(revision_control, u, p.cell_id, &stale, &pair) == TV_FOG_SDF_NEEDS_FULL_REBUILD);
            REQUIRE(!view.r16f_texels && !view.meta.generation_id && !stale.width && !stale.height);
        }
        const auto rebuild_start = Clock::now();
        REQUIRE(tv_fog_sdf_build_paired_viewport_r16f(s, u, &vp, &pair) == TV_FOG_SDF_OK);
        const auto t3 = Clock::now();
        tv_fog_sdf_paired_view_t second{};
        const auto& control = second.aux_sdf;
        REQUIRE(tv_fog_sdf_build_paired_viewport_r16f(revision_control, u, &vp, &second) == TV_FOG_SDF_OK);
        REQUIRE(std::equal(control.r16f_texels, control.r16f_texels + static_cast<size_t>(size) * size, view.r16f_texels));
        REQUIRE(pair.exact_m0.ring_count && pair.exact_m0.total_coord_pairs == second.exact_m0.total_coord_pairs);
        REQUIRE(std::equal(pair.exact_m0.coords_lat_lon, pair.exact_m0.coords_lat_lon + size_t{2} * pair.exact_m0.total_coord_pairs,
                           second.exact_m0.coords_lat_lon));
        tv_fog_union_t* ref{};
        tv_fog_sdf_session_t* fresh{};
        REQUIRE(tv_fog_union_create(&ref) == TV_FOG_OK && tv_fog_sdf_session_create(&fresh) == TV_FOG_SDF_OK);
        REQUIRE(tv_fog_union_set_privacy_circles(ref, nullptr, 0) == TV_FOG_OK);
        if (exact) {
            tv_fog_union_view_t rings{};
            REQUIRE(tv_fog_union_build_exact_polygons(ref, lat.data(), lon.data(), offsets.data(),
                static_cast<uint32_t>(i + 1), nullptr, &rings) == TV_FOG_OK);
        } else {
            REQUIRE(set_h3_cells(ref, cells.data(), cells.size()) == TV_FOG_OK);
        }
        tv_fog_sdf_paired_view_t rebuilt{};
        REQUIRE(tv_fog_sdf_build_paired_viewport_r16f(fresh, ref, &vp, &rebuilt) == TV_FOG_SDF_OK);
        REQUIRE(rebuilt.exact_m0.ring_count == pair.exact_m0.ring_count &&
                rebuilt.exact_m0.total_coord_pairs == pair.exact_m0.total_coord_pairs);
        REQUIRE(std::equal(rebuilt.exact_m0.coords_lat_lon, rebuilt.exact_m0.coords_lat_lon + size_t{2} * rebuilt.exact_m0.total_coord_pairs,
                           pair.exact_m0.coords_lat_lon));
        REQUIRE(std::equal(view.r16f_texels, view.r16f_texels + static_cast<size_t>(size) * size, rebuilt.aux_sdf.r16f_texels));
        tv_fog_sdf_session_destroy(fresh);
        tv_fog_union_destroy(ref);
        REQUIRE(revealed(view, p) && in_m0(pair.exact_m0, {p.lat_deg * rad, p.lon_deg * rad}));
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
                exact ? "CSR" : "bucketed", size, background, steps, steps, steps, steps);
    print_times("patch", patch);
    print_times("set", replace);
    print_times("build", build);
    print_times("total", total);
    std::puts("");
    tv_fog_sdf_session_destroy(revision_control);
    tv_fog_sdf_session_destroy(s);
    tv_fog_union_destroy(u);
}

void test_vertex_level_ray() {
    // Keep the synthetic ring and probe bit-exact so the shared vertex lies on the ray on every platform.
    constexpr H3Index cell = 0x8a0db119aa5ffffULL;
    constexpr LatLng outside{0x1.344bbd2e3decep+0, 0x1.921d8dfa44776p+1};
    constexpr double ring[] = {
        0x1.1400d570c4c21p+6, 0x1.67fff2881d52ep+7,
        0x1.14003496dfdd4p+6, 0x1.67ff5ebb5357bp+7,
        0x1.13ff8b766d347p+6, 0x1.67ffd45c95b7ep+7,
        0x1.13ff832eba7a1p+6, 0x1.6800ddc803d3ep+7,
        0x1.140024071ecbcp+6, 0x1.6801719641b08p+7,
        0x1.1400cd28b66ap+6,  0x1.6800fbf79d9a4p+7,
        0x1.1400d570c4c21p+6, 0x1.67fff2881d52ep+7,
    };
    constexpr uint32_t start = 0, count = 7;
    constexpr uint8_t kind = TV_FOG_RING_REVEALED_HOLE;
    tv_fog_union_view_t mask{};
    mask.coords_lat_lon = ring;
    mask.total_coord_pairs = count;
    mask.ring_start_indices = &start;
    mask.ring_point_counts = &count;
    mask.ring_kinds = &kind;
    mask.ring_count = 1;
    mask.resolved_lod = TV_FOG_UNION_LOD_RES10;
    const auto verify = [&](LatLng p, bool expected) {
        H3Index actual{};
        REQUIRE(latLngToCell(&p, 10, &actual) == E_SUCCESS);
        REQUIRE((actual == cell) == expected);
        REQUIRE(in_m0(mask, p) == expected);
    };
    LatLng center{};
    REQUIRE(cellToLatLng(cell, &center) == E_SUCCESS);
    verify(outside, false);
    verify(center, true);
    const LatLng west{ring[2] * rad, ring[3] * rad};
    REQUIRE(west.lat == outside.lat);
    const double delta = .25 / (6371008.8 * std::cos(west.lat));
    for (double lat : {std::nextafter(west.lat, -90. * rad), west.lat, std::nextafter(west.lat, 90. * rad)}) {
        verify({lat, west.lng - delta}, false);
        verify({lat, west.lng + delta}, true);
    }
}
} // namespace

int main() {
    try {
        test_vertex_level_ray();
        test_ground_authority();
        test_h3_edge_oracle();
        test_sampling_footprint();
        test_center_footprints();
        test_clamped_zone_support();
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
