#include "tv_gazetteer.h"

#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <array>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <new>
#include <string>
#include <string_view>
#include <thread>
#include <unordered_map>
#include <utility>
#include <vector>

namespace traverse::gazetteer::detail {

namespace {

constexpr size_t kPmTilesHeaderSize = 127u;
constexpr uint8_t kPmTilesCompNone = 1u;
constexpr uint8_t kPmTilesCompGzip = 2u;
constexpr uint8_t kPmTilesTypeMvt = 1u;
constexpr uint8_t kMaxSupportedZoom = 24u;
constexpr int kMaxDirDepth = 4;
constexpr uint64_t kMaxDirEntries = 500000ull;
constexpr size_t kMaxLeafDirsVisited = 16384u;
constexpr size_t kMaxDirDecompressedBytes = size_t{16} * 1024u * 1024u;
constexpr size_t kMaxTileDecompressedBytes = size_t{32} * 1024u * 1024u;
constexpr uint64_t kMaxRunExpansion = 4096ull;
constexpr size_t kMaxNameBytes = 256u;
constexpr size_t kMaxMvtVerticesPerFeature = 65536u;
constexpr double kPi = 3.14159265358979323846;

constexpr uint8_t kLayerPlace = 1u << 0u;
constexpr uint8_t kLayerPark = 1u << 1u;
constexpr uint8_t kLayerWater = 1u << 2u;
constexpr uint8_t kLayerStreet = 1u << 3u;

uint16_t read_le_u16(const uint8_t* p) noexcept {
    return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8u);
}

uint32_t read_le_u32(const uint8_t* p) noexcept {
    return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8u) |
           (static_cast<uint32_t>(p[2]) << 16u) | (static_cast<uint32_t>(p[3]) << 24u);
}

uint64_t read_le_u64(const uint8_t* p) noexcept {
    return static_cast<uint64_t>(read_le_u32(p)) | (static_cast<uint64_t>(read_le_u32(p + 4u)) << 32u);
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

void append_le_i32(std::vector<uint8_t>& dst, int32_t v) {
    uint32_t u = 0u;
    std::memcpy(&u, &v, sizeof(u));
    append_le_u32(dst, u);
}

bool check_slice(uint64_t offset, uint64_t length, uint64_t total_size) noexcept {
    return offset <= total_size && length <= total_size - offset;
}

bool read_varint(const uint8_t* data, size_t len, size_t& pos, uint64_t& out) noexcept {
    uint64_t result = 0u;
    unsigned shift = 0u;
    while (pos < len) {
        const uint8_t b = data[pos++];
        if (shift >= 64u || (shift == 63u && (b & 0x7fu) > 1u)) {
            return false;
        }
        result |= static_cast<uint64_t>(b & 0x7fu) << shift;
        if ((b & 0x80u) == 0u) {
            out = result;
            return true;
        }
        shift += 7u;
    }
    return false;
}

// ---------------------------------------------------------------------------
// Self-contained fast table-driven RFC 1951 (DEFLATE) + RFC 1952 (GZIP)
// Zero external -lz link dependency across standalone, unified, Android & iOS.
// ---------------------------------------------------------------------------

constexpr unsigned kHuffFastBits = 10u;
constexpr size_t kHuffFastSize = 1u << kHuffFastBits;
constexpr unsigned kHuffMaxBits = 15u;

struct HuffTable {
    std::array<uint16_t, kHuffFastSize> fast{}; // bits 0..3 = len (0=slow), bits 4..15 = sym
    std::array<uint16_t, kHuffMaxBits + 2u> count{};
    std::array<uint16_t, kHuffMaxBits + 2u> first_code{};
    std::array<uint16_t, kHuffMaxBits + 2u> first_sym{};
    std::array<uint16_t, 288u> symbols{};
    unsigned max_len = 0u;

    bool build(const uint8_t* lengths, size_t num_syms) noexcept {
        count.fill(0u);
        fast.fill(0u);
        max_len = 0u;
        for (size_t i = 0u; i < num_syms; ++i) {
            const uint8_t l = lengths[i];
            if (l > kHuffMaxBits) {
                return false;
            }
            if (l > 0u) {
                ++count[l];
                if (l > max_len) {
                    max_len = l;
                }
            }
        }
        if (max_len == 0u) {
            return false;
        }

        int left = 1;
        for (unsigned bits = 1u; bits <= kHuffMaxBits; ++bits) {
            left = (left << 1) - static_cast<int>(count[bits]);
            if (left < 0) {
                return false;
            }
        }

        uint32_t code = 0u;
        uint16_t sym_idx = 0u;
        std::array<uint16_t, kHuffMaxBits + 2u> next_sym{};
        for (unsigned bits = 1u; bits <= kHuffMaxBits; ++bits) {
            code = (code + count[bits - 1u]) << 1u;
            first_code[bits] = static_cast<uint16_t>(code);
            first_sym[bits] = sym_idx;
            next_sym[bits] = sym_idx;
            sym_idx = static_cast<uint16_t>(sym_idx + count[bits]);
        }

        auto reverse_bits = [](uint32_t v, unsigned bits) noexcept -> uint32_t {
            uint32_t r = 0u;
            for (unsigned i = 0u; i < bits; ++i) {
                r = (r << 1u) | (v & 1u);
                v >>= 1u;
            }
            return r;
        };

        std::array<uint32_t, kHuffMaxBits + 2u> cur_code{};
        for (unsigned bits = 1u; bits <= kHuffMaxBits; ++bits) {
            cur_code[bits] = first_code[bits];
        }

        for (size_t s = 0u; s < num_syms; ++s) {
            const unsigned len = lengths[s];
            if (len == 0u) {
                continue;
            }
            const uint16_t idx = next_sym[len]++;
            if (idx >= symbols.size()) {
                return false;
            }
            symbols[idx] = static_cast<uint16_t>(s);
            const uint32_t c = cur_code[len]++;
            if (len <= kHuffFastBits) {
                const uint32_t rev = reverse_bits(c, len);
                const uint16_t entry = static_cast<uint16_t>((s << 4u) | len);
                const uint32_t step = 1u << len;
                for (uint32_t f = rev; f < kHuffFastSize; f += step) {
                    fast[f] = entry;
                }
            }
        }
        return true;
    }
};

struct BitReader {
    const uint8_t* data = nullptr;
    size_t len = 0u;
    size_t pos = 0u;
    uint64_t bitbuf = 0u;
    unsigned bitcnt = 0u;

    void refill() noexcept {
        while (bitcnt <= 56u && pos < len) {
            bitbuf |= static_cast<uint64_t>(data[pos++]) << bitcnt;
            bitcnt += 8u;
        }
    }

    bool read_bits(unsigned n, uint32_t& out) noexcept {
        if (n == 0u) {
            out = 0u;
            return true;
        }
        if (bitcnt < n) {
            refill();
            if (bitcnt < n) {
                return false;
            }
        }
        out = static_cast<uint32_t>(bitbuf & ((1ull << n) - 1ull));
        bitbuf >>= n;
        bitcnt -= n;
        return true;
    }

    void align_byte() noexcept {
        const unsigned drop = bitcnt & 7u;
        bitbuf >>= drop;
        bitcnt -= drop;
    }

    size_t bytes_consumed() const noexcept {
        return pos - (bitcnt / 8u);
    }

    bool decode_symbol(const HuffTable& tbl, uint16_t& out_sym) noexcept {
        if (bitcnt < kHuffMaxBits) {
            refill();
        }
        const uint16_t fast_entry = tbl.fast[bitbuf & (kHuffFastSize - 1u)];
        if (fast_entry != 0u) {
            const unsigned blen = fast_entry & 0xfu;
            if (bitcnt < blen) {
                return false;
            }
            bitbuf >>= blen;
            bitcnt -= blen;
            out_sym = static_cast<uint16_t>(fast_entry >> 4u);
            return true;
        }
        uint32_t code = 0u;
        for (unsigned bits = 1u; bits <= tbl.max_len; ++bits) {
            if (bitcnt == 0u) {
                refill();
                if (bitcnt == 0u) {
                    return false;
                }
            }
            code = (code << 1u) | static_cast<uint32_t>(bitbuf & 1u);
            bitbuf >>= 1u;
            --bitcnt;
            const uint32_t cnt = tbl.count[bits];
            if (cnt > 0u) {
                const uint32_t first = tbl.first_code[bits];
                if (code >= first && (code - first) < cnt) {
                    const uint32_t idx = tbl.first_sym[bits] + (code - first);
                    if (idx >= tbl.symbols.size()) {
                        return false;
                    }
                    out_sym = tbl.symbols[idx];
                    return true;
                }
            }
        }
        return false;
    }
};

struct FixedTables {
    HuffTable litlen;
    HuffTable dist;

    FixedTables() noexcept {
        uint8_t ll[288]{};
        for (size_t i = 0u; i <= 143u; ++i) ll[i] = 8u;
        for (size_t i = 144u; i <= 255u; ++i) ll[i] = 9u;
        for (size_t i = 256u; i <= 279u; ++i) ll[i] = 7u;
        for (size_t i = 280u; i <= 287u; ++i) ll[i] = 8u;
        litlen.build(ll, 288u);

        uint8_t dl[32]{};
        for (size_t i = 0u; i < 32u; ++i) dl[i] = 5u;
        dist.build(dl, 32u);
    }
};

const FixedTables& get_fixed_tables() noexcept {
    static const FixedTables kFixed{};
    return kFixed;
}

bool inflate_raw_deflate(
    const uint8_t* src,
    size_t src_len,
    size_t max_out_bytes,
    std::vector<uint8_t>& out,
    size_t& out_consumed
) {
    static constexpr uint16_t kLenBase[29] = {
        3,  4,  5,  6,  7,  8,  9,  10, 11, 13, 15, 17, 19, 23, 27,
        31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258
    };
    static constexpr uint8_t kLenExtra[29] = {
        0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2,
        2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0
    };
    static constexpr uint16_t kDistBase[30] = {
        1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193,
        257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145,
        8193, 12289, 16385, 24577
    };
    static constexpr uint8_t kDistExtra[30] = {
        0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6,
        7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13
    };
    static constexpr uint8_t kCodeLenOrder[19] = {
        16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15
    };

    BitReader br{src, src_len, 0u, 0u, 0u};
    HuffTable dyn_ll;
    HuffTable dyn_dist;
    uint32_t bfinal = 0u;

    do {
        uint32_t btype = 0u;
        if (!br.read_bits(1u, bfinal) || !br.read_bits(2u, btype)) {
            return false;
        }
        if (btype == 0u) {
            br.align_byte();
            const size_t cur = br.bytes_consumed();
            if (cur + 4u > src_len) {
                return false;
            }
            const uint16_t blk_len = read_le_u16(src + cur);
            const uint16_t blk_nlen = read_le_u16(src + cur + 2u);
            if (static_cast<uint16_t>(~blk_len) != blk_nlen) {
                return false;
            }
            if (cur + 4u + blk_len > src_len) {
                return false;
            }
            if (blk_len > max_out_bytes || out.size() > max_out_bytes - blk_len) {
                return false;
            }
            const size_t old_sz = out.size();
            out.resize(old_sz + blk_len);
            if (blk_len > 0u) {
                std::memcpy(out.data() + old_sz, src + cur + 4u, blk_len);
            }
            br.pos = cur + 4u + blk_len;
            br.bitbuf = 0u;
            br.bitcnt = 0u;
            continue;
        }

        const HuffTable* ll_tbl = nullptr;
        const HuffTable* dist_tbl = nullptr;

        if (btype == 1u) {
            const FixedTables& ft = get_fixed_tables();
            ll_tbl = &ft.litlen;
            dist_tbl = &ft.dist;
        } else if (btype == 2u) {
            uint32_t hlit_r = 0u, hdist_r = 0u, hclen_r = 0u;
            if (!br.read_bits(5u, hlit_r) || !br.read_bits(5u, hdist_r) || !br.read_bits(4u, hclen_r)) {
                return false;
            }
            const size_t hlit = hlit_r + 257u;
            const size_t hdist = hdist_r + 1u;
            const size_t hclen = hclen_r + 4u;
            if (hlit > 286u || hdist > 30u) {
                return false;
            }

            uint8_t cl_lens[19]{};
            for (size_t i = 0u; i < hclen; ++i) {
                uint32_t v = 0u;
                if (!br.read_bits(3u, v)) {
                    return false;
                }
                cl_lens[kCodeLenOrder[i]] = static_cast<uint8_t>(v);
            }
            HuffTable cl_tbl;
            if (!cl_tbl.build(cl_lens, 19u)) {
                return false;
            }

            const size_t total = hlit + hdist;
            uint8_t lens[320]{};
            size_t idx = 0u;
            while (idx < total) {
                uint16_t sym = 0u;
                if (!br.decode_symbol(cl_tbl, sym)) {
                    return false;
                }
                if (sym < 16u) {
                    lens[idx++] = static_cast<uint8_t>(sym);
                } else if (sym == 16u) {
                    if (idx == 0u) {
                        return false;
                    }
                    uint32_t rep = 0u;
                    if (!br.read_bits(2u, rep)) {
                        return false;
                    }
                    rep += 3u;
                    if (idx + rep > total) {
                        return false;
                    }
                    const uint8_t prev = lens[idx - 1u];
                    for (uint32_t r = 0u; r < rep; ++r) {
                        lens[idx++] = prev;
                    }
                } else if (sym == 17u) {
                    uint32_t rep = 0u;
                    if (!br.read_bits(3u, rep)) {
                        return false;
                    }
                    rep += 3u;
                    if (idx + rep > total) {
                        return false;
                    }
                    for (uint32_t r = 0u; r < rep; ++r) {
                        lens[idx++] = 0u;
                    }
                } else if (sym == 18u) {
                    uint32_t rep = 0u;
                    if (!br.read_bits(7u, rep)) {
                        return false;
                    }
                    rep += 11u;
                    if (idx + rep > total) {
                        return false;
                    }
                    for (uint32_t r = 0u; r < rep; ++r) {
                        lens[idx++] = 0u;
                    }
                } else {
                    return false;
                }
            }
            if (lens[256] == 0u || !dyn_ll.build(lens, hlit)) {
                return false;
            }
            bool has_dist = false;
            for (size_t i = 0u; i < hdist; ++i) {
                if (lens[hlit + i] != 0u) {
                    has_dist = true;
                    break;
                }
            }
            if (has_dist) {
                if (!dyn_dist.build(lens + hlit, hdist)) {
                    return false;
                }
                dist_tbl = &dyn_dist;
            } else {
                dist_tbl = nullptr;
            }
            ll_tbl = &dyn_ll;
        } else {
            return false;
        }

        while (true) {
            uint16_t sym = 0u;
            if (!br.decode_symbol(*ll_tbl, sym)) {
                return false;
            }
            if (sym < 256u) {
                if (out.size() >= max_out_bytes) {
                    return false;
                }
                out.push_back(static_cast<uint8_t>(sym));
            } else if (sym == 256u) {
                break;
            } else {
                if (sym > 285u || dist_tbl == nullptr) {
                    return false;
                }
                const size_t lidx = static_cast<size_t>(sym - 257u);
                uint32_t lextra = 0u;
                if (!br.read_bits(kLenExtra[lidx], lextra)) {
                    return false;
                }
                const size_t match_len = static_cast<size_t>(kLenBase[lidx]) + lextra;

                uint16_t dsym = 0u;
                if (!br.decode_symbol(*dist_tbl, dsym) || dsym >= 30u) {
                    return false;
                }
                uint32_t dextra = 0u;
                if (!br.read_bits(kDistExtra[dsym], dextra)) {
                    return false;
                }
                const size_t dist = static_cast<size_t>(kDistBase[dsym]) + dextra;
                if (dist == 0u || dist > out.size()) {
                    return false;
                }
                if (match_len > max_out_bytes || out.size() > max_out_bytes - match_len) {
                    return false;
                }
                const size_t dst_pos = out.size();
                out.resize(dst_pos + match_len);
                uint8_t* dst = out.data() + dst_pos;
                if (dist >= match_len) {
                    std::memcpy(dst, dst - dist, match_len);
                } else if (dist == 1u) {
                    std::memset(dst, *(dst - 1u), match_len);
                } else {
                    for (size_t k = 0u; k < match_len; ++k) {
                        dst[k] = dst[k - dist];
                    }
                }
            }
        }
    } while (bfinal == 0u);

    br.align_byte();
    out_consumed = br.bytes_consumed();
    return true;
}

bool decompress_gzip(
    const uint8_t* src,
    size_t src_len,
    size_t max_out_bytes,
    std::vector<uint8_t>& out
) {
    out.clear();
    if (src == nullptr || src_len < 18u) {
        return false;
    }
    size_t pos = 0u;
    while (pos < src_len) {
        if (src_len - pos < 18u) {
            return false;
        }
        if (src[pos] != 0x1fu || src[pos + 1u] != 0x8bu || src[pos + 2u] != 8u) {
            return false;
        }
        const uint8_t flg = src[pos + 3u];
        if ((flg & 0xe0u) != 0u) {
            return false;
        }
        size_t hdr = pos + 10u;
        if ((flg & 0x04u) != 0u) { // FEXTRA
            if (hdr + 2u > src_len) return false;
            const uint16_t xlen = read_le_u16(src + hdr);
            hdr += 2u;
            if (xlen > src_len - hdr) return false;
            hdr += xlen;
        }
        if ((flg & 0x08u) != 0u) { // FNAME
            while (hdr < src_len && src[hdr] != 0u) ++hdr;
            if (hdr >= src_len) return false;
            ++hdr;
        }
        if ((flg & 0x10u) != 0u) { // FCOMMENT
            while (hdr < src_len && src[hdr] != 0u) ++hdr;
            if (hdr >= src_len) return false;
            ++hdr;
        }
        if ((flg & 0x02u) != 0u) { // FHCRC
            if (hdr + 2u > src_len) return false;
            hdr += 2u;
        }
        if (hdr + 8u > src_len) {
            return false;
        }
        const size_t member_start_out = out.size();
        size_t consumed = 0u;
        if (!inflate_raw_deflate(src + hdr, src_len - hdr - 8u, max_out_bytes, out, consumed)) {
            return false;
        }
        const size_t trailer_pos = hdr + consumed;
        if (trailer_pos + 8u > src_len) {
            return false;
        }
        const uint32_t expected_isize = read_le_u32(src + trailer_pos + 4u);
        const uint32_t actual_isize = static_cast<uint32_t>((out.size() - member_start_out) & 0xffffffffu);
        if (expected_isize != actual_isize) {
            return false;
        }
        pos = trailer_pos + 8u;
    }
    return true;
}

// ---------------------------------------------------------------------------
// PMTiles v3 Header, Hilbert Decoding & Directory Traversal
// ---------------------------------------------------------------------------

struct PmTilesHeader {
    uint64_t root_dir_offset = 0u;
    uint64_t root_dir_length = 0u;
    uint64_t leaf_dirs_offset = 0u;
    uint64_t leaf_dirs_length = 0u;
    uint64_t tile_data_offset = 0u;
    uint64_t tile_data_length = 0u;
    uint8_t internal_compression = 0u;
    uint8_t tile_compression = 0u;
    uint8_t tile_type = 0u;
    uint8_t min_zoom = 0u;
    uint8_t max_zoom = 0u;
};

constexpr uint64_t zoom_base_tile_id(uint8_t z) noexcept {
    return ((1ull << (2u * z)) - 1ull) / 3ull;
}

bool tile_id_to_zxy(uint64_t tile_id, uint8_t& out_z, uint32_t& out_x, uint32_t& out_y) noexcept {
    uint8_t z = 0u;
    while (z <= kMaxSupportedZoom) {
        const uint64_t base = zoom_base_tile_id(z);
        const uint64_t count = 1ull << (2u * z);
        if (tile_id >= base && (tile_id - base) < count) {
            const uint64_t pos = tile_id - base;
            const uint64_t n = 1ull << z;
            uint64_t x = 0u;
            uint64_t y = 0u;
            uint64_t t = pos;
            for (uint64_t s = 1u; s < n; s <<= 1u) {
                const uint64_t rx = 1u & (t >> 1u);
                const uint64_t ry = 1u & (t ^ rx);
                if (ry == 0u) {
                    if (rx == 1u) {
                        x = s - 1u - x;
                        y = s - 1u - y;
                    }
                    std::swap(x, y);
                }
                x += s * rx;
                y += s * ry;
                t >>= 2u;
            }
            out_z = z;
            out_x = static_cast<uint32_t>(x);
            out_y = static_cast<uint32_t>(y);
            return true;
        }
        ++z;
    }
    return false;
}

struct TileJob {
    uint64_t tile_id = 0u;
    uint64_t data_offset = 0u;
    uint64_t data_length = 0u;
    uint32_t run_count = 1u;
    uint8_t layer_mask = 0u;
};

struct TargetZooms {
    uint8_t z_place = 0u;
    uint8_t z_place_fallback = 0u;
    uint8_t z_park_water = 0u;
    uint8_t z_street = 0u;

    uint8_t primary_mask_for_zoom(uint8_t z) const noexcept {
        uint8_t m = 0u;
        if (z == z_place) m |= kLayerPlace;
        if (z == z_park_water) m |= (kLayerPark | kLayerWater);
        if (z == z_street) m |= kLayerStreet;
        return m;
    }
};

struct DirEntry {
    uint64_t tile_id = 0u;
    uint64_t offset = 0u;
    uint64_t length = 0u;
    uint64_t run_length = 0u;
};

int parse_directory_entries(
    const uint8_t* raw_dir,
    size_t raw_len,
    uint8_t internal_comp,
    std::vector<uint8_t>& scratch,
    std::vector<DirEntry>& out_entries
) {
    out_entries.clear();
    const uint8_t* dir_ptr = raw_dir;
    size_t dir_len = raw_len;
    if (internal_comp == kPmTilesCompGzip) {
        if (!decompress_gzip(raw_dir, raw_len, kMaxDirDecompressedBytes, scratch)) {
            return TV_GAZETTEER_ERR_DECOMPRESS;
        }
        dir_ptr = scratch.data();
        dir_len = scratch.size();
    } else if (internal_comp != kPmTilesCompNone) {
        return TV_GAZETTEER_ERR_UNSUPPORTED;
    }

    size_t pos = 0u;
    uint64_t n = 0u;
    if (!read_varint(dir_ptr, dir_len, pos, n) || n > kMaxDirEntries) {
        return TV_GAZETTEER_ERR_FORMAT;
    }
    const size_t count = static_cast<size_t>(n);
    out_entries.resize(count);

    uint64_t last_id = 0u;
    for (size_t i = 0u; i < count; ++i) {
        uint64_t delta = 0u;
        if (!read_varint(dir_ptr, dir_len, pos, delta) ||
            delta > std::numeric_limits<uint64_t>::max() - last_id) {
            return TV_GAZETTEER_ERR_FORMAT;
        }
        last_id += delta;
        out_entries[i].tile_id = last_id;
    }
    for (size_t i = 0u; i < count; ++i) {
        if (!read_varint(dir_ptr, dir_len, pos, out_entries[i].run_length)) {
            return TV_GAZETTEER_ERR_FORMAT;
        }
    }
    for (size_t i = 0u; i < count; ++i) {
        if (!read_varint(dir_ptr, dir_len, pos, out_entries[i].length)) {
            return TV_GAZETTEER_ERR_FORMAT;
        }
    }
    for (size_t i = 0u; i < count; ++i) {
        uint64_t tmp = 0u;
        if (!read_varint(dir_ptr, dir_len, pos, tmp)) {
            return TV_GAZETTEER_ERR_FORMAT;
        }
        if (tmp == 0u) {
            if (i == 0u) {
                return TV_GAZETTEER_ERR_FORMAT;
            }
            const uint64_t prev_off = out_entries[i - 1u].offset;
            const uint64_t prev_len = out_entries[i - 1u].length;
            if (prev_len > std::numeric_limits<uint64_t>::max() - prev_off) {
                return TV_GAZETTEER_ERR_FORMAT;
            }
            out_entries[i].offset = prev_off + prev_len;
        } else {
            out_entries[i].offset = tmp - 1u;
        }
    }
    return TV_GAZETTEER_OK;
}

int collect_tile_jobs_recursive(
    const uint8_t* file_ptr,
    size_t file_size,
    const PmTilesHeader& hdr,
    uint64_t dir_abs_offset,
    uint64_t dir_len,
    const TargetZooms& tz,
    int depth,
    size_t& leaf_visits,
    std::vector<TileJob>& primary_jobs,
    std::vector<TileJob>& fallback_place_jobs
) {
    if (depth > kMaxDirDepth) {
        return TV_GAZETTEER_ERR_FORMAT;
    }
    if (!check_slice(dir_abs_offset, dir_len, file_size)) {
        return TV_GAZETTEER_ERR_FORMAT;
    }

    std::vector<uint8_t> scratch;
    std::vector<DirEntry> entries;
    const int parse_rc = parse_directory_entries(
        file_ptr + dir_abs_offset,
        static_cast<size_t>(dir_len),
        hdr.internal_compression,
        scratch,
        entries);
    if (parse_rc != TV_GAZETTEER_OK) {
        return parse_rc;
    }

    const uint8_t max_z_needed = std::max(
        std::max(tz.z_place, tz.z_place_fallback),
        std::max(tz.z_park_water, tz.z_street));
    const uint64_t max_tid_needed = zoom_base_tile_id(max_z_needed) + (1ull << (2u * max_z_needed));

    for (const auto& e : entries) {
        if (e.run_length == 0u) {
            if (e.tile_id >= max_tid_needed) {
                continue;
            }
            if (++leaf_visits > kMaxLeafDirsVisited) {
                return TV_GAZETTEER_ERR_FORMAT;
            }
            if (!check_slice(e.offset, e.length, hdr.leaf_dirs_length)) {
                return TV_GAZETTEER_ERR_FORMAT;
            }
            const int sub_rc = collect_tile_jobs_recursive(
                file_ptr,
                file_size,
                hdr,
                hdr.leaf_dirs_offset + e.offset,
                e.length,
                tz,
                depth + 1,
                leaf_visits,
                primary_jobs,
                fallback_place_jobs);
            if (sub_rc != TV_GAZETTEER_OK) {
                return sub_rc;
            }
            continue;
        }

        if (e.length == 0u || !check_slice(e.offset, e.length, hdr.tile_data_length)) {
            return TV_GAZETTEER_ERR_FORMAT;
        }
        if (e.tile_id >= max_tid_needed) {
            continue;
        }
        const uint64_t abs_data_off = hdr.tile_data_offset + e.offset;
        const uint64_t safe_run = std::min<uint64_t>(e.run_length, kMaxRunExpansion);
        const uint64_t end_tid = (safe_run > std::numeric_limits<uint64_t>::max() - e.tile_id)
                                     ? std::numeric_limits<uint64_t>::max()
                                     : (e.tile_id + safe_run);

        auto enqueue_overlap = [&](uint8_t z, uint8_t mask, std::vector<TileJob>& dst) {
            if (mask == 0u) {
                return;
            }
            const uint64_t z_start = zoom_base_tile_id(z);
            const uint64_t z_end = z_start + (1ull << (2u * z));
            const uint64_t ov_start = std::max(e.tile_id, z_start);
            const uint64_t ov_end = std::min(end_tid, z_end);
            if (ov_start >= ov_end) {
                return;
            }
            TileJob job{};
            job.tile_id = ov_start;
            job.data_offset = abs_data_off;
            job.data_length = e.length;
            job.run_count = static_cast<uint32_t>(ov_end - ov_start);
            job.layer_mask = mask;
            dst.push_back(job);
        };

        std::array<uint8_t, 3> unique_primary = {tz.z_place, tz.z_park_water, tz.z_street};
        for (size_t i = 0u; i < unique_primary.size(); ++i) {
            bool dup = false;
            for (size_t j = 0u; j < i; ++j) {
                if (unique_primary[j] == unique_primary[i]) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                const uint8_t z = unique_primary[i];
                enqueue_overlap(z, tz.primary_mask_for_zoom(z), primary_jobs);
            }
        }
        if (tz.z_place_fallback != tz.z_place) {
            enqueue_overlap(tz.z_place_fallback, kLayerPlace, fallback_place_jobs);
        }
    }
    return TV_GAZETTEER_OK;
}

// ---------------------------------------------------------------------------
// UTF-8 Trimming, Codepoint-Boundary Truncation & Lowercase Normalization
// ---------------------------------------------------------------------------

std::string_view trim_ascii_ws(std::string_view sv) noexcept {
    while (!sv.empty() && static_cast<unsigned char>(sv.front()) <= 0x20u) {
        sv.remove_prefix(1u);
    }
    while (!sv.empty() && static_cast<unsigned char>(sv.back()) <= 0x20u) {
        sv.remove_suffix(1u);
    }
    return sv;
}

std::string truncate_utf8(std::string_view src, size_t max_bytes) {
    size_t limit = std::min(src.size(), max_bytes);
    if (limit < src.size()) {
        while (limit > 0u && (static_cast<unsigned char>(src[limit]) & 0xc0u) == 0x80u) {
            --limit;
        }
    }
    if (limit > 0u) {
        size_t lead_pos = limit - 1u;
        while (lead_pos > 0u && (static_cast<unsigned char>(src[lead_pos]) & 0xc0u) == 0x80u) {
            --lead_pos;
        }
        const unsigned char lead = static_cast<unsigned char>(src[lead_pos]);
        size_t expected = 1u;
        if ((lead & 0x80u) == 0u) {
            expected = 1u;
        } else if ((lead & 0xe0u) == 0xc0u) {
            expected = 2u;
        } else if ((lead & 0xf0u) == 0xe0u) {
            expected = 3u;
        } else if ((lead & 0xf8u) == 0xf0u) {
            expected = 4u;
        } else {
            limit = lead_pos;
            expected = 0u;
        }
        if (expected > 0u && lead_pos + expected > limit) {
            limit = lead_pos;
        }
    }
    return std::string(src.substr(0u, limit));
}

std::string normalize_lowercase_utf8(std::string_view s) {
    std::string out;
    out.reserve(s.size());
    bool prev_space = false;
    size_t i = 0u;
    while (i < s.size()) {
        const unsigned char c = static_cast<unsigned char>(s[i]);
        if (c <= 0x20u) {
            if (!out.empty() && !prev_space) {
                out.push_back(' ');
                prev_space = true;
            }
            ++i;
            continue;
        }
        prev_space = false;
        if (c < 0x80u) {
            if (c >= 'A' && c <= 'Z') {
                out.push_back(static_cast<char>(c + ('a' - 'A')));
            } else {
                out.push_back(static_cast<char>(c));
            }
            ++i;
            continue;
        }
        // 2-byte UTF-8 Cyrillic & Latin-1 uppercase folding
        if ((c & 0xe0u) == 0xc0u && i + 1u < s.size()) {
            const unsigned char c2 = static_cast<unsigned char>(s[i + 1u]);
            if ((c2 & 0xc0u) == 0x80u) {
                uint32_t cp = (static_cast<uint32_t>(c & 0x1fu) << 6u) | static_cast<uint32_t>(c2 & 0x3fu);
                if ((cp >= 0x0410u && cp <= 0x042fu) ||
                    (cp >= 0x00c0u && cp <= 0x00deu && cp != 0x00d7u)) { // А..Я / Latin-1 uppercase
                    cp += 0x20u;
                } else if (cp == 0x0401u) { // Ё -> ё
                    cp = 0x0451u;
                } else if (cp >= 0x0400u && cp <= 0x040fu) { // Ѐ..Џ (incl. І, Ў) -> ѐ..џ
                    cp += 0x50u;
                }
                out.push_back(static_cast<char>(0xc0u | ((cp >> 6u) & 0x1fu)));
                out.push_back(static_cast<char>(0x80u | (cp & 0x3fu)));
                i += 2u;
                continue;
            }
        }
        out.push_back(static_cast<char>(c));
        ++i;
    }
    if (!out.empty() && out.back() == ' ') {
        out.pop_back();
    }
    return out;
}

// ---------------------------------------------------------------------------
// MVT v2 Protobuf Fast Decoder
// ---------------------------------------------------------------------------

bool skip_pbf_field(const uint8_t* data, size_t len, size_t& pos, uint32_t wire_type) noexcept {
    switch (wire_type) {
        case 0u: { // varint
            uint64_t dummy = 0u;
            return read_varint(data, len, pos, dummy);
        }
        case 1u: // 64-bit
            if (len - pos < 8u) return false;
            pos += 8u;
            return true;
        case 2u: { // length-delimited
            uint64_t sz = 0u;
            if (!read_varint(data, len, pos, sz) || sz > len - pos) return false;
            pos += static_cast<size_t>(sz);
            return true;
        }
        case 5u: // 32-bit
            if (len - pos < 4u) return false;
            pos += 4u;
            return true;
        default:
            return false;
    }
}

bool prescan_layer_name(const uint8_t* data, size_t len, std::string_view& out_name) noexcept {
    size_t pos = 0u;
    while (pos < len) {
        uint64_t tag = 0u;
        if (!read_varint(data, len, pos, tag)) {
            return false;
        }
        const uint32_t field = static_cast<uint32_t>(tag >> 3u);
        const uint32_t wire = static_cast<uint32_t>(tag & 0x7u);
        if (field == 1u && wire == 2u) {
            uint64_t slen = 0u;
            if (!read_varint(data, len, pos, slen) || slen > len - pos) {
                return false;
            }
            out_name = std::string_view(reinterpret_cast<const char*>(data + pos), static_cast<size_t>(slen));
            return true;
        }
        if (!skip_pbf_field(data, len, pos, wire)) {
            return false;
        }
    }
    return false;
}

std::string_view parse_mvt_value_string(const uint8_t* data, size_t len) noexcept {
    size_t pos = 0u;
    while (pos < len) {
        uint64_t tag = 0u;
        if (!read_varint(data, len, pos, tag)) {
            return {};
        }
        const uint32_t field = static_cast<uint32_t>(tag >> 3u);
        const uint32_t wire = static_cast<uint32_t>(tag & 0x7u);
        if (field == 1u && wire == 2u) {
            uint64_t slen = 0u;
            if (!read_varint(data, len, pos, slen) || slen > len - pos) {
                return {};
            }
            return std::string_view(reinterpret_cast<const char*>(data + pos), static_cast<size_t>(slen));
        }
        if (!skip_pbf_field(data, len, pos, wire)) {
            return {};
        }
    }
    return {};
}

bool decode_mvt_geometry_centroid(
    const uint8_t* geom_data,
    size_t geom_len,
    double& out_tx,
    double& out_ty
) noexcept {
    size_t pos = 0u;
    int64_t cx = 0;
    int64_t cy = 0;
    double sum_x = 0.0;
    double sum_y = 0.0;
    size_t pts = 0u;

    while (pos < geom_len && pts < kMaxMvtVerticesPerFeature) {
        uint64_t cmd_int = 0u;
        if (!read_varint(geom_data, geom_len, pos, cmd_int)) {
            return false;
        }
        const uint32_t cmd_id = static_cast<uint32_t>(cmd_int & 0x7u);
        const uint64_t cmd_cnt = cmd_int >> 3u;
        if (cmd_id == 7u) { // ClosePath
            continue;
        }
        if (cmd_id != 1u && cmd_id != 2u) {
            return false;
        }
        // Each MoveTo/LineTo pair requires at least 2 bytes in varint stream
        if (cmd_cnt > (geom_len - pos) / 2u) {
            return false;
        }
        for (uint64_t i = 0u; i < cmd_cnt; ++i) {
            uint64_t ux = 0u, uy = 0u;
            if (!read_varint(geom_data, geom_len, pos, ux) ||
                !read_varint(geom_data, geom_len, pos, uy) ||
                ux > 0xffffffffull || uy > 0xffffffffull) {
                return false;
            }
            const uint32_t ux32 = static_cast<uint32_t>(ux);
            const uint32_t uy32 = static_cast<uint32_t>(uy);
            const int64_t dx = static_cast<int64_t>(
                static_cast<int32_t>((ux32 >> 1u) ^ (~(ux32 & 1u) + 1u)));
            const int64_t dy = static_cast<int64_t>(
                static_cast<int32_t>((uy32 >> 1u) ^ (~(uy32 & 1u) + 1u)));
            cx += dx;
            cy += dy;
            if (pts < kMaxMvtVerticesPerFeature) {
                sum_x += static_cast<double>(cx);
                sum_y += static_cast<double>(cy);
                ++pts;
            }
        }
    }
    if (pts == 0u) {
        return false;
    }
    out_tx = sum_x / static_cast<double>(pts);
    out_ty = sum_y / static_cast<double>(pts);
    return std::isfinite(out_tx) && std::isfinite(out_ty);
}

struct RawFeature {
    uint8_t kind = 0u;
    double lat = 0.0;
    double lon = 0.0;
    std::string name_ru;
    std::string name_alt;
};

struct ByteSlice {
    const uint8_t* ptr = nullptr;
    size_t len = 0u;
};

struct ParsedFeatureIntermediate {
    uint8_t kind = 0u;
    double tx = 0.0;
    double ty = 0.0;
    uint32_t extent = 4096u;
    std::string name_ru;
    std::string name_alt;
};

void decode_mvt_layer(
    const uint8_t* layer_data,
    size_t layer_len,
    uint8_t layer_flag,
    std::vector<ParsedFeatureIntermediate>& out_features
) {
    uint32_t extent = 4096u;
    std::vector<ByteSlice> feature_slices;
    std::vector<std::string_view> value_strings;

    int32_t idx_class = -1;
    int32_t idx_name = -1;
    int32_t idx_name_ru = -1;
    int32_t idx_name_en = -1;
    int32_t idx_name_en_alt = -1;
    int32_t idx_name_be = -1;
    int32_t key_counter = 0;

    size_t pos = 0u;
    while (pos < layer_len) {
        uint64_t tag = 0u;
        if (!read_varint(layer_data, layer_len, pos, tag)) {
            return;
        }
        const uint32_t field = static_cast<uint32_t>(tag >> 3u);
        const uint32_t wire = static_cast<uint32_t>(tag & 0x7u);

        if (field == 2u && wire == 2u) {
            uint64_t flen = 0u;
            if (!read_varint(layer_data, layer_len, pos, flen) || flen > layer_len - pos) {
                return;
            }
            feature_slices.push_back(ByteSlice{layer_data + pos, static_cast<size_t>(flen)});
            pos += static_cast<size_t>(flen);
        } else if (field == 3u && wire == 2u) {
            uint64_t klen = 0u;
            if (!read_varint(layer_data, layer_len, pos, klen) || klen > layer_len - pos) {
                return;
            }
            const std::string_view k(reinterpret_cast<const char*>(layer_data + pos), static_cast<size_t>(klen));
            if (k == "class") idx_class = key_counter;
            else if (k == "name") idx_name = key_counter;
            else if (k == "name:ru") idx_name_ru = key_counter;
            else if (k == "name:en") idx_name_en = key_counter;
            else if (k == "name_en") idx_name_en_alt = key_counter;
            else if (k == "name:be") idx_name_be = key_counter;
            ++key_counter;
            pos += static_cast<size_t>(klen);
        } else if (field == 4u && wire == 2u) {
            uint64_t vlen = 0u;
            if (!read_varint(layer_data, layer_len, pos, vlen) || vlen > layer_len - pos) {
                return;
            }
            value_strings.push_back(parse_mvt_value_string(layer_data + pos, static_cast<size_t>(vlen)));
            pos += static_cast<size_t>(vlen);
        } else if (field == 5u && wire == 0u) {
            uint64_t ext = 0u;
            if (!read_varint(layer_data, layer_len, pos, ext)) {
                return;
            }
            if (ext >= 1u && ext <= 65536u) {
                extent = static_cast<uint32_t>(ext);
            }
        } else {
            if (!skip_pbf_field(layer_data, layer_len, pos, wire)) {
                return;
            }
        }
    }

    if (idx_name < 0 && idx_name_ru < 0 && idx_name_en < 0 && idx_name_en_alt < 0) {
        return;
    }

    for (const auto& fs : feature_slices) {
        const uint8_t* tags_ptr = nullptr;
        size_t tags_len = 0u;
        const uint8_t* geom_ptr = nullptr;
        size_t geom_len = 0u;
        std::vector<uint32_t> unpacked_tags;

        size_t fpos = 0u;
        bool feature_ok = true;
        while (fpos < fs.len) {
            uint64_t ftag = 0u;
            if (!read_varint(fs.ptr, fs.len, fpos, ftag)) {
                feature_ok = false;
                break;
            }
            const uint32_t ffield = static_cast<uint32_t>(ftag >> 3u);
            const uint32_t fwire = static_cast<uint32_t>(ftag & 0x7u);
            if (ffield == 2u && fwire == 2u) {
                uint64_t tlen = 0u;
                if (!read_varint(fs.ptr, fs.len, fpos, tlen) || tlen > fs.len - fpos) {
                    feature_ok = false;
                    break;
                }
                tags_ptr = fs.ptr + fpos;
                tags_len = static_cast<size_t>(tlen);
                fpos += static_cast<size_t>(tlen);
            } else if (ffield == 2u && fwire == 0u) {
                uint64_t tv = 0u;
                if (!read_varint(fs.ptr, fs.len, fpos, tv)) {
                    feature_ok = false;
                    break;
                }
                unpacked_tags.push_back(static_cast<uint32_t>(tv));
            } else if (ffield == 4u && fwire == 2u) {
                uint64_t glen = 0u;
                if (!read_varint(fs.ptr, fs.len, fpos, glen) || glen > fs.len - fpos) {
                    feature_ok = false;
                    break;
                }
                geom_ptr = fs.ptr + fpos;
                geom_len = static_cast<size_t>(glen);
                fpos += static_cast<size_t>(glen);
            } else {
                if (!skip_pbf_field(fs.ptr, fs.len, fpos, fwire)) {
                    feature_ok = false;
                    break;
                }
            }
        }
        if (!feature_ok || geom_ptr == nullptr || geom_len == 0u) {
            continue;
        }

        std::string_view v_class;
        std::string_view v_name;
        std::string_view v_name_ru;
        std::string_view v_name_en;
        std::string_view v_name_en_alt;
        std::string_view v_name_be;

        auto apply_kv = [&](uint64_t k_idx, uint64_t v_idx) noexcept {
            if (v_idx >= value_strings.size()) {
                return;
            }
            const int32_t ki = static_cast<int32_t>(k_idx);
            const std::string_view sv = value_strings[static_cast<size_t>(v_idx)];
            if (ki == idx_class) v_class = sv;
            else if (ki == idx_name) v_name = sv;
            else if (ki == idx_name_ru) v_name_ru = sv;
            else if (ki == idx_name_en) v_name_en = sv;
            else if (ki == idx_name_en_alt) v_name_en_alt = sv;
            else if (ki == idx_name_be) v_name_be = sv;
        };

        if (tags_ptr != nullptr && tags_len > 0u) {
            size_t tpos = 0u;
            while (tpos < tags_len) {
                uint64_t k_idx = 0u, v_idx = 0u;
                if (!read_varint(tags_ptr, tags_len, tpos, k_idx) ||
                    !read_varint(tags_ptr, tags_len, tpos, v_idx)) {
                    break;
                }
                apply_kv(k_idx, v_idx);
            }
        } else if (unpacked_tags.size() >= 2u) {
            for (size_t i = 0u; i + 1u < unpacked_tags.size(); i += 2u) {
                apply_kv(unpacked_tags[i], unpacked_tags[i + 1u]);
            }
        }

        uint8_t kind = 0u;
        if (layer_flag == kLayerPlace) {
            if (v_class == "city" || v_class == "town" || v_class == "village") {
                kind = TV_GAZETTEER_KIND_PLACE_CITY;
            } else if (v_class == "suburb" || v_class == "quarter" || v_class == "neighbourhood") {
                kind = TV_GAZETTEER_KIND_PLACE_DISTRICT;
            } else {
                continue;
            }
        } else if (layer_flag == kLayerPark) {
            // INVARIANT: Strictly exclude protected_area and historic from PARK entries.
            if (v_class == "protected_area" || v_class == "historic") {
                continue;
            }
            kind = TV_GAZETTEER_KIND_PARK;
        } else if (layer_flag == kLayerWater) {
            if (v_class == "ocean" || v_class == "sea") {
                continue;
            }
            kind = TV_GAZETTEER_KIND_WATER;
        } else if (layer_flag == kLayerStreet) {
            if (v_class == "ferry" || v_class == "aerialway") {
                continue;
            }
            kind = TV_GAZETTEER_KIND_STREET;
        } else {
            continue;
        }

        v_name = trim_ascii_ws(v_name);
        v_name_ru = trim_ascii_ws(v_name_ru);
        v_name_en = trim_ascii_ws(v_name_en);
        v_name_en_alt = trim_ascii_ws(v_name_en_alt);
        v_name_be = trim_ascii_ws(v_name_be);
        if (v_name_en.empty()) {
            v_name_en = v_name_en_alt;
        }

        std::string_view chosen_ru = !v_name_ru.empty() ? v_name_ru : (!v_name.empty() ? v_name : v_name_en);
        if (chosen_ru.empty()) {
            continue;
        }
        std::string_view chosen_alt;
        if (!v_name_en.empty() && v_name_en != chosen_ru) {
            chosen_alt = v_name_en;
        } else if (!v_name_be.empty() && v_name_be != chosen_ru) {
            chosen_alt = v_name_be;
        } else if (!v_name.empty() && v_name != chosen_ru) {
            chosen_alt = v_name;
        }

        double tx = 0.0, ty = 0.0;
        if (!decode_mvt_geometry_centroid(geom_ptr, geom_len, tx, ty)) {
            continue;
        }

        ParsedFeatureIntermediate pfi{};
        pfi.kind = kind;
        pfi.tx = tx;
        pfi.ty = ty;
        pfi.extent = extent;
        pfi.name_ru = truncate_utf8(chosen_ru, kMaxNameBytes);
        if (pfi.name_ru.empty()) {
            continue;
        }
        if (!chosen_alt.empty()) {
            pfi.name_alt = truncate_utf8(chosen_alt, kMaxNameBytes);
        }
        out_features.push_back(std::move(pfi));
    }
}

int scan_single_tile_job(
    const uint8_t* file_ptr,
    uint8_t tile_comp,
    const TileJob& job,
    std::vector<uint8_t>& inflate_buf,
    std::vector<ParsedFeatureIntermediate>& tmp_feats,
    std::vector<RawFeature>& out_raw,
    uint32_t& tiles_scanned
) {
    const uint8_t* mvt_ptr = file_ptr + job.data_offset;
    size_t mvt_len = static_cast<size_t>(job.data_length);
    if (tile_comp == kPmTilesCompGzip) {
        if (!decompress_gzip(mvt_ptr, mvt_len, kMaxTileDecompressedBytes, inflate_buf)) {
            return TV_GAZETTEER_ERR_DECOMPRESS;
        }
        mvt_ptr = inflate_buf.data();
        mvt_len = inflate_buf.size();
    } else if (tile_comp != kPmTilesCompNone) {
        return TV_GAZETTEER_ERR_UNSUPPORTED;
    }

    ++tiles_scanned;
    tmp_feats.clear();

    size_t pos = 0u;
    while (pos < mvt_len) {
        uint64_t tag = 0u;
        if (!read_varint(mvt_ptr, mvt_len, pos, tag)) {
            break;
        }
        const uint32_t field = static_cast<uint32_t>(tag >> 3u);
        const uint32_t wire = static_cast<uint32_t>(tag & 0x7u);
        if (field == 3u && wire == 2u) {
            uint64_t llen = 0u;
            if (!read_varint(mvt_ptr, mvt_len, pos, llen) || llen > mvt_len - pos) {
                break;
            }
            const uint8_t* lptr = mvt_ptr + pos;
            const size_t lsz = static_cast<size_t>(llen);
            pos += lsz;

            std::string_view lname;
            if (!prescan_layer_name(lptr, lsz, lname)) {
                continue;
            }
            uint8_t matched_flag = 0u;
            if ((job.layer_mask & kLayerPlace) != 0u && lname == "place") {
                matched_flag = kLayerPlace;
            } else if ((job.layer_mask & kLayerPark) != 0u && lname == "park") {
                matched_flag = kLayerPark;
            } else if ((job.layer_mask & kLayerWater) != 0u &&
                       (lname == "water_name" || lname == "waterway")) {
                matched_flag = kLayerWater;
            } else if ((job.layer_mask & kLayerStreet) != 0u && lname == "transportation_name") {
                matched_flag = kLayerStreet;
            }
            if (matched_flag != 0u) {
                decode_mvt_layer(lptr, lsz, matched_flag, tmp_feats);
            }
        } else {
            if (!skip_pbf_field(mvt_ptr, mvt_len, pos, wire)) {
                break;
            }
        }
    }

    if (tmp_feats.empty()) {
        return TV_GAZETTEER_OK;
    }

    for (uint32_t r = 0u; r < job.run_count; ++r) {
        uint8_t z = 0u;
        uint32_t x = 0u, y = 0u;
        if (!tile_id_to_zxy(job.tile_id + r, z, x, y)) {
            continue;
        }
        const double n = static_cast<double>(1ull << z);
        for (const auto& f : tmp_feats) {
            const double fx = (static_cast<double>(x) + f.tx / static_cast<double>(f.extent)) / n;
            const double fy = (static_cast<double>(y) + f.ty / static_cast<double>(f.extent)) / n;
            const double lon = std::clamp(fx * 360.0 - 180.0, -180.0, 180.0);
            const double merc_y = kPi * (1.0 - 2.0 * fy);
            const double lat = std::clamp(std::atan(std::sinh(merc_y)) * (180.0 / kPi), -85.051129, 85.051129);
            if (!std::isfinite(lat) || !std::isfinite(lon)) {
                continue;
            }
            out_raw.push_back(RawFeature{f.kind, lat, lon, f.name_ru, f.name_alt});
        }
    }
    return TV_GAZETTEER_OK;
}

int run_tile_jobs(
    const uint8_t* file_ptr,
    uint8_t tile_comp,
    const std::vector<TileJob>& jobs,
    std::vector<RawFeature>& out_all,
    uint32_t& out_tiles_scanned
) {
    if (jobs.empty()) {
        return TV_GAZETTEER_OK;
    }
    const unsigned hw = std::thread::hardware_concurrency();
    const size_t num_threads = (jobs.size() >= 32u && hw > 1u)
                                   ? std::min<size_t>(4u, static_cast<size_t>(hw))
                                   : 1u;

    if (num_threads <= 1u) {
        std::vector<uint8_t> inflate_buf;
        inflate_buf.reserve(65536u);
        std::vector<ParsedFeatureIntermediate> tmp_feats;
        for (const auto& job : jobs) {
            const int rc = scan_single_tile_job(
                file_ptr, tile_comp, job, inflate_buf, tmp_feats, out_all, out_tiles_scanned);
            if (rc != TV_GAZETTEER_OK) {
                return rc;
            }
        }
        return TV_GAZETTEER_OK;
    }

    std::vector<std::vector<RawFeature>> per_thread_feats(num_threads);
    std::vector<uint32_t> per_thread_scanned(num_threads, 0u);
    std::vector<int> per_thread_err(num_threads, TV_GAZETTEER_OK);
    std::atomic<bool> cancel{false};
    std::vector<std::thread> threads;
    threads.reserve(num_threads);

    struct ThreadJoinGuard {
        std::atomic<bool>& cancel_flag;
        std::vector<std::thread>& pool;
        bool cancel_on_exit = true;

        void join_all() noexcept {
            for (auto& th : pool) {
                if (th.joinable()) {
                    th.join();
                }
            }
        }

        ~ThreadJoinGuard() noexcept {
            if (cancel_on_exit) {
                cancel_flag.store(true, std::memory_order_relaxed);
            }
            join_all();
        }
    };
    ThreadJoinGuard join_guard{cancel, threads, true};

    for (size_t tid = 0u; tid < num_threads; ++tid) {
        threads.emplace_back([&, tid]() {
            try {
                std::vector<uint8_t> inflate_buf;
                inflate_buf.reserve(65536u);
                std::vector<ParsedFeatureIntermediate> tmp_feats;
                auto& local_out = per_thread_feats[tid];
                uint32_t local_scanned = 0u;
                for (size_t i = tid; i < jobs.size(); i += num_threads) {
                    if (cancel.load(std::memory_order_relaxed)) {
                        break;
                    }
                    const int rc = scan_single_tile_job(
                        file_ptr, tile_comp, jobs[i], inflate_buf, tmp_feats, local_out, local_scanned);
                    if (rc != TV_GAZETTEER_OK) {
                        per_thread_err[tid] = rc;
                        cancel.store(true, std::memory_order_relaxed);
                        break;
                    }
                }
                per_thread_scanned[tid] = local_scanned;
            } catch (const std::bad_alloc&) {
                per_thread_err[tid] = TV_GAZETTEER_ERR_OOM;
                cancel.store(true, std::memory_order_relaxed);
            } catch (...) {
                per_thread_err[tid] = TV_GAZETTEER_ERR_IO;
                cancel.store(true, std::memory_order_relaxed);
            }
        });
    }
    join_guard.cancel_on_exit = false;
    join_guard.join_all();

    for (size_t tid = 0u; tid < num_threads; ++tid) {
        if (per_thread_err[tid] != TV_GAZETTEER_OK) {
            return per_thread_err[tid];
        }
    }

    size_t add_total = 0u;
    for (size_t tid = 0u; tid < num_threads; ++tid) {
        out_tiles_scanned += per_thread_scanned[tid];
        add_total += per_thread_feats[tid].size();
    }
    out_all.reserve(out_all.size() + add_total);
    for (size_t tid = 0u; tid < num_threads; ++tid) {
        for (auto& rf : per_thread_feats[tid]) {
            out_all.push_back(std::move(rf));
        }
    }
    return TV_GAZETTEER_OK;
}

struct DedupKey {
    uint8_t kind = 0u;
    int32_t lat_bucket = 0;
    int32_t lon_bucket = 0;
    std::string norm_name;

    bool operator==(const DedupKey& o) const noexcept {
        return kind == o.kind && lat_bucket == o.lat_bucket && lon_bucket == o.lon_bucket &&
               norm_name == o.norm_name;
    }
};

struct DedupKeyHash {
    size_t operator()(const DedupKey& k) const noexcept {
        size_t h = std::hash<std::string>{}(k.norm_name);
        h ^= static_cast<size_t>(k.kind) + 0x9e3779b9u + (h << 6u) + (h >> 2u);
        h ^= static_cast<size_t>(static_cast<uint32_t>(k.lat_bucket)) + 0x9e3779b9u + (h << 6u) + (h >> 2u);
        h ^= static_cast<size_t>(static_cast<uint32_t>(k.lon_bucket)) + 0x9e3779b9u + (h << 6u) + (h >> 2u);
        return h;
    }
};

struct DedupAccum {
    uint8_t kind = 0u;
    double sum_lat = 0.0;
    double sum_lon = 0.0;
    uint32_t count = 0u;
    std::string name_ru;
    std::string name_alt;
};

struct FinalEntry {
    uint8_t kind = 0u;
    int32_t lat_e6 = 0;
    int32_t lon_e6 = 0;
    std::string name_ru;
    std::string name_alt;
};

class MappedReadOnlyFile {
public:
    MappedReadOnlyFile() = default;
    ~MappedReadOnlyFile() { close_all(); }
    MappedReadOnlyFile(const MappedReadOnlyFile&) = delete;
    MappedReadOnlyFile& operator=(const MappedReadOnlyFile&) = delete;

    int open_path(const char* path) noexcept {
        fd_ = ::open(path, O_RDONLY);
        if (fd_ < 0) {
            return TV_GAZETTEER_ERR_IO;
        }
        struct stat st{};
        if (::fstat(fd_, &st) != 0 || !S_ISREG(st.st_mode)) {
            close_all();
            return TV_GAZETTEER_ERR_IO;
        }
        if (st.st_size < static_cast<off_t>(kPmTilesHeaderSize) ||
            static_cast<uint64_t>(st.st_size) > std::numeric_limits<size_t>::max()) {
            close_all();
            return TV_GAZETTEER_ERR_FORMAT;
        }
        size_ = static_cast<size_t>(st.st_size);
        void* p = ::mmap(nullptr, size_, PROT_READ, MAP_PRIVATE, fd_, 0);
        if (p == MAP_FAILED) {
            close_all();
            return TV_GAZETTEER_ERR_IO;
        }
        ptr_ = static_cast<const uint8_t*>(p);
        return TV_GAZETTEER_OK;
    }

    const uint8_t* data() const noexcept { return ptr_; }
    size_t size() const noexcept { return size_; }

private:
    void close_all() noexcept {
        if (ptr_ != nullptr && size_ > 0u) {
            ::munmap(const_cast<uint8_t*>(ptr_), size_);
            ptr_ = nullptr;
            size_ = 0u;
        }
        if (fd_ >= 0) {
            ::close(fd_);
            fd_ = -1;
        }
    }

    int fd_ = -1;
    const uint8_t* ptr_ = nullptr;
    size_t size_ = 0u;
};

int write_binary_atomic(const char* output_bin_path, const std::vector<FinalEntry>& entries) {
    const std::string final_path(output_bin_path);
    const std::string tmp_tmpl = final_path + ".tmp.XXXXXX";

    std::vector<uint8_t> buf;
    buf.reserve(12u + entries.size() * 48u);
    buf.push_back('T');
    buf.push_back('V');
    buf.push_back('G');
    buf.push_back('Z');
    append_le_u16(buf, static_cast<uint16_t>(TV_GAZETTEER_FORMAT_VERSION));
    append_le_u16(buf, 0u);
    append_le_u32(buf, static_cast<uint32_t>(entries.size()));

    for (const auto& e : entries) {
        buf.push_back(e.kind);
        buf.push_back(0u);
        append_le_i32(buf, e.lat_e6);
        append_le_i32(buf, e.lon_e6);
        append_le_u16(buf, static_cast<uint16_t>(e.name_ru.size()));
        buf.insert(buf.end(), e.name_ru.begin(), e.name_ru.end());
        append_le_u16(buf, static_cast<uint16_t>(e.name_alt.size()));
        buf.insert(buf.end(), e.name_alt.begin(), e.name_alt.end());
    }

    std::vector<char> tmp_buf(tmp_tmpl.begin(), tmp_tmpl.end());
    tmp_buf.push_back('\0');
    const int fd = ::mkstemp(tmp_buf.data());
    if (fd < 0) {
        return TV_GAZETTEER_ERR_IO;
    }
    (void)::fchmod(fd, 0644);

    bool ok = true;
    size_t written = 0u;
    while (written < buf.size()) {
        const ssize_t n = ::write(fd, buf.data() + written, buf.size() - written);
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            ok = false;
            break;
        }
        if (n == 0) {
            ok = false;
            break;
        }
        written += static_cast<size_t>(n);
    }
    if (ok && ::fsync(fd) != 0) {
        ok = false;
    }
    if (::close(fd) != 0) {
        ok = false;
    }
    if (!ok) {
        ::unlink(tmp_buf.data());
        return TV_GAZETTEER_ERR_IO;
    }
    if (::rename(tmp_buf.data(), final_path.c_str()) != 0) {
        ::unlink(tmp_buf.data());
        return TV_GAZETTEER_ERR_IO;
    }

    // Best-effort parent directory fsync for atomic rename durability.
    const size_t slash = final_path.find_last_of('/');
    const std::string parent_dir = (slash == std::string::npos)
                                       ? "."
                                       : (slash == 0u ? "/" : final_path.substr(0u, slash));
    const int dfd = ::open(parent_dir.c_str(), O_RDONLY);
    if (dfd >= 0) {
        (void)::fsync(dfd);
        ::close(dfd);
    }
    return TV_GAZETTEER_OK;
}

int build_gazetteer_impl(
    const char* pmtiles_path,
    const char* output_bin_path,
    tv_gazetteer_stats_t* out_stats
) {
    if (pmtiles_path == nullptr || pmtiles_path[0] == '\0' ||
        output_bin_path == nullptr || output_bin_path[0] == '\0') {
        return TV_GAZETTEER_ERR_INVALID_ARG;
    }
    if (out_stats != nullptr) {
        std::memset(out_stats, 0, sizeof(*out_stats));
    }

    const auto t0 = std::chrono::steady_clock::now();

    MappedReadOnlyFile mapped;
    const int open_rc = mapped.open_path(pmtiles_path);
    if (open_rc != TV_GAZETTEER_OK) {
        return open_rc;
    }

    const uint8_t* ptr = mapped.data();
    const size_t sz = mapped.size();
    if (std::memcmp(ptr, "PMTiles", 7u) != 0 || ptr[7] != 3u) {
        return TV_GAZETTEER_ERR_FORMAT;
    }

    PmTilesHeader hdr{};
    hdr.root_dir_offset = read_le_u64(ptr + 8u);
    hdr.root_dir_length = read_le_u64(ptr + 16u);
    hdr.leaf_dirs_offset = read_le_u64(ptr + 40u);
    hdr.leaf_dirs_length = read_le_u64(ptr + 48u);
    hdr.tile_data_offset = read_le_u64(ptr + 56u);
    hdr.tile_data_length = read_le_u64(ptr + 64u);
    hdr.internal_compression = ptr[97];
    hdr.tile_compression = ptr[98];
    hdr.tile_type = ptr[99];
    hdr.min_zoom = ptr[100];
    hdr.max_zoom = ptr[101];

    if (hdr.tile_type != kPmTilesTypeMvt ||
        hdr.min_zoom > hdr.max_zoom ||
        hdr.max_zoom > kMaxSupportedZoom) {
        return TV_GAZETTEER_ERR_FORMAT;
    }
    if ((hdr.internal_compression != kPmTilesCompNone && hdr.internal_compression != kPmTilesCompGzip) ||
        (hdr.tile_compression != kPmTilesCompNone && hdr.tile_compression != kPmTilesCompGzip)) {
        return TV_GAZETTEER_ERR_UNSUPPORTED;
    }
    if (hdr.root_dir_length == 0u ||
        !check_slice(hdr.root_dir_offset, hdr.root_dir_length, sz) ||
        !check_slice(hdr.leaf_dirs_offset, hdr.leaf_dirs_length, sz) ||
        !check_slice(hdr.tile_data_offset, hdr.tile_data_length, sz)) {
        return TV_GAZETTEER_ERR_FORMAT;
    }

    TargetZooms tz{};
    tz.z_place = std::min<uint8_t>(hdr.max_zoom, 11u);
    tz.z_place_fallback = std::min<uint8_t>(hdr.max_zoom, 12u);
    tz.z_park_water = std::min<uint8_t>(hdr.max_zoom, 13u);
    tz.z_street = std::min<uint8_t>(hdr.max_zoom, 14u);

    std::vector<TileJob> primary_jobs;
    std::vector<TileJob> fallback_place_jobs;
    size_t leaf_visits = 0u;
    const int dir_rc = collect_tile_jobs_recursive(
        ptr, sz, hdr, hdr.root_dir_offset, hdr.root_dir_length,
        tz, 0, leaf_visits, primary_jobs, fallback_place_jobs);
    if (dir_rc != TV_GAZETTEER_OK) {
        return dir_rc;
    }

    std::vector<RawFeature> raw_features;
    uint32_t tiles_scanned = 0u;
    const int scan_rc = run_tile_jobs(ptr, hdr.tile_compression, primary_jobs, raw_features, tiles_scanned);
    if (scan_rc != TV_GAZETTEER_OK) {
        return scan_rc;
    }

    bool has_places = false;
    for (const auto& rf : raw_features) {
        if (rf.kind == TV_GAZETTEER_KIND_PLACE_CITY || rf.kind == TV_GAZETTEER_KIND_PLACE_DISTRICT) {
            has_places = true;
            break;
        }
    }
    if (!has_places && !fallback_place_jobs.empty()) {
        const int fb_rc =
            run_tile_jobs(ptr, hdr.tile_compression, fallback_place_jobs, raw_features, tiles_scanned);
        if (fb_rc != TV_GAZETTEER_OK) {
            return fb_rc;
        }
    }

    // Deduplicate by (kind, normalized_lowercase_name_ru, ~2km spatial bucket) keeping centroid.
    std::unordered_map<DedupKey, DedupAccum, DedupKeyHash> dedup;
    dedup.reserve(raw_features.size());
    for (const auto& rf : raw_features) {
        std::string norm = normalize_lowercase_utf8(rf.name_ru);
        if (norm.empty()) {
            continue;
        }
        const int32_t lat_b = static_cast<int32_t>(std::floor(rf.lat / 0.018));
        const double cos_lat = std::max(0.1, std::cos(rf.lat * (kPi / 180.0)));
        const int32_t lon_b = static_cast<int32_t>(std::floor((rf.lon * cos_lat) / 0.018));

        DedupKey key{rf.kind, lat_b, lon_b, std::move(norm)};
        auto it = dedup.find(key);
        if (it == dedup.end()) {
            DedupAccum acc{};
            acc.kind = rf.kind;
            acc.sum_lat = rf.lat;
            acc.sum_lon = rf.lon;
            acc.count = 1u;
            acc.name_ru = rf.name_ru;
            acc.name_alt = rf.name_alt;
            dedup.emplace(std::move(key), std::move(acc));
        } else {
            it->second.sum_lat += rf.lat;
            it->second.sum_lon += rf.lon;
            ++it->second.count;
            if (it->second.name_alt.empty() && !rf.name_alt.empty()) {
                it->second.name_alt = rf.name_alt;
            }
        }
    }

    std::vector<FinalEntry> entries;
    entries.reserve(dedup.size());
    for (auto& kv : dedup) {
        auto& acc = kv.second;
        const double avg_lat = acc.sum_lat / static_cast<double>(acc.count);
        const double avg_lon = acc.sum_lon / static_cast<double>(acc.count);
        FinalEntry fe{};
        fe.kind = acc.kind;
        fe.lat_e6 = static_cast<int32_t>(std::llround(avg_lat * 1000000.0));
        fe.lon_e6 = static_cast<int32_t>(std::llround(avg_lon * 1000000.0));
        fe.name_ru = std::move(acc.name_ru);
        fe.name_alt = std::move(acc.name_alt);
        entries.push_back(std::move(fe));
    }

    std::sort(entries.begin(), entries.end(), [](const FinalEntry& a, const FinalEntry& b) {
        if (a.kind != b.kind) return a.kind < b.kind;
        if (a.name_ru != b.name_ru) return a.name_ru < b.name_ru;
        if (a.lat_e6 != b.lat_e6) return a.lat_e6 < b.lat_e6;
        return a.lon_e6 < b.lon_e6;
    });

    if (entries.size() > TV_GAZETTEER_MAX_ENTRIES) {
        entries.resize(TV_GAZETTEER_MAX_ENTRIES);
    }

    const int write_rc = write_binary_atomic(output_bin_path, entries);
    if (write_rc != TV_GAZETTEER_OK) {
        return write_rc;
    }

    const auto elapsed = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - t0);
    if (out_stats != nullptr) {
        out_stats->tiles_scanned = tiles_scanned;
        out_stats->entries_written = static_cast<uint32_t>(entries.size());
        out_stats->elapsed_ms = static_cast<uint32_t>(
            std::min<int64_t>(elapsed.count(), static_cast<int64_t>(std::numeric_limits<uint32_t>::max())));
    }
    return TV_GAZETTEER_OK;
}

} // namespace

} // namespace traverse::gazetteer::detail

extern "C" {

TV_GAZETTEER_API int tv_gazetteer_build_from_pmtiles(
    const char* pmtiles_path,
    const char* output_bin_path,
    tv_gazetteer_stats_t* out_stats
) {
    try {
        return traverse::gazetteer::detail::build_gazetteer_impl(
            pmtiles_path, output_bin_path, out_stats);
    } catch (const std::bad_alloc&) {
        return TV_GAZETTEER_ERR_OOM;
    } catch (...) {
        return TV_GAZETTEER_ERR_IO;
    }
}

} // extern "C"
