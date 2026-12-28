#include "world_tile_internal.hpp"

#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <condition_variable>
#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <list>
#include <memory>
#include <mutex>
#include <new>
#include <shared_mutex>
#include <string>
#include <string_view>
#include <unordered_map>
#include <unordered_set>
#include <utility>
#include <vector>

static_assert(sizeof(tv_world_pack_entry_t) == 56u, "tv_world_pack_entry_t LP64 ABI size");
static_assert(sizeof(tv_world_tile_result_t) == 32u, "tv_world_tile_result_t LP64 ABI size");

namespace traverse::world_tiles::detail {

namespace {

constexpr size_t kPmTilesHeaderSize = 127u;
constexpr uint8_t kPmTilesCompNone = 1u;
constexpr uint8_t kPmTilesCompGzip = 2u;
constexpr uint8_t kPmTilesTypeMvt = 1u;
constexpr int kMaxLeafDepth = 4;
constexpr uint64_t kMaxDirEntries = 500000ull;
constexpr size_t kMaxDirDecompressedBytes = static_cast<size_t>(16u) * 1024u * 1024u;
constexpr size_t kMaxTileDecompressedBytes = static_cast<size_t>(32u) * 1024u * 1024u;
constexpr size_t kMaxPackCount = 256u;
constexpr size_t kMaxPackIdChars = 128u;
constexpr size_t kMaxPathChars = 4096u;
constexpr size_t kMaxLeafCacheEntries = 64u;
constexpr double kPi = 3.14159265358979323846;

uint16_t read_le_u16(const uint8_t* p) noexcept {
    return static_cast<uint16_t>(p[0]) | static_cast<uint16_t>(static_cast<uint16_t>(p[1]) << 8u);
}

uint32_t read_le_u32(const uint8_t* p) noexcept {
    return static_cast<uint32_t>(p[0]) |
           (static_cast<uint32_t>(p[1]) << 8u) |
           (static_cast<uint32_t>(p[2]) << 16u) |
           (static_cast<uint32_t>(p[3]) << 24u);
}

uint64_t read_le_u64(const uint8_t* p) noexcept {
    return static_cast<uint64_t>(read_le_u32(p)) | (static_cast<uint64_t>(read_le_u32(p + 4u)) << 32u);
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

bool is_safe_path(const char* path) noexcept {
    if (path == nullptr || path[0] == '\0') {
        return false;
    }
    const size_t len = strnlen(path, kMaxPathChars + 1u);
    if (len == 0u || len > kMaxPathChars) {
        return false;
    }
    size_t seg_start = 0u;
    for (size_t i = 0u; i <= len; ++i) {
        const char ch = path[i];
        if (ch == '/' || ch == '\\' || ch == '\0') {
            const size_t seg_len = i - seg_start;
            if (seg_len == 2u && path[seg_start] == '.' && path[seg_start + 1u] == '.') {
                return false;
            }
            seg_start = i + 1u;
        } else if (static_cast<unsigned char>(ch) < 0x20u) {
            return false;
        }
    }
    return true;
}

bool is_valid_pack_id(const char* pack_id) noexcept {
    if (pack_id == nullptr || pack_id[0] == '\0') {
        return false;
    }
    const size_t len = strnlen(pack_id, kMaxPackIdChars + 1u);
    if (len == 0u || len > kMaxPackIdChars) {
        return false;
    }
    for (size_t i = 0u; i < len; ++i) {
        if (static_cast<unsigned char>(pack_id[i]) < 0x20u) {
            return false;
        }
    }
    return true;
}

bool is_valid_bbox(double min_lon, double min_lat, double max_lon, double max_lat) noexcept {
    return std::isfinite(min_lon) && std::isfinite(min_lat) &&
           std::isfinite(max_lon) && std::isfinite(max_lat) &&
           min_lon >= -180.0 && max_lon <= 180.0 &&
           min_lat >= -90.0 && max_lat <= 90.0 &&
           min_lon < max_lon && min_lat < max_lat;
}

// ---------------------------------------------------------------------------
// Self-contained RFC 1951 (DEFLATE) + RFC 1952 (GZIP) inflate (zero -lz link dep).
// ---------------------------------------------------------------------------

constexpr unsigned kHuffFastBits = 10u;
constexpr size_t kHuffFastSize = 1u << kHuffFastBits;
constexpr unsigned kHuffMaxBits = 15u;

struct HuffTable {
    std::array<uint16_t, kHuffFastSize> fast{};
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
    // Heap-allocate dynamic Huffman tables to keep stack frames well under 32 KiB (-Wframe-larger-than=32768).
    std::unique_ptr<HuffTable> dyn_ll;
    std::unique_ptr<HuffTable> dyn_dist;
    std::unique_ptr<HuffTable> cl_tbl;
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
            uint32_t hlit_r = 0u;
            uint32_t hdist_r = 0u;
            uint32_t hclen_r = 0u;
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
            if (!cl_tbl) {
                cl_tbl = std::make_unique<HuffTable>();
            }
            if (!cl_tbl->build(cl_lens, 19u)) {
                return false;
            }

            const size_t total = hlit + hdist;
            uint8_t lens[320]{};
            size_t idx = 0u;
            while (idx < total) {
                uint16_t sym = 0u;
                if (!br.decode_symbol(*cl_tbl, sym)) {
                    return false;
                }
                if (sym < 16u) {
                    lens[idx++] = static_cast<uint8_t>(sym);
                } else if (sym == 16u) {
                    if (idx == 0u) return false;
                    uint32_t rep = 0u;
                    if (!br.read_bits(2u, rep)) return false;
                    rep += 3u;
                    if (idx + rep > total) return false;
                    const uint8_t prev = lens[idx - 1u];
                    for (uint32_t r = 0u; r < rep; ++r) lens[idx++] = prev;
                } else if (sym == 17u) {
                    uint32_t rep = 0u;
                    if (!br.read_bits(3u, rep)) return false;
                    rep += 3u;
                    if (idx + rep > total) return false;
                    for (uint32_t r = 0u; r < rep; ++r) lens[idx++] = 0u;
                } else if (sym == 18u) {
                    uint32_t rep = 0u;
                    if (!br.read_bits(7u, rep)) return false;
                    rep += 11u;
                    if (idx + rep > total) return false;
                    for (uint32_t r = 0u; r < rep; ++r) lens[idx++] = 0u;
                } else {
                    return false;
                }
            }
            if (!dyn_ll) {
                dyn_ll = std::make_unique<HuffTable>();
            }
            if (lens[256] == 0u || !dyn_ll->build(lens, hlit)) {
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
                if (!dyn_dist) {
                    dyn_dist = std::make_unique<HuffTable>();
                }
                if (!dyn_dist->build(lens + hlit, hdist)) {
                    return false;
                }
                dist_tbl = dyn_dist.get();
            } else {
                dist_tbl = nullptr;
            }
            ll_tbl = dyn_ll.get();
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
        if ((flg & 0x04u) != 0u) {
            if (hdr + 2u > src_len) return false;
            const uint16_t xlen = read_le_u16(src + hdr);
            hdr += 2u;
            if (xlen > src_len - hdr) return false;
            hdr += xlen;
        }
        if ((flg & 0x08u) != 0u) {
            while (hdr < src_len && src[hdr] != 0u) ++hdr;
            if (hdr >= src_len) return false;
            ++hdr;
        }
        if ((flg & 0x10u) != 0u) {
            while (hdr < src_len && src[hdr] != 0u) ++hdr;
            if (hdr >= src_len) return false;
            ++hdr;
        }
        if ((flg & 0x02u) != 0u) {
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
// PMTiles v3 Header, Hilbert zxy -> tile_id & Directory Lookup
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

struct DirEntry {
    uint64_t tile_id = 0u;
    uint64_t offset = 0u;
    uint64_t length = 0u;
    uint64_t run_length = 0u;
};

bool zxy_to_tile_id(uint8_t z, uint32_t x, uint32_t y, uint64_t& out_tile_id) noexcept {
    if (z > TV_WORLD_TILE_MAX_ZOOM) {
        return false;
    }
    const uint64_t n = 1ull << z;
    if (static_cast<uint64_t>(x) >= n || static_cast<uint64_t>(y) >= n) {
        return false;
    }
    if (z == 0u) {
        out_tile_id = 0u;
        return true;
    }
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
    out_tile_id = base + d;
    return true;
}

bool parse_pmtiles_header(const uint8_t* data, size_t file_size, PmTilesHeader& hdr) noexcept {
    if (data == nullptr || file_size < kPmTilesHeaderSize) {
        return false;
    }
    if (std::memcmp(data, "PMTiles", 7u) != 0 || data[7] != 3u) {
        return false;
    }
    hdr.root_dir_offset = read_le_u64(data + 8u);
    hdr.root_dir_length = read_le_u64(data + 16u);
    hdr.leaf_dirs_offset = read_le_u64(data + 40u);
    hdr.leaf_dirs_length = read_le_u64(data + 48u);
    hdr.tile_data_offset = read_le_u64(data + 56u);
    hdr.tile_data_length = read_le_u64(data + 64u);
    hdr.internal_compression = data[97];
    hdr.tile_compression = data[98];
    hdr.tile_type = data[99];
    hdr.min_zoom = data[100];
    hdr.max_zoom = data[101];

    if (hdr.tile_type != kPmTilesTypeMvt) {
        return false;
    }
    if (hdr.internal_compression != kPmTilesCompNone && hdr.internal_compression != kPmTilesCompGzip) {
        return false;
    }
    if (hdr.tile_compression != kPmTilesCompNone && hdr.tile_compression != kPmTilesCompGzip) {
        return false;
    }
    if (hdr.min_zoom > hdr.max_zoom || hdr.max_zoom > TV_WORLD_TILE_MAX_ZOOM) {
        return false;
    }
    if (!check_slice(hdr.root_dir_offset, hdr.root_dir_length, file_size) ||
        !check_slice(hdr.leaf_dirs_offset, hdr.leaf_dirs_length, file_size) ||
        !check_slice(hdr.tile_data_offset, hdr.tile_data_length, file_size)) {
        return false;
    }
    return true;
}

bool parse_directory_entries(
    const uint8_t* raw_dir,
    size_t raw_len,
    uint8_t internal_comp,
    std::vector<DirEntry>& out_entries
) {
    out_entries.clear();
    if (raw_len == 0u) {
        return true;
    }
    if (raw_dir == nullptr) {
        return false;
    }

    std::vector<uint8_t> decompressed;
    const uint8_t* dir_ptr = raw_dir;
    size_t dir_len = raw_len;
    if (internal_comp == kPmTilesCompGzip) {
        if (!decompress_gzip(raw_dir, raw_len, kMaxDirDecompressedBytes, decompressed)) {
            return false;
        }
        dir_ptr = decompressed.data();
        dir_len = decompressed.size();
    } else if (internal_comp != kPmTilesCompNone) {
        return false;
    }

    size_t pos = 0u;
    uint64_t n = 0u;
    if (!read_varint(dir_ptr, dir_len, pos, n) || n > kMaxDirEntries) {
        return false;
    }
    const size_t count = static_cast<size_t>(n);
    out_entries.resize(count);

    uint64_t last_id = 0u;
    for (size_t i = 0u; i < count; ++i) {
        uint64_t delta = 0u;
        if (!read_varint(dir_ptr, dir_len, pos, delta) ||
            delta > std::numeric_limits<uint64_t>::max() - last_id) {
            return false;
        }
        last_id += delta;
        out_entries[i].tile_id = last_id;
    }
    for (size_t i = 0u; i < count; ++i) {
        if (!read_varint(dir_ptr, dir_len, pos, out_entries[i].run_length)) {
            return false;
        }
    }
    for (size_t i = 0u; i < count; ++i) {
        if (!read_varint(dir_ptr, dir_len, pos, out_entries[i].length)) {
            return false;
        }
    }
    for (size_t i = 0u; i < count; ++i) {
        uint64_t tmp = 0u;
        if (!read_varint(dir_ptr, dir_len, pos, tmp)) {
            return false;
        }
        if (tmp == 0u) {
            if (i == 0u) {
                return false;
            }
            const uint64_t prev_off = out_entries[i - 1u].offset;
            const uint64_t prev_len = out_entries[i - 1u].length;
            if (prev_len > std::numeric_limits<uint64_t>::max() - prev_off) {
                return false;
            }
            out_entries[i].offset = prev_off + prev_len;
        } else {
            out_entries[i].offset = tmp - 1u;
        }
    }
    return pos == dir_len;
}

const DirEntry* find_dir_entry(const std::vector<DirEntry>& entries, uint64_t tile_id) noexcept {
    if (entries.empty()) {
        return nullptr;
    }
    size_t lo = 0u;
    size_t hi = entries.size();
    while (lo < hi) {
        const size_t mid = lo + ((hi - lo) >> 1u);
        if (entries[mid].tile_id <= tile_id) {
            lo = mid + 1u;
        } else {
            hi = mid;
        }
    }
    if (lo == 0u) {
        return nullptr;
    }
    return &entries[lo - 1u];
}

// ---------------------------------------------------------------------------
// Bounded LRU Mapped-File / FD Pool (strictly <= max_open_files FDs at all times)
// ---------------------------------------------------------------------------

struct MappedFile {
    int fd = -1;
    void* map_ptr = MAP_FAILED;
    size_t size = 0u;
    std::atomic<uint32_t>* live_fd_counter = nullptr;

    MappedFile() noexcept = default;

    ~MappedFile() noexcept {
        if (map_ptr != MAP_FAILED && map_ptr != nullptr && size > 0u) {
            ::munmap(map_ptr, size);
        }
        if (fd >= 0) {
            ::close(fd);
            if (live_fd_counter != nullptr) {
                live_fd_counter->fetch_sub(1u, std::memory_order_acq_rel);
            }
        }
    }

    MappedFile(const MappedFile&) = delete;
    MappedFile& operator=(const MappedFile&) = delete;

    const uint8_t* bytes() const noexcept {
        return (map_ptr != MAP_FAILED && map_ptr != nullptr)
                   ? static_cast<const uint8_t*>(map_ptr)
                   : nullptr;
    }
};

class BoundedFdPool {
public:
    explicit BoundedFdPool(uint32_t max_open_files) noexcept
        : max_open_files_(max_open_files) {}

    ~BoundedFdPool() noexcept {
        clear();
    }

    class Pin {
    public:
        Pin() noexcept = default;
        Pin(BoundedFdPool* pool, std::shared_ptr<MappedFile> file) noexcept
            : pool_(pool), file_(std::move(file)) {}

        ~Pin() noexcept { release(); }

        Pin(Pin&& other) noexcept : pool_(other.pool_), file_(std::move(other.file_)) {
            other.pool_ = nullptr;
        }

        Pin& operator=(Pin&& other) noexcept {
            if (this != &other) {
                release();
                pool_ = other.pool_;
                file_ = std::move(other.file_);
                other.pool_ = nullptr;
            }
            return *this;
        }

        Pin(const Pin&) = delete;
        Pin& operator=(const Pin&) = delete;

        const MappedFile* get() const noexcept { return file_.get(); }
        explicit operator bool() const noexcept { return file_ != nullptr; }

        void release() noexcept {
            if (file_) {
                file_.reset();
                if (pool_ != nullptr) {
                    pool_->notify_release();
                    pool_ = nullptr;
                }
            }
        }

    private:
        BoundedFdPool* pool_ = nullptr;
        std::shared_ptr<MappedFile> file_;
    };

    uint32_t max_open_files() const noexcept { return max_open_files_; }

    uint32_t open_fd_count() const noexcept {
        return live_fd_count_.load(std::memory_order_acquire);
    }

    void clear() noexcept {
        std::unique_lock<std::mutex> lock(mu_);
        lru_map_.clear();
        lru_list_.clear();
        cv_.notify_all();
    }

    Pin acquire(const std::string& path, tv_world_tile_status_t& out_err) {
        out_err = TV_WORLD_TILE_OK;
        std::unique_lock<std::mutex> lock(mu_);
        while (true) {
            auto it = lru_map_.find(path);
            if (it != lru_map_.end()) {
                lru_list_.splice(lru_list_.begin(), lru_list_, it->second);
                return Pin(this, it->second->file);
            }

            // Enforce hard FD cap across both cached LRU entries and any pins orphaned by clear().
            while (lru_list_.size() + in_flight_opens_ >= max_open_files_ ||
                   live_fd_count_.load(std::memory_order_acquire) + in_flight_opens_ >= max_open_files_) {
                bool evicted = false;
                for (auto rit = lru_list_.rbegin(); rit != lru_list_.rend(); ++rit) {
                    if (rit->file.use_count() == 1) {
                        auto fwd = std::next(rit).base();
                        lru_map_.erase(fwd->path);
                        lru_list_.erase(fwd);
                        evicted = true;
                        break;
                    }
                }
                if (!evicted) {
                    cv_.wait(lock);
                    break;
                }
            }

            // Re-check map after possible wait.
            it = lru_map_.find(path);
            if (it != lru_map_.end()) {
                lru_list_.splice(lru_list_.begin(), lru_list_, it->second);
                return Pin(this, it->second->file);
            }

            if (lru_list_.size() + in_flight_opens_ < max_open_files_ &&
                live_fd_count_.load(std::memory_order_acquire) + in_flight_opens_ < max_open_files_) {
                ++in_flight_opens_;
                break;
            }
        }

        lock.unlock();

        // Perform blocking open/fstat/mmap outside the pool mutex so cache hits never stall.
        auto mapped = open_mapped_file(path, out_err);

        lock.lock();
        --in_flight_opens_;
        if (!mapped) {
            cv_.notify_all();
            return Pin{};
        }

        // Another thread might have opened the same path concurrently.
        auto existing = lru_map_.find(path);
        if (existing != lru_map_.end()) {
            lru_list_.splice(lru_list_.begin(), lru_list_, existing->second);
            auto winner = existing->second->file;
            lock.unlock();
            mapped.reset();  // Close duplicate FD before returning.
            cv_.notify_all();
            return Pin(this, std::move(winner));
        }

        lru_list_.push_front(LruNode{path, mapped});
        lru_map_[path] = lru_list_.begin();
        cv_.notify_all();
        return Pin(this, std::move(mapped));
    }

    void notify_release() noexcept {
        std::lock_guard<std::mutex> lock(mu_);
        cv_.notify_all();
    }

private:
    struct LruNode {
        std::string path;
        std::shared_ptr<MappedFile> file;
    };

    std::shared_ptr<MappedFile> open_mapped_file(const std::string& path, tv_world_tile_status_t& out_err) {
        const int fd = ::open(path.c_str(), O_RDONLY | O_CLOEXEC);
        if (fd < 0) {
            out_err = TV_WORLD_TILE_ERR_IO;
            return nullptr;
        }
        auto mf = std::make_shared<MappedFile>();
        mf->fd = fd;
        mf->live_fd_counter = &live_fd_count_;
        live_fd_count_.fetch_add(1u, std::memory_order_acq_rel);

        struct stat st{};
        if (::fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
            out_err = TV_WORLD_TILE_ERR_IO;
            return nullptr;
        }
        if (st.st_size < static_cast<off_t>(kPmTilesHeaderSize)) {
            out_err = TV_WORLD_TILE_ERR_CORRUPT;
            return nullptr;
        }
        const auto file_size = static_cast<size_t>(st.st_size);
        void* ptr = ::mmap(nullptr, file_size, PROT_READ, MAP_PRIVATE, fd, 0);
        if (ptr == MAP_FAILED) {
            out_err = TV_WORLD_TILE_ERR_IO;
            return nullptr;
        }
        mf->map_ptr = ptr;
        mf->size = file_size;
        return mf;
    }

    uint32_t max_open_files_;
    std::atomic<uint32_t> live_fd_count_{0u};
    mutable std::mutex mu_;
    std::condition_variable cv_;
    size_t in_flight_opens_ = 0u;
    std::list<LruNode> lru_list_;
    std::unordered_map<std::string, std::list<LruNode>::iterator> lru_map_;
};

// ---------------------------------------------------------------------------
// Leaf Directory Cache (bounded LRU to avoid re-inflating hot leaf dirs)
// ---------------------------------------------------------------------------

struct LeafCacheKey {
    uint64_t pack_uid = 0u;
    uint64_t leaf_offset = 0u;
    uint64_t leaf_length = 0u;
    bool operator==(const LeafCacheKey&) const noexcept = default;
};

struct LeafCacheKeyHash {
    size_t operator()(const LeafCacheKey& k) const noexcept {
        return static_cast<size_t>(
            k.pack_uid ^ (k.leaf_offset * 0x9E3779B97F4A7C15ULL) ^ (k.leaf_length * 0xBF58476D1CE4E5B9ULL)
        );
    }
};

class LeafDirCache {
public:
    std::shared_ptr<const std::vector<DirEntry>> get(const LeafCacheKey& key) {
        std::lock_guard<std::mutex> lock(mu_);
        auto it = map_.find(key);
        if (it == map_.end()) {
            return nullptr;
        }
        list_.splice(list_.begin(), list_, it->second);
        return it->second->entries;
    }

    void put(const LeafCacheKey& key, std::shared_ptr<const std::vector<DirEntry>> entries) {
        std::lock_guard<std::mutex> lock(mu_);
        auto it = map_.find(key);
        if (it != map_.end()) {
            it->second->entries = std::move(entries);
            list_.splice(list_.begin(), list_, it->second);
            return;
        }
        if (list_.size() >= kMaxLeafCacheEntries) {
            map_.erase(list_.back().key);
            list_.pop_back();
        }
        list_.push_front(Node{key, std::move(entries)});
        map_[key] = list_.begin();
    }

    void clear() {
        std::lock_guard<std::mutex> lock(mu_);
        map_.clear();
        list_.clear();
    }

private:
    struct Node {
        LeafCacheKey key;
        std::shared_ptr<const std::vector<DirEntry>> entries;
    };

    std::mutex mu_;
    std::list<Node> list_;
    std::unordered_map<LeafCacheKey, std::list<Node>::iterator, LeafCacheKeyHash> map_;
};

// ---------------------------------------------------------------------------
// Indexed Pack State & Tile BBox Geometry
// ---------------------------------------------------------------------------

struct TileBBox {
    double min_lon = 0.0;
    double min_lat = 0.0;
    double max_lon = 0.0;
    double max_lat = 0.0;
};

TileBBox tile_zxy_to_bbox(uint8_t z, uint32_t x, uint32_t y) noexcept {
    const double n = static_cast<double>(1ull << z);
    const double min_lon = (static_cast<double>(x) / n) * 360.0 - 180.0;
    const double max_lon = (static_cast<double>(x + 1u) / n) * 360.0 - 180.0;
    const double max_lat_rad = std::atan(std::sinh(kPi * (1.0 - 2.0 * static_cast<double>(y) / n)));
    const double min_lat_rad = std::atan(std::sinh(kPi * (1.0 - 2.0 * static_cast<double>(y + 1u) / n)));
    constexpr double kRadToDeg = 180.0 / kPi;
    return TileBBox{min_lon, min_lat_rad * kRadToDeg, max_lon, max_lat_rad * kRadToDeg};
}

struct IndexedPack {
    uint64_t uid = 0u;
    std::string pack_id;
    std::string path;
    double min_lon = 0.0;
    double min_lat = 0.0;
    double max_lon = 0.0;
    double max_lat = 0.0;
    double bbox_area_deg2 = 0.0;
    uint32_t priority_rank = 0u;
    bool is_clipped_poly = false;
    bool is_world_base = false;

    tv_world_tile_status_t load_status = TV_WORLD_TILE_OK;
    PmTilesHeader header{};
    size_t indexed_file_size = 0u;
    std::vector<DirEntry> root_entries;

    bool intersects(const TileBBox& t) const noexcept {
        return max_lon > t.min_lon && min_lon < t.max_lon &&
               max_lat > t.min_lat && min_lat < t.max_lat;
    }

    bool strictly_covers(const TileBBox& t) const noexcept {
        return min_lon <= t.min_lon && max_lon >= t.max_lon &&
               min_lat <= t.min_lat && max_lat >= t.max_lat;
    }
};

struct PackTableSnapshot {
    uint64_t generation = 0u;
    std::vector<IndexedPack> regional_packs;
    std::vector<IndexedPack> world_base_packs;
};

void index_single_pack(IndexedPack& pack) {
    // Open transiently and close immediately so indexing 24..256 packs uses at most 1 FD.
    const int fd = ::open(pack.path.c_str(), O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        pack.load_status = TV_WORLD_TILE_ERR_IO;
        return;
    }

    struct stat st{};
    if (::fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
        ::close(fd);
        pack.load_status = TV_WORLD_TILE_ERR_IO;
        return;
    }
    if (st.st_size < static_cast<off_t>(kPmTilesHeaderSize)) {
        ::close(fd);
        pack.load_status = TV_WORLD_TILE_ERR_CORRUPT;
        return;
    }
    const auto file_size = static_cast<size_t>(st.st_size);
    void* ptr = ::mmap(nullptr, file_size, PROT_READ, MAP_PRIVATE, fd, 0);
    if (ptr == MAP_FAILED) {
        ::close(fd);
        pack.load_status = TV_WORLD_TILE_ERR_IO;
        return;
    }

    const auto* bytes = static_cast<const uint8_t*>(ptr);
    PmTilesHeader hdr{};
    if (!parse_pmtiles_header(bytes, file_size, hdr)) {
        ::munmap(ptr, file_size);
        ::close(fd);
        pack.load_status = TV_WORLD_TILE_ERR_CORRUPT;
        return;
    }

    std::vector<DirEntry> root;
    if (!parse_directory_entries(
            bytes + hdr.root_dir_offset,
            static_cast<size_t>(hdr.root_dir_length),
            hdr.internal_compression,
            root
        )) {
        ::munmap(ptr, file_size);
        ::close(fd);
        pack.load_status = TV_WORLD_TILE_ERR_CORRUPT;
        return;
    }

    ::munmap(ptr, file_size);
    ::close(fd);

    pack.header = hdr;
    pack.indexed_file_size = file_size;
    pack.root_entries = std::move(root);
    pack.load_status = TV_WORLD_TILE_OK;
}

struct ReadTilePayload {
    std::vector<uint8_t> bytes;
    bool is_gzipped = false;
};

tv_world_tile_status_t read_tile_from_pack(
    const IndexedPack& pack,
    uint8_t z,
    uint64_t tile_id,
    BoundedFdPool& fd_pool,
    LeafDirCache& leaf_cache,
    ReadTilePayload& out_payload
) {
    out_payload.bytes.clear();
    out_payload.is_gzipped = false;

    if (pack.load_status != TV_WORLD_TILE_OK) {
        return pack.load_status;
    }
    if (z < pack.header.min_zoom || z > pack.header.max_zoom) {
        return TV_WORLD_TILE_NOT_FOUND;
    }
    if (pack.root_entries.empty()) {
        return TV_WORLD_TILE_NOT_FOUND;
    }

    const DirEntry* entry = find_dir_entry(pack.root_entries, tile_id);
    if (entry == nullptr) {
        return TV_WORLD_TILE_NOT_FOUND;
    }

    tv_world_tile_status_t io_err = TV_WORLD_TILE_OK;
    BoundedFdPool::Pin pin;

    // Follow leaf directories up to kMaxLeafDepth.
    std::shared_ptr<const std::vector<DirEntry>> active_leaf;
    int depth = 0;
    while (entry != nullptr && entry->run_length == 0u) {
        if (depth >= kMaxLeafDepth) {
            return TV_WORLD_TILE_ERR_CORRUPT;
        }
        ++depth;

        const uint64_t leaf_off = entry->offset;
        const uint64_t leaf_len = entry->length;
        if (!check_slice(leaf_off, leaf_len, pack.header.leaf_dirs_length)) {
            return TV_WORLD_TILE_ERR_CORRUPT;
        }

        const LeafCacheKey cache_key{pack.uid, leaf_off, leaf_len};
        active_leaf = leaf_cache.get(cache_key);
        if (!active_leaf) {
            if (!pin) {
                pin = fd_pool.acquire(pack.path, io_err);
                if (!pin) {
                    return io_err;
                }
            }
            const MappedFile* mf = pin.get();
            const uint64_t abs_off = pack.header.leaf_dirs_offset + leaf_off;
            if (!check_slice(abs_off, leaf_len, mf->size)) {
                return TV_WORLD_TILE_ERR_CORRUPT;
            }
            auto parsed = std::make_shared<std::vector<DirEntry>>();
            if (!parse_directory_entries(
                    mf->bytes() + abs_off,
                    static_cast<size_t>(leaf_len),
                    pack.header.internal_compression,
                    *parsed
                )) {
                return TV_WORLD_TILE_ERR_CORRUPT;
            }
            leaf_cache.put(cache_key, parsed);
            active_leaf = std::move(parsed);
        }

        entry = find_dir_entry(*active_leaf, tile_id);
        if (entry == nullptr) {
            return TV_WORLD_TILE_NOT_FOUND;
        }
    }

    if (entry == nullptr || entry->run_length == 0u) {
        return TV_WORLD_TILE_NOT_FOUND;
    }
    if (tile_id < entry->tile_id || (tile_id - entry->tile_id) >= entry->run_length) {
        return TV_WORLD_TILE_NOT_FOUND;
    }
    if (entry->length == 0u) {
        return TV_WORLD_TILE_NOT_FOUND;
    }
    if (entry->length > kMaxTileDecompressedBytes) {
        return TV_WORLD_TILE_ERR_CORRUPT;
    }
    if (!check_slice(entry->offset, entry->length, pack.header.tile_data_length)) {
        return TV_WORLD_TILE_ERR_CORRUPT;
    }

    if (!pin) {
        pin = fd_pool.acquire(pack.path, io_err);
        if (!pin) {
            return io_err;
        }
    }
    const MappedFile* mf = pin.get();
    const uint64_t abs_off = pack.header.tile_data_offset + entry->offset;
    if (!check_slice(abs_off, entry->length, mf->size)) {
        return TV_WORLD_TILE_ERR_CORRUPT;
    }

    const auto len = static_cast<size_t>(entry->length);
    out_payload.bytes.resize(len);
    std::memcpy(out_payload.bytes.data(), mf->bytes() + abs_off, len);
    out_payload.is_gzipped = (pack.header.tile_compression == kPmTilesCompGzip);
    return TV_WORLD_TILE_OK;
}

tv_world_tile_status_t assign_result_from_vector(
    const std::vector<uint8_t>& bytes,
    uint64_t generation,
    bool is_gzipped,
    bool was_merged,
    uint16_t source_pack_count,
    tv_world_tile_result_t* out
) noexcept {
    *out = tv_world_tile_result_t{};
    if (!bytes.empty()) {
        auto* raw = static_cast<uint8_t*>(std::malloc(bytes.size()));
        if (raw == nullptr) {
            return TV_WORLD_TILE_ERR_OOM;
        }
        std::memcpy(raw, bytes.data(), bytes.size());
        out->data = raw;
        out->len = bytes.size();
    }
    out->generation = generation;
    out->is_gzipped = is_gzipped ? 1u : 0u;
    out->was_merged = was_merged ? 1u : 0u;
    out->source_pack_count = source_pack_count;
    return TV_WORLD_TILE_OK;
}

}  // namespace

}  // namespace traverse::world_tiles::detail

struct tv_world_tile_router_t {
    explicit tv_world_tile_router_t(uint32_t max_open_files)
        : fd_pool(max_open_files),
          snapshot(std::make_shared<traverse::world_tiles::detail::PackTableSnapshot>()) {}

    mutable std::shared_mutex table_mu;
    traverse::world_tiles::detail::BoundedFdPool fd_pool;
    traverse::world_tiles::detail::LeafDirCache leaf_cache;
    std::shared_ptr<const traverse::world_tiles::detail::PackTableSnapshot> snapshot;
    std::atomic<uint64_t> generation{0u};
    std::atomic<uint64_t> next_pack_uid{1u};
};

extern "C" {

TV_FOG_API uint32_t tv_world_tile_router_abi_version(void) {
    return TV_WORLD_TILE_ROUTER_ABI_VERSION;
}

TV_FOG_API tv_world_tile_router_t* tv_world_tile_router_create(uint32_t max_open_files) {
    const uint32_t effective_max =
        (max_open_files == 0u)
            ? TV_WORLD_TILE_ROUTER_DEFAULT_MAX_OPEN_FILES
            : std::clamp(
                  max_open_files,
                  TV_WORLD_TILE_ROUTER_MIN_OPEN_FILES,
                  TV_WORLD_TILE_ROUTER_MAX_OPEN_FILES
              );
    try {
        return new tv_world_tile_router_t(effective_max);
    } catch (...) {
        return nullptr;
    }
}

TV_FOG_API void tv_world_tile_router_destroy(tv_world_tile_router_t* router) {
    delete router;
}

TV_FOG_API tv_world_tile_status_t tv_world_tile_router_set_packs(
    tv_world_tile_router_t* router,
    const tv_world_pack_entry_t* entries,
    size_t count,
    uint64_t* out_generation
) {
    using namespace traverse::world_tiles::detail;

    if (router == nullptr) {
        return TV_WORLD_TILE_ERR_INVALID_ARG;
    }
    if (count > 0u && entries == nullptr) {
        return TV_WORLD_TILE_ERR_INVALID_ARG;
    }
    if (count > kMaxPackCount) {
        return TV_WORLD_TILE_ERR_INVALID_ARG;
    }

    try {
        // Validate every entry strictly before mutating router state (atomic swap invariant).
        std::unordered_set<std::string> seen_ids;
        seen_ids.reserve(count);

        auto next_snapshot = std::make_shared<PackTableSnapshot>();
        next_snapshot->regional_packs.reserve(count);

        for (size_t i = 0u; i < count; ++i) {
            const tv_world_pack_entry_t& e = entries[i];
            if (!is_valid_pack_id(e.pack_id) ||
                !is_safe_path(e.basemap_pmtiles_path) ||
                !is_valid_bbox(e.min_lon, e.min_lat, e.max_lon, e.max_lat)) {
                return TV_WORLD_TILE_ERR_INVALID_ARG;
            }
            std::string id_str(e.pack_id);
            if (!seen_ids.emplace(id_str).second) {
                return TV_WORLD_TILE_ERR_INVALID_ARG;
            }

            IndexedPack pack{};
            pack.uid = router->next_pack_uid.fetch_add(1u, std::memory_order_relaxed);
            pack.pack_id = std::move(id_str);
            pack.path = std::string(e.basemap_pmtiles_path);
            pack.min_lon = e.min_lon;
            pack.min_lat = e.min_lat;
            pack.max_lon = e.max_lon;
            pack.max_lat = e.max_lat;
            pack.bbox_area_deg2 = (e.max_lon - e.min_lon) * (e.max_lat - e.min_lat);
            pack.priority_rank = e.priority_rank;
            pack.is_clipped_poly = (e.is_clipped_poly != 0u);
            pack.is_world_base = (e.is_world_base != 0u);

            index_single_pack(pack);

            if (pack.is_world_base) {
                next_snapshot->world_base_packs.push_back(std::move(pack));
            } else {
                next_snapshot->regional_packs.push_back(std::move(pack));
            }
        }

        // Higher priority_rank first; on ties, smaller bbox area (higher specificity) first.
        auto pack_order = [](const IndexedPack& a, const IndexedPack& b) {
            if (a.priority_rank != b.priority_rank) {
                return a.priority_rank > b.priority_rank;
            }
            if (a.bbox_area_deg2 != b.bbox_area_deg2) {
                return a.bbox_area_deg2 < b.bbox_area_deg2;
            }
            return a.pack_id < b.pack_id;
        };
        std::sort(next_snapshot->regional_packs.begin(), next_snapshot->regional_packs.end(), pack_order);
        std::sort(next_snapshot->world_base_packs.begin(), next_snapshot->world_base_packs.end(), pack_order);

        uint64_t new_gen = 0u;
        {
            std::unique_lock<std::shared_mutex> lock(router->table_mu);
            new_gen = router->generation.fetch_add(1u, std::memory_order_acq_rel) + 1u;
            next_snapshot->generation = new_gen;
            router->snapshot = std::move(next_snapshot);
            router->leaf_cache.clear();
            router->fd_pool.clear();
        }
        if (out_generation != nullptr) {
            *out_generation = new_gen;
        }
        return TV_WORLD_TILE_OK;
    } catch (const std::bad_alloc&) {
        return TV_WORLD_TILE_ERR_OOM;
    } catch (...) {
        return TV_WORLD_TILE_ERR_CORRUPT;
    }
}

TV_FOG_API uint64_t tv_world_tile_router_generation(const tv_world_tile_router_t* router) {
    if (router == nullptr) {
        return 0u;
    }
    return router->generation.load(std::memory_order_acquire);
}

TV_FOG_API uint32_t tv_world_tile_router_open_fd_count(const tv_world_tile_router_t* router) {
    if (router == nullptr) {
        return 0u;
    }
    return router->fd_pool.open_fd_count();
}

TV_FOG_API uint32_t tv_world_tile_router_max_open_files(const tv_world_tile_router_t* router) {
    if (router == nullptr) {
        return 0u;
    }
    return router->fd_pool.max_open_files();
}

TV_FOG_API tv_world_tile_status_t tv_world_tile_router_get_tile(
    tv_world_tile_router_t* router,
    uint8_t z,
    uint32_t x,
    uint32_t y,
    tv_world_tile_result_t* out
) {
    using namespace traverse::world_tiles::detail;

    if (out != nullptr) {
        *out = tv_world_tile_result_t{};
    }
    if (router == nullptr || out == nullptr) {
        return TV_WORLD_TILE_ERR_INVALID_ARG;
    }

    uint64_t tile_id = 0u;
    if (!zxy_to_tile_id(z, x, y, tile_id)) {
        return TV_WORLD_TILE_ERR_INVALID_ARG;
    }

    try {
        std::shared_ptr<const PackTableSnapshot> snap;
        {
            std::shared_lock<std::shared_mutex> lock(router->table_mu);
            snap = router->snapshot;
        }
        if (!snap) {
            return TV_WORLD_TILE_NOT_FOUND;
        }

        const TileBBox tile_bbox = tile_zxy_to_bbox(z, x, y);

        std::vector<const IndexedPack*> hits;
        hits.reserve(4u);
        for (const IndexedPack& pack : snap->regional_packs) {
            if (pack.intersects(tile_bbox)) {
                hits.push_back(&pack);
            }
        }

        auto try_world_base = [&]() -> tv_world_tile_status_t {
            tv_world_tile_status_t last_err = TV_WORLD_TILE_NOT_FOUND;
            ReadTilePayload payload;
            for (const IndexedPack& base_pack : snap->world_base_packs) {
                if (!base_pack.intersects(tile_bbox)) {
                    continue;
                }
                const tv_world_tile_status_t st =
                    read_tile_from_pack(base_pack, z, tile_id, router->fd_pool, router->leaf_cache, payload);
                if (st == TV_WORLD_TILE_OK) {
                    return assign_result_from_vector(
                        payload.bytes,
                        snap->generation,
                        payload.is_gzipped,
                        false,
                        1u,
                        out
                    );
                }
                if (st != TV_WORLD_TILE_NOT_FOUND) {
                    last_err = st;
                }
            }
            return last_err;
        };

        // Case 0: 0 regional packs cover this tile -> fall back to world_base or NOT_FOUND (HTTP 204).
        if (hits.empty()) {
            return try_world_base();
        }

        // Case 1: Single regional pack -> zero-copy raw pass-through (< 0.05 ms).
        if (hits.size() == 1u) {
            ReadTilePayload payload;
            const tv_world_tile_status_t st =
                read_tile_from_pack(*hits[0], z, tile_id, router->fd_pool, router->leaf_cache, payload);
            if (st == TV_WORLD_TILE_OK) {
                return assign_result_from_vector(
                    payload.bytes,
                    snap->generation,
                    payload.is_gzipped,
                    false,
                    1u,
                    out
                );
            }
            if (st == TV_WORLD_TILE_NOT_FOUND) {
                return try_world_base();
            }
            return st;
        }

        // Case 2a: Highest-priority intersecting pack strictly covers the tile interior -> zero-copy pass-through.
        const IndexedPack* top = hits[0];
        if (top->strictly_covers(tile_bbox) && !top->is_clipped_poly) {
            ReadTilePayload payload;
            const tv_world_tile_status_t st =
                read_tile_from_pack(*top, z, tile_id, router->fd_pool, router->leaf_cache, payload);
            if (st == TV_WORLD_TILE_OK) {
                return assign_result_from_vector(
                    payload.bytes,
                    snap->generation,
                    payload.is_gzipped,
                    false,
                    1u,
                    out
                );
            }
        }

        // Case 2b: Border Merge Path — read all intersecting sibling packs and layer-merge MVT v2.
        std::vector<ReadTilePayload> raw_payloads;
        raw_payloads.reserve(hits.size());
        tv_world_tile_status_t last_err = TV_WORLD_TILE_NOT_FOUND;

        for (const IndexedPack* pack : hits) {
            ReadTilePayload payload;
            const tv_world_tile_status_t st =
                read_tile_from_pack(*pack, z, tile_id, router->fd_pool, router->leaf_cache, payload);
            if (st == TV_WORLD_TILE_OK && !payload.bytes.empty()) {
                raw_payloads.push_back(std::move(payload));
            } else if (st != TV_WORLD_TILE_NOT_FOUND) {
                last_err = st;
            }
        }

        if (raw_payloads.empty()) {
            if (last_err != TV_WORLD_TILE_NOT_FOUND) {
                return last_err;
            }
            return try_world_base();
        }

        // If only 1 intersecting pack actually had data at (z, x, y), avoid decompress/merge overhead.
        if (raw_payloads.size() == 1u) {
            return assign_result_from_vector(
                raw_payloads[0].bytes,
                snap->generation,
                raw_payloads[0].is_gzipped,
                false,
                1u,
                out
            );
        }

        // Decompress gzipped MVT payloads and invoke true layer-level MVT merger.
        std::vector<std::vector<uint8_t>> uncompressed_buffers;
        uncompressed_buffers.reserve(raw_payloads.size());
        std::vector<tv_world_mvt_slice_t> slices;
        slices.reserve(raw_payloads.size());

        for (const ReadTilePayload& p : raw_payloads) {
            if (p.is_gzipped) {
                std::vector<uint8_t> inflated;
                if (!decompress_gzip(p.bytes.data(), p.bytes.size(), kMaxTileDecompressedBytes, inflated)) {
                    last_err = TV_WORLD_TILE_ERR_CORRUPT;
                    continue;
                }
                if (!inflated.empty()) {
                    uncompressed_buffers.push_back(std::move(inflated));
                }
            } else {
                uncompressed_buffers.push_back(p.bytes);
            }
        }

        if (uncompressed_buffers.empty()) {
            return (last_err != TV_WORLD_TILE_NOT_FOUND) ? last_err : TV_WORLD_TILE_ERR_CORRUPT;
        }

        if (uncompressed_buffers.size() == 1u) {
            return assign_result_from_vector(
                uncompressed_buffers[0],
                snap->generation,
                false,
                false,
                1u,
                out
            );
        }

        for (const auto& buf : uncompressed_buffers) {
            slices.push_back(tv_world_mvt_slice_t{buf.data(), buf.size()});
        }

        std::vector<uint8_t> merged;
        const tv_world_tile_status_t merge_st =
            traverse::world_tiles::merge_mvt_tiles_to_vector(slices.data(), slices.size(), merged);
        if (merge_st != TV_WORLD_TILE_OK) {
            // Fail-safe fallback: validate each candidate tile (including feature/tag bounds) and keep healthy ones.
            std::vector<tv_world_mvt_slice_t> valid_slices;
            std::vector<uint8_t> last_valid_tile;
            std::vector<uint8_t> probe;
            for (const auto& s : slices) {
                if (s.len == 0u) {
                    continue;
                }
                if (traverse::world_tiles::merge_mvt_tiles_to_vector(&s, 1u, probe) == TV_WORLD_TILE_OK) {
                    valid_slices.push_back(s);
                    last_valid_tile = std::move(probe);
                }
            }
            if (valid_slices.empty()) {
                return TV_WORLD_TILE_ERR_CORRUPT;
            }
            if (valid_slices.size() == 1u) {
                return assign_result_from_vector(
                    last_valid_tile,
                    snap->generation,
                    false,
                    false,
                    1u,
                    out
                );
            }
            const tv_world_tile_status_t fallback_st =
                traverse::world_tiles::merge_mvt_tiles_to_vector(valid_slices.data(), valid_slices.size(), merged);
            if (fallback_st != TV_WORLD_TILE_OK) {
                return fallback_st;
            }
            return assign_result_from_vector(
                merged,
                snap->generation,
                false,
                true,
                static_cast<uint16_t>(valid_slices.size()),
                out
            );
        }

        return assign_result_from_vector(
            merged,
            snap->generation,
            false,
            true,
            static_cast<uint16_t>(slices.size()),
            out
        );
    } catch (const std::bad_alloc&) {
        return TV_WORLD_TILE_ERR_OOM;
    } catch (...) {
        return TV_WORLD_TILE_ERR_CORRUPT;
    }
}

TV_FOG_API void tv_world_tile_result_destroy(tv_world_tile_result_t* res) {
    if (res == nullptr) {
        return;
    }
    if (res->data != nullptr) {
        std::free(res->data);
    }
    *res = tv_world_tile_result_t{};
}

}  // extern "C"
