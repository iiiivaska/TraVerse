#include "tv_rec_core.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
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

#define CHECK(expr) do { if (!(expr)) { std::fprintf(stderr, "%s failed\n", #expr); std::abort(); } } while(false)

int main() {
    try {
    const double locations[][2] = {{55.7539, 37.6208}, {55.7298, 37.6014}, {55.7103, 37.5428}};
    uint64_t cell = 0, parent = 0, expected = 0;
    for (const auto& loc : locations) {
        CHECK(tv_rec_lat_lng_to_cell(loc[0], loc[1], 10, &cell) == TV_REC_OK);
        double lat, lon;
        CHECK(tv_rec_cell_to_lat_lng(cell, &lat, &lon) == TV_REC_OK);
        CHECK(std::hypot(lat-loc[0], (lon-loc[1])*std::cos(lat*0.017453293))*111320 < 70);
        for (int res : {6, 7}) {
            CHECK(tv_rec_cell_to_parent(cell, res, &parent) == TV_REC_OK);
            CHECK(tv_rec_lat_lng_to_cell(lat, lon, res, &expected) == TV_REC_OK);
            CHECK(parent == expected);
        }
    }
    CHECK(tv_rec_lat_lng_to_cell(NAN, 1, 10, &cell) == TV_REC_ERR_INVALID_ARG);
    CHECK(tv_rec_lat_lng_to_cell(0, INFINITY, 10, &cell) == TV_REC_ERR_INVALID_ARG);
    CHECK(tv_rec_cell_to_parent(0, 0, &parent) == TV_REC_ERR_INVALID_ARG);
    CHECK(tv_rec_cell_to_parent(cell, 11, &parent) == TV_REC_ERR_INVALID_ARG);
    tv_rec_gps_fix_t fixes[3]{};
    fixes[0].lat_deg = fixes[1].lat_deg = fixes[2].lat_deg = 55.7539;
    fixes[0].timestamp_ms = 1000;
    fixes[1].timestamp_ms = 21000;
    fixes[2].timestamp_ms = 22000;
    fixes[0].lon_deg = 37.62;
    fixes[1].lon_deg = 37.623;
    fixes[2].lon_deg = 38;
    uint64_t* cells = nullptr;
    size_t count = 0;
    CHECK(tv_rec_track_to_cells(fixes, 3, 10, &cells, &count) == TV_REC_OK);
    CHECK(count >= 2 && std::is_sorted(cells, cells + count));
    CHECK(std::adjacent_find(cells, cells+count) == cells+count);
    CHECK(tv_rec_lat_lng_to_cell(55.7539, 38, 10, &cell) == TV_REC_OK);
    CHECK(!std::binary_search(cells, cells+count, cell));
    tv_rec_cellset_free(cells);
    fixes[1].timestamp_ms = 9500; // 79 km/h between the same two public landmarks.
    CHECK(tv_rec_track_to_cells(fixes, 2, 10, &cells, &count) == TV_REC_OK);
    CHECK(count == 0 && cells == nullptr);
    fixes[1].horizontal_accuracy_m = 100;
    CHECK(tv_rec_track_to_cells(fixes, 2, 10, &cells, &count) == TV_REC_OK);
    CHECK(count == 1);
    tv_rec_cellset_free(cells);
    fixes[0].timestamp_ms = fixes[1].timestamp_ms = 0;
    fixes[1].horizontal_accuracy_m = 0;
    CHECK(tv_rec_track_to_cells(fixes, 2, 10, &cells, &count) == TV_REC_OK);
    CHECK(count == 2);
    tv_rec_cellset_free(cells);
    fixes[0].lon_deg = 37.6208;
    fixes[1].lat_deg = 55.754587686786145;
    fixes[1].lon_deg = 37.62368118019131;
    fixes[0].timestamp_ms = 1000;
    fixes[1].timestamp_ms = 21000;
    CHECK(tv_rec_track_to_cells(fixes, 2, 10, &cells, &count) == TV_REC_OK);
    const uint64_t expected_path[] = {0x8a11aa7abc87fff, 0x8a11aa7abc8ffff, 0x8a11aa7abca7fff};
    CHECK(count == 3 && std::equal(cells, cells + count, expected_path));
    tv_rec_cellset_free(cells);
    CHECK(tv_rec_track_to_cells(nullptr, 1, 10, &cells, &count) == TV_REC_ERR_INVALID_ARG);
    CHECK(tv_rec_lat_lng_to_cell(91, 0, 10, &cell) == TV_REC_ERR_INVALID_ARG);
    CHECK(tv_rec_lat_lng_to_cell(0, 181, 10, &cell) == TV_REC_ERR_INVALID_ARG);
    CHECK(tv_rec_lat_lng_to_cell(0, 0, 16, &cell) == TV_REC_ERR_INVALID_ARG);
    CHECK(tv_rec_lat_lng_to_cell(0, 0, 10, nullptr) == TV_REC_ERR_INVALID_ARG);

    uint64_t disk[7]{};
    size_t disk_count = 0;
    CHECK(tv_rec_lat_lng_to_cell(55.7539, 37.6208, 10, &cell) == TV_REC_OK);
    CHECK(tv_rec_grid_disk_k1(cell, disk, 7, &disk_count) == TV_REC_OK);
    CHECK(disk_count == 7 && disk[0] == cell);
    CHECK(tv_rec_grid_disk_k1(cell, disk, 6, &disk_count) == TV_REC_ERR_INVALID_ARG);
    CHECK(tv_rec_grid_disk_k1(0, disk, 7, &disk_count) == TV_REC_ERR_INVALID_ARG);

    // Fast 55 km/h track over 35 s: blocked without DEM / flat DEM, unlocked with -5% DEM descent.
    tv_rec_gps_fix_t descent[8]{};
    for (int i = 0; i < 8; ++i) {
        descent[i].timestamp_ms = 1000LL + i * 5000LL;
        descent[i].lat_deg = 55.70 + i * (76.4 / 111195.0);
        descent[i].lon_deg = 37.60;
        descent[i].horizontal_accuracy_m = 4.0f;
    }
    auto flat_dem = [](double, double, void*, double* out) -> int { *out = 150.0; return 1; };
    auto slope_dem = [](double lat, double, void*, double* out) -> int {
        *out = 300.0 - (lat - 55.70) * 111195.0 * 0.05;
        return 1;
    };
    CHECK(tv_rec_track_to_cells_with_elevation(descent, 8, 10, 0, flat_dem, nullptr, &cells, &count) == TV_REC_OK);
    CHECK(count == 0 && cells == nullptr);
    CHECK(tv_rec_track_to_cells_with_elevation(descent, 8, 10, 0, slope_dem, nullptr, &cells, &count) == TV_REC_OK);
    CHECK(count >= 4);
    tv_rec_cellset_free(cells);
    CHECK(tv_rec_track_to_cells_with_elevation(descent, 8, 10, 1, flat_dem, nullptr, &cells, &count) == TV_REC_OK);
    CHECK(count >= 4);
    tv_rec_cellset_free(cells);

    // (NULL, 0) parity between tv_rec_track_to_cells and tv_rec_track_to_cells_with_elevation
    CHECK(tv_rec_track_to_cells(nullptr, 0, 10, &cells, &count) == TV_REC_ERR_INVALID_ARG);
    CHECK(tv_rec_track_to_cells_with_elevation(nullptr, 0, 10, 0, nullptr, nullptr, &cells, &count) == TV_REC_ERR_INVALID_ARG);
    CHECK(tv_rec_track_to_cells(descent, 0, 10, &cells, &count) == TV_REC_OK && count == 0 && cells == nullptr);
    CHECK(tv_rec_track_to_cells_with_elevation(descent, 0, 10, 0, nullptr, nullptr, &cells, &count) == TV_REC_OK && count == 0 && cells == nullptr);

    // Timeless GPX (UNVERIFIED_NO_TIMESTAMP): unlocks only directly observed cells, never interpolates gaps, breaks >300m teleports.
    tv_rec_gps_fix_t timeless[3]{};
    timeless[0].lat_deg = 55.7539; timeless[0].lon_deg = 37.6208;
    timeless[1].lat_deg = 55.754587686786145; timeless[1].lon_deg = 37.62368118019131; // ~196m (3 hexes with gridPath, 2 observed)
    timeless[2].lat_deg = 55.7600; timeless[2].lon_deg = 37.6400; // > 1 km teleport
    CHECK(tv_rec_track_to_cells(timeless, 3, 10, &cells, &count) == TV_REC_OK);
    CHECK(count == 2);
    uint64_t tp_cell = 0;
    CHECK(tv_rec_lat_lng_to_cell(timeless[2].lat_deg, timeless[2].lon_deg, 10, &tp_cell) == TV_REC_OK);
    CHECK(!std::binary_search(cells, cells + count, tp_cell));
    tv_rec_cellset_free(cells);

    // Batch H3 pre-resolver validation, resolution <= 7/8 preservation, invalid cell rejection, parity & 50k speed.
    CHECK(tv_rec_cells_to_fog_inputs_batch(nullptr, 0, nullptr) == TV_REC_OK);
    tv_rec_fog_cell_resolved_t single_out{};
    uint64_t valid_res10 = 0;
    CHECK(tv_rec_lat_lng_to_cell(55.7539, 37.6208, 10, &valid_res10) == TV_REC_OK);
    CHECK(tv_rec_cells_to_fog_inputs_batch(nullptr, 1, &single_out) == TV_REC_ERR_INVALID_ARG);
    CHECK(tv_rec_cells_to_fog_inputs_batch(&valid_res10, 1, nullptr) == TV_REC_ERR_INVALID_ARG);
    const uint64_t invalid_cells[2] = {valid_res10, 0xFFFFFFFFFFFFFFFFULL};
    tv_rec_fog_cell_resolved_t invalid_out[2]{};
    CHECK(tv_rec_cells_to_fog_inputs_batch(invalid_cells, 2, invalid_out) == TV_REC_ERR_INVALID_ARG);
    const uint64_t zero_cell = 0ULL;
    CHECK(tv_rec_cells_to_fog_inputs_batch(&zero_cell, 1, &single_out) == TV_REC_ERR_INVALID_ARG);

    uint64_t res6 = 0, res7 = 0, res8 = 0;
    CHECK(tv_rec_lat_lng_to_cell(55.7539, 37.6208, 6, &res6) == TV_REC_OK);
    CHECK(tv_rec_lat_lng_to_cell(55.7539, 37.6208, 7, &res7) == TV_REC_OK);
    CHECK(tv_rec_lat_lng_to_cell(55.7539, 37.6208, 8, &res8) == TV_REC_OK);
    const uint64_t mixed_res[4] = {res6, res7, res8, valid_res10};
    tv_rec_fog_cell_resolved_t mixed_out[4]{};
    CHECK(tv_rec_cells_to_fog_inputs_batch(mixed_res, 4, mixed_out) == TV_REC_OK);
    CHECK(mixed_out[0].cell_id == res6 && mixed_out[0].res7_parent == res6 && mixed_out[0].res8_parent == res6);
    CHECK(mixed_out[1].cell_id == res7 && mixed_out[1].res7_parent == res7 && mixed_out[1].res8_parent == res7);
    uint64_t expected_p7_from_res8 = 0;
    CHECK(tv_rec_cell_to_parent(res8, 7, &expected_p7_from_res8) == TV_REC_OK);
    CHECK(mixed_out[2].cell_id == res8 && mixed_out[2].res7_parent == expected_p7_from_res8 &&
          mixed_out[2].res8_parent == res8);
    double expected_lat = 0.0, expected_lon = 0.0;
    uint64_t expected_p7 = 0, expected_p8 = 0;
    CHECK(tv_rec_cell_to_lat_lng(valid_res10, &expected_lat, &expected_lon) == TV_REC_OK);
    CHECK(tv_rec_cell_to_parent(valid_res10, 7, &expected_p7) == TV_REC_OK);
    CHECK(tv_rec_cell_to_parent(valid_res10, 8, &expected_p8) == TV_REC_OK);
    CHECK(mixed_out[3].cell_id == valid_res10 &&
          mixed_out[3].res7_parent == expected_p7 &&
          mixed_out[3].res8_parent == expected_p8 &&
          mixed_out[3].center_lat == expected_lat &&
          mixed_out[3].center_lon == expected_lon);

    // 50,000 Res 10 H3 cells batch benchmark & exact parity check.
    constexpr size_t kBatchCount = 50000u;
    std::vector<uint64_t> batch_ids;
    batch_ids.reserve(kBatchCount);
    for (int gy = 0; gy < 250 && batch_ids.size() < kBatchCount; ++gy) {
        for (int gx = 0; gx < 200 && batch_ids.size() < kBatchCount; ++gx) {
            uint64_t c = 0;
            const double lat = 55.55 + static_cast<double>(gy) * 0.0014;
            const double lon = 37.35 + static_cast<double>(gx) * 0.0024;
            CHECK(tv_rec_lat_lng_to_cell(lat, lon, 10, &c) == TV_REC_OK);
            batch_ids.push_back(c);
        }
    }
    std::vector<tv_rec_fog_cell_resolved_t> batch_out(kBatchCount);
    // Warm up caches once before timing.
    CHECK(tv_rec_cells_to_fog_inputs_batch(batch_ids.data(), kBatchCount, batch_out.data()) == TV_REC_OK);
    const auto t0 = std::chrono::steady_clock::now();
    CHECK(tv_rec_cells_to_fog_inputs_batch(batch_ids.data(), kBatchCount, batch_out.data()) == TV_REC_OK);
    const auto t1 = std::chrono::steady_clock::now();
    const double batch_ms =
        std::chrono::duration<double, std::milli>(t1 - t0).count();
    std::printf("tv_rec_cells_to_fog_inputs_batch(50000): %.3f ms\n", batch_ms);

    // Verify exact parity against single-cell H3 APIs across sampled indices (every 97th + endpoints).
    for (size_t i = 0; i < kBatchCount; i += 97u) {
        double ref_lat = 0.0, ref_lon = 0.0;
        uint64_t ref_p7 = 0, ref_p8 = 0;
        CHECK(tv_rec_cell_to_lat_lng(batch_ids[i], &ref_lat, &ref_lon) == TV_REC_OK);
        CHECK(tv_rec_cell_to_parent(batch_ids[i], 7, &ref_p7) == TV_REC_OK);
        CHECK(tv_rec_cell_to_parent(batch_ids[i], 8, &ref_p8) == TV_REC_OK);
        CHECK(batch_out[i].cell_id == batch_ids[i]);
        CHECK(batch_out[i].res7_parent == ref_p7);
        CHECK(batch_out[i].res8_parent == ref_p8);
        CHECK(batch_out[i].center_lat == ref_lat);
        CHECK(batch_out[i].center_lon == ref_lon);
    }
    {
        const size_t last = kBatchCount - 1u;
        double ref_lat = 0.0, ref_lon = 0.0;
        uint64_t ref_p7 = 0, ref_p8 = 0;
        CHECK(tv_rec_cell_to_lat_lng(batch_ids[last], &ref_lat, &ref_lon) == TV_REC_OK);
        CHECK(tv_rec_cell_to_parent(batch_ids[last], 7, &ref_p7) == TV_REC_OK);
        CHECK(tv_rec_cell_to_parent(batch_ids[last], 8, &ref_p8) == TV_REC_OK);
        CHECK(batch_out[last].cell_id == batch_ids[last] &&
              batch_out[last].res7_parent == ref_p7 &&
              batch_out[last].res8_parent == ref_p8 &&
              batch_out[last].center_lat == ref_lat &&
              batch_out[last].center_lon == ref_lon);
    }
#if defined(__OPTIMIZE__) && !TV_TEST_SANITIZER
    CHECK(batch_ms < 5.0);
#endif

    // Verify invalid cell inside large parallel batch returns TV_REC_ERR_INVALID_ARG cleanly.
    batch_ids[kBatchCount / 2u + 17u] = 0xDEADBEEFULL;
    CHECK(tv_rec_cells_to_fog_inputs_batch(batch_ids.data(), kBatchCount, batch_out.data()) == TV_REC_ERR_INVALID_ARG);
    return 0;
    } catch (...) {
        std::fprintf(stderr, "Unexpected exception in test_h3\n");
        return EXIT_FAILURE;
    }
}
