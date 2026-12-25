#include "tv_fog_core.h"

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

} // namespace

int main() {
    try {
        test_validation_and_empty();
        test_flat_plane_transparent_zero_contours();
        test_sparse_flat_grid_1536px_zero_spurious_contours();
        test_synthetic_hill_bluff_with_river_void();
        test_high_res_1024px_river_gap_continuity();
        test_dimension_clamp_and_1024_perf();
        std::printf("fog_dem_relief_test: PASS\n");
        return EXIT_SUCCESS;
    } catch (...) {
        std::fprintf(stderr, "Unexpected exception in fog_dem_relief_test\n");
        return EXIT_FAILURE;
    }
}
