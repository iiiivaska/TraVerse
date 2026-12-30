#include "tv_fog_core.h"
#include "fog_volumetric_internal.hpp"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <limits>
#include <new>
#include <string>
#include <type_traits>
#include <vector>

namespace {

struct PackedLatLon {
    double lat;
    double lon;
};

static_assert(sizeof(PackedLatLon) == 16u,
              "Packed [lat, lon] pair must match 16-byte CLLocationCoordinate2D layout");
static_assert(alignof(PackedLatLon) == alignof(double),
              "Packed [lat, lon] alignment must match double");
static_assert(offsetof(PackedLatLon, lat) == 0u && offsetof(PackedLatLon, lon) == 8u,
              "Packed [lat, lon] field offsets must match CLLocationCoordinate2D");
static_assert(std::is_standard_layout_v<tv_fog_union_cell_t>,
              "tv_fog_union_cell_t must remain C11 standard-layout POD");
static_assert(std::is_trivially_copyable_v<tv_fog_union_cell_t>,
              "tv_fog_union_cell_t must remain trivially copyable");
static_assert(std::is_standard_layout_v<tv_fog_union_query_t>,
              "tv_fog_union_query_t must remain C11 standard-layout POD");
static_assert(std::is_standard_layout_v<tv_fog_union_view_t>,
              "tv_fog_union_view_t must remain C11 standard-layout POD");
static_assert(std::is_standard_layout_v<tv_fog_amphitheater_query_t>,
              "tv_fog_amphitheater_query_t must remain C11 standard-layout POD");
static_assert(std::is_standard_layout_v<tv_fog_ring_layer_view_t>,
              "tv_fog_ring_layer_view_t must remain C11 standard-layout POD");
static_assert(std::is_standard_layout_v<tv_fog_amphitheater_view_t>,
              "tv_fog_amphitheater_view_t must remain C11 standard-layout POD");
static_assert(sizeof(tv_fog_amphitheater_query_t) == 64u,
              "tv_fog_amphitheater_query_t ABI layout must stay 64 bytes");
#if INTPTR_MAX == INT64_MAX
static_assert(sizeof(tv_fog_ring_layer_view_t) == 40u,
              "tv_fog_ring_layer_view_t LP64 ABI layout must stay 40 bytes");
static_assert(sizeof(tv_fog_amphitheater_view_t) == 256u,
              "tv_fog_amphitheater_view_t LP64 ABI layout must stay 256 bytes");
#endif

constexpr double kPi = 3.14159265358979323846;
constexpr double kDegToRad = kPi / 180.0;
constexpr double kRadToDeg = 180.0 / kPi;
constexpr double kMetersPerDegLat = 111320.0;
constexpr double kEarthRadiusMercMeters = 6378137.0;
constexpr double kEarthCircumferenceMercMeters = 2.0 * kPi * kEarthRadiusMercMeters;
constexpr double kMaxMercatorLat = 85.05112878;
constexpr double kBucketDegLat = 0.08;
constexpr double kBucketDegLon = 0.12;
constexpr double kGuardBandMeters = 450.0;
constexpr double kStraightCosThreshold = 0.90;
constexpr double kSqrt3 = 1.73205080756887729352;
constexpr uint32_t kDefaultMaxFacets = 4096u;

// CCW neighbor offsets across edges v0->v1..v5->v0 of pointy-top axial hex (q, r).
constexpr int32_t kHexNbDq[6] = { 0, -1, -1,  0,  1, 1};
constexpr int32_t kHexNbDr[6] = { 1,  1,  0, -1, -1, 0};
// Exact integer vertex offsets relative to hex center (2q + r, 3r) in units of (R*sqrt(3)/2, R/2).
constexpr int32_t kHexVertDx[6] = { 1,  0, -1, -1,  0,  1};
constexpr int32_t kHexVertDy[6] = { 1,  2,  1, -1, -2, -1};

// Exact even integer hex columns around Earth's 360-deg Web-Mercator circumference:
// guarantees 0.0 m seam across +/-180 deg and 0.0 m cluster/viewport phase drift globally.
// Base grid cell matches equatorial H3 scale (~76 m for Res 10), while disk-stamping scales
// r_merc = r_ground / cos(clamp(lat, -82, +82)) to preserve full H3 connectivity up to 80+ deg N.
constexpr int32_t sharp_hex_world_cols_for_lod(uint32_t lod) noexcept {
    switch (lod) {
        case TV_FOG_UNION_LOD_RES7:
            return 16520;  // R_grid_merc ~= 1400.6 m
        case TV_FOG_UNION_LOD_RES8:
            return 43600;  // R_grid_merc ~= 530.7 m
        case TV_FOG_UNION_LOD_RES10:
        default:
            return 304440; // R_grid_merc ~= 76.00 m (dx_col ~= 131.64 m)
    }
}

constexpr double sharp_hex_ground_radius_for_lod(uint32_t lod) noexcept {
    switch (lod) {
        case TV_FOG_UNION_LOD_RES7:
            return 1450.0;
        case TV_FOG_UNION_LOD_RES8:
            return 540.0;
        case TV_FOG_UNION_LOD_RES10:
        default:
            return 92.0;
    }
}

struct SharpCellStamp {
    double px;
    double py;
    double r_merc_sq;
    int32_t q0;
    int32_t r0;
    int32_t k_hex;
};

inline double lon_to_merc_m(double lon_deg) noexcept {
    return (lon_deg / 360.0) * kEarthCircumferenceMercMeters;
}

inline double merc_m_to_lon(double mx) noexcept {
    return (mx / kEarthCircumferenceMercMeters) * 360.0;
}

inline double lat_to_merc_m(double lat_deg) noexcept {
    const double clamped = std::clamp(lat_deg, -kMaxMercatorLat, kMaxMercatorLat);
    const double rad = clamped * kDegToRad;
    return kEarthRadiusMercMeters * std::log(std::tan(0.25 * kPi + 0.5 * rad));
}

inline double merc_m_to_lat(double my) noexcept {
    const double lat = (2.0 * std::atan(std::exp(my / kEarthRadiusMercMeters)) - 0.5 * kPi) * kRadToDeg;
    return std::clamp(lat, -kMaxMercatorLat, kMaxMercatorLat);
}

inline void pixel_to_axial_hex(double x, double y, double hex_radius, int32_t& out_q, int32_t& out_r) noexcept {
    const double qf = ((kSqrt3 / 3.0) * x - (1.0 / 3.0) * y) / hex_radius;
    const double rf = ((2.0 / 3.0) * y) / hex_radius;
    const double sf = -qf - rf;

    double rq = std::round(qf);
    double rr = std::round(rf);
    const double rs = std::round(sf);

    const double q_diff = std::abs(rq - qf);
    const double r_diff = std::abs(rr - rf);
    const double s_diff = std::abs(rs - sf);

    if (q_diff > r_diff && q_diff > s_diff) {
        rq = -rr - rs;
    } else if (r_diff > s_diff) {
        rr = -rq - rs;
    }
    out_q = static_cast<int32_t>(rq);
    out_r = static_cast<int32_t>(rr);
}

struct ViewportCullBounds {
    double min_lat;
    double max_lat;
    double min_lon;
    double max_lon;
    bool wraps_lon;

    bool contains_point(double lat, double lon) const noexcept {
        if (lat < min_lat || lat > max_lat) {
            return false;
        }
        if (wraps_lon) {
            return lon >= min_lon || lon <= max_lon;
        }
        return lon >= min_lon && lon <= max_lon;
    }
};

constexpr int64_t kCoordBias = INT64_C(1) << 29;
constexpr uint64_t kCoordMask = (UINT64_C(1) << 30) - UINT64_C(1);

constexpr double kLodRes7Enter = 8.35;
constexpr double kLodRes7InitialMax = 8.5;
constexpr double kLodRes7Exit = 8.65;
constexpr double kLodRes10Exit = 10.85;
constexpr double kLodRes10InitialMin = 11.0;
constexpr double kLodRes10Enter = 11.15;

struct LodParams {
    double radius_m;
    double step_m;
    double dp_tol_m;
    double min_area_sq_m;
    double cluster_bucket_lat;
    double cluster_bucket_lon;
};

constexpr LodParams lod_params_for(uint32_t lod) noexcept {
    switch (lod) {
        case TV_FOG_UNION_LOD_RES7:
            return LodParams{1450.0, 620.0, 40.0, 10000.0, 0.04, 0.08};
        case TV_FOG_UNION_LOD_RES8:
            return LodParams{540.0, 240.0, 14.0, 4000.0, 0.016, 0.032};
        case TV_FOG_UNION_LOD_RES10:
        default:
            return LodParams{92.0, 42.0, 2.5, 400.0, 0.004, 0.008};
    }
}

inline double clamp_lat(double lat) noexcept {
    return std::clamp(lat, -kMaxMercatorLat, kMaxMercatorLat);
}

inline double normalize_lon(double lon) noexcept {
    if (lon >= -180.0 && lon <= 180.0) {
        return lon;
    }
    double x = std::fmod(lon + 180.0, 360.0);
    if (x < 0.0) {
        x += 360.0;
    }
    return x - 180.0;
}

inline double wrap_lon_delta(double dlon) noexcept {
    if (dlon > 180.0) {
        return dlon - 360.0;
    }
    if (dlon < -180.0) {
        return dlon + 360.0;
    }
    return dlon;
}

inline uint64_t mix_u64(uint64_t x) noexcept {
    x ^= x >> 30u;
    x *= UINT64_C(0xbf58476d1ce4e5b9);
    x ^= x >> 27u;
    x *= UINT64_C(0x94d049bb133111eb);
    x ^= x >> 31u;
    return x;
}

inline uint32_t next_pow2_u32(size_t n) noexcept {
    size_t v = n < 64u ? 64u : n;
    --v;
    v |= v >> 1u;
    v |= v >> 2u;
    v |= v >> 4u;
    v |= v >> 8u;
    v |= v >> 16u;
    ++v;
    constexpr size_t kMaxCap = static_cast<size_t>(1u) << 25u;
    return static_cast<uint32_t>(v > kMaxCap ? kMaxCap : v);
}

inline int64_t pack_grid_key(int32_t ix, int32_t iy) noexcept {
    const uint64_t bx = static_cast<uint64_t>(static_cast<int64_t>(ix) + kCoordBias) & kCoordMask;
    const uint64_t by = static_cast<uint64_t>(static_cast<int64_t>(iy) + kCoordBias) & kCoordMask;
    return static_cast<int64_t>((bx << 30u) | by);
}

inline void unpack_grid_key(int64_t key, int32_t& ix, int32_t& iy) noexcept {
    const auto u = static_cast<uint64_t>(key);
    ix = static_cast<int32_t>(static_cast<int64_t>((u >> 30u) & kCoordMask) - kCoordBias);
    iy = static_cast<int32_t>(static_cast<int64_t>(u & kCoordMask) - kCoordBias);
}

inline int64_t pack_edge_key(int32_t ix, int32_t iy, bool vertical) noexcept {
    const auto base = static_cast<uint64_t>(pack_grid_key(ix, iy));
    return static_cast<int64_t>((base << 1u) | (vertical ? UINT64_C(1) : UINT64_C(0)));
}

inline int64_t pack_bucket_key(int32_t bx, int32_t by) noexcept {
    return pack_grid_key(bx, by);
}

inline int64_t pack_exact_vertex_key(double lat_deg, double lon_deg) noexcept {
    const double lat = clamp_lat(lat_deg);
    const double lon = normalize_lon(lon_deg);
    auto q_lat = static_cast<int32_t>(std::llround(lat * 1000000.0));
    auto q_lon = static_cast<int32_t>(std::llround(lon * 1000000.0));
    if (q_lon >= 180000000) {
        q_lon -= 360000000;
    } else if (q_lon < -180000000) {
        q_lon += 360000000;
    }
    return pack_grid_key(q_lon, q_lat);
}

inline uint64_t hash_edge_pair(int64_t u, int64_t v) noexcept {
    return mix_u64(static_cast<uint64_t>(u) * UINT64_C(0x9e3779b97f4a7c15) ^
                   mix_u64(static_cast<uint64_t>(v)));
}

struct ExactEdgeEntry {
    int64_t u_key;
    int64_t v_key;
    double lat_a;
    double lon_a;
    double lat_b;
    double lon_b;
    uint32_t stamp;
    uint8_t state; // 0 = empty, 1 = active boundary edge, 2 = cancelled shared edge
};

// Reusable open-addressing opposite-edge cancellation table for tv_fog_union_build_exact_polygons.
// Tracks cancelled edges explicitly (state == 2) so duplicate input cells in any order are idempotent.
struct ExactEdgeCancelTable {
    std::vector<ExactEdgeEntry> slots;
    std::vector<uint32_t> touched_slots;
    uint32_t capacity{0u};
    uint32_t mask{0u};
    uint32_t current_stamp{1u};
    uint32_t used_slots{0u};

    void reset(size_t expected_edges) {
        const uint32_t req = next_pow2_u32(expected_edges * 2u + 64u);
        touched_slots.clear();
        used_slots = 0u;
        if (capacity < req) {
            slots.assign(req, ExactEdgeEntry{0, 0, 0.0, 0.0, 0.0, 0.0, 0u, 0u});
            capacity = req;
            mask = req - 1u;
            current_stamp = 1u;
            return;
        }
        ++current_stamp;
        if (current_stamp == 0u) {
            for (auto& s : slots) {
                s.stamp = 0u;
                s.state = 0u;
            }
            current_stamp = 1u;
        }
    }

    void rehash(uint32_t new_cap) {
        std::vector<ExactEdgeEntry> next_slots(new_cap, ExactEdgeEntry{0, 0, 0.0, 0.0, 0.0, 0.0, 0u, 0u});
        std::vector<uint32_t> next_touched;
        next_touched.reserve(touched_slots.size());
        const uint32_t next_mask = new_cap - 1u;
        uint32_t next_used = 0u;

        for (uint32_t old_idx : touched_slots) {
            const auto& e = slots[old_idx];
            if (e.stamp != current_stamp || e.state == 0u) {
                continue;
            }
            uint32_t idx = static_cast<uint32_t>(hash_edge_pair(e.u_key, e.v_key)) & next_mask;
            while (next_slots[idx].stamp == 1u) {
                idx = (idx + 1u) & next_mask;
            }
            next_slots[idx] = e;
            next_slots[idx].stamp = 1u;
            next_touched.push_back(idx);
            ++next_used;
        }

        slots.swap(next_slots);
        touched_slots.swap(next_touched);
        capacity = new_cap;
        mask = next_mask;
        current_stamp = 1u;
        used_slots = next_used;
    }

    void insert_slot(
        int64_t u,
        int64_t v,
        double lat_a,
        double lon_a,
        double lat_b,
        double lon_b,
        uint8_t state
    ) {
        if (static_cast<size_t>(used_slots) * 2u + 2u >= static_cast<size_t>(capacity)) {
            rehash(capacity == 0u ? 1024u : capacity * 2u);
        }
        uint32_t idx = static_cast<uint32_t>(hash_edge_pair(u, v)) & mask;
        while (slots[idx].stamp == current_stamp) {
            if (slots[idx].u_key == u && slots[idx].v_key == v) {
                slots[idx].state = state;
                return;
            }
            idx = (idx + 1u) & mask;
        }
        slots[idx] = ExactEdgeEntry{u, v, lat_a, lon_a, lat_b, lon_b, current_stamp, state};
        touched_slots.push_back(idx);
        ++used_slots;
    }

    // Returns true if reverse edge (v->u) was active and just cancelled (shared interior facet).
    bool cancel_or_insert(
        int64_t u,
        int64_t v,
        double lat_a,
        double lon_a,
        double lat_b,
        double lon_b
    ) {
        // 1. If (u->v) was already inserted (active or cancelled), this is a duplicate cell edge -> no-op.
        if (capacity > 0u) {
            uint32_t fidx = static_cast<uint32_t>(hash_edge_pair(u, v)) & mask;
            while (slots[fidx].stamp == current_stamp) {
                if (slots[fidx].u_key == u && slots[fidx].v_key == v && slots[fidx].state != 0u) {
                    return false;
                }
                fidx = (fidx + 1u) & mask;
            }

            // 2. If opposite edge (v->u) is active, mark both directions cancelled so future duplicates stay idempotent.
            uint32_t ridx = static_cast<uint32_t>(hash_edge_pair(v, u)) & mask;
            while (slots[ridx].stamp == current_stamp) {
                if (slots[ridx].u_key == v && slots[ridx].v_key == u && slots[ridx].state == 1u) {
                    slots[ridx].state = 2u;
                    insert_slot(u, v, lat_a, lon_a, lat_b, lon_b, 2u);
                    return true;
                }
                ridx = (ridx + 1u) & mask;
            }
        }

        insert_slot(u, v, lat_a, lon_a, lat_b, lon_b, 1u);
        return false;
    }
};

struct Vec2 {
    double x;
    double y;
};

struct GeoPt {
    double lat;
    double lon;
};

struct RingLayerArena {
    std::vector<double> coords_lat_lon;
    std::vector<uint32_t> ring_starts;
    std::vector<uint32_t> ring_counts;
    std::vector<uint8_t> ring_kinds;

    void clear() noexcept {
        coords_lat_lon.clear();
        ring_starts.clear();
        ring_counts.clear();
        ring_kinds.clear();
    }

    tv_fog_ring_layer_view_t as_view() const noexcept {
        tv_fog_ring_layer_view_t v{};
        v.coords_lat_lon = coords_lat_lon.empty() ? nullptr : coords_lat_lon.data();
        v.total_coord_pairs = static_cast<uint32_t>(coords_lat_lon.size() / 2u);
        v.ring_count = static_cast<uint32_t>(ring_starts.size());
        v.ring_start_indices = ring_starts.empty() ? nullptr : ring_starts.data();
        v.ring_point_counts = ring_counts.empty() ? nullptr : ring_counts.data();
        v.ring_kinds = ring_kinds.empty() ? nullptr : ring_kinds.data();
        return v;
    }
};

struct IndexedCell {
    int64_t bucket_key;
    uint64_t res7_parent;
    uint64_t res8_parent;
    double lat_deg;
    double lon_deg;
};

struct SpatialBucket {
    int64_t bucket_key;
    uint32_t offset;
    uint32_t count;
};

struct ExactCellIndex {
    int64_t key;
    uint32_t index;
    double lat, lon;
};

struct PrivacyCircle {
    double lat_deg;
    double lon_deg;
    double cos_lat;
    double radius_sq_m;
    double merc_y;
    double merc_radius_sq;
};

// Flat open-addressing SDF arena with power-of-two capacity and O(1) stamp reset.
struct FogSdfHashGrid {
    std::vector<int64_t> keys;
    std::vector<float> min_dist_sq;
    std::vector<uint32_t> stamps;
    std::vector<uint32_t> touched_slots;
    uint32_t capacity{0u};
    uint32_t mask{0u};
    uint32_t current_stamp{1u};
    uint32_t count{0u};

    void ensure_capacity(uint32_t req_cap) {
        if (capacity >= req_cap) {
            return;
        }
        keys.assign(req_cap, 0);
        min_dist_sq.assign(req_cap, 0.0f);
        stamps.assign(req_cap, 0u);
        capacity = req_cap;
        mask = req_cap - 1u;
        current_stamp = 1u;
        count = 0u;
    }

    void reset(size_t expected_entries) {
        const uint32_t req = next_pow2_u32(expected_entries * 2u + 64u);
        touched_slots.clear();
        if (capacity < req) {
            ensure_capacity(req);
            return;
        }
        ++current_stamp;
        if (current_stamp == 0u) {
            std::fill(stamps.begin(), stamps.end(), 0u);
            current_stamp = 1u;
        }
        count = 0u;
    }

    void rehash(uint32_t new_cap) {
        std::vector<int64_t> new_keys(new_cap, 0);
        std::vector<float> new_vals(new_cap, 0.0f);
        std::vector<uint32_t> new_stamps(new_cap, 0u);
        const uint32_t new_mask = new_cap - 1u;
        std::vector<uint32_t> new_touched;
        new_touched.reserve(touched_slots.size());

        for (uint32_t old_slot : touched_slots) {
            const int64_t k = keys[old_slot];
            const float v = min_dist_sq[old_slot];
            uint32_t slot = static_cast<uint32_t>(mix_u64(static_cast<uint64_t>(k))) & new_mask;
            while (new_stamps[slot] == 1u) {
                slot = (slot + 1u) & new_mask;
            }
            new_keys[slot] = k;
            new_vals[slot] = v;
            new_stamps[slot] = 1u;
            new_touched.push_back(slot);
        }

        keys.swap(new_keys);
        min_dist_sq.swap(new_vals);
        stamps.swap(new_stamps);
        touched_slots.swap(new_touched);
        capacity = new_cap;
        mask = new_mask;
        current_stamp = 1u;
    }

    void update_min(int64_t key, float d2) {
        if ((count + 1u) * 2u >= capacity) {
            rehash(capacity == 0u ? 1024u : capacity * 2u);
        }
        uint32_t slot = static_cast<uint32_t>(mix_u64(static_cast<uint64_t>(key))) & mask;
        while (stamps[slot] == current_stamp) {
            if (keys[slot] == key) {
                if (d2 < min_dist_sq[slot]) {
                    min_dist_sq[slot] = d2;
                }
                return;
            }
            slot = (slot + 1u) & mask;
        }
        keys[slot] = key;
        min_dist_sq[slot] = d2;
        stamps[slot] = current_stamp;
        touched_slots.push_back(slot);
        ++count;
    }

    bool find(int64_t key, float& out_d2) const noexcept {
        if (capacity == 0u) {
            return false;
        }
        uint32_t slot = static_cast<uint32_t>(mix_u64(static_cast<uint64_t>(key))) & mask;
        while (stamps[slot] == current_stamp) {
            if (keys[slot] == key) {
                out_d2 = min_dist_sq[slot];
                return true;
            }
            slot = (slot + 1u) & mask;
        }
        return false;
    }
};

// Reusable open-addressing int64 set with O(1) stamp reset.
struct FlatKeySet {
    std::vector<int64_t> keys;
    std::vector<uint32_t> stamps;
    std::vector<int64_t> items;
    uint32_t capacity{0u};
    uint32_t mask{0u};
    uint32_t current_stamp{1u};

    void reset(size_t expected) {
        const uint32_t req = next_pow2_u32(expected * 2u + 64u);
        items.clear();
        if (capacity < req) {
            keys.assign(req, 0);
            stamps.assign(req, 0u);
            capacity = req;
            mask = req - 1u;
            current_stamp = 1u;
            return;
        }
        ++current_stamp;
        if (current_stamp == 0u) {
            std::fill(stamps.begin(), stamps.end(), 0u);
            current_stamp = 1u;
        }
    }

    void rehash(uint32_t new_cap) {
        std::vector<int64_t> new_keys(new_cap, 0);
        std::vector<uint32_t> new_stamps(new_cap, 0u);
        const uint32_t new_mask = new_cap - 1u;
        for (int64_t k : items) {
            uint32_t slot = static_cast<uint32_t>(mix_u64(static_cast<uint64_t>(k))) & new_mask;
            while (new_stamps[slot] == 1u) {
                slot = (slot + 1u) & new_mask;
            }
            new_keys[slot] = k;
            new_stamps[slot] = 1u;
        }
        keys.swap(new_keys);
        stamps.swap(new_stamps);
        capacity = new_cap;
        mask = new_mask;
        current_stamp = 1u;
    }

    void insert(int64_t key) {
        if ((items.size() + 1u) * 2u >= capacity) {
            rehash(capacity == 0u ? 1024u : capacity * 2u);
        }
        uint32_t slot = static_cast<uint32_t>(mix_u64(static_cast<uint64_t>(key))) & mask;
        while (stamps[slot] == current_stamp) {
            if (keys[slot] == key) {
                return;
            }
            slot = (slot + 1u) & mask;
        }
        keys[slot] = key;
        stamps[slot] = current_stamp;
        items.push_back(key);
    }

    bool contains(int64_t key) const noexcept {
        if (capacity == 0u) {
            return false;
        }
        uint32_t slot = static_cast<uint32_t>(mix_u64(static_cast<uint64_t>(key))) & mask;
        while (stamps[slot] == current_stamp) {
            if (keys[slot] == key) {
                return true;
            }
            slot = (slot + 1u) & mask;
        }
        return false;
    }
};

struct DirectedEdge {
    int64_t start_key;
    int64_t end_key;
    Vec2 start_pt;
    Vec2 end_pt;
    int32_t next_in_bucket;
    uint8_t used;
};

// Flat open-addressing adjacency table mapping start_edge_key -> linked list of DirectedEdge indices.
struct DirectedEdgeTable {
    std::vector<int64_t> keys;
    std::vector<int32_t> heads;
    std::vector<uint32_t> stamps;
    std::vector<DirectedEdge> edges;
    uint32_t capacity{0u};
    uint32_t mask{0u};
    uint32_t current_stamp{1u};
    uint32_t key_count{0u};

    void reset(size_t expected_keys) {
        const uint32_t req = next_pow2_u32(expected_keys * 2u + 64u);
        edges.clear();
        key_count = 0u;
        if (capacity < req) {
            keys.assign(req, 0);
            heads.assign(req, -1);
            stamps.assign(req, 0u);
            capacity = req;
            mask = req - 1u;
            current_stamp = 1u;
            return;
        }
        ++current_stamp;
        if (current_stamp == 0u) {
            std::fill(stamps.begin(), stamps.end(), 0u);
            current_stamp = 1u;
        }
    }

    void rehash(uint32_t new_cap) {
        std::vector<int64_t> new_keys(new_cap, 0);
        std::vector<int32_t> new_heads(new_cap, -1);
        std::vector<uint32_t> new_stamps(new_cap, 0u);
        const uint32_t new_mask = new_cap - 1u;
        for (size_t i = 0u; i < edges.size(); ++i) {
            const int64_t k = edges[i].start_key;
            uint32_t slot = static_cast<uint32_t>(mix_u64(static_cast<uint64_t>(k))) & new_mask;
            while (new_stamps[slot] == 1u && new_keys[slot] != k) {
                slot = (slot + 1u) & new_mask;
            }
            if (new_stamps[slot] != 1u) {
                new_keys[slot] = k;
                new_heads[slot] = -1;
                new_stamps[slot] = 1u;
            }
            edges[i].next_in_bucket = new_heads[slot];
            new_heads[slot] = static_cast<int32_t>(i);
        }
        keys.swap(new_keys);
        heads.swap(new_heads);
        stamps.swap(new_stamps);
        capacity = new_cap;
        mask = new_mask;
        current_stamp = 1u;
    }

    void add_edge(int64_t sk, int64_t ek, Vec2 sp, Vec2 ep) {
        if ((key_count + 1u) * 2u >= capacity) {
            rehash(capacity == 0u ? 1024u : capacity * 2u);
        }
        uint32_t slot = static_cast<uint32_t>(mix_u64(static_cast<uint64_t>(sk))) & mask;
        while (stamps[slot] == current_stamp) {
            if (keys[slot] == sk) {
                break;
            }
            slot = (slot + 1u) & mask;
        }
        if (stamps[slot] != current_stamp) {
            keys[slot] = sk;
            heads[slot] = -1;
            stamps[slot] = current_stamp;
            ++key_count;
        }
        const auto idx = static_cast<int32_t>(edges.size());
        edges.push_back(DirectedEdge{sk, ek, sp, ep, heads[slot], 0u});
        heads[slot] = idx;
    }

    int32_t pop_unused(int64_t key) noexcept {
        if (capacity == 0u) {
            return -1;
        }
        uint32_t slot = static_cast<uint32_t>(mix_u64(static_cast<uint64_t>(key))) & mask;
        while (stamps[slot] == current_stamp) {
            if (keys[slot] == key) {
                int32_t idx = heads[slot];
                while (idx >= 0) {
                    const int32_t next_idx = edges[static_cast<size_t>(idx)].next_in_bucket;
                    heads[slot] = next_idx;
                    if (edges[static_cast<size_t>(idx)].used == 0u) {
                        edges[static_cast<size_t>(idx)].used = 1u;
                        return idx;
                    }
                    idx = next_idx;
                }
                return -1;
            }
            slot = (slot + 1u) & mask;
        }
        return -1;
    }
};

struct ParentAggEntry {
    uint64_t parent_id;
    double ref_lat;
    double ref_lon;
    double sum_dlat;
    double sum_dlon;
    uint32_t count;
};

struct ParentDedupTable {
    std::vector<uint64_t> keys;
    std::vector<uint32_t> indices;
    std::vector<uint32_t> stamps;
    std::vector<ParentAggEntry> entries;
    uint32_t capacity{0u};
    uint32_t mask{0u};
    uint32_t current_stamp{1u};

    void reset(size_t expected) {
        const uint32_t req = next_pow2_u32(expected * 2u + 64u);
        entries.clear();
        if (capacity < req) {
            keys.assign(req, 0u);
            indices.assign(req, 0u);
            stamps.assign(req, 0u);
            capacity = req;
            mask = req - 1u;
            current_stamp = 1u;
            return;
        }
        ++current_stamp;
        if (current_stamp == 0u) {
            std::fill(stamps.begin(), stamps.end(), 0u);
            current_stamp = 1u;
        }
    }

    void rehash(uint32_t new_cap) {
        std::vector<uint64_t> new_keys(new_cap, 0u);
        std::vector<uint32_t> new_idx(new_cap, 0u);
        std::vector<uint32_t> new_stamps(new_cap, 0u);
        const uint32_t new_mask = new_cap - 1u;
        for (uint32_t i = 0u; i < static_cast<uint32_t>(entries.size()); ++i) {
            const uint64_t k = entries[i].parent_id;
            uint32_t slot = static_cast<uint32_t>(mix_u64(k)) & new_mask;
            while (new_stamps[slot] == 1u) {
                slot = (slot + 1u) & new_mask;
            }
            new_keys[slot] = k;
            new_idx[slot] = i;
            new_stamps[slot] = 1u;
        }
        keys.swap(new_keys);
        indices.swap(new_idx);
        stamps.swap(new_stamps);
        capacity = new_cap;
        mask = new_mask;
        current_stamp = 1u;
    }

    void accumulate(uint64_t parent_id, double lat, double lon) {
        if ((entries.size() + 1u) * 2u >= capacity) {
            rehash(capacity == 0u ? 1024u : capacity * 2u);
        }
        uint32_t slot = static_cast<uint32_t>(mix_u64(parent_id)) & mask;
        while (stamps[slot] == current_stamp) {
            if (keys[slot] == parent_id) {
                auto& e = entries[indices[slot]];
                e.sum_dlat += (lat - e.ref_lat);
                e.sum_dlon += wrap_lon_delta(lon - e.ref_lon);
                ++e.count;
                return;
            }
            slot = (slot + 1u) & mask;
        }
        const auto idx = static_cast<uint32_t>(entries.size());
        keys[slot] = parent_id;
        indices[slot] = idx;
        stamps[slot] = current_stamp;
        entries.push_back(ParentAggEntry{parent_id, lat, lon, 0.0, 0.0, 1u});
    }
};

struct ClusterBucketTable {
    std::vector<int64_t> keys;
    std::vector<int32_t> heads;
    std::vector<uint32_t> stamps;
    std::vector<int32_t> next_point;
    uint32_t capacity{0u};
    uint32_t mask{0u};
    uint32_t current_stamp{1u};
    uint32_t key_count{0u};

    void reset(size_t point_count) {
        const uint32_t req = next_pow2_u32(point_count * 2u + 64u);
        next_point.assign(point_count, -1);
        key_count = 0u;
        if (capacity < req) {
            keys.assign(req, 0);
            heads.assign(req, -1);
            stamps.assign(req, 0u);
            capacity = req;
            mask = req - 1u;
            current_stamp = 1u;
            return;
        }
        ++current_stamp;
        if (current_stamp == 0u) {
            std::fill(stamps.begin(), stamps.end(), 0u);
            current_stamp = 1u;
        }
    }

    void insert(int64_t bkey, int32_t pt_idx) {
        uint32_t slot = static_cast<uint32_t>(mix_u64(static_cast<uint64_t>(bkey))) & mask;
        while (stamps[slot] == current_stamp) {
            if (keys[slot] == bkey) {
                next_point[static_cast<size_t>(pt_idx)] = heads[slot];
                heads[slot] = pt_idx;
                return;
            }
            slot = (slot + 1u) & mask;
        }
        keys[slot] = bkey;
        heads[slot] = pt_idx;
        stamps[slot] = current_stamp;
        next_point[static_cast<size_t>(pt_idx)] = -1;
        ++key_count;
    }

    int32_t take_head(int64_t bkey) noexcept {
        if (capacity == 0u) {
            return -1;
        }
        uint32_t slot = static_cast<uint32_t>(mix_u64(static_cast<uint64_t>(bkey))) & mask;
        while (stamps[slot] == current_stamp) {
            if (keys[slot] == bkey) {
                const int32_t h = heads[slot];
                heads[slot] = -1;
                return h;
            }
            slot = (slot + 1u) & mask;
        }
        return -1;
    }
};

inline double interp_zero(double a, double b) noexcept {
    const double denom = a - b;
    if (std::abs(denom) < 1e-9) {
        return 0.5;
    }
    return std::clamp(a / denom, 0.01, 0.99);
}

inline double point_to_segment_dist_sq(Vec2 p, Vec2 a, Vec2 b) noexcept {
    const double vx = b.x - a.x;
    const double vy = b.y - a.y;
    const double len_sq = vx * vx + vy * vy;
    if (len_sq < 1e-12) {
        const double dx = p.x - a.x;
        const double dy = p.y - a.y;
        return dx * dx + dy * dy;
    }
    const double t = std::clamp(((p.x - a.x) * vx + (p.y - a.y) * vy) / len_sq, 0.0, 1.0);
    const double dx = p.x - (a.x + t * vx);
    const double dy = p.y - (a.y + t * vy);
    return dx * dx + dy * dy;
}

inline double signed_area_2d(const std::vector<Vec2>& ring) noexcept {
    const size_t n = ring.size();
    double area = 0.0;
    for (size_t i = 0u; i < n; ++i) {
        const Vec2 a = ring[i];
        const Vec2 b = ring[(i + 1u) == n ? 0u : (i + 1u)];
        area += a.x * b.y - b.x * a.y;
    }
    return 0.5 * area;
}

void append_fixed6(std::string& out, double value) {
    if (!std::isfinite(value)) {
        out.push_back('0');
        return;
    }
    const double clamped = std::clamp(value, -180.0, 180.0);
    int64_t scaled = static_cast<int64_t>(std::llround(clamped * 1000000.0));
    if (scaled == 0) {
        out.push_back('0');
        return;
    }
    char buf[16];
    char* p = buf;
    if (scaled < 0) {
        *p++ = '-';
        scaled = -scaled;
    }
    const uint32_t int_part = static_cast<uint32_t>(scaled / 1000000);
    uint32_t frac_part = static_cast<uint32_t>(scaled % 1000000);

    // int_part is in [0, 180]
    if (int_part >= 100u) {
        *p++ = static_cast<char>('0' + (int_part / 100u));
        *p++ = static_cast<char>('0' + ((int_part / 10u) % 10u));
        *p++ = static_cast<char>('0' + (int_part % 10u));
    } else if (int_part >= 10u) {
        *p++ = static_cast<char>('0' + (int_part / 10u));
        *p++ = static_cast<char>('0' + (int_part % 10u));
    } else {
        *p++ = static_cast<char>('0' + int_part);
    }

    if (frac_part != 0u) {
        *p++ = '.';
        static constexpr char kDig100[201] =
            "0001020304050607080910111213141516171819"
            "2021222324252627282930313233343536373839"
            "4041424344454647484950515253545556575859"
            "6061626364656667686970717273747576777879"
            "8081828384858687888990919293949596979899";
        const uint32_t hi = frac_part / 10000u;
        const uint32_t rem = frac_part - hi * 10000u;
        const uint32_t mid = rem / 100u;
        const uint32_t lo = rem - mid * 100u;
        p[0] = kDig100[static_cast<size_t>(hi) * 2u];
        p[1] = kDig100[static_cast<size_t>(hi) * 2u + 1u];
        p[2] = kDig100[static_cast<size_t>(mid) * 2u];
        p[3] = kDig100[static_cast<size_t>(mid) * 2u + 1u];
        p[4] = kDig100[static_cast<size_t>(lo) * 2u];
        p[5] = kDig100[static_cast<size_t>(lo) * 2u + 1u];
        p += 6;
        while (p[-1] == '0') {
            --p;
        }
    }
    out.append(buf, static_cast<size_t>(p - buf));
}

} // namespace

struct tv_fog_union_t {
    std::vector<IndexedCell> cells;
    std::vector<SpatialBucket> buckets;
    std::vector<PrivacyCircle> privacy_circles;
    std::vector<tv_fog_privacy_circle_t> sdf_circles;
    bool privacy_ready{true};
    bool mask_configured{false};
    uint32_t last_resolved_lod{TV_FOG_UNION_LOD_AUTO};
    uint32_t style{TV_FOG_UNION_STYLE_CHAIKIN_SMOOTH};
    uint32_t max_facets{kDefaultMaxFacets};
    bool last_emit_geojson{false};
    enum class SdfSource { Empty, Cells, Exact, Bucketed };
    SdfSource sdf_source{SdfSource::Empty};
    std::shared_ptr<traverse::fog::detail::UnionRevision> revision =
        std::make_shared<traverse::fog::detail::UnionRevision>();
    bool cells_ready{true};
    bool exact_ready{true};
    bool has_exact_polygon_snapshot{false};
    bool building_sdf{false};
    std::vector<double> exact_lats, exact_lons;
    std::vector<uint32_t> exact_offsets;
    std::vector<ExactCellIndex> exact_index;
    std::vector<SpatialBucket> exact_buckets;
    std::vector<uint32_t> visible_cells, next_visible;
    double max_cell_dlat{}, max_cell_dlon{};
    uint32_t exact_lod{TV_FOG_UNION_LOD_RES10};
    ViewportCullBounds exact_viewport{};
    double min_exact_inradius_sq{std::numeric_limits<double>::infinity()};

    void invalidate_output() noexcept {
        has_exact_polygon_snapshot = false;
        out_facet_segments.clear();
        facets_geojson.clear();
        last_emit_geojson = false;
    }

    void select_exact_cells(const tv_fog_union_query_t& query, double pad_m) {
        const double dy = pad_m / (kEarthCircumferenceMercMeters / 360.) + max_cell_dlat;
        const double south = clamp_lat(query.min_lat - dy), north = clamp_lat(query.max_lat + dy);
        const double cos_lat = std::cos(std::max(std::abs(south), std::abs(north)) * kDegToRad);
        const double dx = pad_m / ((kEarthCircumferenceMercMeters / 360.) * cos_lat) + max_cell_dlon;
        const double span = query.max_lon - query.min_lon + (query.min_lon > query.max_lon ? 360. : 0.);
        const bool full = span + 2. * dx >= 360.;
        const double west = full ? -180. : normalize_lon(query.min_lon - dx);
        const double east = full ? 180. : normalize_lon(query.max_lon + dx);
        const auto min_y = static_cast<int32_t>(std::floor(south / kBucketDegLat));
        const auto max_y = static_cast<int32_t>(std::floor(north / kBucketDegLat));
        next_visible.clear();
        const auto collect = [&](double lo, double hi) {
            const auto min_x = static_cast<int32_t>(std::floor(lo / kBucketDegLon));
            const auto max_x = static_cast<int32_t>(std::floor(hi / kBucketDegLon));
            for (int32_t bx = min_x; bx <= max_x; ++bx) {
                const auto last = pack_bucket_key(bx, max_y);
                auto it = std::lower_bound(exact_buckets.begin(), exact_buckets.end(), pack_bucket_key(bx, min_y),
                    [](const SpatialBucket& b, int64_t key) { return b.bucket_key < key; });
                for (; it != exact_buckets.end() && it->bucket_key <= last; ++it) {
                    for (uint32_t j = it->offset; j < it->offset + it->count; ++j) {
                        const auto& c = exact_index[j];
                        if (c.lat >= south && c.lat <= north && c.lon >= lo && c.lon <= hi) next_visible.push_back(c.index);
                    }
                }
            }
        };
        if (west <= east) collect(west, east);
        else {
            collect(west, 180.);
            collect(-180., east);
        }
        std::sort(next_visible.begin(), next_visible.end());
        if (visible_cells != next_visible) {
            visible_cells.swap(next_visible);
            has_exact_polygon_snapshot = false;
        }
    }

    // Reusable heap scratch arenas (zero large stack arrays, zero steady-state allocations).
    std::vector<GeoPt> active_points;
    ParentDedupTable parent_dedup;
    ClusterBucketTable cluster_table;
    std::vector<int32_t> pt_bx;
    std::vector<int32_t> pt_by;
    std::vector<uint8_t> cluster_visited;
    std::vector<int32_t> cluster_queue;
    std::vector<GeoPt> cluster_pts;

    FogSdfHashGrid sdf_grid;
    FlatKeySet active_squares;
    FlatKeySet occupied_hexes;
    FlatKeySet occupied_hexes_m1;
    FlatKeySet occupied_hexes_m2;
    ExactEdgeCancelTable exact_edge_cancel;
    std::vector<uint8_t> dense_hex_grid;
    std::vector<SharpCellStamp> sharp_cell_stamps;
    std::vector<int32_t> sharp_hex_qs;
    std::vector<int32_t> sharp_hex_rs;
    std::vector<int32_t> amph_b0_qs;
    std::vector<int32_t> amph_b0_rs;
    std::vector<int32_t> amph_collar_qs;
    std::vector<int32_t> amph_collar_rs;
    std::vector<int32_t> amph_h2_extra_qs;
    std::vector<int32_t> amph_h2_extra_rs;
    DirectedEdgeTable edge_table;
    std::vector<Vec2> raw_loop;
    std::vector<Vec2> half_a;
    std::vector<Vec2> half_b;
    std::vector<Vec2> simp_a;
    std::vector<Vec2> simp_b;
    std::vector<Vec2> simplified_ring;
    std::vector<Vec2> smoothed_ring;
    std::vector<GeoPt> unwrapped_geo;
    std::vector<GeoPt> clipped_geo;
    std::vector<uint8_t> dp_keep;
    std::vector<size_t> dp_stack_start;
    std::vector<size_t> dp_stack_end;

    // Reusable containment-tree scratch for nested GeoJSON mask topology.
    std::vector<double> ring_min_lat;
    std::vector<double> ring_max_lat;
    std::vector<double> ring_min_lon;
    std::vector<double> ring_max_lon;
    std::vector<double> ring_abs_area;
    std::vector<int32_t> ring_parent;

    // Reusable output buffers referenced by tv_fog_union_view_t & tv_fog_union_facets_view_t.
    std::vector<double> out_coords_lat_lon;
    std::vector<uint32_t> out_ring_starts;
    std::vector<uint32_t> out_ring_counts;
    std::vector<uint8_t> out_ring_kinds;
    std::vector<double> out_facet_segments;
    std::string mask_geojson;
    std::string frontier_geojson;
    std::string facets_geojson;

    // Reusable output buffers for tv_fog_union_build_amphitheater (M_collar, M_1, M_2).
    RingLayerArena collar_arena;
    RingLayerArena macro_arena;
    RingLayerArena upper_arena;
    std::string collar_geojson;
    std::string macro_geojson;
    std::string upper_geojson;

    uint32_t resolve_lod(double zoom, uint32_t lod_override) noexcept {
        if (lod_override != TV_FOG_UNION_LOD_AUTO) {
            return lod_override;
        }
        uint32_t resolved = TV_FOG_UNION_LOD_RES10;
        if (last_resolved_lod == TV_FOG_UNION_LOD_AUTO) {
            if (zoom < kLodRes7InitialMax) {
                resolved = TV_FOG_UNION_LOD_RES7;
            } else if (zoom < kLodRes10InitialMin) {
                resolved = TV_FOG_UNION_LOD_RES8;
            } else {
                resolved = TV_FOG_UNION_LOD_RES10;
            }
        } else if (last_resolved_lod == TV_FOG_UNION_LOD_RES7) {
            if (zoom >= kLodRes10Enter) {
                resolved = TV_FOG_UNION_LOD_RES10;
            } else if (zoom >= kLodRes7Exit) {
                resolved = TV_FOG_UNION_LOD_RES8;
            } else {
                resolved = TV_FOG_UNION_LOD_RES7;
            }
        } else if (last_resolved_lod == TV_FOG_UNION_LOD_RES8) {
            if (zoom < kLodRes7Enter) {
                resolved = TV_FOG_UNION_LOD_RES7;
            } else if (zoom >= kLodRes10Enter) {
                resolved = TV_FOG_UNION_LOD_RES10;
            } else {
                resolved = TV_FOG_UNION_LOD_RES8;
            }
        } else {
            if (zoom < kLodRes7Enter) {
                resolved = TV_FOG_UNION_LOD_RES7;
            } else if (zoom < kLodRes10Exit) {
                resolved = TV_FOG_UNION_LOD_RES8;
            } else {
                resolved = TV_FOG_UNION_LOD_RES10;
            }
        }
        last_resolved_lod = resolved;
        return resolved;
    }

    bool is_privacy_excluded(double lat_deg, double lon_deg) const noexcept {
        for (const auto& c : privacy_circles) {
            const double dlat = (lat_deg - c.lat_deg) * kMetersPerDegLat;
            const double dlon = wrap_lon_delta(lon_deg - c.lon_deg) * kMetersPerDegLat * c.cos_lat;
            if (dlat * dlat + dlon * dlon <= c.radius_sq_m) {
                return true;
            }
        }
        return false;
    }

    bool is_privacy_excluded(const GeoPt* poly, uint32_t count) const noexcept {
        if (privacy_circles.empty()) return false;
        Vec2 projected[16];
        for (uint32_t i = 0; i < count; ++i) {
            projected[i] = {lon_to_merc_m(poly[i].lon), lat_to_merc_m(poly[i].lat)};
        }
        for (const auto& c : privacy_circles) {
            const double lon = poly[0].lon + wrap_lon_delta(c.lon_deg - poly[0].lon);
            const Vec2 center{lon_to_merc_m(lon), c.merc_y};
            const auto local = [&](GeoPt p) {
                return Vec2{(p.lon - lon) * kMetersPerDegLat * c.cos_lat, (p.lat - c.lat_deg) * kMetersPerDegLat};
            };
            bool inside = false, merc_inside = false;
            Vec2 a = local(poly[count - 1u]);
            for (uint32_t i = 0u; i < count; ++i) {
                const auto p = projected[i ? i - 1 : count - 1], q = projected[i];
                if (point_to_segment_dist_sq(center, p, q) <= c.merc_radius_sq) return true;
                if ((p.y > center.y) != (q.y > center.y) &&
                    p.x + (q.x - p.x) * ((center.y - p.y) / (q.y - p.y)) > center.x) merc_inside = !merc_inside;
                const Vec2 b = local(poly[i]);
                if (point_to_segment_dist_sq({0.0, 0.0}, a, b) <= c.radius_sq_m) {
                    return true;
                }
                if ((a.y > 0.0) != (b.y > 0.0) && a.x + (b.x - a.x) * (-a.y / (b.y - a.y)) > 0.0) {
                    inside = !inside;
                }
                a = b;
            }
            if (inside || merc_inside) return true;
        }
        return false;
    }

    bool masked_lattice_hex(int32_t q, int32_t r, double dx, double radius) const noexcept {
        const double x = dx * (static_cast<double>(q) + 0.5 * r);
        const double y = 1.5 * radius * r;
        for (const auto& c : privacy_circles) {
            const double ex = lon_to_merc_m(wrap_lon_delta(merc_m_to_lon(x) - c.lon_deg));
            const double ny = y - lat_to_merc_m(c.lat_deg);
            const double reach = std::sqrt(c.radius_sq_m) / c.cos_lat + 1e-7;
            if (std::abs(ex) > reach + radius || std::abs(ny) > reach + radius) continue;
            // Fold into the first quadrant of the pointy-top hexagon in the circle's local Mercator frame.
            const Vec2 p{std::abs(ex), std::abs(ny)};
            const Vec2 tip{0., radius}, corner{0.5 * dx, 0.5 * radius};
            if ((p.x <= corner.x && p.y <= radius - p.x / kSqrt3) ||
                point_to_segment_dist_sq(p, tip, corner) <= reach * reach ||
                point_to_segment_dist_sq(p, corner, {corner.x, 0.}) <= reach * reach) return true;
        }
        return false;
    }

    bool masked_stamp(const GeoPt& c, uint32_t lod, bool sharp) const noexcept {
        if (privacy_circles.empty()) return false;
        const double dx = kEarthCircumferenceMercMeters / sharp_hex_world_cols_for_lod(lod);
        const double radius = dx / kSqrt3;
        const double ground = sharp_hex_ground_radius_for_lod(lod);
        const double margin = ground / std::cos(82. * kDegToRad) + 2. * radius + 1.;
        bool nearby = false;
        for (const auto& zone : privacy_circles) {
            const double reach = std::sqrt(zone.radius_sq_m);
            const double north = (c.lat - zone.lat_deg) * (kEarthCircumferenceMercMeters / 360.);
            if (std::abs(north) > reach + margin) continue;
            const double east = lon_to_merc_m(wrap_lon_delta(c.lon - zone.lon_deg)) * zone.cos_lat;
            if (std::abs(east) > reach + margin) continue;
            if (sharp) {
                nearby = true;
                break;
            }
            if (std::hypot(east, north) <= reach + ground) return true;
        }
        if (!nearby) return false;
        const double px = lon_to_merc_m(c.lon), py = lat_to_merc_m(c.lat);
        const double stamp_radius = ground / std::cos(std::clamp(c.lat, -82., 82.) * kDegToRad);
        const double row_step = 1.5 * radius;
        const int32_t k = std::clamp(static_cast<int32_t>(std::floor((stamp_radius + radius) / row_step)), 0, 8);
        int32_t q0 = 0, r0 = 0;
        pixel_to_axial_hex(px, py, radius, q0, r0);
        for (int32_t dq = -k; dq <= k; ++dq) {
            for (int32_t dr = std::max(-k, -k - dq); dr <= std::min(k, k - dq); ++dr) {
                const int32_t q = q0 + dq, r = r0 + dr;
                const double ex = dx * (static_cast<double>(q) + 0.5 * r) - px, ny = row_step * r - py;
                if ((dq || dr) && ex * ex + ny * ny > stamp_radius * stamp_radius) continue;
                if (masked_lattice_hex(q, r, dx, radius)) return true;
            }
        }
        return false;
    }

    void filter_stamps(uint32_t lod, bool sharp) {
        if (privacy_circles.empty()) return;
        // Deduplication may move a parent center into a zone even when all of its children are outside.
        std::erase_if(active_points, [&](const GeoPt& c) { return masked_stamp(c, lod, sharp); });
    }

    void simplify_open_polyline(
        const std::vector<Vec2>& pts,
        double tol,
        std::vector<Vec2>& out
    ) {
        out.clear();
        const size_t n = pts.size();
        if (n <= 2u) {
            out = pts;
            return;
        }
        const double tol_sq = tol * tol;
        dp_keep.assign(n, 0u);
        dp_keep[0u] = 1u;
        dp_keep[n - 1u] = 1u;
        dp_stack_start.clear();
        dp_stack_end.clear();
        dp_stack_start.push_back(0u);
        dp_stack_end.push_back(n - 1u);

        while (!dp_stack_start.empty()) {
            const size_t start = dp_stack_start.back();
            const size_t end = dp_stack_end.back();
            dp_stack_start.pop_back();
            dp_stack_end.pop_back();
            if (end <= start + 1u) {
                continue;
            }
            const Vec2 a = pts[start];
            const Vec2 b = pts[end];
            size_t best_idx = 0u;
            double best_d2 = -1.0;
            for (size_t i = start + 1u; i < end; ++i) {
                const double d2 = point_to_segment_dist_sq(pts[i], a, b);
                if (d2 > best_d2) {
                    best_d2 = d2;
                    best_idx = i;
                }
            }
            if (best_d2 > tol_sq && best_idx > start && best_idx < end) {
                dp_keep[best_idx] = 1u;
                dp_stack_start.push_back(start);
                dp_stack_end.push_back(best_idx);
                dp_stack_start.push_back(best_idx);
                dp_stack_end.push_back(end);
            }
        }

        out.reserve(n);
        for (size_t i = 0u; i < n; ++i) {
            if (dp_keep[i] != 0u) {
                out.push_back(pts[i]);
            }
        }
    }

    void simplify_closed_ring(const std::vector<Vec2>& ring, double tol) {
        simplified_ring.clear();
        const size_t n = ring.size();
        if (n <= 4u) {
            simplified_ring = ring;
            return;
        }
        size_t split_idx = 1u;
        double max_d2 = -1.0;
        const Vec2 p0 = ring[0u];
        for (size_t i = 1u; i < n; ++i) {
            const double dx = ring[i].x - p0.x;
            const double dy = ring[i].y - p0.y;
            const double d2 = dx * dx + dy * dy;
            if (d2 > max_d2) {
                max_d2 = d2;
                split_idx = i;
            }
        }

        half_a.assign(ring.begin(), ring.begin() + static_cast<std::ptrdiff_t>(split_idx + 1u));
        half_b.clear();
        half_b.reserve(n - split_idx + 1u);
        for (size_t i = split_idx; i < n; ++i) {
            half_b.push_back(ring[i]);
        }
        half_b.push_back(ring[0u]);

        simplify_open_polyline(half_a, tol, simp_a);
        simplify_open_polyline(half_b, tol, simp_b);

        simplified_ring.reserve(simp_a.size() + simp_b.size());
        for (const Vec2& p : simp_a) {
            simplified_ring.push_back(p);
        }
        for (size_t i = 1u; i + 1u < simp_b.size(); ++i) {
            simplified_ring.push_back(simp_b[i]);
        }
    }

    void chaikin_smooth_closed(const std::vector<Vec2>& ring) {
        smoothed_ring.clear();
        const size_t n = ring.size();
        if (n < 3u) {
            smoothed_ring = ring;
            return;
        }
        smoothed_ring.reserve(n * 2u);
        for (size_t i = 0u; i < n; ++i) {
            const Vec2 p0 = ring[(i + n - 1u) % n];
            const Vec2 p1 = ring[i];
            const Vec2 p2 = ring[(i + 1u) == n ? 0u : (i + 1u)];
            const double v1x = p1.x - p0.x;
            const double v1y = p1.y - p0.y;
            const double v2x = p2.x - p1.x;
            const double v2y = p2.y - p1.y;
            const double n1 = std::hypot(v1x, v1y);
            const double n2 = std::hypot(v2x, v2y);
            if (n1 > 1e-6 && n2 > 1e-6) {
                const double cos_turn = (v1x * v2x + v1y * v2y) / (n1 * n2);
                if (cos_turn > kStraightCosThreshold) {
                    smoothed_ring.push_back(p1);
                    continue;
                }
            }
            smoothed_ring.push_back(Vec2{0.25 * p0.x + 0.75 * p1.x, 0.25 * p0.y + 0.75 * p1.y});
            smoothed_ring.push_back(Vec2{0.75 * p1.x + 0.25 * p2.x, 0.75 * p1.y + 0.25 * p2.y});
        }
    }

    void process_cluster(const std::vector<GeoPt>& cluster, const LodParams& params) {
        if (cluster.empty()) {
            return;
        }
        double sum_lat = 0.0;
        double sum_sin_lon = 0.0;
        double sum_cos_lon = 0.0;
        for (const auto& pt : cluster) {
            sum_lat += pt.lat;
            const double rad = pt.lon * kDegToRad;
            sum_sin_lon += std::sin(rad);
            sum_cos_lon += std::cos(rad);
        }
        const double inv_n = 1.0 / static_cast<double>(cluster.size());
        const double mean_lat = clamp_lat(sum_lat * inv_n);
        const double mean_lon = (std::abs(sum_sin_lon) + std::abs(sum_cos_lon) > 1e-12)
            ? std::atan2(sum_sin_lon, sum_cos_lon) * kRadToDeg
            : cluster[0u].lon;
        const double cos_lat = std::max(0.05, std::cos(mean_lat * kDegToRad));
        const double meters_per_deg_lon = kMetersPerDegLat * cos_lat;

        const double radius = params.radius_m;
        const double step = params.step_m;
        const double inv_step = 1.0 / step;
        const double cutoff = radius + step * 1.42;
        const float cutoff_sq = static_cast<float>(cutoff * cutoff);
        const float radius_sq = static_cast<float>(radius * radius);
        const double outside_fallback = step;

        const size_t expected_nodes = cluster.size() * 20u + 128u;
        sdf_grid.reset(expected_nodes);

        for (const auto& c : cluster) {
            const double px = wrap_lon_delta(c.lon - mean_lon) * meters_per_deg_lon;
            const double py = (c.lat - mean_lat) * kMetersPerDegLat;
            const auto min_ix = static_cast<int32_t>(std::floor((px - cutoff) * inv_step));
            const auto max_ix = static_cast<int32_t>(std::ceil((px + cutoff) * inv_step));
            const auto min_iy = static_cast<int32_t>(std::floor((py - cutoff) * inv_step));
            const auto max_iy = static_cast<int32_t>(std::ceil((py + cutoff) * inv_step));

            for (int32_t iy = min_iy; iy <= max_iy; ++iy) {
                const double dy = static_cast<double>(iy) * step - py;
                const double dy2 = dy * dy;
                if (dy2 > static_cast<double>(cutoff_sq)) {
                    continue;
                }
                for (int32_t ix = min_ix; ix <= max_ix; ++ix) {
                    const double dx = static_cast<double>(ix) * step - px;
                    const double d2 = dx * dx + dy2;
                    if (d2 <= static_cast<double>(cutoff_sq)) {
                        sdf_grid.update_min(pack_grid_key(ix, iy), static_cast<float>(d2));
                    }
                }
            }
        }

        active_squares.reset(sdf_grid.touched_slots.size() + 64u);
        auto node_inside = [this, radius_sq](int32_t ix, int32_t iy) noexcept -> bool {
            float d2 = 0.0f;
            return sdf_grid.find(pack_grid_key(ix, iy), d2) && d2 < radius_sq;
        };

        for (uint32_t slot : sdf_grid.touched_slots) {
            if (sdf_grid.min_dist_sq[slot] >= radius_sq) {
                continue;
            }
            int32_t ix = 0;
            int32_t iy = 0;
            unpack_grid_key(sdf_grid.keys[slot], ix, iy);
            const bool is_interior =
                node_inside(ix - 1, iy) && node_inside(ix + 1, iy) &&
                node_inside(ix, iy - 1) && node_inside(ix, iy + 1) &&
                node_inside(ix - 1, iy - 1) && node_inside(ix + 1, iy - 1) &&
                node_inside(ix - 1, iy + 1) && node_inside(ix + 1, iy + 1);
            if (is_interior) {
                continue;
            }
            active_squares.insert(pack_grid_key(ix - 1, iy - 1));
            active_squares.insert(pack_grid_key(ix, iy - 1));
            active_squares.insert(pack_grid_key(ix - 1, iy));
            active_squares.insert(pack_grid_key(ix, iy));
        }

        auto signed_dist = [this, radius, outside_fallback](int32_t ix, int32_t iy) noexcept -> double {
            float d2 = 0.0f;
            if (sdf_grid.find(pack_grid_key(ix, iy), d2)) {
                return std::sqrt(static_cast<double>(d2)) - radius;
            }
            return outside_fallback;
        };

        edge_table.reset(active_squares.items.size() * 2u + 64u);

        for (int64_t sq_key : active_squares.items) {
            int32_t i = 0;
            int32_t j = 0;
            unpack_grid_key(sq_key, i, j);

            const double d_bl = signed_dist(i, j);
            const double d_br = signed_dist(i + 1, j);
            const double d_tr = signed_dist(i + 1, j + 1);
            const double d_tl = signed_dist(i, j + 1);

            const unsigned mask = (d_bl < 0.0 ? 1u : 0u) |
                                  (d_br < 0.0 ? 2u : 0u) |
                                  (d_tr < 0.0 ? 4u : 0u) |
                                  (d_tl < 0.0 ? 8u : 0u);
            if (mask == 0u || mask == 15u) {
                continue;
            }

            const double x0 = static_cast<double>(i) * step;
            const double y0 = static_cast<double>(j) * step;
            const double x1 = x0 + step;
            const double y1 = y0 + step;

            const int64_t k_bottom = pack_edge_key(i, j, false);
            const int64_t k_right = pack_edge_key(i + 1, j, true);
            const int64_t k_top = pack_edge_key(i, j + 1, false);
            const int64_t k_left = pack_edge_key(i, j, true);

            const Vec2 p_bottom{x0 + interp_zero(d_bl, d_br) * step, y0};
            const Vec2 p_right{x1, y0 + interp_zero(d_br, d_tr) * step};
            const Vec2 p_top{x0 + interp_zero(d_tl, d_tr) * step, y1};
            const Vec2 p_left{x0, y0 + interp_zero(d_bl, d_tl) * step};

            auto emit = [this](int64_t fk, Vec2 fp, int64_t tk, Vec2 tp) {
                edge_table.add_edge(fk, tk, fp, tp);
            };

            switch (mask) {
                case 1u:
                    emit(k_bottom, p_bottom, k_left, p_left);
                    break;
                case 2u:
                    emit(k_right, p_right, k_bottom, p_bottom);
                    break;
                case 3u:
                    emit(k_right, p_right, k_left, p_left);
                    break;
                case 4u:
                    emit(k_top, p_top, k_right, p_right);
                    break;
                case 5u: {
                    const double d_center = 0.25 * (d_bl + d_br + d_tr + d_tl);
                    if (d_center < 0.0) {
                        emit(k_bottom, p_bottom, k_right, p_right);
                        emit(k_top, p_top, k_left, p_left);
                    } else {
                        emit(k_bottom, p_bottom, k_left, p_left);
                        emit(k_top, p_top, k_right, p_right);
                    }
                    break;
                }
                case 6u:
                    emit(k_top, p_top, k_bottom, p_bottom);
                    break;
                case 7u:
                    emit(k_top, p_top, k_left, p_left);
                    break;
                case 8u:
                    emit(k_left, p_left, k_top, p_top);
                    break;
                case 9u:
                    emit(k_bottom, p_bottom, k_top, p_top);
                    break;
                case 10u: {
                    const double d_center = 0.25 * (d_bl + d_br + d_tr + d_tl);
                    if (d_center < 0.0) {
                        emit(k_left, p_left, k_bottom, p_bottom);
                        emit(k_right, p_right, k_top, p_top);
                    } else {
                        emit(k_right, p_right, k_bottom, p_bottom);
                        emit(k_left, p_left, k_top, p_top);
                    }
                    break;
                }
                case 11u:
                    emit(k_right, p_right, k_top, p_top);
                    break;
                case 12u:
                    emit(k_left, p_left, k_right, p_right);
                    break;
                case 13u:
                    emit(k_bottom, p_bottom, k_right, p_right);
                    break;
                case 14u:
                    emit(k_left, p_left, k_bottom, p_bottom);
                    break;
                default:
                    break;
            }
        }

        const size_t max_steps = std::max<size_t>(20000u, edge_table.edges.size() + 4u);
        for (size_t e_idx = 0u; e_idx < edge_table.edges.size(); ++e_idx) {
            if (edge_table.edges[e_idx].used != 0u) {
                continue;
            }
            edge_table.edges[e_idx].used = 1u;
            const int64_t start_key = edge_table.edges[e_idx].start_key;
            int64_t curr_key = edge_table.edges[e_idx].end_key;

            raw_loop.clear();
            raw_loop.push_back(edge_table.edges[e_idx].start_pt);
            size_t steps = 0u;
            while (curr_key != start_key && steps < max_steps) {
                const int32_t next_idx = edge_table.pop_unused(curr_key);
                if (next_idx < 0) {
                    break;
                }
                const auto& ne = edge_table.edges[static_cast<size_t>(next_idx)];
                raw_loop.push_back(ne.start_pt);
                curr_key = ne.end_key;
                ++steps;
            }
            if (curr_key != start_key || raw_loop.size() < 3u) {
                continue;
            }

            simplify_closed_ring(raw_loop, std::max(0.5, params.dp_tol_m));
            chaikin_smooth_closed(simplified_ring);
            if (smoothed_ring.size() < 3u) {
                continue;
            }

            const double area = signed_area_2d(smoothed_ring);
            if (std::abs(area) < params.min_area_sq_m) {
                continue;
            }
            const uint8_t kind = area >= 0.0
                ? static_cast<uint8_t>(TV_FOG_RING_REVEALED_HOLE)
                : static_cast<uint8_t>(TV_FOG_RING_ENCLOSED_FOG_ISLAND);

            unwrapped_geo.clear();
            unwrapped_geo.reserve(smoothed_ring.size());
            double min_unwrapped_lon = std::numeric_limits<double>::infinity();
            double max_unwrapped_lon = -std::numeric_limits<double>::infinity();
            for (const Vec2& pt : smoothed_ring) {
                const double lat = clamp_lat(mean_lat + pt.y / kMetersPerDegLat);
                const double lon = mean_lon + pt.x / meters_per_deg_lon;
                min_unwrapped_lon = std::min(min_unwrapped_lon, lon);
                max_unwrapped_lon = std::max(max_unwrapped_lon, lon);
                unwrapped_geo.push_back(GeoPt{lat, lon});
            }

            emit_unwrapped_geo_ring(unwrapped_geo, min_unwrapped_lon, max_unwrapped_lon, kind);
        }
    }

    void emit_unwrapped_geo_ring_into(
        std::vector<GeoPt>& ring_geo,
        double min_unwrapped_lon,
        double max_unwrapped_lon,
        uint8_t kind,
        std::vector<double>& dst_coords,
        std::vector<uint32_t>& dst_starts,
        std::vector<uint32_t>& dst_counts,
        std::vector<uint8_t>& dst_kinds
    ) {
        auto append_closed_geo_ring = [&dst_coords, &dst_starts, &dst_counts, &dst_kinds, kind](
                                          const std::vector<GeoPt>& ring) {
            if (ring.size() < 3u) {
                return;
            }
            double geo_area2 = 0.0;
            const size_t m = ring.size();
            for (size_t k = 0u; k < m; ++k) {
                const GeoPt& a = ring[k];
                const GeoPt& b = ring[(k + 1u) == m ? 0u : (k + 1u)];
                geo_area2 += a.lon * b.lat - b.lon * a.lat;
            }
            if (std::abs(geo_area2) < 1e-13) {
                return;
            }
            const auto start_pair_idx = static_cast<uint32_t>(dst_coords.size() / 2u);
            const auto pt_count = static_cast<uint32_t>(m + 1u);
            dst_coords.reserve(dst_coords.size() + static_cast<size_t>(pt_count) * 2u);
            for (const GeoPt& g : ring) {
                dst_coords.push_back(g.lat);
                dst_coords.push_back(std::clamp(g.lon, -180.0, 180.0));
            }
            dst_coords.push_back(ring[0u].lat);
            dst_coords.push_back(std::clamp(ring[0u].lon, -180.0, 180.0));
            dst_starts.push_back(start_pair_idx);
            dst_counts.push_back(pt_count);
            dst_kinds.push_back(kind);
        };

        auto clip_vertical = [](const std::vector<GeoPt>& in, double split_lon, bool keep_left,
                                double lon_shift, std::vector<GeoPt>& out) {
            out.clear();
            const size_t m = in.size();
            if (m < 3u) {
                return;
            }
            out.reserve(m + 4u);
            auto push_unique = [&out](GeoPt p) {
                if (!out.empty() &&
                    std::abs(out.back().lat - p.lat) < 1e-11 &&
                    std::abs(out.back().lon - p.lon) < 1e-11) {
                    return;
                }
                out.push_back(p);
            };
            for (size_t k = 0u; k < m; ++k) {
                const GeoPt& a = in[k];
                const GeoPt& b = in[(k + 1u) == m ? 0u : (k + 1u)];
                const bool in_a = keep_left ? (a.lon <= split_lon) : (a.lon >= split_lon);
                const bool in_b = keep_left ? (b.lon <= split_lon) : (b.lon >= split_lon);
                auto intersect = [&]() noexcept -> GeoPt {
                    const double denom = b.lon - a.lon;
                    const double t = (std::abs(denom) > 1e-12)
                        ? std::clamp((split_lon - a.lon) / denom, 0.0, 1.0)
                        : 0.5;
                    return GeoPt{a.lat + t * (b.lat - a.lat), split_lon + lon_shift};
                };
                if (in_a && in_b) {
                    push_unique(GeoPt{b.lat, b.lon + lon_shift});
                } else if (in_a && !in_b) {
                    push_unique(intersect());
                } else if (!in_a && in_b) {
                    push_unique(intersect());
                    push_unique(GeoPt{b.lat, b.lon + lon_shift});
                }
            }
            if (out.size() >= 2u &&
                std::abs(out.front().lat - out.back().lat) < 1e-11 &&
                std::abs(out.front().lon - out.back().lon) < 1e-11) {
                out.pop_back();
            }
        };

        // Shift whole ring uniformly by integer +/-360 deg turns so vertices touching exact +/-180.0 deg
        // never tear across the globe (normalize_lon() per vertex would split 180.0 -> 180.0006 by 360 deg).
        double shift = 0.0;
        while (min_unwrapped_lon + shift >= 180.0) {
            shift -= 360.0;
        }
        while (max_unwrapped_lon + shift <= -180.0) {
            shift += 360.0;
        }
        if (shift != 0.0) {
            for (auto& g : ring_geo) {
                g.lon += shift;
            }
            min_unwrapped_lon += shift;
            max_unwrapped_lon += shift;
        }

        if (min_unwrapped_lon >= -180.0 && max_unwrapped_lon <= 180.0) {
            append_closed_geo_ring(ring_geo);
        } else {
            // RFC 7946 §3.1.9: split rings straddling the antimeridian (+/-180 deg) cleanly.
            if (min_unwrapped_lon < -180.0) {
                for (auto& g : ring_geo) {
                    g.lon += 360.0;
                }
            }
            clip_vertical(ring_geo, 180.0, true, 0.0, clipped_geo);
            append_closed_geo_ring(clipped_geo);
            clip_vertical(ring_geo, 180.0, false, -360.0, clipped_geo);
            append_closed_geo_ring(clipped_geo);
        }
    }

    void emit_unwrapped_geo_ring(
        std::vector<GeoPt>& ring_geo,
        double min_unwrapped_lon,
        double max_unwrapped_lon,
        uint8_t kind
    ) {
        // RFC 7946 cuts introduce artificial edges at 180 degrees. Only the GeoJSON path needs them.
        if (building_sdf && (min_unwrapped_lon < -180.0 || max_unwrapped_lon > 180.0)) {
            out_ring_starts.push_back(static_cast<uint32_t>(out_coords_lat_lon.size() / 2));
            out_ring_counts.push_back(static_cast<uint32_t>(ring_geo.size()));
            out_ring_kinds.push_back(kind);
            for (const auto& p : ring_geo) {
                out_coords_lat_lon.push_back(p.lat);
                out_coords_lat_lon.push_back(p.lon);
            }
            return;
        }
        emit_unwrapped_geo_ring_into(
            ring_geo,
            min_unwrapped_lon,
            max_unwrapped_lon,
            kind,
            out_coords_lat_lon,
            out_ring_starts,
            out_ring_counts,
            out_ring_kinds
        );
    }

    void append_facet_segment(
        double lat0,
        double lon0_unwrapped,
        double lat1,
        double lon1_unwrapped,
        const ViewportCullBounds& vp
    ) {
        const uint32_t limit = max_facets == 0u ? kDefaultMaxFacets : max_facets;
        if (out_facet_segments.size() / 4u >= static_cast<size_t>(limit)) {
            return;
        }
        auto emit_clipped = [&](double la0, double lo0, double la1, double lo1) {
            if (out_facet_segments.size() / 4u >= static_cast<size_t>(limit)) {
                return;
            }
            const double c_lo0 = std::clamp(lo0, -180.0, 180.0);
            const double c_lo1 = std::clamp(lo1, -180.0, 180.0);
            if (!vp.contains_point(la0, c_lo0) && !vp.contains_point(la1, c_lo1)) {
                return;
            }
            out_facet_segments.push_back(la0);
            out_facet_segments.push_back(c_lo0);
            out_facet_segments.push_back(la1);
            out_facet_segments.push_back(c_lo1);
        };

        double lo0 = lon0_unwrapped;
        double lo1 = lon1_unwrapped;
        double lo_min = std::min(lo0, lo1);
        double lo_max = std::max(lo0, lo1);
        while (lo_min >= 180.0) {
            lo0 -= 360.0;
            lo1 -= 360.0;
            lo_min -= 360.0;
            lo_max -= 360.0;
        }
        while (lo_max <= -180.0) {
            lo0 += 360.0;
            lo1 += 360.0;
            lo_min += 360.0;
            lo_max += 360.0;
        }

        if (lo_min >= -180.0 && lo_max <= 180.0) {
            emit_clipped(lat0, lo0, lat1, lo1);
        } else {
            double a_lo = lo0;
            double b_lo = lo1;
            if (lo_min < -180.0) {
                a_lo += 360.0;
                b_lo += 360.0;
            }
            const double denom = b_lo - a_lo;
            const double t = (std::abs(denom) > 1e-12)
                ? std::clamp((180.0 - a_lo) / denom, 0.0, 1.0)
                : 0.5;
            const double mid_lat = lat0 + t * (lat1 - lat0);
            if (a_lo <= 180.0) {
                emit_clipped(lat0, a_lo, mid_lat, 180.0);
                emit_clipped(mid_lat, -180.0, lat1, b_lo - 360.0);
            } else {
                emit_clipped(lat0, a_lo - 360.0, mid_lat, -180.0);
                emit_clipped(mid_lat, 180.0, lat1, b_lo);
            }
        }
    }

    void process_cluster_sharp_hex(
        const std::vector<GeoPt>& cluster,
        uint32_t lod,
        const ViewportCullBounds& vp
    ) {
        if (cluster.empty()) {
            return;
        }
        double min_lon = cluster[0u].lon;
        double max_lon = cluster[0u].lon;
        for (const auto& pt : cluster) {
            min_lon = std::min(min_lon, pt.lon);
            max_lon = std::max(max_lon, pt.lon);
        }
        const bool straddles_antimeridian = (max_lon - min_lon) > 180.0;

        // Fixed global Web-Mercator hex lattice anchored at (0, 0) with exact even integer world columns:
        // cluster composition or viewport never shifts hex phase (0.0 m drift across degree boundaries).
        // Each point stamps all lattice hexes within its metric ground disk r_merc = r_ground / cos(lat),
        // preserving 100% connectivity for real H3 neighbors from 0 deg to 80+ deg N without equatorial bloat.
        const int32_t world_cols = sharp_hex_world_cols_for_lod(lod);
        const double dx_col = kEarthCircumferenceMercMeters / static_cast<double>(world_cols);
        const double hex_radius = dx_col / kSqrt3;
        const double u_x = dx_col * 0.5;
        const double u_y = hex_radius * 0.5;
        const double row_step_y = 1.5 * hex_radius;
        const double inv_row_step = 1.0 / row_step_y;
        const double r_ground_m = sharp_hex_ground_radius_for_lod(lod);

        int32_t min_q = std::numeric_limits<int32_t>::max();
        int32_t max_q = std::numeric_limits<int32_t>::min();
        int32_t min_r = std::numeric_limits<int32_t>::max();
        int32_t max_r = std::numeric_limits<int32_t>::min();

        sharp_cell_stamps.resize(cluster.size());
        for (size_t i = 0u; i < cluster.size(); ++i) {
            const auto& c = cluster[i];
            const double lon_unwrapped = (straddles_antimeridian && c.lon < 0.0) ? (c.lon + 360.0) : c.lon;
            const double px = lon_to_merc_m(lon_unwrapped);
            const double py = lat_to_merc_m(c.lat);
            int32_t q0 = 0;
            int32_t r0 = 0;
            pixel_to_axial_hex(px, py, hex_radius, q0, r0);

            const double clamped_lat = std::clamp(c.lat, -82.0, 82.0);
            const double cos_lat = std::cos(clamped_lat * kDegToRad);
            const double r_merc = r_ground_m / cos_lat;
            const int32_t k_hex = std::clamp(
                static_cast<int32_t>(std::floor((r_merc + hex_radius) * inv_row_step)),
                0,
                8
            );
            sharp_cell_stamps[i] = SharpCellStamp{px, py, r_merc * r_merc, q0, r0, k_hex};
            min_q = std::min(min_q, q0 - k_hex);
            max_q = std::max(max_q, q0 + k_hex);
            min_r = std::min(min_r, r0 - k_hex);
            max_r = std::max(max_r, r0 + k_hex);
        }

        const int64_t span_q = static_cast<int64_t>(max_q) - static_cast<int64_t>(min_q) + 3;
        const int64_t span_r = static_cast<int64_t>(max_r) - static_cast<int64_t>(min_r) + 3;
        const bool use_dense_grid = (span_q > 0 && span_r > 0 && span_q * span_r <= 1048576);
        const uint32_t facet_limit = max_facets == 0u ? kDefaultMaxFacets : max_facets;

        if (use_dense_grid) {
            const auto stride_q = static_cast<size_t>(span_q);
            const size_t grid_sz = stride_q * static_cast<size_t>(span_r);
            dense_hex_grid.assign(grid_sz, 0u);
            const int32_t q_base = min_q - 1;
            const int32_t r_base = min_r - 1;

            sharp_hex_qs.clear();
            sharp_hex_rs.clear();
            sharp_hex_qs.reserve(std::min<size_t>(grid_sz, cluster.size() * 8u + 32u));
            sharp_hex_rs.reserve(std::min<size_t>(grid_sz, cluster.size() * 8u + 32u));

            for (const auto& st : sharp_cell_stamps) {
                for (int32_t dq = -st.k_hex; dq <= st.k_hex; ++dq) {
                    const int32_t dr_lo = std::max(-st.k_hex, -st.k_hex - dq);
                    const int32_t dr_hi = std::min(st.k_hex, st.k_hex - dq);
                    const int32_t q = st.q0 + dq;
                    const size_t col_off = static_cast<size_t>(q - q_base);
                    for (int32_t dr = dr_lo; dr <= dr_hi; ++dr) {
                        const int32_t r = st.r0 + dr;
                        const size_t idx = static_cast<size_t>(r - r_base) * stride_q + col_off;
                        if (dense_hex_grid[idx] != 0u) {
                            continue;
                        }
                        if (dq != 0 || dr != 0) {
                            const double hx = dx_col * (static_cast<double>(q) + 0.5 * static_cast<double>(r));
                            const double hy = row_step_y * static_cast<double>(r);
                            const double ddx = hx - st.px;
                            const double ddy = hy - st.py;
                            if (ddx * ddx + ddy * ddy > st.r_merc_sq) {
                                continue;
                            }
                        }
                        dense_hex_grid[idx] = 1u;
                        sharp_hex_qs.push_back(q);
                        sharp_hex_rs.push_back(r);
                    }
                }
            }

            const size_t unique_count = sharp_hex_qs.size();
            edge_table.reset(unique_count + 64u);
            for (size_t i = 0u; i < unique_count; ++i) {
                const int32_t q = sharp_hex_qs[i];
                const int32_t r = sharp_hex_rs[i];
                const int32_t cx = 2 * q + r;
                const int32_t cy = 3 * r;
                const size_t row_off = static_cast<size_t>(r - r_base) * stride_q;
                const size_t col_off = static_cast<size_t>(q - q_base);

                for (int e = 0; e < 6; ++e) {
                    const size_t nb_idx =
                        static_cast<size_t>(static_cast<ptrdiff_t>(row_off) + static_cast<ptrdiff_t>(kHexNbDr[e]) * static_cast<ptrdiff_t>(stride_q)) +
                        static_cast<size_t>(static_cast<ptrdiff_t>(col_off) + static_cast<ptrdiff_t>(kHexNbDq[e]));
                    const int32_t v0x = cx + kHexVertDx[e];
                    const int32_t v0y = cy + kHexVertDy[e];
                    const int32_t next_e = (e == 5) ? 0 : (e + 1);
                    const int32_t v1x = cx + kHexVertDx[next_e];
                    const int32_t v1y = cy + kHexVertDy[next_e];
                    const Vec2 p0{static_cast<double>(v0x) * u_x, static_cast<double>(v0y) * u_y};
                    const Vec2 p1{static_cast<double>(v1x) * u_x, static_cast<double>(v1y) * u_y};

                    if (dense_hex_grid[nb_idx] == 0u) {
                        edge_table.add_edge(
                            pack_grid_key(v0x, v0y),
                            pack_grid_key(v1x, v1y),
                            p0,
                            p1
                        );
                    } else if ((e == 0 || e == 1 || e == 5) &&
                               (out_facet_segments.size() / 4u < static_cast<size_t>(facet_limit))) {
                        const double lat0 = merc_m_to_lat(p0.y);
                        const double lon0 = merc_m_to_lon(p0.x);
                        const double lat1 = merc_m_to_lat(p1.y);
                        const double lon1 = merc_m_to_lon(p1.x);
                        append_facet_segment(lat0, lon0, lat1, lon1, vp);
                    }
                }
            }
        } else {
            occupied_hexes.reset(cluster.size() * 4u + 32u);
            for (const auto& st : sharp_cell_stamps) {
                for (int32_t dq = -st.k_hex; dq <= st.k_hex; ++dq) {
                    const int32_t dr_lo = std::max(-st.k_hex, -st.k_hex - dq);
                    const int32_t dr_hi = std::min(st.k_hex, st.k_hex - dq);
                    const int32_t q = st.q0 + dq;
                    for (int32_t dr = dr_lo; dr <= dr_hi; ++dr) {
                        const int32_t r = st.r0 + dr;
                        if (dq != 0 || dr != 0) {
                            const double hx = dx_col * (static_cast<double>(q) + 0.5 * static_cast<double>(r));
                            const double hy = row_step_y * static_cast<double>(r);
                            const double ddx = hx - st.px;
                            const double ddy = hy - st.py;
                            if (ddx * ddx + ddy * ddy > st.r_merc_sq) {
                                continue;
                            }
                        }
                        occupied_hexes.insert(pack_grid_key(q, r));
                    }
                }
            }

            edge_table.reset(occupied_hexes.items.size() + 64u);
            for (int64_t hkey : occupied_hexes.items) {
                int32_t q = 0;
                int32_t r = 0;
                unpack_grid_key(hkey, q, r);
                const int32_t cx = 2 * q + r;
                const int32_t cy = 3 * r;

                for (int e = 0; e < 6; ++e) {
                    const int64_t nb_key = pack_grid_key(q + kHexNbDq[e], r + kHexNbDr[e]);
                    const int32_t v0x = cx + kHexVertDx[e];
                    const int32_t v0y = cy + kHexVertDy[e];
                    const int32_t next_e = (e == 5) ? 0 : (e + 1);
                    const int32_t v1x = cx + kHexVertDx[next_e];
                    const int32_t v1y = cy + kHexVertDy[next_e];

                    const Vec2 p0{static_cast<double>(v0x) * u_x, static_cast<double>(v0y) * u_y};
                    const Vec2 p1{static_cast<double>(v1x) * u_x, static_cast<double>(v1y) * u_y};

                    if (!occupied_hexes.contains(nb_key)) {
                        edge_table.add_edge(
                            pack_grid_key(v0x, v0y),
                            pack_grid_key(v1x, v1y),
                            p0,
                            p1
                        );
                    } else if ((e == 0 || e == 1 || e == 5) &&
                               (out_facet_segments.size() / 4u < static_cast<size_t>(facet_limit))) {
                        const double lat0 = merc_m_to_lat(p0.y);
                        const double lon0 = merc_m_to_lon(p0.x);
                        const double lat1 = merc_m_to_lat(p1.y);
                        const double lon1 = merc_m_to_lon(p1.x);
                        append_facet_segment(lat0, lon0, lat1, lon1, vp);
                    }
                }
            }
        }

        const size_t max_steps = std::max<size_t>(20000u, edge_table.edges.size() + 4u);
        for (size_t e_idx = 0u; e_idx < edge_table.edges.size(); ++e_idx) {
            if (edge_table.edges[e_idx].used != 0u) {
                continue;
            }
            edge_table.edges[e_idx].used = 1u;
            const int64_t start_key = edge_table.edges[e_idx].start_key;
            int64_t curr_key = edge_table.edges[e_idx].end_key;

            raw_loop.clear();
            raw_loop.push_back(edge_table.edges[e_idx].start_pt);
            size_t steps = 0u;
            while (curr_key != start_key && steps < max_steps) {
                const int32_t next_idx = edge_table.pop_unused(curr_key);
                if (next_idx < 0) {
                    break;
                }
                const auto& ne = edge_table.edges[static_cast<size_t>(next_idx)];
                raw_loop.push_back(ne.start_pt);
                curr_key = ne.end_key;
                ++steps;
            }
            if (curr_key != start_key || raw_loop.size() < 3u) {
                continue;
            }

            // ZERO Chaikin, ZERO DP simplification: preserve exact 120-deg hex vertices.
            const double area = signed_area_2d(raw_loop);
            if (std::abs(area) < 1.0) {
                continue;
            }
            const uint8_t kind = area >= 0.0
                ? static_cast<uint8_t>(TV_FOG_RING_REVEALED_HOLE)
                : static_cast<uint8_t>(TV_FOG_RING_ENCLOSED_FOG_ISLAND);

            unwrapped_geo.clear();
            unwrapped_geo.reserve(raw_loop.size());
            double min_unwrapped_lon = std::numeric_limits<double>::infinity();
            double max_unwrapped_lon = -std::numeric_limits<double>::infinity();
            for (const Vec2& pt : raw_loop) {
                const double lat = merc_m_to_lat(pt.y);
                const double lon = merc_m_to_lon(pt.x);
                min_unwrapped_lon = std::min(min_unwrapped_lon, lon);
                max_unwrapped_lon = std::max(max_unwrapped_lon, lon);
                unwrapped_geo.push_back(GeoPt{lat, lon});
            }
            emit_unwrapped_geo_ring(unwrapped_geo, min_unwrapped_lon, max_unwrapped_lon, kind);
        }
    }

    void trace_edge_table_sharp_into(
        std::vector<double>& dst_coords,
        std::vector<uint32_t>& dst_starts,
        std::vector<uint32_t>& dst_counts,
        std::vector<uint8_t>& dst_kinds
    ) {
        const size_t max_steps = std::max<size_t>(20000u, edge_table.edges.size() + 4u);
        for (size_t e_idx = 0u; e_idx < edge_table.edges.size(); ++e_idx) {
            if (edge_table.edges[e_idx].used != 0u) {
                continue;
            }
            edge_table.edges[e_idx].used = 1u;
            const int64_t start_key = edge_table.edges[e_idx].start_key;
            int64_t curr_key = edge_table.edges[e_idx].end_key;

            raw_loop.clear();
            raw_loop.push_back(edge_table.edges[e_idx].start_pt);
            size_t steps = 0u;
            while (curr_key != start_key && steps < max_steps) {
                const int32_t next_idx = edge_table.pop_unused(curr_key);
                if (next_idx < 0) {
                    break;
                }
                const auto& ne = edge_table.edges[static_cast<size_t>(next_idx)];
                raw_loop.push_back(ne.start_pt);
                curr_key = ne.end_key;
                ++steps;
            }
            if (curr_key != start_key || raw_loop.size() < 3u) {
                continue;
            }

            const double area = signed_area_2d(raw_loop);
            if (std::abs(area) < 1.0) {
                continue;
            }
            const uint8_t kind = area >= 0.0
                ? static_cast<uint8_t>(TV_FOG_RING_REVEALED_HOLE)
                : static_cast<uint8_t>(TV_FOG_RING_ENCLOSED_FOG_ISLAND);

            unwrapped_geo.clear();
            unwrapped_geo.reserve(raw_loop.size());
            double min_unwrapped_lon = std::numeric_limits<double>::infinity();
            double max_unwrapped_lon = -std::numeric_limits<double>::infinity();
            for (const Vec2& pt : raw_loop) {
                const double lat = merc_m_to_lat(pt.y);
                const double lon = merc_m_to_lon(pt.x);
                min_unwrapped_lon = std::min(min_unwrapped_lon, lon);
                max_unwrapped_lon = std::max(max_unwrapped_lon, lon);
                unwrapped_geo.push_back(GeoPt{lat, lon});
            }
            emit_unwrapped_geo_ring_into(
                unwrapped_geo,
                min_unwrapped_lon,
                max_unwrapped_lon,
                kind,
                dst_coords,
                dst_starts,
                dst_counts,
                dst_kinds
            );
        }
    }

    void process_cluster_amphitheater(
        const std::vector<GeoPt>& cluster,
        uint32_t lod,
        const ViewportCullBounds& vp,
        double b1_m,
        double b2_m
    ) {
        if (cluster.empty()) {
            return;
        }
        double min_lon = cluster[0u].lon;
        double max_lon = cluster[0u].lon;
        double max_abs_lat = 0.0;
        for (const auto& pt : cluster) {
            min_lon = std::min(min_lon, pt.lon);
            max_lon = std::max(max_lon, pt.lon);
            max_abs_lat = std::max(max_abs_lat, std::abs(pt.lat));
        }
        const bool straddles_antimeridian = (max_lon - min_lon) > 180.0;

        const int32_t world_cols = sharp_hex_world_cols_for_lod(lod);
        const double dx_col = kEarthCircumferenceMercMeters / static_cast<double>(world_cols);
        const double hex_radius = dx_col / kSqrt3;
        const double u_x = dx_col * 0.5;
        const double u_y = hex_radius * 0.5;
        const double row_step_y = 1.5 * hex_radius;
        const double inv_row_step = 1.0 / row_step_y;
        const double r_ground_0 = sharp_hex_ground_radius_for_lod(lod);

        int32_t min_q = std::numeric_limits<int32_t>::max();
        int32_t max_q = std::numeric_limits<int32_t>::min();
        int32_t min_r = std::numeric_limits<int32_t>::max();
        int32_t max_r = std::numeric_limits<int32_t>::min();

        sharp_cell_stamps.resize(cluster.size());
        for (size_t i = 0u; i < cluster.size(); ++i) {
            const auto& c = cluster[i];
            const double lon_unwrapped = (straddles_antimeridian && c.lon < 0.0) ? (c.lon + 360.0) : c.lon;
            const double px = lon_to_merc_m(lon_unwrapped);
            const double py = lat_to_merc_m(c.lat);
            int32_t q0 = 0;
            int32_t r0 = 0;
            pixel_to_axial_hex(px, py, hex_radius, q0, r0);

            const double clamped_lat = std::clamp(c.lat, -82.0, 82.0);
            const double cos_lat = std::cos(clamped_lat * kDegToRad);
            const double r_merc = r_ground_0 / cos_lat;
            const int32_t k_hex = std::clamp(
                static_cast<int32_t>(std::floor((r_merc + hex_radius) * inv_row_step)),
                0,
                8
            );
            sharp_cell_stamps[i] = SharpCellStamp{px, py, r_merc * r_merc, q0, r0, k_hex};
            min_q = std::min(min_q, q0 - k_hex);
            max_q = std::max(max_q, q0 + k_hex);
            min_r = std::min(min_r, r0 - k_hex);
            max_r = std::max(max_r, r0 + k_hex);
        }

        // INVARIANT: positive inset always expands >= 1 hex ring (dx_col * (1 + 1e-6)), avoiding RES8 0-ring collapse at |lat| < 49.25 deg.
        auto compute_dilate_merc = [dx_col](double b_m, double cos_lat) noexcept -> double {
            return (b_m > 0.0) ? std::max(dx_col * (1.0 + 1e-6), b_m / cos_lat + 0.80 * dx_col) : 0.0;
        };
        const double min_cos_lat = std::cos(std::min(max_abs_lat + 0.02, 82.0) * kDegToRad);
        const double r2_max_merc = compute_dilate_merc(b2_m, min_cos_lat);
        const int32_t k_dilate_max = (b2_m > 0.0)
            ? std::max<int32_t>(1, static_cast<int32_t>(std::ceil((r2_max_merc + hex_radius) * inv_row_step)))
            : 0;
        const int32_t pad = k_dilate_max + 2;
        const int64_t span_q = static_cast<int64_t>(max_q) - static_cast<int64_t>(min_q) + 1 + 2 * static_cast<int64_t>(pad);
        const int64_t span_r = static_cast<int64_t>(max_r) - static_cast<int64_t>(min_r) + 1 + 2 * static_cast<int64_t>(pad);
        const bool use_dense_grid = (span_q > 0 && span_r > 0 && span_q * span_r <= 2097152);
        const uint32_t facet_limit = max_facets == 0u ? kDefaultMaxFacets : max_facets;

        auto emit_hex_edge = [&](int32_t q, int32_t r, int e) {
            const int32_t cx = 2 * q + r;
            const int32_t cy = 3 * r;
            const int32_t v0x = cx + kHexVertDx[e];
            const int32_t v0y = cy + kHexVertDy[e];
            const int32_t next_e = (e == 5) ? 0 : (e + 1);
            const int32_t v1x = cx + kHexVertDx[next_e];
            const int32_t v1y = cy + kHexVertDy[next_e];
            edge_table.add_edge(
                pack_grid_key(v0x, v0y),
                pack_grid_key(v1x, v1y),
                Vec2{static_cast<double>(v0x) * u_x, static_cast<double>(v0y) * u_y},
                Vec2{static_cast<double>(v1x) * u_x, static_cast<double>(v1y) * u_y}
            );
        };

        if (use_dense_grid) {
            const auto stride_q = static_cast<size_t>(span_q);
            const size_t grid_sz = stride_q * static_cast<size_t>(span_r);
            // Bitmask per hex: 0x01 = H_0 (explored), 0x02 = H_1 (dilated macro), 0x04 = H_2 (dilated upper).
            // INVARIANT: H_0 <= H_1 <= H_2 => M_collar = H_1 \ H_0 is strictly disjoint from M_1 = U \ H_1.
            dense_hex_grid.assign(grid_sz, 0u);
            const int32_t q_base = min_q - pad;
            const int32_t r_base = min_r - pad;

            sharp_hex_qs.clear();
            sharp_hex_rs.clear();
            sharp_hex_qs.reserve(std::min<size_t>(grid_sz, cluster.size() * 8u + 32u));
            sharp_hex_rs.reserve(std::min<size_t>(grid_sz, cluster.size() * 8u + 32u));

            for (const auto& st : sharp_cell_stamps) {
                for (int32_t dq = -st.k_hex; dq <= st.k_hex; ++dq) {
                    const int32_t dr_lo = std::max(-st.k_hex, -st.k_hex - dq);
                    const int32_t dr_hi = std::min(st.k_hex, st.k_hex - dq);
                    const int32_t q = st.q0 + dq;
                    const size_t col_off = static_cast<size_t>(q - q_base);
                    for (int32_t dr = dr_lo; dr <= dr_hi; ++dr) {
                        const int32_t r = st.r0 + dr;
                        const size_t idx = static_cast<size_t>(r - r_base) * stride_q + col_off;
                        if (dense_hex_grid[idx] != 0u) {
                            continue;
                        }
                        if (dq != 0 || dr != 0) {
                            const double hx = dx_col * (static_cast<double>(q) + 0.5 * static_cast<double>(r));
                            const double hy = row_step_y * static_cast<double>(r);
                            const double ddx = hx - st.px;
                            const double ddy = hy - st.py;
                            if (ddx * ddx + ddy * ddy > st.r_merc_sq) {
                                continue;
                            }
                        }
                        dense_hex_grid[idx] = 0x07u;
                        sharp_hex_qs.push_back(q);
                        sharp_hex_rs.push_back(r);
                    }
                }
            }

            // 1. Extract M_0 boundary, interior shared-edge facets, and perimeter hexes dH_0.
            amph_b0_qs.clear();
            amph_b0_rs.clear();
            const size_t h0_count = sharp_hex_qs.size();
            edge_table.reset(h0_count + 64u);
            for (size_t i = 0u; i < h0_count; ++i) {
                const int32_t q = sharp_hex_qs[i];
                const int32_t r = sharp_hex_rs[i];
                const size_t row_off = static_cast<size_t>(r - r_base) * stride_q;
                const size_t col_off = static_cast<size_t>(q - q_base);
                bool is_boundary = false;
                for (int e = 0; e < 6; ++e) {
                    const size_t nb_idx =
                        static_cast<size_t>(static_cast<ptrdiff_t>(row_off) + static_cast<ptrdiff_t>(kHexNbDr[e]) * static_cast<ptrdiff_t>(stride_q)) +
                        static_cast<size_t>(static_cast<ptrdiff_t>(col_off) + static_cast<ptrdiff_t>(kHexNbDq[e]));
                    if ((dense_hex_grid[nb_idx] & 0x01u) == 0u) {
                        is_boundary = true;
                        emit_hex_edge(q, r, e);
                    } else if ((e == 0 || e == 1 || e == 5) &&
                               (out_facet_segments.size() / 4u < static_cast<size_t>(facet_limit))) {
                        const int32_t cx = 2 * q + r;
                        const int32_t cy = 3 * r;
                        const int32_t v0x = cx + kHexVertDx[e];
                        const int32_t v0y = cy + kHexVertDy[e];
                        const int32_t next_e = (e == 5) ? 0 : (e + 1);
                        const int32_t v1x = cx + kHexVertDx[next_e];
                        const int32_t v1y = cy + kHexVertDy[next_e];
                        const double lat0 = merc_m_to_lat(static_cast<double>(v0y) * u_y);
                        const double lon0 = merc_m_to_lon(static_cast<double>(v0x) * u_x);
                        const double lat1 = merc_m_to_lat(static_cast<double>(v1y) * u_y);
                        const double lon1 = merc_m_to_lon(static_cast<double>(v1x) * u_x);
                        append_facet_segment(lat0, lon0, lat1, lon1, vp);
                    }
                }
                if (is_boundary) {
                    amph_b0_qs.push_back(q);
                    amph_b0_rs.push_back(r);
                }
            }
            trace_edge_table_sharp_into(out_coords_lat_lon, out_ring_starts, out_ring_counts, out_ring_kinds);

            // 2. Dilate ONLY perimeter hexes dH_0 outward into H_1 (bit 0x02) and H_2 (bit 0x04).
            amph_collar_qs.clear();
            amph_collar_rs.clear();
            amph_h2_extra_qs.clear();
            amph_h2_extra_rs.clear();
            if (b1_m > 0.0 || b2_m > 0.0) {
                const size_t b0_count = amph_b0_qs.size();
                if (k_dilate_max <= 8) {
                    for (size_t i = 0u; i < b0_count; ++i) {
                        const int32_t bq = amph_b0_qs[i];
                        const int32_t br = amph_b0_rs[i];
                        const double by_m = row_step_y * static_cast<double>(br);
                        const double lat_b = std::clamp(merc_m_to_lat(by_m), -82.0, 82.0);
                        const double cos_b = std::cos(lat_b * kDegToRad);
                        const double r1_merc = compute_dilate_merc(b1_m, cos_b);
                        const double r2_merc = compute_dilate_merc(b2_m, cos_b);
                        const double r1_sq = r1_merc * r1_merc;
                        const double r2_sq = r2_merc * r2_merc;
                        const int32_t k2 = std::min(
                            k_dilate_max,
                            std::max<int32_t>(1, static_cast<int32_t>(std::ceil((r2_merc + hex_radius) * inv_row_step)))
                        );

                        for (int32_t dq = -k2; dq <= k2; ++dq) {
                            const int32_t dr_lo = std::max(-k2, -k2 - dq);
                            const int32_t dr_hi = std::min(k2, k2 - dq);
                            const int32_t q = bq + dq;
                            const size_t col_off = static_cast<size_t>(q - q_base);
                            for (int32_t dr = dr_lo; dr <= dr_hi; ++dr) {
                                const int32_t r = br + dr;
                                const size_t idx = static_cast<size_t>(r - r_base) * stride_q + col_off;
                                const uint8_t cur = dense_hex_grid[idx];
                                if ((cur & 0x02u) != 0u) {
                                    continue;
                                }
                                const double ddx = dx_col * (static_cast<double>(dq) + 0.5 * static_cast<double>(dr));
                                const double ddy = row_step_y * static_cast<double>(dr);
                                const double d2 = ddx * ddx + ddy * ddy;
                                if (d2 > r2_sq || (!privacy_circles.empty() && masked_lattice_hex(q, r, dx_col, hex_radius))) {
                                    continue;
                                }
                                if (b1_m > 0.0 && d2 <= r1_sq) {
                                    dense_hex_grid[idx] = static_cast<uint8_t>(cur | 0x06u);
                                    amph_collar_qs.push_back(q);
                                    amph_collar_rs.push_back(r);
                                } else if ((cur & 0x04u) == 0u) {
                                    dense_hex_grid[idx] = static_cast<uint8_t>(cur | 0x04u);
                                    amph_h2_extra_qs.push_back(q);
                                    amph_h2_extra_rs.push_back(r);
                                }
                            }
                        }
                    }
                } else {
                    // Exact multi-source Euclidean relaxation BFS on hex lattice (O(grid_sz), no ring cap).
                    std::vector<double> b0_r1_sq(b0_count, 0.0);
                    std::vector<double> b0_r2_sq(b0_count, 0.0);
                    for (size_t i = 0u; i < b0_count; ++i) {
                        const double by_m = row_step_y * static_cast<double>(amph_b0_rs[i]);
                        const double lat_b = std::clamp(merc_m_to_lat(by_m), -82.0, 82.0);
                        const double cos_b = std::cos(lat_b * kDegToRad);
                        const double r1_merc = compute_dilate_merc(b1_m, cos_b);
                        const double r2_merc = compute_dilate_merc(b2_m, cos_b);
                        b0_r1_sq[i] = r1_merc * r1_merc;
                        b0_r2_sq[i] = r2_merc * r2_merc;
                    }

                    std::vector<float> best_norm_r2(grid_sz, std::numeric_limits<float>::infinity());
                    for (size_t i = 0u; i < h0_count; ++i) {
                        const size_t idx =
                            static_cast<size_t>(sharp_hex_rs[i] - r_base) * stride_q +
                            static_cast<size_t>(sharp_hex_qs[i] - q_base);
                        best_norm_r2[idx] = 0.0f;
                    }

                    struct BfsNode {
                        int32_t q;
                        int32_t r;
                        uint32_t src_idx;
                    };
                    std::vector<BfsNode> bfs_queue;
                    bfs_queue.reserve(std::min<size_t>(grid_sz, b0_count * 16u + 64u));
                    for (size_t i = 0u; i < b0_count; ++i) {
                        bfs_queue.push_back(BfsNode{amph_b0_qs[i], amph_b0_rs[i], static_cast<uint32_t>(i)});
                    }

                    const int32_t q_min_in = q_base + 1;
                    const int32_t q_max_in = q_base + static_cast<int32_t>(span_q) - 2;
                    const int32_t r_min_in = r_base + 1;
                    const int32_t r_max_in = r_base + static_cast<int32_t>(span_r) - 2;
                    size_t q_head = 0u;
                    while (q_head < bfs_queue.size()) {
                        const BfsNode node = bfs_queue[q_head++];
                        const uint32_t si = node.src_idx;
                        const int32_t bq = amph_b0_qs[si];
                        const int32_t br = amph_b0_rs[si];
                        const double r1_sq = b0_r1_sq[si];
                        const double r2_sq = b0_r2_sq[si];
                        const double inv_r2_sq = (r2_sq > 0.0) ? (1.0 / r2_sq) : 0.0;
                        for (int e = 0; e < 6; ++e) {
                            const int32_t nq = node.q + kHexNbDq[e];
                            const int32_t nr = node.r + kHexNbDr[e];
                            if (nq < q_min_in || nq > q_max_in || nr < r_min_in || nr > r_max_in) {
                                continue;
                            }
                            const size_t nb_idx =
                                static_cast<size_t>(nr - r_base) * stride_q +
                                static_cast<size_t>(nq - q_base);
                            const int32_t dq = nq - bq;
                            const int32_t dr = nr - br;
                            const double ddx = dx_col * (static_cast<double>(dq) + 0.5 * static_cast<double>(dr));
                            const double ddy = row_step_y * static_cast<double>(dr);
                            const double d2 = ddx * ddx + ddy * ddy;
                            if (d2 > r2_sq) {
                                continue;
                            }
                            const float norm_r2 = static_cast<float>(d2 * inv_r2_sq);
                            if (norm_r2 + 1e-6f < best_norm_r2[nb_idx]) {
                                best_norm_r2[nb_idx] = norm_r2;
                                bfs_queue.push_back(BfsNode{nq, nr, si});
                                if (!privacy_circles.empty() && masked_lattice_hex(nq, nr, dx_col, hex_radius)) continue;
                                const uint8_t cur = dense_hex_grid[nb_idx];
                                if (b1_m > 0.0 && d2 <= r1_sq) {
                                    if ((cur & 0x02u) == 0u) {
                                        dense_hex_grid[nb_idx] = static_cast<uint8_t>(cur | 0x06u);
                                        amph_collar_qs.push_back(nq);
                                        amph_collar_rs.push_back(nr);
                                    }
                                } else if ((cur & 0x04u) == 0u) {
                                    dense_hex_grid[nb_idx] = static_cast<uint8_t>(cur | 0x04u);
                                    amph_h2_extra_qs.push_back(nq);
                                    amph_h2_extra_rs.push_back(nr);
                                }
                            }
                        }
                    }
                }
            }

            // 3. Extract M_collar = H_1 \ H_0 (bit 0x02 set, bit 0x01 clear).
            if (!amph_collar_qs.empty()) {
                edge_table.reset(amph_collar_qs.size() + 64u);
                for (size_t i = 0u; i < amph_collar_qs.size(); ++i) {
                    const int32_t q = amph_collar_qs[i];
                    const int32_t r = amph_collar_rs[i];
                    const size_t row_off = static_cast<size_t>(r - r_base) * stride_q;
                    const size_t col_off = static_cast<size_t>(q - q_base);
                    for (int e = 0; e < 6; ++e) {
                        const size_t nb_idx =
                            static_cast<size_t>(static_cast<ptrdiff_t>(row_off) + static_cast<ptrdiff_t>(kHexNbDr[e]) * static_cast<ptrdiff_t>(stride_q)) +
                            static_cast<size_t>(static_cast<ptrdiff_t>(col_off) + static_cast<ptrdiff_t>(kHexNbDq[e]));
                        if ((dense_hex_grid[nb_idx] & 0x03u) != 0x02u) {
                            emit_hex_edge(q, r, e);
                        }
                    }
                }
                trace_edge_table_sharp_into(
                    collar_arena.coords_lat_lon,
                    collar_arena.ring_starts,
                    collar_arena.ring_counts,
                    collar_arena.ring_kinds
                );
            }

            // 4. Extract M_1 = U \ H_1 (boundary of bit 0x02; only dH_0 U collar hexes can touch outside H_1).
            edge_table.reset(amph_b0_qs.size() + amph_collar_qs.size() + 64u);
            auto emit_mask_edges_dense = [&](const std::vector<int32_t>& qs,
                                             const std::vector<int32_t>& rs,
                                             uint8_t bit_mask,
                                             uint8_t skip_if_set) {
                for (size_t i = 0u; i < qs.size(); ++i) {
                    const int32_t q = qs[i];
                    const int32_t r = rs[i];
                    const size_t row_off = static_cast<size_t>(r - r_base) * stride_q;
                    const size_t col_off = static_cast<size_t>(q - q_base);
                    if (skip_if_set != 0u && (dense_hex_grid[row_off + col_off] & skip_if_set) != 0u) {
                        continue;
                    }
                    for (int e = 0; e < 6; ++e) {
                        const size_t nb_idx =
                            static_cast<size_t>(static_cast<ptrdiff_t>(row_off) + static_cast<ptrdiff_t>(kHexNbDr[e]) * static_cast<ptrdiff_t>(stride_q)) +
                            static_cast<size_t>(static_cast<ptrdiff_t>(col_off) + static_cast<ptrdiff_t>(kHexNbDq[e]));
                        if ((dense_hex_grid[nb_idx] & bit_mask) == 0u) {
                            emit_hex_edge(q, r, e);
                        }
                    }
                }
            };
            emit_mask_edges_dense(amph_b0_qs, amph_b0_rs, 0x02u, 0u);
            emit_mask_edges_dense(amph_collar_qs, amph_collar_rs, 0x02u, 0u);
            trace_edge_table_sharp_into(
                macro_arena.coords_lat_lon,
                macro_arena.ring_starts,
                macro_arena.ring_counts,
                macro_arena.ring_kinds
            );

            // 5. Extract M_2 = U \ H_2 (boundary of bit 0x04; skip promoted hexes in amph_h2_extra).
            edge_table.reset(amph_b0_qs.size() + amph_collar_qs.size() + amph_h2_extra_qs.size() + 64u);
            emit_mask_edges_dense(amph_b0_qs, amph_b0_rs, 0x04u, 0u);
            emit_mask_edges_dense(amph_collar_qs, amph_collar_rs, 0x04u, 0u);
            emit_mask_edges_dense(amph_h2_extra_qs, amph_h2_extra_rs, 0x04u, 0x02u);
            trace_edge_table_sharp_into(
                upper_arena.coords_lat_lon,
                upper_arena.ring_starts,
                upper_arena.ring_counts,
                upper_arena.ring_kinds
            );
        } else {
            // Sparse fallback for ultra-wide clusters spanning > 2M lattice cells.
            occupied_hexes.reset(cluster.size() * 4u + 32u);
            for (const auto& st : sharp_cell_stamps) {
                for (int32_t dq = -st.k_hex; dq <= st.k_hex; ++dq) {
                    const int32_t dr_lo = std::max(-st.k_hex, -st.k_hex - dq);
                    const int32_t dr_hi = std::min(st.k_hex, st.k_hex - dq);
                    const int32_t q = st.q0 + dq;
                    for (int32_t dr = dr_lo; dr <= dr_hi; ++dr) {
                        const int32_t r = st.r0 + dr;
                        if (dq != 0 || dr != 0) {
                            const double hx = dx_col * (static_cast<double>(q) + 0.5 * static_cast<double>(r));
                            const double hy = row_step_y * static_cast<double>(r);
                            const double ddx = hx - st.px;
                            const double ddy = hy - st.py;
                            if (ddx * ddx + ddy * ddy > st.r_merc_sq) {
                                continue;
                            }
                        }
                        occupied_hexes.insert(pack_grid_key(q, r));
                    }
                }
            }

            amph_b0_qs.clear();
            amph_b0_rs.clear();
            edge_table.reset(occupied_hexes.items.size() + 64u);
            for (int64_t hkey : occupied_hexes.items) {
                int32_t q = 0;
                int32_t r = 0;
                unpack_grid_key(hkey, q, r);
                bool is_boundary = false;
                for (int e = 0; e < 6; ++e) {
                    const int64_t nb_key = pack_grid_key(q + kHexNbDq[e], r + kHexNbDr[e]);
                    if (!occupied_hexes.contains(nb_key)) {
                        is_boundary = true;
                        emit_hex_edge(q, r, e);
                    } else if ((e == 0 || e == 1 || e == 5) &&
                               (out_facet_segments.size() / 4u < static_cast<size_t>(facet_limit))) {
                        const int32_t cx = 2 * q + r;
                        const int32_t cy = 3 * r;
                        const int32_t v0x = cx + kHexVertDx[e];
                        const int32_t v0y = cy + kHexVertDy[e];
                        const int32_t next_e = (e == 5) ? 0 : (e + 1);
                        const int32_t v1x = cx + kHexVertDx[next_e];
                        const int32_t v1y = cy + kHexVertDy[next_e];
                        append_facet_segment(
                            merc_m_to_lat(static_cast<double>(v0y) * u_y),
                            merc_m_to_lon(static_cast<double>(v0x) * u_x),
                            merc_m_to_lat(static_cast<double>(v1y) * u_y),
                            merc_m_to_lon(static_cast<double>(v1x) * u_x),
                            vp
                        );
                    }
                }
                if (is_boundary) {
                    amph_b0_qs.push_back(q);
                    amph_b0_rs.push_back(r);
                }
            }
            trace_edge_table_sharp_into(out_coords_lat_lon, out_ring_starts, out_ring_counts, out_ring_kinds);

            occupied_hexes_m1.reset(occupied_hexes.items.size() * 2u + 64u);
            occupied_hexes_m2.reset(occupied_hexes.items.size() * 2u + 64u);
            for (int64_t hkey : occupied_hexes.items) {
                occupied_hexes_m1.insert(hkey);
                occupied_hexes_m2.insert(hkey);
            }
            if (b1_m > 0.0 || b2_m > 0.0) {
                for (size_t i = 0u; i < amph_b0_qs.size(); ++i) {
                    const int32_t bq = amph_b0_qs[i];
                    const int32_t br = amph_b0_rs[i];
                    const double by_m = row_step_y * static_cast<double>(br);
                    const double lat_b = std::clamp(merc_m_to_lat(by_m), -82.0, 82.0);
                    const double cos_b = std::cos(lat_b * kDegToRad);
                    const double r1_merc = compute_dilate_merc(b1_m, cos_b);
                    const double r2_merc = compute_dilate_merc(b2_m, cos_b);
                    const double r1_sq = r1_merc * r1_merc;
                    const double r2_sq = r2_merc * r2_merc;
                    const int32_t k2 = std::max<int32_t>(
                        1,
                        static_cast<int32_t>(std::ceil((r2_merc + hex_radius) * inv_row_step))
                    );
                    for (int32_t dq = -k2; dq <= k2; ++dq) {
                        const int32_t dr_lo = std::max(-k2, -k2 - dq);
                        const int32_t dr_hi = std::min(k2, k2 - dq);
                        const int32_t q = bq + dq;
                        for (int32_t dr = dr_lo; dr <= dr_hi; ++dr) {
                            const int32_t r = br + dr;
                            const double ddx = dx_col * (static_cast<double>(dq) + 0.5 * static_cast<double>(dr));
                            const double ddy = row_step_y * static_cast<double>(dr);
                            const double d2 = ddx * ddx + ddy * ddy;
                            if (d2 > r2_sq) {
                                continue;
                            }
                            if (!privacy_circles.empty() && masked_lattice_hex(q, r, dx_col, hex_radius)) continue;
                            const int64_t hk = pack_grid_key(q, r);
                            occupied_hexes_m2.insert(hk);
                            if (b1_m > 0.0 && d2 <= r1_sq) {
                                occupied_hexes_m1.insert(hk);
                            }
                        }
                    }
                }
            }

            // Collar = M1 \ H0
            edge_table.reset(occupied_hexes_m1.items.size() + 64u);
            for (int64_t hk : occupied_hexes_m1.items) {
                if (occupied_hexes.contains(hk)) {
                    continue;
                }
                int32_t q = 0;
                int32_t r = 0;
                unpack_grid_key(hk, q, r);
                for (int e = 0; e < 6; ++e) {
                    const int64_t nbk = pack_grid_key(q + kHexNbDq[e], r + kHexNbDr[e]);
                    if (!occupied_hexes_m1.contains(nbk) || occupied_hexes.contains(nbk)) {
                        emit_hex_edge(q, r, e);
                    }
                }
            }
            trace_edge_table_sharp_into(
                collar_arena.coords_lat_lon,
                collar_arena.ring_starts,
                collar_arena.ring_counts,
                collar_arena.ring_kinds
            );

            // M1
            edge_table.reset(occupied_hexes_m1.items.size() + 64u);
            for (int64_t hk : occupied_hexes_m1.items) {
                int32_t q = 0;
                int32_t r = 0;
                unpack_grid_key(hk, q, r);
                for (int e = 0; e < 6; ++e) {
                    if (!occupied_hexes_m1.contains(pack_grid_key(q + kHexNbDq[e], r + kHexNbDr[e]))) {
                        emit_hex_edge(q, r, e);
                    }
                }
            }
            trace_edge_table_sharp_into(
                macro_arena.coords_lat_lon,
                macro_arena.ring_starts,
                macro_arena.ring_counts,
                macro_arena.ring_kinds
            );

            // M2
            edge_table.reset(occupied_hexes_m2.items.size() + 64u);
            for (int64_t hk : occupied_hexes_m2.items) {
                int32_t q = 0;
                int32_t r = 0;
                unpack_grid_key(hk, q, r);
                for (int e = 0; e < 6; ++e) {
                    if (!occupied_hexes_m2.contains(pack_grid_key(q + kHexNbDq[e], r + kHexNbDr[e]))) {
                        emit_hex_edge(q, r, e);
                    }
                }
            }
            trace_edge_table_sharp_into(
                upper_arena.coords_lat_lon,
                upper_arena.ring_starts,
                upper_arena.ring_counts,
                upper_arena.ring_kinds
            );
        }
    }

    void cluster_and_extract_amphitheater(
        const LodParams& params,
        uint32_t lod,
        const ViewportCullBounds& vp,
        double b1_m,
        double b2_m
    ) {
        filter_stamps(lod, true);
        const size_t n = active_points.size();
        if (n == 0u) {
            return;
        }
        if (n == 1u) {
            cluster_pts.assign(1u, active_points[0u]);
            process_cluster_amphitheater(cluster_pts, lod, vp, b1_m, b2_m);
            return;
        }

        cluster_table.reset(n);
        pt_bx.resize(n);
        pt_by.resize(n);
        const double inv_lat = 1.0 / params.cluster_bucket_lat;
        const double inv_lon = 1.0 / params.cluster_bucket_lon;
        const auto lon_bucket_wrap = static_cast<int32_t>(std::llround(360.0 * inv_lon));
        // Reach covers 2 * (r_ground_0 + b2_m + hex_step) so clusters whose dilated M_2 disks
        // can touch are always merged into the same bitmask grid (0 overlap between clusters).
        const double metric_reach_m = 2.0 * (params.radius_m + b2_m + params.step_m * 3.0);

        for (size_t i = 0u; i < n; ++i) {
            int32_t bx = static_cast<int32_t>(std::floor((active_points[i].lon + 180.0) * inv_lon));
            if (lon_bucket_wrap > 0) {
                bx %= lon_bucket_wrap;
                if (bx < 0) {
                    bx += lon_bucket_wrap;
                }
            }
            const auto by = static_cast<int32_t>(std::floor(active_points[i].lat * inv_lat));
            pt_bx[i] = bx;
            pt_by[i] = by;
            cluster_table.insert(pack_grid_key(bx, by), static_cast<int32_t>(i));
        }

        cluster_visited.assign(n, 0u);
        cluster_queue.resize(n);

        for (size_t start = 0u; start < n; ++start) {
            if (cluster_visited[start] != 0u) {
                continue;
            }
            size_t head = 0u;
            size_t tail = 0u;
            cluster_queue[tail++] = static_cast<int32_t>(start);
            cluster_visited[start] = 1u;
            cluster_pts.clear();

            int32_t cached_by = std::numeric_limits<int32_t>::min();
            int32_t cached_dx_radius = 1;
            const auto dy_radius = std::max<int32_t>(
                1,
                static_cast<int32_t>(std::ceil((metric_reach_m / kMetersPerDegLat) * inv_lat))
            );
            while (head < tail) {
                const auto idx = static_cast<size_t>(cluster_queue[head++]);
                cluster_pts.push_back(active_points[idx]);
                const int32_t bx = pt_bx[idx];
                const int32_t by = pt_by[idx];
                if (by != cached_by) {
                    cached_by = by;
                    const double cos_lat = std::max(0.05, std::cos(active_points[idx].lat * kDegToRad));
                    const double reach_lon_deg = metric_reach_m / (kMetersPerDegLat * cos_lat);
                    cached_dx_radius = std::max<int32_t>(
                        1,
                        static_cast<int32_t>(std::ceil(reach_lon_deg * inv_lon))
                    );
                    if (lon_bucket_wrap > 0 && cached_dx_radius > lon_bucket_wrap / 2) {
                        cached_dx_radius = lon_bucket_wrap / 2;
                    }
                }
                const int32_t dx_radius = cached_dx_radius;
                for (int32_t dy = -dy_radius; dy <= dy_radius; ++dy) {
                    for (int32_t dx = -dx_radius; dx <= dx_radius; ++dx) {
                        int32_t nbx = bx + dx;
                        if (lon_bucket_wrap > 0) {
                            nbx %= lon_bucket_wrap;
                            if (nbx < 0) {
                                nbx += lon_bucket_wrap;
                            }
                        }
                        int32_t curr = cluster_table.take_head(pack_grid_key(nbx, by + dy));
                        while (curr >= 0) {
                            const auto u = static_cast<size_t>(curr);
                            if (cluster_visited[u] == 0u) {
                                cluster_visited[u] = 1u;
                                cluster_queue[tail++] = curr;
                            }
                            curr = cluster_table.next_point[u];
                        }
                    }
                }
            }
            process_cluster_amphitheater(cluster_pts, lod, vp, b1_m, b2_m);
        }
    }

    void cluster_and_extract(
        const LodParams& params,
        uint32_t lod,
        const ViewportCullBounds& vp
    ) {
        filter_stamps(lod, style == TV_FOG_UNION_STYLE_SHARP_HEX);
        const size_t n = active_points.size();
        if (n == 0u) {
            return;
        }
        auto run_cluster = [&](const std::vector<GeoPt>& c_pts) {
            if (style == static_cast<uint32_t>(TV_FOG_UNION_STYLE_SHARP_HEX)) {
                process_cluster_sharp_hex(c_pts, lod, vp);
            } else {
                process_cluster(c_pts, params);
            }
        };

        if (n == 1u) {
            cluster_pts.assign(1u, active_points[0u]);
            run_cluster(cluster_pts);
            return;
        }

        cluster_table.reset(n);
        pt_bx.resize(n);
        pt_by.resize(n);
        const double inv_lat = 1.0 / params.cluster_bucket_lat;
        const double inv_lon = 1.0 / params.cluster_bucket_lon;
        const auto lon_bucket_wrap = static_cast<int32_t>(std::llround(360.0 * inv_lon));
        const double metric_reach_m = 2.0 * (params.radius_m + params.step_m * 1.5);

        for (size_t i = 0u; i < n; ++i) {
            int32_t bx = static_cast<int32_t>(std::floor((active_points[i].lon + 180.0) * inv_lon));
            if (lon_bucket_wrap > 0) {
                bx %= lon_bucket_wrap;
                if (bx < 0) {
                    bx += lon_bucket_wrap;
                }
            }
            const auto by = static_cast<int32_t>(std::floor(active_points[i].lat * inv_lat));
            pt_bx[i] = bx;
            pt_by[i] = by;
            cluster_table.insert(pack_grid_key(bx, by), static_cast<int32_t>(i));
        }

        cluster_visited.assign(n, 0u);
        cluster_queue.resize(n);

        for (size_t start = 0u; start < n; ++start) {
            if (cluster_visited[start] != 0u) {
                continue;
            }
            size_t head = 0u;
            size_t tail = 0u;
            cluster_queue[tail++] = static_cast<int32_t>(start);
            cluster_visited[start] = 1u;
            cluster_pts.clear();

            int32_t cached_by = std::numeric_limits<int32_t>::min();
            int32_t cached_dx_radius = 1;
            while (head < tail) {
                const auto idx = static_cast<size_t>(cluster_queue[head++]);
                cluster_pts.push_back(active_points[idx]);
                const int32_t bx = pt_bx[idx];
                const int32_t by = pt_by[idx];
                if (by != cached_by) {
                    cached_by = by;
                    const double cos_lat = std::max(0.05, std::cos(active_points[idx].lat * kDegToRad));
                    const double reach_lon_deg = metric_reach_m / (kMetersPerDegLat * cos_lat);
                    cached_dx_radius = std::max<int32_t>(
                        1,
                        static_cast<int32_t>(std::ceil(reach_lon_deg * inv_lon))
                    );
                    if (lon_bucket_wrap > 0 && cached_dx_radius > lon_bucket_wrap / 2) {
                        cached_dx_radius = lon_bucket_wrap / 2;
                    }
                }
                const int32_t dx_radius = cached_dx_radius;
                for (int32_t dy = -1; dy <= 1; ++dy) {
                    for (int32_t dx = -dx_radius; dx <= dx_radius; ++dx) {
                        int32_t nbx = bx + dx;
                        if (lon_bucket_wrap > 0) {
                            nbx %= lon_bucket_wrap;
                            if (nbx < 0) {
                                nbx += lon_bucket_wrap;
                            }
                        }
                        int32_t curr = cluster_table.take_head(pack_grid_key(nbx, by + dy));
                        while (curr >= 0) {
                            const auto u = static_cast<size_t>(curr);
                            if (cluster_visited[u] == 0u) {
                                cluster_visited[u] = 1u;
                                cluster_queue[tail++] = curr;
                            }
                            curr = cluster_table.next_point[u];
                        }
                    }
                }
            }
            run_cluster(cluster_pts);
        }
    }

    static bool point_in_ring_buf(
        const std::vector<double>& coords,
        double px_lon,
        double py_lat,
        uint32_t start,
        uint32_t count
    ) noexcept {
        bool inside = false;
        for (uint32_t k = 0u; k + 1u < count; ++k) {
            const double y1 = coords[static_cast<size_t>(start + k) * 2u];
            const double x1 = coords[static_cast<size_t>(start + k) * 2u + 1u];
            const double y2 = coords[static_cast<size_t>(start + k + 1u) * 2u];
            const double x2 = coords[static_cast<size_t>(start + k + 1u) * 2u + 1u];
            if ((y1 > py_lat) != (y2 > py_lat)) {
                const double x_int = x1 + (py_lat - y1) * (x2 - x1) / (y2 - y1);
                if (px_lon < x_int) {
                    inside = !inside;
                }
            }
        }
        return inside;
    }

    static void append_ring_geojson_coords_buf(
        std::string& dst,
        const std::vector<double>& coords,
        uint32_t start_pair,
        uint32_t count_pairs,
        bool reverse
    ) {
        dst.push_back('[');
        for (uint32_t k = 0u; k < count_pairs; ++k) {
            if (k > 0u) {
                dst.push_back(',');
            }
            const uint32_t idx = reverse
                ? (start_pair + (count_pairs - 1u - k))
                : (start_pair + k);
            const double lat = coords[static_cast<size_t>(idx) * 2u];
            const double lon = coords[static_cast<size_t>(idx) * 2u + 1u];
            dst.push_back('[');
            append_fixed6(dst, lon);
            dst.push_back(',');
            append_fixed6(dst, lat);
            dst.push_back(']');
        }
        dst.push_back(']');
    }

    static void pick_interior_sample_point(
        const std::vector<double>& coords,
        uint32_t start,
        uint32_t count,
        double& out_lat,
        double& out_lon
    ) noexcept {
        out_lat = coords[static_cast<size_t>(start) * 2u];
        out_lon = coords[static_cast<size_t>(start) * 2u + 1u];
        for (uint32_t k = 0u; k + 1u < count; ++k) {
            const double la = coords[static_cast<size_t>(start + k) * 2u];
            const double lo = coords[static_cast<size_t>(start + k) * 2u + 1u];
            if (std::abs(lo) < 179.9999) {
                out_lat = la;
                out_lon = lo;
                return;
            }
        }
    }

    void format_world_mask_geojson_from(
        const std::vector<double>& coords,
        const std::vector<uint32_t>& starts,
        const std::vector<uint32_t>& counts,
        const std::vector<uint8_t>& kinds,
        std::string& dst
    ) {
        dst.clear();
        const size_t approx_bytes = coords.size() * 12u + 256u;
        if (dst.capacity() < approx_bytes) {
            dst.reserve(approx_bytes);
        }

        const size_t ring_count = starts.size();
        ring_min_lat.resize(ring_count);
        ring_max_lat.resize(ring_count);
        ring_min_lon.resize(ring_count);
        ring_max_lon.resize(ring_count);
        ring_abs_area.resize(ring_count);
        ring_parent.assign(ring_count, -1);

        for (size_t r = 0u; r < ring_count; ++r) {
            const uint32_t start = starts[r];
            const uint32_t count = counts[r];
            double min_la = 90.0;
            double max_la = -90.0;
            double min_lo = 180.0;
            double max_lo = -180.0;
            double area2 = 0.0;
            for (uint32_t k = 0u; k + 1u < count; ++k) {
                const double lat1 = coords[static_cast<size_t>(start + k) * 2u];
                const double lon1 = coords[static_cast<size_t>(start + k) * 2u + 1u];
                const double lat2 = coords[static_cast<size_t>(start + k + 1u) * 2u];
                const double lon2 = coords[static_cast<size_t>(start + k + 1u) * 2u + 1u];
                min_la = std::min(min_la, lat1);
                max_la = std::max(max_la, lat1);
                min_lo = std::min(min_lo, lon1);
                max_lo = std::max(max_lo, lon1);
                area2 += lon1 * lat2 - lon2 * lat1;
            }
            ring_min_lat[r] = min_la;
            ring_max_lat[r] = max_la;
            ring_min_lon[r] = min_lo;
            ring_max_lon[r] = max_lo;
            ring_abs_area[r] = 0.5 * std::abs(area2);
        }

        for (size_t h = 0u; h < ring_count; ++h) {
            if (kinds[h] != static_cast<uint8_t>(TV_FOG_RING_REVEALED_HOLE)) {
                continue;
            }
            double sample_lat = 0.0;
            double sample_lon = 0.0;
            pick_interior_sample_point(coords, starts[h], counts[h], sample_lat, sample_lon);
            int32_t tightest_parent = -1;
            double tightest_area = std::numeric_limits<double>::infinity();
            for (size_t p = 0u; p < ring_count; ++p) {
                if (p == h || ring_abs_area[p] <= ring_abs_area[h] ||
                    ring_abs_area[p] >= tightest_area) {
                    continue;
                }
                if (sample_lat < ring_min_lat[p] || sample_lat > ring_max_lat[p] ||
                    sample_lon < ring_min_lon[p] || sample_lon > ring_max_lon[p]) {
                    continue;
                }
                if (point_in_ring_buf(coords, sample_lon, sample_lat, starts[p], counts[p])) {
                    tightest_area = ring_abs_area[p];
                    tightest_parent = static_cast<int32_t>(p);
                }
            }
            if (tightest_parent >= 0 &&
                kinds[static_cast<size_t>(tightest_parent)] ==
                    static_cast<uint8_t>(TV_FOG_RING_ENCLOSED_FOG_ISLAND)) {
                ring_parent[h] = tightest_parent;
            }
        }

        dst.append(
            "{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\","
            "\"properties\":{},\"geometry\":{\"type\":\"Polygon\",\"coordinates\":["
            "[[-180,-85.051129],[180,-85.051129],[180,85.051129],[-180,85.051129],[-180,-85.051129]]"
        );
        for (size_t r = 0u; r < ring_count; ++r) {
            if (kinds[r] != static_cast<uint8_t>(TV_FOG_RING_REVEALED_HOLE) ||
                ring_parent[r] != -1) {
                continue;
            }
            dst.push_back(',');
            append_ring_geojson_coords_buf(dst, coords, starts[r], counts[r], true);
        }
        dst.append("]}}");

        for (size_t r = 0u; r < ring_count; ++r) {
            if (kinds[r] != static_cast<uint8_t>(TV_FOG_RING_ENCLOSED_FOG_ISLAND)) {
                continue;
            }
            dst.append(
                ",{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"Polygon\",\"coordinates\":["
            );
            append_ring_geojson_coords_buf(dst, coords, starts[r], counts[r], true);
            for (size_t h = 0u; h < ring_count; ++h) {
                if (kinds[h] == static_cast<uint8_t>(TV_FOG_RING_REVEALED_HOLE) &&
                    ring_parent[h] == static_cast<int32_t>(r)) {
                    dst.push_back(',');
                    append_ring_geojson_coords_buf(dst, coords, starts[h], counts[h], true);
                }
            }
            dst.append("]}}");
        }
        dst.append("]}");
    }

    // Formats bounded collar polygons M_collar = H_1 \ H_0 into RFC 7946 GeoJSON FeatureCollection:
    // kind 0 (planar CCW) -> exterior Polygon ring (forward CCW),
    // kind 1 (planar CW)  -> interior hole ring (forward CW) attached to tightest enclosing kind 0 ring.
    void format_collar_geojson_from(const RingLayerArena& arena, std::string& dst) {
        dst.clear();
        const size_t approx_bytes = arena.coords_lat_lon.size() * 12u + 128u;
        if (dst.capacity() < approx_bytes) {
            dst.reserve(approx_bytes);
        }

        const size_t ring_count = arena.ring_starts.size();
        if (ring_count == 0u) {
            dst.append("{\"type\":\"FeatureCollection\",\"features\":[]}");
            return;
        }

        ring_min_lat.resize(ring_count);
        ring_max_lat.resize(ring_count);
        ring_min_lon.resize(ring_count);
        ring_max_lon.resize(ring_count);
        ring_abs_area.resize(ring_count);
        ring_parent.assign(ring_count, -1);

        for (size_t r = 0u; r < ring_count; ++r) {
            const uint32_t start = arena.ring_starts[r];
            const uint32_t count = arena.ring_counts[r];
            double min_la = 90.0;
            double max_la = -90.0;
            double min_lo = 180.0;
            double max_lo = -180.0;
            double area2 = 0.0;
            for (uint32_t k = 0u; k + 1u < count; ++k) {
                const double lat1 = arena.coords_lat_lon[static_cast<size_t>(start + k) * 2u];
                const double lon1 = arena.coords_lat_lon[static_cast<size_t>(start + k) * 2u + 1u];
                const double lat2 = arena.coords_lat_lon[static_cast<size_t>(start + k + 1u) * 2u];
                const double lon2 = arena.coords_lat_lon[static_cast<size_t>(start + k + 1u) * 2u + 1u];
                min_la = std::min(min_la, lat1);
                max_la = std::max(max_la, lat1);
                min_lo = std::min(min_lo, lon1);
                max_lo = std::max(max_lo, lon1);
                area2 += lon1 * lat2 - lon2 * lat1;
            }
            ring_min_lat[r] = min_la;
            ring_max_lat[r] = max_la;
            ring_min_lon[r] = min_lo;
            ring_max_lon[r] = max_lo;
            ring_abs_area[r] = 0.5 * std::abs(area2);
        }

        for (size_t h = 0u; h < ring_count; ++h) {
            if (arena.ring_kinds[h] != static_cast<uint8_t>(TV_FOG_RING_ENCLOSED_FOG_ISLAND)) {
                continue;
            }
            double sample_lat = 0.0;
            double sample_lon = 0.0;
            pick_interior_sample_point(
                arena.coords_lat_lon,
                arena.ring_starts[h],
                arena.ring_counts[h],
                sample_lat,
                sample_lon
            );
            int32_t tightest_parent = -1;
            double tightest_area = std::numeric_limits<double>::infinity();
            for (size_t p = 0u; p < ring_count; ++p) {
                if (p == h || ring_abs_area[p] <= ring_abs_area[h] ||
                    ring_abs_area[p] >= tightest_area) {
                    continue;
                }
                if (sample_lat < ring_min_lat[p] || sample_lat > ring_max_lat[p] ||
                    sample_lon < ring_min_lon[p] || sample_lon > ring_max_lon[p]) {
                    continue;
                }
                if (point_in_ring_buf(
                        arena.coords_lat_lon,
                        sample_lon,
                        sample_lat,
                        arena.ring_starts[p],
                        arena.ring_counts[p])) {
                    tightest_area = ring_abs_area[p];
                    tightest_parent = static_cast<int32_t>(p);
                }
            }
            if (tightest_parent >= 0 &&
                arena.ring_kinds[static_cast<size_t>(tightest_parent)] ==
                    static_cast<uint8_t>(TV_FOG_RING_REVEALED_HOLE)) {
                ring_parent[h] = tightest_parent;
            }
        }

        dst.append("{\"type\":\"FeatureCollection\",\"features\":[");
        bool first_feature = true;
        for (size_t r = 0u; r < ring_count; ++r) {
            if (arena.ring_kinds[r] != static_cast<uint8_t>(TV_FOG_RING_REVEALED_HOLE)) {
                continue;
            }
            if (!first_feature) {
                dst.push_back(',');
            }
            first_feature = false;
            dst.append(
                "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"Polygon\",\"coordinates\":["
            );
            append_ring_geojson_coords_buf(
                dst,
                arena.coords_lat_lon,
                arena.ring_starts[r],
                arena.ring_counts[r],
                false
            );
            for (size_t h = 0u; h < ring_count; ++h) {
                if (arena.ring_kinds[h] == static_cast<uint8_t>(TV_FOG_RING_ENCLOSED_FOG_ISLAND) &&
                    ring_parent[h] == static_cast<int32_t>(r)) {
                    dst.push_back(',');
                    append_ring_geojson_coords_buf(
                        dst,
                        arena.coords_lat_lon,
                        arena.ring_starts[h],
                        arena.ring_counts[h],
                        false
                    );
                }
            }
            dst.append("]}}");
        }
        dst.append("]}");
    }

    void append_ring_geojson_coords(
        std::string& dst,
        uint32_t start_pair,
        uint32_t count_pairs,
        bool reverse
    ) const {
        append_ring_geojson_coords_buf(dst, out_coords_lat_lon, start_pair, count_pairs, reverse);
    }

    void format_geojson() {
        format_world_mask_geojson_from(
            out_coords_lat_lon,
            out_ring_starts,
            out_ring_counts,
            out_ring_kinds,
            mask_geojson
        );
        frontier_geojson.clear();
        const size_t approx_bytes = out_coords_lat_lon.size() * 12u + 256u;
        if (frontier_geojson.capacity() < approx_bytes) {
            frontier_geojson.reserve(approx_bytes);
        }
        const size_t ring_count = out_ring_starts.size();

        // Frontier FeatureCollection: LineString features (suppressing artificial +/-180 deg clip seams).
        frontier_geojson.append("{\"type\":\"FeatureCollection\",\"features\":[");
        bool first_frontier = true;
        auto is_antimeridian_seam = [](double lon_a, double lon_b) noexcept -> bool {
            return (std::abs(lon_a - 180.0) < 1e-9 && std::abs(lon_b - 180.0) < 1e-9) ||
                   (std::abs(lon_a + 180.0) < 1e-9 && std::abs(lon_b + 180.0) < 1e-9);
        };
        for (size_t r = 0u; r < ring_count; ++r) {
            const uint32_t start = out_ring_starts[r];
            const uint32_t count = out_ring_counts[r];
            bool has_seam = false;
            for (uint32_t k = 0u; k + 1u < count; ++k) {
                const double lon_a = out_coords_lat_lon[static_cast<size_t>(start + k) * 2u + 1u];
                const double lon_b = out_coords_lat_lon[static_cast<size_t>(start + k + 1u) * 2u + 1u];
                if (is_antimeridian_seam(lon_a, lon_b)) {
                    has_seam = true;
                    break;
                }
            }
            if (!has_seam) {
                if (!first_frontier) {
                    frontier_geojson.push_back(',');
                }
                first_frontier = false;
                frontier_geojson.append(
                    "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":"
                );
                append_ring_geojson_coords(frontier_geojson, start, count, false);
                frontier_geojson.append("}}");
            } else {
                // Split ring at artificial +/-180 deg clip edges into continuous real frontier arcs.
                const uint32_t edges_n = count - 1u;
                uint32_t first_seam = 0u;
                for (uint32_t k = 0u; k < edges_n; ++k) {
                    const double lon_a = out_coords_lat_lon[static_cast<size_t>(start + k) * 2u + 1u];
                    const double lon_b = out_coords_lat_lon[static_cast<size_t>(start + k + 1u) * 2u + 1u];
                    if (is_antimeridian_seam(lon_a, lon_b)) {
                        first_seam = k;
                        break;
                    }
                }
                bool in_run = false;
                for (uint32_t step_i = 0u; step_i < edges_n; ++step_i) {
                    const uint32_t k = (first_seam + 1u + step_i) % edges_n;
                    const double lat_a = out_coords_lat_lon[static_cast<size_t>(start + k) * 2u];
                    const double lon_a = out_coords_lat_lon[static_cast<size_t>(start + k) * 2u + 1u];
                    const double lat_b = out_coords_lat_lon[static_cast<size_t>(start + k + 1u) * 2u];
                    const double lon_b = out_coords_lat_lon[static_cast<size_t>(start + k + 1u) * 2u + 1u];
                    if (is_antimeridian_seam(lon_a, lon_b)) {
                        if (in_run) {
                            frontier_geojson.append("]}}");
                            in_run = false;
                        }
                        continue;
                    }
                    if (!in_run) {
                        if (!first_frontier) {
                            frontier_geojson.push_back(',');
                        }
                        first_frontier = false;
                        frontier_geojson.append(
                            "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[["
                        );
                        append_fixed6(frontier_geojson, lon_a);
                        frontier_geojson.push_back(',');
                        append_fixed6(frontier_geojson, lat_a);
                        frontier_geojson.push_back(']');
                        in_run = true;
                    }
                    frontier_geojson.append(",[");
                    append_fixed6(frontier_geojson, lon_b);
                    frontier_geojson.push_back(',');
                    append_fixed6(frontier_geojson, lat_b);
                    frontier_geojson.push_back(']');
                }
                if (in_run) {
                    frontier_geojson.append("]}}");
                }
            }
        }
        frontier_geojson.append("]}");

        facets_geojson.clear();
        const size_t seg_count = out_facet_segments.size() / 4u;
        const size_t approx_facet_bytes = seg_count * 96u + 64u;
        if (facets_geojson.capacity() < approx_facet_bytes) {
            facets_geojson.reserve(approx_facet_bytes);
        }
        facets_geojson.append("{\"type\":\"FeatureCollection\",\"features\":[");
        for (size_t s = 0u; s < seg_count; ++s) {
            if (s > 0u) {
                facets_geojson.push_back(',');
            }
            const double lat0 = out_facet_segments[s * 4u];
            const double lon0 = out_facet_segments[s * 4u + 1u];
            const double lat1 = out_facet_segments[s * 4u + 2u];
            const double lon1 = out_facet_segments[s * 4u + 3u];
            facets_geojson.append(
                "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[["
            );
            append_fixed6(facets_geojson, lon0);
            facets_geojson.push_back(',');
            append_fixed6(facets_geojson, lat0);
            facets_geojson.append("],[");
            append_fixed6(facets_geojson, lon1);
            facets_geojson.push_back(',');
            append_fixed6(facets_geojson, lat1);
            facets_geojson.append("]]}}");
        }
        facets_geojson.append("]}");
    }

    void collect_active_points_for_query(
        const tv_fog_union_query_t& q,
        uint32_t lod,
        double guard_m
    ) {
        if (buckets.empty()) {
            return;
        }
        const double pad_lat = guard_m / kMetersPerDegLat;
        const double max_abs_lat = std::min(
            kMaxMercatorLat,
            std::max(std::abs(q.min_lat), std::abs(q.max_lat))
        );
        const double cos_guard = std::max(0.05, std::cos(max_abs_lat * kDegToRad));
        const double pad_lon = guard_m / (kMetersPerDegLat * cos_guard);

        const double q_min_lat = clamp_lat(q.min_lat - pad_lat);
        const double q_max_lat = clamp_lat(q.max_lat + pad_lat);
        const bool wraps_lon = (q.min_lon > q.max_lon);
        const double lon_span = wraps_lon
            ? (180.0 - q.min_lon) + (q.max_lon + 180.0)
            : (q.max_lon - q.min_lon);
        const bool full_lon = (lon_span + 2.0 * pad_lon) >= 359.5;
        const double q_min_lon = full_lon ? -180.0 : normalize_lon(q.min_lon - pad_lon);
        const double q_max_lon = full_lon ? 180.0 : normalize_lon(q.max_lon + pad_lon);
        const bool eff_wraps_lon = !full_lon && (q_min_lon > q_max_lon);

        auto lon_in_query = [full_lon, eff_wraps_lon, q_min_lon, q_max_lon](double lon) noexcept -> bool {
            if (full_lon) {
                return true;
            }
            if (eff_wraps_lon) {
                return lon >= q_min_lon || lon <= q_max_lon;
            }
            return lon >= q_min_lon && lon <= q_max_lon;
        };

        const auto min_by = static_cast<int32_t>(std::floor(q_min_lat / kBucketDegLat));
        const auto max_by = static_cast<int32_t>(std::floor(q_max_lat / kBucketDegLat));
        const auto min_bx = static_cast<int32_t>(std::floor(q_min_lon / kBucketDegLon));
        const auto max_bx = static_cast<int32_t>(std::floor(q_max_lon / kBucketDegLon));
        const bool has_privacy = !privacy_circles.empty();

        const bool use_parent_dedup = (lod == TV_FOG_UNION_LOD_RES7 || lod == TV_FOG_UNION_LOD_RES8);
        if (use_parent_dedup) {
            parent_dedup.reset(lod == TV_FOG_UNION_LOD_RES7 ? 512u : 2048u);
        }

        auto collect_bucket = [&](const SpatialBucket& b) {
            const uint32_t end = b.offset + b.count;
            for (uint32_t i = b.offset; i < end; ++i) {
                const auto& cell = cells[i];
                if (cell.lat_deg < q_min_lat || cell.lat_deg > q_max_lat ||
                    !lon_in_query(cell.lon_deg)) {
                    continue;
                }
                if (has_privacy && is_privacy_excluded(cell.lat_deg, cell.lon_deg)) {
                    continue;
                }
                if (!use_parent_dedup) {
                    active_points.push_back(GeoPt{cell.lat_deg, cell.lon_deg});
                } else {
                    uint64_t pid = (lod == TV_FOG_UNION_LOD_RES7)
                        ? cell.res7_parent
                        : cell.res8_parent;
                    if (pid == 0u) {
                        const double deg = (lod == TV_FOG_UNION_LOD_RES7) ? 0.012 : 0.0045;
                        const auto gx = static_cast<int32_t>(std::floor(cell.lon_deg / deg));
                        const auto gy = static_cast<int32_t>(std::floor(cell.lat_deg / deg));
                        pid = static_cast<uint64_t>(pack_grid_key(gx, gy)) | (UINT64_C(1) << 62u);
                    }
                    parent_dedup.accumulate(pid, cell.lat_deg, cell.lon_deg);
                }
            }
        };

        const size_t bucket_span_x = full_lon
            ? buckets.size() + 1u
            : (eff_wraps_lon
                   ? static_cast<size_t>((INT64_C(1500) - static_cast<int64_t>(min_bx)) +
                                         (static_cast<int64_t>(max_bx) + INT64_C(1501)))
                   : static_cast<size_t>(static_cast<int64_t>(max_bx) - static_cast<int64_t>(min_bx) + 1));
        const size_t bucket_span_y =
            static_cast<size_t>(static_cast<int64_t>(max_by) - static_cast<int64_t>(min_by) + 1);

        if (full_lon || bucket_span_x * bucket_span_y > buckets.size()) {
            for (const auto& b : buckets) {
                int32_t bx = 0;
                int32_t by = 0;
                unpack_grid_key(b.bucket_key, bx, by);
                if (by < min_by || by > max_by) {
                    continue;
                }
                if (!full_lon) {
                    const bool bx_ok = eff_wraps_lon
                        ? (bx >= min_bx || bx <= max_bx)
                        : (bx >= min_bx && bx <= max_bx);
                    if (!bx_ok) {
                        continue;
                    }
                }
                collect_bucket(b);
            }
        } else {
            auto query_bx_range = [&](int32_t bx_lo, int32_t bx_hi) {
                for (int32_t bx = bx_lo; bx <= bx_hi; ++bx) {
                    const int64_t k_lo = pack_bucket_key(bx, min_by);
                    const int64_t k_hi = pack_bucket_key(bx, max_by);
                    auto it = std::lower_bound(
                        buckets.begin(),
                        buckets.end(),
                        k_lo,
                        [](const SpatialBucket& b, int64_t key) {
                            return b.bucket_key < key;
                        }
                    );
                    while (it != buckets.end() && it->bucket_key <= k_hi) {
                        collect_bucket(*it);
                        ++it;
                    }
                }
            };
            if (eff_wraps_lon) {
                const auto max_world_bx = static_cast<int32_t>(std::floor(180.0 / kBucketDegLon));
                const auto min_world_bx = static_cast<int32_t>(std::floor(-180.0 / kBucketDegLon));
                query_bx_range(min_bx, max_world_bx);
                query_bx_range(min_world_bx, max_bx);
            } else {
                query_bx_range(min_bx, max_bx);
            }
        }

        if (use_parent_dedup) {
            active_points.reserve(parent_dedup.entries.size());
            for (const auto& e : parent_dedup.entries) {
                const double inv_c = 1.0 / static_cast<double>(e.count);
                const double lat = clamp_lat(e.ref_lat + e.sum_dlat * inv_c);
                const double lon = normalize_lon(e.ref_lon + e.sum_dlon * inv_c);
                active_points.push_back(GeoPt{lat, lon});
            }
        }
    }
};

extern "C" {

TV_FOG_API tv_fog_status_t tv_fog_union_create(tv_fog_union_t** out_handle) {
    if (out_handle == nullptr) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    *out_handle = nullptr;
    try {
        auto* handle = new (std::nothrow) tv_fog_union_t();
        if (handle == nullptr) {
            return TV_FOG_ERR_OUT_OF_MEMORY;
        }
        *out_handle = handle;
        return TV_FOG_OK;
    } catch (...) {
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

TV_FOG_API void tv_fog_union_destroy(tv_fog_union_t* handle) {
    delete handle;
}

TV_FOG_API tv_fog_status_t tv_fog_union_set_cells(
    tv_fog_union_t* handle,
    const tv_fog_union_cell_t* cells,
    size_t count
) {
    if (handle == nullptr) return TV_FOG_ERR_INVALID_ARG;
    ++handle->revision->geometry;
    handle->invalidate_output();
    handle->cells_ready = false;
    handle->cells.clear();
    handle->buckets.clear();
    if (count > 0u && cells == nullptr) return TV_FOG_ERR_INVALID_ARG;
    try {
        handle->cells.reserve(count);
        for (size_t i = 0u; i < count; ++i) {
            const auto& c = cells[i];
            if (!std::isfinite(c.lat_deg) || !std::isfinite(c.lon_deg) ||
                std::abs(c.lat_deg) > 90.0 || std::abs(c.lon_deg) > 180.0) {
                return TV_FOG_ERR_INVALID_ARG;
            }
            const double lat = clamp_lat(c.lat_deg);
            const double lon = normalize_lon(c.lon_deg);
            const auto bx = static_cast<int32_t>(std::floor(lon / kBucketDegLon));
            const auto by = static_cast<int32_t>(std::floor(lat / kBucketDegLat));
            handle->cells.push_back(IndexedCell{
                pack_bucket_key(bx, by),
                c.res7_parent,
                c.res8_parent,
                lat,
                lon
            });
        }
        std::sort(handle->cells.begin(), handle->cells.end(),
                  [](const IndexedCell& a, const IndexedCell& b) {
                      return a.bucket_key < b.bucket_key;
                  });
        size_t i = 0u;
        while (i < handle->cells.size()) {
            const int64_t bkey = handle->cells[i].bucket_key;
            const auto offset = static_cast<uint32_t>(i);
            size_t j = i + 1u;
            while (j < handle->cells.size() && handle->cells[j].bucket_key == bkey) {
                ++j;
            }
            handle->buckets.push_back(SpatialBucket{
                bkey,
                offset,
                static_cast<uint32_t>(j - i)
            });
            i = j;
        }
        handle->cells_ready = true;
        handle->sdf_source = tv_fog_union_t::SdfSource::Cells;
        return TV_FOG_OK;
    } catch (...) {
        handle->cells.clear();
        handle->buckets.clear();
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

TV_FOG_API tv_fog_status_t tv_fog_union_set_privacy_circles(
    tv_fog_union_t* handle,
    const tv_fog_privacy_circle_t* circles,
    size_t count
) {
    if (handle == nullptr) return TV_FOG_ERR_INVALID_ARG;
    ++handle->revision->mask;
    handle->invalidate_output();
    handle->privacy_ready = false;
    handle->mask_configured = false;
    if (count > 4096u || (count > 0u && circles == nullptr)) return TV_FOG_ERR_INVALID_ARG;
    try {
        handle->privacy_circles.clear();
        handle->privacy_circles.reserve(count);
        handle->sdf_circles.clear();
        handle->sdf_circles.reserve(count);
        for (size_t i = 0u; i < count; ++i) {
            const auto& c = circles[i];
            if (!std::isfinite(c.effective_lat_deg) ||
                !std::isfinite(c.effective_lon_deg) ||
                !std::isfinite(c.effective_radius_m) ||
                std::abs(c.effective_lat_deg) > 90.0 || std::abs(c.effective_lon_deg) > 180.0 ||
                c.effective_radius_m <= 0.0) {
                return TV_FOG_ERR_INVALID_ARG;
            }
            const double lat = clamp_lat(c.effective_lat_deg);
            const double lon = normalize_lon(c.effective_lon_deg);
            const double cos_lat = std::max(0.05, std::cos(lat * kDegToRad));
            handle->sdf_circles.push_back({lat, lon, c.effective_radius_m});
            // Bound the Mercator scale along every geodesic in the disk, including its poleward rim.
            const double arc = std::min(c.effective_radius_m, kEarthCircumferenceMercMeters) / 6371000.;
            const double max_lat = std::min(kMaxMercatorLat * kDegToRad, std::abs(lat) * kDegToRad + arc);
            const double reach = kEarthRadiusMercMeters * arc / std::cos(max_lat) + 1.e-6;
            handle->privacy_circles.push_back(PrivacyCircle{
                lat,
                lon,
                cos_lat,
                c.effective_radius_m * c.effective_radius_m,
                lat_to_merc_m(lat),
                reach * reach
            });
        }
        handle->privacy_ready = true;
        handle->mask_configured = true;
        return TV_FOG_OK;
    } catch (...) {
        handle->privacy_circles.clear();
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

TV_FOG_API tv_fog_status_t tv_fog_union_build(
    tv_fog_union_t* handle,
    const tv_fog_union_query_t* query,
    tv_fog_union_view_t* out_view
) {
    if (handle == nullptr || query == nullptr || out_view == nullptr) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    *out_view = tv_fog_union_view_t{};

    if (!std::isfinite(query->min_lat) || !std::isfinite(query->max_lat) ||
        !std::isfinite(query->min_lon) || !std::isfinite(query->max_lon) ||
        !std::isfinite(query->zoom) ||
        query->min_lat < -90.0 || query->max_lat > 90.0 ||
        query->min_lat > query->max_lat ||
        query->min_lon < -180.0 || query->min_lon > 180.0 ||
        query->max_lon < -180.0 || query->max_lon > 180.0 ||
        query->zoom < 0.0 || query->zoom > 24.0 ||
        query->lod_override > TV_FOG_UNION_LOD_RES10) {
        return TV_FOG_ERR_INVALID_ARG;
    }

    try {
        const auto t0 = std::chrono::steady_clock::now();
        const uint32_t lod = handle->resolve_lod(query->zoom, query->lod_override);
        const LodParams params = lod_params_for(lod);

        handle->out_coords_lat_lon.clear();
        handle->out_ring_starts.clear();
        handle->out_ring_counts.clear();
        handle->out_ring_kinds.clear();
        handle->out_facet_segments.clear();
        handle->facets_geojson.clear();
        handle->last_emit_geojson = (query->emit_geojson != 0u);
        handle->has_exact_polygon_snapshot = false;
        handle->active_points.clear();

        const ViewportCullBounds vp_cull{
            clamp_lat(query->min_lat),
            clamp_lat(query->max_lat),
            normalize_lon(query->min_lon),
            normalize_lon(query->max_lon),
            (query->min_lon > query->max_lon)
        };

        if (handle->privacy_ready && handle->cells_ready && !handle->buckets.empty()) {
            const double guard_m = kGuardBandMeters + params.radius_m * 1.5;
            handle->collect_active_points_for_query(*query, lod, guard_m);
            if (!handle->active_points.empty()) {
                handle->cluster_and_extract(params, lod, vp_cull);
            }
        }

        if (query->emit_geojson != 0u) {
            handle->format_geojson();
            out_view->mask_geojson_utf8 = handle->mask_geojson.c_str();
            out_view->mask_geojson_len = handle->mask_geojson.size();
            out_view->frontier_geojson_utf8 = handle->frontier_geojson.c_str();
            out_view->frontier_geojson_len = handle->frontier_geojson.size();
        }

        const auto t1 = std::chrono::steady_clock::now();
        out_view->coords_lat_lon =
            handle->out_coords_lat_lon.empty() ? nullptr : handle->out_coords_lat_lon.data();
        out_view->total_coord_pairs =
            static_cast<uint32_t>(handle->out_coords_lat_lon.size() / 2u);
        out_view->ring_start_indices =
            handle->out_ring_starts.empty() ? nullptr : handle->out_ring_starts.data();
        out_view->ring_point_counts =
            handle->out_ring_counts.empty() ? nullptr : handle->out_ring_counts.data();
        out_view->ring_kinds =
            handle->out_ring_kinds.empty() ? nullptr : handle->out_ring_kinds.data();
        out_view->ring_count = static_cast<uint32_t>(handle->out_ring_starts.size());
        out_view->resolved_lod = lod;
        out_view->build_time_us = static_cast<uint64_t>(
            std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count()
        );
        return TV_FOG_OK;
    } catch (...) {
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

TV_FOG_API tv_fog_status_t tv_fog_union_set_style(
    tv_fog_union_t* handle,
    uint32_t style
) {
    if (handle == nullptr) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    if (style > static_cast<uint32_t>(TV_FOG_UNION_STYLE_SHARP_HEX)) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    handle->style = style;
    return TV_FOG_OK;
}

TV_FOG_API tv_fog_status_t tv_fog_union_set_max_facets(
    tv_fog_union_t* handle,
    uint32_t max_facets
) {
    if (handle == nullptr) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    handle->max_facets = max_facets == 0u ? kDefaultMaxFacets : max_facets;
    return TV_FOG_OK;
}

TV_FOG_API tv_fog_status_t tv_fog_union_get_facets(
    const tv_fog_union_t* handle,
    tv_fog_union_facets_view_t* out_facets
) {
    if (handle == nullptr || out_facets == nullptr) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    *out_facets = tv_fog_union_facets_view_t{};
    out_facets->facet_segments_lat_lon =
        handle->out_facet_segments.empty() ? nullptr : handle->out_facet_segments.data();
    out_facets->facet_segment_count =
        static_cast<uint32_t>(handle->out_facet_segments.size() / 4u);
    if (handle->last_emit_geojson) {
        out_facets->facets_geojson_utf8 = handle->facets_geojson.c_str();
        out_facets->facets_geojson_len = handle->facets_geojson.size();
    }
    return TV_FOG_OK;
}

static tv_fog_status_t build_exact_rings(tv_fog_union_t* handle, tv_fog_union_view_t* out_view,
                                         const std::vector<uint32_t>* selection = nullptr);

TV_FOG_API tv_fog_status_t tv_fog_union_set_exact_cells(
    tv_fog_union_t* handle, const double* lat, const double* lon, const uint32_t* offsets,
    uint32_t count, uint32_t vertices, uint32_t lod
) {
    if (!handle) return TV_FOG_ERR_INVALID_ARG;
    ++handle->revision->geometry;
    handle->invalidate_output();
    handle->exact_ready = false;
    if (lod < TV_FOG_UNION_LOD_RES7 || lod > TV_FOG_UNION_LOD_RES10 || count > 2000000u ||
        (count && (!lat || !lon || !offsets)) || (offsets && (offsets[0] || offsets[count] != vertices)) ||
        (!count && vertices)) return TV_FOG_ERR_INVALID_ARG;
    try {
        handle->exact_index.clear();
        handle->exact_buckets.clear();
        handle->visible_cells.clear();
        handle->max_cell_dlat = handle->max_cell_dlon = 0.;
        handle->exact_index.reserve(count);
        for (uint32_t i = 0; i < count; ++i) {
            const auto first = offsets[i], last = offsets[i + 1];
            if (last > vertices || last < first || last - first < 3 || last - first > 16) return TV_FOG_ERR_INVALID_ARG;
            const double x = normalize_lon(lon[first]), y = lat[first];
            for (uint32_t k = first; k < last; ++k) {
                if (!std::isfinite(lat[k]) || !std::isfinite(lon[k]) || std::abs(lat[k]) > kMaxMercatorLat ||
                    std::abs(lon[k]) > 360.) return TV_FOG_ERR_INVALID_ARG;
                handle->max_cell_dlat = std::max(handle->max_cell_dlat, std::abs(lat[k] - y));
                handle->max_cell_dlon = std::max(handle->max_cell_dlon, std::abs(wrap_lon_delta(normalize_lon(lon[k]) - x)));
            }
            const auto bx = static_cast<int32_t>(std::floor(x / kBucketDegLon));
            const auto by = static_cast<int32_t>(std::floor(y / kBucketDegLat));
            handle->exact_index.push_back({pack_bucket_key(bx, by), i, y, x});
        }
        auto& index = handle->exact_index;
        std::sort(index.begin(), index.end(), [](const auto& a, const auto& b) { return a.key < b.key; });
        for (uint32_t i = 0; i < count;) {
            uint32_t end = i + 1;
            while (end < count && index[end].key == index[i].key) ++end;
            handle->exact_buckets.push_back({index[i].key, i, end - i});
            i = end;
        }
        handle->exact_lats.clear();
        handle->exact_lons.clear();
        if (vertices) {
            handle->exact_lats.assign(lat, lat + vertices);
            handle->exact_lons.assign(lon, lon + vertices);
        }
        if (count) handle->exact_offsets.assign(offsets, offsets + count + 1);
        else handle->exact_offsets.assign(1, 0u);
        handle->exact_lod = lod;
        handle->exact_viewport = {91., -91., 0., 0., false};
        handle->sdf_source = tv_fog_union_t::SdfSource::Bucketed;
        handle->exact_ready = true;
        return TV_FOG_OK;
    } catch (...) {
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

TV_FOG_API tv_fog_status_t tv_fog_union_build_exact_polygons(
    tv_fog_union_t* handle,
    const double* vertex_lats_deg,
    const double* vertex_lons_deg,
    const uint32_t* cell_vertex_offsets,
    uint32_t cell_count,
    const tv_fog_viewport_bbox_t* viewport_opt,
    tv_fog_union_view_t* out_view
) {
    if (out_view) *out_view = tv_fog_union_view_t{};
    if (handle == nullptr) return TV_FOG_ERR_INVALID_ARG;
    ++handle->revision->geometry;
    handle->invalidate_output();
    handle->exact_ready = false;
    if (out_view == nullptr || (cell_vertex_offsets && cell_vertex_offsets[0] != 0u)) {
        return TV_FOG_ERR_INVALID_ARG;
    }

    if (cell_count > 0u &&
        (vertex_lats_deg == nullptr || vertex_lons_deg == nullptr || cell_vertex_offsets == nullptr)) {
        return TV_FOG_ERR_INVALID_ARG;
    }

    ViewportCullBounds vp_cull{-90.0, 90.0, -180.0, 180.0, false};
    if (viewport_opt != nullptr) {
        if (!std::isfinite(viewport_opt->min_lat) || !std::isfinite(viewport_opt->max_lat) ||
            !std::isfinite(viewport_opt->min_lon) || !std::isfinite(viewport_opt->max_lon) ||
            viewport_opt->min_lat < -90.0 || viewport_opt->max_lat > 90.0 ||
            viewport_opt->min_lat > viewport_opt->max_lat ||
            viewport_opt->min_lon < -180.0 || viewport_opt->min_lon > 180.0 ||
            viewport_opt->max_lon < -180.0 || viewport_opt->max_lon > 180.0) {
            return TV_FOG_ERR_INVALID_ARG;
        }
        vp_cull = ViewportCullBounds{
            clamp_lat(viewport_opt->min_lat),
            clamp_lat(viewport_opt->max_lat),
            normalize_lon(viewport_opt->min_lon),
            normalize_lon(viewport_opt->max_lon),
            (viewport_opt->min_lon > viewport_opt->max_lon)
        };
    }

    // Validate monotonic offsets and per-cell vertex count in [3, 16] before mutating handle arenas.
    for (uint32_t c = 0u; c < cell_count; ++c) {
        const uint32_t off0 = cell_vertex_offsets[c];
        const uint32_t off1 = cell_vertex_offsets[static_cast<size_t>(c) + 1u];
        if (off1 < off0) {
            return TV_FOG_ERR_INVALID_ARG;
        }
        const uint32_t vcnt = off1 - off0;
        if (vcnt < 3u || vcnt > 16u) {
            return TV_FOG_ERR_INVALID_ARG;
        }
        for (uint32_t k = 0u; k < vcnt; ++k) {
            const size_t vidx = static_cast<size_t>(off0) + static_cast<size_t>(k);
            const double la = vertex_lats_deg[vidx];
            const double lo = vertex_lons_deg[vidx];
            if (!std::isfinite(la) || !std::isfinite(lo) ||
                la < -90.0 || la > 90.0 || lo < -360.0 || lo > 360.0) {
                return TV_FOG_ERR_INVALID_ARG;
            }
        }
    }

    try {
        handle->exact_viewport = vp_cull;
        if (cell_count == 0u) {
            handle->exact_lats.clear();
            handle->exact_lons.clear();
            handle->exact_offsets.assign(1u, 0u);
        } else {
            const size_t n = cell_vertex_offsets[cell_count];
            handle->exact_lats.assign(vertex_lats_deg, vertex_lats_deg + n);
            handle->exact_lons.assign(vertex_lons_deg, vertex_lons_deg + n);
            handle->exact_offsets.assign(cell_vertex_offsets, cell_vertex_offsets + static_cast<size_t>(cell_count) + 1u);
        }
        const auto status = build_exact_rings(handle, out_view);
        if (status == TV_FOG_OK) {
            handle->exact_ready = true;
            handle->sdf_source = tv_fog_union_t::SdfSource::Exact;
        }
        return status;
    } catch (...) {
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

static tv_fog_status_t build_exact_rings(tv_fog_union_t* handle, tv_fog_union_view_t* out_view,
                                         const std::vector<uint32_t>* selection) {
    const auto& vertex_lats_deg = handle->exact_lats;
    const auto& vertex_lons_deg = handle->exact_lons;
    const auto& cell_vertex_offsets = handle->exact_offsets;
    const auto cell_count = static_cast<uint32_t>(selection ? selection->size() : cell_vertex_offsets.size() - 1u);
    const auto& vp_cull = handle->exact_viewport;
    try {
        const auto t0 = std::chrono::steady_clock::now();

        handle->out_coords_lat_lon.clear();
        handle->out_ring_starts.clear();
        handle->out_ring_counts.clear();
        handle->out_ring_kinds.clear();
        handle->out_facet_segments.clear();
        handle->facets_geojson.clear();
        handle->last_emit_geojson = !handle->building_sdf;
        bool split_at_dateline = false;
        handle->min_exact_inradius_sq = std::numeric_limits<double>::infinity();

        if (handle->privacy_ready && cell_count > 0u) {
            const size_t approx_edges = static_cast<size_t>(cell_count) * 6u + 32u;
            handle->exact_edge_cancel.reset(approx_edges);

            GeoPt poly[16];
            int64_t vkeys[16];

            for (uint32_t i = 0u; i < cell_count; ++i) {
                const auto c = selection ? (*selection)[i] : i;
                const uint32_t off0 = cell_vertex_offsets[c];
                const uint32_t vcnt = cell_vertex_offsets[static_cast<size_t>(c) + 1u] - off0;

                // 1. Read cell vertices & unwrap longitudes around vertex 0 (antimeridian safe).
                const double lat0 = clamp_lat(vertex_lats_deg[off0]);
                const double lon0 = normalize_lon(vertex_lons_deg[off0]);
                poly[0] = GeoPt{lat0, lon0};
                for (uint32_t k = 1u; k < vcnt; ++k) {
                    const size_t vidx = static_cast<size_t>(off0) + static_cast<size_t>(k);
                    const double la = clamp_lat(vertex_lats_deg[vidx]);
                    const double lo = normalize_lon(vertex_lons_deg[vidx]);
                    poly[k] = GeoPt{la, lon0 + wrap_lon_delta(lo - lon0)};
                }

                if (handle->is_privacy_excluded(poly, vcnt)) continue;

                // 2. Enforce strict CCW orientation in unwrapped (lon, lat).
                double area2 = 0.0;
                for (uint32_t k = 0u; k < vcnt; ++k) {
                    const uint32_t nk = (k + 1u == vcnt) ? 0u : (k + 1u);
                    area2 += poly[k].lon * poly[nk].lat - poly[nk].lon * poly[k].lat;
                }
                if (std::abs(area2) < 1e-14) {
                    continue;
                }
                if (area2 < 0.0) {
                    std::reverse(poly, poly + vcnt);
                }

                // 3. Quantize vertices to 1e-6 deg canonical keys and drop consecutive duplicate vertices.
                uint32_t uniq = 0u;
                for (uint32_t k = 0u; k < vcnt; ++k) {
                    const int64_t vk = pack_exact_vertex_key(poly[k].lat, poly[k].lon);
                    if (uniq > 0u && vkeys[uniq - 1u] == vk) {
                        continue;
                    }
                    poly[uniq] = poly[k];
                    vkeys[uniq] = vk;
                    ++uniq;
                }
                if (uniq >= 2u && vkeys[uniq - 1u] == vkeys[0]) {
                    --uniq;
                }
                if (uniq < 3u) {
                    continue;
                }

                // A disk centered on the vertex mean gives a conservative inradius for each convex H3 cell.
                Vec2 projected[16];
                Vec2 center{};
                for (uint32_t k = 0; k < uniq; ++k) {
                    projected[k] = {lon_to_merc_m(poly[k].lon), lat_to_merc_m(poly[k].lat)};
                    center.x += projected[k].x;
                    center.y += projected[k].y;
                }
                center.x /= uniq;
                center.y /= uniq;
                for (uint32_t k = 0; k < uniq; ++k) {
                    handle->min_exact_inradius_sq = std::min(handle->min_exact_inradius_sq,
                        point_to_segment_dist_sq(center, projected[k], projected[(k + 1) % uniq]));
                }

                // 4. Cancel opposite shared edges -> deduplicated interior facets; retain outer boundary edges.
                for (uint32_t k = 0u; k < uniq; ++k) {
                    const uint32_t nk = (k + 1u == uniq) ? 0u : (k + 1u);
                    const bool cancelled = handle->exact_edge_cancel.cancel_or_insert(
                        vkeys[k],
                        vkeys[nk],
                        poly[k].lat,
                        poly[k].lon,
                        poly[nk].lat,
                        poly[nk].lon
                    );
                    if (cancelled) {
                        handle->append_facet_segment(
                            poly[k].lat,
                            poly[k].lon,
                            poly[nk].lat,
                            poly[nk].lon,
                            vp_cull
                        );
                    }
                }
            }

            // 5. Stitch surviving uncancelled boundary edges into exact closed rings (0 Chaikin).
            handle->edge_table.reset(handle->exact_edge_cancel.touched_slots.size() + 64u);
            for (uint32_t slot_idx : handle->exact_edge_cancel.touched_slots) {
                const auto& e = handle->exact_edge_cancel.slots[slot_idx];
                if (e.stamp != handle->exact_edge_cancel.current_stamp || e.state != 1u) {
                    continue;
                }
                handle->edge_table.add_edge(
                    e.u_key,
                    e.v_key,
                    Vec2{e.lon_a, e.lat_a},
                    Vec2{e.lon_b, e.lat_b}
                );
            }

            const size_t max_steps = std::max<size_t>(20000u, handle->edge_table.edges.size() + 4u);
            for (size_t e_idx = 0u; e_idx < handle->edge_table.edges.size(); ++e_idx) {
                if (handle->edge_table.edges[e_idx].used != 0u) {
                    continue;
                }
                handle->edge_table.edges[e_idx].used = 1u;
                const int64_t start_key = handle->edge_table.edges[e_idx].start_key;
                int64_t curr_key = handle->edge_table.edges[e_idx].end_key;

                handle->raw_loop.clear();
                handle->raw_loop.push_back(handle->edge_table.edges[e_idx].start_pt);
                size_t steps = 0u;
                while (curr_key != start_key && steps < max_steps) {
                    const int32_t next_idx = handle->edge_table.pop_unused(curr_key);
                    if (next_idx < 0) {
                        break;
                    }
                    const auto& ne = handle->edge_table.edges[static_cast<size_t>(next_idx)];
                    handle->raw_loop.push_back(ne.start_pt);
                    curr_key = ne.end_key;
                    ++steps;
                }
                if (curr_key != start_key || handle->raw_loop.size() < 3u) {
                    continue;
                }

                // Unwrap loop longitudes continuously around the ring so +/-180 deg crossings stay seamless.
                handle->unwrapped_geo.clear();
                handle->unwrapped_geo.reserve(handle->raw_loop.size());
                double cur_lon = normalize_lon(handle->raw_loop[0u].x);
                double min_lon_u = cur_lon;
                double max_lon_u = cur_lon;
                handle->unwrapped_geo.push_back(GeoPt{clamp_lat(handle->raw_loop[0u].y), cur_lon});
                for (size_t k = 1u; k < handle->raw_loop.size(); ++k) {
                    const double next_norm = normalize_lon(handle->raw_loop[k].x);
                    cur_lon += wrap_lon_delta(next_norm - cur_lon);
                    min_lon_u = std::min(min_lon_u, cur_lon);
                    max_lon_u = std::max(max_lon_u, cur_lon);
                    handle->unwrapped_geo.push_back(GeoPt{clamp_lat(handle->raw_loop[k].y), cur_lon});
                }

                double geo_area2 = 0.0;
                const size_t m = handle->unwrapped_geo.size();
                for (size_t k = 0u; k < m; ++k) {
                    const GeoPt& a = handle->unwrapped_geo[k];
                    const GeoPt& b = handle->unwrapped_geo[(k + 1u == m) ? 0u : (k + 1u)];
                    geo_area2 += a.lon * b.lat - b.lon * a.lat;
                }
                if (std::abs(geo_area2) < 1e-13) {
                    continue;
                }
                const uint8_t kind = geo_area2 >= 0.0
                    ? static_cast<uint8_t>(TV_FOG_RING_REVEALED_HOLE)
                    : static_cast<uint8_t>(TV_FOG_RING_ENCLOSED_FOG_ISLAND);

                split_at_dateline |= min_lon_u < -180.0 || max_lon_u > 180.0;
                handle->emit_unwrapped_geo_ring(handle->unwrapped_geo, min_lon_u, max_lon_u, kind);
            }
        }

        if (!handle->building_sdf) handle->format_geojson();
        const auto t1 = std::chrono::steady_clock::now();

        out_view->coords_lat_lon =
            handle->out_coords_lat_lon.empty() ? nullptr : handle->out_coords_lat_lon.data();
        out_view->total_coord_pairs =
            static_cast<uint32_t>(handle->out_coords_lat_lon.size() / 2u);
        out_view->ring_start_indices =
            handle->out_ring_starts.empty() ? nullptr : handle->out_ring_starts.data();
        out_view->ring_point_counts =
            handle->out_ring_counts.empty() ? nullptr : handle->out_ring_counts.data();
        out_view->ring_kinds =
            handle->out_ring_kinds.empty() ? nullptr : handle->out_ring_kinds.data();
        out_view->ring_count = static_cast<uint32_t>(handle->out_ring_starts.size());
        out_view->resolved_lod = TV_FOG_UNION_LOD_RES10;
        out_view->build_time_us = static_cast<uint64_t>(
            std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count()
        );
        if (!handle->building_sdf) {
            out_view->mask_geojson_utf8 = handle->mask_geojson.c_str();
            out_view->mask_geojson_len = handle->mask_geojson.size();
            out_view->frontier_geojson_utf8 = handle->frontier_geojson.c_str();
            out_view->frontier_geojson_len = handle->frontier_geojson.size();
        }
        handle->has_exact_polygon_snapshot = handle->building_sdf || !split_at_dateline;
        return TV_FOG_OK;
    } catch (...) {
        handle->invalidate_output();
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

TV_FOG_API tv_fog_status_t tv_fog_union_build_amphitheater(
    tv_fog_union_t* handle,
    const tv_fog_amphitheater_query_t* query,
    tv_fog_amphitheater_view_t* out_view
) {
    if (handle == nullptr || query == nullptr || out_view == nullptr) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    *out_view = tv_fog_amphitheater_view_t{};

    const tv_fog_union_query_t& base = query->base;
    if (!std::isfinite(base.min_lat) || !std::isfinite(base.max_lat) ||
        !std::isfinite(base.min_lon) || !std::isfinite(base.max_lon) ||
        !std::isfinite(base.zoom) ||
        base.min_lat < -90.0 || base.max_lat > 90.0 ||
        base.min_lat > base.max_lat ||
        base.min_lon < -180.0 || base.min_lon > 180.0 ||
        base.max_lon < -180.0 || base.max_lon > 180.0 ||
        base.zoom < 0.0 || base.zoom > 24.0 ||
        base.lod_override > TV_FOG_UNION_LOD_RES10 ||
        !std::isfinite(query->inset_macro_m) || !std::isfinite(query->inset_upper_m) ||
        query->inset_macro_m < 0.0 || query->inset_upper_m < query->inset_macro_m ||
        query->inset_upper_m > 2000.0) {
        return TV_FOG_ERR_INVALID_ARG;
    }

    try {
        const auto t0 = std::chrono::steady_clock::now();
        const uint32_t lod = handle->resolve_lod(base.zoom, base.lod_override);
        const LodParams params = lod_params_for(lod);

        // LOD-specific metric dilations per Cartography 3.5++ Option 4 spec:
        // RES10: (inset_macro_m, inset_upper_m) e.g. (68 m, 96 m)
        // RES8:  proportionally scaled (68 -> 120 m, 96 -> 165 m)
        // RES7:  (0 m, 0 m) — high-altitude overview needs no 3D building overhang setback.
        double b1_m = 0.0;
        double b2_m = 0.0;
        if (lod == TV_FOG_UNION_LOD_RES10) {
            b1_m = query->inset_macro_m;
            b2_m = query->inset_upper_m;
        } else if (lod == TV_FOG_UNION_LOD_RES8) {
            b1_m = query->inset_macro_m * (120.0 / 68.0);
            b2_m = std::max(b1_m, query->inset_upper_m * (165.0 / 96.0));
        }

        handle->out_coords_lat_lon.clear();
        handle->out_ring_starts.clear();
        handle->out_ring_counts.clear();
        handle->out_ring_kinds.clear();
        handle->out_facet_segments.clear();
        handle->facets_geojson.clear();
        handle->collar_arena.clear();
        handle->macro_arena.clear();
        handle->upper_arena.clear();
        handle->collar_geojson.clear();
        handle->macro_geojson.clear();
        handle->upper_geojson.clear();
        handle->last_emit_geojson = (base.emit_geojson != 0u);
        handle->has_exact_polygon_snapshot = false;
        handle->active_points.clear();

        const ViewportCullBounds vp_cull{
            clamp_lat(base.min_lat),
            clamp_lat(base.max_lat),
            normalize_lon(base.min_lon),
            normalize_lon(base.max_lon),
            (base.min_lon > base.max_lon)
        };

        if (handle->privacy_ready && handle->cells_ready && !handle->buckets.empty()) {
            const double guard_m = kGuardBandMeters + (params.radius_m + b2_m) * 1.5;
            handle->collect_active_points_for_query(base, lod, guard_m);
            if (!handle->active_points.empty()) {
                handle->cluster_and_extract_amphitheater(params, lod, vp_cull, b1_m, b2_m);
            }
        }

        if (base.emit_geojson != 0u) {
            handle->format_geojson();
            handle->format_collar_geojson_from(handle->collar_arena, handle->collar_geojson);
            handle->format_world_mask_geojson_from(
                handle->macro_arena.coords_lat_lon,
                handle->macro_arena.ring_starts,
                handle->macro_arena.ring_counts,
                handle->macro_arena.ring_kinds,
                handle->macro_geojson
            );
            handle->format_world_mask_geojson_from(
                handle->upper_arena.coords_lat_lon,
                handle->upper_arena.ring_starts,
                handle->upper_arena.ring_counts,
                handle->upper_arena.ring_kinds,
                handle->upper_geojson
            );

            out_view->mask_geojson_utf8 = handle->mask_geojson.c_str();
            out_view->mask_geojson_len = handle->mask_geojson.size();
            out_view->frontier_geojson_utf8 = handle->frontier_geojson.c_str();
            out_view->frontier_geojson_len = handle->frontier_geojson.size();
            out_view->collar_geojson_utf8 = handle->collar_geojson.c_str();
            out_view->collar_geojson_len = handle->collar_geojson.size();
            out_view->macro_geojson_utf8 = handle->macro_geojson.c_str();
            out_view->macro_geojson_len = handle->macro_geojson.size();
            out_view->upper_geojson_utf8 = handle->upper_geojson.c_str();
            out_view->upper_geojson_len = handle->upper_geojson.size();
        }

        const auto t1 = std::chrono::steady_clock::now();
        out_view->base_mask.coords_lat_lon =
            handle->out_coords_lat_lon.empty() ? nullptr : handle->out_coords_lat_lon.data();
        out_view->base_mask.total_coord_pairs =
            static_cast<uint32_t>(handle->out_coords_lat_lon.size() / 2u);
        out_view->base_mask.ring_count =
            static_cast<uint32_t>(handle->out_ring_starts.size());
        out_view->base_mask.ring_start_indices =
            handle->out_ring_starts.empty() ? nullptr : handle->out_ring_starts.data();
        out_view->base_mask.ring_point_counts =
            handle->out_ring_counts.empty() ? nullptr : handle->out_ring_counts.data();
        out_view->base_mask.ring_kinds =
            handle->out_ring_kinds.empty() ? nullptr : handle->out_ring_kinds.data();

        out_view->collar_mask = handle->collar_arena.as_view();
        out_view->macro_mask = handle->macro_arena.as_view();
        out_view->upper_mask = handle->upper_arena.as_view();
        out_view->resolved_lod = lod;
        out_view->build_time_us = static_cast<uint64_t>(
            std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count()
        );
        return TV_FOG_OK;
    } catch (...) {
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

} // extern "C"

namespace traverse::fog::detail {

std::shared_ptr<const UnionRevision> union_revision(const tv_fog_union_t* handle) noexcept {
    if (!handle || !handle->mask_configured || !handle->privacy_ready || !handle->cells_ready || !handle->exact_ready) return {};
    return handle->revision;
}

bool union_uses_exact_cells(const tv_fog_union_t* handle) noexcept {
    return handle->sdf_source == tv_fog_union_t::SdfSource::Exact ||
           handle->sdf_source == tv_fog_union_t::SdfSource::Bucketed;
}

bool union_has_unpaired_centers(const tv_fog_union_t* handle) noexcept {
    return handle->sdf_source == tv_fog_union_t::SdfSource::Cells && !handle->cells.empty();
}

uint32_t union_input_lod(const tv_fog_union_t* handle) noexcept {
    if (handle->sdf_source == tv_fog_union_t::SdfSource::Exact) return TV_FOG_UNION_LOD_RES10;
    return handle->sdf_source == tv_fog_union_t::SdfSource::Bucketed ? handle->exact_lod : TV_FOG_UNION_LOD_AUTO;
}

std::span<const tv_fog_privacy_circle_t> union_mask(const tv_fog_union_t* handle) noexcept {
    return handle->sdf_circles;
}

double union_exact_inradius_merc(const tv_fog_union_t* handle) noexcept {
    return std::sqrt(handle->min_exact_inradius_sq);
}

double lattice_inradius_merc(uint32_t lod) noexcept {
    return 0.5 * kEarthCircumferenceMercMeters / sharp_hex_world_cols_for_lod(lod);
}

uint32_t union_sdf_lod(tv_fog_union_t* handle, double zoom, uint32_t requested) noexcept {
    return handle->resolve_lod(zoom, requested);
}

bool union_is_privacy_excluded(
    const tv_fog_union_t* handle,
    uint32_t lod,
    double lat_deg,
    double lon_deg,
    const double* vertex_lats,
    const double* vertex_lons,
    uint32_t vertex_count
) noexcept {
    if (handle->is_privacy_excluded(clamp_lat(lat_deg), normalize_lon(lon_deg))) return true;
    if (handle->privacy_circles.empty()) return false;
    if (vertex_count == 0u) {
        return !union_uses_exact_cells(handle) &&
            handle->masked_stamp({clamp_lat(lat_deg), normalize_lon(lon_deg)}, lod, true);
    }
    GeoPt poly[16];
    const double lon0 = normalize_lon(vertex_lons[0]);
    for (uint32_t i = 0; i < vertex_count; ++i) {
        poly[i] = {clamp_lat(vertex_lats[i]), lon0 + wrap_lon_delta(normalize_lon(vertex_lons[i]) - lon0)};
    }
    return handle->is_privacy_excluded(poly, vertex_count);
}

tv_fog_status_t union_build_sharp_rings_for_sdf(
    tv_fog_union_t* handle,
    const tv_fog_union_query_t* query,
    double extra_guard_meters,
    tv_fog_union_view_t* out_view
) noexcept {
    if (handle == nullptr || query == nullptr || out_view == nullptr) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    *out_view = tv_fog_union_view_t{};

    if (!std::isfinite(query->min_lat) || !std::isfinite(query->max_lat) ||
        !std::isfinite(query->min_lon) || !std::isfinite(query->max_lon) ||
        !std::isfinite(query->zoom) ||
        query->min_lat < -90.0 || query->max_lat > 90.0 ||
        query->min_lat > query->max_lat ||
        query->min_lon < -180.0 || query->min_lon > 180.0 ||
        query->max_lon < -180.0 || query->max_lon > 180.0 ||
        query->zoom < 0.0 || query->zoom > 24.0 ||
        query->lod_override > TV_FOG_UNION_LOD_RES10) {
        return TV_FOG_ERR_INVALID_ARG;
    }

    struct RestoreMode {
        tv_fog_union_t* handle;
        uint32_t style;
        ~RestoreMode() {
            handle->building_sdf = false;
            handle->style = style;
        }
    } restore{handle, handle->style};
    handle->building_sdf = true;
    if (union_uses_exact_cells(handle)) {
        const bool indexed = handle->sdf_source == tv_fog_union_t::SdfSource::Bucketed;
        if (indexed) {
            try {
                handle->select_exact_cells(*query, extra_guard_meters);
            } catch (...) {
                return TV_FOG_ERR_OUT_OF_MEMORY;
            }
        }
        if (!handle->has_exact_polygon_snapshot) {
            const auto status = build_exact_rings(handle, out_view, indexed ? &handle->visible_cells : nullptr);
            if (status != TV_FOG_OK) return status;
        }
        const uint32_t lod = handle->resolve_lod(query->zoom, query->lod_override);
        out_view->coords_lat_lon =
            handle->out_coords_lat_lon.empty() ? nullptr : handle->out_coords_lat_lon.data();
        out_view->total_coord_pairs =
            static_cast<uint32_t>(handle->out_coords_lat_lon.size() / 2u);
        out_view->ring_start_indices =
            handle->out_ring_starts.empty() ? nullptr : handle->out_ring_starts.data();
        out_view->ring_point_counts =
            handle->out_ring_counts.empty() ? nullptr : handle->out_ring_counts.data();
        out_view->ring_kinds =
            handle->out_ring_kinds.empty() ? nullptr : handle->out_ring_kinds.data();
        out_view->ring_count = static_cast<uint32_t>(handle->out_ring_starts.size());
        out_view->resolved_lod = lod;
        return TV_FOG_OK;
    }

    try {
        const auto t0 = std::chrono::steady_clock::now();
        const uint32_t lod = handle->resolve_lod(query->zoom, query->lod_override);
        const LodParams params = lod_params_for(lod);

        handle->out_coords_lat_lon.clear();
        handle->out_ring_starts.clear();
        handle->out_ring_counts.clear();
        handle->out_ring_kinds.clear();
        handle->out_facet_segments.clear();
        handle->facets_geojson.clear();
        handle->last_emit_geojson = false;
        handle->active_points.clear();

        if (!handle->buckets.empty()) {
            const double safe_extra = (std::isfinite(extra_guard_meters) && extra_guard_meters > 0.0)
                ? std::min(extra_guard_meters, 50000.0)
                : 0.0;
            const double guard_m = std::max(kGuardBandMeters, safe_extra) + params.radius_m * 2.0;
            handle->collect_active_points_for_query(*query, lod, guard_m);

            if (!handle->active_points.empty()) {
                // INVARIANT: Always extract exact 120-deg sharp-hex M_0 rings (CHAIKIN = 0) and skip facets.
                const ViewportCullBounds empty_facet_vp{91.0, -91.0, 0.0, 0.0, false};
                handle->style = static_cast<uint32_t>(TV_FOG_UNION_STYLE_SHARP_HEX);
                handle->cluster_and_extract(params, lod, empty_facet_vp);
            }
        }

        const auto t1 = std::chrono::steady_clock::now();
        out_view->coords_lat_lon =
            handle->out_coords_lat_lon.empty() ? nullptr : handle->out_coords_lat_lon.data();
        out_view->total_coord_pairs =
            static_cast<uint32_t>(handle->out_coords_lat_lon.size() / 2u);
        out_view->ring_start_indices =
            handle->out_ring_starts.empty() ? nullptr : handle->out_ring_starts.data();
        out_view->ring_point_counts =
            handle->out_ring_counts.empty() ? nullptr : handle->out_ring_counts.data();
        out_view->ring_kinds =
            handle->out_ring_kinds.empty() ? nullptr : handle->out_ring_kinds.data();
        out_view->ring_count = static_cast<uint32_t>(handle->out_ring_starts.size());
        out_view->resolved_lod = lod;
        out_view->build_time_us = static_cast<uint64_t>(
            std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count()
        );
        return TV_FOG_OK;
    } catch (...) {
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

} // namespace traverse::fog::detail
