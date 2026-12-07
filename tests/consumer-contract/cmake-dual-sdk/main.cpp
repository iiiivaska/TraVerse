#include "tv_rec_core.h"
#include "tv_route_core.h"

#include <unistd.h>

#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <string>
#include <string_view>
#include <vector>

namespace {

namespace fs = std::filesystem;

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

struct SyntheticTile {
    std::string name;
    std::vector<uint8_t> data;
};

bool write_synthetic_pack(const fs::path& tar_path, const std::vector<SyntheticTile>& tiles) {
    std::ofstream out(tar_path, std::ios::binary | std::ios::trunc);
    if (!out.good()) {
        return false;
    }
    uint8_t hdr[512]{};
    static constexpr uint8_t kZeros[512]{};
    for (const auto& t : tiles) {
        write_ustar_header(t.name, t.data.size(), hdr);
        out.write(reinterpret_cast<const char*>(hdr), 512);
        out.write(reinterpret_cast<const char*>(t.data.data()),
                  static_cast<std::streamsize>(t.data.size()));
        const size_t rem = t.data.size() % 512u;
        if (rem != 0u) {
            out.write(reinterpret_cast<const char*>(kZeros),
                      static_cast<std::streamsize>(512u - rem));
        }
    }
    out.write(reinterpret_cast<const char*>(kZeros), 512);
    out.write(reinterpret_cast<const char*>(kZeros), 512);
    out.flush();
    return out.good();
}

std::vector<uint8_t> synthetic_tile_bytes(uint32_t seed, size_t len) {
    std::vector<uint8_t> buf(len);
    uint32_t x = seed ^ 0x85ebca6bu;
    for (size_t i = 0; i < len; ++i) {
        x ^= x << 13u;
        x ^= x >> 17u;
        x ^= x << 5u;
        buf[i] = static_cast<uint8_t>(x & 0xffu);
    }
    return buf;
}

}  // namespace

int main() {
    if (tv_rec_abi_version() != TV_REC_CORE_ABI_VERSION || tv_rec_h3_pin_major() != 4u) {
        std::fprintf(stderr, "ride-recording-core ABI/H3 mismatch\n");
        return EXIT_FAILURE;
    }
    if (tv_route_abi_version() != TV_ROUTE_CORE_ABI_VERSION) {
        std::fprintf(stderr, "offline-routing-core ABI mismatch\n");
        return EXIT_FAILURE;
    }

    tv_rec_buffer_t rec_buf{};
    tv_route_buffer_t route_buf{};
    if (tv_rec_buffer_alloc(64u, &rec_buf) != TV_REC_OK || rec_buf.len != 64u) {
        std::fprintf(stderr, "tv_rec_buffer_alloc failed\n");
        return EXIT_FAILURE;
    }
    if (tv_route_buffer_alloc(64u, &route_buf) != TV_ROUTE_OK || route_buf.len != 64u) {
        tv_rec_buffer_free(&rec_buf);
        std::fprintf(stderr, "tv_route_buffer_alloc failed\n");
        return EXIT_FAILURE;
    }
    tv_rec_buffer_free(&rec_buf);
    tv_route_buffer_free(&route_buf);

    const fs::path work_dir = fs::temp_directory_path() /
                              ("tv-dual-sdk-consumer-" +
                               std::to_string(static_cast<long long>(::getpid())));
    std::error_code ec;
    fs::remove_all(work_dir, ec);
    fs::create_directories(work_dir, ec);
    if (ec) {
        std::fprintf(stderr, "Failed to create temp directory\n");
        return EXIT_FAILURE;
    }

    auto cleanup = [&]() {
        std::error_code rm_ec;
        fs::remove_all(work_dir, rm_ec);
    };

    const fs::path wal_path = work_dir / "active_ride.wal";
    const std::string wal_path_str = wal_path.string();
    tv_rec_wal_t* wal = nullptr;
    if (tv_rec_wal_open(wal_path_str.c_str(), &wal) != TV_REC_OK || wal == nullptr) {
        std::fprintf(stderr, "tv_rec_wal_open failed\n");
        cleanup();
        return EXIT_FAILURE;
    }

    const int64_t base_ts = 1767254400000LL;
    const tv_rec_gps_fix_t pre_fixes[3] = {
        {base_ts + 0LL, 52.5100, 13.3500, 35.0f, 4.0f, 6.0f, 0u, 0u},
        {base_ts + 1000LL, 52.5145, 13.3550, 35.5f, 4.0f, 6.0f, 0u, 0u},
        {base_ts + 2000LL, 52.5190, 13.3600, 36.0f, 4.0f, 6.0f, 0u, 0u},
    };
    for (const auto& fix : pre_fixes) {
        if (tv_rec_wal_append_fix(wal, &fix) != TV_REC_OK) {
            std::fprintf(stderr, "tv_rec_wal_append_fix pre-actor failed\n");
            tv_rec_wal_close(wal);
            cleanup();
            return EXIT_FAILURE;
        }
    }

    const auto l0 = synthetic_tile_bytes(11u, 4096u);
    const auto l1 = synthetic_tile_bytes(12u, 4096u);
    const auto l2_b = synthetic_tile_bytes(22u, 4096u);
    const fs::path pack_b = work_dir / "pack_b.tar";
    const fs::path active_dir = work_dir / "active";
    if (!write_synthetic_pack(pack_b, {{"0/003/198.gph", l0},
                                       {"1/051/313.gph", l1},
                                       {"2/000/821/573.gph", l2_b}})) {
        std::fprintf(stderr, "Failed to write synthetic routing pack\n");
        tv_rec_wal_close(wal);
        cleanup();
        return EXIT_FAILURE;
    }

    const std::string pack_b_str = pack_b.string();
    const std::string active_str = active_dir.string();
    tv_route_pack_input_t inputs[1] = {{pack_b_str.c_str(), "2026-12-01-consumer-epoch"}};
    tv_route_assembly_result_t assembled{};
    if (tv_route_assemble_packs(inputs, 1u, active_str.c_str(), 0u, 0u, &assembled) != TV_ROUTE_OK ||
        assembled.tile_count != 3u) {
        std::fprintf(stderr, "tv_route_assemble_packs failed\n");
        tv_rec_wal_close(wal);
        cleanup();
        return EXIT_FAILURE;
    }

    tv_route_actor_t* actor = nullptr;
    if (tv_route_actor_open(assembled.combined_tar_path, &actor) != TV_ROUTE_OK || actor == nullptr) {
        std::fprintf(stderr, "tv_route_actor_open failed\n");
        tv_rec_wal_close(wal);
        cleanup();
        return EXIT_FAILURE;
    }

    size_t stack_bytes = 0u;
    if (tv_route_actor_worker_stack_size(actor, &stack_bytes) != TV_ROUTE_OK ||
        stack_bytes < TV_ROUTE_ACTOR_STACK_SIZE_BYTES) {
        std::fprintf(stderr, "Unexpected worker stack size: %zu\n", stack_bytes);
        tv_route_actor_close(actor);
        tv_rec_wal_close(wal);
        cleanup();
        return EXIT_FAILURE;
    }

    const tv_route_coord_t waypoints[2] = {{52.51450, 13.35010}, {52.51820, 13.37610}};
    tv_route_request_t req{waypoints, 2u, TV_ROUTE_COSTING_BICYCLE, 500.0, 50.0};
    tv_route_response_t resp{};
    if (tv_route_actor_route(actor, &req, &resp) != TV_ROUTE_OK || resp.distance_m <= 0.0) {
        std::fprintf(stderr, "tv_route_actor_route failed\n");
        tv_route_response_free(&resp);
        tv_route_actor_close(actor);
        tv_rec_wal_close(wal);
        cleanup();
        return EXIT_FAILURE;
    }
    const double routed_distance_m = resp.distance_m;
    tv_route_response_free(&resp);

    // INVARIANT: ADR-005 §3.1 — closing Valhalla actor must not disrupt active 1Hz WAL recording.
    tv_route_actor_close(actor);
    actor = nullptr;

    const tv_rec_gps_fix_t post_fix{base_ts + 3000LL, 52.5230, 13.3650, 36.5f, 4.0f, 6.0f, 0u, 0u};
    if (tv_rec_wal_append_fix(wal, &post_fix) != TV_REC_OK || tv_rec_wal_close(wal) != TV_REC_OK) {
        std::fprintf(stderr, "WAL append/close failed after actor close\n");
        cleanup();
        return EXIT_FAILURE;
    }
    wal = nullptr;

    tv_rec_wal_recovery_t recovery{};
    if (tv_rec_wal_recover(wal_path_str.c_str(), 30000u, &recovery) != TV_REC_OK ||
        recovery.fix_count != 4u) {
        std::fprintf(stderr, "tv_rec_wal_recover failed (fixes=%zu)\n", recovery.fix_count);
        tv_rec_wal_recovery_free(&recovery);
        cleanup();
        return EXIT_FAILURE;
    }

    tv_rec_circle_t circle{52.5145, 13.3550, 150.0};
    tv_rec_clip_config_t clip_cfg{0x20261207ULL, 50.0, 150.0};
    tv_rec_clipped_track_t clipped{};
    if (tv_rec_clip_circles(recovery.fixes, recovery.fix_count, &circle, 1u, &clip_cfg, &clipped) !=
            TV_REC_OK ||
        clipped.segment_count < 2u) {
        std::fprintf(stderr, "tv_rec_clip_circles failed (segs=%u)\n", clipped.segment_count);
        tv_rec_clipped_track_free(&clipped);
        tv_rec_wal_recovery_free(&recovery);
        cleanup();
        return EXIT_FAILURE;
    }

    const uint64_t sample_cells[2] = {0x8a1f1d488007fffULL, 0x8a1f1d48800ffffULL};
    tv_rec_buffer_t cell_buf{};
    uint8_t h3_major = 0u;
    uint64_t* decoded_cells = nullptr;
    size_t decoded_count = 0u;
    if (tv_rec_cellset_encode(sample_cells, 2u, &cell_buf) != TV_REC_OK ||
        tv_rec_cellset_decode(cell_buf.data, cell_buf.len, &h3_major, &decoded_cells,
                              &decoded_count) != TV_REC_OK ||
        h3_major != 4u || decoded_count != 2u) {
        std::fprintf(stderr, "tv_rec_cellset roundtrip failed\n");
        tv_rec_cellset_free(decoded_cells);
        tv_rec_buffer_free(&cell_buf);
        tv_rec_clipped_track_free(&clipped);
        tv_rec_wal_recovery_free(&recovery);
        cleanup();
        return EXIT_FAILURE;
    }

    uint32_t tile_index = 0u;
    uint32_t packed_id = 0u;
    if (tv_route_tile_id_for_lat_lon(52.5145, 13.3501, 2u, &tile_index, &packed_id) !=
            TV_ROUTE_OK ||
        tile_index == 0u) {
        std::fprintf(stderr, "tv_route_tile_id_for_lat_lon failed\n");
        tv_rec_cellset_free(decoded_cells);
        tv_rec_buffer_free(&cell_buf);
        tv_rec_clipped_track_free(&clipped);
        tv_rec_wal_recovery_free(&recovery);
        cleanup();
        return EXIT_FAILURE;
    }

    std::printf(
        "dual-sdk consumer contract: PASS (rec_abi=%u, rec_h3=%u, route_abi=%u, "
        "wal_fixes=%zu, clipped_segs=%u, cells=%zu, route_m=%.1f, stack=%zu, tile=%u)\n",
        tv_rec_abi_version(),
        tv_rec_h3_pin_major(),
        tv_route_abi_version(),
        recovery.fix_count,
        clipped.segment_count,
        decoded_count,
        routed_distance_m,
        stack_bytes,
        tile_index);

    tv_rec_cellset_free(decoded_cells);
    tv_rec_buffer_free(&cell_buf);
    tv_rec_clipped_track_free(&clipped);
    tv_rec_wal_recovery_free(&recovery);
    cleanup();
    return EXIT_SUCCESS;
}
