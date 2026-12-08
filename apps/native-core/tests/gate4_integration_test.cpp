#include "tv_fog_core.h"
#include "tv_rec_core.h"
#include "tv_route_core.h"

#include <unistd.h>

#include <atomic>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <mutex>
#include <string>
#include <string_view>
#include <thread>
#include <vector>

namespace {

namespace fs = std::filesystem;

int g_failures = 0;

#define EXPECT_TRUE(cond)                                                                      \
    do {                                                                                       \
        if (!(cond)) {                                                                         \
            std::fprintf(stderr, "FAIL %s:%d: expected true: %s\n", __FILE__, __LINE__, #cond); \
            ++g_failures;                                                                      \
        }                                                                                      \
    } while (0)

#define EXPECT_EQ(a, b)                                                                        \
    do {                                                                                       \
        if ((a) != (b)) {                                                                      \
            std::fprintf(stderr, "FAIL %s:%d: %s != %s\n", __FILE__, __LINE__, #a, #b);        \
            ++g_failures;                                                                      \
        }                                                                                      \
    } while (0)

#define EXPECT_NEAR(a, b, eps)                                                                 \
    do {                                                                                       \
        if (std::fabs((a) - (b)) > (eps)) {                                                    \
            std::fprintf(stderr, "FAIL %s:%d: |%g - %g| > %g\n", __FILE__, __LINE__,           \
                         static_cast<double>(a), static_cast<double>(b),                       \
                         static_cast<double>(eps));                                            \
            ++g_failures;                                                                      \
        }                                                                                      \
    } while (0)

constexpr double kPi = 3.14159265358979323846;
constexpr double kEarthRadiusM = 6371008.8;
constexpr double kDegToRad = kPi / 180.0;

double haversine_m(double lat1, double lon1, double lat2, double lon2) noexcept {
    const double dlat = (lat2 - lat1) * kDegToRad;
    const double dlon = (lon2 - lon1) * kDegToRad;
    const double a = std::sin(dlat * 0.5) * std::sin(dlat * 0.5) +
                     std::cos(lat1 * kDegToRad) * std::cos(lat2 * kDegToRad) *
                         std::sin(dlon * 0.5) * std::sin(dlon * 0.5);
    return 2.0 * kEarthRadiusM * std::asin(std::sqrt(a > 1.0 ? 1.0 : a));
}

double mercator_x_to_lon(double mx) noexcept {
    return mx * 360.0 - 180.0;
}

double mercator_y_to_lat(double my) noexcept {
    const double n = kPi * (1.0 - 2.0 * my);
    return std::atan(std::sinh(n)) * (180.0 / kPi);
}

struct TempDir {
    fs::path path;

    explicit TempDir(const char* prefix) {
        static std::atomic<uint64_t> counter{0u};
        const std::string name =
            std::string(prefix) + "-" + std::to_string(static_cast<long long>(::getpid())) + "-" +
            std::to_string(counter.fetch_add(1u));
        path = fs::temp_directory_path() / name;
        fs::remove_all(path);
        fs::create_directories(path);
    }

    ~TempDir() {
        std::error_code ec;
        fs::remove_all(path, ec);
    }
};

struct TarMemberSpec {
    std::string name;
    std::vector<uint8_t> payload;
};

void write_ustar_header(std::string_view name, uint64_t size, uint8_t out[512]) {
    std::memset(out, 0, 512u);
    std::memcpy(out, name.data(), name.size());
    std::snprintf(reinterpret_cast<char*>(out + 100u), 8u, "%07o", 0644u);
    std::snprintf(reinterpret_cast<char*>(out + 108u), 8u, "%07o", 0u);
    std::snprintf(reinterpret_cast<char*>(out + 116u), 8u, "%07o", 0u);
    std::snprintf(reinterpret_cast<char*>(out + 124u), 12u, "%011llo",
                  static_cast<unsigned long long>(size));
    std::snprintf(reinterpret_cast<char*>(out + 136u), 12u, "%011llo", 0ull);
    std::memset(out + 148u, ' ', 8u);
    out[156u] = '0';
    std::memcpy(out + 257u, "ustar\0", 6u);
    out[263u] = '0';
    out[264u] = '0';

    uint32_t sum = 0u;
    for (size_t i = 0; i < 512u; ++i) {
        sum += out[i];
    }
    char chk[8]{};
    std::snprintf(chk, sizeof(chk), "%06o", static_cast<unsigned>(sum));
    std::memcpy(out + 148u, chk, 6u);
    out[154u] = '\0';
    out[155u] = ' ';
}

void write_synthetic_tar(const fs::path& tar_path, const std::vector<TarMemberSpec>& members) {
    std::ofstream out(tar_path, std::ios::binary | std::ios::trunc);
    EXPECT_TRUE(out.good());
    uint8_t hdr[512]{};
    static constexpr uint8_t kZeroBlock[512]{};
    for (const auto& m : members) {
        write_ustar_header(m.name, m.payload.size(), hdr);
        out.write(reinterpret_cast<const char*>(hdr), 512);
        if (!m.payload.empty()) {
            out.write(reinterpret_cast<const char*>(m.payload.data()),
                      static_cast<std::streamsize>(m.payload.size()));
            const size_t rem = m.payload.size() % 512u;
            if (rem != 0u) {
                out.write(reinterpret_cast<const char*>(kZeroBlock),
                          static_cast<std::streamsize>(512u - rem));
            }
        }
    }
    out.write(reinterpret_cast<const char*>(kZeroBlock), 512);
    out.write(reinterpret_cast<const char*>(kZeroBlock), 512);
    out.flush();
    EXPECT_TRUE(out.good());
}

std::vector<uint8_t> make_synthetic_tile_payload(uint32_t seed, size_t byte_len) {
    std::vector<uint8_t> buf(byte_len);
    uint32_t x = seed ^ 0x9e3779b9u;
    for (size_t i = 0; i < byte_len; ++i) {
        x ^= x << 13u;
        x ^= x >> 17u;
        x ^= x << 5u;
        buf[i] = static_cast<uint8_t>(x & 0xffu);
    }
    return buf;
}

tv_rec_gps_fix_t make_fix(int64_t ts_ms, double lat, double lon, uint32_t seg = 0u) noexcept {
    tv_rec_gps_fix_t f{};
    f.timestamp_ms = ts_ms;
    f.lat_deg = lat;
    f.lon_deg = lon;
    f.altitude_m = 35.0f;
    f.horizontal_accuracy_m = 4.5f;
    f.speed_mps = 6.2f;
    f.segment_index = seg;
    f.flags = 0u;
    return f;
}

void test_gate4a_on_disk_n_minus_1_durability(const char* wal_golden_path,
                                              const char* hexset_golden_path) {
    EXPECT_EQ(tv_rec_abi_version(), TV_REC_CORE_ABI_VERSION);
    EXPECT_EQ(tv_route_abi_version(), TV_ROUTE_CORE_ABI_VERSION);
    EXPECT_EQ(tv_fog_abi_version(), TV_FOG_CORE_ABI_VERSION);
    EXPECT_EQ(tv_rec_h3_pin_major(), 4u);
    EXPECT_EQ(tv_fog_h3_pin_major(), tv_rec_h3_pin_major());

    tv_rec_wal_recovery_t rec{};
    EXPECT_EQ(tv_rec_wal_recover(wal_golden_path, 30000ull, &rec), TV_REC_OK);
    EXPECT_EQ(rec.format_version, TV_REC_WAL_FORMAT_VERSION_V1);
    EXPECT_EQ(rec.fix_count, 4u);
    EXPECT_EQ(rec.segment_count, 2u);
    EXPECT_EQ(rec.gap_break_count, 1u);
    EXPECT_EQ(rec.dropped_corrupt_tail, 0u);
    EXPECT_EQ(rec.truncated_tail_bytes, 0u);
    if (rec.fix_count == 4u) {
        for (size_t i = 0; i < rec.fix_count; ++i) {
            EXPECT_TRUE(rec.fixes[i].lat_deg >= 52.500 && rec.fixes[i].lat_deg <= 52.530);
            EXPECT_TRUE(rec.fixes[i].lon_deg >= 13.330 && rec.fixes[i].lon_deg <= 13.390);
        }
        EXPECT_EQ(rec.fixes[0].segment_index, 0u);
        EXPECT_EQ(rec.fixes[1].segment_index, 0u);
        EXPECT_EQ(rec.fixes[2].segment_index, 1u);
        EXPECT_EQ(rec.fixes[3].segment_index, 1u);
    }
    tv_rec_wal_recovery_free(&rec);

    TempDir tmp("tv-gate4a");
    const fs::path wal_copy = tmp.path / "mid_ride_v1.wal";
    fs::copy_file(wal_golden_path, wal_copy);
    {
        std::ofstream ofs(wal_copy, std::ios::binary | std::ios::app);
        const uint8_t garbage[7] = {0xFAu, 0xCEu, 0xB0u, 0x0Cu, 0x11u, 0x22u, 0x33u};
        ofs.write(reinterpret_cast<const char*>(garbage), sizeof(garbage));
    }

    tv_rec_wal_recovery_t crashed{};
    EXPECT_EQ(tv_rec_wal_recover(wal_copy.c_str(), 30000ull, &crashed), TV_REC_OK);
    EXPECT_EQ(crashed.format_version, TV_REC_WAL_FORMAT_VERSION_V1);
    EXPECT_EQ(crashed.fix_count, 4u);
    EXPECT_EQ(crashed.dropped_corrupt_tail, 1u);
    EXPECT_EQ(crashed.truncated_tail_bytes, 7u);
    const int64_t last_ts = (crashed.fix_count == 4u) ? crashed.fixes[3].timestamp_ms : 0LL;
    tv_rec_wal_recovery_free(&crashed);

    tv_rec_wal_t* reopened = nullptr;
    EXPECT_EQ(tv_rec_wal_open(wal_copy.c_str(), &reopened), TV_REC_OK);
    EXPECT_TRUE(reopened != nullptr);
    const tv_rec_gps_fix_t resumed_fix = make_fix(last_ts + 1000LL, 52.5182, 13.3552, 0u);
    EXPECT_EQ(tv_rec_wal_append_fix(reopened, &resumed_fix), TV_REC_OK);
    EXPECT_EQ(tv_rec_wal_close(reopened), TV_REC_OK);

    for (int pass = 0; pass < 2; ++pass) {
        tv_rec_wal_recovery_t post{};
        EXPECT_EQ(tv_rec_wal_recover(wal_copy.c_str(), 30000ull, &post), TV_REC_OK);
        EXPECT_EQ(post.fix_count, 5u);
        EXPECT_EQ(post.segment_count, 2u);
        EXPECT_EQ(post.dropped_corrupt_tail, 0u);
        tv_rec_wal_recovery_free(&post);
    }

    std::ifstream ifs(hexset_golden_path, std::ios::binary);
    EXPECT_TRUE(ifs.good());
    std::vector<uint8_t> golden_hex((std::istreambuf_iterator<char>(ifs)),
                                    std::istreambuf_iterator<char>());
    EXPECT_TRUE(golden_hex.size() >= 3u);
    if (golden_hex.size() >= 2u) {
        EXPECT_EQ(golden_hex[0], TV_REC_CELLSET_FORMAT_VERSION_V1);
        EXPECT_EQ(golden_hex[1], TV_REC_H3_PIN_MAJOR);
    }

    uint8_t h3_major = 0u;
    uint64_t* decoded_ids = nullptr;
    size_t decoded_count = 0u;
    EXPECT_EQ(tv_rec_cellset_decode(golden_hex.data(), golden_hex.size(), &h3_major, &decoded_ids,
                                    &decoded_count),
              TV_REC_OK);
    EXPECT_EQ(h3_major, 4u);
    EXPECT_EQ(decoded_count, 5u);
    const uint64_t expected_ids[5] = {
        0x8a1f1d488007fffULL,
        0x8a1f1d48800ffffULL,
        0x8a1f1d488017fffULL,
        0x8a1f1d48801ffffULL,
        0x8a1f1d488027fffULL,
    };
    if (decoded_count == 5u) {
        for (size_t i = 0; i < 5u; ++i) {
            EXPECT_EQ(decoded_ids[i], expected_ids[i]);
        }
    }

    tv_rec_buffer_t reencoded{};
    EXPECT_EQ(tv_rec_cellset_encode(decoded_ids, decoded_count, &reencoded), TV_REC_OK);
    EXPECT_EQ(reencoded.len, golden_hex.size());
    if (reencoded.len == golden_hex.size()) {
        EXPECT_EQ(std::memcmp(reencoded.data, golden_hex.data(), reencoded.len), 0);
    }
    tv_rec_buffer_free(&reencoded);
    tv_rec_cellset_free(decoded_ids);

    const uint8_t unsupported_cellset[3] = {99u, 4u, 0u};
    uint64_t* unused_ids = nullptr;
    size_t unused_count = 0u;
    EXPECT_EQ(tv_rec_cellset_decode(unsupported_cellset, sizeof(unsupported_cellset), nullptr,
                                    &unused_ids, &unused_count),
              TV_REC_ERR_UNSUPPORTED_VERSION);
}

void test_gate4b_independent_valhalla_unload_during_1hz_wal() {
    const int fd_probe_before = ::dup(0);
    EXPECT_TRUE(fd_probe_before >= 0);
    if (fd_probe_before >= 0) {
        EXPECT_EQ(::close(fd_probe_before), 0);
    }

    TempDir tmp("tv-gate4b");
    const auto l0 = make_synthetic_tile_payload(9001u, 32768u);
    const auto l1 = make_synthetic_tile_payload(9002u, 32768u);
    const auto l2_a = make_synthetic_tile_payload(9003u, 32768u);
    const auto l2_b = make_synthetic_tile_payload(9004u, 32768u);

    const fs::path pack_a = tmp.path / "pack_a.tar";
    const fs::path pack_b = tmp.path / "pack_b.tar";
    const fs::path out_dir = tmp.path / "active";
    write_synthetic_tar(pack_a, {{"0/003/198.gph", l0},
                                 {"1/051/313.gph", l1},
                                 {"2/000/820/133.gph", l2_a}});
    write_synthetic_tar(pack_b, {{"0/003/198.gph", l0},
                                 {"1/051/313.gph", l1},
                                 {"2/000/821/573.gph", l2_b}});

    const std::string a_str = pack_a.string();
    const std::string b_str = pack_b.string();
    const std::string out_str = out_dir.string();

    tv_route_pack_input_t inputs[2]{
        {a_str.c_str(), "epoch-gate4b"},
        {b_str.c_str(), "epoch-gate4b"},
    };
    tv_route_assembly_result_t asm_res{};
    EXPECT_EQ(tv_route_assemble_packs(inputs, 2u, out_str.c_str(), 0u, 0u, &asm_res), TV_ROUTE_OK);

    const fs::path wal_path = tmp.path / "active_ride_gate4b.wal";
    tv_rec_wal_t* wal = nullptr;
    EXPECT_EQ(tv_rec_wal_open(wal_path.c_str(), &wal), TV_REC_OK);
    EXPECT_TRUE(wal != nullptr);

    constexpr int kTotalWalFixes = 60;
    std::atomic<int> wal_confirmed{0};
    std::atomic<bool> wal_failed{false};
    std::atomic<bool> routing_failed{false};
    std::atomic<int> completed_routes{0};
    std::atomic<int> completed_unloads{0};

    std::mutex sync_mu;
    std::condition_variable sync_cv;
    bool wal_started = false;

    std::thread wal_thread([&]() {
        for (int i = 0; i < kTotalWalFixes; ++i) {
            const tv_rec_gps_fix_t fix = make_fix(
                1767254400000LL + static_cast<int64_t>(i) * 1000LL,
                52.5050 + static_cast<double>(i) * 0.0002,
                13.3501 + static_cast<double>(i) * 0.0001
            );
            if (tv_rec_wal_append_fix(wal, &fix) != TV_REC_OK) {
                wal_failed.store(true);
                return;
            }
            const int count = wal_confirmed.fetch_add(1) + 1;
            if (count == 5) {
                {
                    std::lock_guard<std::mutex> lock(sync_mu);
                    wal_started = true;
                }
                sync_cv.notify_all();
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(2));
        }
    });

    // INVARIANT: ADR-003 §2.3 — Valhalla actor unload has zero lock contention against active 1Hz WAL fsync().
    std::thread routing_thread([&]() {
        {
            std::unique_lock<std::mutex> lock(sync_mu);
            sync_cv.wait(lock, [&]() { return wal_started || wal_failed.load(); });
        }
        if (wal_failed.load()) {
            return;
        }

        const tv_route_coord_t cross_pts[2] = {{52.49000, 13.35010}, {52.51450, 13.35010}};
        for (int cycle = 0; cycle < 2; ++cycle) {
            tv_route_actor_t* actor = nullptr;
            if (tv_route_actor_open(asm_res.combined_tar_path, &actor) != TV_ROUTE_OK ||
                actor == nullptr) {
                routing_failed.store(true);
                return;
            }

            size_t stack_bytes = 0u;
            if (tv_route_actor_worker_stack_size(actor, &stack_bytes) != TV_ROUTE_OK ||
                stack_bytes < TV_ROUTE_ACTOR_STACK_SIZE_BYTES) {
                tv_route_actor_close(actor);
                routing_failed.store(true);
                return;
            }

            // WHY: raw C handle free requires caller lifetime synchronization (mirrors JNI HandleRegistry).
            std::mutex actor_mu;
            std::atomic<bool> route_dispatched{false};
            std::thread route_caller([&]() {
                std::lock_guard<std::mutex> op_lock(actor_mu);
                route_dispatched.store(true);
                for (int r = 0; r < 4; ++r) {
                    tv_route_request_t req{cross_pts, 2u, TV_ROUTE_COSTING_BICYCLE, 500.0, 50.0};
                    tv_route_response_t resp{};
                    if (tv_route_actor_route(actor, &req, &resp) != TV_ROUTE_OK ||
                        resp.tiles_traversed != 4u || resp.distance_m <= 2500.0 ||
                        resp.polyline6 == nullptr || resp.polyline6[0] == '\0') {
                        tv_route_response_free(&resp);
                        routing_failed.store(true);
                        return;
                    }
                    tv_route_response_free(&resp);
                    completed_routes.fetch_add(1);
                }
            });

            while (!route_dispatched.load()) {
                std::this_thread::yield();
            }
            {
                std::lock_guard<std::mutex> close_lock(actor_mu);
                tv_route_actor_close(actor);
                actor = nullptr;
                completed_unloads.fetch_add(1);
            }
            route_caller.join();
        }
    });

    wal_thread.join();
    routing_thread.join();

    EXPECT_TRUE(!wal_failed.load());
    EXPECT_TRUE(!routing_failed.load());
    EXPECT_EQ(wal_confirmed.load(), kTotalWalFixes);
    EXPECT_EQ(completed_routes.load(), 8);
    EXPECT_EQ(completed_unloads.load(), 2);

    EXPECT_EQ(tv_rec_wal_close(wal), TV_REC_OK);

    tv_rec_wal_recovery_t recovered{};
    EXPECT_EQ(tv_rec_wal_recover(wal_path.c_str(), 30000ull, &recovered), TV_REC_OK);
    EXPECT_EQ(recovered.fix_count, static_cast<size_t>(kTotalWalFixes));
    EXPECT_EQ(recovered.segment_count, 1u);
    EXPECT_EQ(recovered.gap_break_count, 0u);
    EXPECT_EQ(recovered.dropped_corrupt_tail, 0u);
    if (recovered.fix_count == static_cast<size_t>(kTotalWalFixes)) {
        for (int i = 0; i < kTotalWalFixes; ++i) {
            EXPECT_EQ(recovered.fixes[i].timestamp_ms,
                      1767254400000LL + static_cast<int64_t>(i) * 1000LL);
        }
    }
    tv_rec_wal_recovery_free(&recovered);

    const int fd_probe_after = ::dup(0);
    EXPECT_EQ(fd_probe_after, fd_probe_before);
    if (fd_probe_after >= 0) {
        EXPECT_EQ(::close(fd_probe_after), 0);
    }
}

void test_gate4c_privacy_zone_midpoint_crossing_unified_snapshot() {
    constexpr double kZoneCenterLat = 52.5152;
    constexpr double kZoneCenterLon = 13.3602;
    constexpr double kZoneRadiusM = 500.0;
    constexpr double kStartLat = 52.5020;
    constexpr double kEndLat = 52.5280;
    constexpr double kTrackLon = 13.3600;
    constexpr int kPointCount = 27;

    std::vector<tv_rec_gps_fix_t> raw_track;
    raw_track.reserve(kPointCount);
    for (int i = 0; i < kPointCount; ++i) {
        const double t = static_cast<double>(i) / static_cast<double>(kPointCount - 1);
        const double lat = kStartLat + t * (kEndLat - kStartLat);
        raw_track.push_back(make_fix(1767254400000LL + static_cast<int64_t>(i) * 5000LL, lat, kTrackLon));
    }

    EXPECT_TRUE(haversine_m(kStartLat, kTrackLon, kZoneCenterLat, kZoneCenterLon) > kZoneRadiusM + 200.0);
    EXPECT_TRUE(haversine_m(kEndLat, kTrackLon, kZoneCenterLat, kZoneCenterLon) > kZoneRadiusM + 200.0);

    const tv_rec_circle_t circle{kZoneCenterLat, kZoneCenterLon, kZoneRadiusM};
    const tv_rec_clip_config_t cfg{0x5452415645525345ULL, 50.0, 150.0};

    tv_rec_clipped_track_t clipped{};
    EXPECT_EQ(tv_rec_clip_circles(raw_track.data(), raw_track.size(), &circle, 1u, &cfg, &clipped),
              TV_REC_OK);
    EXPECT_EQ(clipped.segment_count, 2u);
    EXPECT_TRUE(clipped.point_count >= 4u);
    EXPECT_TRUE(clipped.applied_trim_m >= 50.0 && clipped.applied_trim_m <= 150.0);

    const double required_clearance_m = kZoneRadiusM + clipped.applied_trim_m;
    size_t seg0_count = 0u;
    size_t seg1_count = 0u;
    for (size_t i = 0; i < clipped.point_count; ++i) {
        const auto& pt = clipped.points[i];
        const double d = haversine_m(pt.lat_deg, pt.lon_deg, kZoneCenterLat, kZoneCenterLon);
        EXPECT_TRUE(d >= required_clearance_m - 2.0);
        if (pt.segment_index == 0u) {
            ++seg0_count;
            EXPECT_TRUE(pt.lat_deg < kZoneCenterLat);
        } else if (pt.segment_index == 1u) {
            ++seg1_count;
            EXPECT_TRUE(pt.lat_deg > kZoneCenterLat);
        } else {
            EXPECT_TRUE(false);
        }
    }
    EXPECT_TRUE(seg0_count >= 2u);
    EXPECT_TRUE(seg1_count >= 2u);

    tv_rec_clipped_track_t clipped_repeat{};
    EXPECT_EQ(tv_rec_clip_circles(raw_track.data(), raw_track.size(), &circle, 1u, &cfg,
                                  &clipped_repeat),
              TV_REC_OK);
    EXPECT_EQ(clipped_repeat.point_count, clipped.point_count);
    EXPECT_EQ(clipped_repeat.segment_count, clipped.segment_count);
    EXPECT_NEAR(clipped_repeat.applied_trim_m, clipped.applied_trim_m, 1e-12);
    tv_rec_clipped_track_free(&clipped_repeat);

    const std::vector<tv_fog_cell_input_t> all_cells = {
        {0x8a1f1d488007fffULL, 0x871f1d488ffffffULL, 52.5025, kTrackLon, 76.0f, 0u},
        {0x8a1f1d48800ffffULL, 0x871f1d488ffffffULL, 52.5055, kTrackLon, 76.0f, 0u},
        {0x8a1f1d488017fffULL, 0x871f1d488ffffffULL, 52.5152, kTrackLon, 76.0f, 0u},
        {0x8a1f1d48801ffffULL, 0x871f1d488ffffffULL, 52.5245, kTrackLon, 76.0f, 0u},
        {0x8a1f1d488027fffULL, 0x871f1d488ffffffULL, 52.5275, kTrackLon, 76.0f, 0u},
    };
    std::vector<tv_fog_cell_input_t> masked_cells;
    for (const auto& cell : all_cells) {
        if (haversine_m(cell.center_lat, cell.center_lon, kZoneCenterLat, kZoneCenterLon) >
            required_clearance_m) {
            masked_cells.push_back(cell);
        }
    }
    EXPECT_EQ(masked_cells.size(), 4u);

    std::vector<tv_fog_corridor_point_t> masked_corridor;
    masked_corridor.reserve(clipped.point_count);
    uint32_t prev_seg = UINT32_MAX;
    for (size_t i = 0; i < clipped.point_count; ++i) {
        const auto& pt = clipped.points[i];
        const uint32_t is_break = (pt.segment_index != prev_seg) ? 1u : 0u;
        masked_corridor.push_back(tv_fog_corridor_point_t{pt.lat_deg, pt.lon_deg, 50.0f, is_break});
        prev_seg = pt.segment_index;
    }

    std::vector<tv_fog_corridor_point_t> personal_corridor;
    personal_corridor.reserve(raw_track.size());
    for (size_t i = 0; i < raw_track.size(); ++i) {
        personal_corridor.push_back(
            tv_fog_corridor_point_t{raw_track[i].lat_deg, raw_track[i].lon_deg, 50.0f,
                                    (i == 0u) ? 1u : 0u});
    }

    // INVARIANT: ADR-005 §2.2 — postcard rendering uses an isolated offscreen tv_fog_prep_t, never personal R8 cache.
    tv_fog_prep_t* personal_prep = nullptr;
    tv_fog_prep_t* postcard_prep = nullptr;
    EXPECT_EQ(tv_fog_prep_create(&personal_prep), TV_FOG_OK);
    EXPECT_EQ(tv_fog_prep_create(&postcard_prep), TV_FOG_OK);

    EXPECT_EQ(tv_fog_prep_set_explored_cells(personal_prep, all_cells.data(), all_cells.size()),
              TV_FOG_OK);
    EXPECT_EQ(tv_fog_prep_set_corridors(personal_prep, personal_corridor.data(),
                                        personal_corridor.size()),
              TV_FOG_OK);

    EXPECT_EQ(tv_fog_prep_set_explored_cells(postcard_prep, masked_cells.data(), masked_cells.size()),
              TV_FOG_OK);
    EXPECT_EQ(tv_fog_prep_set_corridors(postcard_prep, masked_corridor.data(),
                                        masked_corridor.size()),
              TV_FOG_OK);

    const tv_fog_viewport_t vp{52.5000, 52.5300, 13.3400, 13.3800, 14.0, 0.0f, 0.10f, 1u};
    tv_fog_geometry_t personal_geom{};
    tv_fog_geometry_t postcard_geom{};
    EXPECT_EQ(tv_fog_prep_prepare_sync(personal_prep, &vp, &personal_geom), TV_FOG_OK);
    EXPECT_EQ(tv_fog_prep_prepare_sync(postcard_prep, &vp, &postcard_geom), TV_FOG_OK);

    EXPECT_EQ(personal_geom.lod_mode, TV_FOG_LOD_DETAIL);
    EXPECT_EQ(personal_geom.culled_cell_count, 5u);

    EXPECT_EQ(postcard_geom.lod_mode, TV_FOG_LOD_DETAIL);
    EXPECT_EQ(postcard_geom.culled_cell_count, 4u);
    EXPECT_TRUE(postcard_geom.culled_capsule_count >= 2u);
    EXPECT_TRUE(postcard_geom.culled_capsule_count < personal_geom.culled_capsule_count);

    for (uint32_t i = 0; i < postcard_geom.culled_cell_count; ++i) {
        const float* c = postcard_geom.cell_vertices_xyr +
                         static_cast<size_t>(i) * static_cast<size_t>(TV_FOG_CELL_FLOAT_STRIDE);
        const double lon = mercator_x_to_lon(postcard_geom.anchor_mercator_x + static_cast<double>(c[0]));
        const double lat = mercator_y_to_lat(postcard_geom.anchor_mercator_y + static_cast<double>(c[1]));
        EXPECT_TRUE(haversine_m(lat, lon, kZoneCenterLat, kZoneCenterLon) >=
                    required_clearance_m - 5.0);
    }
    for (uint32_t i = 0; i < postcard_geom.culled_capsule_count; ++i) {
        const float* cap = postcard_geom.capsule_vertices +
                           static_cast<size_t>(i) * static_cast<size_t>(TV_FOG_CAPSULE_FLOAT_STRIDE);
        const double lon_a =
            mercator_x_to_lon(postcard_geom.anchor_mercator_x + static_cast<double>(cap[0]));
        const double lat_a =
            mercator_y_to_lat(postcard_geom.anchor_mercator_y + static_cast<double>(cap[1]));
        const double lon_b =
            mercator_x_to_lon(postcard_geom.anchor_mercator_x + static_cast<double>(cap[2]));
        const double lat_b =
            mercator_y_to_lat(postcard_geom.anchor_mercator_y + static_cast<double>(cap[3]));
        const double mid_lat = (lat_a + lat_b) * 0.5;
        const double mid_lon = (lon_a + lon_b) * 0.5;
        EXPECT_TRUE(haversine_m(lat_a, lon_a, kZoneCenterLat, kZoneCenterLon) >=
                    required_clearance_m - 5.0);
        EXPECT_TRUE(haversine_m(lat_b, lon_b, kZoneCenterLat, kZoneCenterLon) >=
                    required_clearance_m - 5.0);
        EXPECT_TRUE(haversine_m(mid_lat, mid_lon, kZoneCenterLat, kZoneCenterLon) >=
                    required_clearance_m - 5.0);
    }

    tv_fog_prep_release_buffer(personal_prep, &personal_geom);
    tv_fog_prep_release_buffer(postcard_prep, &postcard_geom);
    tv_fog_prep_destroy(personal_prep);
    tv_fog_prep_destroy(postcard_prep);
    tv_rec_clipped_track_free(&clipped);
}

} // namespace

int main(int argc, char** argv) {
    try {
        if (argc < 3) {
            std::fprintf(stderr, "Usage: %s <wal_v1_golden.bin> <hexset_v1_golden.bin>\n", argv[0]);
            return EXIT_FAILURE;
        }

        test_gate4a_on_disk_n_minus_1_durability(argv[1], argv[2]);
        test_gate4b_independent_valhalla_unload_during_1hz_wal();
        test_gate4c_privacy_zone_midpoint_crossing_unified_snapshot();

        if (g_failures != 0) {
            std::fprintf(stderr, "traverse_native_core_gate4: %d failure(s)\n", g_failures);
            return EXIT_FAILURE;
        }
        std::printf("Gate 4 integration suite (4A N-1 durability, 4B Valhalla unload vs WAL, 4C Privacy Zone midpoint snapshot): PASS\n");
        return EXIT_SUCCESS;
    } catch (const std::exception& e) {
        std::fprintf(stderr, "FAIL: uncaught exception: %s\n", e.what());
        return EXIT_FAILURE;
    }
}
