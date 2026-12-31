#pragma once

#include "route_internal.hpp"
#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>
#include <fcntl.h>
#include <memory>
#include <sys/stat.h>
#include <unistd.h>

namespace traverse::route::detail {

struct AccessFile {
    struct stat value{};

    bool matches(const struct stat& st) const {
        if (st.st_dev != value.st_dev || st.st_ino != value.st_ino || st.st_size != value.st_size) return false;
#if defined(__APPLE__)
        return st.st_ctimespec.tv_sec == value.st_ctimespec.tv_sec && st.st_ctimespec.tv_nsec == value.st_ctimespec.tv_nsec &&
               st.st_mtimespec.tv_sec == value.st_mtimespec.tv_sec && st.st_mtimespec.tv_nsec == value.st_mtimespec.tv_nsec;
#else
        return st.st_ctim.tv_sec == value.st_ctim.tv_sec && st.st_ctim.tv_nsec == value.st_ctim.tv_nsec &&
               st.st_mtim.tv_sec == value.st_mtim.tv_sec && st.st_mtim.tv_nsec == value.st_mtim.tv_nsec;
#endif
    }

    bool current(const std::string& path) const {
        struct stat st{};
        return ::lstat(path.c_str(), &st) == 0 && S_ISREG(st.st_mode) && matches(st);
    }
};

class BicycleIndex {
public:
    using Digest = std::array<uint8_t, 32>;

    bool current(const std::string& path, const std::string& epoch) const {
        return path == path_ && epoch == epoch_ && archive_.current(path_) && file_.current(path_ + ".tvba");
    }

    bool verify_contents(const std::string& path, const std::string& epoch, const Digest& graph) const {
        if (!current(path, epoch) || !same_digest(128, graph)) return false;
        Digest body{}, raw{};
        AccessFile file, archive;
        return read_file(path + ".tvba", file, body, nullptr) && file_.matches(file.value) &&
               epoch == "tvba1-" + Sha256::to_hex(body) &&
               read_file(path, archive, raw, nullptr) && archive_.matches(archive.value) &&
               same_digest(96, raw) && current(path, epoch);
    }

    bool load(const std::string& path, const std::string& epoch, const Digest& graph) {
        if (epoch.size() != 70 || epoch.compare(0, 6, "tvba1-") != 0) return false;
        Digest body{}, raw{};
        if (!read_file(path + ".tvba", file_, body, &bytes_) ||
            epoch != "tvba1-" + Sha256::to_hex(body) || bytes_.size() < kHeader ||
            std::memcmp(bytes_.data(), "TVBA0001", 8) != 0 || word(8) != 30903 || word(12) != 1 ||
            word(28) != 0x1e || !same_digest(128, graph)) return false;
        Digest lua{};
        std::memcpy(lua.data(), bytes_.data() + 32, lua.size());
        if (Sha256::to_hex(lua) != "78e9a0ba023c6e1a036ee587fce0a5958f1cff929995b5346582c3e85283f437" ||
            std::all_of(bytes_.begin() + 64, bytes_.begin() + 96, [](uint8_t b) { return b == 0; })) return false;
        const uint64_t ways = word(16), nodes = word(20), turns = word(24);
        if (!ways || !nodes || kHeader + ways * 32 + nodes * 24 + turns * 32 != bytes_.size()) return false;
        nodes_ = kHeader + ways * 32;
        turns_ = nodes_ + nodes * 24;
        if (!sorted(kHeader, nodes_, 32, true) || !sorted(nodes_, turns_, 24, true) ||
            !sorted(turns_, bytes_.size(), 32, false)) return false;
        for (size_t pos = kHeader; pos < nodes_; pos += 32) {
            for (const size_t offset : {8u, 16u}) {
                if (!find(nodes_, turns_, 24, decode_le_u64(bytes_.data() + pos + offset))) return false;
            }
        }
        for (size_t pos = turns_; pos < bytes_.size(); pos += 32) {
            if (!find(nodes_, turns_, 24, decode_le_u64(bytes_.data() + pos)) ||
                !covers(decode_le_u64(bytes_.data() + pos + 8)) ||
                !covers(decode_le_u64(bytes_.data() + pos + 16)) || (word(pos + 24) != 1 && word(pos + 24) != 2)) return false;
        }
        if (!read_file(path, archive_, raw, nullptr) || !same_digest(96, raw)) return false;
        path_ = path;
        epoch_ = epoch;
        return current(path, epoch);
    }

    // Only selects Valhalla stop semantics. Permission always comes from directed IDs.
    bool has_junction(const tv_route_coord_t& point) const {
        const auto latitude = static_cast<int32_t>(std::llround(point.lat * 1e7));
        const auto longitude = static_cast<int32_t>(std::llround(point.lon * 1e7));
        for (size_t pos = nodes_; pos < turns_; pos += 24) {
            if (static_cast<int32_t>(word(pos + 8)) == latitude &&
                static_cast<int32_t>(word(pos + 12)) == longitude) return true;
        }
        return false;
    }

    bool covers(uint64_t way) const { return find(kHeader, nodes_, 32, way) != nullptr; }

    struct Traversal {
        uint64_t way = 0, origin = 0, destination = 0;
        tv_route_access_reason_t edge = TV_ROUTE_ACCESS_INCOMPLETE;
        tv_route_access_reason_t start = TV_ROUTE_ACCESS_INCOMPLETE;
        tv_route_access_reason_t end = TV_ROUTE_ACCESS_INCOMPLETE;
    };

    Traversal traversal(uint64_t way, bool forward, double lat1, double lon1, double lat2, double lon2) const {
        const auto row = find(kHeader, nodes_, 32, way);
        if (!row) return {};
        const auto a = decode_le_u64(row + (forward ? 8 : 16));
        const auto b = decode_le_u64(row + (forward ? 16 : 8));
        const auto* start = node(a, lat1, lon1);
        const auto* end = node(b, lat2, lon2);
        if (!start || !end || a == b) return {};
        return {way, a, b, status(row + (forward ? 24 : 28)), status(start + 16), status(end + 16)};
    }

    tv_route_access_reason_t transition(const Traversal& a, const Traversal& b) const {
        if (!a.destination || a.destination != b.origin) return TV_ROUTE_ACCESS_INCOMPLETE;
        const auto* junction = find(nodes_, turns_, 24, a.destination);
        if (!junction || status(junction + 20) != TV_ROUTE_ACCESS_VERIFIED) return TV_ROUTE_ACCESS_INCOMPLETE;
        const auto* row = find(turns_, bytes_.size(), 32, a.destination);
        const auto* end = bytes_.data() + bytes_.size();
        for (; row && row < end && decode_le_u64(row) == a.destination; row += 32) {
            if (decode_le_u64(row + 8) != a.way) continue;
            const auto rule = decode_le_u32(row + 24);
            if (rule != 1 && rule != 2) return TV_ROUTE_ACCESS_INCOMPLETE;
            if ((decode_le_u64(row + 16) == b.way) == (rule == 1)) return TV_ROUTE_ACCESS_TURN;
        }
        return TV_ROUTE_ACCESS_VERIFIED;
    }

private:
    static constexpr size_t kHeader = 160;
    std::string path_, epoch_;
    AccessFile archive_, file_;
    std::vector<uint8_t> bytes_;
    size_t nodes_ = 0, turns_ = 0;

    static bool read_file(const std::string& path, AccessFile& identity, Digest& digest, std::vector<uint8_t>* data) {
        struct File { int fd; ~File() { if (fd >= 0) ::close(fd); } };
        File file{::open(path.c_str(), O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK)};
        if (file.fd < 0 || ::fstat(file.fd, &identity.value) || !S_ISREG(identity.value.st_mode) ||
            identity.value.st_size <= 0 || (data && identity.value.st_size > (64 << 20))) return false;
        if (data) data->resize(static_cast<size_t>(identity.value.st_size));
        std::array<uint8_t, 65536> buffer;
        Sha256 sha;
        off_t total = 0;
        while (total < identity.value.st_size) {
            const size_t size = std::min<off_t>(identity.value.st_size - total, buffer.size());
            const auto n = ::read(file.fd, buffer.data(), size);
            if (n <= 0) return false;
            sha.update(buffer.data(), static_cast<size_t>(n));
            if (data) std::memcpy(data->data() + total, buffer.data(), static_cast<size_t>(n));
            total += n;
        }
        digest = sha.finalize();
        return identity.current(path);
    }

    uint32_t word(size_t pos) const { return decode_le_u32(bytes_.data() + pos); }
    bool same_digest(size_t pos, const Digest& hash) const {
        return std::memcmp(bytes_.data() + pos, hash.data(), hash.size()) == 0;
    }
    bool sorted(size_t start, size_t end, size_t stride, bool unique) const {
        uint64_t previous = 0;
        for (size_t i = start; i < end; i += stride) {
            const auto id = decode_le_u64(bytes_.data() + i);
            if (!id || id < previous || (unique && id == previous)) return false;
            previous = id;
        }
        return true;
    }
    const uint8_t* find(size_t start, size_t end, size_t stride, uint64_t id) const {
        size_t lo = 0, hi = (end - start) / stride;
        while (lo < hi) {
            const size_t mid = (lo + hi) / 2;
            if (decode_le_u64(bytes_.data() + start + stride * mid) < id) lo = mid + 1;
            else hi = mid;
        }
        const size_t pos = start + stride * lo;
        return pos < end && decode_le_u64(bytes_.data() + pos) == id ? bytes_.data() + pos : nullptr;
    }
    const uint8_t* node(uint64_t id, double lat, double lon) const {
        const auto* row = find(nodes_, turns_, 24, id);
        if (!row || !std::isfinite(lat) || !std::isfinite(lon) ||
            std::abs(static_cast<int32_t>(decode_le_u32(row + 8)) - lat * 1e7) > 2 ||
            std::abs(static_cast<int32_t>(decode_le_u32(row + 12)) - lon * 1e7) > 2) return nullptr;
        return row;
    }
    static tv_route_access_reason_t status(const uint8_t* value) {
        const auto raw = decode_le_u32(value);
        return raw >= 2 && raw <= 9 ? static_cast<tv_route_access_reason_t>(raw) : TV_ROUTE_ACCESS_INCOMPLETE;
    }
};

} // namespace traverse::route::detail
