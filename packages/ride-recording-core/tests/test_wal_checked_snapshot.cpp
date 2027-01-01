#include "tv_rec_core.h"

#include <array>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <span>
#include <stdexcept>
#include <string>
#include <unistd.h>

namespace traverse::rec::test {
void fail_next_close(const tv_rec_wal_t& wal, bool fsync) noexcept;
}

namespace {

struct Snapshot {
    tv_rec_wal_recovery_t result{};
    ~Snapshot() { tv_rec_wal_recovery_free(&result); }
};

class Fixture {
public:
    Fixture() {
        char path[] = "/tmp/tv_rec_scoped_wal_XXXXXX";
        const char* created = ::mkdtemp(path);
        if (created == nullptr) {
            throw std::runtime_error("create temporary WAL directory");
        }
        directory_ = created;
    }

    ~Fixture() {
        std::error_code error;
        std::filesystem::remove_all(directory_, error);
    }

    std::string path(const char* name) const { return (directory_ / name).string(); }

private:
    std::filesystem::path directory_;
};

struct Writer {
    tv_rec_wal_t* handle = nullptr;

    ~Writer() { tv_rec_wal_close(handle); }

    Writer() = default;
    Writer(const Writer&) = delete;
    Writer& operator=(const Writer&) = delete;
};

void require(bool condition, const char* message) {
    if (!condition) {
        throw std::runtime_error(message);
    }
}

std::array<tv_rec_gps_fix_t, 3> input() {
    std::array<tv_rec_gps_fix_t, 3> frames{};
    for (size_t i = 0u; i < frames.size(); ++i) {
        frames[i].timestamp_ms = 1'770'000'000'000LL + static_cast<int64_t>(i) * 1'000;
        frames[i].lat_deg = 52.51;
        frames[i].lon_deg = 13.35 + static_cast<double>(i) * 0.0001;
        frames[i].horizontal_accuracy_m = 5.0f;
        frames[i].speed_mps = 6.5f;
    }
    return frames;
}

void append(
    Writer& writer,
    const std::string& path,
    std::span<const tv_rec_gps_fix_t> frames
) {
    require(tv_rec_wal_open(path.c_str(), &writer.handle) == TV_REC_OK, "open native WAL");
    for (const auto& frame : frames) {
        require(tv_rec_wal_append_fix(writer.handle, &frame) == TV_REC_OK, "append native frame");
    }
}

void unchanged_session() {
    const Fixture fixture;
    const auto expected = input();
    Writer writer;
    append(writer, fixture.path("active.wal"), expected);
    Snapshot snapshot;
    require(tv_rec_wal_close_checked_snapshot_v1(&writer.handle, 0u, expected.data(), expected.size(), &snapshot.result)
                == TV_REC_OK,
            "matching snapshot and successful close");
    require(writer.handle == nullptr, "close consumes handle");
    require(snapshot.result.fix_count == expected.size(), "retain all frames");
    for (size_t i = 0u; i < expected.size(); ++i) {
        require(snapshot.result.fixes[i].timestamp_ms == expected[i].timestamp_ms &&
                snapshot.result.fixes[i].lat_deg == expected[i].lat_deg &&
                snapshot.result.fixes[i].lon_deg == expected[i].lon_deg, "retain ordered frame data");
    }
    Snapshot duplicate;
    require(tv_rec_wal_close_checked_snapshot_v1(&writer.handle, 0u, expected.data(), expected.size(), &duplicate.result)
                == TV_REC_ERR_INVALID_ARG,
            "duplicate close has no handle");
    require(duplicate.result.fixes == nullptr, "duplicate close returns no buffer");
}

void replaced_path_cannot_substitute_frames() {
    const Fixture fixture;
    const auto original = input();
    auto replacement = original;
    replacement[1].lat_deg += 0.001;
    const auto active_path = fixture.path("active.wal");
    const auto replacement_path = fixture.path("replacement.wal");
    Writer writer;
    Writer other;
    append(writer, active_path, original);
    append(other, replacement_path, replacement);
    const auto other_status = tv_rec_wal_close(other.handle);
    other.handle = nullptr;
    require(other_status == TV_REC_OK, "close replacement file");
    require(std::rename(replacement_path.c_str(), active_path.c_str()) == 0, "replace the active path");

    tv_rec_wal_recovery_t path_snapshot{};
    const auto path_status = tv_rec_wal_recover(active_path.c_str(), 0u, &path_snapshot);
    const bool sees_replacement = path_status == TV_REC_OK &&
        path_snapshot.fix_count == replacement.size() &&
        path_snapshot.dropped_corrupt_tail == 0u &&
        path_snapshot.fixes[1].lat_deg == replacement[1].lat_deg &&
        path_snapshot.fixes[2].timestamp_ms == original[2].timestamp_ms;
    tv_rec_wal_recovery_free(&path_snapshot);
    require(sees_replacement, "path reader sees valid replacement with equal count and terminal");

    Snapshot snapshot;
    require(tv_rec_wal_close_checked_snapshot_v1(
                &writer.handle, 0u, replacement.data(), replacement.size(), &snapshot.result) == TV_REC_ERR_CORRUPT_DATA,
            "supplied replacement sequence cannot attest the original writer descriptor");
    require(writer.handle == nullptr && snapshot.result.fixes == nullptr, "reject without returning confirmed frames");
}

void failed_close_retains_pending_wal(bool fsync) {
    const Fixture fixture;
    const auto expected = input();
    const auto path = fixture.path("active.wal");
    Writer writer;
    append(writer, path, expected);
    traverse::rec::test::fail_next_close(*writer.handle, fsync);
    Snapshot snapshot;
    require(tv_rec_wal_close_checked_snapshot_v1(
                &writer.handle, 0u, expected.data(), expected.size(), &snapshot.result) == TV_REC_ERR_IO,
            "injected terminal failure returns IO error");
    require(writer.handle == nullptr && snapshot.result.fixes == nullptr && snapshot.result.fix_count == 0u,
            "terminal failure consumes writer and returns empty output");
    Snapshot pending;
    require(tv_rec_wal_recover(path.c_str(), 0u, &pending.result) == TV_REC_OK &&
                pending.result.fix_count == expected.size(), "ordinary pending WAL remains");
}

void rejects_ineligible_writer() {
    const Fixture fixture;
    const auto expected = input();
    const auto path = fixture.path("existing.wal");
    Writer writer;
    append(writer, path, expected);
    const auto close_status = tv_rec_wal_close(writer.handle);
    writer.handle = nullptr;
    require(close_status == TV_REC_OK, "close ordinary writer");
    require(tv_rec_wal_open(path.c_str(), &writer.handle) == TV_REC_OK, "reopen ordinary WAL");
    Snapshot reopened;
    require(tv_rec_wal_close_checked_snapshot_v1(
                &writer.handle, 0u, expected.data(), expected.size(), &reopened.result) == TV_REC_ERR_CORRUPT_DATA,
            "exact data from a reopened file is ineligible");
    require(writer.handle == nullptr && reopened.result.fixes == nullptr, "reopen gives no snapshot");

    append(writer, fixture.path("failed-append.wal"), expected);
    require(tv_rec_wal_append_fix(writer.handle, nullptr) == TV_REC_ERR_INVALID_ARG, "reject failed append");
    Snapshot invalid_append;
    require(tv_rec_wal_close_checked_snapshot_v1(
                &writer.handle, 0u, expected.data(), expected.size(), &invalid_append.result) == TV_REC_ERR_CORRUPT_DATA,
            "a rejected append is sticky even when prior bytes still match");
    require(writer.handle == nullptr && invalid_append.result.fixes == nullptr, "failed append gives no snapshot");

    append(writer, fixture.path("limit.wal"), expected);
    Snapshot oversize;
    require(tv_rec_wal_close_checked_snapshot_v1(
                &writer.handle, 0u, expected.data(), 65'537u, &oversize.result) == TV_REC_ERR_INVALID_ARG,
            "reject count above cap before reading the expected buffer");
    require(writer.handle == nullptr && oversize.result.fixes == nullptr, "over-limit gives no snapshot");
}

} // namespace

int main(int argc, char** argv) {
    if (argc != 2) {
        return 2;
    }
    try {
        const std::string scenario = argv[1];
        if (scenario == "unchanged") {
            unchanged_session();
        } else if (scenario == "replaced_path") {
            replaced_path_cannot_substitute_frames();
        } else if (scenario == "fsync_failed") {
            failed_close_retains_pending_wal(true);
        } else if (scenario == "close_failed") {
            failed_close_retains_pending_wal(false);
        } else if (scenario == "ineligible") {
            rejects_ineligible_writer();
        } else {
            return 2;
        }
    } catch (const std::exception& error) {
        std::fprintf(stderr, "%s: %s\n", argv[1], error.what());
        return 1;
    }
    return 0;
}
