#include "tv_fog_core.h"
#include "tv_rec_core.h"
#include "tv_route_core.h"

#include <fcntl.h>
#include <unistd.h>

#if defined(__APPLE__)
#include <mach/mach.h>
#endif

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <exception>
#include <filesystem>
#include <fstream>
#include <string>
#include <string_view>
#include <vector>

namespace {

namespace fs = std::filesystem;

#if defined(__SANITIZE_ADDRESS__) || defined(__SANITIZE_THREAD__)
constexpr bool kUnderSanitizer = true;
#elif defined(__has_feature)
#if __has_feature(address_sanitizer) || __has_feature(thread_sanitizer)
constexpr bool kUnderSanitizer = true;
#else
constexpr bool kUnderSanitizer = false;
#endif
#else
constexpr bool kUnderSanitizer = false;
#endif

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

size_t current_rss_bytes() noexcept {
#if defined(__APPLE__)
    mach_task_basic_info_data_t info{};
    mach_msg_type_number_t count = MACH_TASK_BASIC_INFO_COUNT;
    if (task_info(mach_task_self(), MACH_TASK_BASIC_INFO,
                  reinterpret_cast<task_info_t>(&info), &count) == KERN_SUCCESS) {
        return static_cast<size_t>(info.resident_size);
    }
    return 0u;
#elif defined(__linux__)
    std::FILE* fp = std::fopen("/proc/self/statm", "r");
    if (fp == nullptr) {
        return 0u;
    }
    unsigned long long size_pages = 0ull;
    unsigned long long rss_pages = 0ull;
    const int n = std::fscanf(fp, "%llu %llu", &size_pages, &rss_pages);
    std::fclose(fp);
    if (n != 2) {
        return 0u;
    }
    const long page_size = ::sysconf(_SC_PAGESIZE);
    if (page_size <= 0) {
        return 0u;
    }
    return static_cast<size_t>(rss_pages) * static_cast<size_t>(page_size);
#else
    return 0u;
#endif
}

struct TempDir {
    fs::path path;

    explicit TempDir(const char* prefix) {
        static std::atomic<uint64_t> counter{0u};
        const std::string name =
            std::string(prefix) + "-" + std::to_string(static_cast<long long>(::getpid())) + "-" +
            std::to_string(counter.fetch_add(1u));
        path = fs::temp_directory_path() / name;
        std::error_code ec;
        fs::remove_all(path, ec);
        fs::create_directories(path, ec);
    }

    ~TempDir() {
        std::error_code ec;
        fs::remove_all(path, ec);
    }
};

uint32_t calc_crc32(const uint8_t* data, size_t len) noexcept {
    uint32_t crc = 0xFFFFFFFFu;
    for (size_t i = 0; i < len; ++i) {
        crc ^= static_cast<uint32_t>(data[i]);
        for (int b = 0; b < 8; ++b) {
            const uint32_t mask = (crc & 1u) != 0u ? 0xFFFFFFFFu : 0u;
            crc = (crc >> 1u) ^ (0xEDB88320u & mask);
        }
    }
    return ~crc;
}

void push_u16_le(std::vector<uint8_t>& v, uint16_t x) {
    v.push_back(static_cast<uint8_t>(x & 0xFFu));
    v.push_back(static_cast<uint8_t>((x >> 8u) & 0xFFu));
}

void push_u32_le(std::vector<uint8_t>& v, uint32_t x) {
    v.push_back(static_cast<uint8_t>(x & 0xFFu));
    v.push_back(static_cast<uint8_t>((x >> 8u) & 0xFFu));
    v.push_back(static_cast<uint8_t>((x >> 16u) & 0xFFu));
    v.push_back(static_cast<uint8_t>((x >> 24u) & 0xFFu));
}

std::vector<uint8_t> build_stored_zip(std::string_view entry_name,
                                      const std::vector<uint8_t>& payload) {
    std::vector<uint8_t> zip;
    const uint32_t crc = calc_crc32(payload.data(), payload.size());
    const auto name_len = static_cast<uint16_t>(entry_name.size());
    const auto payload_len = static_cast<uint32_t>(payload.size());

    // Local file header
    push_u32_le(zip, 0x04034B50u);
    push_u16_le(zip, 20u);
    push_u16_le(zip, 0u);
    push_u16_le(zip, 0u); // stored
    push_u16_le(zip, 0u);
    push_u16_le(zip, 0u);
    push_u32_le(zip, crc);
    push_u32_le(zip, payload_len);
    push_u32_le(zip, payload_len);
    push_u16_le(zip, name_len);
    push_u16_le(zip, 0u);
    zip.insert(zip.end(), entry_name.begin(), entry_name.end());
    zip.insert(zip.end(), payload.begin(), payload.end());

    const auto cd_offset = static_cast<uint32_t>(zip.size());
    // Central directory header
    push_u32_le(zip, 0x02014B50u);
    push_u16_le(zip, 20u);
    push_u16_le(zip, 20u);
    push_u16_le(zip, 0u);
    push_u16_le(zip, 0u);
    push_u16_le(zip, 0u);
    push_u16_le(zip, 0u);
    push_u32_le(zip, crc);
    push_u32_le(zip, payload_len);
    push_u32_le(zip, payload_len);
    push_u16_le(zip, name_len);
    push_u16_le(zip, 0u);
    push_u16_le(zip, 0u);
    push_u16_le(zip, 0u);
    push_u16_le(zip, 0u);
    push_u32_le(zip, 0u);
    push_u32_le(zip, 0u);
    zip.insert(zip.end(), entry_name.begin(), entry_name.end());

    const auto cd_size = static_cast<uint32_t>(zip.size()) - cd_offset;
    // EOCD
    push_u32_le(zip, 0x06054B50u);
    push_u16_le(zip, 0u);
    push_u16_le(zip, 0u);
    push_u16_le(zip, 1u);
    push_u16_le(zip, 1u);
    push_u32_le(zip, cd_size);
    push_u32_le(zip, cd_offset);
    push_u16_le(zip, 0u);
    return zip;
}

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

void write_synthetic_pack_tar(const fs::path& tar_path) {
    std::ofstream out(tar_path, std::ios::binary | std::ios::trunc);
    EXPECT_TRUE(out.good());
    static constexpr uint8_t kZeroBlock[512]{};
    const std::vector<uint8_t> payload(4096u, 0x5Au);
    const char* members[3] = {"0/003/198.gph", "1/051/313.gph", "2/000/820/133.gph"};
    uint8_t hdr[512]{};
    for (const char* name : members) {
        write_ustar_header(name, payload.size(), hdr);
        out.write(reinterpret_cast<const char*>(hdr), 512);
        out.write(reinterpret_cast<const char*>(payload.data()),
                  static_cast<std::streamsize>(payload.size()));
    }
    out.write(reinterpret_cast<const char*>(kZeroBlock), 512);
    out.write(reinterpret_cast<const char*>(kZeroBlock), 512);
    out.flush();
    EXPECT_TRUE(out.good());
}

tv_rec_status_t soak_zip_entry_cb(const tv_rec_zip_entry_info_t* /*info*/,
                                  const uint8_t* data, size_t len, void* user_ctx) {
    auto* parsed_points = static_cast<size_t*>(user_ctx);
    tv_rec_parsed_track_t track{};
    const tv_rec_status_t st = tv_rec_parse_gpx_bytes(data, len, &track);
    if (st == TV_REC_OK) {
        *parsed_points += track.point_count;
    }
    tv_rec_parsed_track_free(&track);
    return st;
}

int run_soak_suite(const char* gpx_fixture_path) {
    const int fd_probe_before = ::dup(0);
    EXPECT_TRUE(fd_probe_before >= 0);
    if (fd_probe_before >= 0) {
        EXPECT_EQ(::close(fd_probe_before), 0);
    }

    std::vector<uint8_t> gpx_bytes;
    {
        std::ifstream gpx_in(gpx_fixture_path, std::ios::binary);
        EXPECT_TRUE(gpx_in.good());
        gpx_bytes.assign((std::istreambuf_iterator<char>(gpx_in)),
                         std::istreambuf_iterator<char>());
    }
    EXPECT_TRUE(!gpx_bytes.empty());

    TempDir tmp("tv-soak");
    const fs::path good_zip_path = tmp.path / "good.zip";
    const fs::path bad_zip_path = tmp.path / "corrupt.zip";
    const fs::path trav_zip_path = tmp.path / "traversal.zip";
    const fs::path wal_path = tmp.path / "soak.wal";
    const fs::path pack_tar = tmp.path / "pack_a.tar";
    const fs::path active_dir = tmp.path / "active";

    {
        const auto good_zip = build_stored_zip("activities/synthetic_berlin.gpx", gpx_bytes);
        std::ofstream ofs(good_zip_path, std::ios::binary | std::ios::trunc);
        ofs.write(reinterpret_cast<const char*>(good_zip.data()),
                  static_cast<std::streamsize>(good_zip.size()));
    }
    {
        const auto trav_zip = build_stored_zip("../evil.gpx", gpx_bytes);
        std::ofstream ofs(trav_zip_path, std::ios::binary | std::ios::trunc);
        ofs.write(reinterpret_cast<const char*>(trav_zip.data()),
                  static_cast<std::streamsize>(trav_zip.size()));
    }
    {
        const uint8_t corrupt_bytes[24] = {0x50u, 0x4Bu, 0x03u, 0x04u, 0x14u, 0x00u,
                                           0xFFu, 0xFFu, 0x08u, 0x00u, 0xAAu, 0xBBu,
                                           0xCCu, 0xDDu, 0x01u, 0x02u, 0x03u, 0x04u,
                                           0x05u, 0x06u, 0x07u, 0x08u, 0x09u, 0x0Au};
        std::ofstream ofs(bad_zip_path, std::ios::binary | std::ios::trunc);
        ofs.write(reinterpret_cast<const char*>(corrupt_bytes), sizeof(corrupt_bytes));
    }

    write_synthetic_pack_tar(pack_tar);
    const std::string pack_str = pack_tar.string();
    const std::string active_str = active_dir.string();
    tv_route_pack_input_t pack_inputs[1]{{pack_str.c_str(), "epoch-soak"}};
    tv_route_assembly_result_t asm_res{};
    EXPECT_EQ(tv_route_assemble_packs(pack_inputs, 1u, active_str.c_str(), 0u, 0u, &asm_res),
              TV_ROUTE_OK);

    const std::vector<tv_fog_cell_input_t> cells = {
        {0x8a1f1d488007fffULL, 0x871f1d488ffffffULL, 52.5120, 13.3480, 76.0f, 0u},
        {0x8a1f1d48800ffffULL, 0x871f1d488ffffffULL, 52.5145, 13.3501, 76.0f, 0u},
        {0x8a1f1d488017fffULL, 0x871f1d488ffffffULL, 52.5160, 13.3525, 76.0f, 0u},
        {0x8a1f1d48801ffffULL, 0x871f1d488ffffffULL, 52.5180, 13.3560, 76.0f, 0u},
    };
    const std::vector<tv_fog_corridor_point_t> corridor = {
        {52.5120, 13.3480, 50.0f, 1u},
        {52.5145, 13.3501, 50.0f, 0u},
        {52.5160, 13.3525, 50.0f, 0u},
        {52.5180, 13.3560, 50.0f, 0u},
    };
    const tv_rec_circle_t clip_circle{52.5145, 13.3501, 500.0};
    const tv_rec_clip_config_t clip_cfg{0x115C0FFEEULL, 50.0, 150.0};
    const tv_route_coord_t intra_pts[2] = {{52.48500, 13.34000}, {52.49500, 13.36000}};

    const int good_zip_fd = ::open(good_zip_path.c_str(), O_RDONLY);
    const int bad_zip_fd = ::open(bad_zip_path.c_str(), O_RDONLY);
    const int trav_zip_fd = ::open(trav_zip_path.c_str(), O_RDONLY);
    EXPECT_TRUE(good_zip_fd >= 0 && bad_zip_fd >= 0 && trav_zip_fd >= 0);

    constexpr int kWarmupCycles = 100;
    constexpr int kTotalCycles = 1000;
    size_t rss_after_warmup = 0u;
    size_t zip_points_total = 0u;
    size_t route_cycles = 0u;

    for (int cycle = 0; cycle < kTotalCycles; ++cycle) {
        // 1. fog-prep create -> setExploredCells -> setCorridors -> prepareSync -> release -> destroy
        tv_fog_prep_t* prep = nullptr;
        EXPECT_EQ(tv_fog_prep_create(&prep), TV_FOG_OK);
        EXPECT_EQ(tv_fog_prep_set_explored_cells(prep, cells.data(), cells.size()), TV_FOG_OK);
        EXPECT_EQ(tv_fog_prep_set_corridors(prep, corridor.data(), corridor.size()), TV_FOG_OK);
        const tv_fog_viewport_t vp{
            52.500, 52.530, 13.330, 13.390, 13.5, 45.0f, 0.15f, static_cast<uint64_t>(cycle + 1)
        };
        tv_fog_geometry_t geom{};
        EXPECT_EQ(tv_fog_prep_prepare_sync(prep, &vp, &geom), TV_FOG_OK);
        EXPECT_EQ(geom.culled_cell_count, 4u);
        tv_fog_prep_release_buffer(prep, &geom);
        tv_fog_prep_destroy(prep);

        // 2. wal_open -> append -> close -> recover -> free
        ::unlink(wal_path.c_str());
        tv_rec_wal_t* wal = nullptr;
        EXPECT_EQ(tv_rec_wal_open(wal_path.c_str(), &wal), TV_REC_OK);
        tv_rec_gps_fix_t fixes[3]{};
        for (int i = 0; i < 3; ++i) {
            fixes[i].timestamp_ms = 1767254400000LL + static_cast<int64_t>(i) * 1000LL;
            fixes[i].lat_deg = 52.5020 + static_cast<double>(i) * 0.0120;
            fixes[i].lon_deg = 13.3501;
            fixes[i].altitude_m = 35.0f;
            fixes[i].horizontal_accuracy_m = 4.0f;
            fixes[i].speed_mps = 6.0f;
            EXPECT_EQ(tv_rec_wal_append_fix(wal, &fixes[i]), TV_REC_OK);
        }
        EXPECT_EQ(tv_rec_wal_close(wal), TV_REC_OK);

        tv_rec_wal_recovery_t rec{};
        EXPECT_EQ(tv_rec_wal_recover(wal_path.c_str(), 30000ull, &rec), TV_REC_OK);
        EXPECT_EQ(rec.fix_count, 3u);
        tv_rec_wal_recovery_free(&rec);

        // 3. stream_zip_fd on valid, corrupt, and path-traversal ZIPs
        if (cycle % 3 == 0) {
            size_t pts = 0u;
            EXPECT_EQ(tv_rec_stream_zip_fd(good_zip_fd, soak_zip_entry_cb, &pts), TV_REC_OK);
            EXPECT_TRUE(pts > 0u);
            zip_points_total += pts;
        } else if (cycle % 3 == 1) {
            size_t pts = 0u;
            EXPECT_TRUE(tv_rec_stream_zip_fd(bad_zip_fd, soak_zip_entry_cb, &pts) != TV_REC_OK);
        } else {
            size_t pts = 0u;
            EXPECT_EQ(tv_rec_stream_zip_fd(trav_zip_fd, soak_zip_entry_cb, &pts),
                      TV_REC_ERR_CORRUPT_DATA);
        }

        // 4. Circle clip + cellset encode/decode lifecycle
        tv_rec_clipped_track_t clipped{};
        EXPECT_EQ(tv_rec_clip_circles(fixes, 3u, &clip_circle, 1u, &clip_cfg, &clipped), TV_REC_OK);
        tv_rec_clipped_track_free(&clipped);

        const uint64_t cell_ids[3] = {
            0x8a1f1d488007fffULL, 0x8a1f1d48800ffffULL, 0x8a1f1d488017fffULL
        };
        tv_rec_buffer_t encoded{};
        EXPECT_EQ(tv_rec_cellset_encode(cell_ids, 3u, &encoded), TV_REC_OK);
        uint64_t* decoded = nullptr;
        size_t decoded_count = 0u;
        EXPECT_EQ(tv_rec_cellset_decode(encoded.data, encoded.len, nullptr, &decoded, &decoded_count),
                  TV_REC_OK);
        EXPECT_EQ(decoded_count, 3u);
        tv_rec_cellset_free(decoded);
        tv_rec_buffer_free(&encoded);

        // 5. Router actor 16 MB stack pthread + mmap create/route/destroy (100 cycles across the 1000-cycle soak)
        if (cycle % 10 == 0) {
            tv_route_actor_t* actor = nullptr;
            EXPECT_EQ(tv_route_actor_open(asm_res.combined_tar_path, &actor), TV_ROUTE_OK);
            tv_route_request_t req{intra_pts, 2u, TV_ROUTE_COSTING_BICYCLE, 500.0, 50.0};
            tv_route_response_t resp{};
            EXPECT_EQ(tv_route_actor_route(actor, &req, &resp), TV_ROUTE_OK);
            EXPECT_TRUE(resp.distance_m > 0.0 && resp.polyline6 != nullptr);
            tv_route_response_free(&resp);
            tv_route_actor_close(actor);
            ++route_cycles;
        }

        if (cycle == kWarmupCycles - 1) {
            rss_after_warmup = current_rss_bytes();
        }
    }

    ::unlink(wal_path.c_str());
    if (good_zip_fd >= 0) ::close(good_zip_fd);
    if (bad_zip_fd >= 0) ::close(bad_zip_fd);
    if (trav_zip_fd >= 0) ::close(trav_zip_fd);

    const size_t rss_after_soak = current_rss_bytes();
    const size_t rss_delta_bytes =
        (rss_after_soak > rss_after_warmup) ? (rss_after_soak - rss_after_warmup) : 0u;
    // Allow ASan quarantine headroom when instrumented; tighten for uninstrumented runs.
    const size_t max_rss_growth_bytes =
        kUnderSanitizer ? (static_cast<size_t>(64u) * 1024u * 1024u)
                        : (static_cast<size_t>(16u) * 1024u * 1024u);

    EXPECT_TRUE(zip_points_total > 0u);
    EXPECT_EQ(route_cycles, 100u);
    if (rss_after_warmup > 0u && rss_after_soak > 0u) {
        EXPECT_TRUE(rss_delta_bytes <= max_rss_growth_bytes);
    }

    const int fd_probe_after = ::dup(0);
    EXPECT_EQ(fd_probe_after, fd_probe_before);
    if (fd_probe_after >= 0) {
        EXPECT_EQ(::close(fd_probe_after), 0);
    }

    std::printf(
        "traverse_native_core_soak: %s (cycles=%d, route_cycles=%zu, zip_pts=%zu, "
        "rss_warmup=%.2f MiB, rss_end=%.2f MiB, rss_delta=%.2f MiB)\n",
        (g_failures == 0) ? "PASS" : "FAIL",
        kTotalCycles,
        route_cycles,
        zip_points_total,
        static_cast<double>(rss_after_warmup) / (1024.0 * 1024.0),
        static_cast<double>(rss_after_soak) / (1024.0 * 1024.0),
        static_cast<double>(rss_delta_bytes) / (1024.0 * 1024.0)
    );
    return (g_failures == 0) ? EXIT_SUCCESS : EXIT_FAILURE;
}

} // namespace

int main(int argc, char** argv) {
    try {
        if (argc < 2) {
            std::fprintf(stderr, "Usage: %s <synthetic_berlin_loop.gpx>\n", argv[0]);
            return EXIT_FAILURE;
        }
        return run_soak_suite(argv[1]);
    } catch (const std::exception& e) {
        std::fprintf(stderr, "FAIL: uncaught exception in soak test: %s\n", e.what());
        return EXIT_FAILURE;
    } catch (...) {
        std::fprintf(stderr, "FAIL: uncaught unknown exception in soak test\n");
        return EXIT_FAILURE;
    }
}
