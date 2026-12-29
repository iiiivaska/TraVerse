#include "world_tile_internal.hpp"

#include <algorithm>
#include <array>
#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <new>
#include <string_view>
#include <unordered_map>
#include <unordered_set>
#include <utility>
#include <vector>

namespace traverse::world_tiles {

namespace {

constexpr size_t kMaxMergedLayers = 256u;
constexpr size_t kMaxKeysPerLayer = 65536u;
constexpr size_t kMaxValuesPerLayer = 262144u;
constexpr size_t kMaxFeaturesPerLayer = 262144u;
constexpr size_t kMaxTagsPerFeature = 4096u;
constexpr uint32_t kDefaultMvtExtent = 4096u;
constexpr uint32_t kDefaultMvtVersion = 2u;

// Canonical OpenMapTiles layer draw order; unknown layers preserve first-seen order after these.
constexpr std::array<std::string_view, 16> kCanonicalOmtLayers = {
    "water",
    "waterway",
    "landcover",
    "landuse",
    "park",
    "boundary",
    "aeroway",
    "transportation",
    "building",
    "water_name",
    "transportation_name",
    "place",
    "housenumber",
    "poi",
    "aerodrome_label",
    "mountain_peak",
};

size_t canonical_layer_rank(std::string_view name) noexcept {
    for (size_t i = 0u; i < kCanonicalOmtLayers.size(); ++i) {
        if (kCanonicalOmtLayers[i] == name) {
            return i;
        }
    }
    return kCanonicalOmtLayers.size();
}

struct PbCursor {
    const uint8_t* ptr = nullptr;
    size_t len = 0u;
    size_t pos = 0u;

    bool eof() const noexcept { return pos >= len; }

    bool read_varint(uint64_t& out) noexcept {
        uint64_t result = 0u;
        unsigned shift = 0u;
        while (pos < len) {
            const uint8_t b = ptr[pos++];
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

    bool read_bytes(std::string_view& out) noexcept {
        uint64_t byte_len = 0u;
        if (!read_varint(byte_len)) {
            return false;
        }
        if (byte_len > static_cast<uint64_t>(len - pos)) {
            return false;
        }
        out = std::string_view(reinterpret_cast<const char*>(ptr + pos), static_cast<size_t>(byte_len));
        pos += static_cast<size_t>(byte_len);
        return true;
    }

    bool skip_field(uint32_t wire_type) noexcept {
        uint64_t dummy = 0u;
        std::string_view bytes;
        switch (wire_type) {
            case 0u:
                return read_varint(dummy);
            case 1u:
                if (len - pos < 8u) return false;
                pos += 8u;
                return true;
            case 2u:
                return read_bytes(bytes);
            case 5u:
                if (len - pos < 4u) return false;
                pos += 4u;
                return true;
            default:
                return false;
        }
    }
};

void append_varint(std::vector<uint8_t>& dst, uint64_t value) {
    while (value >= 0x80u) {
        dst.push_back(static_cast<uint8_t>((value & 0x7fu) | 0x80u));
        value >>= 7u;
    }
    dst.push_back(static_cast<uint8_t>(value));
}

void append_tag(std::vector<uint8_t>& dst, uint32_t field_number, uint32_t wire_type) {
    append_varint(dst, (static_cast<uint64_t>(field_number) << 3u) | static_cast<uint64_t>(wire_type));
}

void append_bytes_field(std::vector<uint8_t>& dst, uint32_t field_number, std::string_view payload) {
    append_tag(dst, field_number, 2u);
    append_varint(dst, static_cast<uint64_t>(payload.size()));
    if (!payload.empty()) {
        const size_t old_size = dst.size();
        dst.resize(old_size + payload.size());
        std::memcpy(dst.data() + old_size, payload.data(), payload.size());
    }
}

uint64_t fnv1a_init() noexcept { return 14695981039346656037ull; }

void fnv1a_mix_bytes(uint64_t& h, const void* data, size_t len) noexcept {
    const auto* p = static_cast<const uint8_t*>(data);
    for (size_t i = 0u; i < len; ++i) {
        h ^= static_cast<uint64_t>(p[i]);
        h *= 1099511628211ull;
    }
}

void fnv1a_mix_u32(uint64_t& h, uint32_t v) noexcept {
    uint8_t b[4] = {
        static_cast<uint8_t>(v & 0xffu),
        static_cast<uint8_t>((v >> 8u) & 0xffu),
        static_cast<uint8_t>((v >> 16u) & 0xffu),
        static_cast<uint8_t>((v >> 24u) & 0xffu),
    };
    fnv1a_mix_bytes(h, b, sizeof(b));
}

struct ParsedLayer {
    std::string_view raw_layer_bytes;
    std::string_view name;
    uint32_t version = kDefaultMvtVersion;
    uint32_t extent = kDefaultMvtExtent;
    bool has_name = false;
    std::vector<std::string_view> keys;
    std::vector<std::string_view> values;
    std::vector<std::string_view> raw_features;
};

bool parse_layer(std::string_view layer_bytes, ParsedLayer& out) {
    out = ParsedLayer{};
    out.raw_layer_bytes = layer_bytes;
    PbCursor cur{
        reinterpret_cast<const uint8_t*>(layer_bytes.data()),
        layer_bytes.size(),
        0u,
    };

    while (!cur.eof()) {
        uint64_t tag = 0u;
        if (!cur.read_varint(tag) || tag == 0u) {
            return false;
        }
        const uint32_t field_num = static_cast<uint32_t>(tag >> 3u);
        const uint32_t wire_type = static_cast<uint32_t>(tag & 0x7u);

        switch (field_num) {
            case 1u: {
                if (wire_type != 2u || !cur.read_bytes(out.name)) return false;
                out.has_name = true;
                break;
            }
            case 2u: {
                std::string_view feat;
                if (wire_type != 2u || !cur.read_bytes(feat)) return false;
                if (out.raw_features.size() >= kMaxFeaturesPerLayer) return false;
                out.raw_features.push_back(feat);
                break;
            }
            case 3u: {
                std::string_view key;
                if (wire_type != 2u || !cur.read_bytes(key)) return false;
                if (out.keys.size() >= kMaxKeysPerLayer) return false;
                out.keys.push_back(key);
                break;
            }
            case 4u: {
                std::string_view val;
                if (wire_type != 2u || !cur.read_bytes(val)) return false;
                if (out.values.size() >= kMaxValuesPerLayer) return false;
                out.values.push_back(val);
                break;
            }
            case 5u: {
                uint64_t ext = 0u;
                if (wire_type != 0u || !cur.read_varint(ext) || ext == 0u || ext > 65536u) return false;
                out.extent = static_cast<uint32_t>(ext);
                break;
            }
            case 15u: {
                uint64_t ver = 0u;
                if (wire_type != 0u || !cur.read_varint(ver) || ver == 0u || ver > 15u) return false;
                out.version = static_cast<uint32_t>(ver);
                break;
            }
            default: {
                if (!cur.skip_field(wire_type)) return false;
                break;
            }
        }
    }
    return out.has_name && !out.name.empty();
}

struct ParsedFeature {
    uint64_t id = 0u;
    bool has_id = false;
    uint32_t geom_type = 0u;
    bool has_geom_type = false;
    std::string_view raw_geometry;
    std::vector<uint32_t> tags;
};

bool parse_feature(std::string_view feat_bytes, ParsedFeature& out) {
    out.id = 0u;
    out.has_id = false;
    out.geom_type = 0u;
    out.has_geom_type = false;
    out.raw_geometry = {};
    out.tags.clear();

    PbCursor cur{
        reinterpret_cast<const uint8_t*>(feat_bytes.data()),
        feat_bytes.size(),
        0u,
    };

    while (!cur.eof()) {
        uint64_t tag = 0u;
        if (!cur.read_varint(tag) || tag == 0u) {
            return false;
        }
        const uint32_t field_num = static_cast<uint32_t>(tag >> 3u);
        const uint32_t wire_type = static_cast<uint32_t>(tag & 0x7u);

        switch (field_num) {
            case 1u: {
                if (wire_type != 0u || !cur.read_varint(out.id)) return false;
                out.has_id = true;
                break;
            }
            case 2u: {
                if (wire_type == 2u) {
                    std::string_view packed;
                    if (!cur.read_bytes(packed)) return false;
                    PbCursor pcur{
                        reinterpret_cast<const uint8_t*>(packed.data()),
                        packed.size(),
                        0u,
                    };
                    while (!pcur.eof()) {
                        uint64_t idx = 0u;
                        if (!pcur.read_varint(idx) || idx > std::numeric_limits<uint32_t>::max()) {
                            return false;
                        }
                        if (out.tags.size() >= kMaxTagsPerFeature) return false;
                        out.tags.push_back(static_cast<uint32_t>(idx));
                    }
                } else if (wire_type == 0u) {
                    uint64_t idx = 0u;
                    if (!cur.read_varint(idx) || idx > std::numeric_limits<uint32_t>::max()) {
                        return false;
                    }
                    if (out.tags.size() >= kMaxTagsPerFeature) return false;
                    out.tags.push_back(static_cast<uint32_t>(idx));
                } else {
                    return false;
                }
                break;
            }
            case 3u: {
                uint64_t gt = 0u;
                if (wire_type != 0u || !cur.read_varint(gt) || gt > 3u) return false;
                out.geom_type = static_cast<uint32_t>(gt);
                out.has_geom_type = true;
                break;
            }
            case 4u: {
                if (wire_type != 2u || !cur.read_bytes(out.raw_geometry)) return false;
                break;
            }
            default: {
                if (!cur.skip_field(wire_type)) return false;
                break;
            }
        }
    }
    return true;
}

struct FeatureDedupKey {
    uint64_t id = 0u;
    bool has_id = false;
    uint32_t geom_type = 0u;
    std::string_view raw_geometry;
    std::vector<std::pair<uint32_t, uint32_t>> sorted_tags;
    bool operator==(const FeatureDedupKey&) const noexcept = default;
};

struct FeatureDedupKeyHash {
    size_t operator()(const FeatureDedupKey& k) const noexcept {
        uint64_t h = fnv1a_init();
        if (k.has_id) {
            fnv1a_mix_bytes(h, &k.id, sizeof(k.id));
        }
        fnv1a_mix_u32(h, k.has_id ? 1u : 0u);
        fnv1a_mix_u32(h, k.geom_type);
        fnv1a_mix_bytes(h, k.raw_geometry.data(), k.raw_geometry.size());
        for (const auto& [ki, vi] : k.sorted_tags) {
            fnv1a_mix_u32(h, ki);
            fnv1a_mix_u32(h, vi);
        }
        return static_cast<size_t>(h);
    }
};

struct LayerGroup {
    std::string_view name;
    size_t first_seen_index = 0u;
    std::vector<ParsedLayer> parts;
};

bool validate_parsed_layer_features(const ParsedLayer& part, ParsedFeature& scratch_feat) {
    for (const std::string_view raw_feat : part.raw_features) {
        if (!parse_feature(raw_feat, scratch_feat)) {
            return false;
        }
        if ((scratch_feat.tags.size() & 1u) != 0u) {
            return false;
        }
        for (size_t t = 0u; t < scratch_feat.tags.size(); t += 2u) {
            if (scratch_feat.tags[t] >= part.keys.size() ||
                scratch_feat.tags[t + 1u] >= part.values.size()) {
                return false;
            }
        }
    }
    return true;
}

bool serialize_merged_layer(
    const LayerGroup& group,
    std::vector<uint8_t>& layer_buf,
    std::vector<uint8_t>& feat_buf,
    std::vector<uint8_t>& tags_buf
) {
    layer_buf.clear();
    if (group.parts.empty()) {
        return true;
    }

    ParsedFeature feat;

    // Fast path: layer present in exactly one input tile — validate features/tags before raw copy.
    if (group.parts.size() == 1u) {
        if (!validate_parsed_layer_features(group.parts[0], feat)) {
            return false;
        }
        const std::string_view raw = group.parts[0].raw_layer_bytes;
        layer_buf.resize(raw.size());
        if (!raw.empty()) {
            std::memcpy(layer_buf.data(), raw.data(), raw.size());
        }
        return true;
    }

    const uint32_t target_extent = group.parts[0].extent;
    uint32_t target_version = group.parts[0].version;

    std::vector<std::string_view> merged_keys;
    std::unordered_map<std::string_view, uint32_t> key_index;
    std::vector<std::string_view> merged_values;
    std::unordered_map<std::string_view, uint32_t> val_index;

    std::unordered_set<FeatureDedupKey, FeatureDedupKeyHash> seen_features;
    std::vector<uint32_t> key_remap;
    std::vector<uint32_t> val_remap;
    std::vector<uint32_t> remapped_tags;

    std::vector<uint8_t> serialized_features;
    size_t emitted_features = 0u;

    for (const ParsedLayer& part : group.parts) {
        if (part.extent != target_extent) {
            continue;
        }
        if (part.version > target_version) {
            target_version = part.version;
        }

        key_remap.resize(part.keys.size());
        for (size_t i = 0u; i < part.keys.size(); ++i) {
            const auto [it, inserted] = key_index.emplace(part.keys[i], static_cast<uint32_t>(merged_keys.size()));
            if (inserted) {
                if (merged_keys.size() >= kMaxKeysPerLayer) {
                    return false;
                }
                merged_keys.push_back(part.keys[i]);
            }
            key_remap[i] = it->second;
        }

        val_remap.resize(part.values.size());
        for (size_t i = 0u; i < part.values.size(); ++i) {
            const auto [it, inserted] = val_index.emplace(part.values[i], static_cast<uint32_t>(merged_values.size()));
            if (inserted) {
                if (merged_values.size() >= kMaxValuesPerLayer) {
                    return false;
                }
                merged_values.push_back(part.values[i]);
            }
            val_remap[i] = it->second;
        }

        for (const std::string_view raw_feat : part.raw_features) {
            if (!parse_feature(raw_feat, feat)) {
                return false;
            }
            if ((feat.tags.size() & 1u) != 0u) {
                return false;
            }

            remapped_tags.clear();
            remapped_tags.reserve(feat.tags.size());
            for (size_t t = 0u; t < feat.tags.size(); t += 2u) {
                const uint32_t k_idx = feat.tags[t];
                const uint32_t v_idx = feat.tags[t + 1u];
                if (k_idx >= key_remap.size() || v_idx >= val_remap.size()) {
                    return false;
                }
                remapped_tags.push_back(key_remap[k_idx]);
                remapped_tags.push_back(val_remap[v_idx]);
            }

            // Deduplicate only truly identical features (id, geom_type, raw_geometry, normalized tags).
            // Distinct clipped geometries sharing an OSM feature id across adjacent .poly packs MUST both survive.
            FeatureDedupKey dedup_key{};
            dedup_key.id = (feat.has_id && feat.id != 0u) ? feat.id : 0u;
            dedup_key.has_id = (feat.has_id && feat.id != 0u);
            dedup_key.geom_type = feat.geom_type;
            dedup_key.raw_geometry = feat.raw_geometry;
            dedup_key.sorted_tags.reserve(remapped_tags.size() / 2u);
            for (size_t t = 0u; t < remapped_tags.size(); t += 2u) {
                dedup_key.sorted_tags.emplace_back(remapped_tags[t], remapped_tags[t + 1u]);
            }
            std::sort(dedup_key.sorted_tags.begin(), dedup_key.sorted_tags.end());
            if (!seen_features.emplace(std::move(dedup_key)).second) {
                continue;
            }

            if (emitted_features >= kMaxFeaturesPerLayer) {
                return false;
            }
            ++emitted_features;

            feat_buf.clear();
            if (feat.has_id) {
                append_tag(feat_buf, 1u, 0u);
                append_varint(feat_buf, feat.id);
            }
            if (!remapped_tags.empty()) {
                tags_buf.clear();
                for (const uint32_t tv : remapped_tags) {
                    append_varint(tags_buf, tv);
                }
                append_bytes_field(
                    feat_buf,
                    2u,
                    std::string_view(reinterpret_cast<const char*>(tags_buf.data()), tags_buf.size())
                );
            }
            if (feat.has_geom_type && feat.geom_type != 0u) {
                append_tag(feat_buf, 3u, 0u);
                append_varint(feat_buf, feat.geom_type);
            }
            if (!feat.raw_geometry.empty()) {
                // Zero-copy raw MVT geometry bytes (no coordinate decode/re-encode).
                append_bytes_field(feat_buf, 4u, feat.raw_geometry);
            }

            append_bytes_field(
                serialized_features,
                2u,
                std::string_view(reinterpret_cast<const char*>(feat_buf.data()), feat_buf.size())
            );
            if (serialized_features.size() > kMaxMvtMergedBytes) {
                return false;
            }
        }
    }

    append_tag(layer_buf, 15u, 0u);
    append_varint(layer_buf, target_version);

    append_bytes_field(layer_buf, 1u, group.name);

    if (!serialized_features.empty()) {
        const size_t old_sz = layer_buf.size();
        if (serialized_features.size() > kMaxMvtMergedBytes - old_sz) {
            return false;
        }
        layer_buf.resize(old_sz + serialized_features.size());
        std::memcpy(layer_buf.data() + old_sz, serialized_features.data(), serialized_features.size());
    }

    for (const std::string_view k : merged_keys) {
        append_bytes_field(layer_buf, 3u, k);
    }
    for (const std::string_view v : merged_values) {
        append_bytes_field(layer_buf, 4u, v);
    }

    append_tag(layer_buf, 5u, 0u);
    append_varint(layer_buf, target_extent);

    return layer_buf.size() <= kMaxMvtMergedBytes;
}

}  // namespace

tv_world_tile_status_t merge_mvt_tiles_to_vector(
    const tv_world_mvt_slice_t* tiles,
    size_t tile_count,
    std::vector<uint8_t>& out_bytes
) {
    out_bytes.clear();
    if (tiles == nullptr || tile_count == 0u) {
        return TV_WORLD_TILE_ERR_INVALID_ARG;
    }

    std::vector<LayerGroup> groups;
    std::unordered_map<std::string_view, size_t> group_by_name;
    size_t next_seen = 0u;

    for (size_t i = 0u; i < tile_count; ++i) {
        const tv_world_mvt_slice_t& slice = tiles[i];
        if (slice.len == 0u) {
            continue;
        }
        if (slice.data == nullptr || slice.len > kMaxMvtMergedBytes) {
            return TV_WORLD_TILE_ERR_INVALID_ARG;
        }

        PbCursor tile_cur{slice.data, slice.len, 0u};
        while (!tile_cur.eof()) {
            uint64_t tag = 0u;
            if (!tile_cur.read_varint(tag) || tag == 0u) {
                return TV_WORLD_TILE_ERR_CORRUPT;
            }
            const uint32_t field_num = static_cast<uint32_t>(tag >> 3u);
            const uint32_t wire_type = static_cast<uint32_t>(tag & 0x7u);

            if (field_num == 3u) {
                std::string_view layer_bytes;
                if (wire_type != 2u || !tile_cur.read_bytes(layer_bytes)) {
                    return TV_WORLD_TILE_ERR_CORRUPT;
                }
                ParsedLayer parsed;
                if (!parse_layer(layer_bytes, parsed)) {
                    return TV_WORLD_TILE_ERR_CORRUPT;
                }
                auto [it, inserted] = group_by_name.emplace(parsed.name, groups.size());
                if (inserted) {
                    if (groups.size() >= kMaxMergedLayers) {
                        return TV_WORLD_TILE_ERR_CORRUPT;
                    }
                    LayerGroup g{};
                    g.name = parsed.name;
                    g.first_seen_index = next_seen++;
                    g.parts.push_back(std::move(parsed));
                    groups.push_back(std::move(g));
                } else {
                    groups[it->second].parts.push_back(std::move(parsed));
                }
            } else {
                if (!tile_cur.skip_field(wire_type)) {
                    return TV_WORLD_TILE_ERR_CORRUPT;
                }
            }
        }
    }

    std::vector<size_t> order(groups.size());
    for (size_t i = 0u; i < groups.size(); ++i) {
        order[i] = i;
    }
    std::stable_sort(order.begin(), order.end(), [&](size_t a, size_t b) {
        const size_t ra = canonical_layer_rank(groups[a].name);
        const size_t rb = canonical_layer_rank(groups[b].name);
        if (ra != rb) {
            return ra < rb;
        }
        return groups[a].first_seen_index < groups[b].first_seen_index;
    });

    std::vector<uint8_t> layer_buf;
    std::vector<uint8_t> feat_buf;
    std::vector<uint8_t> tags_buf;

    for (const size_t idx : order) {
        if (!serialize_merged_layer(groups[idx], layer_buf, feat_buf, tags_buf)) {
            return TV_WORLD_TILE_ERR_CORRUPT;
        }
        if (layer_buf.size() > kMaxMvtMergedBytes || out_bytes.size() > kMaxMvtMergedBytes - layer_buf.size()) {
            return TV_WORLD_TILE_ERR_CORRUPT;
        }
        append_bytes_field(
            out_bytes,
            3u,
            std::string_view(reinterpret_cast<const char*>(layer_buf.data()), layer_buf.size())
        );
    }

    return TV_WORLD_TILE_OK;
}

}  // namespace traverse::world_tiles

extern "C" {

TV_FOG_API tv_world_tile_status_t tv_world_mvt_merge_tiles(
    const tv_world_mvt_slice_t* tiles,
    size_t tile_count,
    tv_world_tile_result_t* out
) {
    if (out == nullptr) {
        return TV_WORLD_TILE_ERR_INVALID_ARG;
    }
    *out = tv_world_tile_result_t{};
    if (tiles == nullptr || tile_count == 0u) {
        return TV_WORLD_TILE_ERR_INVALID_ARG;
    }

    try {
        std::vector<uint8_t> merged;
        const tv_world_tile_status_t st = traverse::world_tiles::merge_mvt_tiles_to_vector(tiles, tile_count, merged);
        if (st != TV_WORLD_TILE_OK) {
            return st;
        }
        if (!merged.empty()) {
            auto* raw = static_cast<uint8_t*>(std::malloc(merged.size()));
            if (raw == nullptr) {
                return TV_WORLD_TILE_ERR_OOM;
            }
            std::memcpy(raw, merged.data(), merged.size());
            out->data = raw;
            out->len = merged.size();
        }
        out->is_gzipped = 0u;
        out->was_merged = (tile_count > 1u) ? 1u : 0u;
        out->source_pack_count = static_cast<uint16_t>(
            std::min<size_t>(tile_count, static_cast<size_t>(std::numeric_limits<uint16_t>::max()))
        );
        return TV_WORLD_TILE_OK;
    } catch (const std::bad_alloc&) {
        return TV_WORLD_TILE_ERR_OOM;
    } catch (...) {
        return TV_WORLD_TILE_ERR_CORRUPT;
    }
}

}  // extern "C"
