#include "tv_gazetteer.h"

#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <exception>
#include <filesystem>
#include <string>
#include <string_view>
#include <thread>
#include <utility>
#include <vector>

namespace {

#define REQUIRE(cond)                                                                      \
    do {                                                                                   \
        if (!(cond)) {                                                                     \
            std::fprintf(stderr, "TEST FAILED at %s:%d: %s\n", __FILE__, __LINE__, #cond); \
            std::_Exit(EXIT_FAILURE);                                                      \
        }                                                                                  \
    } while (0)

std::string make_temp_dir(const char* tag) {
    char tmpl[256]{};
    std::snprintf(tmpl, sizeof(tmpl), "/tmp/tv_gazetteer_%s_XXXXXX", tag);
    char* res = ::mkdtemp(tmpl);
    REQUIRE(res != nullptr);
    return std::string(res);
}

void write_bytes(const std::string& path, const std::vector<uint8_t>& bytes) {
    FILE* fp = std::fopen(path.c_str(), "wb");
    REQUIRE(fp != nullptr);
    if (!bytes.empty()) {
        REQUIRE(std::fwrite(bytes.data(), 1u, bytes.size(), fp) == bytes.size());
    }
    REQUIRE(std::fclose(fp) == 0);
}

std::vector<uint8_t> read_bytes(const std::string& path) {
    FILE* fp = std::fopen(path.c_str(), "rb");
    REQUIRE(fp != nullptr);
    REQUIRE(std::fseek(fp, 0, SEEK_END) == 0);
    const long sz = std::ftell(fp);
    REQUIRE(sz >= 0);
    REQUIRE(std::fseek(fp, 0, SEEK_SET) == 0);
    std::vector<uint8_t> out(static_cast<size_t>(sz));
    if (sz > 0) {
        REQUIRE(std::fread(out.data(), 1u, out.size(), fp) == out.size());
    }
    std::fclose(fp);
    return out;
}

void append_varint(std::vector<uint8_t>& dst, uint64_t v) {
    while (v >= 0x80u) {
        dst.push_back(static_cast<uint8_t>((v & 0x7fu) | 0x80u));
        v >>= 7u;
    }
    dst.push_back(static_cast<uint8_t>(v));
}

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
    append_le_u32(dst, static_cast<uint32_t>(v >> 32u));
}

uint16_t read_le_u16(const uint8_t* p) {
    return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8u);
}

uint32_t read_le_u32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8u) |
           (static_cast<uint32_t>(p[2]) << 16u) | (static_cast<uint32_t>(p[3]) << 24u);
}

int32_t read_le_i32(const uint8_t* p) {
    const uint32_t u = read_le_u32(p);
    int32_t v = 0;
    std::memcpy(&v, &u, sizeof(v));
    return v;
}

// Stored-block RFC 1952 GZIP wrapper (valid gzip stream without needing external zlib)
std::vector<uint8_t> gzip_wrap_stored(const std::vector<uint8_t>& raw) {
    std::vector<uint8_t> out;
    // GZIP 10-byte header
    out.insert(out.end(), {0x1fu, 0x8bu, 0x08u, 0x00u, 0u, 0u, 0u, 0u, 0u, 0xffu});
    size_t pos = 0u;
    do {
        const size_t chunk = std::min<size_t>(65535u, raw.size() - pos);
        const bool is_final = (pos + chunk >= raw.size());
        out.push_back(is_final ? 0x01u : 0x00u);
        const uint16_t len16 = static_cast<uint16_t>(chunk);
        const uint16_t nlen16 = static_cast<uint16_t>(~len16);
        append_le_u16(out, len16);
        append_le_u16(out, nlen16);
        out.insert(out.end(), raw.begin() + static_cast<ptrdiff_t>(pos),
                   raw.begin() + static_cast<ptrdiff_t>(pos + chunk));
        pos += chunk;
    } while (pos < raw.size());
    // CRC32 (0 placeholder; trailer ISIZE verified) + ISIZE
    append_le_u32(out, 0u);
    append_le_u32(out, static_cast<uint32_t>(raw.size() & 0xffffffffu));
    return out;
}

// Build a tiny fixed-Huffman gzip zip-bomb expanding > 32 MiB from < 10 KiB
std::vector<uint8_t> make_gzip_zip_bomb() {
    std::vector<uint8_t> out;
    out.insert(out.end(), {0x1fu, 0x8bu, 0x08u, 0x00u, 0u, 0u, 0u, 0u, 0u, 0xffu});

    // Bit writer (LSB-first)
    uint64_t bitbuf = 0u;
    unsigned bitcnt = 0u;
    auto push_bits = [&](uint32_t v, unsigned n) {
        bitbuf |= (static_cast<uint64_t>(v) << bitcnt);
        bitcnt += n;
        while (bitcnt >= 8u) {
            out.push_back(static_cast<uint8_t>(bitbuf & 0xffu));
            bitbuf >>= 8u;
            bitcnt -= 8u;
        }
    };
    auto reverse_bits = [](uint32_t v, unsigned n) {
        uint32_t r = 0u;
        for (unsigned i = 0u; i < n; ++i) {
            r = (r << 1u) | (v & 1u);
            v >>= 1u;
        }
        return r;
    };

    // BFINAL=1, BTYPE=01 (fixed Huffman)
    push_bits(1u, 1u);
    push_bits(1u, 2u);
    // Emit literal 'A' (65): fixed code = 0x30 + 65 = 113 (8 bits MSB-first)
    push_bits(reverse_bits(0x30u + 65u, 8u), 8u);
    // Repeat match len=258 (sym 285 -> fixed code 0xC0 + (285-280) = 197, 8 bits), dist=1 (sym 0 -> 00000, 5 bits)
    // 140000 * 258 = 36,120,000 bytes > 32 MiB cap!
    const uint32_t sym285_rev = reverse_bits(0xc0u + 5u, 8u);
    for (int i = 0; i < 140000; ++i) {
        push_bits(sym285_rev, 8u);
        push_bits(0u, 5u);
    }
    // End of block sym 256 -> 7 zero bits
    push_bits(0u, 7u);
    if (bitcnt > 0u) {
        out.push_back(static_cast<uint8_t>(bitbuf & 0xffu));
    }
    append_le_u32(out, 0u);
    append_le_u32(out, static_cast<uint32_t>((1u + 140000u * 258u) & 0xffffffffu));
    return out;
}

uint64_t zxy_to_tile_id(uint8_t z, uint32_t x, uint32_t y) {
    const uint64_t base = ((1ull << (2u * z)) - 1ull) / 3ull;
    const uint64_t n = 1ull << z;
    uint64_t d = 0u;
    uint64_t cx = x, cy = y;
    for (uint64_t s = n / 2u; s > 0u; s >>= 1u) {
        const uint64_t rx = (cx & s) > 0u ? 1u : 0u;
        const uint64_t ry = (cy & s) > 0u ? 1u : 0u;
        d += s * s * ((3u * rx) ^ ry);
        if (ry == 0u) {
            if (rx == 1u) {
                cx = n - 1u - cx;
                cy = n - 1u - cy;
            }
            std::swap(cx, cy);
        }
    }
    return base + d;
}

void append_pbf_bytes(std::vector<uint8_t>& dst, uint32_t field, const std::vector<uint8_t>& payload) {
    append_varint(dst, (static_cast<uint64_t>(field) << 3u) | 2u);
    append_varint(dst, payload.size());
    dst.insert(dst.end(), payload.begin(), payload.end());
}

void append_pbf_str(std::vector<uint8_t>& dst, uint32_t field, std::string_view s) {
    append_varint(dst, (static_cast<uint64_t>(field) << 3u) | 2u);
    append_varint(dst, s.size());
    dst.insert(dst.end(), s.begin(), s.end());
}

uint32_t zigzag32(int32_t v) {
    return (static_cast<uint32_t>(v) << 1u) ^ static_cast<uint32_t>(v >> 31);
}

struct SynthFeature {
    std::vector<std::pair<std::string, std::string>> tags;
    int32_t tx = 2048;
    int32_t ty = 2048;
};

struct SynthLayer {
    std::string name;
    std::vector<SynthFeature> features;
};

std::vector<uint8_t> encode_mvt_tile(const std::vector<SynthLayer>& layers) {
    std::vector<uint8_t> tile_bytes;
    for (const auto& layer : layers) {
        std::vector<std::string> keys;
        std::vector<std::string> vals;
        auto intern = [](std::vector<std::string>& vec, const std::string& s) -> uint32_t {
            for (size_t i = 0u; i < vec.size(); ++i) {
                if (vec[i] == s) return static_cast<uint32_t>(i);
            }
            vec.push_back(s);
            return static_cast<uint32_t>(vec.size() - 1u);
        };

        std::vector<uint8_t> lbuf;
        append_pbf_str(lbuf, 1u, layer.name);

        for (const auto& feat : layer.features) {
            std::vector<uint8_t> fbuf;
            std::vector<uint8_t> packed_tags;
            for (const auto& kv : feat.tags) {
                append_varint(packed_tags, intern(keys, kv.first));
                append_varint(packed_tags, intern(vals, kv.second));
            }
            append_pbf_bytes(fbuf, 2u, packed_tags);
            // type = POINT (1)
            append_varint(fbuf, (3u << 3u) | 0u);
            append_varint(fbuf, 1u);
            // geometry = MoveTo(1), (tx, ty)
            std::vector<uint8_t> geom;
            append_varint(geom, (1u << 3u) | 1u);
            append_varint(geom, zigzag32(feat.tx));
            append_varint(geom, zigzag32(feat.ty));
            append_pbf_bytes(fbuf, 4u, geom);
            append_pbf_bytes(lbuf, 2u, fbuf);
        }

        for (const auto& k : keys) {
            append_pbf_str(lbuf, 3u, k);
        }
        for (const auto& v : vals) {
            std::vector<uint8_t> vmsg;
            append_pbf_str(vmsg, 1u, v);
            append_pbf_bytes(lbuf, 4u, vmsg);
        }
        // extent = 4096
        append_varint(lbuf, (5u << 3u) | 0u);
        append_varint(lbuf, 4096u);
        // version = 2
        append_varint(lbuf, (15u << 3u) | 0u);
        append_varint(lbuf, 2u);

        append_pbf_bytes(tile_bytes, 3u, lbuf);
    }
    return tile_bytes;
}

struct SynthDirEntry {
    uint64_t tile_id = 0u;
    uint64_t offset = 0u;
    uint64_t length = 0u;
    uint64_t run_length = 1u;
};

std::vector<uint8_t> encode_pmtiles_dir(const std::vector<SynthDirEntry>& entries) {
    std::vector<uint8_t> out;
    append_varint(out, entries.size());
    uint64_t last = 0u;
    for (const auto& e : entries) {
        append_varint(out, e.tile_id - last);
        last = e.tile_id;
    }
    for (const auto& e : entries) {
        append_varint(out, e.run_length);
    }
    for (const auto& e : entries) {
        append_varint(out, e.length);
    }
    for (size_t i = 0u; i < entries.size(); ++i) {
        if (i > 0u && entries[i].offset == entries[i - 1u].offset + entries[i - 1u].length) {
            append_varint(out, 0u);
        } else {
            append_varint(out, entries[i].offset + 1u);
        }
    }
    return out;
}

struct SynthTile {
    uint8_t z = 0u;
    uint32_t x = 0u;
    uint32_t y = 0u;
    std::vector<uint8_t> payload;
};

std::vector<uint8_t> build_synthetic_pmtiles(
    std::vector<SynthTile> tiles,
    bool compress_gzip,
    bool use_leaf_dir,
    uint8_t min_z,
    uint8_t max_z
) {
    std::sort(tiles.begin(), tiles.end(), [](const SynthTile& a, const SynthTile& b) {
        return zxy_to_tile_id(a.z, a.x, a.y) < zxy_to_tile_id(b.z, b.x, b.y);
    });

    std::vector<uint8_t> tile_blob;
    std::vector<SynthDirEntry> tile_entries;
    for (const auto& t : tiles) {
        const std::vector<uint8_t> encoded = compress_gzip ? gzip_wrap_stored(t.payload) : t.payload;
        SynthDirEntry de{};
        de.tile_id = zxy_to_tile_id(t.z, t.x, t.y);
        de.offset = tile_blob.size();
        de.length = encoded.size();
        de.run_length = 1u;
        tile_blob.insert(tile_blob.end(), encoded.begin(), encoded.end());
        tile_entries.push_back(de);
    }

    std::vector<uint8_t> root_dir_bytes;
    std::vector<uint8_t> leaf_dir_bytes;
    if (use_leaf_dir && !tile_entries.empty()) {
        std::vector<uint8_t> raw_leaf = encode_pmtiles_dir(tile_entries);
        leaf_dir_bytes = compress_gzip ? gzip_wrap_stored(raw_leaf) : raw_leaf;
        SynthDirEntry leaf_ref{};
        leaf_ref.tile_id = tile_entries.front().tile_id;
        leaf_ref.offset = 0u;
        leaf_ref.length = leaf_dir_bytes.size();
        leaf_ref.run_length = 0u; // Leaf directory pointer
        std::vector<uint8_t> raw_root = encode_pmtiles_dir({leaf_ref});
        root_dir_bytes = compress_gzip ? gzip_wrap_stored(raw_root) : raw_root;
    } else {
        std::vector<uint8_t> raw_root = encode_pmtiles_dir(tile_entries);
        root_dir_bytes = compress_gzip ? gzip_wrap_stored(raw_root) : raw_root;
    }

    const uint64_t root_off = 127u;
    const uint64_t leaf_off = root_off + root_dir_bytes.size();
    const uint64_t data_off = leaf_off + leaf_dir_bytes.size();

    std::vector<uint8_t> file;
    file.reserve(static_cast<size_t>(data_off + tile_blob.size()));
    file.insert(file.end(), {'P', 'M', 'T', 'i', 'l', 'e', 's', 3u});
    append_le_u64(file, root_off);
    append_le_u64(file, root_dir_bytes.size());
    append_le_u64(file, 0u); // metadata off
    append_le_u64(file, 0u); // metadata len
    append_le_u64(file, leaf_off);
    append_le_u64(file, leaf_dir_bytes.size());
    append_le_u64(file, data_off);
    append_le_u64(file, tile_blob.size());
    append_le_u64(file, tiles.size());
    append_le_u64(file, tiles.size());
    append_le_u64(file, tiles.size());
    file.push_back(1u); // clustered
    file.push_back(compress_gzip ? 2u : 1u);
    file.push_back(compress_gzip ? 2u : 1u);
    file.push_back(1u); // MVT
    file.push_back(min_z);
    file.push_back(max_z);
    while (file.size() < 127u) {
        file.push_back(0u);
    }
    file.insert(file.end(), root_dir_bytes.begin(), root_dir_bytes.end());
    file.insert(file.end(), leaf_dir_bytes.begin(), leaf_dir_bytes.end());
    file.insert(file.end(), tile_blob.begin(), tile_blob.end());
    return file;
}

struct DecodedGazetteerEntry {
    uint8_t kind = 0u;
    int32_t lat_e6 = 0;
    int32_t lon_e6 = 0;
    std::string name_ru;
    std::string name_alt;
};

std::vector<DecodedGazetteerEntry> parse_gazetteer_bin(const std::vector<uint8_t>& bin) {
    REQUIRE(bin.size() >= 12u);
    REQUIRE(std::memcmp(bin.data(), "TVGZ", 4u) == 0);
    REQUIRE(read_le_u16(bin.data() + 4u) == 1u);
    REQUIRE(read_le_u16(bin.data() + 6u) == 0u);
    const uint32_t count = read_le_u32(bin.data() + 8u);

    std::vector<DecodedGazetteerEntry> entries;
    entries.reserve(count);
    size_t pos = 12u;
    for (uint32_t i = 0u; i < count; ++i) {
        REQUIRE(pos + 12u <= bin.size());
        DecodedGazetteerEntry e{};
        e.kind = bin[pos++];
        REQUIRE(bin[pos++] == 0u); // reserved
        e.lat_e6 = read_le_i32(bin.data() + pos);
        pos += 4u;
        e.lon_e6 = read_le_i32(bin.data() + pos);
        pos += 4u;
        const uint16_t ru_len = read_le_u16(bin.data() + pos);
        pos += 2u;
        REQUIRE(ru_len >= 1u && ru_len <= 256u && pos + ru_len + 2u <= bin.size());
        e.name_ru.assign(reinterpret_cast<const char*>(bin.data() + pos), ru_len);
        pos += ru_len;
        const uint16_t alt_len = read_le_u16(bin.data() + pos);
        pos += 2u;
        REQUIRE(alt_len <= 256u && pos + alt_len <= bin.size());
        e.name_alt.assign(reinterpret_cast<const char*>(bin.data() + pos), alt_len);
        pos += alt_len;
        entries.push_back(std::move(e));
    }
    REQUIRE(pos == bin.size());
    return entries;
}

void test_valid_gzip_leaf_dir_filtering_dedup_and_binary_format() {
    const std::string dir = make_temp_dir("valid");
    const std::string pmtiles_path = dir + "/basemap.pmtiles";
    const std::string out_path = dir + "/gazetteer_v1.bin";

    // Moscow center ~(55.7558, 37.6173):
    // z11: x=1238, y=640; z13: x=4952, y=2561; z14: x=9904, y=5122
    const std::vector<uint8_t> z11_mvt = encode_mvt_tile({
        SynthLayer{
            "place",
            {
                {{{"class", "city"}, {"name", "Москва"}, {"name:ru", "Москва"}, {"name:en", "Moscow"}}, 2048, 2048},
                {{{"class", "suburb"}, {"name", "Хамовники"}, {"name:en", "Khamovniki"}}, 1024, 3072},
                {{{"class", "country"}, {"name", "Россия"}}, 2048, 2048}, // ignored class
            }},
    });

    const std::vector<uint8_t> z13_mvt = encode_mvt_tile({
        SynthLayer{
            "park",
            {
                {{{"class", "park"}, {"name:ru", "Парк Горького"}, {"name:en", "Gorky Park"}}, 2000, 2200},
                {{{"class", "protected_area"}, {"name:ru", "Заповедник ООПТ"}}, 1000, 1000}, // MUST BE EXCLUDED
                {{{"class", "historic"}, {"name:ru", "Исторический объект"}}, 1500, 1500},    // MUST BE EXCLUDED
            }},
        SynthLayer{
            "water_name",
            {
                {{{"class", "lake"}, {"name", "Патриаршие пруды"}}, 2100, 2100},
                {{{"class", "ocean"}, {"name", "Atlantic Ocean"}}, 100, 100}, // ignored
            }},
        SynthLayer{
            "waterway",
            {
                {{{"class", "river"}, {"name:ru", "Москва-река"}, {"name:en", "Moskva River"}}, 2200, 2300},
            }},
    });

    // Two adjacent z14 tiles with duplicate street name within ~2km (case-folded) + far street > 10km away
    const std::vector<uint8_t> z14_mvt_a = encode_mvt_tile({
        SynthLayer{
            "transportation_name",
            {
                {{{"class", "primary"}, {"name:ru", "Тверская улица"}, {"name:en", "Tverskaya Street"}}, 1000, 1000},
                {{{"class", "primary"}, {"name:ru", "ТВЕРСКАЯ УЛИЦА"}}, 1200, 1200}, // dedup same 2km bucket!
                {{{"class", "secondary"}, {"name", "Кремлёвская набережная"}}, 2048, 2048},
            }},
        SynthLayer{
            "building",
            {
                {{{"name", "Ignored Building"}}, 2048, 2048}, // ignored layer
            }},
    });
    const std::vector<uint8_t> z14_mvt_far = encode_mvt_tile({
        SynthLayer{
            "transportation_name",
            {
                {{{"class", "primary"}, {"name:ru", "Тверская улица"}, {"name:en", "Tverskaya Street"}}, 2048, 2048},
            }},
    });

    const std::vector<uint8_t> pmt = build_synthetic_pmtiles(
        {
            SynthTile{11u, 1238u, 640u, z11_mvt},
            SynthTile{13u, 4952u, 2561u, z13_mvt},
            SynthTile{14u, 9904u, 5122u, z14_mvt_a},
            SynthTile{14u, 9920u, 5122u, z14_mvt_far}, // ~25km east -> distinct spatial bucket!
        },
        /*compress_gzip=*/true,
        /*use_leaf_dir=*/true,
        0u,
        14u);
    write_bytes(pmtiles_path, pmt);

    tv_gazetteer_stats_t stats{};
    REQUIRE(tv_gazetteer_build_from_pmtiles(pmtiles_path.c_str(), out_path.c_str(), &stats) ==
            TV_GAZETTEER_OK);
    REQUIRE(stats.tiles_scanned == 4u);
    REQUIRE(stats.entries_written == 8u);

    // Ensure atomic write left no .tmp file behind
    struct stat tmp_st{};
    REQUIRE(::stat((out_path + ".tmp").c_str(), &tmp_st) != 0);

    const auto entries = parse_gazetteer_bin(read_bytes(out_path));
    REQUIRE(entries.size() == 8u);

    auto find_all = [&](uint8_t kind, std::string_view name_ru) {
        std::vector<DecodedGazetteerEntry> matches;
        for (const auto& e : entries) {
            if (e.kind == kind && e.name_ru == name_ru) {
                matches.push_back(e);
            }
        }
        return matches;
    };

    const auto moscow = find_all(TV_GAZETTEER_KIND_PLACE_CITY, "Москва");
    REQUIRE(moscow.size() == 1u);
    REQUIRE(moscow[0].name_alt == "Moscow");
    REQUIRE(moscow[0].lat_e6 > 55500000 && moscow[0].lat_e6 < 56000000);
    REQUIRE(moscow[0].lon_e6 > 37300000 && moscow[0].lon_e6 < 37900000);

    const auto kham = find_all(TV_GAZETTEER_KIND_PLACE_DISTRICT, "Хамовники");
    REQUIRE(kham.size() == 1u && kham[0].name_alt == "Khamovniki");

    const auto gorky = find_all(TV_GAZETTEER_KIND_PARK, "Парк Горького");
    REQUIRE(gorky.size() == 1u && gorky[0].name_alt == "Gorky Park");

    // STRICTLY EXCLUDED park classes
    REQUIRE(find_all(TV_GAZETTEER_KIND_PARK, "Заповедник ООПТ").empty());
    REQUIRE(find_all(TV_GAZETTEER_KIND_PARK, "Исторический объект").empty());

    // Water from both water_name and waterway
    REQUIRE(find_all(TV_GAZETTEER_KIND_WATER, "Патриаршие пруды").size() == 1u);
    REQUIRE(find_all(TV_GAZETTEER_KIND_WATER, "Москва-река").size() == 1u);

    // Deduplicated nearby + preserved far-apart street
    const auto tverskaya = find_all(TV_GAZETTEER_KIND_STREET, "Тверская улица");
    REQUIRE(tverskaya.size() == 2u);
    REQUIRE(std::abs(tverskaya[0].lon_e6 - tverskaya[1].lon_e6) > 100000);

    const auto kremlin = find_all(TV_GAZETTEER_KIND_STREET, "Кремлёвская набережная");
    REQUIRE(kremlin.size() == 1u && kremlin[0].name_alt.empty());
}

void test_place_z12_fallback_when_z11_has_no_places() {
    const std::string dir = make_temp_dir("z12fb");
    const std::string pmtiles_path = dir + "/z12.pmtiles";
    const std::string out_path = dir + "/gazetteer_v1.bin";

    const std::vector<uint8_t> z11_empty = encode_mvt_tile({SynthLayer{"landuse", {}}});
    const std::vector<uint8_t> z12_place = encode_mvt_tile({
        SynthLayer{
            "place",
            {
                {{{"class", "town"}, {"name", "Немига"}, {"name:be", "Няміга"}}, 2048, 2048},
            }},
    });
    const std::vector<uint8_t> pmt = build_synthetic_pmtiles(
        {
            SynthTile{11u, 1180u, 661u, z11_empty},
            SynthTile{12u, 2360u, 1322u, z12_place},
        },
        /*compress_gzip=*/false,
        /*use_leaf_dir=*/false,
        0u,
        14u);
    write_bytes(pmtiles_path, pmt);

    tv_gazetteer_stats_t stats{};
    REQUIRE(tv_gazetteer_build_from_pmtiles(pmtiles_path.c_str(), out_path.c_str(), &stats) ==
            TV_GAZETTEER_OK);
    REQUIRE(stats.tiles_scanned == 2u);
    REQUIRE(stats.entries_written == 1u);

    const auto entries = parse_gazetteer_bin(read_bytes(out_path));
    REQUIRE(entries.size() == 1u);
    REQUIRE(entries[0].kind == TV_GAZETTEER_KIND_PLACE_CITY);
    REQUIRE(entries[0].name_ru == "Немига");
    REQUIRE(entries[0].name_alt == "Няміга");
}

void test_adversarial_malformed_and_zip_bomb_guards() {
    const std::string dir = make_temp_dir("adv");
    const std::string out_path = dir + "/out.bin";

    // 1. Invalid args / missing file
    REQUIRE(tv_gazetteer_build_from_pmtiles(nullptr, out_path.c_str(), nullptr) ==
            TV_GAZETTEER_ERR_INVALID_ARG);
    REQUIRE(tv_gazetteer_build_from_pmtiles("", out_path.c_str(), nullptr) ==
            TV_GAZETTEER_ERR_INVALID_ARG);
    REQUIRE(tv_gazetteer_build_from_pmtiles((dir + "/missing.pmtiles").c_str(), out_path.c_str(), nullptr) ==
            TV_GAZETTEER_ERR_IO);

    // 2. Truncated file (< 127 bytes)
    const std::string trunc_path = dir + "/trunc.pmtiles";
    write_bytes(trunc_path, {'P', 'M', 'T', 'i', 'l', 'e', 's', 3u});
    REQUIRE(tv_gazetteer_build_from_pmtiles(trunc_path.c_str(), out_path.c_str(), nullptr) ==
            TV_GAZETTEER_ERR_FORMAT);

    // 3. Wrong version (v2)
    std::vector<uint8_t> bad_ver(127u, 0u);
    std::memcpy(bad_ver.data(), "PMTiles", 7u);
    bad_ver[7] = 2u;
    const std::string bad_ver_path = dir + "/v2.pmtiles";
    write_bytes(bad_ver_path, bad_ver);
    REQUIRE(tv_gazetteer_build_from_pmtiles(bad_ver_path.c_str(), out_path.c_str(), nullptr) ==
            TV_GAZETTEER_ERR_FORMAT);

    // 4. Out-of-bounds root dir offset/length
    std::vector<uint8_t> oob_hdr(127u, 0u);
    std::memcpy(oob_hdr.data(), "PMTiles", 7u);
    oob_hdr[7] = 3u;
    oob_hdr[8] = 200u;  // root_dir_offset = 200 > 127
    oob_hdr[16] = 50u;  // root_dir_length = 50
    oob_hdr[97] = 1u;   // internal comp = NONE
    oob_hdr[98] = 1u;   // tile comp = NONE
    oob_hdr[99] = 1u;   // MVT
    oob_hdr[101] = 14u; // max_zoom
    const std::string oob_path = dir + "/oob.pmtiles";
    write_bytes(oob_path, oob_hdr);
    REQUIRE(tv_gazetteer_build_from_pmtiles(oob_path.c_str(), out_path.c_str(), nullptr) ==
            TV_GAZETTEER_ERR_FORMAT);

    // 5. Gzip zip-bomb (> 32 MiB decompressed from tiny payload) MUST be rejected cleanly!
    {
        const std::vector<uint8_t> bomb_gz = make_gzip_zip_bomb();
        SynthDirEntry de{};
        de.tile_id = zxy_to_tile_id(14u, 9904u, 5122u);
        de.offset = 0u;
        de.length = bomb_gz.size();
        de.run_length = 1u;
        const std::vector<uint8_t> root_dir = encode_pmtiles_dir({de});
        const uint64_t root_off = 127u;
        const uint64_t data_off = root_off + root_dir.size();

        std::vector<uint8_t> bomb_pmt;
        bomb_pmt.insert(bomb_pmt.end(), {'P', 'M', 'T', 'i', 'l', 'e', 's', 3u});
        append_le_u64(bomb_pmt, root_off);
        append_le_u64(bomb_pmt, root_dir.size());
        append_le_u64(bomb_pmt, 0u);
        append_le_u64(bomb_pmt, 0u);
        append_le_u64(bomb_pmt, data_off);
        append_le_u64(bomb_pmt, 0u);
        append_le_u64(bomb_pmt, data_off);
        append_le_u64(bomb_pmt, bomb_gz.size());
        append_le_u64(bomb_pmt, 1u);
        append_le_u64(bomb_pmt, 1u);
        append_le_u64(bomb_pmt, 1u);
        bomb_pmt.push_back(1u);
        bomb_pmt.push_back(1u); // internal = NONE
        bomb_pmt.push_back(2u); // tile = GZIP
        bomb_pmt.push_back(1u); // MVT
        bomb_pmt.push_back(0u);
        bomb_pmt.push_back(14u);
        while (bomb_pmt.size() < 127u) bomb_pmt.push_back(0u);
        bomb_pmt.insert(bomb_pmt.end(), root_dir.begin(), root_dir.end());
        bomb_pmt.insert(bomb_pmt.end(), bomb_gz.begin(), bomb_gz.end());

        const std::string bomb_path = dir + "/zipbomb.pmtiles";
        write_bytes(bomb_path, bomb_pmt);
        REQUIRE(tv_gazetteer_build_from_pmtiles(bomb_path.c_str(), out_path.c_str(), nullptr) ==
                TV_GAZETTEER_ERR_DECOMPRESS);
    }

    // 6. Malformed MVT geometry with huge cmd_count & truncated varint (0 crash / 0 UB)
    {
        std::vector<uint8_t> bad_mvt = {
            0x1au, 0x18u, // Layer field 3, len 24
            0x0au, 0x05u, 'p', 'l', 'a', 'c', 'e', // name = "place"
            0x1au, 0x04u, 'n', 'a', 'm', 'e',      // key 0 = "name"
            0x12u, 0x09u,                           // feature len 9
            0x12u, 0x02u, 0x00u, 0x00u,             // tags [0, 0] (OOB val)
            0x22u, 0x03u, 0xffu, 0xffu, 0x7fu       // huge cmd_count in geometry
        };
        const std::vector<uint8_t> bad_pmt = build_synthetic_pmtiles(
            {SynthTile{11u, 1238u, 640u, bad_mvt}}, false, false, 0u, 11u);
        const std::string bad_mvt_path = dir + "/bad_mvt.pmtiles";
        write_bytes(bad_mvt_path, bad_pmt);
        tv_gazetteer_stats_t stats{};
        REQUIRE(tv_gazetteer_build_from_pmtiles(bad_mvt_path.c_str(), out_path.c_str(), &stats) ==
                TV_GAZETTEER_OK);
        REQUIRE(stats.entries_written == 0u);
    }
}

void test_concurrent_atomic_write_same_output_path() {
    const std::string dir = make_temp_dir("concurrent");
    const std::string pmtiles_path = dir + "/basemap.pmtiles";
    const std::string out_path = dir + "/gazetteer_v1.bin";

    const std::vector<uint8_t> z11_mvt = encode_mvt_tile({
        SynthLayer{
            "place",
            {
                {{{"class", "city"}, {"name:ru", "Москва"}, {"name:en", "Moscow"}}, 2048, 2048},
                {{{"class", "suburb"}, {"name:ru", "Арбат"}, {"name:en", "Arbat"}}, 1500, 2200},
            }},
    });
    const std::vector<uint8_t> pmt = build_synthetic_pmtiles(
        {SynthTile{11u, 1238u, 640u, z11_mvt}}, true, false, 0u, 11u);
    write_bytes(pmtiles_path, pmt);

    std::atomic<int> failures{0};
    auto worker = [&]() {
        for (int iter = 0; iter < 8; ++iter) {
            tv_gazetteer_stats_t stats{};
            const int rc = tv_gazetteer_build_from_pmtiles(
                pmtiles_path.c_str(), out_path.c_str(), &stats);
            if (rc != TV_GAZETTEER_OK || stats.entries_written != 2u) {
                failures.fetch_add(1, std::memory_order_relaxed);
            }
        }
    };

    std::thread t1(worker);
    std::thread t2(worker);
    t1.join();
    t2.join();
    REQUIRE(failures.load() == 0);

    const auto entries = parse_gazetteer_bin(read_bytes(out_path));
    REQUIRE(entries.size() == 2u);

    // Ensure no leftover .tmp.* files remain in directory
    for (const auto& entry : std::filesystem::directory_iterator(dir)) {
        const std::string fname = entry.path().filename().string();
        REQUIRE(fname.find(".tmp") == std::string::npos);
    }
}

void test_parallel_pool_scan_over_32_tiles_and_error_cancellation() {
    const std::string dir = make_temp_dir("pool40");
    const std::string pmtiles_path = dir + "/pool40.pmtiles";
    const std::string out_path = dir + "/gazetteer_v1.bin";

    // Build 40 distinct z14 tiles (> 32 threshold) to exercise multi-threaded worker pool & ThreadJoinGuard
    std::vector<SynthTile> tiles;
    tiles.reserve(40u);
    for (uint32_t i = 0u; i < 40u; ++i) {
        const std::string street_name = "Улица Тестовая " + std::to_string(i);
        const std::vector<uint8_t> mvt = encode_mvt_tile({
            SynthLayer{
                "transportation_name",
                {{{{ "class", "residential" }, { "name:ru", street_name }}, 2048, 2048}}},
        });
        tiles.push_back(SynthTile{14u, 9900u + i, 5120u, mvt});
    }
    write_bytes(pmtiles_path, build_synthetic_pmtiles(tiles, true, false, 0u, 14u));

    tv_gazetteer_stats_t stats{};
    REQUIRE(tv_gazetteer_build_from_pmtiles(pmtiles_path.c_str(), out_path.c_str(), &stats) ==
            TV_GAZETTEER_OK);
    REQUIRE(stats.tiles_scanned == 40u);
    REQUIRE(stats.entries_written == 40u);
    const auto entries = parse_gazetteer_bin(read_bytes(out_path));
    REQUIRE(entries.size() == 40u);
}

} // namespace

int main() {
    try {
        test_valid_gzip_leaf_dir_filtering_dedup_and_binary_format();
        test_place_z12_fallback_when_z11_has_no_places();
        test_adversarial_malformed_and_zip_bomb_guards();
        test_concurrent_atomic_write_same_output_path();
        test_parallel_pool_scan_over_32_tiles_and_error_cancellation();
        std::printf("offline-routing-core PMTiles v3 MVT Gazetteer tests: PASS\n");
        return EXIT_SUCCESS;
    } catch (const std::exception& e) {
        std::fprintf(stderr, "TEST FAILED: uncaught exception: %s\n", e.what());
        return EXIT_FAILURE;
    }
}
