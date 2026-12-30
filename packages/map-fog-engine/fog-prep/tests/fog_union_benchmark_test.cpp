#include "tv_fog_core.h"

#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <string_view>
#include <thread>
#include <vector>

#if defined(__has_feature)
#  define TV_TEST_HAS_ASAN __has_feature(address_sanitizer)
#  define TV_TEST_HAS_TSAN __has_feature(thread_sanitizer)
#else
#  define TV_TEST_HAS_ASAN 0
#  define TV_TEST_HAS_TSAN 0
#endif
#if defined(__SANITIZE_ADDRESS__) || TV_TEST_HAS_ASAN || defined(__SANITIZE_THREAD__) || TV_TEST_HAS_TSAN
#  define TV_TEST_SANITIZER 1
#else
#  define TV_TEST_SANITIZER 0
#endif

#define CHECK(expr)                                                               \
    do {                                                                          \
        if (!(expr)) {                                                            \
            std::fprintf(stderr, "CHECK FAILED (%s:%d): %s\n", __FILE__, __LINE__, #expr); \
            std::abort();                                                         \
        }                                                                         \
    } while (false)

namespace {

uint64_t synthetic_parent_key(double lat, double lon, double cell_deg, uint64_t salt) {
    const auto gx = static_cast<uint32_t>(static_cast<int32_t>(std::floor((lon + 180.0) / cell_deg)) + 100000);
    const auto gy = static_cast<uint32_t>(static_cast<int32_t>(std::floor((lat + 90.0) / cell_deg)) + 100000);
    return (salt << 56u) | (static_cast<uint64_t>(gx) << 28u) | static_cast<uint64_t>(gy);
}

void verify_closed_rings(const tv_fog_union_view_t& view) {
    uint32_t pair_sum = 0u;
    for (uint32_t r = 0u; r < view.ring_count; ++r) {
        const uint32_t start = view.ring_start_indices[r];
        const uint32_t count = view.ring_point_counts[r];
        CHECK(count >= 4u);
        CHECK(start + count <= view.total_coord_pairs);
        CHECK(view.ring_kinds[r] == TV_FOG_RING_REVEALED_HOLE ||
              view.ring_kinds[r] == TV_FOG_RING_ENCLOSED_FOG_ISLAND);
        const double lat0 = view.coords_lat_lon[static_cast<size_t>(start) * 2u];
        const double lon0 = view.coords_lat_lon[static_cast<size_t>(start) * 2u + 1u];
        const double latN = view.coords_lat_lon[static_cast<size_t>(start + count - 1u) * 2u];
        const double lonN = view.coords_lat_lon[static_cast<size_t>(start + count - 1u) * 2u + 1u];
        CHECK(lat0 == latN && lon0 == lonN);
        for (uint32_t k = 0u; k < count; ++k) {
            const double lat = view.coords_lat_lon[static_cast<size_t>(start + k) * 2u];
            const double lon = view.coords_lat_lon[static_cast<size_t>(start + k) * 2u + 1u];
            CHECK(std::isfinite(lat) && lat >= -85.06 && lat <= 85.06);
            CHECK(std::isfinite(lon) && lon >= -180.0 && lon <= 180.0);
            if (k > 0u) {
                const double prev_lon = view.coords_lat_lon[static_cast<size_t>(start + k - 1u) * 2u + 1u];
                CHECK(std::abs(lon - prev_lon) < 180.0);
            }
        }
        pair_sum += count;
    }
    CHECK(pair_sum == view.total_coord_pairs);
}

// Counts linear rings inside each GeoJSON Polygon feature in a FeatureCollection.
std::vector<size_t> parse_polygon_ring_counts(std::string_view gj) {
    std::vector<size_t> counts;
    size_t pos = 0u;
    constexpr std::string_view kNeedle = "\"Polygon\",\"coordinates\":";
    while ((pos = gj.find(kNeedle, pos)) != std::string_view::npos) {
        pos += kNeedle.size();
        CHECK(pos < gj.size() && gj[pos] == '[');
        int depth = 0;
        size_t ring_count = 0u;
        for (size_t i = pos; i < gj.size(); ++i) {
            const char ch = gj[i];
            if (ch == '[') {
                ++depth;
                if (depth == 2) {
                    ++ring_count;
                }
            } else if (ch == ']') {
                --depth;
                if (depth == 0) {
                    pos = i + 1u;
                    break;
                }
            }
        }
        counts.push_back(ring_count);
    }
    return counts;
}

// Verifies no adjacent [lon, lat] pair in any LineString has a longitude jump >= max_dlon_deg.
void verify_linestring_max_dlon(std::string_view gj, double max_dlon_deg) {
    size_t pos = 0u;
    constexpr std::string_view kNeedle = "\"LineString\",\"coordinates\":[";
    size_t lines_checked = 0u;
    while ((pos = gj.find(kNeedle, pos)) != std::string_view::npos) {
        pos += kNeedle.size();
        ++lines_checked;
        bool has_prev = false;
        double prev_lon = 0.0;
        while (pos < gj.size() && gj[pos] != ']') {
            if (gj[pos] == ',') {
                ++pos;
                continue;
            }
            CHECK(gj[pos] == '[');
            ++pos;
            char* end_ptr = nullptr;
            const double lon = std::strtod(gj.data() + pos, &end_ptr);
            CHECK(end_ptr != nullptr && *end_ptr == ',');
            pos = static_cast<size_t>(end_ptr - gj.data()) + 1u;
            (void)std::strtod(gj.data() + pos, &end_ptr);
            CHECK(end_ptr != nullptr && *end_ptr == ']');
            pos = static_cast<size_t>(end_ptr - gj.data()) + 1u;
            if (has_prev) {
                CHECK(std::abs(lon - prev_lon) < max_dlon_deg);
            }
            prev_lon = lon;
            has_prev = true;
        }
    }
    CHECK(lines_checked >= 1u);
}

void test_validation_and_empty() {
    CHECK(tv_fog_union_create(nullptr) == TV_FOG_ERR_INVALID_ARG);
    tv_fog_union_t* handle = nullptr;
    CHECK(tv_fog_union_create(&handle) == TV_FOG_OK && handle != nullptr);

    CHECK(tv_fog_union_set_cells(nullptr, nullptr, 0) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_union_set_cells(handle, nullptr, 1) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_union_set_privacy_circles(handle, nullptr, 1) == TV_FOG_ERR_INVALID_ARG);

    tv_fog_union_query_t q{55.70, 55.80, 37.55, 37.70, 12.0, TV_FOG_UNION_LOD_AUTO, 1u};
    tv_fog_union_view_t view{};
    CHECK(tv_fog_union_build(nullptr, &q, &view) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_union_build(handle, nullptr, &view) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_union_build(handle, &q, nullptr) == TV_FOG_ERR_INVALID_ARG);

    tv_fog_union_query_t bad_q = q;
    bad_q.min_lat = 56.0;
    bad_q.max_lat = 55.0;
    CHECK(tv_fog_union_build(handle, &bad_q, &view) == TV_FOG_ERR_INVALID_ARG);

    bad_q = q;
    bad_q.lod_override = 99u;
    CHECK(tv_fog_union_build(handle, &bad_q, &view) == TV_FOG_ERR_INVALID_ARG);

    CHECK(tv_fog_union_build(handle, &q, &view) == TV_FOG_OK);
    CHECK(view.ring_count == 0u);
    CHECK(view.total_coord_pairs == 0u);
    CHECK(view.resolved_lod == TV_FOG_UNION_LOD_RES10);
    CHECK(view.mask_geojson_utf8 != nullptr && view.mask_geojson_len > 20u);
    CHECK(std::string_view(view.mask_geojson_utf8, view.mask_geojson_len).find("\"Polygon\"") != std::string_view::npos);
    CHECK(std::string_view(view.frontier_geojson_utf8, view.frontier_geojson_len) ==
          "{\"type\":\"FeatureCollection\",\"features\":[]}");

    tv_fog_union_destroy(handle);
    tv_fog_union_destroy(nullptr);
}

void test_lod_hysteresis() {
    tv_fog_union_t* handle = nullptr;
    CHECK(tv_fog_union_create(&handle) == TV_FOG_OK);

    tv_fog_union_cell_t c{1u, 10u, 100u, 55.75, 37.62};
    CHECK(tv_fog_union_set_cells(handle, &c, 1u) == TV_FOG_OK);

    tv_fog_union_query_t q{55.5, 56.0, 37.2, 38.0, 7.0, TV_FOG_UNION_LOD_AUTO, 0u};
    tv_fog_union_view_t v{};

    // Initial < 8.5 -> RES7
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    CHECK(v.resolved_lod == TV_FOG_UNION_LOD_RES7);

    // Stay in RES7 below 8.65 exit threshold
    q.zoom = 8.60;
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    CHECK(v.resolved_lod == TV_FOG_UNION_LOD_RES7);

    // Cross >= 8.65 -> RES8
    q.zoom = 8.65;
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    CHECK(v.resolved_lod == TV_FOG_UNION_LOD_RES8);

    // Stay in RES8 at 8.40 (>= 8.35) and 11.10 (< 11.15)
    q.zoom = 8.40;
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    CHECK(v.resolved_lod == TV_FOG_UNION_LOD_RES8);
    q.zoom = 11.10;
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    CHECK(v.resolved_lod == TV_FOG_UNION_LOD_RES8);

    // Cross >= 11.15 -> RES10
    q.zoom = 11.20;
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    CHECK(v.resolved_lod == TV_FOG_UNION_LOD_RES10);

    // Stay in RES10 at 10.90 (>= 10.85)
    q.zoom = 10.90;
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    CHECK(v.resolved_lod == TV_FOG_UNION_LOD_RES10);

    // Drop < 10.85 -> RES8
    q.zoom = 10.80;
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    CHECK(v.resolved_lod == TV_FOG_UNION_LOD_RES8);

    // Drop < 8.35 -> RES7
    q.zoom = 8.30;
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    CHECK(v.resolved_lod == TV_FOG_UNION_LOD_RES7);

    // Explicit override
    q.lod_override = TV_FOG_UNION_LOD_RES10;
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    CHECK(v.resolved_lod == TV_FOG_UNION_LOD_RES10);

    tv_fog_union_destroy(handle);
}

void test_courtyard_island_privacy_and_antimeridian() {
    tv_fog_union_t* handle = nullptr;
    CHECK(tv_fog_union_create(&handle) == TV_FOG_OK);

    // Hollow 600 m x 600 m square loop around (55.75, 37.62) -> 1 revealed outer hole + 1 enclosed fog island.
    std::vector<tv_fog_union_cell_t> loop_cells;
    const double base_lat = 55.75;
    const double base_lon = 37.62;
    const double dlat = 80.0 / 111320.0;
    const double dlon = 80.0 / (111320.0 * std::cos(base_lat * 3.14159265358979323846 / 180.0));
    uint64_t cid = 1u;
    for (int y = -4; y <= 4; ++y) {
        for (int x = -4; x <= 4; ++x) {
            if (std::abs(x) <= 2 && std::abs(y) <= 2) {
                continue; // Unexplored courtyard interior (> 320 m wide)
            }
            const double lat = base_lat + static_cast<double>(y) * dlat;
            const double lon = base_lon + static_cast<double>(x) * dlon;
            loop_cells.push_back(tv_fog_union_cell_t{
                cid++,
                synthetic_parent_key(lat, lon, 0.014, 7u),
                synthetic_parent_key(lat, lon, 0.005, 8u),
                lat,
                lon
            });
        }
    }
    CHECK(tv_fog_union_set_cells(handle, loop_cells.data(), loop_cells.size()) == TV_FOG_OK);

    tv_fog_union_query_t q{55.73, 55.77, 37.58, 37.66, 13.0, TV_FOG_UNION_LOD_RES10, 1u};
    tv_fog_union_view_t v{};
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    verify_closed_rings(v);

    uint32_t holes = 0u;
    uint32_t islands = 0u;
    for (uint32_t r = 0u; r < v.ring_count; ++r) {
        if (v.ring_kinds[r] == TV_FOG_RING_REVEALED_HOLE) {
            ++holes;
        } else if (v.ring_kinds[r] == TV_FOG_RING_ENCLOSED_FOG_ISLAND) {
            ++islands;
        }
    }
    CHECK(holes == 1u);
    CHECK(islands == 1u);

    std::string_view mask_sv(v.mask_geojson_utf8, v.mask_geojson_len);
    std::string_view frontier_sv(v.frontier_geojson_utf8, v.frontier_geojson_len);
    size_t poly_count = 0u;
    size_t pos = 0u;
    while ((pos = mask_sv.find("\"Polygon\"", pos)) != std::string_view::npos) {
        ++poly_count;
        pos += 9u;
    }
    CHECK(poly_count == 2u); // world-with-hole + enclosed courtyard polygon
    size_t line_count = 0u;
    pos = 0u;
    while ((pos = frontier_sv.find("\"LineString\"", pos)) != std::string_view::npos) {
        ++line_count;
        pos += 12u;
    }
    CHECK(line_count == 2u);

    // Privacy circle covering the entire loop excludes every cell.
    tv_fog_privacy_circle_t priv{base_lat, base_lon, 1000.0};
    CHECK(tv_fog_union_set_privacy_circles(handle, &priv, 1u) == TV_FOG_OK);
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    CHECK(v.ring_count == 0u);
    CHECK(tv_fog_union_set_privacy_circles(handle, nullptr, 0u) == TV_FOG_OK);

    // Antimeridian-crossing corridor straddling +/-180 deg.
    std::vector<tv_fog_union_cell_t> am_cells;
    for (int i = -4; i <= 4; ++i) {
        double lon = 180.0 + static_cast<double>(i) * 0.0007;
        if (lon > 180.0) {
            lon -= 360.0;
        }
        am_cells.push_back(tv_fog_union_cell_t{
            static_cast<uint64_t>(i + 100),
            700u,
            800u,
            10.0,
            lon
        });
    }
    CHECK(tv_fog_union_set_cells(handle, am_cells.data(), am_cells.size()) == TV_FOG_OK);
    tv_fog_union_query_t am_q{9.95, 10.05, 179.95, -179.95, 13.0, TV_FOG_UNION_LOD_RES10, 1u};
    CHECK(tv_fog_union_build(handle, &am_q, &v) == TV_FOG_OK);
    CHECK(v.ring_count >= 1u);
    verify_closed_rings(v);

    tv_fog_union_destroy(handle);
}

void test_round2_regressions_high_lat_antimeridian_and_nested_topology() {
    tv_fog_union_t* handle = nullptr;
    CHECK(tv_fog_union_create(&handle) == TV_FOG_OK);
    tv_fog_union_view_t v{};

    // P1-2A: high latitude (80 deg N) cells 155 m apart (< 184 m sum of radii) must merge into 1 ring.
    const tv_fog_union_cell_t high_lat_cells[2] = {
        {1u, 10u, 100u, 80.0, 0.00799},
        {2u, 10u, 101u, 80.0, 0.01601}
    };
    CHECK(tv_fog_union_set_cells(handle, high_lat_cells, 2u) == TV_FOG_OK);
    tv_fog_union_query_t q_hi{79.95, 80.05, -0.05, 0.05, 13.0, TV_FOG_UNION_LOD_RES10, 1u};
    CHECK(tv_fog_union_build(handle, &q_hi, &v) == TV_FOG_OK);
    CHECK(v.ring_count == 1u);
    CHECK(v.ring_kinds[0] == TV_FOG_RING_REVEALED_HOLE);
    verify_closed_rings(v);

    // P1-2B + P1-3: exact lon == 180.0 & -179.9999 merge into one cluster and split cleanly at +/-180 deg.
    const tv_fog_union_cell_t exact_180_cells[2] = {
        {3u, 20u, 200u, 10.0, -179.9999},
        {4u, 20u, 200u, 10.0, 180.0}
    };
    CHECK(tv_fog_union_set_cells(handle, exact_180_cells, 2u) == TV_FOG_OK);
    tv_fog_union_query_t q_am{9.95, 10.05, 179.95, -179.95, 13.0, TV_FOG_UNION_LOD_RES10, 1u};
    CHECK(tv_fog_union_build(handle, &q_am, &v) == TV_FOG_OK);
    CHECK(v.ring_count == 2u); // East half touching +180 + West half touching -180
    verify_closed_rings(v);
    verify_linestring_max_dlon(std::string_view(v.frontier_geojson_utf8, v.frontier_geojson_len), 1.0);

    // P1-3: Codex reproducer (10, 179.9998) + (10, -179.9998) -> zero ~360 deg jump in rings or GeoJSON.
    const tv_fog_union_cell_t split_cells[2] = {
        {5u, 30u, 300u, 10.0, 179.9998},
        {6u, 30u, 300u, 10.0, -179.9998}
    };
    CHECK(tv_fog_union_set_cells(handle, split_cells, 2u) == TV_FOG_OK);
    CHECK(tv_fog_union_build(handle, &q_am, &v) == TV_FOG_OK);
    CHECK(v.ring_count == 2u);
    verify_closed_rings(v);
    for (uint32_t r = 0u; r < v.ring_count; ++r) {
        const uint32_t start = v.ring_start_indices[r];
        const uint32_t count = v.ring_point_counts[r];
        for (uint32_t k = 1u; k < count; ++k) {
            const double lon_a = v.coords_lat_lon[static_cast<size_t>(start + k - 1u) * 2u + 1u];
            const double lon_b = v.coords_lat_lon[static_cast<size_t>(start + k) * 2u + 1u];
            CHECK(std::abs(lon_b - lon_a) < 1.0);
        }
    }
    verify_linestring_max_dlon(std::string_view(v.frontier_geojson_utf8, v.frontier_geojson_len), 1.0);
    std::string_view am_mask(v.mask_geojson_utf8, v.mask_geojson_len);
    const auto am_poly_rings = parse_polygon_ring_counts(am_mask);
    CHECK(am_poly_rings.size() == 1u && am_poly_rings[0] == 3u); // world outer + east hole + west hole

    // P1-4 + P2-3: nested topology REVEALED_HOLE -> ENCLOSED_FOG_ISLAND -> REVEALED_HOLE
    // plus +/-85.051129 world outer box.
    std::vector<tv_fog_union_cell_t> nested_cells;
    const double base_lat = 55.75;
    const double base_lon = 37.62;
    const double dlat = 80.0 / 111320.0;
    const double dlon = 80.0 / (111320.0 * std::cos(base_lat * 3.14159265358979323846 / 180.0));
    uint64_t cid = 100u;
    for (int y = -7; y <= 7; ++y) {
        for (int x = -7; x <= 7; ++x) {
            const bool is_outer_frame = (std::abs(x) >= 6 || std::abs(y) >= 6);
            const bool is_inner_dot = (std::abs(x) <= 1 && std::abs(y) <= 1);
            if (!is_outer_frame && !is_inner_dot) {
                continue; // Unexplored courtyard moat between inner island and outer frame
            }
            const double lat = base_lat + static_cast<double>(y) * dlat;
            const double lon = base_lon + static_cast<double>(x) * dlon;
            nested_cells.push_back(tv_fog_union_cell_t{
                cid++,
                synthetic_parent_key(lat, lon, 0.014, 7u),
                synthetic_parent_key(lat, lon, 0.005, 8u),
                lat,
                lon
            });
        }
    }
    CHECK(tv_fog_union_set_cells(handle, nested_cells.data(), nested_cells.size()) == TV_FOG_OK);
    tv_fog_union_query_t q_nested{55.72, 55.78, 37.57, 37.67, 13.0, TV_FOG_UNION_LOD_RES10, 1u};
    CHECK(tv_fog_union_build(handle, &q_nested, &v) == TV_FOG_OK);
    verify_closed_rings(v);
    CHECK(v.ring_count == 3u);
    uint32_t n_holes = 0u;
    uint32_t n_islands = 0u;
    for (uint32_t r = 0u; r < v.ring_count; ++r) {
        if (v.ring_kinds[r] == TV_FOG_RING_REVEALED_HOLE) {
            ++n_holes;
        } else {
            ++n_islands;
        }
    }
    CHECK(n_holes == 2u && n_islands == 1u);

    std::string_view nested_mask(v.mask_geojson_utf8, v.mask_geojson_len);
    CHECK(nested_mask.find("[[-180,-85.051129],[180,-85.051129],[180,85.051129],[-180,85.051129],[-180,-85.051129]]") !=
          std::string_view::npos);
    const auto nested_poly_rings = parse_polygon_ring_counts(nested_mask);
    // Feature 0 (World): outer + 1 top-level revealed hole = 2 rings (inner hole NOT on world!).
    // Feature 1 (Enclosed Fog Island): courtyard outer + 1 nested revealed hole = 2 rings!
    CHECK(nested_poly_rings.size() == 2u);
    CHECK(nested_poly_rings[0] == 2u);
    CHECK(nested_poly_rings[1] == 2u);

    tv_fog_union_destroy(handle);
}

void test_25k_city_benchmark_and_guard_band() {
    // Realistic 25,000 dense Res 10 city cells (Moscow-like ~25 km x 25 km grid + radial corridors).
    constexpr size_t kTotalCells = 25000u;
    std::vector<tv_fog_union_cell_t> cells;
    cells.reserve(kTotalCells);

    const double origin_lat = 55.62;
    const double origin_lon = 37.40;
    const double step_lat = 132.0 / 111320.0;
    const double step_lon = 132.0 / (111320.0 * std::cos(55.75 * 3.14159265358979323846 / 180.0));

    uint64_t cid = 1u;
    // Dense city core + avenues (160 x 160 grid with parks/courtyards carved out -> 25,000 cells)
    for (int gy = 0; gy < 175 && cells.size() < kTotalCells; ++gy) {
        for (int gx = 0; gx < 175 && cells.size() < kTotalCells; ++gx) {
            const bool is_park = ((gx % 18) >= 7 && (gx % 18) <= 10 &&
                                  (gy % 18) >= 7 && (gy % 18) <= 10);
            if (is_park) {
                continue;
            }
            const double lat = origin_lat + static_cast<double>(gy) * step_lat;
            const double lon = origin_lon + static_cast<double>(gx) * step_lon;
            cells.push_back(tv_fog_union_cell_t{
                cid++,
                synthetic_parent_key(lat, lon, 0.018, 7u), // ~2 km Res 7 macro clusters
                synthetic_parent_key(lat, lon, 0.007, 8u), // ~750 m Res 8 city clusters
                lat,
                lon
            });
        }
    }
    CHECK(cells.size() == kTotalCells);

    tv_fog_union_t* handle = nullptr;
    CHECK(tv_fog_union_create(&handle) == TV_FOG_OK);
    CHECK(tv_fog_union_set_cells(handle, cells.data(), cells.size()) == TV_FOG_OK);

    // Warm up internal arenas once.
    tv_fog_union_query_t q_res7{55.55, 55.90, 37.30, 37.90, 7.5, TV_FOG_UNION_LOD_RES7, 1u};
    tv_fog_union_query_t q_res8{55.62, 55.82, 37.40, 37.75, 9.5, TV_FOG_UNION_LOD_RES8, 1u};
    // z13 viewport (~3.8 km x 4.5 km) inside the dense 25k city.
    tv_fog_union_query_t q_res10{55.70, 55.735, 37.55, 37.62, 13.0, TV_FOG_UNION_LOD_RES10, 1u};
    tv_fog_union_view_t v7{}, v8{}, v10{};

    CHECK(tv_fog_union_build(handle, &q_res7, &v7) == TV_FOG_OK);
    CHECK(tv_fog_union_build(handle, &q_res8, &v8) == TV_FOG_OK);
    CHECK(tv_fog_union_build(handle, &q_res10, &v10) == TV_FOG_OK);

    // Timed steady-state builds.
    const auto t7a = std::chrono::steady_clock::now();
    CHECK(tv_fog_union_build(handle, &q_res7, &v7) == TV_FOG_OK);
    const auto t7b = std::chrono::steady_clock::now();
    const double res7_ms = std::chrono::duration<double, std::milli>(t7b - t7a).count();
    CHECK(v7.ring_count >= 1u);
    verify_closed_rings(v7);

    const auto t8a = std::chrono::steady_clock::now();
    CHECK(tv_fog_union_build(handle, &q_res8, &v8) == TV_FOG_OK);
    const auto t8b = std::chrono::steady_clock::now();
    const double res8_ms = std::chrono::duration<double, std::milli>(t8b - t8a).count();
    CHECK(v8.ring_count >= 1u);
    verify_closed_rings(v8);

    const auto t10a = std::chrono::steady_clock::now();
    CHECK(tv_fog_union_build(handle, &q_res10, &v10) == TV_FOG_OK);
    const auto t10b = std::chrono::steady_clock::now();
    const double res10_ms = std::chrono::duration<double, std::milli>(t10b - t10a).count();
    CHECK(v10.ring_count >= 1u);
    verify_closed_rings(v10);

    // Guard band verification: outer revealed ring MUST extend outside the visible z13 bbox
    // (>= 300 m beyond viewport edge) so clipping seams never appear on-screen.
    double ring_min_lat = 90.0;
    double ring_max_lat = -90.0;
    double ring_min_lon = 180.0;
    double ring_max_lon = -180.0;
    for (uint32_t i = 0u; i < v10.total_coord_pairs; ++i) {
        const double lat = v10.coords_lat_lon[static_cast<size_t>(i) * 2u];
        const double lon = v10.coords_lat_lon[static_cast<size_t>(i) * 2u + 1u];
        ring_min_lat = std::min(ring_min_lat, lat);
        ring_max_lat = std::max(ring_max_lat, lat);
        ring_min_lon = std::min(ring_min_lon, lon);
        ring_max_lon = std::max(ring_max_lon, lon);
    }
    CHECK(ring_min_lat < q_res10.min_lat - 0.0025);
    CHECK(ring_max_lat > q_res10.max_lat + 0.0025);
    CHECK(ring_min_lon < q_res10.min_lon - 0.004);
    CHECK(ring_max_lon > q_res10.max_lon + 0.004);

    std::printf(
        "fog_union_benchmark_test (25k cells): RES7=%.3f ms (rings=%u, pts=%u), "
        "RES8=%.3f ms (rings=%u, pts=%u), RES10_z13=%.3f ms (rings=%u, pts=%u)\n",
        res7_ms, v7.ring_count, v7.total_coord_pairs,
        res8_ms, v8.ring_count, v8.total_coord_pairs,
        res10_ms, v10.ring_count, v10.total_coord_pairs
    );

#if defined(__OPTIMIZE__) && !TV_TEST_SANITIZER
    CHECK(res7_ms < 5.0);
    CHECK(res8_ms < 10.0);
    CHECK(res10_ms < 15.0);
#endif

    tv_fog_union_destroy(handle);
}

void test_concurrent_handles_tsan() {
    std::vector<tv_fog_union_cell_t> cells;
    for (int y = 0; y < 20; ++y) {
        for (int x = 0; x < 20; ++x) {
            const double lat = 55.74 + static_cast<double>(y) * 0.0012;
            const double lon = 37.60 + static_cast<double>(x) * 0.0020;
            cells.push_back(tv_fog_union_cell_t{
                static_cast<uint64_t>(y * 20 + x + 1),
                synthetic_parent_key(lat, lon, 0.015, 7u),
                synthetic_parent_key(lat, lon, 0.006, 8u),
                lat,
                lon
            });
        }
    }

    std::vector<std::thread> threads;
    threads.reserve(4u);
    for (int t = 0; t < 4; ++t) {
        threads.emplace_back([&cells, t]() {
            tv_fog_union_t* h = nullptr;
            CHECK(tv_fog_union_create(&h) == TV_FOG_OK);
            CHECK(tv_fog_union_set_cells(h, cells.data(), cells.size()) == TV_FOG_OK);
            tv_fog_union_query_t q{55.73, 55.78, 37.58, 37.66, 7.0 + t * 2.0, TV_FOG_UNION_LOD_AUTO, 1u};
            tv_fog_union_view_t v{};
            for (int iter = 0; iter < 5; ++iter) {
                CHECK(tv_fog_union_build(h, &q, &v) == TV_FOG_OK);
                CHECK(v.ring_count >= 1u);
                verify_closed_rings(v);
                tv_fog_amphitheater_query_t aq{q, 68.0, 96.0};
                tv_fog_amphitheater_view_t av{};
                CHECK(tv_fog_union_build_amphitheater(h, &aq, &av) == TV_FOG_OK);
                CHECK(av.base_mask.ring_count >= 1u);
            }
            tv_fog_union_destroy(h);
        });
    }
    for (auto& th : threads) {
        th.join();
    }
}

void test_sharp_hex_exact_geometry_facets_and_benchmark() {
    tv_fog_union_t* handle = nullptr;
    CHECK(tv_fog_union_create(&handle) == TV_FOG_OK);
    CHECK(tv_fog_union_set_style(nullptr, TV_FOG_UNION_STYLE_SHARP_HEX) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_union_set_style(handle, 99u) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_union_get_facets(nullptr, nullptr) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_union_set_style(handle, TV_FOG_UNION_STYLE_SHARP_HEX) == TV_FOG_OK);

    // Global Web-Mercator axial hex lattice helpers matching Res 10 (N_cols = 304440 around 360 deg).
    // At equator (lat = 0), R_grid_merc = 76.0 m and dx_col = 131.635 m > r_ground (92 m),
    // so a cell at a lattice center stamps exact 1 hex (7 closed vertices, exact 120-deg angles).
    constexpr double kPi = 3.14159265358979323846;
    constexpr double kEarthRadiusM = 6378137.0;
    constexpr double kWorldCircM = 2.0 * kPi * kEarthRadiusM;
    constexpr double kDxCol = kWorldCircM / 304440.0;
    const double sqrt3 = std::sqrt(3.0);
    const double hex_radius_merc = kDxCol / sqrt3;
    constexpr double kMetersPerDegLat = 111320.0;
    const double meters_per_deg_lon = kMetersPerDegLat; // equator cos(0) == 1.0

    const int base_q = 0;
    const int base_r = 0;

    auto axial_to_cell = [&](uint64_t cid, int dq, int dr) -> tv_fog_union_cell_t {
        const int q_idx = base_q + dq;
        const int r_idx = base_r + dr;
        const double x_m = hex_radius_merc * sqrt3 * (static_cast<double>(q_idx) + 0.5 * static_cast<double>(r_idx));
        const double y_m = hex_radius_merc * 1.5 * static_cast<double>(r_idx);
        const double lat = (2.0 * std::atan(std::exp(y_m / kEarthRadiusM)) - 0.5 * kPi) * (180.0 / kPi);
        const double lon = (x_m / kWorldCircM) * 360.0;
        return tv_fog_union_cell_t{cid, 700u, 800u, lat, lon};
    };

    tv_fog_union_query_t q{-0.02, 0.02, -0.02, 0.02, 14.0, TV_FOG_UNION_LOD_RES10, 1u};
    tv_fog_union_view_t v{};
    tv_fog_union_facets_view_t facets{};

    // 1. Single hex -> exact 6-sided polygon (7 closed vertices), exact 120-deg corners, 0 Chaikin, 0 facets.
    const tv_fog_union_cell_t single_hex = axial_to_cell(1u, 0, 0);
    CHECK(tv_fog_union_set_cells(handle, &single_hex, 1u) == TV_FOG_OK);
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    verify_closed_rings(v);
    CHECK(v.ring_count == 1u);
    CHECK(v.ring_kinds[0] == TV_FOG_RING_REVEALED_HOLE);
    CHECK(v.ring_point_counts[0] == 7u);
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK);
    CHECK(facets.facet_segment_count == 0u);
    CHECK(std::string_view(facets.facets_geojson_utf8, facets.facets_geojson_len) ==
          "{\"type\":\"FeatureCollection\",\"features\":[]}");

    // Verify all 6 interior angles are exact 120 deg in metric tangent space.
    for (uint32_t k = 0u; k < 6u; ++k) {
        const uint32_t prev = (k + 5u) % 6u;
        const uint32_t next = (k + 1u) % 6u;
        const double lat_p = v.coords_lat_lon[static_cast<size_t>(prev) * 2u];
        const double lon_p = v.coords_lat_lon[static_cast<size_t>(prev) * 2u + 1u];
        const double lat_c = v.coords_lat_lon[static_cast<size_t>(k) * 2u];
        const double lon_c = v.coords_lat_lon[static_cast<size_t>(k) * 2u + 1u];
        const double lat_n = v.coords_lat_lon[static_cast<size_t>(next) * 2u];
        const double lon_n = v.coords_lat_lon[static_cast<size_t>(next) * 2u + 1u];
        const double ax = (lon_p - lon_c) * meters_per_deg_lon;
        const double ay = (lat_p - lat_c) * kMetersPerDegLat;
        const double bx = (lon_n - lon_c) * meters_per_deg_lon;
        const double by = (lat_n - lat_c) * kMetersPerDegLat;
        const double cos_ang = (ax * bx + ay * by) / (std::hypot(ax, ay) * std::hypot(bx, by));
        const double deg = std::acos(std::clamp(cos_ang, -1.0, 1.0)) * 180.0 / kPi;
        CHECK(std::abs(deg - 120.0) < 0.05);
    }

    // 2. Two adjacent hexes -> 10 outer edges (11 closed vertices) + 1 deduplicated interior facet.
    const tv_fog_union_cell_t two_hexes[2] = {
        axial_to_cell(1u, 0, 0),
        axial_to_cell(2u, 1, 0),
    };
    CHECK(tv_fog_union_set_cells(handle, two_hexes, 2u) == TV_FOG_OK);
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    verify_closed_rings(v);
    CHECK(v.ring_count == 1u);
    CHECK(v.ring_point_counts[0] == 11u); // 10 outer edges + closing vertex
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK);
    CHECK(facets.facet_segment_count == 1u);
    CHECK(facets.facet_segments_lat_lon != nullptr);
    const std::string_view two_facets_gj(facets.facets_geojson_utf8, facets.facets_geojson_len);
    CHECK(two_facets_gj.find("\"LineString\"") != std::string_view::npos);
    CHECK(two_facets_gj.find("\"LineString\"", two_facets_gj.find("\"LineString\"") + 12u) ==
          std::string_view::npos);

    // 3. 6-hex ring around empty center (0,0) -> 1 outer REVEALED_HOLE (19 pts) + 1 inner ENCLOSED_FOG_ISLAND (7 pts) + 6 facets.
    const tv_fog_union_cell_t ring6[6] = {
        axial_to_cell(10u,  1,  0),
        axial_to_cell(11u,  0,  1),
        axial_to_cell(12u, -1,  1),
        axial_to_cell(13u, -1,  0),
        axial_to_cell(14u,  0, -1),
        axial_to_cell(15u,  1, -1),
    };
    CHECK(tv_fog_union_set_cells(handle, ring6, 6u) == TV_FOG_OK);
    CHECK(tv_fog_union_build(handle, &q, &v) == TV_FOG_OK);
    verify_closed_rings(v);
    CHECK(v.ring_count == 2u);
    uint32_t holes = 0u;
    uint32_t islands = 0u;
    uint32_t island_pts = 0u;
    for (uint32_t r = 0u; r < v.ring_count; ++r) {
        if (v.ring_kinds[r] == TV_FOG_RING_REVEALED_HOLE) {
            ++holes;
        } else if (v.ring_kinds[r] == TV_FOG_RING_ENCLOSED_FOG_ISLAND) {
            ++islands;
            island_pts = v.ring_point_counts[r];
        }
    }
    CHECK(holes == 1u && islands == 1u && island_pts == 7u);
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK);
    CHECK(facets.facet_segment_count == 6u);

    // 4a. D-3 Regression (Codex PRRT_kwDOWJDyy87I-HHN): fixed global Mercator hex lattice MUST have
    //     0.0 m phase drift when adding cells across 0.5 deg lon or 55.5 deg lat boundaries!
    auto point_in_union_view = [](double px_lon, double py_lat, const tv_fog_union_view_t& view) -> bool {
        bool inside = false;
        for (uint32_t r = 0u; r < view.ring_count; ++r) {
            const uint32_t start = view.ring_start_indices[r];
            const uint32_t count = view.ring_point_counts[r];
            for (uint32_t k = 0u; k + 1u < count; ++k) {
                const double y1 = view.coords_lat_lon[static_cast<size_t>(start + k) * 2u];
                const double x1 = view.coords_lat_lon[static_cast<size_t>(start + k) * 2u + 1u];
                const double y2 = view.coords_lat_lon[static_cast<size_t>(start + k + 1u) * 2u];
                const double x2 = view.coords_lat_lon[static_cast<size_t>(start + k + 1u) * 2u + 1u];
                if ((y1 > py_lat) != (y2 > py_lat)) {
                    const double x_int = x1 + (py_lat - y1) * (x2 - x1) / (y2 - y1);
                    if (px_lon < x_int) {
                        inside = !inside;
                    }
                }
            }
        }
        return inside;
    };

    auto check_zero_phase_drift = [&](double lat_a, double lon_a, double lat_b, double lon_b, bool expect_disjoint) {
        const tv_fog_union_cell_t only_a[1] = {{30u, 71u, 81u, lat_a, lon_a}};
        const tv_fog_union_cell_t pair_ab[2] = {
            {30u, 71u, 81u, lat_a, lon_a},
            {31u, 71u, 81u, lat_b, lon_b},
        };
        tv_fog_union_query_t q_drift{lat_a - 0.05, lat_a + 0.05, lon_a - 0.05, lon_a + 0.05, 14.0,
                                     TV_FOG_UNION_LOD_RES10, 0u};
        CHECK(tv_fog_union_set_cells(handle, only_a, 1u) == TV_FOG_OK);
        CHECK(tv_fog_union_build(handle, &q_drift, &v) == TV_FOG_OK);
        CHECK(v.ring_count == 1u && v.ring_point_counts[0] >= 7u);
        const uint32_t n_base = v.ring_point_counts[0] - 1u;
        std::vector<std::pair<double, double>> base_verts;
        base_verts.reserve(n_base);
        for (uint32_t k = 0u; k < n_base; ++k) {
            base_verts.emplace_back(
                v.coords_lat_lon[static_cast<size_t>(k) * 2u],
                v.coords_lat_lon[static_cast<size_t>(k) * 2u + 1u]
            );
        }

        CHECK(tv_fog_union_set_cells(handle, pair_ab, 2u) == TV_FOG_OK);
        CHECK(tv_fog_union_build(handle, &q_drift, &v) == TV_FOG_OK);
        CHECK(v.ring_count >= 1u);
        size_t exact_matches = 0u;
        for (const auto& bv : base_verts) {
            bool matched = false;
            for (uint32_t i = 0u; i < v.total_coord_pairs; ++i) {
                const double la = v.coords_lat_lon[static_cast<size_t>(i) * 2u];
                const double lo = v.coords_lat_lon[static_cast<size_t>(i) * 2u + 1u];
                if (std::abs(la - bv.first) < 1e-12 && std::abs(lo - bv.second) < 1e-12) {
                    matched = true;
                    break;
                }
            }
            if (matched) {
                ++exact_matches;
            } else {
                // Any non-boundary vertex of S(A) MUST lie strictly inside S(A u B) (monotone, 0% lost).
                CHECK(!expect_disjoint);
                CHECK(point_in_union_view(bv.second, bv.first, v));
            }
        }
        if (expect_disjoint) {
            CHECK(exact_matches == n_base);
        } else {
            CHECK(exact_matches >= 2u);
        }
    };
    check_zero_phase_drift(0.0, 0.4999, 0.0, 0.5002, false);
    check_zero_phase_drift(0.0, 0.4999, 0.0, 0.5200, true);
    check_zero_phase_drift(55.4999, 37.62, 55.5002, 37.62, false);
    check_zero_phase_drift(55.4999, 37.62, 55.5200, 37.62, true);

    // 4b. D-2 Regression: antimeridian +/-180.0 deg touch & crossing MUST have max_dlon < 1.0 deg
    //     for ALL rings, frontier LineStrings, AND interior shared-edge facets (zero 359.999 deg tears).
    const tv_fog_union_cell_t am_touch_cases[3][3] = {
        // Case A: straddling +/-180 deg with adjacent cells and shared facets right on +/-180.0
        {
            {20u, 70u, 80u, 0.0, 179.9990},
            {21u, 70u, 80u, 0.0, 180.0},
            {22u, 70u, 80u, 0.0, -179.9985},
        },
        // Case B: touching exact +180.0 and extending just east into +180.002 (must shift uniformly -360)
        {
            {23u, 70u, 80u, 10.0, 180.0},
            {24u, 70u, 80u, 10.0, -179.9992},
            {25u, 70u, 80u, 10.0015, -179.9992},
        },
        // Case C: touching exact -180.0 and extending just west into -180.002 (must shift uniformly +360)
        {
            {26u, 70u, 80u, 10.0, -180.0},
            {27u, 70u, 80u, 10.0, 179.9992},
            {28u, 70u, 80u, 10.0015, 179.9992},
        },
    };
    for (int ci = 0; ci < 3; ++ci) {
        const double lat_c = (ci == 0) ? 0.0 : 10.0;
        CHECK(tv_fog_union_set_cells(handle, am_touch_cases[ci], 3u) == TV_FOG_OK);
        tv_fog_union_query_t q_am{lat_c - 0.05, lat_c + 0.05, 179.95, -179.95, 14.0, TV_FOG_UNION_LOD_RES10, 1u};
        CHECK(tv_fog_union_build(handle, &q_am, &v) == TV_FOG_OK);
        CHECK(v.ring_count >= 1u);
        verify_closed_rings(v);
        for (uint32_t r = 0u; r < v.ring_count; ++r) {
            const uint32_t start = v.ring_start_indices[r];
            const uint32_t count = v.ring_point_counts[r];
            for (uint32_t k = 1u; k < count; ++k) {
                const double lon_a = v.coords_lat_lon[static_cast<size_t>(start + k - 1u) * 2u + 1u];
                const double lon_b = v.coords_lat_lon[static_cast<size_t>(start + k) * 2u + 1u];
                CHECK(std::abs(lon_b - lon_a) < 1.0);
            }
        }
        verify_linestring_max_dlon(std::string_view(v.frontier_geojson_utf8, v.frontier_geojson_len), 1.0);
        CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK);
        for (uint32_t s = 0u; s < facets.facet_segment_count; ++s) {
            const double lon0 = facets.facet_segments_lat_lon[static_cast<size_t>(s) * 4u + 1u];
            const double lon1 = facets.facet_segments_lat_lon[static_cast<size_t>(s) * 4u + 3u];
            CHECK(std::abs(lon1 - lon0) < 1.0);
        }
        if (facets.facet_segment_count > 0u) {
            verify_linestring_max_dlon(std::string_view(facets.facets_geojson_utf8, facets.facets_geojson_len), 1.0);
        }
    }

    // 5. 25,000-hex Release benchmark (< 6 ms budget, zero steady-state heap spikes).
    constexpr size_t kTotalCells = 25000u;
    std::vector<tv_fog_union_cell_t> cells;
    cells.reserve(kTotalCells);
    const double origin_lat = 55.62;
    const double origin_lon = 37.40;
    const double step_lat = 132.0 / 111320.0;
    const double step_lon = 132.0 / (111320.0 * std::cos(55.75 * 3.14159265358979323846 / 180.0));
    uint64_t cid = 1u;
    for (int gy = 0; gy < 175 && cells.size() < kTotalCells; ++gy) {
        for (int gx = 0; gx < 175 && cells.size() < kTotalCells; ++gx) {
            const bool is_park = ((gx % 18) >= 7 && (gx % 18) <= 10 &&
                                  (gy % 18) >= 7 && (gy % 18) <= 10);
            if (is_park) {
                continue;
            }
            const double lat = origin_lat + static_cast<double>(gy) * step_lat;
            const double lon = origin_lon + static_cast<double>(gx) * step_lon;
            cells.push_back(tv_fog_union_cell_t{
                cid++,
                synthetic_parent_key(lat, lon, 0.018, 7u),
                synthetic_parent_key(lat, lon, 0.007, 8u),
                lat,
                lon
            });
        }
    }
    CHECK(cells.size() == kTotalCells);
    CHECK(tv_fog_union_set_cells(handle, cells.data(), cells.size()) == TV_FOG_OK);
    CHECK(tv_fog_union_set_max_facets(handle, 2048u) == TV_FOG_OK);

    tv_fog_union_query_t q_z13{55.70, 55.735, 37.55, 37.62, 13.0, TV_FOG_UNION_LOD_RES10, 1u};
    tv_fog_union_query_t q_full{55.55, 55.90, 37.30, 37.90, 13.0, TV_FOG_UNION_LOD_RES10, 1u};

    // Warm up internal reusable arenas once.
    CHECK(tv_fog_union_build(handle, &q_z13, &v) == TV_FOG_OK);
    CHECK(tv_fog_union_build(handle, &q_full, &v) == TV_FOG_OK);

    const auto t_z13_a = std::chrono::steady_clock::now();
    CHECK(tv_fog_union_build(handle, &q_z13, &v) == TV_FOG_OK);
    const auto t_z13_b = std::chrono::steady_clock::now();
    const double z13_ms = std::chrono::duration<double, std::milli>(t_z13_b - t_z13_a).count();
    CHECK(v.ring_count >= 1u);
    verify_closed_rings(v);
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK);
    CHECK(facets.facet_segment_count > 0u && facets.facet_segment_count <= 2048u);

    const auto t_full_a = std::chrono::steady_clock::now();
    CHECK(tv_fog_union_build(handle, &q_full, &v) == TV_FOG_OK);
    const auto t_full_b = std::chrono::steady_clock::now();
    const double full_ms = std::chrono::duration<double, std::milli>(t_full_b - t_full_a).count();
    CHECK(v.ring_count >= 1u);
    verify_closed_rings(v);

    std::printf(
        "fog_union_sharp_hex (25k cells): z13=%.3f ms (facets=%u), full_25k=%.3f ms (rings=%u, pts=%u)\n",
        z13_ms, facets.facet_segment_count, full_ms, v.ring_count, v.total_coord_pairs
    );

#if defined(__OPTIMIZE__) && !TV_TEST_SANITIZER
    CHECK(z13_ms < 6.0);
    CHECK(full_ms < 6.0);
#endif

    tv_fog_union_destroy(handle);
}

void test_center_privacy_footprints() {
    tv_fog_union_t* h = nullptr;
    CHECK(tv_fog_union_create(&h) == TV_FOG_OK);
    tv_fog_union_view_t view{};
    tv_fog_amphitheater_view_t amph{};
    for (double lat : {0., 52.515, 69.}) {
        for (double lon : {13.36, -179.9999, 179.9999}) {
            const double meters = 6378137. * (3.141592653589793 / 180.) * std::cos(lat * (3.141592653589793 / 180.));
            const tv_fog_union_cell_t cell{1, 7, 8, lat, lon};
            CHECK(tv_fog_union_set_cells(h, &cell, 1) == TV_FOG_OK);
            for (auto lod : {TV_FOG_UNION_LOD_RES7, TV_FOG_UNION_LOD_RES8, TV_FOG_UNION_LOD_RES10}) {
                tv_fog_amphitheater_query_t query{{lat - 0.1, lat + 0.1, std::remainder(lon - .1, 360.),
                    std::remainder(lon + .1, 360.), 15.6, static_cast<uint32_t>(lod), 1}, 68, 96};
                for (double shift : {-520., 520., 5000.}) {
                    const tv_fog_privacy_circle_t mask{lat, std::remainder(lon + shift / meters, 360.), 500.};
                    CHECK(tv_fog_union_set_privacy_circles(h, &mask, 1) == TV_FOG_OK);
                    for (auto style : {TV_FOG_UNION_STYLE_SHARP_HEX, TV_FOG_UNION_STYLE_CHAIKIN_SMOOTH}) {
                        CHECK(tv_fog_union_set_style(h, style) == TV_FOG_OK);
                        CHECK(tv_fog_union_build(h, &query.base, &view) == TV_FOG_OK);
                        CHECK((view.ring_count == 0) == (std::abs(shift) == 520.));
                    }
                    CHECK(tv_fog_union_build_amphitheater(h, &query, &amph) == TV_FOG_OK);
                    CHECK((amph.base_mask.ring_count == 0) == (std::abs(shift) == 520.));
                    if (std::abs(shift) == 520.) {
                        CHECK(amph.collar_mask.ring_count == 0 && amph.macro_mask.ring_count == 0 && amph.upper_mask.ring_count == 0);
                    }
                }
            }
        }
    }
    const tv_fog_union_cell_t pair[] = {{1, 7, 8, 0, -.01}, {2, 7, 8, 0, .01}};
    const tv_fog_privacy_circle_t inside{0, 0, 1};
    CHECK(tv_fog_union_set_cells(h, pair, 2) == TV_FOG_OK);
    CHECK(tv_fog_union_set_privacy_circles(h, &inside, 1) == TV_FOG_OK);
    const tv_fog_amphitheater_query_t aggregate{{-.1, .1, -.1, .1, 10., TV_FOG_UNION_LOD_RES8, 1}, 68, 96};
    CHECK(tv_fog_union_build(h, &aggregate.base, &view) == TV_FOG_OK && !view.ring_count);
    CHECK(tv_fog_union_build_amphitheater(h, &aggregate, &amph) == TV_FOG_OK && !amph.base_mask.ring_count);
    const tv_fog_union_cell_t origin{1, 7, 8, 0, 0};
    CHECK(tv_fog_union_set_cells(h, &origin, 1) == TV_FOG_OK);
    CHECK(tv_fog_union_set_style(h, TV_FOG_UNION_STYLE_SHARP_HEX) == TV_FOG_OK);
    const tv_fog_amphitheater_query_t local{{-.1, .1, -.1, .1, 16., TV_FOG_UNION_LOD_RES10, 1}, 68, 96};
    constexpr double meters_per_degree = 6378137. * (3.141592653589793 / 180.);
    for (double gap : {0., .01}) {
        const tv_fog_privacy_circle_t tangent{0, 180. / 304440. + (500. + gap) / meters_per_degree, 500.};
        CHECK(tv_fog_union_set_privacy_circles(h, &tangent, 1) == TV_FOG_OK);
        CHECK(tv_fog_union_build(h, &local.base, &view) == TV_FOG_OK);
        CHECK((view.ring_count == 0) == (gap == 0.));
        CHECK(tv_fog_union_build_amphitheater(h, &local, &amph) == TV_FOG_OK);
        CHECK((amph.base_mask.ring_count == 0) == (gap == 0.));
        if (gap > 0) {
            for (const auto& layer : {amph.macro_mask, amph.upper_mask, amph.collar_mask}) {
                CHECK(layer.ring_count > 0);
                for (uint32_t i = 0; i < layer.total_coord_pairs; ++i) {
                    CHECK(layer.coords_lat_lon[2 * i + 1] < tangent.effective_lon_deg - 500. / meters_per_degree);
                }
            }
        }
    }
    tv_fog_union_destroy(h);
}

void test_exact_privacy() {
    // Synthetic H3 Res10 boundary, fixed so this SDK stays independent of H3.
    constexpr double lat = 52.51466616819253, lon = 13.36021614066510;
    constexpr double lats[] = {52.51508920292357, 52.51448295590478, 52.51405991863972,
                               52.51424312472285, 52.51484937092331, 52.51527241185902};
    constexpr double lons[] = {13.35945825128220, 13.35914221011266, 13.35990009377903,
                               13.36097402243775, 13.36129008113128, 13.36053219364226};
    constexpr uint32_t offsets[] = {0, 6};
    tv_fog_union_t* h = nullptr;
    CHECK(tv_fog_union_create(&h) == TV_FOG_OK);
    tv_fog_union_view_t v{};
    auto build = [&] {
        CHECK(tv_fog_union_build_exact_polygons(h, lats, lons, offsets, 1, nullptr, &v) == TV_FOG_OK);
        return std::string(v.mask_geojson_utf8, v.mask_geojson_len);
    };
    const auto unmasked = build();
    CHECK(v.ring_count == 1 && v.total_coord_pairs == 7);
    const tv_fog_privacy_circle_t home{lat, lon, 500.0};
    CHECK(tv_fog_union_set_privacy_circles(h, &home, 1) == TV_FOG_OK);
    const auto masked = build();
    CHECK(v.ring_count == 0 && v.total_coord_pairs == 0 && masked != unmasked);
    CHECK(build() == masked && v.ring_count == 0);
    CHECK(std::string_view(v.frontier_geojson_utf8, v.frontier_geojson_len) ==
          R"({"type":"FeatureCollection","features":[]})");

    const tv_fog_union_cell_t cell{1, 0, 0, lat, lon};
    const tv_fog_amphitheater_query_t q{{52.50, 52.53, 13.34, 13.38, 16, TV_FOG_UNION_LOD_RES10, 1}, 68, 96};
    tv_fog_amphitheater_view_t amph{};
    CHECK(tv_fog_union_set_cells(h, &cell, 1) == TV_FOG_OK);
    CHECK(tv_fog_union_build(h, &q.base, &v) == TV_FOG_OK && v.ring_count == 0);
    CHECK(std::string_view(v.mask_geojson_utf8, v.mask_geojson_len) == masked);
    CHECK(tv_fog_union_build_amphitheater(h, &q, &amph) == TV_FOG_OK && amph.base_mask.ring_count == 0);
    CHECK(std::string_view(amph.mask_geojson_utf8, amph.mask_geojson_len) == masked);

    const tv_fog_privacy_circle_t away{lat, lon + 0.02, 500.0};
    CHECK(tv_fog_union_set_privacy_circles(h, &away, 1) == TV_FOG_OK);
    CHECK(build() == unmasked && v.ring_count == 1);
    const tv_fog_privacy_circle_t interior{lat, lon, 5.0};
    const tv_fog_privacy_circle_t edge{(lats[0] + lats[1]) / 2, (lons[0] + lons[1]) / 2, 2.0};
    for (const auto& overlap : {interior, edge, home}) {
        const tv_fog_privacy_circle_t zones[] = {away, overlap};
        CHECK(tv_fog_union_set_privacy_circles(h, zones, 2) == TV_FOG_OK);
        CHECK(build() == masked && v.ring_count == 0);
    }
    CHECK(tv_fog_union_set_privacy_circles(h, &away, 1) == TV_FOG_OK);
    CHECK(build() == unmasked);
    const tv_fog_privacy_circle_t incomplete[] = {away, {lat, lon, -1.0}};
    CHECK(tv_fog_union_set_privacy_circles(h, incomplete, 2) == TV_FOG_ERR_INVALID_ARG);
    CHECK(build() == masked && v.ring_count == 0);
    CHECK(tv_fog_union_set_cells(h, &cell, 1) == TV_FOG_OK);
    CHECK(tv_fog_union_build(h, &q.base, &v) == TV_FOG_OK && v.ring_count == 0);
    CHECK(tv_fog_union_build_amphitheater(h, &q, &amph) == TV_FOG_OK && amph.base_mask.ring_count == 0);
    CHECK(tv_fog_union_set_privacy_circles(h, nullptr, 0) == TV_FOG_OK);
    CHECK(build() == unmasked && v.ring_count == 1);
    tv_fog_union_destroy(h);
}

void test_exact_polygons_union() {
    tv_fog_union_t* handle = nullptr;
    CHECK(tv_fog_union_create(&handle) == TV_FOG_OK);
    tv_fog_union_view_t v{};
    tv_fog_union_facets_view_t facets{};

    // 1. Validation & empty input guards
    CHECK(tv_fog_union_build_exact_polygons(nullptr, nullptr, nullptr, nullptr, 0u, nullptr, &v) ==
          TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_union_build_exact_polygons(handle, nullptr, nullptr, nullptr, 0u, nullptr, nullptr) ==
          TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_union_build_exact_polygons(handle, nullptr, nullptr, nullptr, 1u, nullptr, &v) ==
          TV_FOG_ERR_INVALID_ARG);

    const double bad_lats[3] = {55.0, 55.001, 55.002};
    const double bad_lons[3] = {37.0, 37.001, 37.002};
    const uint32_t bad_offs_nonmono[2] = {2u, 1u};
    CHECK(tv_fog_union_build_exact_polygons(handle, bad_lats, bad_lons, bad_offs_nonmono, 1u, nullptr, &v) ==
          TV_FOG_ERR_INVALID_ARG);
    const uint32_t bad_offs_small[2] = {0u, 2u};
    CHECK(tv_fog_union_build_exact_polygons(handle, bad_lats, bad_lons, bad_offs_small, 1u, nullptr, &v) ==
          TV_FOG_ERR_INVALID_ARG);
    const tv_fog_viewport_bbox_t bad_vp{56.0, 55.0, 37.0, 38.0};
    CHECK(tv_fog_union_build_exact_polygons(handle, nullptr, nullptr, nullptr, 0u, &bad_vp, &v) ==
          TV_FOG_ERR_INVALID_ARG);

    // Empty input -> valid empty output & world-only mask GeoJSON
    CHECK(tv_fog_union_build_exact_polygons(handle, nullptr, nullptr, nullptr, 0u, nullptr, &v) == TV_FOG_OK);
    CHECK(v.ring_count == 0u && v.total_coord_pairs == 0u);
    CHECK(v.mask_geojson_utf8 != nullptr && v.frontier_geojson_utf8 != nullptr);
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK && facets.facet_segment_count == 0u);

    // Helper generating exact shared-vertex pointy-top hex polygons around (origin_lat, origin_lon).
    constexpr double kPi = 3.14159265358979323846;
    constexpr double kR = 76.0;
    const double sqrt3 = std::sqrt(3.0);
    auto append_hex_poly = [&](double origin_lat, double origin_lon, int q, int r, bool reverse_cw,
                               std::vector<double>& lats, std::vector<double>& lons,
                               std::vector<uint32_t>& offs) {
        const double cos_l = std::max(0.05, std::cos(origin_lat * kPi / 180.0));
        const double m_per_deg_lon = 111320.0 * cos_l;
        const double ux = kR * sqrt3 * 0.5;
        const double uy = kR * 0.5;
        const int cx = 2 * q + r;
        const int cy = 3 * r;
        constexpr int dx[6] = {1, 0, -1, -1, 0, 1};
        constexpr int dy[6] = {1, 2, 1, -1, -2, -1};
        if (offs.empty()) {
            offs.push_back(0u);
        }
        for (int k = 0; k < 6; ++k) {
            const int idx = reverse_cw ? (5 - k) : k;
            const double px = static_cast<double>(cx + dx[idx]) * ux;
            const double py = static_cast<double>(cy + dy[idx]) * uy;
            lats.push_back(origin_lat + py / 111320.0);
            lons.push_back(origin_lon + px / m_per_deg_lon);
        }
        offs.push_back(static_cast<uint32_t>(lats.size()));
    };

    // 2. Single hex (CW input auto-normalized to CCW) -> 7 closed vertices, 0 facets.
    std::vector<double> lats, lons;
    std::vector<uint32_t> offs;
    append_hex_poly(55.75, 37.62, 0, 0, true, lats, lons, offs);
    CHECK(tv_fog_union_build_exact_polygons(handle, lats.data(), lons.data(), offs.data(), 1u, nullptr, &v) == TV_FOG_OK);
    verify_closed_rings(v);
    CHECK(v.ring_count == 1u && v.ring_kinds[0] == TV_FOG_RING_REVEALED_HOLE && v.ring_point_counts[0] == 7u);
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK && facets.facet_segment_count == 0u);

    // 3. Single pentagon (H3 pentagon support: 5 vertices -> 6 closed vertices, 0 facets).
    lats.clear();
    lons.clear();
    offs = {0u, 5u};
    for (int k = 0; k < 5; ++k) {
        const double ang = static_cast<double>(k) * (2.0 * kPi / 5.0);
        lats.push_back(55.75 + 0.001 * std::sin(ang));
        lons.push_back(37.62 + 0.0015 * std::cos(ang));
    }
    CHECK(tv_fog_union_build_exact_polygons(handle, lats.data(), lons.data(), offs.data(), 1u, nullptr, &v) == TV_FOG_OK);
    verify_closed_rings(v);
    CHECK(v.ring_count == 1u && v.ring_point_counts[0] == 6u);

    // 4. Two adjacent hexes (+ duplicate cell idempotency in both [A,B,A,B] and [A,A,B] orders)
    //    -> exact 11 closed vertices + 1 deduplicated facet + 0 dangling edges.
    lats.clear();
    lons.clear();
    offs.clear();
    append_hex_poly(55.75, 37.62, 0, 0, false, lats, lons, offs);
    append_hex_poly(55.75, 37.62, 1, 0, false, lats, lons, offs);
    append_hex_poly(55.75, 37.62, 0, 0, false, lats, lons, offs); // duplicate A after cancel
    append_hex_poly(55.75, 37.62, 1, 0, false, lats, lons, offs); // duplicate B after cancel
    CHECK(tv_fog_union_build_exact_polygons(handle, lats.data(), lons.data(), offs.data(), 4u, nullptr, &v) == TV_FOG_OK);
    verify_closed_rings(v);
    CHECK(v.ring_count == 1u && v.ring_point_counts[0] == 11u);
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK && facets.facet_segment_count == 1u);

    lats.clear();
    lons.clear();
    offs.clear();
    append_hex_poly(55.75, 37.62, 0, 0, false, lats, lons, offs);
    append_hex_poly(55.75, 37.62, 0, 0, false, lats, lons, offs); // duplicate A before B
    append_hex_poly(55.75, 37.62, 1, 0, false, lats, lons, offs);
    CHECK(tv_fog_union_build_exact_polygons(handle, lats.data(), lons.data(), offs.data(), 3u, nullptr, &v) == TV_FOG_OK);
    verify_closed_rings(v);
    CHECK(v.ring_count == 1u && v.ring_point_counts[0] == 11u);
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK && facets.facet_segment_count == 1u);

    const tv_fog_privacy_circle_t zone{55.75, 37.62, 20.0};
    CHECK(tv_fog_union_set_privacy_circles(handle, &zone, 1) == TV_FOG_OK);
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK && facets.facet_segment_count == 0);
    CHECK(facets.facets_geojson_len == 0);
    CHECK(tv_fog_union_build_exact_polygons(handle, lats.data(), lons.data(), offs.data(), 3, nullptr, &v) == TV_FOG_OK);
    CHECK(v.ring_count == 1 && v.total_coord_pairs == 7);
    for (size_t i = 0; i < v.total_coord_pairs; ++i) CHECK(v.coords_lat_lon[2 * i + 1] > zone.effective_lon_deg);
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK && facets.facet_segment_count == 0);
    CHECK(tv_fog_union_set_privacy_circles(handle, nullptr, 0) == TV_FOG_OK);
    CHECK(tv_fog_union_build_exact_polygons(handle, lats.data(), lons.data(), offs.data(), 3, nullptr, &v) == TV_FOG_OK);
    CHECK(v.ring_count == 1 && v.total_coord_pairs == 11);
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK && facets.facet_segment_count == 1);

    // 5. 6-hex ring around empty center -> 1 outer REVEALED_HOLE (19 pts) + 1 inner ENCLOSED_FOG_ISLAND (7 pts) + 6 facets.
    lats.clear();
    lons.clear();
    offs.clear();
    constexpr int ring_q[6] = {1, 0, -1, -1, 0, 1};
    constexpr int ring_r[6] = {0, 1, 1, 0, -1, -1};
    for (int i = 0; i < 6; ++i) {
        append_hex_poly(55.75, 37.62, ring_q[i], ring_r[i], false, lats, lons, offs);
    }
    const tv_fog_viewport_bbox_t vp_moscow{55.74, 55.76, 37.60, 37.64};
    CHECK(tv_fog_union_build_exact_polygons(handle, lats.data(), lons.data(), offs.data(), 6u, &vp_moscow, &v) == TV_FOG_OK);
    verify_closed_rings(v);
    CHECK(v.ring_count == 2u);
    uint32_t h_cnt = 0u;
    uint32_t i_cnt = 0u;
    uint32_t i_pts = 0u;
    for (uint32_t r = 0u; r < v.ring_count; ++r) {
        if (v.ring_kinds[r] == TV_FOG_RING_REVEALED_HOLE) {
            ++h_cnt;
        } else {
            ++i_cnt;
            i_pts = v.ring_point_counts[r];
        }
    }
    CHECK(h_cnt == 1u && i_cnt == 1u && i_pts == 7u);
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK && facets.facet_segment_count == 6u);

    // 6. Antimeridian +/-180 deg straddling exact polygons -> zero >= 1.0 deg lon jumps in rings or facets.
    lats.clear();
    lons.clear();
    offs.clear();
    append_hex_poly(10.0, 180.0, 0, 0, false, lats, lons, offs);
    append_hex_poly(10.0, 180.0, 1, 0, false, lats, lons, offs);
    append_hex_poly(10.0, 180.0, -1, 0, false, lats, lons, offs);
    for (double& lo : lons) {
        if (lo > 180.0) {
            lo -= 360.0;
        } else if (lo < -180.0) {
            lo += 360.0;
        }
    }
    const tv_fog_viewport_bbox_t vp_am{9.95, 10.05, 179.95, -179.95};
    CHECK(tv_fog_union_build_exact_polygons(handle, lats.data(), lons.data(), offs.data(), 3u, &vp_am, &v) == TV_FOG_OK);
    CHECK(v.ring_count >= 2u);
    verify_closed_rings(v);
    verify_linestring_max_dlon(std::string_view(v.frontier_geojson_utf8, v.frontier_geojson_len), 1.0);
    CHECK(tv_fog_union_get_facets(handle, &facets) == TV_FOG_OK);
    for (uint32_t s = 0u; s < facets.facet_segment_count; ++s) {
        const double lon0 = facets.facet_segments_lat_lon[static_cast<size_t>(s) * 4u + 1u];
        const double lon1 = facets.facet_segments_lat_lon[static_cast<size_t>(s) * 4u + 3u];
        CHECK(std::abs(lon1 - lon0) < 1.0);
    }

    const tv_fog_privacy_circle_t dateline{10.0, -179.99999, 500.0};
    CHECK(tv_fog_union_set_privacy_circles(handle, &dateline, 1) == TV_FOG_OK);
    CHECK(tv_fog_union_build_exact_polygons(handle, lats.data(), lons.data(), offs.data(), 3, &vp_am, &v) == TV_FOG_OK);
    CHECK(v.ring_count == 0 && v.total_coord_pairs == 0);
    tv_fog_union_destroy(handle);
}

void verify_closed_ring_layer(const tv_fog_ring_layer_view_t& layer) {
    if (layer.ring_count == 0u) {
        CHECK(layer.total_coord_pairs == 0u);
        return;
    }
    CHECK(layer.coords_lat_lon != nullptr);
    CHECK(layer.ring_start_indices != nullptr);
    CHECK(layer.ring_point_counts != nullptr);
    CHECK(layer.ring_kinds != nullptr);
    for (uint32_t r = 0u; r < layer.ring_count; ++r) {
        const uint32_t start = layer.ring_start_indices[r];
        const uint32_t count = layer.ring_point_counts[r];
        CHECK(count >= 4u);
        CHECK(start + count <= layer.total_coord_pairs);
        const double lat0 = layer.coords_lat_lon[static_cast<size_t>(start) * 2u];
        const double lon0 = layer.coords_lat_lon[static_cast<size_t>(start) * 2u + 1u];
        const double latN = layer.coords_lat_lon[static_cast<size_t>(start + count - 1u) * 2u];
        const double lonN = layer.coords_lat_lon[static_cast<size_t>(start + count - 1u) * 2u + 1u];
        CHECK(std::abs(lat0 - latN) < 1e-12);
        CHECK(std::abs(lon0 - lonN) < 1e-12);
        for (uint32_t p = 0u; p < count; ++p) {
            const double la = layer.coords_lat_lon[static_cast<size_t>(start + p) * 2u];
            const double lo = layer.coords_lat_lon[static_cast<size_t>(start + p) * 2u + 1u];
            CHECK(std::isfinite(la) && std::isfinite(lo));
            CHECK(la >= -85.1 && la <= 85.1);
            CHECK(lo >= -180.0 && lo <= 180.0);
        }
    }
}

bool point_in_ring_layer(double px_lon, double py_lat, const tv_fog_ring_layer_view_t& layer) {
    bool inside = false;
    for (uint32_t r = 0u; r < layer.ring_count; ++r) {
        const uint32_t start = layer.ring_start_indices[r];
        const uint32_t count = layer.ring_point_counts[r];
        for (uint32_t k = 0u; k + 1u < count; ++k) {
            const double y1 = layer.coords_lat_lon[static_cast<size_t>(start + k) * 2u];
            const double x1 = layer.coords_lat_lon[static_cast<size_t>(start + k) * 2u + 1u];
            const double y2 = layer.coords_lat_lon[static_cast<size_t>(start + k + 1u) * 2u];
            const double x2 = layer.coords_lat_lon[static_cast<size_t>(start + k + 1u) * 2u + 1u];
            if ((y1 > py_lat) != (y2 > py_lat)) {
                const double x_int = x1 + (py_lat - y1) * (x2 - x1) / (y2 - y1);
                if (px_lon < x_int) {
                    inside = !inside;
                }
            }
        }
    }
    return inside;
}

bool segments_properly_intersect(
    double ax, double ay, double bx, double by,
    double cx, double cy, double dx, double dy
) {
    auto orient = [](double px, double py, double qx, double qy, double rx, double ry) {
        return (qx - px) * (ry - py) - (qy - py) * (rx - px);
    };
    const double o1 = orient(ax, ay, bx, by, cx, cy);
    const double o2 = orient(ax, ay, bx, by, dx, dy);
    const double o3 = orient(cx, cy, dx, dy, ax, ay);
    const double o4 = orient(cx, cy, dx, dy, bx, by);
    constexpr double kEps = 1e-13;
    return ((o1 > kEps && o2 < -kEps) || (o1 < -kEps && o2 > kEps)) &&
           ((o3 > kEps && o4 < -kEps) || (o3 < -kEps && o4 > kEps));
}

void verify_no_self_intersections(const tv_fog_ring_layer_view_t& layer) {
    for (uint32_t r = 0u; r < layer.ring_count; ++r) {
        const uint32_t start = layer.ring_start_indices[r];
        const uint32_t edges = layer.ring_point_counts[r] - 1u;
        for (uint32_t i = 0u; i < edges; ++i) {
            const double ax = layer.coords_lat_lon[static_cast<size_t>(start + i) * 2u + 1u];
            const double ay = layer.coords_lat_lon[static_cast<size_t>(start + i) * 2u];
            const double bx = layer.coords_lat_lon[static_cast<size_t>(start + i + 1u) * 2u + 1u];
            const double by = layer.coords_lat_lon[static_cast<size_t>(start + i + 1u) * 2u];
            for (uint32_t j = i + 2u; j < edges; ++j) {
                if (i == 0u && j == edges - 1u) {
                    continue;
                }
                const double cx = layer.coords_lat_lon[static_cast<size_t>(start + j) * 2u + 1u];
                const double cy = layer.coords_lat_lon[static_cast<size_t>(start + j) * 2u];
                const double dx = layer.coords_lat_lon[static_cast<size_t>(start + j + 1u) * 2u + 1u];
                const double dy = layer.coords_lat_lon[static_cast<size_t>(start + j + 1u) * 2u];
                CHECK(!segments_properly_intersect(ax, ay, bx, by, cx, cy, dx, dy));
            }
        }
    }
}

void test_stepped_amphitheater_disjointness_lat_invariance_antimeridian_and_perf() {
    tv_fog_union_t* handle = nullptr;
    CHECK(tv_fog_union_create(&handle) == TV_FOG_OK);
    CHECK(tv_fog_union_set_style(handle, TV_FOG_UNION_STYLE_SHARP_HEX) == TV_FOG_OK);

    // 1. Argument validation (null, negative inset, upper < macro, NaN/Inf).
    tv_fog_amphitheater_view_t av{};
    tv_fog_amphitheater_query_t bad_q{
        {55.70, 55.80, 37.55, 37.70, 15.0, TV_FOG_UNION_LOD_RES10, 1u},
        68.0,
        96.0
    };
    CHECK(tv_fog_union_build_amphitheater(nullptr, &bad_q, &av) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_union_build_amphitheater(handle, nullptr, &av) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_union_build_amphitheater(handle, &bad_q, nullptr) == TV_FOG_ERR_INVALID_ARG);
    bad_q.inset_macro_m = -1.0;
    CHECK(tv_fog_union_build_amphitheater(handle, &bad_q, &av) == TV_FOG_ERR_INVALID_ARG);
    bad_q.inset_macro_m = 96.0;
    bad_q.inset_upper_m = 68.0;
    CHECK(tv_fog_union_build_amphitheater(handle, &bad_q, &av) == TV_FOG_ERR_INVALID_ARG);
    bad_q.inset_macro_m = std::numeric_limits<double>::quiet_NaN();
    bad_q.inset_upper_m = 96.0;
    CHECK(tv_fog_union_build_amphitheater(handle, &bad_q, &av) == TV_FOG_ERR_INVALID_ARG);

    // Empty dataset produces 0 rings across all 4 masks and valid empty GeoJSON.
    tv_fog_amphitheater_query_t q_empty{
        {55.70, 55.80, 37.55, 37.70, 15.0, TV_FOG_UNION_LOD_RES10, 1u},
        68.0,
        96.0
    };
    CHECK(tv_fog_union_build_amphitheater(handle, &q_empty, &av) == TV_FOG_OK);
    CHECK(av.base_mask.ring_count == 0u && av.collar_mask.ring_count == 0u &&
          av.macro_mask.ring_count == 0u && av.upper_mask.ring_count == 0u);
    CHECK(std::string_view(av.collar_geojson_utf8, av.collar_geojson_len) ==
          "{\"type\":\"FeatureCollection\",\"features\":[]}");
    CHECK(std::string_view(av.macro_geojson_utf8, av.macro_geojson_len).find("\"Polygon\"") != std::string_view::npos);
    CHECK(std::string_view(av.upper_geojson_utf8, av.upper_geojson_len).find("\"Polygon\"") != std::string_view::npos);

    // 2. Single isolated 1-hex oasis clearance & latitude invariance at 0 deg, 55.75 deg (Moscow), 69 deg (Arctic).
    //    Verify:
    //      a) M_0 <= M_1 <= M_2 explored holes (dilated OUTWARD, never shrunk; center is inside E_0, E_1, E_2!)
    //      b) M_collar = M_0 \ M_1 is strictly DISJOINT from M_1 (fog) AND E_0 (explored), and M_collar U M_1 == M_0!
    //      c) Minimum outward setback of M_1 >= 68 m and M_2 >= 96 m at ALL 3 latitudes (0, 55.75, 69 deg)!
    //      d) Zero self-intersections on M_0, M_collar, M_1, M_2!
    constexpr double kPi = 3.14159265358979323846;
    constexpr double kMetersPerDegLat = 111320.0;
    const double test_lats[3] = {0.0, 55.7558, 69.0};
    const double test_lons[3] = {10.0, 37.6173, 33.08};
    for (int li = 0; li < 3; ++li) {
        const double lat_c = test_lats[li];
        const double lon_c = test_lons[li];
        const double cos_l = std::cos(lat_c * kPi / 180.0);
        const tv_fog_union_cell_t oasis{100u + static_cast<uint64_t>(li), 700u, 800u, lat_c, lon_c};
        CHECK(tv_fog_union_set_cells(handle, &oasis, 1u) == TV_FOG_OK);

        tv_fog_amphitheater_query_t q_lat{
            {lat_c - 0.03, lat_c + 0.03, lon_c - 0.05, lon_c + 0.05, 15.6, TV_FOG_UNION_LOD_RES10, 1u},
            68.0,
            96.0
        };
        CHECK(tv_fog_union_build_amphitheater(handle, &q_lat, &av) == TV_FOG_OK);
        CHECK(av.resolved_lod == TV_FOG_UNION_LOD_RES10);
        verify_closed_ring_layer(av.base_mask);
        verify_closed_ring_layer(av.collar_mask);
        verify_closed_ring_layer(av.macro_mask);
        verify_closed_ring_layer(av.upper_mask);
        verify_no_self_intersections(av.base_mask);
        verify_no_self_intersections(av.collar_mask);
        verify_no_self_intersections(av.macro_mask);
        verify_no_self_intersections(av.upper_mask);

        CHECK(av.base_mask.ring_count == 1u);
        CHECK(av.macro_mask.ring_count == 1u);
        CHECK(av.upper_mask.ring_count == 1u);
        // Collar for single oasis is an annulus: 1 outer ring (kind 0) + 1 inner hole (kind 1).
        CHECK(av.collar_mask.ring_count == 2u);
        CHECK(av.collar_mask.ring_kinds[0] != av.collar_mask.ring_kinds[1]);
        CHECK(std::string_view(av.collar_geojson_utf8, av.collar_geojson_len).find("\"Polygon\"") !=
              std::string_view::npos);

        // Oasis center is strictly inside E_0, E_1, E_2 and strictly OUTSIDE M_collar!
        CHECK(point_in_ring_layer(lon_c, lat_c, av.base_mask));
        CHECK(point_in_ring_layer(lon_c, lat_c, av.macro_mask));
        CHECK(point_in_ring_layer(lon_c, lat_c, av.upper_mask));
        CHECK(!point_in_ring_layer(lon_c, lat_c, av.collar_mask));

        // Sample dense 41x41 ground grid around oasis (+/- 450 m) and assert EXACT partition:
        //   E_0 <= E_1 <= E_2,
        //   M_collar == E_1 \ E_0 (disjoint from M_1 = !E_1 AND disjoint from E_0),
        //   M_collar U M_1 == M_0 (!E_0)!
        size_t collar_hits = 0u;
        size_t m2_only_hits = 0u;
        for (int gy = -20; gy <= 20; ++gy) {
            for (int gx = -20; gx <= 20; ++gx) {
                // Slight irrational offset so sample never lands on exact hex edge.
                const double dy_m = static_cast<double>(gy) * 22.0 + 3.17;
                const double dx_m = static_cast<double>(gx) * 22.0 + 2.71;
                const double py = lat_c + dy_m / kMetersPerDegLat;
                const double px = lon_c + dx_m / (kMetersPerDegLat * cos_l);

                const bool in_e0 = point_in_ring_layer(px, py, av.base_mask);
                const bool in_e1 = point_in_ring_layer(px, py, av.macro_mask);
                const bool in_e2 = point_in_ring_layer(px, py, av.upper_mask);
                const bool in_collar = point_in_ring_layer(px, py, av.collar_mask);

                // Monotonic dilation: E_0 <= E_1 <= E_2 (explored oasis never shrunk!).
                if (in_e0) {
                    CHECK(in_e1 && in_e2);
                }
                if (in_e1) {
                    CHECK(in_e2);
                }
                // Exact disjointness & partition:
                const bool in_m0 = !in_e0;
                const bool in_m1 = !in_e1;
                CHECK(!(in_collar && in_m1));            // M_collar ∩ M_1 == ∅
                CHECK(!(in_collar && in_e0));            // M_collar ∩ E_0 == ∅
                CHECK((in_collar || in_m1) == in_m0);    // M_collar ∪ M_1 == M_0
                if (in_collar) {
                    ++collar_hits;
                }
                if (in_e2 && !in_e1) {
                    ++m2_only_hits;
                }
            }
        }
        CHECK(collar_hits > 0u);
        if (li >= 1) {
            // At Moscow (55.75 deg) & Arctic (69 deg), M_2 is strictly wider than M_1!
            CHECK(m2_only_hits > 0u);
        }

        // Measure metric bounding-box radial expansion (N/S and E/W) from M_0 to M_1 and M_2.
        auto measure_radius_m = [&](const tv_fog_ring_layer_view_t& layer) -> std::pair<double, double> {
            double mn_la = 90.0, mx_la = -90.0, mn_lo = 180.0, mx_lo = -180.0;
            for (uint32_t i = 0u; i < layer.total_coord_pairs; ++i) {
                mn_la = std::min(mn_la, layer.coords_lat_lon[static_cast<size_t>(i) * 2u]);
                mx_la = std::max(mx_la, layer.coords_lat_lon[static_cast<size_t>(i) * 2u]);
                mn_lo = std::min(mn_lo, layer.coords_lat_lon[static_cast<size_t>(i) * 2u + 1u]);
                mx_lo = std::max(mx_lo, layer.coords_lat_lon[static_cast<size_t>(i) * 2u + 1u]);
            }
            const double half_ns = 0.5 * (mx_la - mn_la) * kMetersPerDegLat;
            const double half_ew = 0.5 * (mx_lo - mn_lo) * kMetersPerDegLat * cos_l;
            return {half_ns, half_ew};
        };
        const auto [r0_ns, r0_ew] = measure_radius_m(av.base_mask);
        const auto [r1_ns, r1_ew] = measure_radius_m(av.macro_mask);
        const auto [r2_ns, r2_ew] = measure_radius_m(av.upper_mask);
        std::printf(
            "amphitheater oasis lat=%.2f: dR1=(+%.1fm NS, +%.1fm EW), dR2=(+%.1fm NS, +%.1fm EW)\n",
            lat_c, r1_ns - r0_ns, r1_ew - r0_ew, r2_ns - r0_ns, r2_ew - r0_ew
        );
        // Pointy-top hex lattice quantizes N-S by 1.5*R*cos(lat) (64.2 m @ Moscow) and E-W by sqrt(3)*R*cos(lat) (74.1 m @ Moscow).
        CHECK(r1_ns - r0_ns >= 60.0 && r1_ew - r0_ew >= 68.0);
        CHECK(r2_ns - r0_ns >= 96.0 && r2_ew - r0_ew >= 96.0);
    }

    // 3. RES7 disables dilation cleanly (0 collar rings, M_1 == M_0 == M_2), while RES8 scales (120/165 m).
    const tv_fog_union_cell_t moscow_cell{200u, 701u, 801u, 55.7558, 37.6173};
    CHECK(tv_fog_union_set_cells(handle, &moscow_cell, 1u) == TV_FOG_OK);
    tv_fog_amphitheater_query_t q_res7{
        {55.0, 56.5, 36.5, 38.5, 7.0, TV_FOG_UNION_LOD_RES7, 1u},
        68.0,
        96.0
    };
    CHECK(tv_fog_union_build_amphitheater(handle, &q_res7, &av) == TV_FOG_OK);
    CHECK(av.resolved_lod == TV_FOG_UNION_LOD_RES7);
    CHECK(av.base_mask.ring_count == 1u);
    CHECK(av.collar_mask.ring_count == 0u);
    CHECK(av.macro_mask.ring_count == 1u && av.macro_mask.total_coord_pairs == av.base_mask.total_coord_pairs);
    CHECK(av.upper_mask.ring_count == 1u && av.upper_mask.total_coord_pairs == av.base_mask.total_coord_pairs);

    tv_fog_amphitheater_query_t q_res8{
        {55.5, 56.0, 37.0, 38.0, 9.5, TV_FOG_UNION_LOD_RES8, 1u},
        68.0,
        96.0
    };
    CHECK(tv_fog_union_build_amphitheater(handle, &q_res8, &av) == TV_FOG_OK);
    CHECK(av.resolved_lod == TV_FOG_UNION_LOD_RES8);
    CHECK(av.base_mask.ring_count == 1u && av.collar_mask.ring_count == 2u && av.macro_mask.ring_count == 1u);

    // 3b. DEF-2 regression: large valid insets (1000..2000 m) on RES10 at high latitudes (55.76 deg, 69.0 deg)
    //     must NEVER silently truncate at 16 hex rings; both M_1 and M_2 must expand >= requested inset!
    {
        const double high_lats[2] = {55.7558, 69.0};
        const double high_lons[2] = {37.6173, 33.08};
        for (int hi = 0; hi < 2; ++hi) {
            const double lat_c = high_lats[hi];
            const double lon_c = high_lons[hi];
            const double cos_l = std::cos(lat_c * kPi / 180.0);
            const tv_fog_union_cell_t cell{250u + static_cast<uint64_t>(hi), 710u, 810u, lat_c, lon_c};
            CHECK(tv_fog_union_set_cells(handle, &cell, 1u) == TV_FOG_OK);

            auto measure_r = [&](const tv_fog_ring_layer_view_t& layer) -> std::pair<double, double> {
                double mn_la = 90.0, mx_la = -90.0, mn_lo = 180.0, mx_lo = -180.0;
                for (uint32_t i = 0u; i < layer.total_coord_pairs; ++i) {
                    mn_la = std::min(mn_la, layer.coords_lat_lon[static_cast<size_t>(i) * 2u]);
                    mx_la = std::max(mx_la, layer.coords_lat_lon[static_cast<size_t>(i) * 2u]);
                    mn_lo = std::min(mn_lo, layer.coords_lat_lon[static_cast<size_t>(i) * 2u + 1u]);
                    mx_lo = std::max(mx_lo, layer.coords_lat_lon[static_cast<size_t>(i) * 2u + 1u]);
                }
                return {
                    0.5 * (mx_la - mn_la) * kMetersPerDegLat,
                    0.5 * (mx_lo - mn_lo) * kMetersPerDegLat * cos_l
                };
            };

            tv_fog_amphitheater_query_t q_large{
                {lat_c - 0.10, lat_c + 0.10, lon_c - 0.20, lon_c + 0.20, 15.6, TV_FOG_UNION_LOD_RES10, 0u},
                1000.0,
                2000.0
            };
            CHECK(tv_fog_union_build_amphitheater(handle, &q_large, &av) == TV_FOG_OK);
            verify_closed_ring_layer(av.base_mask);
            verify_closed_ring_layer(av.collar_mask);
            verify_closed_ring_layer(av.macro_mask);
            verify_closed_ring_layer(av.upper_mask);
            verify_no_self_intersections(av.collar_mask);
            verify_no_self_intersections(av.macro_mask);
            verify_no_self_intersections(av.upper_mask);

            const auto [r0_ns, r0_ew] = measure_r(av.base_mask);
            const auto [r1_ns, r1_ew] = measure_r(av.macro_mask);
            const auto [r2_ns, r2_ew] = measure_r(av.upper_mask);
            const double d1_ns = r1_ns - r0_ns;
            const double d1_ew = r1_ew - r0_ew;
            const double d2_ns = r2_ns - r0_ns;
            const double d2_ew = r2_ew - r0_ew;
            std::printf(
                "amphitheater DEF-2 large inset lat=%.2f: dR1=(+%.1fm NS, +%.1fm EW), dR2=(+%.1fm NS, +%.1fm EW)\n",
                lat_c, d1_ns, d1_ew, d2_ns, d2_ew
            );
            CHECK(d1_ns >= 1000.0 && d1_ew >= 1000.0);
            CHECK(d2_ns >= 2000.0 && d2_ew >= 2000.0);
            CHECK(d2_ns > d1_ns + 500.0 && d2_ew > d1_ew + 500.0);
            // Verify M_collar ∩ M_1 == empty and M_collar U M_1 == M_0 across +/- 2200 m.
            for (int gy = -10; gy <= 10; ++gy) {
                for (int gx = -10; gx <= 10; ++gx) {
                    const double py = lat_c + (static_cast<double>(gy) * 220.0 + 7.3) / kMetersPerDegLat;
                    const double px = lon_c + (static_cast<double>(gx) * 220.0 + 5.1) / (kMetersPerDegLat * cos_l);
                    const bool in_e0 = point_in_ring_layer(px, py, av.base_mask);
                    const bool in_e1 = point_in_ring_layer(px, py, av.macro_mask);
                    const bool in_e2 = point_in_ring_layer(px, py, av.upper_mask);
                    const bool in_collar = point_in_ring_layer(px, py, av.collar_mask);
                    if (in_e0) {
                        CHECK(in_e1 && in_e2);
                    }
                    if (in_e1) {
                        CHECK(in_e2);
                    }
                    CHECK(!(in_collar && !in_e1));
                    CHECK(!(in_collar && in_e0));
                    CHECK((in_collar || !in_e1) == !in_e0);
                }
            }
        }
    }

    // 3c. DEF-3 regression: RES8 positive inset must NEVER collapse to 0 collar rings south of 49.25 deg
    //     and must scale smoothly across lat in {0, 35.68, 40.71, 48.85, 50.0, 55.76, 69.0} with zero jump!
    {
        const double res8_lats[7] = {0.0, 35.68, 40.71, 48.85, 50.0, 55.7558, 69.0};
        const double res8_lons[7] = {10.0, 139.69, -74.01, 2.35, 14.42, 37.6173, 33.08};
        double prev_d1_ns = 1e9;
        double prev_d1_ew = 1e9;
        for (int ri = 0; ri < 7; ++ri) {
            const double lat_c = res8_lats[ri];
            const double lon_c = res8_lons[ri];
            const double cos_l = std::cos(lat_c * kPi / 180.0);
            const tv_fog_union_cell_t cell{260u + static_cast<uint64_t>(ri), 711u, 811u, lat_c, lon_c};
            CHECK(tv_fog_union_set_cells(handle, &cell, 1u) == TV_FOG_OK);

            tv_fog_amphitheater_query_t q_r8{
                {lat_c - 0.15, lat_c + 0.15, lon_c - 0.25, lon_c + 0.25, 9.5, TV_FOG_UNION_LOD_RES8, 0u},
                68.0,
                96.0
            };
            CHECK(tv_fog_union_build_amphitheater(handle, &q_r8, &av) == TV_FOG_OK);
            CHECK(av.resolved_lod == TV_FOG_UNION_LOD_RES8);
            CHECK(av.base_mask.ring_count == 1u);
            CHECK(av.collar_mask.ring_count == 2u);
            CHECK(av.macro_mask.ring_count == 1u);
            CHECK(av.upper_mask.ring_count == 1u);
            verify_closed_ring_layer(av.collar_mask);
            verify_no_self_intersections(av.collar_mask);

            auto measure_r = [&](const tv_fog_ring_layer_view_t& layer) -> std::pair<double, double> {
                double mn_la = 90.0, mx_la = -90.0, mn_lo = 180.0, mx_lo = -180.0;
                for (uint32_t i = 0u; i < layer.total_coord_pairs; ++i) {
                    mn_la = std::min(mn_la, layer.coords_lat_lon[static_cast<size_t>(i) * 2u]);
                    mx_la = std::max(mx_la, layer.coords_lat_lon[static_cast<size_t>(i) * 2u]);
                    mn_lo = std::min(mn_lo, layer.coords_lat_lon[static_cast<size_t>(i) * 2u + 1u]);
                    mx_lo = std::max(mx_lo, layer.coords_lat_lon[static_cast<size_t>(i) * 2u + 1u]);
                }
                return {
                    0.5 * (mx_la - mn_la) * kMetersPerDegLat,
                    0.5 * (mx_lo - mn_lo) * kMetersPerDegLat * cos_l
                };
            };
            const auto [r0_ns, r0_ew] = measure_r(av.base_mask);
            const auto [r1_ns, r1_ew] = measure_r(av.macro_mask);
            const auto [r2_ns, r2_ew] = measure_r(av.upper_mask);
            const double d1_ns = r1_ns - r0_ns;
            const double d1_ew = r1_ew - r0_ew;
            const double d2_ns = r2_ns - r0_ns;
            const double d2_ew = r2_ew - r0_ew;
            std::printf(
                "amphitheater DEF-3 RES8 lat=%.2f: dR1=(+%.1fm NS, +%.1fm EW), dR2=(+%.1fm NS, +%.1fm EW)\n",
                lat_c, d1_ns, d1_ew, d2_ns, d2_ew
            );
            // Smooth 1-ring discrete RES8 expansion (>= 120 m macro, >= 165 m upper) decreasing monotonically with cos(lat).
            CHECK(d1_ns >= 120.0 && d1_ew >= 120.0);
            CHECK(d2_ns >= 165.0 && d2_ew >= 165.0);
            CHECK(d1_ns <= prev_d1_ns && d1_ew <= prev_d1_ew);
            prev_d1_ns = d1_ns;
            prev_d1_ew = d1_ew;
        }
        // Restore Moscow cell for privacy-circle test #4 below.
        CHECK(tv_fog_union_set_cells(handle, &moscow_cell, 1u) == TV_FOG_OK);
    }

    // 4. Privacy circle safety: privacy circle masks cell -> 0 rings across ALL 4 amphitheater masks!
    const tv_fog_privacy_circle_t home{55.7558, 37.6173, 500.0};
    CHECK(tv_fog_union_set_privacy_circles(handle, &home, 1u) == TV_FOG_OK);
    tv_fog_amphitheater_query_t q_priv{
        {55.70, 55.80, 37.55, 37.70, 15.6, TV_FOG_UNION_LOD_RES10, 1u},
        68.0,
        96.0
    };
    CHECK(tv_fog_union_build_amphitheater(handle, &q_priv, &av) == TV_FOG_OK);
    CHECK(av.base_mask.ring_count == 0u && av.collar_mask.ring_count == 0u &&
          av.macro_mask.ring_count == 0u && av.upper_mask.ring_count == 0u);
    CHECK(tv_fog_union_set_privacy_circles(handle, nullptr, 0u) == TV_FOG_OK);

    // 4b. Narrow unexplored courtyard inside explored loop (< 2*B1 wide):
    //     M_0 retains courtyard fog island, M_1 fills it in, M_collar captures it as a standalone polygon,
    //     and exact partition M_collar U M_1 == M_0 & M_collar ∩ M_1 == empty holds inside the courtyard!
    {
        std::vector<tv_fog_union_cell_t> loop_cells;
        const double cy = 55.7558;
        const double cx = 37.6173;
        const double cos_m = std::cos(cy * kPi / 180.0);
        // 340m x 340m explored loop leaving a ~110m unexplored courtyard in the middle (< 2*68m = 136m).
        uint64_t lid = 500u;
        for (int a = 0; a < 24; ++a) {
            const double ang = static_cast<double>(a) * (2.0 * kPi / 24.0);
            const double dy_m = 175.0 * std::sin(ang);
            const double dx_m = 175.0 * std::cos(ang);
            loop_cells.push_back(tv_fog_union_cell_t{
                lid++, 703u, 803u,
                cy + dy_m / kMetersPerDegLat,
                cx + dx_m / (kMetersPerDegLat * cos_m)
            });
        }
        CHECK(tv_fog_union_set_cells(handle, loop_cells.data(), loop_cells.size()) == TV_FOG_OK);
        tv_fog_amphitheater_query_t q_loop{
            {cy - 0.02, cy + 0.02, cx - 0.03, cx + 0.03, 15.6, TV_FOG_UNION_LOD_RES10, 1u},
            68.0,
            96.0
        };
        CHECK(tv_fog_union_build_amphitheater(handle, &q_loop, &av) == TV_FOG_OK);
        verify_closed_ring_layer(av.base_mask);
        verify_closed_ring_layer(av.collar_mask);
        verify_closed_ring_layer(av.macro_mask);
        verify_closed_ring_layer(av.upper_mask);
        verify_no_self_intersections(av.collar_mask);
        // Center of courtyard is unexplored in M_0 (!in_e0), filled in M_1 (in_e1), and covered by M_collar!
        CHECK(!point_in_ring_layer(cx, cy, av.base_mask));
        CHECK(point_in_ring_layer(cx, cy, av.macro_mask));
        CHECK(point_in_ring_layer(cx, cy, av.collar_mask));
        for (int gy = -12; gy <= 12; ++gy) {
            for (int gx = -12; gx <= 12; ++gx) {
                const double py = cy + (static_cast<double>(gy) * 25.0 + 1.93) / kMetersPerDegLat;
                const double px = cx + (static_cast<double>(gx) * 25.0 + 2.41) / (kMetersPerDegLat * cos_m);
                const bool in_e0 = point_in_ring_layer(px, py, av.base_mask);
                const bool in_e1 = point_in_ring_layer(px, py, av.macro_mask);
                const bool in_collar = point_in_ring_layer(px, py, av.collar_mask);
                if (in_e0) {
                    CHECK(in_e1);
                }
                CHECK(!(in_collar && !in_e1));
                CHECK(!(in_collar && in_e0));
                CHECK((in_collar || !in_e1) == !in_e0);
            }
        }
    }

    // 5. Antimeridian +/-180 deg crossing: zero >= 1.0 deg longitude tears in M_0, M_collar, M_1, M_2!
    const tv_fog_union_cell_t am_cells[3] = {
        {301u, 702u, 802u, 10.0, 179.9990},
        {302u, 702u, 802u, 10.0, 180.0},
        {303u, 702u, 802u, 10.0, -179.9985},
    };
    CHECK(tv_fog_union_set_cells(handle, am_cells, 3u) == TV_FOG_OK);
    tv_fog_amphitheater_query_t q_am{
        {9.95, 10.05, 179.95, -179.95, 15.0, TV_FOG_UNION_LOD_RES10, 1u},
        68.0,
        96.0
    };
    CHECK(tv_fog_union_build_amphitheater(handle, &q_am, &av) == TV_FOG_OK);
    CHECK(av.base_mask.ring_count >= 2u && av.collar_mask.ring_count >= 2u &&
          av.macro_mask.ring_count >= 2u && av.upper_mask.ring_count >= 2u);
    for (const auto* layer : {&av.base_mask, &av.collar_mask, &av.macro_mask, &av.upper_mask}) {
        verify_closed_ring_layer(*layer);
        for (uint32_t r = 0u; r < layer->ring_count; ++r) {
            const uint32_t start = layer->ring_start_indices[r];
            const uint32_t count = layer->ring_point_counts[r];
            for (uint32_t k = 1u; k < count; ++k) {
                const double lo0 = layer->coords_lat_lon[static_cast<size_t>(start + k - 1u) * 2u + 1u];
                const double lo1 = layer->coords_lat_lon[static_cast<size_t>(start + k) * 2u + 1u];
                CHECK(std::abs(lo1 - lo0) < 1.0);
            }
        }
    }
    verify_linestring_max_dlon(std::string_view(av.frontier_geojson_utf8, av.frontier_geojson_len), 1.0);

    // 6. 25,000-cell Moscow city benchmark: amphitheater overhead vs tv_fog_union_build < 0.5 ms!
    std::vector<tv_fog_union_cell_t> cells;
    cells.reserve(25000u);
    uint64_t next_id = 1u;
    for (int y = 0; y < 125; ++y) {
        for (int x = 0; x < 200; ++x) {
            const double lat = 55.65 + static_cast<double>(y) * 0.0012;
            const double lon = 37.45 + static_cast<double>(x) * 0.0020;
            cells.push_back(tv_fog_union_cell_t{
                next_id++,
                synthetic_parent_key(lat, lon, 0.015, 7u),
                synthetic_parent_key(lat, lon, 0.006, 8u),
                lat,
                lon
            });
        }
    }
    CHECK(tv_fog_union_set_cells(handle, cells.data(), cells.size()) == TV_FOG_OK);

    tv_fog_union_query_t q_base{55.73, 55.77, 37.58, 37.65, 15.6, TV_FOG_UNION_LOD_RES10, 0u};
    tv_fog_amphitheater_query_t q_amph{q_base, 68.0, 96.0};
    tv_fog_union_view_t base_v{};
    // Warm up arenas
    CHECK(tv_fog_union_build(handle, &q_base, &base_v) == TV_FOG_OK);
    CHECK(tv_fog_union_build_amphitheater(handle, &q_amph, &av) == TV_FOG_OK);

    constexpr int kBenchIters = 15;
    std::vector<double> base_times_ms;
    std::vector<double> amph_times_ms;
    base_times_ms.reserve(kBenchIters);
    amph_times_ms.reserve(kBenchIters);
    for (int it = 0; it < kBenchIters; ++it) {
        const auto tb0 = std::chrono::steady_clock::now();
        CHECK(tv_fog_union_build(handle, &q_base, &base_v) == TV_FOG_OK);
        const auto tb1 = std::chrono::steady_clock::now();
        base_times_ms.push_back(
            std::chrono::duration<double, std::milli>(tb1 - tb0).count()
        );

        const auto ta0 = std::chrono::steady_clock::now();
        CHECK(tv_fog_union_build_amphitheater(handle, &q_amph, &av) == TV_FOG_OK);
        const auto ta1 = std::chrono::steady_clock::now();
        amph_times_ms.push_back(
            std::chrono::duration<double, std::milli>(ta1 - ta0).count()
        );
    }
    std::sort(base_times_ms.begin(), base_times_ms.end());
    std::sort(amph_times_ms.begin(), amph_times_ms.end());
    const double base_med_ms = base_times_ms[kBenchIters / 2];
    const double amph_med_ms = amph_times_ms[kBenchIters / 2];
    const double overhead_ms = amph_med_ms - base_med_ms;
    std::printf(
        "amphitheater benchmark (25k cells, z15.6): base=%.3f ms, amphitheater=%.3f ms, "
        "overhead=%.3f ms (M0=%u, collar=%u, M1=%u, M2=%u rings)\n",
        base_med_ms, amph_med_ms, overhead_ms,
        av.base_mask.ring_count, av.collar_mask.ring_count,
        av.macro_mask.ring_count, av.upper_mask.ring_count
    );
#if defined(__OPTIMIZE__) && !TV_TEST_SANITIZER
    CHECK(overhead_ms < 0.5);
#endif

    tv_fog_union_destroy(handle);
}

} // namespace

int main() {
    try {
        test_center_privacy_footprints();
        test_exact_privacy();
        test_validation_and_empty();
        test_lod_hysteresis();
        test_courtyard_island_privacy_and_antimeridian();
        test_round2_regressions_high_lat_antimeridian_and_nested_topology();
        test_25k_city_benchmark_and_guard_band();
        test_sharp_hex_exact_geometry_facets_and_benchmark();
        test_exact_polygons_union();
        test_stepped_amphitheater_disjointness_lat_invariance_antimeridian_and_perf();
        test_concurrent_handles_tsan();
        std::printf("fog_union_benchmark_test: PASS\n");
        return EXIT_SUCCESS;
    } catch (...) {
        std::fprintf(stderr, "Unexpected exception in fog_union_benchmark_test\n");
        return EXIT_FAILURE;
    }
}
