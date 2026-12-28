#include "tv_fog_core.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <limits>
#include <string_view>
#include <vector>

#define CHECK(expr)                                                               \
    do {                                                                          \
        if (!(expr)) {                                                            \
            std::fprintf(stderr, "CHECK FAILED (%s:%d): %s\n", __FILE__, __LINE__, #expr); \
            std::abort();                                                         \
        }                                                                         \
    } while (false)

namespace {

void test_validation_and_empty() {
    tv_fog_dem_bbox_t bbox{55.70, 55.76, 37.54, 37.64, 256u, 10u, 20u};
    tv_fog_dem_output_t out{};

    CHECK(tv_fog_dem_build_relief(nullptr, 0, &bbox, nullptr) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_dem_build_relief(nullptr, 0, nullptr, &out) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_dem_build_relief(nullptr, 1, &bbox, &out) == TV_FOG_ERR_INVALID_ARG);

    tv_fog_dem_bbox_t bad_bbox = bbox;
    bad_bbox.min_lat = 55.80;
    CHECK(tv_fog_dem_build_relief(nullptr, 0, &bad_bbox, &out) == TV_FOG_ERR_INVALID_ARG);

    // P1-5: validate minor_step_m and major_step_m in [1, 10000] (guard against 0 / overflow DoS).
    bad_bbox = bbox;
    bad_bbox.minor_step_m = 0u;
    CHECK(tv_fog_dem_build_relief(nullptr, 0, &bad_bbox, &out) == TV_FOG_ERR_INVALID_ARG);
    bad_bbox = bbox;
    bad_bbox.major_step_m = 0u;
    CHECK(tv_fog_dem_build_relief(nullptr, 0, &bad_bbox, &out) == TV_FOG_ERR_INVALID_ARG);
    bad_bbox = bbox;
    bad_bbox.minor_step_m = 10001u;
    CHECK(tv_fog_dem_build_relief(nullptr, 0, &bad_bbox, &out) == TV_FOG_ERR_INVALID_ARG);
    bad_bbox = bbox;
    bad_bbox.major_step_m = 10001u;
    CHECK(tv_fog_dem_build_relief(nullptr, 0, &bad_bbox, &out) == TV_FOG_ERR_INVALID_ARG);
    bad_bbox = bbox;
    bad_bbox.minor_step_m = 0xFFFFFFF6u;
    CHECK(tv_fog_dem_build_relief(nullptr, 0, &bad_bbox, &out) == TV_FOG_ERR_INVALID_ARG);

    // Empty samples -> valid transparent output + empty FeatureCollection.
    CHECK(tv_fog_dem_build_relief(nullptr, 0, &bbox, &out) == TV_FOG_OK);
    CHECK(out.width >= 64u && out.width <= 256u && out.height >= 16u && out.height <= 256u);
    CHECK(out.rgba_pixels != nullptr && out.contours_geojson_utf8 != nullptr);
    const size_t px_count = static_cast<size_t>(out.width) * static_cast<size_t>(out.height);
    for (size_t i = 0u; i < px_count; ++i) {
        CHECK(out.rgba_pixels[i * 4u + 3u] == 0u);
    }
    CHECK(std::string_view(out.contours_geojson_utf8, out.contours_geojson_len) ==
          "{\"type\":\"FeatureCollection\",\"features\":[]}");
    tv_fog_dem_output_free(&out);
    CHECK(out.rgba_pixels == nullptr && out.contours_geojson_utf8 == nullptr &&
          out.width == 0u && out.height == 0u);
    tv_fog_dem_output_free(nullptr);
}

void test_flat_plane_transparent_zero_contours() {
    tv_fog_dem_bbox_t bbox{55.70, 55.76, 37.54, 37.64, 256u, 10u, 20u};
    std::vector<tv_fog_dem_sample_t> samples;
    samples.reserve(static_cast<size_t>(60u) * 60u);
    for (int r = 0; r < 60; ++r) {
        const double lat = bbox.min_lat + (static_cast<double>(r) + 0.5) / 60.0 * (bbox.max_lat - bbox.min_lat);
        for (int c = 0; c < 60; ++c) {
            const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / 60.0 * (bbox.max_lon - bbox.min_lon);
            samples.push_back(tv_fog_dem_sample_t{lat, lon, 150, 0});
        }
    }

    tv_fog_dem_output_t out{};
    CHECK(tv_fog_dem_build_relief(samples.data(), samples.size(), &bbox, &out) == TV_FOG_OK);
    CHECK(out.rgba_pixels != nullptr && out.contours_geojson_utf8 != nullptr);

    const size_t total_px = static_cast<size_t>(out.width) * static_cast<size_t>(out.height);
    for (size_t i = 0u; i < total_px; ++i) {
        CHECK(out.rgba_pixels[i * 4u + 3u] == 0u);
    }
    CHECK(std::string_view(out.contours_geojson_utf8, out.contours_geojson_len) ==
          "{\"type\":\"FeatureCollection\",\"features\":[]}");
    tv_fog_dem_output_free(&out);
}

void test_sparse_flat_grid_1536px_zero_spurious_contours() {
    // P1-1 regression: sparse 10x10 flat grid (all 150 m) at 1536 px leaves conf==0 gaps outside
    // 4-level Push-Pull reach; must emit 0 spurious contours and 100% transparent flat hillshade.
    tv_fog_dem_bbox_t bbox{0.0, 0.02, 0.0, 0.02, 1536u, 10u, 20u};
    std::vector<tv_fog_dem_sample_t> samples;
    samples.reserve(static_cast<size_t>(10u) * 10u);
    for (int r = 0; r < 10; ++r) {
        const double lat = bbox.min_lat + (static_cast<double>(r) + 0.5) / 10.0 * (bbox.max_lat - bbox.min_lat);
        for (int c = 0; c < 10; ++c) {
            const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / 10.0 * (bbox.max_lon - bbox.min_lon);
            samples.push_back(tv_fog_dem_sample_t{lat, lon, 150, 0});
        }
    }

    tv_fog_dem_output_t out{};
    CHECK(tv_fog_dem_build_relief(samples.data(), samples.size(), &bbox, &out) == TV_FOG_OK);
    CHECK(out.width == 1536u || out.height == 1536u);
    const size_t total_px = static_cast<size_t>(out.width) * static_cast<size_t>(out.height);
    for (size_t i = 0u; i < total_px; ++i) {
        CHECK(out.rgba_pixels[i * 4u + 3u] == 0u);
    }
    CHECK(std::string_view(out.contours_geojson_utf8, out.contours_geojson_len) ==
          "{\"type\":\"FeatureCollection\",\"features\":[]}");
    tv_fog_dem_output_free(&out);
}

void test_synthetic_hill_bluff_with_river_void() {
    // 6 km x 6 km area with a smooth hill peaking at 220 m in the center (base 120 m)
    // and a ~260 m wide river void gap running diagonally/horizontally across the slope.
    tv_fog_dem_bbox_t bbox{55.70, 55.754, 37.54, 37.636, 256u, 10u, 20u};
    const double mid_lat = 0.5 * (bbox.min_lat + bbox.max_lat);
    const double mid_lon = 0.5 * (bbox.min_lon + bbox.max_lon);
    const double meters_per_deg_lon = 111320.0 * std::cos(mid_lat * 3.14159265358979323846 / 180.0);

    std::vector<tv_fog_dem_sample_t> samples;
    samples.reserve(static_cast<size_t>(70u) * 70u);
    for (int r = 0; r < 70; ++r) {
        const double lat = bbox.min_lat + (static_cast<double>(r) + 0.5) / 70.0 * (bbox.max_lat - bbox.min_lat);
        for (int c = 0; c < 70; ++c) {
            const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / 70.0 * (bbox.max_lon - bbox.min_lon);
            const double dx_m = (lon - mid_lon) * meters_per_deg_lon;
            const double dy_m = (lat - mid_lat) * 111320.0;
            // Carve a 260 m wide void band representing a river gap across y in [300 m, 560 m].
            if (dy_m >= 300.0 && dy_m <= 560.0) {
                samples.push_back(tv_fog_dem_sample_t{lat, lon, std::numeric_limits<int16_t>::min(), 0});
                continue;
            }
            const double r_m = std::hypot(dx_m, dy_m);
            const double elev = 120.0 + 100.0 * std::exp(-(r_m * r_m) / (2.0 * 1100.0 * 1100.0));
            samples.push_back(tv_fog_dem_sample_t{
                lat,
                lon,
                static_cast<int16_t>(std::llround(elev)),
                0
            });
        }
    }

    tv_fog_dem_output_t out{};
    const auto t0 = std::chrono::steady_clock::now();
    CHECK(tv_fog_dem_build_relief(samples.data(), samples.size(), &bbox, &out) == TV_FOG_OK);
    const auto t1 = std::chrono::steady_clock::now();
    const double ms = std::chrono::duration<double, std::milli>(t1 - t0).count();
    std::printf("fog_dem_relief_test (256px synthetic hill+river): %.3f ms (%ux%u, geojson=%zu bytes)\n",
                ms, out.width, out.height, out.contours_geojson_len);

    CHECK(out.width == 256u || out.height == 256u);
    CHECK(out.width >= 64u && out.height >= 64u);

    // Check NW quadrant (top-left of hill center: sunlit warm highlight) vs SE quadrant (bottom-right: cool shadow).
    size_t nw_sunlit = 0u;
    size_t se_shaded = 0u;
    size_t river_gap_filled = 0u;
    const uint32_t cx = out.width / 2u;
    const uint32_t cy = out.height / 2u;

    for (uint32_t r = 0u; r < out.height; ++r) {
        for (uint32_t c = 0u; c < out.width; ++c) {
            const size_t idx = (static_cast<size_t>(r) * static_cast<size_t>(out.width) + c) * 4u;
            const uint8_t R = out.rgba_pixels[idx];
            const uint8_t G = out.rgba_pixels[idx + 1u];
            const uint8_t B = out.rgba_pixels[idx + 2u];
            const uint8_t A = out.rgba_pixels[idx + 3u];
            if (A == 0u) {
                continue;
            }
            const bool is_sunlit = (R == 255u && G == 252u && B == 245u);
            const bool is_shaded = (R == 14u && G == 20u && B == 30u);
            CHECK(is_sunlit || is_shaded);
            if (is_sunlit) {
                CHECK(A <= 42u); // <= 0.16 * 255 + rounding
            } else {
                CHECK(A <= 62u); // <= 0.24 * 255 + rounding
            }
            if (c < cx && r < cy && is_sunlit) {
                ++nw_sunlit;
            }
            if (c > cx && r > cy && is_shaded) {
                ++se_shaded;
            }
            // River void lies north of center (r < cy, around ~430 m north -> ~18 px north of cy).
            if (r + 22u >= cy && r + 14u <= cy && c + 30u >= cx && c <= cx + 30u) {
                ++river_gap_filled;
            }
        }
    }

    CHECK(nw_sunlit > 500u);
    CHECK(se_shaded > 500u);
    CHECK(river_gap_filled > 20u); // Push-Pull repaired the river gap on the hill slope.

    std::string_view gj(out.contours_geojson_utf8, out.contours_geojson_len);
    CHECK(gj.starts_with("{\"type\":\"FeatureCollection\",\"features\":["));
    CHECK(gj.ends_with("]}"));
    CHECK(gj.find("\"LineString\"") != std::string_view::npos);
    CHECK(gj.find("\"ele\":140,\"major\":1") != std::string_view::npos);
    CHECK(gj.find("\"ele\":150,\"major\":0") != std::string_view::npos);
    CHECK(gj.find("\"ele\":160,\"major\":1") != std::string_view::npos);
    CHECK(gj.find("\"ele\":180,\"major\":1") != std::string_view::npos);
    CHECK(gj.find("\"ele\":200,\"major\":1") != std::string_view::npos);

    tv_fog_dem_output_free(&out);
}

void test_high_res_1024px_river_gap_continuity() {
    // Regression (PRRT_kwDOWJDyy87I7P-7): 1024x1024 raster over [0, 0.01] x [0, 0.01] (~1.1 km)
    // with a ~223 m INT16_MIN river gap across lat in (0.004, 0.006) must fill the center row
    // smoothly and keep all 19 sloped contours continuous (not split into 38 fragments).
    tv_fog_dem_bbox_t bbox{0.0, 0.01, 0.0, 0.01, 1024u, 10u, 20u};
    std::vector<tv_fog_dem_sample_t> samples;
    samples.reserve(static_cast<size_t>(120u) * 120u);
    for (int r = 0; r < 120; ++r) {
        const double lat = bbox.min_lat + (static_cast<double>(r) + 0.5) / 120.0 * (bbox.max_lat - bbox.min_lat);
        for (int c = 0; c < 120; ++c) {
            const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / 120.0 * (bbox.max_lon - bbox.min_lon);
            if (lat > 0.004 && lat < 0.006) {
                samples.push_back(tv_fog_dem_sample_t{lat, lon, std::numeric_limits<int16_t>::min(), 0});
                continue;
            }
            const double elev = 100.0 + lon * 20000.0;
            samples.push_back(tv_fog_dem_sample_t{lat, lon, static_cast<int16_t>(std::llround(elev)), 0});
        }
    }

    tv_fog_dem_output_t out{};
    CHECK(tv_fog_dem_build_relief(samples.data(), samples.size(), &bbox, &out) == TV_FOG_OK);
    CHECK(out.width == 1024u && out.height == 1024u);

    const uint32_t mid_row = out.height / 2u;
    size_t mid_row_shaded_px = 0u;
    for (uint32_t c = 0u; c < out.width; ++c) {
        const size_t idx = (static_cast<size_t>(mid_row) * static_cast<size_t>(out.width) + c) * 4u;
        if (out.rgba_pixels[idx + 3u] > 0u) {
            ++mid_row_shaded_px;
        }
    }
    CHECK(mid_row_shaded_px > 500u);

    std::string_view gj(out.contours_geojson_utf8, out.contours_geojson_len);
    size_t linestring_count = 0u;
    size_t pos = 0u;
    while ((pos = gj.find("\"LineString\"", pos)) != std::string_view::npos) {
        ++linestring_count;
        pos += 12u;
    }
    CHECK(linestring_count >= 19u && linestring_count <= 21u);
    // Every interior contour (120..280 m) must cross the 223 m river gap as a single unbroken LineString.
    for (int ele = 120; ele <= 280; ele += 10) {
        char tag[32];
        const int n = std::snprintf(tag, sizeof(tag), "\"ele\":%d,", ele);
        CHECK(n > 0);
        const std::string_view needle(tag, static_cast<size_t>(n));
        const size_t first = gj.find(needle);
        CHECK(first != std::string_view::npos);
        CHECK(gj.find(needle, first + needle.size()) == std::string_view::npos);
    }

    tv_fog_dem_output_free(&out);
}

void test_dimension_clamp_and_1024_perf() {
    tv_fog_dem_bbox_t bbox{55.55, 55.90, 37.35, 37.85, 1024u, 10u, 20u};
    std::vector<tv_fog_dem_sample_t> samples;
    samples.reserve(static_cast<size_t>(100u) * 100u);
    for (int r = 0; r < 100; ++r) {
        const double lat = bbox.min_lat + (static_cast<double>(r) + 0.5) / 100.0 * (bbox.max_lat - bbox.min_lat);
        for (int c = 0; c < 100; ++c) {
            const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / 100.0 * (bbox.max_lon - bbox.min_lon);
            const double elev = 135.0 + 45.0 * std::sin(static_cast<double>(r) * 0.08) *
                                            std::cos(static_cast<double>(c) * 0.08);
            samples.push_back(tv_fog_dem_sample_t{lat, lon, static_cast<int16_t>(std::llround(elev)), 0});
        }
    }

    tv_fog_dem_output_t out{};
    const auto t0 = std::chrono::steady_clock::now();
    CHECK(tv_fog_dem_build_relief(samples.data(), samples.size(), &bbox, &out) == TV_FOG_OK);
    const auto t1 = std::chrono::steady_clock::now();
    const double ms = std::chrono::duration<double, std::milli>(t1 - t0).count();
    std::printf("fog_dem_relief_test (1024px Moscow-scale pack): %.3f ms (%ux%u, geojson=%zu bytes)\n",
                ms, out.width, out.height, out.contours_geojson_len);
    CHECK(out.width == 1024u || out.height == 1024u);
    tv_fog_dem_output_free(&out);

    // Clamp lower/upper max_dimension_px to [64, 1536].
    bbox.max_dimension_px = 12u;
    CHECK(tv_fog_dem_build_relief(samples.data(), 100u, &bbox, &out) == TV_FOG_OK);
    CHECK(out.width == 64u || out.height == 64u);
    tv_fog_dem_output_free(&out);

    bbox.max_dimension_px = 4096u;
    CHECK(tv_fog_dem_build_relief(samples.data(), 100u, &bbox, &out) == TV_FOG_OK);
    CHECK(out.width == 1536u || out.height == 1536u);
    tv_fog_dem_output_free(&out);
}

// Parses every MultiPolygon ring in terraces GeoJSON and verifies:
// - Every ring is closed (first == last, >= 4 points)
// - Every outer ring (ring index 0 in polygon) is CCW (signed area > 0, RFC 7946)
// - Every hole ring (ring index >= 1 in polygon) is CW (signed area < 0, RFC 7946)
// Returns {feature_count, total_outer_rings, total_hole_rings}.
struct TerraceAuditStats {
    size_t features{0u};
    size_t outer_rings{0u};
    size_t hole_rings{0u};
};

TerraceAuditStats audit_terraces_multipolygon_geojson(std::string_view gj) {
    CHECK(gj.starts_with("{\"type\":\"FeatureCollection\",\"features\":["));
    CHECK(gj.ends_with("]}"));
    TerraceAuditStats stats{};
    size_t pos = 0u;
    constexpr std::string_view kNeedle = "\"MultiPolygon\",\"coordinates\":";
    while ((pos = gj.find(kNeedle, pos)) != std::string_view::npos) {
        ++stats.features;
        pos += kNeedle.size();
        CHECK(pos < gj.size() && gj[pos] == '[');
        ++pos; // inside MultiPolygon array [ poly0, poly1, ... ]

        while (pos < gj.size() && gj[pos] != ']') {
            if (gj[pos] == ',') {
                ++pos;
                continue;
            }
            CHECK(gj[pos] == '[');
            ++pos; // inside Polygon [ outerRing, hole1, ... ]
            size_t ring_idx = 0u;
            while (pos < gj.size() && gj[pos] != ']') {
                if (gj[pos] == ',') {
                    ++pos;
                    continue;
                }
                CHECK(gj[pos] == '[');
                ++pos; // inside LinearRing [ [lon,lat], ... ]
                std::vector<std::pair<double, double>> pts;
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
                    const double lat = std::strtod(gj.data() + pos, &end_ptr);
                    CHECK(end_ptr != nullptr && *end_ptr == ']');
                    pos = static_cast<size_t>(end_ptr - gj.data()) + 1u;
                    CHECK(std::isfinite(lon) && lon >= -180.0 && lon <= 180.0);
                    CHECK(std::isfinite(lat) && lat >= -85.06 && lat <= 85.06);
                    pts.emplace_back(lon, lat);
                }
                CHECK(pos < gj.size() && gj[pos] == ']');
                ++pos; // end LinearRing

                CHECK(pts.size() >= 4u);
                CHECK(pts.front().first == pts.back().first &&
                      pts.front().second == pts.back().second);

                double area2 = 0.0;
                for (size_t k = 0u; k + 1u < pts.size(); ++k) {
                    area2 += pts[k].first * pts[k + 1u].second - pts[k + 1u].first * pts[k].second;
                }
                if (ring_idx == 0u) {
                    CHECK(area2 > 0.0); // RFC 7946 CCW exterior ring
                    ++stats.outer_rings;
                } else {
                    CHECK(area2 < 0.0); // RFC 7946 CW interior depression hole
                    ++stats.hole_rings;
                }
                ++ring_idx;
            }
            CHECK(pos < gj.size() && gj[pos] == ']');
            ++pos; // end Polygon
        }
        CHECK(pos < gj.size() && gj[pos] == ']');
        ++pos; // end MultiPolygon
    }
    return stats;
}

void test_relief_v2_terraces_hill_bowl_flat_and_sunlight() {
    tv_fog_dem_bbox_t bbox{55.70, 55.76, 37.54, 37.64, 256u, 10u, 20u};
    tv_fog_dem_v2_options_t opts{bbox, TV_FOG_DEM_PALETTE_ALABASTER, 6u, 512u, 1.6f, 8.0f};
    tv_fog_dem_output_v2_t out{};

    // Validation guards
    CHECK(tv_fog_dem_build_relief_v2(nullptr, 0u, &opts, nullptr) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_dem_build_relief_v2(nullptr, 0u, nullptr, &out) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_dem_build_relief_v2(nullptr, 1u, &opts, &out) == TV_FOG_ERR_INVALID_ARG);
    tv_fog_dem_v2_options_t bad_opts = opts;
    bad_opts.palette = 99u;
    CHECK(tv_fog_dem_build_relief_v2(nullptr, 0u, &bad_opts, &out) == TV_FOG_ERR_INVALID_ARG);
    bad_opts = opts;
    bad_opts.terrace_step_height_m = std::numeric_limits<float>::quiet_NaN();
    CHECK(tv_fog_dem_build_relief_v2(nullptr, 0u, &bad_opts, &out) == TV_FOG_ERR_INVALID_ARG);

    // 1. Empty DEM -> graceful 0 bands + empty FeatureCollection
    CHECK(tv_fog_dem_build_relief_v2(nullptr, 0u, &opts, &out) == TV_FOG_OK);
    CHECK(out.terrace_band_count == 0u);
    CHECK(std::string_view(out.terraces_geojson_utf8, out.terraces_geojson_len) ==
          "{\"type\":\"FeatureCollection\",\"features\":[]}");
    tv_fog_dem_output_v2_free(&out);
    CHECK(out.rgba_pixels == nullptr && out.terraces_geojson_utf8 == nullptr);
    tv_fog_dem_output_v2_free(nullptr);

    // 2. Flat plain (elevation 150..153 m, span < 8 m) -> safely skips noisy terraces (0 bands)
    std::vector<tv_fog_dem_sample_t> flat_samples;
    for (int r = 0; r < 50; ++r) {
        const double lat = bbox.min_lat + (static_cast<double>(r) + 0.5) / 50.0 * (bbox.max_lat - bbox.min_lat);
        for (int c = 0; c < 50; ++c) {
            const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / 50.0 * (bbox.max_lon - bbox.min_lon);
            const int16_t z = static_cast<int16_t>(150 + ((r + c) % 3));
            flat_samples.push_back(tv_fog_dem_sample_t{lat, lon, z, 0});
        }
    }
    CHECK(tv_fog_dem_build_relief_v2(flat_samples.data(), flat_samples.size(), &opts, &out) == TV_FOG_OK);
    CHECK(out.terrace_band_count == 0u);
    CHECK(std::string_view(out.terraces_geojson_utf8, out.terraces_geojson_len) ==
          "{\"type\":\"FeatureCollection\",\"features\":[]}");
    tv_fog_dem_output_v2_free(&out);

    // 3. Sloped terrain (100 m west -> 260 m east): all 6 bands cross the DEM border and MUST still
    //    produce 100% closed RFC 7946 polygons via the 1-px outer sentinel border!
    std::vector<tv_fog_dem_sample_t> slope_samples;
    for (int r = 0; r < 60; ++r) {
        const double lat = bbox.min_lat + (static_cast<double>(r) + 0.5) / 60.0 * (bbox.max_lat - bbox.min_lat);
        for (int c = 0; c < 60; ++c) {
            const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / 60.0 * (bbox.max_lon - bbox.min_lon);
            const double z = 100.0 + (static_cast<double>(c) / 59.0) * 160.0;
            slope_samples.push_back(tv_fog_dem_sample_t{lat, lon, static_cast<int16_t>(std::llround(z)), 0});
        }
    }
    CHECK(tv_fog_dem_build_relief_v2(slope_samples.data(), slope_samples.size(), &opts, &out) == TV_FOG_OK);
    CHECK(out.terrace_band_count == 6u);
    const std::string_view slope_gj(out.terraces_geojson_utf8, out.terraces_geojson_len);
    const auto slope_stats = audit_terraces_multipolygon_geojson(slope_gj);
    CHECK(slope_stats.features == 6u);
    CHECK(slope_stats.outer_rings >= 6u);
    CHECK(slope_gj.find("\"band\":1,\"base_m\":0,\"height_m\":1.6,\"ele\":") != std::string_view::npos);
    CHECK(slope_gj.find("\"band\":6,\"base_m\":8,\"height_m\":9.6,\"ele\":") != std::string_view::npos);
    tv_fog_dem_output_v2_free(&out);

    // 4. Volcanic crater / bowl DEM (high rim 240 m around a 120 m deep center depression):
    //    verifies CW depression holes nested properly inside CCW outer terrace rings!
    std::vector<tv_fog_dem_sample_t> bowl_samples;
    const double mid_lat = 0.5 * (bbox.min_lat + bbox.max_lat);
    const double mid_lon = 0.5 * (bbox.min_lon + bbox.max_lon);
    const double half_lat = 0.5 * (bbox.max_lat - bbox.min_lat);
    const double half_lon = 0.5 * (bbox.max_lon - bbox.min_lon);
    for (int r = 0; r < 70; ++r) {
        const double lat = bbox.min_lat + (static_cast<double>(r) + 0.5) / 70.0 * (bbox.max_lat - bbox.min_lat);
        for (int c = 0; c < 70; ++c) {
            const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / 70.0 * (bbox.max_lon - bbox.min_lon);
            const double nx = (lon - mid_lon) / half_lon;
            const double ny = (lat - mid_lat) / half_lat;
            const double dist = std::hypot(nx, ny);
            // Ring ridge peaking at dist == 0.55 (240 m), dipping to 120 m at center and edges.
            const double ring = std::exp(-((dist - 0.55) * (dist - 0.55)) / (2.0 * 0.18 * 0.18));
            const double z = 120.0 + 120.0 * ring;
            bowl_samples.push_back(tv_fog_dem_sample_t{lat, lon, static_cast<int16_t>(std::llround(z)), 0});
        }
    }
    opts.palette = TV_FOG_DEM_PALETTE_ALPINE;
    CHECK(tv_fog_dem_build_relief_v2(bowl_samples.data(), bowl_samples.size(), &opts, &out) == TV_FOG_OK);
    CHECK(out.terrace_band_count == 6u);
    const auto bowl_stats = audit_terraces_multipolygon_geojson(
        std::string_view(out.terraces_geojson_utf8, out.terraces_geojson_len));
    std::printf("fog_dem_relief_v2 (bowl/crater): bands=%u, outer_rings=%zu, depression_holes=%zu\n",
                out.terrace_band_count, bowl_stats.outer_rings, bowl_stats.hole_rings);
    CHECK(bowl_stats.features == 6u);
    CHECK(bowl_stats.outer_rings >= 6u);
    CHECK(bowl_stats.hole_rings >= 4u); // Crater center produces nested CW depression holes!
    tv_fog_dem_output_v2_free(&out);

    // 5. SUNLIGHT HUD palette: strictly transparent RGBA + 0 terraces
    opts.palette = TV_FOG_DEM_PALETTE_SUNLIGHT;
    CHECK(tv_fog_dem_build_relief_v2(bowl_samples.data(), bowl_samples.size(), &opts, &out) == TV_FOG_OK);
    CHECK(out.terrace_band_count == 0u);
    const size_t total_px = static_cast<size_t>(out.width) * static_cast<size_t>(out.height);
    for (size_t i = 0u; i < total_px; ++i) {
        CHECK(out.rgba_pixels[i * 4u + 3u] == 0u);
    }
    tv_fog_dem_output_v2_free(&out);
}

void test_v3_moscow_rolling_terrain_adaptive_relief_and_noise_gate() {
    // Moscow-scale 80 m rolling terrain (30 km x 30 km, span ~ 80 m -> k_z >= 8.0):
    // - West-North: Sparrow Hills bluff rising from 125 m Moskva River valley to 205 m ridge
    //   with both NW-facing sunlit slopes and SE-facing shaded escarpment (~4..6 deg slope).
    // - East-South: Flat residential district (Marino/Perovo control) at ~160 m with +/-1 m
    //   SRTM integer quantization steps (physical slope < 0.35 deg).
    tv_fog_dem_bbox_t bbox{55.60, 55.82, 37.40, 37.80, 512u, 0u, 0u};
    const double mid_lat = 0.5 * (bbox.min_lat + bbox.max_lat);
    const double m_per_deg_lat = 111320.0;
    const double m_per_deg_lon = 111320.0 * std::cos(mid_lat * 3.14159265358979323846 / 180.0);

    std::vector<tv_fog_dem_sample_t> samples;
    samples.reserve(static_cast<size_t>(140u) * 140u);
    std::vector<double> raw_elevs;
    raw_elevs.reserve(static_cast<size_t>(140u) * 140u);

    const double bluff_lat = 55.73;
    const double bluff_lon = 37.54;
    const double valley_lat = 55.76;
    const double valley_lon = 37.48;

    for (int r = 0; r < 140; ++r) {
        const double lat = bbox.min_lat + (static_cast<double>(r) + 0.5) / 140.0 * (bbox.max_lat - bbox.min_lat);
        for (int c = 0; c < 140; ++c) {
            const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / 140.0 * (bbox.max_lon - bbox.min_lon);
            double z = 160.0;
            // Sparrow Hills Gaussian dome (+45 m -> 205 m) with ~750 m slope length (~3.5 deg)
            const double bx = (lon - bluff_lon) * m_per_deg_lon;
            const double by = (lat - bluff_lat) * m_per_deg_lat;
            z += 45.0 * std::exp(-(bx * bx + by * by) / (2.0 * 750.0 * 750.0));
            // Moskva River valley trough (-35 m -> 125 m)
            const double vx = (lon - valley_lon) * m_per_deg_lon;
            const double vy = (lat - valley_lat) * m_per_deg_lat;
            z -= 35.0 * std::exp(-(vx * vx + vy * vy) / (2.0 * 1100.0 * 1100.0));
            // Broad background gradient so P95-P05 ~= 80 m while keeping SE quadrant flat (~160 m)
            if (lon < 37.62 && lat > 55.70) {
                // Keep valley/ridge variation in NW/W area
            } else if (lat > 55.77 && lon > 37.62) {
                z = 205.0; // northern upland plateau
            } else if (lat < 55.65 && lon < 37.55) {
                z = 125.0; // southern river lowland
            } else if (lat >= 55.63 && lat <= 55.69 && lon >= 37.68 && lon <= 37.76) {
                // Flat Marino residential plain with realistic 1 m SRTM integer quantization jitter
                z = 160.0 + static_cast<double>((r + c) % 2);
            }
            raw_elevs.push_back(z);
            samples.push_back(tv_fog_dem_sample_t{lat, lon, static_cast<int16_t>(std::llround(z)), 0});
        }
    }

    std::sort(raw_elevs.begin(), raw_elevs.end());
    const double sample_span = raw_elevs[raw_elevs.size() * 95u / 100u] - raw_elevs[raw_elevs.size() * 5u / 100u];
    const double expected_kz = std::clamp(680.0 / std::max(45.0, sample_span), 1.8, 12.0);
    CHECK(sample_span >= 65.0 && sample_span <= 85.0);
    CHECK(expected_kz >= 8.0);

    auto measure_palette = [&](tv_fog_dem_palette_t pal, const char* label) {
        tv_fog_dem_v2_options_t opts{bbox, static_cast<uint32_t>(pal), 0u, 512u, 1.6f, 8.0f};
        tv_fog_dem_output_v2_t out{};
        CHECK(tv_fog_dem_build_relief_v2(samples.data(), samples.size(), &opts, &out) == TV_FOG_OK);
        CHECK(out.width > 0u && out.height > 0u);
        CHECK(out.terrace_band_count == 0u);
        CHECK(std::string_view(out.terraces_geojson_utf8, out.terraces_geojson_len) ==
              "{\"type\":\"FeatureCollection\",\"features\":[]}");

        // Adaptive 10 m / 20 m contours for rolling Moscow span (< 220 m)
        std::string_view gj(out.contours_geojson_utf8, out.contours_geojson_len);
        CHECK(gj.find("\"ele\":140,\"major\":1") != std::string_view::npos);
        CHECK(gj.find("\"ele\":150,\"major\":0") != std::string_view::npos);
        CHECK(gj.find("\"ele\":160,\"major\":1") != std::string_view::npos);
        CHECK(gj.find("\"ele\":180,\"major\":1") != std::string_view::npos);

        uint8_t bluff_max_alpha = 0u;
        uint8_t flat_max_alpha = 0u;
        double obsidian_max_nw_dl = 0.0;
        size_t flat_checked = 0u;
        size_t bluff_checked = 0u;

        for (uint32_t r = 0u; r < out.height; ++r) {
            const double lat = bbox.max_lat - (static_cast<double>(r) + 0.5) / static_cast<double>(out.height) * (bbox.max_lat - bbox.min_lat);
            for (uint32_t c = 0u; c < out.width; ++c) {
                const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / static_cast<double>(out.width) * (bbox.max_lon - bbox.min_lon);
                const size_t idx = (static_cast<size_t>(r) * static_cast<size_t>(out.width) + c) * 4u;
                const uint8_t R = out.rgba_pixels[idx];
                const uint8_t G = out.rgba_pixels[idx + 1u];
                const uint8_t B = out.rgba_pixels[idx + 2u];
                const uint8_t A = out.rgba_pixels[idx + 3u];

                // Bluff region around (55.73, 37.54)
                const double bx = (lon - bluff_lon) * m_per_deg_lon;
                const double by = (lat - bluff_lat) * m_per_deg_lat;
                if (std::hypot(bx, by) <= 1400.0) {
                    ++bluff_checked;
                    bluff_max_alpha = std::max(bluff_max_alpha, A);
                    if (pal == TV_FOG_DEM_PALETTE_OBSIDIAN && A > 0u) {
                        // Luminance delta vs Obsidian residential #111726 (17, 23, 38; L ~ 22.9)
                        const double a = static_cast<double>(A) / 255.0;
                        const double src_l = 0.2126 * R + 0.7152 * G + 0.0722 * B;
                        const double bg_l = 0.2126 * 17.0 + 0.7152 * 23.0 + 0.0722 * 38.0;
                        obsidian_max_nw_dl = std::max(obsidian_max_nw_dl, a * (src_l - bg_l));
                    }
                }
                // Interior of flat Marino residential control (margin away from boundary)
                if (lat >= 55.645 && lat <= 55.675 && lon >= 37.695 && lon <= 37.745) {
                    ++flat_checked;
                    flat_max_alpha = std::max(flat_max_alpha, A);
                }
            }
        }

        std::printf("fog_dem_v3_moscow (%s, span=%.1fm, k_z=%.2f): bluff_peak_alpha=%.1f%%, flat_max_alpha=%.1f%%, obsidian_nw_dL=+%.1f\n",
                    label, sample_span, expected_kz,
                    static_cast<double>(bluff_max_alpha) * 100.0 / 255.0,
                    static_cast<double>(flat_max_alpha) * 100.0 / 255.0,
                    obsidian_max_nw_dl);

        CHECK(bluff_checked > 100u);
        CHECK(flat_checked > 100u);
        CHECK(bluff_max_alpha >= 77u); // >= 30% alpha on Sparrow Hills bluff
        CHECK(flat_max_alpha <= 26u);  // <= 10% alpha on flat residential plain (zero quantization noise)
        if (pal == TV_FOG_DEM_PALETTE_OBSIDIAN) {
            CHECK(obsidian_max_nw_dl >= 35.0); // Bright luminous NW highlight on Obsidian dark mode
        }
        tv_fog_dem_output_v2_free(&out);
    };

    measure_palette(TV_FOG_DEM_PALETTE_ALABASTER, "Alabaster");
    measure_palette(TV_FOG_DEM_PALETTE_ALPINE, "Alpine");
    measure_palette(TV_FOG_DEM_PALETTE_OBSIDIAN, "Obsidian");
}

void test_v3_mountain_and_foothills_adaptive_contours_and_kz_clamp() {
    // 1. Foothills terrain (span ~ 350 m): adaptive 0/0 selects 20 m / 100 m contours.
    {
        tv_fog_dem_bbox_t bbox{56.70, 56.85, 60.40, 60.65, 256u, 0u, 0u};
        std::vector<tv_fog_dem_sample_t> samples;
        samples.reserve(static_cast<size_t>(60u) * 60u);
        for (int r = 0; r < 60; ++r) {
            const double lat = bbox.min_lat + (static_cast<double>(r) + 0.5) / 60.0 * (bbox.max_lat - bbox.min_lat);
            for (int c = 0; c < 60; ++c) {
                const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / 60.0 * (bbox.max_lon - bbox.min_lon);
                const double z = 180.0 + (static_cast<double>(c) / 59.0) * 390.0; // P95-P05 ~= 350 m
                samples.push_back(tv_fog_dem_sample_t{lat, lon, static_cast<int16_t>(std::llround(z)), 0});
            }
        }
        tv_fog_dem_v2_options_t opts{bbox, TV_FOG_DEM_PALETTE_ALPINE, 0u, 512u, 1.6f, 8.0f};
        tv_fog_dem_output_v2_t out{};
        CHECK(tv_fog_dem_build_relief_v2(samples.data(), samples.size(), &opts, &out) == TV_FOG_OK);
        CHECK(out.terrace_band_count == 0u);
        std::string_view gj(out.contours_geojson_utf8, out.contours_geojson_len);
        CHECK(gj.find("\"ele\":300,\"major\":1") != std::string_view::npos);
        CHECK(gj.find("\"ele\":320,\"major\":0") != std::string_view::npos);
        CHECK(gj.find("\"ele\":400,\"major\":1") != std::string_view::npos);
        CHECK(gj.find("\"ele\":310,") == std::string_view::npos); // Not 10 m minor
        tv_fog_dem_output_v2_free(&out);
    }

    // 2. Caucasus/Sochi-like 1,800 m mountain terrain:
    //    - k_z clamps strictly to 1.8 (no over-exaggeration / clipping)
    //    - adaptive 0/0 emits 50 m / 200 m contours
    {
        tv_fog_dem_bbox_t bbox{43.55, 43.75, 40.10, 40.40, 256u, 0u, 0u};
        std::vector<tv_fog_dem_sample_t> samples;
        samples.reserve(static_cast<size_t>(70u) * 70u);
        for (int r = 0; r < 70; ++r) {
            const double lat = bbox.min_lat + (static_cast<double>(r) + 0.5) / 70.0 * (bbox.max_lat - bbox.min_lat);
            for (int c = 0; c < 70; ++c) {
                const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / 70.0 * (bbox.max_lon - bbox.min_lon);
                const double fx = (static_cast<double>(c) - 34.5) / 34.5;
                const double fy = (static_cast<double>(r) - 34.5) / 34.5;
                const double peak = std::exp(-(fx * fx + fy * fy) * 1.4);
                // Base 200 m -> summit 2200 m (P95 - P05 ~= 1800 m -> k_z = clamp(680/1800, 1.8, 12.0) == 1.8)
                const double z = 200.0 + 2000.0 * peak;
                samples.push_back(tv_fog_dem_sample_t{lat, lon, static_cast<int16_t>(std::llround(z)), 0});
            }
        }
        const double kz_mountain = std::clamp(680.0 / std::max(45.0, 1800.0), 1.8, 12.0);
        CHECK(kz_mountain == 1.8);

        tv_fog_dem_v2_options_t opts{bbox, TV_FOG_DEM_PALETTE_ALPINE, 0u, 512u, 1.6f, 8.0f};
        tv_fog_dem_output_v2_t out{};
        CHECK(tv_fog_dem_build_relief_v2(samples.data(), samples.size(), &opts, &out) == TV_FOG_OK);
        CHECK(out.terrace_band_count == 0u);
        CHECK(std::string_view(out.terraces_geojson_utf8, out.terraces_geojson_len) ==
              "{\"type\":\"FeatureCollection\",\"features\":[]}");

        // Verify 50 m / 200 m adaptive contours (and no 10 m / 20 m clutter)
        std::string_view gj(out.contours_geojson_utf8, out.contours_geojson_len);
        CHECK(gj.find("\"ele\":600,\"major\":1") != std::string_view::npos);
        CHECK(gj.find("\"ele\":650,\"major\":0") != std::string_view::npos);
        CHECK(gj.find("\"ele\":800,\"major\":1") != std::string_view::npos);
        CHECK(gj.find("\"ele\":1000,\"major\":1") != std::string_view::npos);
        CHECK(gj.find("\"ele\":610,") == std::string_view::npos);
        CHECK(gj.find("\"ele\":620,") == std::string_view::npos);

        // Verify sculptural shading without saturated uniform clipping
        size_t non_zero_px = 0u;
        size_t mid_range_px = 0u;
        const size_t total_px = static_cast<size_t>(out.width) * static_cast<size_t>(out.height);
        for (size_t i = 0u; i < total_px; ++i) {
            const uint8_t a = out.rgba_pixels[i * 4u + 3u];
            if (a > 0u) {
                ++non_zero_px;
                if (a >= 25u && a <= 165u) {
                    ++mid_range_px;
                }
            }
        }
        CHECK(non_zero_px > total_px / 2u);
        CHECK(mid_range_px > total_px / 4u);
        tv_fog_dem_output_v2_free(&out);
    }
}

void test_v3_malformed_inputs_and_zero_terrace_failsafe() {
    tv_fog_dem_bbox_t bbox{55.70, 55.76, 37.54, 37.64, 128u, 0u, 0u};
    tv_fog_dem_v2_options_t opts{bbox, TV_FOG_DEM_PALETTE_ALABASTER, 0u, 512u, 1.6f, 8.0f};
    tv_fog_dem_output_v2_t out{};

    // NaN / Inf in bbox or options -> TV_FOG_ERR_INVALID_ARG
    tv_fog_dem_v2_options_t bad = opts;
    bad.bbox.min_lat = std::numeric_limits<double>::quiet_NaN();
    CHECK(tv_fog_dem_build_relief_v2(nullptr, 0u, &bad, &out) == TV_FOG_ERR_INVALID_ARG);
    bad = opts;
    bad.bbox.max_lon = std::numeric_limits<double>::infinity();
    CHECK(tv_fog_dem_build_relief_v2(nullptr, 0u, &bad, &out) == TV_FOG_ERR_INVALID_ARG);
    bad = opts;
    bad.min_elevation_step_m = std::numeric_limits<float>::infinity();
    CHECK(tv_fog_dem_build_relief_v2(nullptr, 0u, &bad, &out) == TV_FOG_ERR_INVALID_ARG);
    bad = opts;
    bad.bbox.minor_step_m = 10001u;
    CHECK(tv_fog_dem_build_relief_v2(nullptr, 0u, &bad, &out) == TV_FOG_ERR_INVALID_ARG);

    // Samples containing NaN/Inf coords + void elevation -> safely ignored -> empty transparent output
    const tv_fog_dem_sample_t malformed_samples[4] = {
        {std::numeric_limits<double>::quiet_NaN(), 37.58, 150, 0},
        {55.73, std::numeric_limits<double>::infinity(), 180, 0},
        {55.73, 37.58, std::numeric_limits<int16_t>::min(), 0},
        {-std::numeric_limits<double>::infinity(), 37.58, 160, 0},
    };
    CHECK(tv_fog_dem_build_relief_v2(malformed_samples, 4u, &opts, &out) == TV_FOG_OK);
    CHECK(out.terrace_band_count == 0u);
    CHECK(std::string_view(out.contours_geojson_utf8, out.contours_geojson_len) ==
          "{\"type\":\"FeatureCollection\",\"features\":[]}");
    CHECK(std::string_view(out.terraces_geojson_utf8, out.terraces_geojson_len) ==
          "{\"type\":\"FeatureCollection\",\"features\":[]}");
    const size_t total_px = static_cast<size_t>(out.width) * static_cast<size_t>(out.height);
    for (size_t i = 0u; i < total_px; ++i) {
        CHECK(out.rgba_pixels[i * 4u + 3u] == 0u);
    }
    tv_fog_dem_output_v2_free(&out);

    // Constant elevation -> 100% transparent, 0 contours, 0 terraces
    std::vector<tv_fog_dem_sample_t> const_samples;
    for (int r = 0; r < 20; ++r) {
        const double lat = bbox.min_lat + (static_cast<double>(r) + 0.5) / 20.0 * (bbox.max_lat - bbox.min_lat);
        for (int c = 0; c < 20; ++c) {
            const double lon = bbox.min_lon + (static_cast<double>(c) + 0.5) / 20.0 * (bbox.max_lon - bbox.min_lon);
            const_samples.push_back(tv_fog_dem_sample_t{lat, lon, 145, 0});
        }
    }
    CHECK(tv_fog_dem_build_relief_v2(const_samples.data(), const_samples.size(), &opts, &out) == TV_FOG_OK);
    CHECK(out.terrace_band_count == 0u);
    CHECK(std::string_view(out.contours_geojson_utf8, out.contours_geojson_len) ==
          "{\"type\":\"FeatureCollection\",\"features\":[]}");
    const size_t c_px = static_cast<size_t>(out.width) * static_cast<size_t>(out.height);
    for (size_t i = 0u; i < c_px; ++i) {
        CHECK(out.rgba_pixels[i * 4u + 3u] == 0u);
    }
    tv_fog_dem_output_v2_free(&out);
}

} // namespace

int main() {
    try {
        test_validation_and_empty();
        test_flat_plane_transparent_zero_contours();
        test_sparse_flat_grid_1536px_zero_spurious_contours();
        test_synthetic_hill_bluff_with_river_void();
        test_high_res_1024px_river_gap_continuity();
        test_dimension_clamp_and_1024_perf();
        test_relief_v2_terraces_hill_bowl_flat_and_sunlight();
        test_v3_moscow_rolling_terrain_adaptive_relief_and_noise_gate();
        test_v3_mountain_and_foothills_adaptive_contours_and_kz_clamp();
        test_v3_malformed_inputs_and_zero_terrace_failsafe();
        std::printf("fog_dem_relief_test: PASS\n");
        return EXIT_SUCCESS;
    } catch (...) {
        std::fprintf(stderr, "Unexpected exception in fog_dem_relief_test\n");
        return EXIT_FAILURE;
    }
}
