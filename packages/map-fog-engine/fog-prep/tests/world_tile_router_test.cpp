#include "tv_world_tile_router.h"

#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <limits>
#include <map>
#include <string>
#include <string_view>
#include <thread>
#include <unordered_set>
#include <vector>

namespace {

#define REQUIRE(cond, msg)                                                                  \
    do {                                                                                    \
        if (!(cond)) {                                                                      \
            std::fprintf(stderr, "FAIL [%s:%d]: %s\n", __FILE__, __LINE__, (msg));          \
            return 1;                                                                       \
        }                                                                                   \
    } while (0)

void append_le_u16(std::vector<uint8_t>& dst, uint16_t v) {
    dst.push_back(static_cast<uint8_t>(v & 0xffu));
    dst.push_back(static_cast<uint8_t>((v >> 8u) & 0xffu));
}

void append_le_u32(std::vector<uint8_t>& dst, uint32_t v) {
    dst.push_back(static_cast<uint8_t>(v & 0xffu));
    dst.push_back(static_cast<uint8_t>((v >> 8u) & 0xffu));
    dst.push_back(static_cast<uint8_t>((v >> 16u) & 0xffu));
    dst.push_back(static_cast<uint8_t>((v >> 24u) & 0xffu));
}

void append_le_u64(std::vector<uint8_t>& dst, uint64_t v) {
    append_le_u32(dst, static_cast<uint32_t>(v & 0xffffffffu));
    append_le_u32(dst, static_cast<uint32_t>((v >> 32u) & 0xffffffffu));
}

void append_varint(std::vector<uint8_t>& dst, uint64_t v) {
    while (v >= 0x80u) {
        dst.push_back(static_cast<uint8_t>((v & 0x7fu) | 0x80u));
        v >>= 7u;
    }
    dst.push_back(static_cast<uint8_t>(v));
}

void append_pb_bytes(std::vector<uint8_t>& dst, uint32_t field_num, const uint8_t* data, size_t len) {
    append_varint(dst, (static_cast<uint64_t>(field_num) << 3u) | 2u);
    append_varint(dst, len);
    dst.insert(dst.end(), data, data + len);
}

void append_pb_string(std::vector<uint8_t>& dst, uint32_t field_num, std::string_view s) {
    append_pb_bytes(dst, field_num, reinterpret_cast<const uint8_t*>(s.data()), s.size());
}

void append_pb_varint(std::vector<uint8_t>& dst, uint32_t field_num, uint64_t v) {
    append_varint(dst, (static_cast<uint64_t>(field_num) << 3u) | 0u);
    append_varint(dst, v);
}

uint32_t crc32_ieee(const uint8_t* data, size_t len) {
    uint32_t crc = 0xffffffffu;
    for (size_t i = 0u; i < len; ++i) {
        crc ^= data[i];
        for (int b = 0; b < 8; ++b) {
            crc = (crc >> 1u) ^ ((crc & 1u) ? 0xedb88320u : 0u);
        }
    }
    return ~crc;
}

// Valid RFC 1952 gzip wrapping stored RFC 1951 DEFLATE blocks (zero external -lz dep).
std::vector<uint8_t> gzip_compress_stored(const std::vector<uint8_t>& raw) {
    std::vector<uint8_t> out;
    out.reserve(raw.size() + 32u);
    const uint8_t hdr[10] = {0x1fu, 0x8bu, 0x08u, 0x00u, 0, 0, 0, 0, 0x00u, 0xffu};
    out.insert(out.end(), hdr, hdr + 10);

    size_t offset = 0u;
    do {
        const size_t chunk = std::min<size_t>(raw.size() - offset, 65535u);
        const bool is_final = (offset + chunk >= raw.size());
        out.push_back(is_final ? 0x01u : 0x00u);
        const auto len16 = static_cast<uint16_t>(chunk);
        append_le_u16(out, len16);
        append_le_u16(out, static_cast<uint16_t>(~len16));
        if (chunk > 0u) {
            out.insert(out.end(), raw.begin() + static_cast<std::ptrdiff_t>(offset),
                       raw.begin() + static_cast<std::ptrdiff_t>(offset + chunk));
        }
        offset += chunk;
    } while (offset < raw.size());

    append_le_u32(out, crc32_ieee(raw.data(), raw.size()));
    append_le_u32(out, static_cast<uint32_t>(raw.size() & 0xffffffffu));
    return out;
}

uint64_t test_zxy_to_tile_id(uint8_t z, uint32_t x, uint32_t y) {
    if (z == 0u) return 0u;
    const uint64_t n = 1ull << z;
    const uint64_t base = ((1ull << (2u * z)) - 1ull) / 3ull;
    uint64_t tx = x;
    uint64_t ty = y;
    uint64_t d = 0u;
    for (uint64_t s = n >> 1u; s > 0u; s >>= 1u) {
        const uint64_t rx = (tx & s) != 0u ? 1u : 0u;
        const uint64_t ry = (ty & s) != 0u ? 1u : 0u;
        d += s * s * ((3u * rx) ^ ry);
        if (ry == 0u) {
            if (rx == 1u) {
                tx = (n - 1u) - tx;
                ty = (n - 1u) - ty;
            }
            std::swap(tx, ty);
        }
    }
    return base + d;
}

struct TestMvtFeature {
    uint64_t id = 0u;
    bool has_id = false;
    uint32_t geom_type = 2u;  // 1=POINT, 2=LINESTRING, 3=POLYGON
    std::map<std::string, std::string> props;
    std::vector<uint8_t> raw_geom;
};

struct TestMvtLayer {
    std::string name;
    uint32_t extent = 4096u;
    uint32_t version = 2u;
    std::vector<TestMvtFeature> features;
};

std::vector<uint8_t> encode_mvt_value_string(std::string_view s) {
    std::vector<uint8_t> v;
    append_pb_string(v, 1u, s);
    return v;
}

std::vector<uint8_t> encode_mvt_tile(const std::vector<TestMvtLayer>& layers) {
    std::vector<uint8_t> tile;
    for (const auto& layer : layers) {
        std::vector<std::string> keys;
        std::map<std::string, uint32_t> key_map;
        std::vector<std::vector<uint8_t>> values;
        std::map<std::string, uint32_t> val_map;

        std::vector<uint8_t> layer_buf;
        append_pb_varint(layer_buf, 15u, layer.version);
        append_pb_string(layer_buf, 1u, layer.name);

        for (const auto& f : layer.features) {
            std::vector<uint8_t> fbuf;
            if (f.has_id) {
                append_pb_varint(fbuf, 1u, f.id);
            }
            std::vector<uint8_t> tags;
            for (const auto& [k, val] : f.props) {
                auto kit = key_map.find(k);
                uint32_t ki = 0u;
                if (kit == key_map.end()) {
                    ki = static_cast<uint32_t>(keys.size());
                    keys.push_back(k);
                    key_map[k] = ki;
                } else {
                    ki = kit->second;
                }
                auto vit = val_map.find(val);
                uint32_t vi = 0u;
                if (vit == val_map.end()) {
                    vi = static_cast<uint32_t>(values.size());
                    values.push_back(encode_mvt_value_string(val));
                    val_map[val] = vi;
                } else {
                    vi = vit->second;
                }
                append_varint(tags, ki);
                append_varint(tags, vi);
            }
            if (!tags.empty()) {
                append_pb_bytes(fbuf, 2u, tags.data(), tags.size());
            }
            append_pb_varint(fbuf, 3u, f.geom_type);
            if (!f.raw_geom.empty()) {
                append_pb_bytes(fbuf, 4u, f.raw_geom.data(), f.raw_geom.size());
            }
            append_pb_bytes(layer_buf, 2u, fbuf.data(), fbuf.size());
        }

        for (const auto& k : keys) {
            append_pb_string(layer_buf, 3u, k);
        }
        for (const auto& v : values) {
            append_pb_bytes(layer_buf, 4u, v.data(), v.size());
        }
        append_pb_varint(layer_buf, 5u, layer.extent);
        append_pb_bytes(tile, 3u, layer_buf.data(), layer_buf.size());
    }
    return tile;
}

bool read_varint_test(const uint8_t* data, size_t len, size_t& pos, uint64_t& out) {
    uint64_t res = 0u;
    unsigned shift = 0u;
    while (pos < len) {
        const uint8_t b = data[pos++];
        if (shift >= 64u) return false;
        res |= static_cast<uint64_t>(b & 0x7fu) << shift;
        if ((b & 0x80u) == 0u) {
            out = res;
            return true;
        }
        shift += 7u;
    }
    return false;
}

bool decode_mvt_tile(const uint8_t* data, size_t len, std::vector<TestMvtLayer>& out_layers) {
    out_layers.clear();
    size_t pos = 0u;
    while (pos < len) {
        uint64_t tag = 0u;
        if (!read_varint_test(data, len, pos, tag)) return false;
        const uint32_t fn = static_cast<uint32_t>(tag >> 3u);
        const uint32_t wt = static_cast<uint32_t>(tag & 7u);
        if (fn != 3u || wt != 2u) return false;
        uint64_t llen = 0u;
        if (!read_varint_test(data, len, pos, llen) || llen > len - pos) return false;
        const uint8_t* lp = data + pos;
        pos += static_cast<size_t>(llen);

        TestMvtLayer layer{};
        std::vector<std::string> keys;
        std::vector<std::string> values;
        std::vector<std::pair<const uint8_t*, size_t>> raw_feats;

        size_t lpos = 0u;
        while (lpos < llen) {
            uint64_t ltag = 0u;
            if (!read_varint_test(lp, static_cast<size_t>(llen), lpos, ltag)) return false;
            const uint32_t lfn = static_cast<uint32_t>(ltag >> 3u);
            const uint32_t lwt = static_cast<uint32_t>(ltag & 7u);
            if (lwt == 0u) {
                uint64_t v = 0u;
                if (!read_varint_test(lp, static_cast<size_t>(llen), lpos, v)) return false;
                if (lfn == 5u) layer.extent = static_cast<uint32_t>(v);
                if (lfn == 15u) layer.version = static_cast<uint32_t>(v);
            } else if (lwt == 2u) {
                uint64_t blen = 0u;
                if (!read_varint_test(lp, static_cast<size_t>(llen), lpos, blen) ||
                    blen > static_cast<size_t>(llen) - lpos) {
                    return false;
                }
                const uint8_t* bp = lp + lpos;
                lpos += static_cast<size_t>(blen);
                if (lfn == 1u) {
                    layer.name.assign(reinterpret_cast<const char*>(bp), static_cast<size_t>(blen));
                } else if (lfn == 2u) {
                    raw_feats.emplace_back(bp, static_cast<size_t>(blen));
                } else if (lfn == 3u) {
                    keys.emplace_back(reinterpret_cast<const char*>(bp), static_cast<size_t>(blen));
                } else if (lfn == 4u) {
                    size_t vpos = 0u;
                    uint64_t vtag = 0u;
                    uint64_t slen = 0u;
                    if (!read_varint_test(bp, static_cast<size_t>(blen), vpos, vtag) ||
                        vtag != ((1u << 3u) | 2u) ||
                        !read_varint_test(bp, static_cast<size_t>(blen), vpos, slen) ||
                        slen > static_cast<size_t>(blen) - vpos) {
                        return false;
                    }
                    values.emplace_back(reinterpret_cast<const char*>(bp + vpos), static_cast<size_t>(slen));
                }
            } else {
                return false;
            }
        }

        for (const auto& [fp, flen] : raw_feats) {
            TestMvtFeature feat{};
            size_t fpos = 0u;
            std::vector<uint32_t> tags;
            while (fpos < flen) {
                uint64_t ftag = 0u;
                if (!read_varint_test(fp, flen, fpos, ftag)) return false;
                const uint32_t ffn = static_cast<uint32_t>(ftag >> 3u);
                const uint32_t fwt = static_cast<uint32_t>(ftag & 7u);
                if (fwt == 0u) {
                    uint64_t v = 0u;
                    if (!read_varint_test(fp, flen, fpos, v)) return false;
                    if (ffn == 1u) {
                        feat.id = v;
                        feat.has_id = true;
                    } else if (ffn == 3u) {
                        feat.geom_type = static_cast<uint32_t>(v);
                    }
                } else if (fwt == 2u) {
                    uint64_t blen = 0u;
                    if (!read_varint_test(fp, flen, fpos, blen) || blen > flen - fpos) return false;
                    const uint8_t* bp = fp + fpos;
                    fpos += static_cast<size_t>(blen);
                    if (ffn == 2u) {
                        size_t tpos = 0u;
                        while (tpos < blen) {
                            uint64_t tv = 0u;
                            if (!read_varint_test(bp, static_cast<size_t>(blen), tpos, tv)) return false;
                            tags.push_back(static_cast<uint32_t>(tv));
                        }
                    } else if (ffn == 4u) {
                        feat.raw_geom.assign(bp, bp + blen);
                    }
                } else {
                    return false;
                }
            }
            if ((tags.size() & 1u) != 0u) return false;
            for (size_t i = 0u; i < tags.size(); i += 2u) {
                if (tags[i] >= keys.size() || tags[i + 1u] >= values.size()) return false;
                feat.props[keys[tags[i]]] = values[tags[i + 1u]];
            }
            layer.features.push_back(std::move(feat));
        }
        out_layers.push_back(std::move(layer));
    }
    return true;
}

struct PmTileEntrySpec {
    uint64_t tile_id = 0u;
    uint64_t run_length = 1u;
    std::vector<uint8_t> raw_mvt;
};

struct PmDirEntryRaw {
    uint64_t tile_id = 0u;
    uint64_t offset = 0u;
    uint64_t length = 0u;
    uint64_t run_length = 0u;
};

std::vector<uint8_t> encode_pmtiles_dir(const std::vector<PmDirEntryRaw>& entries, bool gzip_dir) {
    std::vector<uint8_t> dir;
    append_varint(dir, entries.size());
    uint64_t last_id = 0u;
    for (const auto& e : entries) {
        append_varint(dir, e.tile_id - last_id);
        last_id = e.tile_id;
    }
    for (const auto& e : entries) {
        append_varint(dir, e.run_length);
    }
    for (const auto& e : entries) {
        append_varint(dir, e.length);
    }
    for (size_t i = 0u; i < entries.size(); ++i) {
        if (i > 0u && entries[i].offset == entries[i - 1u].offset + entries[i - 1u].length) {
            append_varint(dir, 0u);
        } else {
            append_varint(dir, entries[i].offset + 1u);
        }
    }
    return gzip_dir ? gzip_compress_stored(dir) : dir;
}

bool write_synthetic_pmtiles(
    const std::filesystem::path& path,
    std::vector<PmTileEntrySpec> tiles,
    uint8_t min_zoom,
    uint8_t max_zoom,
    bool gzip_internal,
    bool gzip_tiles,
    bool use_leaf_dir
) {
    std::sort(tiles.begin(), tiles.end(), [](const PmTileEntrySpec& a, const PmTileEntrySpec& b) {
        return a.tile_id < b.tile_id;
    });

    std::vector<uint8_t> tile_blob;
    std::vector<PmDirEntryRaw> tile_dir_entries;
    for (const auto& t : tiles) {
        std::vector<uint8_t> stored = gzip_tiles ? gzip_compress_stored(t.raw_mvt) : t.raw_mvt;
        PmDirEntryRaw de{};
        de.tile_id = t.tile_id;
        de.offset = tile_blob.size();
        de.length = stored.size();
        de.run_length = t.run_length;
        tile_dir_entries.push_back(de);
        tile_blob.insert(tile_blob.end(), stored.begin(), stored.end());
    }

    std::vector<uint8_t> root_dir_bytes;
    std::vector<uint8_t> leaf_dirs_bytes;

    if (use_leaf_dir && !tile_dir_entries.empty()) {
        leaf_dirs_bytes = encode_pmtiles_dir(tile_dir_entries, gzip_internal);
        std::vector<PmDirEntryRaw> root_entries;
        PmDirEntryRaw leaf_ptr{};
        leaf_ptr.tile_id = tile_dir_entries.front().tile_id;
        leaf_ptr.offset = 0u;
        leaf_ptr.length = leaf_dirs_bytes.size();
        leaf_ptr.run_length = 0u;  // Leaf directory pointer
        root_entries.push_back(leaf_ptr);
        root_dir_bytes = encode_pmtiles_dir(root_entries, gzip_internal);
    } else {
        root_dir_bytes = encode_pmtiles_dir(tile_dir_entries, gzip_internal);
    }

    const uint64_t root_off = 127u;
    const uint64_t root_len = root_dir_bytes.size();
    const uint64_t meta_off = root_off + root_len;
    const uint64_t meta_len = 0u;
    const uint64_t leaf_off = meta_off + meta_len;
    const uint64_t leaf_len = leaf_dirs_bytes.size();
    const uint64_t data_off = leaf_off + leaf_len;
    const uint64_t data_len = tile_blob.size();

    std::vector<uint8_t> file;
    file.reserve(static_cast<size_t>(data_off + data_len));
    const char magic[8] = {'P', 'M', 'T', 'i', 'l', 'e', 's', 3};
    file.insert(file.end(), reinterpret_cast<const uint8_t*>(magic), reinterpret_cast<const uint8_t*>(magic) + 8);
    append_le_u64(file, root_off);
    append_le_u64(file, root_len);
    append_le_u64(file, meta_off);
    append_le_u64(file, meta_len);
    append_le_u64(file, leaf_off);
    append_le_u64(file, leaf_len);
    append_le_u64(file, data_off);
    append_le_u64(file, data_len);
    append_le_u64(file, tiles.size());
    append_le_u64(file, tiles.size());
    append_le_u64(file, tiles.size());
    file.push_back(1u);  // clustered
    file.push_back(gzip_internal ? 2u : 1u);
    file.push_back(gzip_tiles ? 2u : 1u);
    file.push_back(1u);  // MVT
    file.push_back(min_zoom);
    file.push_back(max_zoom);
    // Remaining 25 bytes (bbox + center) zero-padded to 127.
    while (file.size() < 127u) {
        file.push_back(0u);
    }
    file.insert(file.end(), root_dir_bytes.begin(), root_dir_bytes.end());
    file.insert(file.end(), leaf_dirs_bytes.begin(), leaf_dirs_bytes.end());
    file.insert(file.end(), tile_blob.begin(), tile_blob.end());

    std::ofstream ofs(path, std::ios::binary | std::ios::trunc);
    if (!ofs.is_open()) return false;
    ofs.write(reinterpret_cast<const char*>(file.data()), static_cast<std::streamsize>(file.size()));
    return ofs.good();
}

void tile_to_lon_lat_bbox(uint8_t z, uint32_t x, uint32_t y, double& min_lon, double& min_lat, double& max_lon, double& max_lat) {
    constexpr double kPi = 3.14159265358979323846;
    const double n = static_cast<double>(1ull << z);
    min_lon = (static_cast<double>(x) / n) * 360.0 - 180.0;
    max_lon = (static_cast<double>(x + 1u) / n) * 360.0 - 180.0;
    max_lat = std::atan(std::sinh(kPi * (1.0 - 2.0 * static_cast<double>(y) / n))) * 180.0 / kPi;
    min_lat = std::atan(std::sinh(kPi * (1.0 - 2.0 * static_cast<double>(y + 1u) / n))) * 180.0 / kPi;
}

}  // namespace

int main() {
    namespace fs = std::filesystem;
    const fs::path tmp_dir = fs::temp_directory_path() /
                             ("tv_world_tile_router_test_" + std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()));
    std::error_code ec;
    fs::create_directories(tmp_dir, ec);
    REQUIRE(!ec, "failed to create temp test dir");

    struct DirCleanup {
        fs::path p;
        ~DirCleanup() {
            std::error_code e;
            fs::remove_all(p, e);
        }
    } cleanup{tmp_dir};

    // 1. ABI version and max_open_files clamping.
    REQUIRE(tv_world_tile_router_abi_version() == TV_WORLD_TILE_ROUTER_ABI_VERSION, "ABI version mismatch");
    {
        tv_world_tile_router_t* r0 = tv_world_tile_router_create(0u);
        REQUIRE(r0 != nullptr && tv_world_tile_router_max_open_files(r0) == 16u, "default max_open_files must be 16");
        tv_world_tile_router_destroy(r0);

        tv_world_tile_router_t* r1 = tv_world_tile_router_create(1u);
        REQUIRE(r1 != nullptr && tv_world_tile_router_max_open_files(r1) == 4u, "min clamp must be 4");
        tv_world_tile_router_destroy(r1);

        tv_world_tile_router_t* r99 = tv_world_tile_router_create(99u);
        REQUIRE(r99 != nullptr && tv_world_tile_router_max_open_files(r99) == 32u, "max clamp must be 32");
        tv_world_tile_router_destroy(r99);
    }

    // 2. Build synthetic PMTiles v3 archives:
    //    - world_base (z0..z6)
    //    - pack_moscow (z10 interior + border tile, gzipped dir + gzipped tiles, leaf dir)
    //    - pack_mos_region (z10 border tile + outer tile, uncompressed dir + uncompressed tiles)
    const uint8_t z = 10u;
    const uint32_t x_border = 619u;
    const uint32_t y_border = 320u;
    const uint32_t x_moscow_only = 618u;
    const uint32_t y_moscow_only = 320u;

    double b_min_lon = 0, b_min_lat = 0, b_max_lon = 0, b_max_lat = 0;
    tile_to_lon_lat_bbox(z, x_border, y_border, b_min_lon, b_min_lat, b_max_lon, b_max_lat);
    double m_min_lon = 0, m_min_lat = 0, m_max_lon = 0, m_max_lat = 0;
    tile_to_lon_lat_bbox(z, x_moscow_only, y_moscow_only, m_min_lon, m_min_lat, m_max_lon, m_max_lat);
    const double mid_lon = 0.5 * (b_min_lon + b_max_lon);

    const std::vector<uint8_t> geom_shared = {0x09, 0x0a, 0x0a, 0x0a, 0x14, 0x00};
    const std::vector<uint8_t> geom_a_only = {0x09, 0x04, 0x04, 0x0a, 0x08, 0x08};
    const std::vector<uint8_t> geom_b_only = {0x09, 0x20, 0x20, 0x0a, 0x10, 0x06};
    const std::vector<uint8_t> geom_anon = {0x09, 0x30, 0x30};

    // Pack A (Moscow) border tile: layers "park" (exclusive) + "transportation" (shared)
    const std::vector<uint8_t> mvt_border_a = encode_mvt_tile({
        TestMvtLayer{
            "park", 4096u, 2u,
            {TestMvtFeature{501u, true, 3u, {{"class", "park"}, {"name", "Gorky"}}, geom_a_only}},
        },
        TestMvtLayer{
            "transportation", 4096u, 2u,
            {
                TestMvtFeature{1001u, true, 2u, {{"class", "primary"}, {"name", "MKAD"}}, geom_shared},
                TestMvtFeature{1002u, true, 2u, {{"class", "cycleway"}, {"surface", "asphalt"}}, geom_a_only},
                TestMvtFeature{0u, false, 1u, {{"kind", "gate"}}, geom_anon},
            },
        },
    });

    // Pack B (Moscow Oblast) border tile: layers "water" (exclusive) + "transportation" (shared with diff key/val order!)
    const std::vector<uint8_t> mvt_border_b = encode_mvt_tile({
        TestMvtLayer{
            "transportation", 4096u, 2u,
            {
                // Duplicate of (id=1001, type=2) -> must deduplicate cleanly!
                TestMvtFeature{1001u, true, 2u, {{"class", "primary"}, {"name", "MKAD"}}, geom_shared},
                // Unique road in Pack B with distinct key/value pairs
                TestMvtFeature{1003u, true, 2u, {{"surface", "gravel"}, {"ref", "A-107"}}, geom_b_only},
                // Duplicate anonymous feature (id=0, same geom + tags) -> must deduplicate!
                TestMvtFeature{0u, false, 1u, {{"kind", "gate"}}, geom_anon},
                // Distinct anonymous feature (same geom, different tag) -> must keep!
                TestMvtFeature{0u, false, 1u, {{"kind", "bridge"}}, geom_anon},
            },
        },
        TestMvtLayer{
            "water", 4096u, 2u,
            {TestMvtFeature{901u, true, 3u, {{"class", "river"}}, geom_b_only}},
        },
    });

    const std::vector<uint8_t> mvt_interior_a = encode_mvt_tile({
        TestMvtLayer{
            "building", 4096u, 2u,
            {TestMvtFeature{7001u, true, 3u, {{"height", "24"}}, geom_a_only}},
        },
    });

    const std::vector<uint8_t> mvt_world_base_z4 = encode_mvt_tile({
        TestMvtLayer{
            "place", 4096u, 2u,
            {TestMvtFeature{1u, true, 1u, {{"name", "Earth"}}, geom_anon}},
        },
    });

    const fs::path p_world = tmp_dir / "world_base.pmtiles";
    const fs::path p_moscow = tmp_dir / "ru-mow-moscow.pmtiles";
    const fs::path p_oblast = tmp_dir / "ru-mos-region.pmtiles";

    REQUIRE(write_synthetic_pmtiles(
                p_world,
                {{test_zxy_to_tile_id(4u, 9u, 5u), 1u, mvt_world_base_z4}},
                0u, 6u, true, true, false),
            "write world_base failed");
    REQUIRE(write_synthetic_pmtiles(
                p_moscow,
                {
                    {test_zxy_to_tile_id(z, x_moscow_only, y_moscow_only), 1u, mvt_interior_a},
                    {test_zxy_to_tile_id(z, x_border, y_border), 2u, mvt_border_a},
                },
                7u, 14u, true, true, true),
            "write moscow leaf-dir gzipped pmtiles failed");
    REQUIRE(write_synthetic_pmtiles(
                p_oblast,
                {{test_zxy_to_tile_id(z, x_border, y_border), 1u, mvt_border_b}},
                7u, 14u, false, false, false),
            "write oblast uncompressed pmtiles failed");

    tv_world_tile_router_t* router = tv_world_tile_router_create(16u);
    REQUIRE(router != nullptr, "router create failed");

    // Empty router returns NOT_FOUND.
    {
        tv_world_tile_result_t res{};
        REQUIRE(tv_world_tile_router_get_tile(router, z, x_moscow_only, y_moscow_only, &res) == TV_WORLD_TILE_NOT_FOUND,
                "empty router must return NOT_FOUND");
        REQUIRE(res.data == nullptr && res.len == 0u, "NOT_FOUND must leave data empty");
    }

    const std::string s_world = p_world.string();
    const std::string s_moscow = p_moscow.string();
    const std::string s_oblast = p_oblast.string();

    tv_world_pack_entry_t packs[3]{};
    packs[0] = tv_world_pack_entry_t{"world-base", s_world.c_str(), -180.0, -85.0, 180.0, 85.0, 1u, 0u, 1u, {0, 0}};
    packs[1] = tv_world_pack_entry_t{"ru-mow-moscow", s_moscow.c_str(), m_min_lon, m_min_lat, mid_lon, m_max_lat, 10u, 1u, 0u, {0, 0}};
    packs[2] = tv_world_pack_entry_t{"ru-mos-region", s_oblast.c_str(), mid_lon, b_min_lat, b_max_lon + 0.5, b_max_lat, 5u, 1u, 0u, {0, 0}};

    uint64_t gen1 = 0u;
    REQUIRE(tv_world_tile_router_set_packs(router, packs, 3u, &gen1) == TV_WORLD_TILE_OK, "set_packs failed");
    REQUIRE(gen1 == 1u && tv_world_tile_router_generation(router) == 1u, "generation must increment to 1");

    // 3. World base fallback at z4 (regional packs are z7..14 -> world_base serves z4!).
    {
        tv_world_tile_result_t res{};
        REQUIRE(tv_world_tile_router_get_tile(router, 4u, 9u, 5u, &res) == TV_WORLD_TILE_OK, "world_base fallback failed");
        REQUIRE(res.is_gzipped == 1u && res.was_merged == 0u && res.source_pack_count == 1u && res.generation == 1u,
                "world_base metadata mismatch");
        tv_world_tile_result_destroy(&res);
    }

    // 4. Interior tile zero-copy pass-through + benchmark (< 0.1 ms).
    const std::vector<uint8_t> expected_gzipped_interior = gzip_compress_stored(mvt_interior_a);
    double interior_avg_ms = 0.0;
    {
        tv_world_tile_result_t warmup{};
        REQUIRE(tv_world_tile_router_get_tile(router, z, x_moscow_only, y_moscow_only, &warmup) == TV_WORLD_TILE_OK,
                "interior warmup failed");
        REQUIRE(warmup.is_gzipped == 1u && warmup.was_merged == 0u && warmup.source_pack_count == 1u,
                "interior tile must be zero-copy gzipped pass-through");
        REQUIRE(warmup.len == expected_gzipped_interior.size() &&
                    std::memcmp(warmup.data, expected_gzipped_interior.data(), warmup.len) == 0,
                "interior pass-through bytes must match stored archive bytes exactly");
        tv_world_tile_result_destroy(&warmup);

        constexpr int kIters = 200;
        const auto t0 = std::chrono::steady_clock::now();
        for (int i = 0; i < kIters; ++i) {
            tv_world_tile_result_t r{};
            REQUIRE(tv_world_tile_router_get_tile(router, z, x_moscow_only, y_moscow_only, &r) == TV_WORLD_TILE_OK,
                    "interior bench failed");
            tv_world_tile_result_destroy(&r);
        }
        const auto t1 = std::chrono::steady_clock::now();
        interior_avg_ms = std::chrono::duration<double, std::milli>(t1 - t0).count() / kIters;
    }

    // 5. Border tile true layer-level MVT merge + vtzero uniqueness & tag remap verification + benchmark.
    double border_avg_ms = 0.0;
    {
        tv_world_tile_result_t res{};
        REQUIRE(tv_world_tile_router_get_tile(router, z, x_border, y_border, &res) == TV_WORLD_TILE_OK,
                "border merge get_tile failed");
        REQUIRE(res.was_merged == 1u && res.is_gzipped == 0u && res.source_pack_count == 2u && res.generation == 1u,
                "border merge metadata mismatch");

        std::vector<TestMvtLayer> decoded;
        REQUIRE(decode_mvt_tile(res.data, res.len, decoded), "merged MVT protobuf failed to decode");
        REQUIRE(decoded.size() == 3u, "expected exactly 3 unique layers: water, park, transportation");
        REQUIRE(decoded[0].name == "water" && decoded[1].name == "park" && decoded[2].name == "transportation",
                "layers must follow canonical OpenMapTiles order with 0 duplicate layer names");

        std::unordered_set<std::string> unique_names;
        for (const auto& l : decoded) {
            REQUIRE(unique_names.insert(l.name).second, "duplicate layer name found (breaks vtzero)");
        }

        const TestMvtLayer& trans = decoded[2];
        // Features: 1001 (deduped), 1002 (A), anon-gate (deduped), 1003 (B), anon-bridge (B) = 5 features.
        REQUIRE(trans.features.size() == 5u, "expected 5 deduplicated features in merged transportation layer");
        bool saw_1001 = false, saw_1002 = false, saw_1003 = false, saw_gate = false, saw_bridge = false;
        for (const auto& f : trans.features) {
            if (f.has_id && f.id == 1001u) {
                saw_1001 = (f.props.at("class") == "primary" && f.props.at("name") == "MKAD" && f.raw_geom == geom_shared);
            } else if (f.has_id && f.id == 1002u) {
                saw_1002 = (f.props.at("class") == "cycleway" && f.props.at("surface") == "asphalt" && f.raw_geom == geom_a_only);
            } else if (f.has_id && f.id == 1003u) {
                saw_1003 = (f.props.at("surface") == "gravel" && f.props.at("ref") == "A-107" && f.raw_geom == geom_b_only);
            } else if (!f.has_id && f.props.count("kind") && f.props.at("kind") == "gate") {
                saw_gate = (f.raw_geom == geom_anon);
            } else if (!f.has_id && f.props.count("kind") && f.props.at("kind") == "bridge") {
                saw_bridge = (f.raw_geom == geom_anon);
            }
        }
        REQUIRE(saw_1001 && saw_1002 && saw_1003 && saw_gate && saw_bridge,
                "merged transportation feature tags or raw geometry mismatch");
        tv_world_tile_result_destroy(&res);

        constexpr int kIters = 200;
        const auto t0 = std::chrono::steady_clock::now();
        for (int i = 0; i < kIters; ++i) {
            tv_world_tile_result_t r{};
            REQUIRE(tv_world_tile_router_get_tile(router, z, x_border, y_border, &r) == TV_WORLD_TILE_OK,
                    "border bench failed");
            tv_world_tile_result_destroy(&r);
        }
        const auto t1 = std::chrono::steady_clock::now();
        border_avg_ms = std::chrono::duration<double, std::milli>(t1 - t0).count() / kIters;
    }

    // 6. Nested superset fast-path: higher-priority unclipped inner pack strictly covers tile -> zero-copy pass-through!
    {
        tv_world_pack_entry_t nested[2]{};
        nested[0] = tv_world_pack_entry_t{"ru-mow-moscow-inner", s_moscow.c_str(), m_min_lon - 0.1, m_min_lat - 0.1, m_max_lon + 0.1, m_max_lat + 0.1, 20u, 0u, 0u, {0, 0}};
        nested[1] = tv_world_pack_entry_t{"ru-mos-region-outer", s_oblast.c_str(), m_min_lon - 2.0, m_min_lat - 2.0, m_max_lon + 2.0, m_max_lat + 2.0, 5u, 0u, 0u, {0, 0}};
        uint64_t gen2 = 0u;
        REQUIRE(tv_world_tile_router_set_packs(router, nested, 2u, &gen2) == TV_WORLD_TILE_OK && gen2 == 2u,
                "nested set_packs failed");

        tv_world_tile_result_t res{};
        REQUIRE(tv_world_tile_router_get_tile(router, z, x_moscow_only, y_moscow_only, &res) == TV_WORLD_TILE_OK,
                "nested interior get_tile failed");
        REQUIRE(res.was_merged == 0u && res.is_gzipped == 1u && res.source_pack_count == 1u && res.generation == 2u,
                "nested unclipped interior must take zero-copy pass-through");
        tv_world_tile_result_destroy(&res);
    }

    // 7. Adversarial inputs: path traversal, NaN/Inf bbox, z > 22, corrupt PMTiles, truncated MVT.
    {
        tv_world_pack_entry_t bad_traversal{"bad", "/tmp/../etc/passwd", 10.0, 10.0, 11.0, 11.0, 1u, 0u, 0u, {0, 0}};
        REQUIRE(tv_world_tile_router_set_packs(router, &bad_traversal, 1u, nullptr) == TV_WORLD_TILE_ERR_INVALID_ARG,
                "path traversal must be rejected");
        tv_world_pack_entry_t bad_nan{"bad2", s_moscow.c_str(), std::numeric_limits<double>::quiet_NaN(), 10.0, 11.0, 11.0, 1u, 0u, 0u, {0, 0}};
        REQUIRE(tv_world_tile_router_set_packs(router, &bad_nan, 1u, nullptr) == TV_WORLD_TILE_ERR_INVALID_ARG,
                "NaN bbox must be rejected");
        tv_world_pack_entry_t bad_inv{"bad3", s_moscow.c_str(), 12.0, 10.0, 11.0, 11.0, 1u, 0u, 0u, {0, 0}};
        REQUIRE(tv_world_tile_router_set_packs(router, &bad_inv, 1u, nullptr) == TV_WORLD_TILE_ERR_INVALID_ARG,
                "inverted bbox must be rejected");
        // Failed set_packs must preserve previous generation atomically!
        REQUIRE(tv_world_tile_router_generation(router) == 2u, "rejected set_packs must not mutate generation");

        tv_world_tile_result_t bad_res{};
        REQUIRE(tv_world_tile_router_get_tile(router, 23u, 0u, 0u, &bad_res) == TV_WORLD_TILE_ERR_INVALID_ARG,
                "z > 22 must be rejected");
        REQUIRE(tv_world_tile_router_get_tile(router, 4u, 16u, 0u, &bad_res) == TV_WORLD_TILE_ERR_INVALID_ARG,
                "x >= 2^z must be rejected");

        // Truncated/malformed MVT protobuf to tv_world_mvt_merge_tiles -> TV_WORLD_TILE_ERR_CORRUPT, 0 OOB/UB/leaks.
        const uint8_t garbage[] = {0x1au, 0x7fu, 0x01u, 0x02u, 0xffu};
        tv_world_mvt_slice_t bad_slice{garbage, sizeof(garbage)};
        REQUIRE(tv_world_mvt_merge_tiles(&bad_slice, 1u, &bad_res) == TV_WORLD_TILE_ERR_CORRUPT,
                "truncated MVT must return ERR_CORRUPT");
        REQUIRE(bad_res.data == nullptr && bad_res.len == 0u, "corrupt result must be null");

        // Corrupted PMTiles file + healthy sibling on border tile -> fail-safe returns healthy sibling!
        const fs::path p_corrupt = tmp_dir / "corrupt.pmtiles";
        {
            std::ofstream ofs(p_corrupt, std::ios::binary);
            ofs << "NOT_A_PMTILES_ARCHIVE_TRUNCATED";
        }
        const std::string s_corrupt = p_corrupt.string();
        tv_world_pack_entry_t mixed[2]{};
        mixed[0] = tv_world_pack_entry_t{"corrupt-pack", s_corrupt.c_str(), b_min_lon, b_min_lat, b_max_lon, b_max_lat, 50u, 1u, 0u, {0, 0}};
        mixed[1] = tv_world_pack_entry_t{"healthy-pack", s_oblast.c_str(), b_min_lon, b_min_lat, b_max_lon, b_max_lat, 10u, 1u, 0u, {0, 0}};
        REQUIRE(tv_world_tile_router_set_packs(router, mixed, 2u, nullptr) == TV_WORLD_TILE_OK,
                "mixed healthy+corrupt set_packs must succeed");
        tv_world_tile_result_t rescued{};
        REQUIRE(tv_world_tile_router_get_tile(router, z, x_border, y_border, &rescued) == TV_WORLD_TILE_OK,
                "healthy sibling must still serve border tile when other pack is corrupt");
        REQUIRE(rescued.source_pack_count == 1u && rescued.len == mvt_border_b.size(), "rescued tile mismatch");
        tv_world_tile_result_destroy(&rescued);

        // Regression test (Codex P1 #1): distinct clipped geometries sharing the same OSM feature id & geom_type
        // across neighboring .poly-clipped packs MUST both survive, while truly identical duplicates still dedup.
        {
            const std::vector<uint8_t> geom_west = {0x09, 0x02, 0x02, 0x0a, 0x06, 0x00};
            const std::vector<uint8_t> geom_east = {0x09, 0x08, 0x02, 0x0a, 0x06, 0x00};
            const std::vector<uint8_t> tile_west = encode_mvt_tile({
                TestMvtLayer{
                    "transportation", 4096u, 2u,
                    {
                        TestMvtFeature{4242u, true, 2u, {{"class", "secondary"}, {"name", "Border Rd"}}, geom_west},
                        TestMvtFeature{7777u, true, 2u, {{"class", "path"}, {"surface", "dirt"}}, geom_shared},
                    },
                },
            });
            const std::vector<uint8_t> tile_east = encode_mvt_tile({
                TestMvtLayer{
                    "transportation", 4096u, 2u,
                    {
                        // Same OSM id + geom_type, DIFFERENT clipped geometry -> MUST survive!
                        TestMvtFeature{4242u, true, 2u, {{"name", "Border Rd"}, {"class", "secondary"}}, geom_east},
                        // Same OSM id + geom_type + geometry + same tags (reversed order) -> MUST dedup!
                        TestMvtFeature{7777u, true, 2u, {{"surface", "dirt"}, {"class", "path"}}, geom_shared},
                    },
                },
            });
            tv_world_mvt_slice_t pair_slices[2] = {
                {tile_west.data(), tile_west.size()},
                {tile_east.data(), tile_east.size()},
            };
            tv_world_tile_result_t merged_res{};
            REQUIRE(tv_world_mvt_merge_tiles(pair_slices, 2u, &merged_res) == TV_WORLD_TILE_OK,
                    "tv_world_mvt_merge_tiles failed on same-id split-geometry border roads");
            std::vector<TestMvtLayer> split_layers;
            REQUIRE(decode_mvt_tile(merged_res.data, merged_res.len, split_layers),
                    "failed to decode split-geometry merged MVT");
            REQUIRE(split_layers.size() == 1u && split_layers[0].name == "transportation",
                    "expected single merged transportation layer");
            // 2 distinct geometries for id=4242 + 1 deduplicated feature for id=7777 = 3 features total.
            REQUIRE(split_layers[0].features.size() == 3u,
                    "both clipped geometries for shared id must survive while identical duplicate deduplicates");
            bool saw_west = false;
            bool saw_east = false;
            int count_7777 = 0;
            for (const auto& f : split_layers[0].features) {
                if (f.has_id && f.id == 4242u && f.geom_type == 2u) {
                    if (f.raw_geom == geom_west) saw_west = true;
                    if (f.raw_geom == geom_east) saw_east = true;
                } else if (f.has_id && f.id == 7777u) {
                    ++count_7777;
                }
            }
            REQUIRE(saw_west && saw_east && count_7777 == 1,
                    "merged layer must keep both west/east clipped segments of id=4242 and dedup id=7777");
            tv_world_tile_result_destroy(&merged_res);
        }

        // Regression test (Codex P1 #2): border tile where one pack has a feature with out-of-bounds tag indices
        // MUST be rejected during single-tile fallback validation so the healthy neighbor pack still renders.
        {
            std::vector<uint8_t> bad_feat;
            append_pb_varint(bad_feat, 1u, 9999u);
            std::vector<uint8_t> bad_tags;
            append_varint(bad_tags, 5u);  // key index 5 >= keys.size() (1)
            append_varint(bad_tags, 9u);  // value index 9 >= values.size() (1)
            append_pb_bytes(bad_feat, 2u, bad_tags.data(), bad_tags.size());
            append_pb_varint(bad_feat, 3u, 2u);
            append_pb_bytes(bad_feat, 4u, geom_a_only.data(), geom_a_only.size());

            std::vector<uint8_t> bad_layer;
            append_pb_varint(bad_layer, 15u, 2u);
            append_pb_string(bad_layer, 1u, "transportation");
            append_pb_bytes(bad_layer, 2u, bad_feat.data(), bad_feat.size());
            append_pb_string(bad_layer, 3u, "class");
            const std::vector<uint8_t> val_pb = encode_mvt_value_string("primary");
            append_pb_bytes(bad_layer, 4u, val_pb.data(), val_pb.size());
            append_pb_varint(bad_layer, 5u, 4096u);

            std::vector<uint8_t> corrupt_tags_mvt;
            append_pb_bytes(corrupt_tags_mvt, 3u, bad_layer.data(), bad_layer.size());

            // Direct single-tile validation via tv_world_mvt_merge_tiles must reject out-of-bounds tags too.
            tv_world_mvt_slice_t single_bad{corrupt_tags_mvt.data(), corrupt_tags_mvt.size()};
            tv_world_tile_result_t single_bad_res{};
            REQUIRE(tv_world_mvt_merge_tiles(&single_bad, 1u, &single_bad_res) == TV_WORLD_TILE_ERR_CORRUPT,
                    "single-tile merge must reject feature with out-of-bounds tag indices");
            REQUIRE(single_bad_res.data == nullptr && single_bad_res.len == 0u,
                    "rejected single-tile result must be empty");

            const fs::path p_oob_tags = tmp_dir / "oob-tags-pack.pmtiles";
            REQUIRE(write_synthetic_pmtiles(
                        p_oob_tags,
                        {{test_zxy_to_tile_id(z, x_border, y_border), 1u, corrupt_tags_mvt}},
                        7u, 14u, false, false, false),
                    "write oob-tags pmtiles failed");
            const std::string s_oob_tags = p_oob_tags.string();

            tv_world_pack_entry_t oob_mixed[2]{};
            oob_mixed[0] = tv_world_pack_entry_t{"oob-tags-pack", s_oob_tags.c_str(), b_min_lon, b_min_lat, mid_lon, b_max_lat, 50u, 1u, 0u, {0, 0}};
            oob_mixed[1] = tv_world_pack_entry_t{"healthy-neighbor", s_oblast.c_str(), mid_lon, b_min_lat, b_max_lon + 0.5, b_max_lat, 10u, 1u, 0u, {0, 0}};
            REQUIRE(tv_world_tile_router_set_packs(router, oob_mixed, 2u, nullptr) == TV_WORLD_TILE_OK,
                    "set_packs with oob-tags + healthy neighbor failed");

            tv_world_tile_result_t recovered{};
            REQUIRE(tv_world_tile_router_get_tile(router, z, x_border, y_border, &recovered) == TV_WORLD_TILE_OK,
                    "router fallback must drop oob-tags tile and return healthy neighbor tile");
            REQUIRE(recovered.source_pack_count == 1u && recovered.was_merged == 0u &&
                        recovered.len == mvt_border_b.size(),
                    "recovered healthy neighbor tile metadata/size mismatch");
            std::vector<TestMvtLayer> recovered_layers;
            REQUIRE(decode_mvt_tile(recovered.data, recovered.len, recovered_layers) && recovered_layers.size() == 2u,
                    "recovered healthy neighbor tile must decode cleanly");
            tv_world_tile_result_destroy(&recovered);
        }
    }

    tv_world_tile_router_destroy(router);

    // 8. 24 simultaneous packs with max_open_files = 8 + concurrent multi-threaded reads + live reloads (TSan proof).
    {
        constexpr size_t kNumPacks = 24u;
        constexpr uint32_t kFdCap = 8u;
        std::vector<std::string> ids(kNumPacks);
        std::vector<std::string> paths(kNumPacks);
        std::vector<uint32_t> tile_xs(kNumPacks);
        std::vector<tv_world_pack_entry_t> entries(kNumPacks);

        for (size_t i = 0u; i < kNumPacks; ++i) {
            ids[i] = "pack-" + std::to_string(i);
            const fs::path p = tmp_dir / (ids[i] + ".pmtiles");
            paths[i] = p.string();
            const uint32_t tx = 500u + static_cast<uint32_t>(i);
            const uint32_t ty = 320u;
            tile_xs[i] = tx;

            double lon0 = 0, lat0 = 0, lon1 = 0, lat1 = 0;
            tile_to_lon_lat_bbox(z, tx, ty, lon0, lat0, lon1, lat1);
            const std::vector<uint8_t> mvt = encode_mvt_tile({
                TestMvtLayer{
                    "place", 4096u, 2u,
                    {TestMvtFeature{100u + i, true, 1u, {{"pack", ids[i]}}, geom_anon}},
                },
            });
            REQUIRE(write_synthetic_pmtiles(
                        p,
                        {{test_zxy_to_tile_id(z, tx, ty), 1u, mvt}},
                        7u, 14u, false, (i % 2u) == 0u, false),
                    "write 24-pack stress pmtiles failed");
            entries[i] = tv_world_pack_entry_t{ids[i].c_str(), paths[i].c_str(), lon0, lat0, lon1, lat1, 10u, 0u, 0u, {0, 0}};
        }

        tv_world_tile_router_t* stress_router = tv_world_tile_router_create(kFdCap);
        REQUIRE(stress_router != nullptr && tv_world_tile_router_max_open_files(stress_router) == kFdCap,
                "stress router create failed");
        REQUIRE(tv_world_tile_router_set_packs(stress_router, entries.data(), entries.size(), nullptr) == TV_WORLD_TILE_OK,
                "24-pack set_packs failed");

        std::atomic<bool> failed{false};
        std::atomic<uint32_t> peak_fds{0u};
        std::atomic<bool> stop_writer{false};

        auto observe_fds = [&]() {
            const uint32_t cur = tv_world_tile_router_open_fd_count(stress_router);
            uint32_t prev = peak_fds.load(std::memory_order_relaxed);
            while (cur > prev && !peak_fds.compare_exchange_weak(prev, cur, std::memory_order_relaxed)) {
            }
            if (cur > kFdCap) {
                failed.store(true, std::memory_order_release);
            }
        };

        std::vector<std::thread> threads;
        for (int t = 0; t < 8; ++t) {
            threads.emplace_back([&, t]() {
                for (int iter = 0; iter < 60; ++iter) {
                    const size_t idx = (static_cast<size_t>(t) * 7u + static_cast<size_t>(iter)) % kNumPacks;
                    tv_world_tile_result_t r{};
                    const tv_world_tile_status_t st =
                        tv_world_tile_router_get_tile(stress_router, z, tile_xs[idx], 320u, &r);
                    observe_fds();
                    if (st != TV_WORLD_TILE_OK || r.data == nullptr || r.len == 0u) {
                        failed.store(true, std::memory_order_release);
                    }
                    tv_world_tile_result_destroy(&r);
                }
            });
        }

        std::thread writer([&]() {
            for (int r = 0; r < 6 && !stop_writer.load(std::memory_order_acquire); ++r) {
                if (tv_world_tile_router_set_packs(stress_router, entries.data(), entries.size(), nullptr) != TV_WORLD_TILE_OK) {
                    failed.store(true, std::memory_order_release);
                }
                observe_fds();
            }
        });

        for (auto& th : threads) th.join();
        stop_writer.store(true, std::memory_order_release);
        writer.join();

        REQUIRE(!failed.load(std::memory_order_acquire), "concurrent 24-pack stress test failed or exceeded FD cap");
        REQUIRE(peak_fds.load(std::memory_order_acquire) <= kFdCap, "peak open FDs exceeded max_open_files cap");

        tv_world_tile_router_destroy(stress_router);
        std::printf(
            "world_tile_router_test: PASS (interior=%.4f ms, border_merge=%.4f ms, 24-pack peak_fds=%u/%u)\n",
            interior_avg_ms,
            border_avg_ms,
            peak_fds.load(),
            kFdCap
        );
    }

    return 0;
}
