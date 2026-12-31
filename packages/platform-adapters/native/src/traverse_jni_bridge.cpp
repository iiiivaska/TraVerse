#include <jni.h>
#include "fog_h3_inputs.hpp"

#include "tv_fog_core.h"
#include "tv_fog_volumetric_sdf.h"
#include "tv_gazetteer.h"
#include "tv_rec_core.h"
#include "tv_rec_mobile.h"
#include "tv_route_core.h"
#include "tv_world_tile_router.h"

#include <algorithm>
#include <atomic>
#include <bit>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <memory>
#include <mutex>
#include <shared_mutex>
#include <string>
#include <unordered_map>
#include <vector>

namespace traverse::adapters::jni_detail {

constexpr jsize kMaxPathChars = 4096;
constexpr jsize kMaxTrackPoints = 250000;
constexpr jsize kMaxCircles = 32;
constexpr jsize kMaxWaypoints = 64;
constexpr jsize kMaxFogCells = 200000;
constexpr jsize kMaxDemSamples = 500000;
constexpr jsize kMaxWorldPacks = 256;
constexpr jint kMinTileSizePot = 16;
constexpr jint kMaxTileSizePot = 512;
constexpr jint kMinCloudMultipleTileSize = 192;
constexpr jint kMaxCloudTileSize = 1024;
constexpr size_t kMaxPolylineBytes = static_cast<size_t>(4u) * 1024u * 1024u;

bool is_valid_stipple_tile_size(jint size_px) noexcept {
    return size_px >= kMinTileSizePot && size_px <= kMaxTileSizePot && (size_px & (size_px - 1)) == 0;
}

bool is_valid_cloud_tile_size(jint size_px) noexcept {
    const bool is_pot = size_px >= kMinTileSizePot && size_px <= kMaxCloudTileSize && (size_px & (size_px - 1)) == 0;
    const bool is_mult64 =
        size_px >= kMinCloudMultipleTileSize && size_px <= kMaxCloudTileSize && (size_px % 64) == 0;
    return is_pot || is_mult64;
}

bool is_valid_lat_lon(double lat, double lon) noexcept {
    return std::isfinite(lat) && std::isfinite(lon) &&
           lat >= -90.0 && lat <= 90.0 &&
           lon >= -180.0 && lon <= 180.0;
}

void throw_java_exception(JNIEnv* env, const char* class_name, const char* message) noexcept {
    if (env == nullptr || env->ExceptionCheck()) {
        return;
    }
    jclass ex_class = env->FindClass(class_name);
    if (!env->ExceptionCheck() && ex_class != nullptr) {
        env->ThrowNew(ex_class, message);
        (void)env->ExceptionCheck();
        env->DeleteLocalRef(ex_class);
    }
}

class ScopedJniUtfChars {
public:
    ScopedJniUtfChars(JNIEnv* env, jstring str) noexcept : env_(env), str_(str) {
        if (env_ != nullptr && str_ != nullptr && !env_->ExceptionCheck()) {
            const jsize byte_len = env_->GetStringUTFLength(str_);
            if (!env_->ExceptionCheck() && byte_len > 0 && byte_len <= kMaxPathChars) {
                chars_ = env_->GetStringUTFChars(str_, nullptr);
                if (env_->ExceptionCheck()) {
                    chars_ = nullptr;
                } else if (chars_ != nullptr) {
                    len_ = static_cast<size_t>(byte_len);
                }
            }
        }
    }

    ~ScopedJniUtfChars() noexcept {
        if (chars_ != nullptr && env_ != nullptr && str_ != nullptr) {
            env_->ReleaseStringUTFChars(str_, chars_);
        }
    }

    ScopedJniUtfChars(const ScopedJniUtfChars&) = delete;
    ScopedJniUtfChars& operator=(const ScopedJniUtfChars&) = delete;

    const char* c_str() const noexcept { return chars_; }
    size_t size() const noexcept { return len_; }
    bool valid() const noexcept { return chars_ != nullptr && len_ > 0; }

private:
    JNIEnv* env_ = nullptr;
    jstring str_ = nullptr;
    const char* chars_ = nullptr;
    size_t len_ = 0;
};

struct ScopedWalRecovery {
    tv_rec_wal_recovery_t value{};
    ~ScopedWalRecovery() noexcept { tv_rec_wal_recovery_free(&value); }
};

struct ScopedClippedTrack {
    tv_rec_clipped_track_t value{};
    ~ScopedClippedTrack() noexcept { tv_rec_clipped_track_free(&value); }
};

struct ScopedParsedTrack {
    tv_rec_parsed_track_t value{};
    ~ScopedParsedTrack() noexcept { tv_rec_parsed_track_free(&value); }
};

struct ScopedAnticheatResult {
    tv_rec_anticheat_result_t value{};
    ~ScopedAnticheatResult() noexcept { tv_rec_anticheat_result_free(&value); }
};

struct ScopedRecBuffer {
    tv_rec_buffer_t value{};
    ~ScopedRecBuffer() noexcept { tv_rec_buffer_free(&value); }
};

struct ScopedDemOutputV2 {
    tv_fog_dem_output_v2_t value{};
    ~ScopedDemOutputV2() noexcept { tv_fog_dem_output_v2_free(&value); }
};

struct ScopedWorldTileResult {
    tv_world_tile_result_t value{};
    ~ScopedWorldTileResult() noexcept { tv_world_tile_result_destroy(&value); }
};

class ScopedJniLocalRef {
public:
    ScopedJniLocalRef(JNIEnv* env, jobject ref) noexcept : env_(env), ref_(ref) {}
    ~ScopedJniLocalRef() noexcept {
        if (env_ != nullptr && ref_ != nullptr) {
            env_->DeleteLocalRef(ref_);
        }
    }
    ScopedJniLocalRef(const ScopedJniLocalRef&) = delete;
    ScopedJniLocalRef& operator=(const ScopedJniLocalRef&) = delete;

    jobject get() const noexcept { return ref_; }

private:
    JNIEnv* env_ = nullptr;
    jobject ref_ = nullptr;
};

bool is_safe_jni_path(const char* path, size_t len) noexcept {
    if (path == nullptr || len == 0u || len > static_cast<size_t>(kMaxPathChars)) {
        return false;
    }
    size_t seg_start = 0u;
    for (size_t i = 0u; i <= len; ++i) {
        const char ch = (i < len) ? path[i] : '\0';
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

struct CoordKey {
    uint64_t lat_bits = 0u;
    uint64_t lon_bits = 0u;
    bool operator==(const CoordKey&) const noexcept = default;
};

struct CoordKeyHash {
    size_t operator()(const CoordKey& k) const noexcept {
        return static_cast<size_t>(k.lat_bits ^ (k.lon_bits * 0x9E3779B97F4A7C15ULL));
    }
};

struct PreSampledDemCtx {
    std::unordered_map<CoordKey, double, CoordKeyHash> table;
};

int pre_sampled_dem_lookup(double lat_deg, double lon_deg, void* ctx, double* out_elevation_m) noexcept {
    if (ctx == nullptr || out_elevation_m == nullptr || !is_valid_lat_lon(lat_deg, lon_deg)) {
        return 0;
    }
    const auto& dem = *static_cast<const PreSampledDemCtx*>(ctx);
    const auto it = dem.table.find(CoordKey{std::bit_cast<uint64_t>(lat_deg), std::bit_cast<uint64_t>(lon_deg)});
    if (it == dem.table.end() || !std::isfinite(it->second)) {
        return 0;
    }
    *out_elevation_m = it->second;
    return 1;
}

bool decode_fix_words_array(
    JNIEnv* env,
    jlongArray input,
    std::vector<tv_rec_gps_fix_t>& out_fixes
) {
    out_fixes.clear();
    if (env == nullptr || input == nullptr) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Missing track array");
        return false;
    }
    const jsize n = env->GetArrayLength(input);
    if (env->ExceptionCheck()) return false;
    if (n < 0 || (n % TV_REC_FIX_WORDS) != 0 || (n / TV_REC_FIX_WORDS) > TV_REC_MOBILE_POINT_LIMIT) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid track length");
        return false;
    }
    if (n == 0) {
        return true;
    }
    std::vector<jlong> words(static_cast<size_t>(n));
    env->GetLongArrayRegion(input, 0, n, words.data());
    if (env->ExceptionCheck()) return false;

    out_fixes.reserve(static_cast<size_t>(n) / TV_REC_FIX_WORDS);
    for (size_t i = 0; i < words.size(); i += TV_REC_FIX_WORDS) {
        const auto* p = words.data() + i;
        tv_rec_gps_fix_t fix{};
        fix.timestamp_ms = static_cast<int64_t>(p[0]);
        fix.lat_deg = std::bit_cast<double>(static_cast<int64_t>(p[1]));
        fix.lon_deg = std::bit_cast<double>(static_cast<int64_t>(p[2]));
        fix.altitude_m = std::bit_cast<float>(static_cast<uint32_t>(p[3]));
        fix.horizontal_accuracy_m = std::bit_cast<float>(static_cast<uint32_t>(p[4]));
        fix.speed_mps = std::bit_cast<float>(static_cast<uint32_t>(p[5]));
        fix.segment_index = static_cast<uint32_t>(p[6]);
        fix.flags = static_cast<uint32_t>(p[7]);
        out_fixes.push_back(fix);
    }
    return true;
}

bool build_presampled_dem(
    JNIEnv* env,
    const std::vector<tv_rec_gps_fix_t>& fixes,
    jdoubleArray elevations,
    PreSampledDemCtx& out_ctx,
    bool& has_dem
) {
    has_dem = false;
    out_ctx.table.clear();
    if (elevations == nullptr) {
        return true;
    }
    const jsize elev_len = env->GetArrayLength(elevations);
    if (env->ExceptionCheck()) return false;
    if (static_cast<size_t>(elev_len) != fixes.size()) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Elevation array length must match track length");
        return false;
    }
    if (elev_len == 0) {
        return true;
    }
    std::vector<jdouble> elev_buf(static_cast<size_t>(elev_len));
    env->GetDoubleArrayRegion(elevations, 0, elev_len, elev_buf.data());
    if (env->ExceptionCheck()) return false;

    out_ctx.table.reserve(fixes.size());
    for (size_t i = 0; i < fixes.size(); ++i) {
        const double elev = elev_buf[i];
        if (std::isfinite(elev)) {
            out_ctx.table[CoordKey{
                std::bit_cast<uint64_t>(fixes[i].lat_deg),
                std::bit_cast<uint64_t>(fixes[i].lon_deg)
            }] = elev;
            has_dem = true;
        }
    }
    return true;
}

struct ScopedRouteResponse {
    tv_route_response_t value{};
    ~ScopedRouteResponse() noexcept { tv_route_response_free(&value); }
};

struct ScopedRouteResponseV3 {
    tv_route_response_v3_t value{};
    ~ScopedRouteResponseV3() noexcept { tv_route_response_v3_free(&value); }
};

template <size_t N>
struct ScopedRouteResponseArray {
    tv_route_response_t values[N]{};
    ~ScopedRouteResponseArray() noexcept {
        for (size_t i = 0u; i < N; ++i) {
            tv_route_response_free(&values[i]);
        }
    }
};

template <typename T> struct Publication {};

template <> struct Publication<tv_fog_union_t> {
    bool cells_ready{true};
    bool exact_ready{true};
    bool mask_ready{true};
    bool mask_configured{false};

    bool sdf_ready() const noexcept { return cells_ready && exact_ready && mask_ready && mask_configured; }
};

template <> struct Publication<tv_fog_sdf_session_t> {
    bool published{false};
    jlong paired_owner{0};
};

template <typename T, void (*Closer)(T*)>
class HandleRegistry {
public:
    struct Entry : Publication<T> {
        std::mutex op_mu;
        T* raw = nullptr;

        ~Entry() noexcept {
            if (raw != nullptr) {
                Closer(raw);
                raw = nullptr;
            }
        }
    };

    jlong insert(T* ptr) {
        if (ptr == nullptr) return 0;
        auto entry = std::make_shared<Entry>();
        entry->raw = ptr;
        const jlong id = next_id_.fetch_add(1, std::memory_order_relaxed);
        std::lock_guard<std::mutex> lock(table_mu_);
        entries_.emplace(id, std::move(entry));
        return id;
    }

    std::shared_ptr<Entry> get(jlong id) {
        if (id <= 0) return nullptr;
        std::lock_guard<std::mutex> lock(table_mu_);
        auto it = entries_.find(id);
        return (it != entries_.end()) ? it->second : nullptr;
    }

    bool erase_and_close(jlong id) {
        if (id <= 0) return false;
        std::shared_ptr<Entry> entry;
        {
            std::lock_guard<std::mutex> lock(table_mu_);
            auto it = entries_.find(id);
            if (it == entries_.end()) return false;
            entry = std::move(it->second);
            entries_.erase(it);
        }
        std::lock_guard<std::mutex> op_lock(entry->op_mu);
        if (entry->raw != nullptr) {
            Closer(entry->raw);
            entry->raw = nullptr;
        }
        return true;
    }

private:
    std::atomic<jlong> next_id_{1};
    std::mutex table_mu_;
    std::unordered_map<jlong, std::shared_ptr<Entry>> entries_;
};

void close_wal_raw(tv_rec_wal_t* w) noexcept {
    (void)tv_rec_wal_close(w);
}

void close_actor_raw(tv_route_actor_t* a) noexcept {
    tv_route_actor_close(a);
}

void destroy_fog_raw(tv_fog_prep_t* f) noexcept {
    tv_fog_prep_destroy(f);
}

template <typename T, void (*Closer)(T*)>
class SharedHandleRegistry {
public:
    struct Entry {
        std::shared_mutex op_mu;
        T* raw = nullptr;

        ~Entry() noexcept {
            if (raw != nullptr) {
                Closer(raw);
                raw = nullptr;
            }
        }
    };

    jlong insert(T* ptr) {
        if (ptr == nullptr) return 0;
        auto entry = std::make_shared<Entry>();
        entry->raw = ptr;
        const jlong id = next_id_.fetch_add(1, std::memory_order_relaxed);
        std::lock_guard<std::mutex> lock(table_mu_);
        entries_.emplace(id, std::move(entry));
        return id;
    }

    std::shared_ptr<Entry> get(jlong id) {
        if (id <= 0) return nullptr;
        std::lock_guard<std::mutex> lock(table_mu_);
        auto it = entries_.find(id);
        return (it != entries_.end()) ? it->second : nullptr;
    }

    bool erase_and_close(jlong id) {
        if (id <= 0) return false;
        std::shared_ptr<Entry> entry;
        {
            std::lock_guard<std::mutex> lock(table_mu_);
            auto it = entries_.find(id);
            if (it == entries_.end()) return false;
            entry = std::move(it->second);
            entries_.erase(it);
        }
        std::unique_lock<std::shared_mutex> op_lock(entry->op_mu);
        if (entry->raw != nullptr) {
            Closer(entry->raw);
            entry->raw = nullptr;
        }
        return true;
    }

private:
    std::atomic<jlong> next_id_{1};
    std::mutex table_mu_;
    std::unordered_map<jlong, std::shared_ptr<Entry>> entries_;
};

void destroy_fog_union_raw(tv_fog_union_t* u) noexcept {
    tv_fog_union_destroy(u);
}

void destroy_fog_sdf_session_raw(tv_fog_sdf_session_t* s) noexcept {
    tv_fog_sdf_session_destroy(s);
}

void destroy_world_router_raw(tv_world_tile_router_t* r) noexcept {
    tv_world_tile_router_destroy(r);
}

HandleRegistry<tv_rec_wal_t, close_wal_raw>& wal_registry() {
    static HandleRegistry<tv_rec_wal_t, close_wal_raw> instance;
    return instance;
}

HandleRegistry<tv_route_actor_t, close_actor_raw>& actor_registry() {
    static HandleRegistry<tv_route_actor_t, close_actor_raw> instance;
    return instance;
}

HandleRegistry<tv_fog_prep_t, destroy_fog_raw>& fog_registry() {
    static HandleRegistry<tv_fog_prep_t, destroy_fog_raw> instance;
    return instance;
}

HandleRegistry<tv_fog_union_t, destroy_fog_union_raw>& fog_union_registry() {
    static HandleRegistry<tv_fog_union_t, destroy_fog_union_raw> instance;
    return instance;
}

HandleRegistry<tv_fog_sdf_session_t, destroy_fog_sdf_session_raw>& fog_sdf_registry() {
    static HandleRegistry<tv_fog_sdf_session_t, destroy_fog_sdf_session_raw> instance;
    return instance;
}

void pack_sdf_grid_meta(
    const tv_fog_sdf_grid_meta_t& meta,
    jdouble out_dmeta[11],
    jlong out_lmeta_tail[6]
) noexcept {
    out_dmeta[0] = meta.anchor_lat_deg;
    out_dmeta[1] = meta.anchor_lon_deg;
    out_dmeta[2] = meta.width_meters;
    out_dmeta[3] = meta.height_meters;
    out_dmeta[4] = meta.meters_per_texel;
    out_dmeta[5] = meta.dissolve_width_meters;
    out_dmeta[6] = meta.subtexel_guard_meters;
    out_dmeta[7] = meta.min_lat_deg;
    out_dmeta[8] = meta.max_lat_deg;
    out_dmeta[9] = meta.min_lon_deg;
    out_dmeta[10] = meta.max_lon_deg;

    out_lmeta_tail[0] = static_cast<jlong>(meta.width_px);
    out_lmeta_tail[1] = static_cast<jlong>(meta.height_px);
    out_lmeta_tail[2] = static_cast<jlong>(meta.resolved_lod);
    out_lmeta_tail[3] = static_cast<jlong>(meta.source_ring_count);
    out_lmeta_tail[4] = static_cast<jlong>(meta.generation_id);
    out_lmeta_tail[5] = static_cast<jlong>(meta.build_time_us);
}

SharedHandleRegistry<tv_world_tile_router_t, destroy_world_router_raw>& world_router_registry() {
    static SharedHandleRegistry<tv_world_tile_router_t, destroy_world_router_raw> instance;
    return instance;
}

jstring new_sanitized_ascii_jstring(JNIEnv* env, const char* raw) {
    if (env == nullptr || env->ExceptionCheck() || raw == nullptr) {
        return nullptr;
    }
    const size_t raw_len = std::min(std::strlen(raw), kMaxPolylineBytes);
    std::string sanitized;
    sanitized.reserve(raw_len);
    for (size_t i = 0; i < raw_len; ++i) {
        const auto ch = static_cast<unsigned char>(raw[i]);
        sanitized.push_back((ch >= 0x20u && ch <= 0x7Eu) ? static_cast<char>(ch) : '?');
    }
    // INVARIANT: NewStringUTF receives strictly valid 7-bit ASCII so ART never aborts on invalid Modified UTF-8.
    return env->NewStringUTF(sanitized.c_str());
}

jlongArray new_long_array(JNIEnv* env, const std::vector<jlong>& words) {
    auto result = env->NewLongArray(static_cast<jsize>(words.size()));
    if (env->ExceptionCheck() || !result) return nullptr;
    if (!words.empty()) {
        env->SetLongArrayRegion(result, 0, static_cast<jsize>(words.size()), words.data());
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(result);
            return nullptr;
        }
    }
    return result;
}

tv_rec_status_t collect_track(int format, const int64_t* words, size_t count, void* ctx) {
    auto& output = *static_cast<std::vector<jlong>*>(ctx);
    output.push_back(format);
    output.push_back(static_cast<jlong>(count / TV_REC_FIX_WORDS));
    if (count) output.insert(output.end(), words, words + count);
    return TV_REC_OK;
}

jlongArray import_tracks(JNIEnv* env, jint fd, int format) {
    try {
        std::vector<jlong> output{TV_REC_OK};
        const auto status = tv_rec_import_track_words_fd(fd, format, collect_track, &output);
        if (status != TV_REC_OK) output.assign(1, status);
        return new_long_array(env, output);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Import allocation failed");
        return nullptr;
    }
}

jstring route_compute_impl(
    JNIEnv* env,
    jlong handle,
    jdoubleArray waypoint_lat_lons,
    jdouble search_cutoff_m,
    jdouble steps_factor,
    tv_route_costing_t costing,
    jdoubleArray out_metrics
) {
    if (env == nullptr || waypoint_lat_lons == nullptr || out_metrics == nullptr) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Route arrays must not be null");
        return nullptr;
    }
    const jsize wp_len = env->GetArrayLength(waypoint_lat_lons);
    const jsize metrics_len = env->GetArrayLength(out_metrics);
    if (wp_len < 4 || (wp_len % 2) != 0 || (wp_len / 2) > kMaxWaypoints || metrics_len < 5) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Waypoint or metrics array bounds invalid");
        return nullptr;
    }
    if (!std::isfinite(search_cutoff_m) || search_cutoff_m <= 0.0 ||
        !std::isfinite(steps_factor) || steps_factor <= 0.0) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid routing cutoff or steps factor");
        return nullptr;
    }

    std::vector<jdouble> wp_buf(static_cast<size_t>(wp_len));
    env->GetDoubleArrayRegion(waypoint_lat_lons, 0, wp_len, wp_buf.data());
    if (env->ExceptionCheck()) return nullptr;

    const jsize wp_count = wp_len / 2;
    std::vector<tv_route_coord_t> coords(static_cast<size_t>(wp_count));
    for (jsize i = 0; i < wp_count; ++i) {
        const double lat = wp_buf[static_cast<size_t>(i) * 2u];
        const double lon = wp_buf[static_cast<size_t>(i) * 2u + 1u];
        if (!is_valid_lat_lon(lat, lon)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid waypoint coordinate");
            return nullptr;
        }
        coords[static_cast<size_t>(i)] = tv_route_coord_t{lat, lon};
    }

    jdouble metrics[5] = {static_cast<jdouble>(TV_ROUTE_ERR_INVALID_ARG), 0.0, 0.0, 0.0, 0.0};
    auto entry = actor_registry().get(handle);
    if (!entry) {
        env->SetDoubleArrayRegion(out_metrics, 0, 5, metrics);
        return nullptr;
    }

    ScopedRouteResponse resp;
    tv_route_status_t st = TV_ROUTE_ERR_INVALID_ARG;
    {
        std::lock_guard<std::mutex> lock(entry->op_mu);
        if (entry->raw != nullptr) {
            tv_route_request_t req{};
            req.waypoints = coords.data();
            req.waypoint_count = coords.size();
            req.costing = costing;
            req.search_cutoff_m = std::min(search_cutoff_m, TV_ROUTE_MAX_SEARCH_CUTOFF_M);
            req.steps_factor = steps_factor;
            st = tv_route_actor_route(entry->raw, &req, &resp.value);
        }
    }

    metrics[0] = static_cast<jdouble>(st);
    metrics[1] = resp.value.distance_m;
    metrics[2] = resp.value.duration_s;
    metrics[3] = resp.value.max_snap_distance_m;
    metrics[4] = static_cast<jdouble>(resp.value.tiles_traversed);
    env->SetDoubleArrayRegion(out_metrics, 0, 5, metrics);
    if (env->ExceptionCheck() || st != TV_ROUTE_OK || resp.value.polyline6 == nullptr) {
        return nullptr;
    }
    return new_sanitized_ascii_jstring(env, resp.value.polyline6);
}

bool decode_route_costing(jint code, tv_route_costing_t& out) noexcept {
    switch (code) {
        case static_cast<jint>(TV_ROUTE_COSTING_BICYCLE):
            out = TV_ROUTE_COSTING_BICYCLE;
            return true;
        case static_cast<jint>(TV_ROUTE_COSTING_BICYCLE_ROAD):
            out = TV_ROUTE_COSTING_BICYCLE_ROAD;
            return true;
        case static_cast<jint>(TV_ROUTE_COSTING_BICYCLE_GRAVEL):
            out = TV_ROUTE_COSTING_BICYCLE_GRAVEL;
            return true;
        case static_cast<jint>(TV_ROUTE_COSTING_BICYCLE_MTB):
            out = TV_ROUTE_COSTING_BICYCLE_MTB;
            return true;
        case static_cast<jint>(TV_ROUTE_COSTING_BICYCLE_CITY):
            out = TV_ROUTE_COSTING_BICYCLE_CITY;
            return true;
        default:
            return false;
    }
}

bool decode_road_pref(jint code, tv_route_road_pref_t& out) noexcept {
    switch (code) {
        case static_cast<jint>(TV_ROUTE_ROAD_BIKE_PATHS_QUIET):
            out = TV_ROUTE_ROAD_BIKE_PATHS_QUIET;
            return true;
        case static_cast<jint>(TV_ROUTE_ROAD_FAST_ROADS):
            out = TV_ROUTE_ROAD_FAST_ROADS;
            return true;
        case static_cast<jint>(TV_ROUTE_ROAD_MIXED_TRAILS):
            out = TV_ROUTE_ROAD_MIXED_TRAILS;
            return true;
        default:
            return false;
    }
}

bool decode_opt_mode(jint code, tv_route_opt_mode_t& out) noexcept {
    switch (code) {
        case static_cast<jint>(TV_ROUTE_OPT_FASTEST):
            out = TV_ROUTE_OPT_FASTEST;
            return true;
        case static_cast<jint>(TV_ROUTE_OPT_FLATTEST):
            out = TV_ROUTE_OPT_FLATTEST;
            return true;
        case static_cast<jint>(TV_ROUTE_OPT_MORE_FOG):
            out = TV_ROUTE_OPT_MORE_FOG;
            return true;
        default:
            return false;
    }
}

bool decode_language(jint code, tv_route_language_t& out) noexcept {
    switch (code) {
        case static_cast<jint>(TV_ROUTE_LANG_RU):
            out = TV_ROUTE_LANG_RU;
            return true;
        case static_cast<jint>(TV_ROUTE_LANG_EN):
            out = TV_ROUTE_LANG_EN;
            return true;
        default:
            return false;
    }
}

void append_le_u16(std::vector<uint8_t>& out, uint16_t v) {
    out.push_back(static_cast<uint8_t>(v & 0xFFu));
    out.push_back(static_cast<uint8_t>((v >> 8u) & 0xFFu));
}

void append_le_u32(std::vector<uint8_t>& out, uint32_t v) {
    out.push_back(static_cast<uint8_t>(v & 0xFFu));
    out.push_back(static_cast<uint8_t>((v >> 8u) & 0xFFu));
    out.push_back(static_cast<uint8_t>((v >> 16u) & 0xFFu));
    out.push_back(static_cast<uint8_t>((v >> 24u) & 0xFFu));
}

void append_le_u64(std::vector<uint8_t>& out, uint64_t v) {
    append_le_u32(out, static_cast<uint32_t>(v & 0xFFFFFFFFu));
    append_le_u32(out, static_cast<uint32_t>((v >> 32u) & 0xFFFFFFFFu));
}

bool build_fog_union_payload_bytes(
    const tv_fog_union_view_t& view,
    const tv_fog_union_facets_view_t& facets,
    bool include_rings,
    std::vector<uint8_t>& out_payload
) {
    out_payload.clear();
    const size_t mask_len = (view.mask_geojson_utf8 != nullptr) ? view.mask_geojson_len : 0u;
    const size_t frontier_len = (view.frontier_geojson_utf8 != nullptr) ? view.frontier_geojson_len : 0u;
    const size_t facets_len = (facets.facets_geojson_utf8 != nullptr) ? facets.facets_geojson_len : 0u;

    constexpr size_t kBaseHeaderBytes = 13u;
    const size_t max_jsize = static_cast<size_t>(std::numeric_limits<jsize>::max());
    if (mask_len > max_jsize - kBaseHeaderBytes ||
        frontier_len > max_jsize - kBaseHeaderBytes - mask_len ||
        facets_len > max_jsize - kBaseHeaderBytes - mask_len - frontier_len) {
        return false;
    }

    size_t total_bytes = kBaseHeaderBytes + mask_len + frontier_len + facets_len;
    const size_t pair_count =
        (include_rings && view.coords_lat_lon != nullptr) ? static_cast<size_t>(view.total_coord_pairs) : 0u;
    const size_t ring_count =
        (include_rings && view.ring_start_indices != nullptr && view.ring_point_counts != nullptr && view.ring_kinds != nullptr)
            ? static_cast<size_t>(view.ring_count)
            : 0u;
    const size_t facet_seg_count =
        (include_rings && facets.facet_segments_lat_lon != nullptr)
            ? static_cast<size_t>(facets.facet_segment_count)
            : 0u;

    if (include_rings) {
        const size_t ring_extra = 12u + pair_count * 16u + ring_count * 9u + facet_seg_count * 32u;
        if (ring_extra > max_jsize - total_bytes) {
            return false;
        }
        total_bytes += ring_extra;
    }

    out_payload.reserve(total_bytes);
    append_le_u32(out_payload, static_cast<uint32_t>(mask_len));
    if (mask_len > 0u) {
        const auto* p = reinterpret_cast<const uint8_t*>(view.mask_geojson_utf8);
        out_payload.insert(out_payload.end(), p, p + mask_len);
    }
    append_le_u32(out_payload, static_cast<uint32_t>(frontier_len));
    if (frontier_len > 0u) {
        const auto* p = reinterpret_cast<const uint8_t*>(view.frontier_geojson_utf8);
        out_payload.insert(out_payload.end(), p, p + frontier_len);
    }
    append_le_u32(out_payload, static_cast<uint32_t>(facets_len));
    if (facets_len > 0u) {
        const auto* p = reinterpret_cast<const uint8_t*>(facets.facets_geojson_utf8);
        out_payload.insert(out_payload.end(), p, p + facets_len);
    }
    out_payload.push_back(include_rings ? 1u : 0u);

    if (include_rings) {
        append_le_u32(out_payload, static_cast<uint32_t>(pair_count));
        const size_t coord_doubles = pair_count * 2u;
        for (size_t i = 0u; i < coord_doubles; ++i) {
            append_le_u64(out_payload, std::bit_cast<uint64_t>(view.coords_lat_lon[i]));
        }
        append_le_u32(out_payload, static_cast<uint32_t>(ring_count));
        for (size_t i = 0u; i < ring_count; ++i) {
            append_le_u32(out_payload, view.ring_start_indices[i]);
        }
        for (size_t i = 0u; i < ring_count; ++i) {
            append_le_u32(out_payload, view.ring_point_counts[i]);
        }
        if (ring_count > 0u) {
            out_payload.insert(out_payload.end(), view.ring_kinds, view.ring_kinds + ring_count);
        }
        append_le_u32(out_payload, static_cast<uint32_t>(facet_seg_count));
        const size_t facet_doubles = facet_seg_count * 4u;
        for (size_t i = 0u; i < facet_doubles; ++i) {
            append_le_u64(out_payload, std::bit_cast<uint64_t>(facets.facet_segments_lat_lon[i]));
        }
    }
    return true;
}

bool build_amphitheater_payload_bytes(
    const tv_fog_amphitheater_view_t& view,
    const tv_fog_union_facets_view_t& facets,
    std::vector<uint8_t>& out_payload
) {
    out_payload.clear();
    const char* const ptrs[6] = {
        view.mask_geojson_utf8,
        view.frontier_geojson_utf8,
        view.collar_geojson_utf8,
        view.macro_geojson_utf8,
        view.upper_geojson_utf8,
        facets.facets_geojson_utf8,
    };
    const size_t lens[6] = {
        (view.mask_geojson_utf8 != nullptr) ? view.mask_geojson_len : 0u,
        (view.frontier_geojson_utf8 != nullptr) ? view.frontier_geojson_len : 0u,
        (view.collar_geojson_utf8 != nullptr) ? view.collar_geojson_len : 0u,
        (view.macro_geojson_utf8 != nullptr) ? view.macro_geojson_len : 0u,
        (view.upper_geojson_utf8 != nullptr) ? view.upper_geojson_len : 0u,
        (facets.facets_geojson_utf8 != nullptr) ? facets.facets_geojson_len : 0u,
    };

    constexpr size_t kHeaderBytes = static_cast<size_t>(6u) * static_cast<size_t>(4u);
    const size_t max_jsize = static_cast<size_t>(std::numeric_limits<jsize>::max());
    size_t total_bytes = kHeaderBytes;
    for (size_t i = 0u; i < 6u; ++i) {
        if (lens[i] > max_jsize - total_bytes) {
            return false;
        }
        total_bytes += lens[i];
    }

    out_payload.reserve(total_bytes);
    for (size_t i = 0u; i < 6u; ++i) {
        append_le_u32(out_payload, static_cast<uint32_t>(lens[i]));
        if (lens[i] > 0u) {
            const auto* p = reinterpret_cast<const uint8_t*>(ptrs[i]);
            out_payload.insert(out_payload.end(), p, p + lens[i]);
        }
    }
    return true;
}

size_t bounded_cstr_len(const char* s, size_t max_len) noexcept {
    if (s == nullptr) return 0u;
    size_t len = 0u;
    while (len < max_len && s[len] != '\0') {
        ++len;
    }
    return len;
}

}  // namespace traverse::adapters::jni_detail

using namespace traverse::adapters::jni_detail;

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* /*vm*/, void* /*reserved*/) {
    return JNI_VERSION_1_6;
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_recAbiVersionNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    return static_cast<jint>(tv_rec_abi_version());
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_recH3PinMajorNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    return static_cast<jint>(tv_rec_h3_pin_major());
}

JNIEXPORT jlong JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walOpenNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jstring path
) {
    try {
        if (env == nullptr || path == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "WAL path must not be null");
            return 0;
        }
        ScopedJniUtfChars utf(env, path);
        if (!utf.valid()) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "WAL path length out of bounds");
            return 0;
        }
        tv_rec_wal_t* wal = nullptr;
        const tv_rec_status_t st = tv_rec_wal_open(utf.c_str(), &wal);
        if (st != TV_REC_OK || wal == nullptr) {
            return 0;
        }
        return wal_registry().insert(wal);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native WAL open failure");
        return 0;
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walAppendFixNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jlong timestamp_ms,
    jdouble lat_deg,
    jdouble lon_deg,
    jfloat altitude_m,
    jfloat accuracy_m,
    jfloat speed_mps,
    jint segment_index,
    jint flags
) {
    try {
        if (timestamp_ms < 0 || !is_valid_lat_lon(lat_deg, lon_deg) || segment_index < 0) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid GPS fix parameters");
            return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        }
        if (std::isfinite(accuracy_m) && accuracy_m < 0.0f) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Negative horizontal accuracy");
            return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        }
        if (std::isfinite(speed_mps) && speed_mps < 0.0f) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Negative speed");
            return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        }
        auto entry = wal_registry().get(handle);
        if (!entry) {
            return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        }
        std::lock_guard<std::mutex> lock(entry->op_mu);
        if (entry->raw == nullptr) {
            return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        }
        tv_rec_gps_fix_t fix{};
        fix.timestamp_ms = static_cast<int64_t>(timestamp_ms);
        fix.lat_deg = lat_deg;
        fix.lon_deg = lon_deg;
        fix.altitude_m = altitude_m;
        fix.horizontal_accuracy_m = std::isfinite(accuracy_m) ? accuracy_m : 0.0f;
        fix.speed_mps = speed_mps;
        fix.segment_index = static_cast<uint32_t>(segment_index);
        fix.flags = static_cast<uint32_t>(flags);
        return static_cast<jint>(tv_rec_wal_append_fix(entry->raw, &fix));
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native WAL append failure");
        return static_cast<jint>(TV_REC_ERR_IO);
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walCloseNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle
) {
    try {
        return wal_registry().erase_and_close(handle)
            ? static_cast<jint>(TV_REC_OK)
            : static_cast<jint>(TV_REC_ERR_INVALID_ARG);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native WAL close failure");
        return static_cast<jint>(TV_REC_ERR_IO);
    }
}

JNIEXPORT jdoubleArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walRecoverNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jstring path,
    jlong gap_break_ms
) {
    try {
        if (env == nullptr || path == nullptr || gap_break_ms < 0) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid WAL recovery arguments");
            return nullptr;
        }
        ScopedJniUtfChars utf(env, path);
        if (!utf.valid()) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "WAL path out of bounds");
            return nullptr;
        }
        ScopedWalRecovery rec;
        const tv_rec_status_t st = tv_rec_wal_recover(
            utf.c_str(),
            static_cast<uint64_t>(gap_break_ms),
            &rec.value
        );
        const size_t fix_count = (st == TV_REC_OK) ? rec.value.fix_count : 0u;
        if (fix_count > static_cast<size_t>(kMaxTrackPoints)) {
            throw_java_exception(env, "java/lang/IllegalStateException", "Recovered WAL exceeds max track point cap");
            return nullptr;
        }

        // Packed layout: [status, formatVersion, segmentCount, gapBreakCount, fixCount, ...7 doubles/fix]
        const jsize out_len = static_cast<jsize>(5u + fix_count * 7u);
        std::vector<jdouble> packed(static_cast<size_t>(out_len), 0.0);
        packed[0] = static_cast<jdouble>(st);
        packed[1] = static_cast<jdouble>(rec.value.format_version);
        packed[2] = static_cast<jdouble>(rec.value.segment_count);
        packed[3] = static_cast<jdouble>(rec.value.gap_break_count);
        packed[4] = static_cast<jdouble>(fix_count);
        for (size_t i = 0; i < fix_count; ++i) {
            const tv_rec_gps_fix_t& f = rec.value.fixes[i];
            const size_t base = 5u + i * 7u;
            packed[base + 0u] = static_cast<jdouble>(f.timestamp_ms);
            packed[base + 1u] = f.lat_deg;
            packed[base + 2u] = f.lon_deg;
            packed[base + 3u] = static_cast<jdouble>(f.altitude_m);
            packed[base + 4u] = static_cast<jdouble>(f.horizontal_accuracy_m);
            packed[base + 5u] = static_cast<jdouble>(f.speed_mps);
            packed[base + 6u] = static_cast<jdouble>(f.segment_index);
        }

        jdoubleArray out = env->NewDoubleArray(out_len);
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        env->SetDoubleArrayRegion(out, 0, out_len, packed.data());
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(out);
            return nullptr;
        }
        return out;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native WAL recovery failure");
        return nullptr;
    }
}

JNIEXPORT jdoubleArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_clipCirclesNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlongArray point_timestamps,
    jdoubleArray point_coords,
    jfloatArray point_meta,
    jintArray point_segments,
    jdoubleArray circles_arr,
    jdouble min_trim_m,
    jdouble max_trim_m,
    jlong seed
) {
    try {
        if (env == nullptr || point_timestamps == nullptr || point_coords == nullptr ||
            point_meta == nullptr || point_segments == nullptr || circles_arr == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Clip arrays must not be null");
            return nullptr;
        }
        if (!std::isfinite(min_trim_m) || !std::isfinite(max_trim_m) ||
            min_trim_m < 0.0 || max_trim_m < min_trim_m) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid trim bounds");
            return nullptr;
        }

        const jsize point_count = env->GetArrayLength(point_timestamps);
        const jsize coords_len = env->GetArrayLength(point_coords);
        const jsize meta_len = env->GetArrayLength(point_meta);
        const jsize seg_len = env->GetArrayLength(point_segments);
        const jsize circles_len = env->GetArrayLength(circles_arr);

        if (point_count <= 0 || point_count > kMaxTrackPoints ||
            coords_len != point_count * 2 || meta_len != point_count * 3 || seg_len != point_count) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Track point array lengths out of bounds");
            return nullptr;
        }
        if (circles_len <= 0 || (circles_len % 3) != 0 || (circles_len / 3) > kMaxCircles) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Circle array length out of bounds");
            return nullptr;
        }

        std::vector<jlong> ts_buf(static_cast<size_t>(point_count));
        std::vector<jdouble> coords_buf(static_cast<size_t>(coords_len));
        std::vector<jfloat> meta_buf(static_cast<size_t>(meta_len));
        std::vector<jint> seg_buf(static_cast<size_t>(seg_len));
        std::vector<jdouble> circles_buf(static_cast<size_t>(circles_len));

        env->GetLongArrayRegion(point_timestamps, 0, point_count, ts_buf.data());
        if (env->ExceptionCheck()) return nullptr;
        env->GetDoubleArrayRegion(point_coords, 0, coords_len, coords_buf.data());
        if (env->ExceptionCheck()) return nullptr;
        env->GetFloatArrayRegion(point_meta, 0, meta_len, meta_buf.data());
        if (env->ExceptionCheck()) return nullptr;
        env->GetIntArrayRegion(point_segments, 0, seg_len, seg_buf.data());
        if (env->ExceptionCheck()) return nullptr;
        env->GetDoubleArrayRegion(circles_arr, 0, circles_len, circles_buf.data());
        if (env->ExceptionCheck()) return nullptr;

        std::vector<tv_rec_gps_fix_t> native_points(static_cast<size_t>(point_count));
        for (jsize i = 0; i < point_count; ++i) {
            const double lat = coords_buf[static_cast<size_t>(i) * 2u];
            const double lon = coords_buf[static_cast<size_t>(i) * 2u + 1u];
            if (ts_buf[static_cast<size_t>(i)] < 0 || !is_valid_lat_lon(lat, lon) || seg_buf[static_cast<size_t>(i)] < 0) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid coordinate or timestamp in track");
                return nullptr;
            }
            tv_rec_gps_fix_t fix{};
            fix.timestamp_ms = static_cast<int64_t>(ts_buf[static_cast<size_t>(i)]);
            fix.lat_deg = lat;
            fix.lon_deg = lon;
            fix.altitude_m = meta_buf[static_cast<size_t>(i) * 3u];
            fix.horizontal_accuracy_m = meta_buf[static_cast<size_t>(i) * 3u + 1u];
            fix.speed_mps = meta_buf[static_cast<size_t>(i) * 3u + 2u];
            fix.segment_index = static_cast<uint32_t>(seg_buf[static_cast<size_t>(i)]);
            native_points[static_cast<size_t>(i)] = fix;
        }

        const jsize circle_count = circles_len / 3;
        std::vector<tv_rec_circle_t> native_circles(static_cast<size_t>(circle_count));
        for (jsize c = 0; c < circle_count; ++c) {
            const double clat = circles_buf[static_cast<size_t>(c) * 3u];
            const double clon = circles_buf[static_cast<size_t>(c) * 3u + 1u];
            const double rad = circles_buf[static_cast<size_t>(c) * 3u + 2u];
            if (!is_valid_lat_lon(clat, clon) || !std::isfinite(rad) || rad <= 0.0) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid clip circle parameters");
                return nullptr;
            }
            native_circles[static_cast<size_t>(c)] = tv_rec_circle_t{clat, clon, rad};
        }

        tv_rec_clip_config_t cfg{};
        cfg.seed = static_cast<uint64_t>(seed);
        cfg.min_trim_m = min_trim_m;
        cfg.max_trim_m = max_trim_m;

        ScopedClippedTrack clipped;
        const tv_rec_status_t st = tv_rec_clip_circles(
            native_points.data(),
            native_points.size(),
            native_circles.data(),
            native_circles.size(),
            &cfg,
            &clipped.value
        );

        const size_t out_pts = (st == TV_REC_OK) ? clipped.value.point_count : 0u;
        if (out_pts > static_cast<size_t>(kMaxTrackPoints) * 2u) {
            throw_java_exception(env, "java/lang/IllegalStateException", "Clipped track exceeds max point cap");
            return nullptr;
        }
        const jsize out_len = static_cast<jsize>(4u + out_pts * 7u);
        std::vector<jdouble> packed(static_cast<size_t>(out_len), 0.0);
        packed[0] = static_cast<jdouble>(st);
        packed[1] = clipped.value.applied_trim_m;
        packed[2] = static_cast<jdouble>(clipped.value.segment_count);
        packed[3] = static_cast<jdouble>(out_pts);
        for (size_t i = 0; i < out_pts; ++i) {
            const tv_rec_gps_fix_t& f = clipped.value.points[i];
            const size_t base = 4u + i * 7u;
            packed[base + 0u] = static_cast<jdouble>(f.timestamp_ms);
            packed[base + 1u] = f.lat_deg;
            packed[base + 2u] = f.lon_deg;
            packed[base + 3u] = static_cast<jdouble>(f.altitude_m);
            packed[base + 4u] = static_cast<jdouble>(f.horizontal_accuracy_m);
            packed[base + 5u] = static_cast<jdouble>(f.speed_mps);
            packed[base + 6u] = static_cast<jdouble>(f.segment_index);
        }

        jdoubleArray out = env->NewDoubleArray(out_len);
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        env->SetDoubleArrayRegion(out, 0, out_len, packed.data());
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(out);
            return nullptr;
        }
        return out;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native circle clip failure");
        return nullptr;
    }
}

JNIEXPORT jlong JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_latLngToCellNative(
    JNIEnv* env, jclass, jdouble lat, jdouble lon, jint resolution) {
    uint64_t cell = 0;
    if (tv_rec_lat_lng_to_cell(lat, lon, resolution, &cell) != TV_REC_OK)
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid H3 coordinate or resolution");
    return static_cast<jlong>(cell);
}

JNIEXPORT jlong JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellToParentNative(
    JNIEnv* env, jclass, jlong cell, jint resolution) {
    uint64_t parent = 0;
    if (tv_rec_cell_to_parent(cell, resolution, &parent) != TV_REC_OK)
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid H3 cell or parent resolution");
    return static_cast<jlong>(parent);
}

JNIEXPORT jdoubleArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellToLatLngNative(JNIEnv* env, jclass, jlong cell) {
    jdouble coords[2];
    if (tv_rec_cell_to_lat_lng(cell, &coords[0], &coords[1]) != TV_REC_OK) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid H3 cell");
        return nullptr;
    }
    auto result = env->NewDoubleArray(2);
    if (env->ExceptionCheck() || !result) return nullptr;
    env->SetDoubleArrayRegion(result, 0, 2, coords);
    return env->ExceptionCheck() ? nullptr : result;
}

JNIEXPORT jlongArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_trackToCellsNative(
    JNIEnv* env, jclass, jlongArray input, jint resolution, jboolean confirmed_descent) {
    try {
        if (!input) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Missing track array");
            return nullptr;
        }
        const auto n = env->GetArrayLength(input);
        if (env->ExceptionCheck()) return nullptr;
        if (n < 0 || n % TV_REC_FIX_WORDS || n / TV_REC_FIX_WORDS > TV_REC_MOBILE_POINT_LIMIT) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid track length");
            return nullptr;
        }
        std::vector<jlong> words(n);
        if (n) {
            env->GetLongArrayRegion(input, 0, n, words.data());
            if (env->ExceptionCheck()) return nullptr;
        }
        std::vector<int64_t> native_words(words.begin(), words.end());
        uint64_t* cells = nullptr;
        size_t count = 0;
        auto status = tv_rec_track_words_to_cells(native_words.data(), n, resolution, confirmed_descent == JNI_TRUE, &cells, &count);
        std::unique_ptr<uint64_t, decltype(&tv_rec_cellset_free)> cleanup(cells, tv_rec_cellset_free);
        if (status != TV_REC_OK) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Track indexing failed");
            return nullptr;
        }
        std::vector<jlong> result;
        if (count) result.assign(cells, cells + count);
        return new_long_array(env, result);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Track indexing allocation failed");
        return nullptr;
    }
}

JNIEXPORT jlongArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_gridDiskK1Native(
    JNIEnv* env, jclass, jlong cell) {
    try {
        uint64_t disk[7] = {};
        size_t count = 0u;
        if (tv_rec_grid_disk_k1(static_cast<uint64_t>(cell), disk, 7u, &count) != TV_REC_OK) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid H3 cell for gridDiskK1");
            return nullptr;
        }
        std::vector<jlong> out(count);
        for (size_t i = 0; i < count; ++i) {
            out[i] = static_cast<jlong>(disk[i]);
        }
        return new_long_array(env, out);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "gridDiskK1 allocation failed");
        return nullptr;
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellsToFogInputsBatchNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlongArray cell_ids,
    jlongArray out_res7_parents,
    jlongArray out_res8_parents,
    jdoubleArray out_lat_deg,
    jdoubleArray out_lon_deg
) {
    try {
        if (env == nullptr || cell_ids == nullptr || out_res7_parents == nullptr ||
            out_res8_parents == nullptr || out_lat_deg == nullptr || out_lon_deg == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Batch H3 arrays must not be null");
            return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        }

        const jsize count = env->GetArrayLength(cell_ids);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        const jsize r7_len = env->GetArrayLength(out_res7_parents);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        const jsize r8_len = env->GetArrayLength(out_res8_parents);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        const jsize lat_len = env->GetArrayLength(out_lat_deg);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        const jsize lon_len = env->GetArrayLength(out_lon_deg);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_REC_ERR_INVALID_ARG);

        if (count < 0 || count > kMaxFogCells ||
            r7_len < count || r8_len < count || lat_len < count || lon_len < count) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Batch H3 array lengths out of bounds");
            return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        }
        if (count == 0) {
            return static_cast<jint>(TV_REC_OK);
        }

        const auto n = static_cast<size_t>(count);
        std::vector<jlong> raw_ids(n);
        env->GetLongArrayRegion(cell_ids, 0, count, raw_ids.data());
        if (env->ExceptionCheck()) return static_cast<jint>(TV_REC_ERR_INVALID_ARG);

        std::vector<uint64_t> u64_ids(n);
        for (size_t i = 0u; i < n; ++i) {
            u64_ids[i] = static_cast<uint64_t>(raw_ids[i]);
        }

        std::vector<tv_rec_fog_cell_resolved_t> resolved(n);
        const tv_rec_status_t st = tv_rec_cells_to_fog_inputs_batch(
            u64_ids.data(),
            n,
            resolved.data()
        );
        if (st != TV_REC_OK) {
            return static_cast<jint>(st);
        }

        std::vector<jlong> res7(n);
        std::vector<jlong> res8(n);
        std::vector<jdouble> lats(n);
        std::vector<jdouble> lons(n);
        for (size_t i = 0u; i < n; ++i) {
            res7[i] = static_cast<jlong>(resolved[i].res7_parent);
            res8[i] = static_cast<jlong>(resolved[i].res8_parent);
            lats[i] = resolved[i].center_lat;
            lons[i] = resolved[i].center_lon;
        }

        env->SetLongArrayRegion(out_res7_parents, 0, count, res7.data());
        if (env->ExceptionCheck()) return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        env->SetLongArrayRegion(out_res8_parents, 0, count, res8.data());
        if (env->ExceptionCheck()) return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        env->SetDoubleArrayRegion(out_lat_deg, 0, count, lats.data());
        if (env->ExceptionCheck()) return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        env->SetDoubleArrayRegion(out_lon_deg, 0, count, lons.data());
        if (env->ExceptionCheck()) return static_cast<jint>(TV_REC_ERR_INVALID_ARG);

        return static_cast<jint>(TV_REC_OK);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Batch H3 allocation failed");
        return static_cast<jint>(TV_REC_ERR_OUT_OF_MEMORY);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native batch H3 failure");
        return static_cast<jint>(TV_REC_ERR_INVALID_ARG);
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_zstdDecompressNative(
    JNIEnv* env, jclass, jbyteArray src, jint max_output_bytes) {
    try {
        constexpr jint kMaxZstdOut = 64 * 1024 * 1024;
        if (env == nullptr || src == nullptr || max_output_bytes <= 0 || max_output_bytes > kMaxZstdOut) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid Zstandard decompression arguments");
            return nullptr;
        }
        const jsize src_len = env->GetArrayLength(src);
        if (env->ExceptionCheck()) return nullptr;
        if (src_len < 4 || src_len > kMaxZstdOut) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid Zstandard input length");
            return nullptr;
        }
        std::vector<uint8_t> src_buf(static_cast<size_t>(src_len));
        env->GetByteArrayRegion(src, 0, src_len, reinterpret_cast<jbyte*>(src_buf.data()));
        if (env->ExceptionCheck()) return nullptr;

        ScopedRecBuffer out;
        const tv_rec_status_t st = tv_rec_zstd_decompress(
            src_buf.data(),
            src_buf.size(),
            static_cast<size_t>(max_output_bytes),
            &out.value
        );
        if (st != TV_REC_OK) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Zstandard decompression failed");
            return nullptr;
        }
        jbyteArray result = env->NewByteArray(static_cast<jsize>(out.value.len));
        if (env->ExceptionCheck() || result == nullptr) return nullptr;
        if (out.value.len > 0u) {
            env->SetByteArrayRegion(
                result,
                0,
                static_cast<jsize>(out.value.len),
                reinterpret_cast<const jbyte*>(out.value.data)
            );
            if (env->ExceptionCheck()) {
                env->DeleteLocalRef(result);
                return nullptr;
            }
        }
        return result;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Zstandard decompression allocation failed");
        return nullptr;
    }
}

JNIEXPORT jlongArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_trackToCellsWithElevationNative(
    JNIEnv* env, jclass, jlongArray input, jint resolution, jboolean confirmed_descent, jdoubleArray elevations) {
    try {
        std::vector<tv_rec_gps_fix_t> fixes;
        if (!decode_fix_words_array(env, input, fixes)) return nullptr;
        if (resolution < 0 || resolution > 15) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid H3 resolution");
            return nullptr;
        }
        if (fixes.empty()) {
            return new_long_array(env, {});
        }
        PreSampledDemCtx dem_ctx;
        bool has_dem = false;
        if (!build_presampled_dem(env, fixes, elevations, dem_ctx, has_dem)) return nullptr;

        uint64_t* cells = nullptr;
        size_t count = 0u;
        const tv_rec_status_t status = tv_rec_track_to_cells_with_elevation(
            fixes.data(),
            fixes.size(),
            static_cast<int>(resolution),
            confirmed_descent == JNI_TRUE ? 1 : 0,
            has_dem ? pre_sampled_dem_lookup : nullptr,
            has_dem ? &dem_ctx : nullptr,
            &cells,
            &count
        );
        std::unique_ptr<uint64_t, decltype(&tv_rec_cellset_free)> cleanup(cells, tv_rec_cellset_free);
        if (status != TV_REC_OK) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Track indexing with DEM failed");
            return nullptr;
        }
        std::vector<jlong> result;
        if (count) result.assign(cells, cells + count);
        return new_long_array(env, result);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Track indexing allocation failed");
        return nullptr;
    }
}

JNIEXPORT jdoubleArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_classifySegmentsNative(
    JNIEnv* env, jclass, jlongArray input, jdoubleArray elevations) {
    try {
        std::vector<tv_rec_gps_fix_t> fixes;
        if (!decode_fix_words_array(env, input, fixes)) return nullptr;
        PreSampledDemCtx dem_ctx;
        bool has_dem = false;
        if (!build_presampled_dem(env, fixes, elevations, dem_ctx, has_dem)) return nullptr;

        ScopedAnticheatResult ac;
        const tv_rec_status_t st = fixes.empty()
            ? TV_REC_OK
            : tv_rec_classify_segments(
                  fixes.data(),
                  fixes.size(),
                  has_dem ? pre_sampled_dem_lookup : nullptr,
                  has_dem ? &dem_ctx : nullptr,
                  &ac.value
              );

        const size_t fix_count = (st == TV_REC_OK) ? ac.value.point_count : 0u;
        const size_t seg_count = (st == TV_REC_OK) ? ac.value.segment_count : 0u;
        uint32_t clean_count = 0u;
        uint32_t unverified_no_ts_count = 0u;
        for (size_t s = 0; s < seg_count; ++s) {
            if (ac.value.segments[s].classification == TV_REC_SEG_CLEAN) {
                ++clean_count;
            } else if (ac.value.segments[s].classification == TV_REC_SEG_UNVERIFIED_NO_TIMESTAMP) {
                ++unverified_no_ts_count;
            }
        }
        // Packed layout: [status, fixCount, segCount, cleanCount, motorizedCount, interpolatedCount, teleportCount, unverifiedNoTsCount, driftDiscardedCount, ...fixCount discarded flags, ...segCount * 6 segment tuples]
        const size_t out_len = 9u + fix_count + seg_count * 6u;
        std::vector<jdouble> packed(out_len, 0.0);
        packed[0] = static_cast<jdouble>(st);
        packed[1] = static_cast<jdouble>(fix_count);
        packed[2] = static_cast<jdouble>(seg_count);
        packed[3] = static_cast<jdouble>(clean_count);
        packed[4] = static_cast<jdouble>(ac.value.suspected_motorized_count);
        packed[5] = static_cast<jdouble>(ac.value.interpolation_gap_count);
        packed[6] = static_cast<jdouble>(ac.value.teleport_break_count);
        packed[7] = static_cast<jdouble>(unverified_no_ts_count);
        packed[8] = static_cast<jdouble>(ac.value.drift_filtered_count);
        for (size_t i = 0; i < fix_count; ++i) {
            packed[9u + i] = ac.value.point_discarded != nullptr && ac.value.point_discarded[i] != 0u ? 1.0 : 0.0;
        }
        const size_t seg_offset = 9u + fix_count;
        for (size_t s = 0; s < seg_count; ++s) {
            const tv_rec_classified_segment_t& seg = ac.value.segments[s];
            const size_t base = seg_offset + s * 6u;
            packed[base + 0u] = static_cast<jdouble>(seg.start_index);
            packed[base + 1u] = static_cast<jdouble>(seg.end_index);
            packed[base + 2u] = static_cast<jdouble>(seg.classification);
            packed[base + 3u] = seg.max_speed_kmh / 3.6;
            packed[base + 4u] = seg.avg_grade_pct;
            packed[base + 5u] = seg.distance_m;
        }
        jdoubleArray out = env->NewDoubleArray(static_cast<jsize>(out_len));
        if (out == nullptr || env->ExceptionCheck()) return nullptr;
        env->SetDoubleArrayRegion(out, 0, static_cast<jsize>(out_len), packed.data());
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(out);
            return nullptr;
        }
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Segment classification allocation failed");
        return nullptr;
    }
}

JNIEXPORT jlongArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_parseImportTrackFdNative(
    JNIEnv* env, jclass, jint fd, jint format) {
    return import_tracks(env, fd, format);
}

JNIEXPORT jlongArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_streamImportArchiveFdNative(
    JNIEnv* env, jclass, jint fd) {
    return import_tracks(env, fd, TV_REC_FMT_UNKNOWN);
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_parseImportFdNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jint fd,
    jint format_code
) {
    try {
        // INVARIANT: borrows ParcelFileDescriptor fd via pread; NEVER calls close(fd).
        if (fd < 0) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid file descriptor");
            return -static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        }
        ScopedParsedTrack parsed;
        tv_rec_status_t st = TV_REC_ERR_INVALID_ARG;
        if (format_code == static_cast<jint>(TV_REC_FMT_FIT)) {
            st = tv_rec_parse_fit_fd(static_cast<int>(fd), &parsed.value);
        } else if (format_code == static_cast<jint>(TV_REC_FMT_GPX)) {
            st = tv_rec_parse_gpx_fd(static_cast<int>(fd), &parsed.value);
        } else if (format_code == static_cast<jint>(TV_REC_FMT_TCX)) {
            st = tv_rec_parse_tcx_fd(static_cast<int>(fd), &parsed.value);
        } else {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Unsupported import format code");
            return -static_cast<jint>(TV_REC_ERR_INVALID_ARG);
        }
        if (st != TV_REC_OK) {
            return -static_cast<jint>(st);
        }
        return static_cast<jint>(std::min(parsed.value.point_count, static_cast<size_t>(std::numeric_limits<jint>::max())));
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native import FD parse failure");
        return -static_cast<jint>(TV_REC_ERR_CORRUPT_DATA);
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeAbiVersionNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    return static_cast<jint>(tv_route_abi_version());
}

JNIEXPORT jlong JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeOpenActorNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jstring tiles_tar_path
) {
    try {
        if (env == nullptr || tiles_tar_path == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "tiles.tar path must not be null");
            return 0;
        }
        ScopedJniUtfChars utf(env, tiles_tar_path);
        if (!utf.valid()) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "tiles.tar path out of bounds");
            return 0;
        }
        tv_route_actor_t* actor = nullptr;
        const tv_route_status_t st = tv_route_actor_open(utf.c_str(), &actor);
        if (st != TV_ROUTE_OK || actor == nullptr) {
            return 0;
        }
        return actor_registry().insert(actor);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native router actor open failure");
        return 0;
    }
}

JNIEXPORT void JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeCloseActorNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong handle
) {
    try {
        (void)actor_registry().erase_and_close(handle);
    } catch (...) {
        return;
    }
}

JNIEXPORT jlong JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeWorkerStackSizeNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong handle
) {
    try {
        auto entry = actor_registry().get(handle);
        if (!entry) return 0;
        std::lock_guard<std::mutex> lock(entry->op_mu);
        if (entry->raw == nullptr) return 0;
        size_t stack_bytes = 0;
        if (tv_route_actor_worker_stack_size(entry->raw, &stack_bytes) != TV_ROUTE_OK) {
            return 0;
        }
        return static_cast<jlong>(stack_bytes);
    } catch (...) {
        return 0;
    }
}

JNIEXPORT jstring JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdoubleArray waypoint_lat_lons,
    jdouble search_cutoff_m,
    jdouble steps_factor,
    jdoubleArray out_metrics
) {
    try {
        return route_compute_impl(
            env,
            handle,
            waypoint_lat_lons,
            search_cutoff_m,
            steps_factor,
            TV_ROUTE_COSTING_BICYCLE,
            out_metrics
        );
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native route compute failure");
        return nullptr;
    }
}

JNIEXPORT jstring JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeWithCostingNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdoubleArray waypoint_lat_lons,
    jdouble search_cutoff_m,
    jdouble steps_factor,
    jint costing_code,
    jdoubleArray out_metrics
) {
    try {
        tv_route_costing_t costing = TV_ROUTE_COSTING_BICYCLE;
        if (!decode_route_costing(costing_code, costing)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid route costing code");
            return nullptr;
        }
        return route_compute_impl(
            env,
            handle,
            waypoint_lat_lons,
            search_cutoff_m,
            steps_factor,
            costing,
            out_metrics
        );
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native route compute failure");
        return nullptr;
    }
}

JNIEXPORT jobjectArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeWithOptionsV2Native(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdoubleArray waypoint_lat_lons,
    jdouble search_cutoff_m,
    jdouble steps_factor,
    jint costing_code,
    jint road_pref_code,
    jint opt_mode_code,
    jint max_alternates,
    jdoubleArray out_metrics
) {
    try {
        constexpr jsize kRouteV2MetricsLen = 14;
        if (env == nullptr || waypoint_lat_lons == nullptr || out_metrics == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Route arrays must not be null");
            return nullptr;
        }
        const jsize wp_len = env->GetArrayLength(waypoint_lat_lons);
        if (env->ExceptionCheck()) return nullptr;
        const jsize metrics_len = env->GetArrayLength(out_metrics);
        if (env->ExceptionCheck()) return nullptr;
        if (wp_len < 4 || (wp_len % 2) != 0 || (wp_len / 2) > kMaxWaypoints ||
            metrics_len < kRouteV2MetricsLen) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Waypoint or metrics array bounds invalid");
            return nullptr;
        }
        if (!std::isfinite(search_cutoff_m) || search_cutoff_m <= 0.0 ||
            !std::isfinite(steps_factor) || steps_factor <= 0.0 ||
            max_alternates < 0 || max_alternates > static_cast<jint>(TV_ROUTE_MAX_ALTERNATES)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid routing v2 options");
            return nullptr;
        }

        tv_route_costing_t costing = TV_ROUTE_COSTING_BICYCLE;
        tv_route_road_pref_t road_pref = TV_ROUTE_ROAD_BIKE_PATHS_QUIET;
        tv_route_opt_mode_t opt_mode = TV_ROUTE_OPT_FASTEST;
        if (!decode_route_costing(costing_code, costing) ||
            !decode_road_pref(road_pref_code, road_pref) ||
            !decode_opt_mode(opt_mode_code, opt_mode)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid routing v2 enum code");
            return nullptr;
        }

        std::vector<jdouble> wp_buf(static_cast<size_t>(wp_len));
        env->GetDoubleArrayRegion(waypoint_lat_lons, 0, wp_len, wp_buf.data());
        if (env->ExceptionCheck()) return nullptr;

        const jsize wp_count = wp_len / 2;
        std::vector<tv_route_coord_t> coords(static_cast<size_t>(wp_count));
        for (jsize i = 0; i < wp_count; ++i) {
            const double lat = wp_buf[static_cast<size_t>(i) * 2u];
            const double lon = wp_buf[static_cast<size_t>(i) * 2u + 1u];
            if (!is_valid_lat_lon(lat, lon)) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid waypoint coordinate");
                return nullptr;
            }
            coords[static_cast<size_t>(i)] = tv_route_coord_t{lat, lon};
        }

        jdouble metrics[kRouteV2MetricsLen] = {};
        metrics[0] = static_cast<jdouble>(TV_ROUTE_ERR_INVALID_ARG);

        auto entry = actor_registry().get(handle);
        if (!entry) {
            env->SetDoubleArrayRegion(out_metrics, 0, kRouteV2MetricsLen, metrics);
            return nullptr;
        }

        ScopedRouteResponse primary;
        ScopedRouteResponseArray<TV_ROUTE_MAX_ALTERNATES> alternates;
        uint32_t alt_count = 0u;
        tv_route_status_t st = TV_ROUTE_ERR_INVALID_ARG;
        {
            std::lock_guard<std::mutex> lock(entry->op_mu);
            if (entry->raw != nullptr) {
                tv_route_options_v2_t opts{};
                opts.struct_size = static_cast<uint32_t>(sizeof(tv_route_options_v2_t));
                opts.bike_costing = costing;
                opts.road_pref = road_pref;
                opts.opt_mode = opt_mode;
                opts.search_cutoff_m = std::min(search_cutoff_m, TV_ROUTE_MAX_SEARCH_CUTOFF_M);
                opts.steps_factor = steps_factor;
                opts.max_alternates = static_cast<uint32_t>(max_alternates);
                opts.flags = 0u;
                st = tv_route_actor_route_v2(
                    entry->raw,
                    coords.data(),
                    coords.size(),
                    &opts,
                    &primary.value,
                    (max_alternates > 0) ? alternates.values : nullptr,
                    (max_alternates > 0) ? &alt_count : nullptr
                );
            }
        }

        const uint32_t capped_alts =
            (st == TV_ROUTE_OK) ? std::min<uint32_t>(alt_count, TV_ROUTE_MAX_ALTERNATES) : 0u;

        // Collect valid alternates that have a non-null polyline6.
        std::vector<const tv_route_response_t*> valid_alts;
        valid_alts.reserve(capped_alts);
        for (uint32_t i = 0u; i < capped_alts; ++i) {
            if (alternates.values[i].polyline6 != nullptr && alternates.values[i].polyline6[0] != '\0') {
                valid_alts.push_back(&alternates.values[i]);
            }
        }

        metrics[0] = static_cast<jdouble>(st);
        metrics[1] = static_cast<jdouble>(valid_alts.size());
        metrics[2] = primary.value.distance_m;
        metrics[3] = primary.value.duration_s;
        metrics[4] = primary.value.max_snap_distance_m;
        metrics[5] = static_cast<jdouble>(primary.value.tiles_traversed);
        for (size_t i = 0u; i < valid_alts.size(); ++i) {
            const size_t base = 2u + (i + 1u) * 4u;
            metrics[base + 0u] = valid_alts[i]->distance_m;
            metrics[base + 1u] = valid_alts[i]->duration_s;
            metrics[base + 2u] = valid_alts[i]->max_snap_distance_m;
            metrics[base + 3u] = static_cast<jdouble>(valid_alts[i]->tiles_traversed);
        }

        env->SetDoubleArrayRegion(out_metrics, 0, kRouteV2MetricsLen, metrics);
        if (env->ExceptionCheck() || st != TV_ROUTE_OK || primary.value.polyline6 == nullptr) {
            return nullptr;
        }

        jclass str_class = env->FindClass("java/lang/String");
        if (str_class == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        const jsize out_count = static_cast<jsize>(1u + valid_alts.size());
        jobjectArray out_arr = env->NewObjectArray(out_count, str_class, nullptr);
        env->DeleteLocalRef(str_class);
        if (out_arr == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }

        jstring primary_poly = new_sanitized_ascii_jstring(env, primary.value.polyline6);
        if (primary_poly == nullptr || env->ExceptionCheck()) {
            if (primary_poly != nullptr) env->DeleteLocalRef(primary_poly);
            env->DeleteLocalRef(out_arr);
            return nullptr;
        }
        env->SetObjectArrayElement(out_arr, 0, primary_poly);
        env->DeleteLocalRef(primary_poly);
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(out_arr);
            return nullptr;
        }

        for (size_t i = 0u; i < valid_alts.size(); ++i) {
            jstring alt_poly = new_sanitized_ascii_jstring(env, valid_alts[i]->polyline6);
            if (alt_poly == nullptr || env->ExceptionCheck()) {
                if (alt_poly != nullptr) env->DeleteLocalRef(alt_poly);
                env->DeleteLocalRef(out_arr);
                return nullptr;
            }
            env->SetObjectArrayElement(out_arr, static_cast<jsize>(i + 1u), alt_poly);
            env->DeleteLocalRef(alt_poly);
            if (env->ExceptionCheck()) {
                env->DeleteLocalRef(out_arr);
                return nullptr;
            }
        }
        return out_arr;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Native route v2 allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native route v2 compute failure");
        return nullptr;
    }
}

static jbyteArray compute_maneuvers(
    JNIEnv* env,
    bool checked,
    jlong handle,
    jdoubleArray waypoint_lat_lons,
    jdouble search_cutoff_m,
    jdouble steps_factor,
    jint costing_code,
    jint road_pref_code,
    jint opt_mode_code,
    jint language_code,
    jdoubleArray out_metrics,
    const tv_route_pack_input_t* source = nullptr
) {
    try {
        const jsize kRouteV3MetricsLen = checked ? 10 : 6;
        if (env == nullptr || waypoint_lat_lons == nullptr || out_metrics == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Route arrays must not be null");
            return nullptr;
        }
        const jsize wp_len = env->GetArrayLength(waypoint_lat_lons);
        if (env->ExceptionCheck()) return nullptr;
        const jsize metrics_len = env->GetArrayLength(out_metrics);
        if (env->ExceptionCheck()) return nullptr;
        if (wp_len < 4 || (wp_len % 2) != 0 || (wp_len / 2) > kMaxWaypoints ||
            metrics_len < kRouteV3MetricsLen) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Waypoint or metrics array bounds invalid");
            return nullptr;
        }
        if (!std::isfinite(search_cutoff_m) || search_cutoff_m <= 0.0 ||
            !std::isfinite(steps_factor) || steps_factor <= 0.0) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid routing v3 options");
            return nullptr;
        }

        tv_route_costing_t costing = TV_ROUTE_COSTING_BICYCLE;
        tv_route_road_pref_t road_pref = TV_ROUTE_ROAD_BIKE_PATHS_QUIET;
        tv_route_opt_mode_t opt_mode = TV_ROUTE_OPT_FASTEST;
        tv_route_language_t language = TV_ROUTE_LANG_RU;
        if (!decode_route_costing(costing_code, costing) ||
            !decode_road_pref(road_pref_code, road_pref) ||
            !decode_opt_mode(opt_mode_code, opt_mode) ||
            !decode_language(language_code, language)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid routing v3 enum code");
            return nullptr;
        }

        std::vector<jdouble> wp_buf(static_cast<size_t>(wp_len));
        env->GetDoubleArrayRegion(waypoint_lat_lons, 0, wp_len, wp_buf.data());
        if (env->ExceptionCheck()) return nullptr;

        const jsize wp_count = wp_len / 2;
        std::vector<tv_route_coord_t> coords(static_cast<size_t>(wp_count));
        for (jsize i = 0; i < wp_count; ++i) {
            const double lat = wp_buf[static_cast<size_t>(i) * 2u];
            const double lon = wp_buf[static_cast<size_t>(i) * 2u + 1u];
            if (!is_valid_lat_lon(lat, lon)) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid waypoint coordinate");
                return nullptr;
            }
            coords[static_cast<size_t>(i)] = tv_route_coord_t{lat, lon};
        }

        jdouble metrics[10] = {};
        tv_route_access_v1_t evidence{};
        metrics[0] = static_cast<jdouble>(TV_ROUTE_ERR_INVALID_ARG);

        auto entry = actor_registry().get(handle);
        if (!entry) {
            env->SetDoubleArrayRegion(out_metrics, 0, kRouteV3MetricsLen, metrics);
            return nullptr;
        }

        // INVARIANT: ScopedRouteResponseV3 guarantees tv_route_response_v3_free() runs on every exit path.
        ScopedRouteResponseV3 resp;
        tv_route_status_t st = TV_ROUTE_ERR_INVALID_ARG;
        {
            std::lock_guard<std::mutex> lock(entry->op_mu);
            if (entry->raw != nullptr) {
                tv_route_request_t req{};
                req.waypoints = coords.data();
                req.waypoint_count = coords.size();
                req.costing = costing;
                req.search_cutoff_m = std::min(search_cutoff_m, TV_ROUTE_MAX_SEARCH_CUTOFF_M);
                req.steps_factor = steps_factor;

                tv_route_options_v3_t opts{};
                opts.base.struct_size = static_cast<uint32_t>(sizeof(tv_route_options_v2_t));
                opts.base.bike_costing = costing;
                opts.base.road_pref = road_pref;
                opts.base.opt_mode = opt_mode;
                opts.base.search_cutoff_m = req.search_cutoff_m;
                opts.base.steps_factor = steps_factor;
                opts.base.max_alternates = 0u;
                opts.base.flags = 0u;
                opts.language = static_cast<uint32_t>(language);

                st = checked
                    ? tv_route_actor_route_indexed_v1(entry->raw, &req, &opts, source, &resp.value, &evidence)
                    : tv_route_actor_route_v3(entry->raw, &req, &opts, &resp.value);
            }
        }

        const size_t maneuver_count =
            (st == TV_ROUTE_OK && resp.value.maneuvers != nullptr)
                ? std::min<size_t>(resp.value.maneuver_count, TV_ROUTE_MAX_MANEUVERS)
                : 0u;

        metrics[0] = static_cast<jdouble>(st);
        metrics[1] = resp.value.base.distance_m;
        metrics[2] = resp.value.base.duration_s;
        metrics[3] = resp.value.base.max_snap_distance_m;
        metrics[4] = static_cast<jdouble>(resp.value.base.tiles_traversed);
        metrics[5] = static_cast<jdouble>(maneuver_count);
        metrics[6] = evidence.version;
        metrics[7] = evidence.verdict;
        metrics[8] = evidence.reason;
        metrics[9] = evidence.edge_count;

        env->SetDoubleArrayRegion(out_metrics, 0, kRouteV3MetricsLen, metrics);
        if (env->ExceptionCheck() || st != TV_ROUTE_OK || resp.value.base.polyline6 == nullptr) {
            return nullptr;
        }

        const size_t poly_len = bounded_cstr_len(resp.value.base.polyline6, kMaxPolylineBytes);
        // Pack polyline6 + UTF-8 maneuvers in a single LE jbyteArray so Russian UTF-8 never hits NewStringUTF MUTF-8 aborts
        // and maneuver loops allocate zero per-item JNI local references.
        std::vector<uint8_t> payload;
        payload.reserve(8u + poly_len + maneuver_count * 64u);
        append_le_u32(payload, static_cast<uint32_t>(poly_len));
        payload.insert(
            payload.end(),
            reinterpret_cast<const uint8_t*>(resp.value.base.polyline6),
            reinterpret_cast<const uint8_t*>(resp.value.base.polyline6) + poly_len
        );
        append_le_u32(payload, static_cast<uint32_t>(maneuver_count));
        for (size_t i = 0u; i < maneuver_count; ++i) {
            const tv_route_maneuver_t& m = resp.value.maneuvers[i];
            const size_t street_len = bounded_cstr_len(m.street_name, sizeof(m.street_name));
            const size_t instr_len = bounded_cstr_len(m.instruction, sizeof(m.instruction));
            append_le_u32(payload, m.type);
            append_le_u32(payload, m.begin_shape_index);
            append_le_u32(payload, m.end_shape_index);
            append_le_u32(payload, m.roundabout_exit_count);
            append_le_u64(payload, std::bit_cast<uint64_t>(m.length_m));
            append_le_u64(payload, std::bit_cast<uint64_t>(m.time_s));
            append_le_u16(payload, static_cast<uint16_t>(street_len));
            if (street_len > 0u) {
                payload.insert(
                    payload.end(),
                    reinterpret_cast<const uint8_t*>(m.street_name),
                    reinterpret_cast<const uint8_t*>(m.street_name) + street_len
                );
            }
            append_le_u16(payload, static_cast<uint16_t>(instr_len));
            if (instr_len > 0u) {
                payload.insert(
                    payload.end(),
                    reinterpret_cast<const uint8_t*>(m.instruction),
                    reinterpret_cast<const uint8_t*>(m.instruction) + instr_len
                );
            }
        }

        if (payload.size() > static_cast<size_t>(std::numeric_limits<jsize>::max())) {
            throw_java_exception(env, "java/lang/IllegalStateException", "Route v3 payload size overflow");
            return nullptr;
        }
        jbyteArray out = env->NewByteArray(static_cast<jsize>(payload.size()));
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        if (!payload.empty()) {
            env->SetByteArrayRegion(
                out,
                0,
                static_cast<jsize>(payload.size()),
                reinterpret_cast<const jbyte*>(payload.data())
            );
            if (env->ExceptionCheck()) {
                env->DeleteLocalRef(out);
                return nullptr;
            }
        }
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Native route v3 allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native route v3 compute failure");
        return nullptr;
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeWithOptionsV3Native(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdoubleArray waypoint_lat_lons,
    jdouble search_cutoff_m,
    jdouble steps_factor,
    jint costing_code,
    jint road_pref_code,
    jint opt_mode_code,
    jint language_code,
    jdoubleArray out_metrics
) {
    return compute_maneuvers(env, false, handle, waypoint_lat_lons, search_cutoff_m, steps_factor,
                             costing_code, road_pref_code, opt_mode_code, language_code, out_metrics);
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeCheckedV1Native(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdoubleArray waypoint_lat_lons,
    jdouble search_cutoff_m,
    jdouble steps_factor,
    jint costing_code,
    jint road_pref_code,
    jint opt_mode_code,
    jint language_code,
    jdoubleArray out_metrics
) {
    return compute_maneuvers(env, true, handle, waypoint_lat_lons, search_cutoff_m, steps_factor,
                             costing_code, road_pref_code, opt_mode_code, language_code, out_metrics);
}

JNIEXPORT jboolean JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeValidateIndexedV1Native(
    JNIEnv* env, jclass, jlong handle, jstring archive, jstring epoch, jboolean verify_contents
) {
    try {
        ScopedJniUtfChars path(env, archive);
        if (!path.valid()) return JNI_FALSE;
        ScopedJniUtfChars revision(env, epoch);
        if (!revision.valid()) return JNI_FALSE;
        const tv_route_pack_input_t source{path.c_str(), revision.c_str()};
        auto entry = actor_registry().get(handle);
        if (!entry) return JNI_FALSE;
        std::lock_guard<std::mutex> lock(entry->op_mu);
        return entry->raw && tv_route_actor_validate_indexed_v1(
            entry->raw, &source, verify_contents == JNI_TRUE ? 1u : 0u
        ) == TV_ROUTE_OK ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeIndexedV1Native(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdoubleArray waypoint_lat_lons,
    jdouble search_cutoff_m,
    jdouble steps_factor,
    jint costing_code,
    jint road_pref_code,
    jint opt_mode_code,
    jint language_code,
    jdoubleArray out_metrics,
    jstring archive,
    jstring epoch
) {
    ScopedJniUtfChars path(env, archive);
    if (!path.valid()) return nullptr;
    ScopedJniUtfChars revision(env, epoch);
    if (!revision.valid()) return nullptr;
    const tv_route_pack_input_t source{path.c_str(), revision.c_str()};
    return compute_maneuvers(env, true, handle, waypoint_lat_lons, search_cutoff_m, steps_factor,
                             costing_code, road_pref_code, opt_mode_code, language_code, out_metrics, &source);
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_gazetteerBuildFromPmtilesNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jstring pmtiles_path,
    jstring output_bin_path,
    jintArray out_stats
) {
    try {
        if (env == nullptr || pmtiles_path == nullptr || output_bin_path == nullptr || out_stats == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Gazetteer arguments must not be null");
            return static_cast<jint>(TV_GAZETTEER_ERR_INVALID_ARG);
        }
        const jsize stats_len = env->GetArrayLength(out_stats);
        if (env->ExceptionCheck()) {
            return static_cast<jint>(TV_GAZETTEER_ERR_INVALID_ARG);
        }
        if (stats_len < 3) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Gazetteer stats array must have length >= 3");
            return static_cast<jint>(TV_GAZETTEER_ERR_INVALID_ARG);
        }
        ScopedJniUtfChars pm_utf(env, pmtiles_path);
        if (!pm_utf.valid()) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "PMTiles path out of bounds");
            return static_cast<jint>(TV_GAZETTEER_ERR_INVALID_ARG);
        }
        ScopedJniUtfChars out_utf(env, output_bin_path);
        if (!out_utf.valid()) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Gazetteer output path out of bounds");
            return static_cast<jint>(TV_GAZETTEER_ERR_INVALID_ARG);
        }

        tv_gazetteer_stats_t stats{};
        const int rc = tv_gazetteer_build_from_pmtiles(pm_utf.c_str(), out_utf.c_str(), &stats);
        jint packed_stats[3] = {
            static_cast<jint>(std::min<uint32_t>(stats.tiles_scanned, static_cast<uint32_t>(std::numeric_limits<jint>::max()))),
            static_cast<jint>(std::min<uint32_t>(stats.entries_written, static_cast<uint32_t>(std::numeric_limits<jint>::max()))),
            static_cast<jint>(std::min<uint32_t>(stats.elapsed_ms, static_cast<uint32_t>(std::numeric_limits<jint>::max()))),
        };
        env->SetIntArrayRegion(out_stats, 0, 3, packed_stats);
        if (env->ExceptionCheck()) {
            return static_cast<jint>(TV_GAZETTEER_ERR_IO);
        }
        return static_cast<jint>(rc);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Native gazetteer allocation failed");
        return static_cast<jint>(TV_GAZETTEER_ERR_OOM);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native gazetteer build failure");
        return static_cast<jint>(TV_GAZETTEER_ERR_IO);
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogAbiVersionNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    return static_cast<jint>(tv_fog_abi_version());
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogH3PinMajorNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    return static_cast<jint>(tv_fog_h3_pin_major());
}

JNIEXPORT jlong JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogCreateNative(
    JNIEnv* env,
    jclass /*clazz*/
) {
    try {
        tv_fog_prep_t* handle = nullptr;
        if (tv_fog_prep_create(&handle) != TV_FOG_OK || handle == nullptr) {
            return 0;
        }
        return fog_registry().insert(handle);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native fog-prep create failure");
        return 0;
    }
}

JNIEXPORT void JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogDestroyNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong handle
) {
    try {
        (void)fog_registry().erase_and_close(handle);
    } catch (...) {
        return;
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSetExploredCellsNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jlongArray cell_ids,
    jlongArray parent_ids,
    jdoubleArray center_lat_lons,
    jfloatArray radii_m
) {
    try {
        if (env == nullptr || cell_ids == nullptr || parent_ids == nullptr ||
            center_lat_lons == nullptr || radii_m == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog cell arrays must not be null");
            return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        }
        const jsize count = env->GetArrayLength(cell_ids);
        if (count < 0 || count > kMaxFogCells ||
            env->GetArrayLength(parent_ids) != count ||
            env->GetArrayLength(center_lat_lons) != count * 2 ||
            env->GetArrayLength(radii_m) != count) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog cell array lengths out of bounds");
            return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        }

        std::vector<tv_fog_cell_input_t> native_cells(static_cast<size_t>(count));
        if (count > 0) {
            std::vector<jlong> ids(static_cast<size_t>(count));
            std::vector<jlong> parents(static_cast<size_t>(count));
            std::vector<jdouble> coords(static_cast<size_t>(count) * 2u);
            std::vector<jfloat> radii(static_cast<size_t>(count));

            env->GetLongArrayRegion(cell_ids, 0, count, ids.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
            env->GetLongArrayRegion(parent_ids, 0, count, parents.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
            env->GetDoubleArrayRegion(center_lat_lons, 0, count * 2, coords.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
            env->GetFloatArrayRegion(radii_m, 0, count, radii.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);

            for (jsize i = 0; i < count; ++i) {
                const double lat = coords[static_cast<size_t>(i) * 2u];
                const double lon = coords[static_cast<size_t>(i) * 2u + 1u];
                const float r = radii[static_cast<size_t>(i)];
                if (!is_valid_lat_lon(lat, lon) || !std::isfinite(r) || r <= 0.0f) {
                    throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid fog cell coordinates or radius");
                    return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
                }
                tv_fog_cell_input_t c{};
                c.cell_id = static_cast<uint64_t>(ids[static_cast<size_t>(i)]);
                c.parent_bucket_id = static_cast<uint64_t>(parents[static_cast<size_t>(i)]);
                c.center_lat = lat;
                c.center_lon = lon;
                c.radius_m = r;
                native_cells[static_cast<size_t>(i)] = c;
            }
        }

        auto entry = fog_registry().get(handle);
        if (!entry) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        std::lock_guard<std::mutex> lock(entry->op_mu);
        if (entry->raw == nullptr) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        return static_cast<jint>(tv_fog_prep_set_explored_cells(
            entry->raw,
            native_cells.empty() ? nullptr : native_cells.data(),
            native_cells.size()
        ));
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native fog set cells failure");
        return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSetCorridorsNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdoubleArray lat_lons,
    jfloatArray radii_m,
    jintArray segment_breaks
) {
    try {
        if (env == nullptr || lat_lons == nullptr || radii_m == nullptr || segment_breaks == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog corridor arrays must not be null");
            return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        }
        const jsize count = env->GetArrayLength(radii_m);
        if (count < 0 || count > kMaxTrackPoints ||
            env->GetArrayLength(lat_lons) != count * 2 ||
            env->GetArrayLength(segment_breaks) != count) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog corridor array lengths out of bounds");
            return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        }

        std::vector<tv_fog_corridor_point_t> native_pts(static_cast<size_t>(count));
        if (count > 0) {
            std::vector<jdouble> coords(static_cast<size_t>(count) * 2u);
            std::vector<jfloat> radii(static_cast<size_t>(count));
            std::vector<jint> breaks(static_cast<size_t>(count));
            env->GetDoubleArrayRegion(lat_lons, 0, count * 2, coords.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
            env->GetFloatArrayRegion(radii_m, 0, count, radii.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
            env->GetIntArrayRegion(segment_breaks, 0, count, breaks.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);

            for (jsize i = 0; i < count; ++i) {
                const double lat = coords[static_cast<size_t>(i) * 2u];
                const double lon = coords[static_cast<size_t>(i) * 2u + 1u];
                const float r = radii[static_cast<size_t>(i)];
                if (!is_valid_lat_lon(lat, lon) || !std::isfinite(r) || r <= 0.0f) {
                    throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid fog corridor point");
                    return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
                }
                tv_fog_corridor_point_t pt{};
                pt.lat = lat;
                pt.lon = lon;
                pt.radius_m = r;
                pt.segment_break = breaks[static_cast<size_t>(i)] != 0 ? 1u : 0u;
                native_pts[static_cast<size_t>(i)] = pt;
            }
        }

        auto entry = fog_registry().get(handle);
        if (!entry) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        std::lock_guard<std::mutex> lock(entry->op_mu);
        if (entry->raw == nullptr) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        return static_cast<jint>(tv_fog_prep_set_corridors(
            entry->raw,
            native_pts.empty() ? nullptr : native_pts.data(),
            native_pts.size()
        ));
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native fog set corridors failure");
        return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSubmitViewportNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdouble min_lat,
    jdouble max_lat,
    jdouble min_lon,
    jdouble max_lon,
    jdouble zoom,
    jfloat pitch_deg,
    jfloat pad_ratio,
    jlong generation_id
) {
    try {
        if (!is_valid_lat_lon(min_lat, min_lon) || !is_valid_lat_lon(max_lat, max_lon) ||
            min_lat > max_lat || min_lon > max_lon ||
            !std::isfinite(zoom) || zoom < 0.0 || zoom > 24.0 ||
            !std::isfinite(pitch_deg) || !std::isfinite(pad_ratio) || pad_ratio < 0.0f ||
            generation_id <= 0) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid fog viewport parameters");
            return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        }
        auto entry = fog_registry().get(handle);
        if (!entry) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        std::lock_guard<std::mutex> lock(entry->op_mu);
        if (entry->raw == nullptr) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);

        tv_fog_viewport_t vp{};
        vp.min_lat = min_lat;
        vp.max_lat = max_lat;
        vp.min_lon = min_lon;
        vp.max_lon = max_lon;
        vp.zoom = zoom;
        vp.pitch_deg = std::clamp(pitch_deg, 0.0f, 60.0f);
        vp.pad_ratio = pad_ratio;
        vp.generation_id = static_cast<uint64_t>(generation_id);
        return static_cast<jint>(tv_fog_prep_submit_viewport(entry->raw, &vp));
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native fog submit viewport failure");
        return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
    }
}

JNIEXPORT jfloatArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogAcquireLatestNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jlong min_generation_id,
    jint timeout_ms,
    jlongArray out_meta,
    jdoubleArray out_anchors
) {
    try {
        if (env == nullptr || out_meta == nullptr || out_anchors == nullptr ||
            env->GetArrayLength(out_meta) < 9 || env->GetArrayLength(out_anchors) < 3 || timeout_ms < 0) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid fog acquire arguments");
            return nullptr;
        }
        auto entry = fog_registry().get(handle);
        if (!entry) {
            jlong meta[9] = {static_cast<jlong>(TV_FOG_ERR_INVALID_ARG), 0, 0, 0, 0, 0, 0, 0, 0};
            env->SetLongArrayRegion(out_meta, 0, 9, meta);
            return nullptr;
        }
        std::lock_guard<std::mutex> lock(entry->op_mu);
        if (entry->raw == nullptr) {
            jlong meta[9] = {static_cast<jlong>(TV_FOG_ERR_INVALID_ARG), 0, 0, 0, 0, 0, 0, 0, 0};
            env->SetLongArrayRegion(out_meta, 0, 9, meta);
            return nullptr;
        }

        tv_fog_geometry_t geom{};
        const tv_fog_status_t st = (min_generation_id > 0)
            ? tv_fog_prep_wait_latest(entry->raw, static_cast<uint64_t>(min_generation_id), static_cast<uint32_t>(timeout_ms), &geom)
            : tv_fog_prep_acquire_latest(entry->raw, &geom);

        jlong meta[9] = {
            static_cast<jlong>(st),
            static_cast<jlong>(geom.generation_id),
            static_cast<jlong>(geom.culled_cell_count),
            static_cast<jlong>(geom.culled_capsule_count),
            static_cast<jlong>(geom.lod_mode),
            static_cast<jlong>(geom.dirty),
            static_cast<jlong>(geom.stale_discarded_count),
            static_cast<jlong>(geom.data_version),
            static_cast<jlong>(geom.prep_time_us),
        };
        jdouble anchors[3] = {
            geom.anchor_mercator_x,
            geom.anchor_mercator_y,
            geom.zoom,
        };
        if (st != TV_FOG_OK) {
            env->SetLongArrayRegion(out_meta, 0, 9, meta);
            return nullptr;
        }

        const size_t cell_floats = static_cast<size_t>(geom.culled_cell_count) * TV_FOG_CELL_FLOAT_STRIDE;
        const size_t cap_floats = static_cast<size_t>(geom.culled_capsule_count) * TV_FOG_CAPSULE_FLOAT_STRIDE;
        if (cell_floats > static_cast<size_t>(std::numeric_limits<jsize>::max()) - cap_floats) {
            tv_fog_prep_release_buffer(entry->raw, &geom);
            throw_java_exception(env, "java/lang/IllegalStateException", "Fog geometry buffer size overflow");
            return nullptr;
        }
        const jsize total_floats = static_cast<jsize>(cell_floats + cap_floats);
        jfloatArray verts = env->NewFloatArray(total_floats);
        bool copy_ok = (verts != nullptr && !env->ExceptionCheck());
        if (copy_ok && cell_floats > 0u && geom.cell_vertices_xyr != nullptr) {
            env->SetFloatArrayRegion(verts, 0, static_cast<jsize>(cell_floats), geom.cell_vertices_xyr);
            copy_ok = !env->ExceptionCheck();
        }
        if (copy_ok && cap_floats > 0u && geom.capsule_vertices != nullptr) {
            env->SetFloatArrayRegion(verts, static_cast<jsize>(cell_floats), static_cast<jsize>(cap_floats), geom.capsule_vertices);
            copy_ok = !env->ExceptionCheck();
        }
        tv_fog_prep_release_buffer(entry->raw, &geom);

        if (!copy_ok) {
            if (verts != nullptr) env->DeleteLocalRef(verts);
            return nullptr;
        }
        env->SetLongArrayRegion(out_meta, 0, 9, meta);
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(verts);
            return nullptr;
        }
        env->SetDoubleArrayRegion(out_anchors, 0, 3, anchors);
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(verts);
            return nullptr;
        }
        return verts;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native fog acquire failure");
        return nullptr;
    }
}

JNIEXPORT jfloatArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogPrepareSyncNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdouble min_lat,
    jdouble max_lat,
    jdouble min_lon,
    jdouble max_lon,
    jdouble zoom,
    jfloat pitch_deg,
    jfloat pad_ratio,
    jlong generation_id,
    jlongArray out_meta,
    jdoubleArray out_anchors
) {
    try {
        if (env == nullptr || out_meta == nullptr || out_anchors == nullptr ||
            env->GetArrayLength(out_meta) < 9 || env->GetArrayLength(out_anchors) < 3) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid fog output buffers");
            return nullptr;
        }
        if (!is_valid_lat_lon(min_lat, min_lon) || !is_valid_lat_lon(max_lat, max_lon) ||
            min_lat > max_lat || min_lon > max_lon ||
            !std::isfinite(zoom) || zoom < 0.0 || zoom > 24.0 ||
            !std::isfinite(pitch_deg) || !std::isfinite(pad_ratio) || pad_ratio < 0.0f ||
            generation_id <= 0) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid fog viewport parameters");
            return nullptr;
        }

        auto entry = fog_registry().get(handle);
        if (!entry) {
            jlong meta[9] = {static_cast<jlong>(TV_FOG_ERR_INVALID_ARG), 0, 0, 0, 0, 0, 0, 0, 0};
            env->SetLongArrayRegion(out_meta, 0, 9, meta);
            return nullptr;
        }

        std::lock_guard<std::mutex> lock(entry->op_mu);
        if (entry->raw == nullptr) {
            jlong meta[9] = {static_cast<jlong>(TV_FOG_ERR_INVALID_ARG), 0, 0, 0, 0, 0, 0, 0, 0};
            env->SetLongArrayRegion(out_meta, 0, 9, meta);
            return nullptr;
        }

        tv_fog_viewport_t vp{};
        vp.min_lat = min_lat;
        vp.max_lat = max_lat;
        vp.min_lon = min_lon;
        vp.max_lon = max_lon;
        vp.zoom = zoom;
        vp.pitch_deg = std::clamp(pitch_deg, 0.0f, 60.0f);
        vp.pad_ratio = pad_ratio;
        vp.generation_id = static_cast<uint64_t>(generation_id);

        tv_fog_geometry_t geom{};
        const tv_fog_status_t st = tv_fog_prep_prepare_sync(entry->raw, &vp, &geom);
        jlong meta[9] = {
            static_cast<jlong>(st),
            static_cast<jlong>(geom.generation_id),
            static_cast<jlong>(geom.culled_cell_count),
            static_cast<jlong>(geom.culled_capsule_count),
            static_cast<jlong>(geom.lod_mode),
            static_cast<jlong>(geom.dirty),
            static_cast<jlong>(geom.stale_discarded_count),
            static_cast<jlong>(geom.data_version),
            static_cast<jlong>(geom.prep_time_us),
        };
        jdouble anchors[3] = {
            geom.anchor_mercator_x,
            geom.anchor_mercator_y,
            geom.zoom,
        };
        if (st != TV_FOG_OK) {
            env->SetLongArrayRegion(out_meta, 0, 9, meta);
            return nullptr;
        }

        // INVARIANT: copy POD vertices to managed FloatArray and immediately release the C11 slot inside JNI.
        const size_t cell_floats = static_cast<size_t>(geom.culled_cell_count) * TV_FOG_CELL_FLOAT_STRIDE;
        const size_t cap_floats = static_cast<size_t>(geom.culled_capsule_count) * TV_FOG_CAPSULE_FLOAT_STRIDE;
        if (cell_floats > static_cast<size_t>(std::numeric_limits<jsize>::max()) - cap_floats) {
            tv_fog_prep_release_buffer(entry->raw, &geom);
            throw_java_exception(env, "java/lang/IllegalStateException", "Fog geometry buffer size overflow");
            return nullptr;
        }
        const jsize total_floats = static_cast<jsize>(cell_floats + cap_floats);
        jfloatArray verts = env->NewFloatArray(total_floats);
        bool copy_ok = (verts != nullptr && !env->ExceptionCheck());
        if (copy_ok && cell_floats > 0u && geom.cell_vertices_xyr != nullptr) {
            env->SetFloatArrayRegion(verts, 0, static_cast<jsize>(cell_floats), geom.cell_vertices_xyr);
            copy_ok = !env->ExceptionCheck();
        }
        if (copy_ok && cap_floats > 0u && geom.capsule_vertices != nullptr) {
            env->SetFloatArrayRegion(
                verts,
                static_cast<jsize>(cell_floats),
                static_cast<jsize>(cap_floats),
                geom.capsule_vertices
            );
            copy_ok = !env->ExceptionCheck();
        }
        tv_fog_prep_release_buffer(entry->raw, &geom);

        if (!copy_ok) {
            if (verts != nullptr) env->DeleteLocalRef(verts);
            return nullptr;
        }
        env->SetLongArrayRegion(out_meta, 0, 9, meta);
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(verts);
            return nullptr;
        }
        env->SetDoubleArrayRegion(out_anchors, 0, 3, anchors);
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(verts);
            return nullptr;
        }
        return verts;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native fog prepare sync failure");
        return nullptr;
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jint size_pot,
    jint seed,
    jint preset_ordinal
) {
    try {
        if (env == nullptr || !is_valid_cloud_tile_size(size_pot) ||
            preset_ordinal < 0 ||
            preset_ordinal > static_cast<jint>(TV_FOG_CLOUD_PRESET_STIPPLE_SUNLIGHT)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid cloud tile size or preset");
            return nullptr;
        }
        const size_t byte_len = static_cast<size_t>(size_pot) * static_cast<size_t>(size_pot) * 4u;
        std::vector<uint8_t> rgba(byte_len, 0u);
        const tv_fog_status_t st = tv_fog_build_cloud_tile_rgba(
            static_cast<uint32_t>(size_pot),
            static_cast<uint32_t>(seed),
            static_cast<tv_fog_cloud_preset_t>(preset_ordinal),
            rgba.data(),
            rgba.size()
        );
        if (st != TV_FOG_OK) {
            return nullptr;
        }
        jbyteArray out = env->NewByteArray(static_cast<jsize>(byte_len));
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        env->SetByteArrayRegion(
            out,
            0,
            static_cast<jsize>(byte_len),
            reinterpret_cast<const jbyte*>(rgba.data())
        );
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(out);
            return nullptr;
        }
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Native cloud tile allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native cloud tile build failure");
        return nullptr;
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
    JNIEnv* env,
    jclass /*clazz*/,
    jint size_px,
    jint seed,
    jint preset_ordinal,
    jint parallax_layers,
    jfloatArray tuning_params
) {
    try {
        constexpr jsize kCloudTuningFloatCount = 14;
        if (env == nullptr || !is_valid_cloud_tile_size(size_px) ||
            preset_ordinal < 0 ||
            preset_ordinal > static_cast<jint>(TV_FOG_CLOUD_PRESET_GROUND_SHADOW_SUNLIGHT) ||
            parallax_layers < 0 || parallax_layers > 3 ||
            tuning_params == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid cloud tile v2 arguments");
            return nullptr;
        }
        const jsize param_len = env->GetArrayLength(tuning_params);
        if (env->ExceptionCheck()) {
            return nullptr;
        }
        if (param_len != kCloudTuningFloatCount) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Cloud tuning parameter array must have length 14");
            return nullptr;
        }
        jfloat params[kCloudTuningFloatCount]{};
        env->GetFloatArrayRegion(tuning_params, 0, kCloudTuningFloatCount, params);
        if (env->ExceptionCheck()) {
            return nullptr;
        }
        for (jsize i = 0; i < kCloudTuningFloatCount; ++i) {
            if (!std::isfinite(params[i])) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Cloud tuning parameters must be finite");
                return nullptr;
            }
        }
        tv_fog_cloud_tuning_t tuning{};
        tv_fog_cloud_tuning_init_default(&tuning);
        tuning.struct_size = static_cast<uint32_t>(sizeof(tv_fog_cloud_tuning_t));
        tuning.parallax_layers = static_cast<uint32_t>(parallax_layers);
        tuning.clearing_threshold = params[0];
        tuning.clearing_softness = params[1];
        tuning.coverage_bias = params[2];
        tuning.trough_alpha_floor = params[3];
        tuning.puff_radius_scale = params[4];
        tuning.canopy_saturation_h = params[5];
        tuning.puff_contrast = params[6];
        tuning.underbelly_strength = params[7];
        tuning.lighting_gain = params[8];
        tuning.shadow_opacity_scale = params[9];
        tuning.shadow_offset_cells = params[10];
        tuning.crown_height_threshold = params[11];
        tuning.deck_base_height_m = params[12];
        tuning.deck_thickness_m = params[13];

        const size_t dim = static_cast<size_t>(size_px);
        const size_t byte_len = dim * dim * static_cast<size_t>(4u);
        std::vector<uint8_t> rgba(byte_len, 0u);
        const tv_fog_status_t st = tv_fog_build_cloud_tile_rgba_v2(
            static_cast<uint32_t>(size_px),
            static_cast<uint32_t>(seed),
            static_cast<tv_fog_cloud_preset_t>(preset_ordinal),
            &tuning,
            rgba.data(),
            rgba.size()
        );
        if (st != TV_FOG_OK) {
            return nullptr;
        }
        jbyteArray out = env->NewByteArray(static_cast<jsize>(byte_len));
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        env->SetByteArrayRegion(
            out,
            0,
            static_cast<jsize>(byte_len),
            reinterpret_cast<const jbyte*>(rgba.data())
        );
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(out);
            return nullptr;
        }
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Native cloud tile v2 allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native cloud tile v2 build failure");
        return nullptr;
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildStippleTileRgbaNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jint size_pot,
    jint seed,
    jint palette_ordinal
) {
    try {
        if (env == nullptr || !is_valid_stipple_tile_size(size_pot) ||
            palette_ordinal < 0 ||
            palette_ordinal > static_cast<jint>(TV_FOG_THEME_SUNLIGHT)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid stipple tile size or palette");
            return nullptr;
        }
        const size_t byte_len = static_cast<size_t>(size_pot) * static_cast<size_t>(size_pot) * 4u;
        std::vector<uint8_t> rgba(byte_len, 0u);
        const tv_fog_status_t st = tv_fog_build_stipple_tile_rgba(
            static_cast<uint32_t>(size_pot),
            static_cast<uint32_t>(seed),
            static_cast<uint32_t>(palette_ordinal),
            rgba.data(),
            rgba.size()
        );
        if (st != TV_FOG_OK) {
            return nullptr;
        }
        jbyteArray out = env->NewByteArray(static_cast<jsize>(byte_len));
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        env->SetByteArrayRegion(
            out,
            0,
            static_cast<jsize>(byte_len),
            reinterpret_cast<const jbyte*>(rgba.data())
        );
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(out);
            return nullptr;
        }
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Native stipple tile allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native stipple tile build failure");
        return nullptr;
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildDemReliefV2Native(
    JNIEnv* env,
    jclass /*clazz*/,
    jdoubleArray sample_lat_lons,
    jshortArray sample_elevations,
    jdoubleArray bbox_params,
    jintArray int_options,
    jfloatArray float_options,
    jintArray out_meta
) {
    try {
        if (env == nullptr || sample_lat_lons == nullptr || sample_elevations == nullptr ||
            bbox_params == nullptr || int_options == nullptr || float_options == nullptr || out_meta == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "DEM relief arrays must not be null");
            return nullptr;
        }

        const jsize sample_count = env->GetArrayLength(sample_elevations);
        if (env->ExceptionCheck()) return nullptr;
        const jsize lat_lon_len = env->GetArrayLength(sample_lat_lons);
        if (env->ExceptionCheck()) return nullptr;
        const jsize bbox_len = env->GetArrayLength(bbox_params);
        if (env->ExceptionCheck()) return nullptr;
        const jsize int_opt_len = env->GetArrayLength(int_options);
        if (env->ExceptionCheck()) return nullptr;
        const jsize float_opt_len = env->GetArrayLength(float_options);
        if (env->ExceptionCheck()) return nullptr;
        const jsize meta_len = env->GetArrayLength(out_meta);
        if (env->ExceptionCheck()) return nullptr;

        if (sample_count < 0 || sample_count > kMaxDemSamples ||
            lat_lon_len != sample_count * 2 ||
            bbox_len < 4 || int_opt_len < 6 || float_opt_len < 2 || meta_len < 4) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "DEM relief array lengths out of bounds");
            return nullptr;
        }

        jdouble bbox_buf[4]{};
        jint int_buf[6]{};
        jfloat float_buf[2]{};
        env->GetDoubleArrayRegion(bbox_params, 0, 4, bbox_buf);
        if (env->ExceptionCheck()) return nullptr;
        env->GetIntArrayRegion(int_options, 0, 6, int_buf);
        if (env->ExceptionCheck()) return nullptr;
        env->GetFloatArrayRegion(float_options, 0, 2, float_buf);
        if (env->ExceptionCheck()) return nullptr;

        if (!is_valid_lat_lon(bbox_buf[0], bbox_buf[2]) || !is_valid_lat_lon(bbox_buf[1], bbox_buf[3]) ||
            bbox_buf[0] >= bbox_buf[1] || bbox_buf[2] >= bbox_buf[3] ||
            int_buf[0] < 64 || int_buf[0] > 1536 ||
            int_buf[1] <= 0 || int_buf[2] <= 0 ||
            int_buf[3] < 0 || int_buf[3] > static_cast<jint>(TV_FOG_DEM_PALETTE_SUNLIGHT) ||
            int_buf[4] < 0 || int_buf[5] < 0 ||
            !std::isfinite(float_buf[0]) || !std::isfinite(float_buf[1])) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid DEM relief options or bbox");
            return nullptr;
        }

        std::vector<tv_fog_dem_sample_t> native_samples(static_cast<size_t>(sample_count));
        if (sample_count > 0) {
            std::vector<jdouble> coords(static_cast<size_t>(lat_lon_len));
            std::vector<jshort> elevs(static_cast<size_t>(sample_count));
            env->GetDoubleArrayRegion(sample_lat_lons, 0, lat_lon_len, coords.data());
            if (env->ExceptionCheck()) return nullptr;
            env->GetShortArrayRegion(sample_elevations, 0, sample_count, elevs.data());
            if (env->ExceptionCheck()) return nullptr;

            for (jsize i = 0; i < sample_count; ++i) {
                const double lat = coords[static_cast<size_t>(i) * 2u];
                const double lon = coords[static_cast<size_t>(i) * 2u + 1u];
                if (!is_valid_lat_lon(lat, lon)) {
                    throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid DEM sample coordinate");
                    return nullptr;
                }
                tv_fog_dem_sample_t s{};
                s.lat_deg = lat;
                s.lon_deg = lon;
                s.elevation_m = static_cast<int16_t>(elevs[static_cast<size_t>(i)]);
                s.reserved = 0;
                native_samples[static_cast<size_t>(i)] = s;
            }
        }

        tv_fog_dem_v2_options_t opts{};
        opts.bbox.min_lat = bbox_buf[0];
        opts.bbox.max_lat = bbox_buf[1];
        opts.bbox.min_lon = bbox_buf[2];
        opts.bbox.max_lon = bbox_buf[3];
        opts.bbox.max_dimension_px = static_cast<uint32_t>(int_buf[0]);
        opts.bbox.minor_step_m = static_cast<uint32_t>(int_buf[1]);
        opts.bbox.major_step_m = static_cast<uint32_t>(int_buf[2]);
        opts.palette = static_cast<uint32_t>(int_buf[3]);
        opts.terrace_band_count = static_cast<uint32_t>(int_buf[4]);
        opts.terrace_max_dim_px = static_cast<uint32_t>(int_buf[5]);
        opts.terrace_step_height_m = float_buf[0];
        opts.min_elevation_step_m = float_buf[1];

        ScopedDemOutputV2 relief;
        const tv_fog_status_t st = tv_fog_dem_build_relief_v2(
            native_samples.empty() ? nullptr : native_samples.data(),
            native_samples.size(),
            &opts,
            &relief.value
        );

        jint meta[4] = {
            static_cast<jint>(st),
            static_cast<jint>(relief.value.width),
            static_cast<jint>(relief.value.height),
            static_cast<jint>(relief.value.terrace_band_count),
        };
        env->SetIntArrayRegion(out_meta, 0, 4, meta);
        if (env->ExceptionCheck() || st != TV_FOG_OK) {
            return nullptr;
        }

        const size_t rgba_len =
            static_cast<size_t>(relief.value.width) * static_cast<size_t>(relief.value.height) * 4u;
        const size_t contours_len =
            (relief.value.contours_geojson_utf8 != nullptr) ? relief.value.contours_geojson_len : 0u;
        const size_t terraces_len =
            (relief.value.terraces_geojson_utf8 != nullptr) ? relief.value.terraces_geojson_len : 0u;
        constexpr size_t kHeaderBytes = 12u;
        if (rgba_len > static_cast<size_t>(std::numeric_limits<jsize>::max()) - kHeaderBytes ||
            contours_len > static_cast<size_t>(std::numeric_limits<jsize>::max()) - kHeaderBytes - rgba_len ||
            terraces_len > static_cast<size_t>(std::numeric_limits<jsize>::max()) - kHeaderBytes - rgba_len - contours_len) {
            throw_java_exception(env, "java/lang/IllegalStateException", "DEM relief payload size overflow");
            return nullptr;
        }

        // Pack [u32 rgbaLen][rgba][u32 contoursLen][contours UTF-8][u32 terracesLen][terraces UTF-8]
        // into a single LE jbyteArray so UTF-8 GeoJSON never hits NewStringUTF MUTF-8 aborts.
        std::vector<uint8_t> payload;
        payload.reserve(kHeaderBytes + rgba_len + contours_len + terraces_len);
        append_le_u32(payload, static_cast<uint32_t>(rgba_len));
        if (rgba_len > 0u && relief.value.rgba_pixels != nullptr) {
            payload.insert(payload.end(), relief.value.rgba_pixels, relief.value.rgba_pixels + rgba_len);
        }
        append_le_u32(payload, static_cast<uint32_t>(contours_len));
        if (contours_len > 0u) {
            const auto* p = reinterpret_cast<const uint8_t*>(relief.value.contours_geojson_utf8);
            payload.insert(payload.end(), p, p + contours_len);
        }
        append_le_u32(payload, static_cast<uint32_t>(terraces_len));
        if (terraces_len > 0u) {
            const auto* p = reinterpret_cast<const uint8_t*>(relief.value.terraces_geojson_utf8);
            payload.insert(payload.end(), p, p + terraces_len);
        }

        jbyteArray out = env->NewByteArray(static_cast<jsize>(payload.size()));
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        if (!payload.empty()) {
            env->SetByteArrayRegion(
                out,
                0,
                static_cast<jsize>(payload.size()),
                reinterpret_cast<const jbyte*>(payload.data())
            );
            if (env->ExceptionCheck()) {
                env->DeleteLocalRef(out);
                return nullptr;
            }
        }
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Native DEM relief v2 allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native DEM relief v2 build failure");
        return nullptr;
    }
}

JNIEXPORT jlong JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionCreateNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jint default_style
) {
    try {
        if (default_style < 0 || default_style > static_cast<jint>(TV_FOG_UNION_STYLE_SHARP_HEX)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid fog union style");
            return 0;
        }
        tv_fog_union_t* raw = nullptr;
        if (tv_fog_union_create(&raw) != TV_FOG_OK || raw == nullptr) {
            return 0;
        }
        // INVARIANT: enforce caller-requested style immediately (default TV_FOG_UNION_STYLE_SHARP_HEX = 1, 0 Chaikin).
        if (tv_fog_union_set_style(raw, static_cast<uint32_t>(default_style)) != TV_FOG_OK) {
            tv_fog_union_destroy(raw);
            return 0;
        }
        return fog_union_registry().insert(raw);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native fog union create failure");
        return 0;
    }
}

JNIEXPORT void JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionDestroyNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong handle
) {
    try {
        (void)fog_union_registry().erase_and_close(handle);
    } catch (...) {
        return;
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetStyleNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jint style
) {
    try {
        if (style < 0 || style > static_cast<jint>(TV_FOG_UNION_STYLE_SHARP_HEX)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid fog union style");
            return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        }
        auto entry = fog_union_registry().get(handle);
        if (!entry) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        std::lock_guard<std::mutex> lock(entry->op_mu);
        if (entry->raw == nullptr) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        return static_cast<jint>(tv_fog_union_set_style(entry->raw, static_cast<uint32_t>(style)));
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native fog union set style failure");
        return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetMaxFacetsNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jint max_facets
) {
    try {
        constexpr jint kMaxFacetsCap = 200000;
        if (max_facets < 0 || max_facets > kMaxFacetsCap) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog union maxFacets out of bounds");
            return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        }
        auto entry = fog_union_registry().get(handle);
        if (!entry) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        std::lock_guard<std::mutex> lock(entry->op_mu);
        if (entry->raw == nullptr) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        return static_cast<jint>(tv_fog_union_set_max_facets(entry->raw, static_cast<uint32_t>(max_facets)));
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native fog union set max facets failure");
        return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
    }
}

JNIEXPORT void JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogInvalidateInputNative(
    JNIEnv* env, jclass, jlong handle, jint input
) {
    try {
        if (input == 3) {
            if (auto entry = fog_sdf_registry().get(handle)) {
                std::lock_guard<std::mutex> lock(entry->op_mu);
                entry->published = false;
            }
        } else if (auto entry = fog_union_registry().get(handle)) {
            std::lock_guard<std::mutex> lock(entry->op_mu);
            if (input == 0) entry->cells_ready = false;
            if (input == 1) entry->exact_ready = false;
            if (input == 2) entry->mask_ready = entry->mask_configured = false;
        }
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Fog invalidation failed");
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetCellsNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jlongArray cell_ids,
    jlongArray res7_parents,
    jlongArray res8_parents,
    jdoubleArray lat_deg,
    jdoubleArray lon_deg
) {
    try {
        auto entry = fog_union_registry().get(handle);
        if (!entry) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        std::lock_guard<std::mutex> lock(entry->op_mu);
        if (entry->raw == nullptr) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        entry->cells_ready = false;
        if (env == nullptr || cell_ids == nullptr || res7_parents == nullptr ||
            res8_parents == nullptr || lat_deg == nullptr || lon_deg == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog union cell arrays must not be null");
            return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        }
        const jsize count = env->GetArrayLength(cell_ids);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        const jsize r7_len = env->GetArrayLength(res7_parents);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        const jsize r8_len = env->GetArrayLength(res8_parents);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        const jsize lat_len = env->GetArrayLength(lat_deg);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        const jsize lon_len = env->GetArrayLength(lon_deg);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);

        if (count < 0 || count > kMaxFogCells ||
            r7_len != count || r8_len != count || lat_len != count || lon_len != count) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog union cell array lengths out of bounds");
            return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        }

        const auto n = static_cast<size_t>(count);
        std::vector<tv_fog_union_cell_t> native_cells(n);
        if (n > 0u) {
            std::vector<jlong> ids(n);
            std::vector<jlong> r7(n);
            std::vector<jlong> r8(n);
            std::vector<jdouble> lats(n);
            std::vector<jdouble> lons(n);

            env->GetLongArrayRegion(cell_ids, 0, count, ids.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
            env->GetLongArrayRegion(res7_parents, 0, count, r7.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
            env->GetLongArrayRegion(res8_parents, 0, count, r8.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
            env->GetDoubleArrayRegion(lat_deg, 0, count, lats.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
            env->GetDoubleArrayRegion(lon_deg, 0, count, lons.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);

            for (size_t i = 0u; i < n; ++i) {
                if (!is_valid_lat_lon(lats[i], lons[i])) {
                    throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid fog union cell coordinate");
                    return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
                }
                tv_fog_union_cell_t c{};
                c.cell_id = static_cast<uint64_t>(ids[i]);
                c.res7_parent = static_cast<uint64_t>(r7[i]);
                c.res8_parent = static_cast<uint64_t>(r8[i]);
                c.lat_deg = lats[i];
                c.lon_deg = lons[i];
                native_cells[i] = c;
            }
        }

        const auto status = tv_fog_union_set_cells(
            entry->raw,
            native_cells.empty() ? nullptr : native_cells.data(),
            native_cells.size()
        );
        entry->cells_ready = status == TV_FOG_OK;
        return static_cast<jint>(status);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Fog union cells allocation failed");
        return static_cast<jint>(TV_FOG_ERR_OUT_OF_MEMORY);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native fog union set cells failure");
        return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetPrivacyCirclesNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdoubleArray circles_lat_lon_radius
) {
    try {
        auto entry = fog_union_registry().get(handle);
        if (!entry) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        std::lock_guard<std::mutex> lock(entry->op_mu);
        if (entry->raw == nullptr) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        entry->mask_ready = false;
        entry->mask_configured = false;
        if (env == nullptr || circles_lat_lon_radius == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Privacy circle array must not be null");
            return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        }
        const jsize len = env->GetArrayLength(circles_lat_lon_radius);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        if (len < 0 || (len % 3) != 0 || (len / 3) > kMaxCircles) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Privacy circle array length out of bounds");
            return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
        }

        const auto circle_count = static_cast<size_t>(len / 3);
        std::vector<tv_fog_privacy_circle_t> circles(circle_count);
        if (circle_count > 0u) {
            std::vector<jdouble> raw(static_cast<size_t>(len));
            env->GetDoubleArrayRegion(circles_lat_lon_radius, 0, len, raw.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);

            for (size_t i = 0u; i < circle_count; ++i) {
                const double lat = raw[i * 3u];
                const double lon = raw[i * 3u + 1u];
                const double radius = raw[i * 3u + 2u];
                if (!is_valid_lat_lon(lat, lon) || !std::isfinite(radius) || radius <= 0.0) {
                    throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid fog union privacy circle");
                    return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
                }
                circles[i] = tv_fog_privacy_circle_t{lat, lon, radius};
            }
        }

        const auto status = tv_fog_union_set_privacy_circles(
            entry->raw,
            circles.empty() ? nullptr : circles.data(),
            circles.size()
        );
        entry->mask_ready = status == TV_FOG_OK;
        entry->mask_configured = entry->mask_ready;
        return static_cast<jint>(status);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Fog union privacy circles allocation failed");
        return static_cast<jint>(TV_FOG_ERR_OUT_OF_MEMORY);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native fog union privacy circles failure");
        return static_cast<jint>(TV_FOG_ERR_INVALID_ARG);
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdouble min_lat,
    jdouble max_lat,
    jdouble min_lon,
    jdouble max_lon,
    jdouble zoom,
    jint lod_override,
    jboolean include_rings,
    jlongArray out_meta
) {
    try {
        constexpr jsize kMetaLen = 6;
        if (env == nullptr || out_meta == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog union outMeta must not be null");
            return nullptr;
        }
        const jsize meta_len = env->GetArrayLength(out_meta);
        if (env->ExceptionCheck()) return nullptr;
        if (meta_len < kMetaLen ||
            !is_valid_lat_lon(min_lat, min_lon) || !is_valid_lat_lon(max_lat, max_lon) ||
            min_lat > max_lat ||
            !std::isfinite(zoom) || zoom < 0.0 || zoom > 24.0 ||
            lod_override < 0 || lod_override > static_cast<jint>(TV_FOG_UNION_LOD_RES10)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid fog union query parameters");
            return nullptr;
        }

        jlong meta[kMetaLen] = {static_cast<jlong>(TV_FOG_ERR_INVALID_ARG), 0, 0, 0, 0, 0};
        auto entry = fog_union_registry().get(handle);
        if (!entry) {
            env->SetLongArrayRegion(out_meta, 0, kMetaLen, meta);
            return nullptr;
        }

        std::vector<uint8_t> payload;
        bool payload_ok = false;
        tv_fog_status_t st = TV_FOG_ERR_INVALID_ARG;
        {
            std::lock_guard<std::mutex> lock(entry->op_mu);
            if (entry->raw != nullptr && entry->cells_ready && entry->mask_ready) {
                tv_fog_union_query_t q{};
                q.min_lat = min_lat;
                q.max_lat = max_lat;
                q.min_lon = min_lon;
                q.max_lon = max_lon;
                q.zoom = zoom;
                q.lod_override = static_cast<uint32_t>(lod_override);
                q.emit_geojson = 1u;

                tv_fog_union_view_t view{};
                st = tv_fog_union_build(entry->raw, &q, &view);
                tv_fog_union_facets_view_t facets{};
                if (st == TV_FOG_OK) {
                    (void)tv_fog_union_get_facets(entry->raw, &facets);
                    payload_ok = build_fog_union_payload_bytes(
                        view,
                        facets,
                        include_rings == JNI_TRUE,
                        payload
                    );
                }
                meta[0] = static_cast<jlong>(st);
                meta[1] = static_cast<jlong>(view.ring_count);
                meta[2] = static_cast<jlong>(view.total_coord_pairs);
                meta[3] = static_cast<jlong>(facets.facet_segment_count);
                meta[4] = static_cast<jlong>(view.resolved_lod);
                meta[5] = static_cast<jlong>(view.build_time_us);
            }
        }

        env->SetLongArrayRegion(out_meta, 0, kMetaLen, meta);
        if (env->ExceptionCheck() || st != TV_FOG_OK) {
            return nullptr;
        }
        if (!payload_ok) {
            throw_java_exception(env, "java/lang/IllegalStateException", "Fog union payload size overflow");
            return nullptr;
        }

        jbyteArray out = env->NewByteArray(static_cast<jsize>(payload.size()));
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        if (!payload.empty()) {
            env->SetByteArrayRegion(
                out,
                0,
                static_cast<jsize>(payload.size()),
                reinterpret_cast<const jbyte*>(payload.data())
            );
            if (env->ExceptionCheck()) {
                env->DeleteLocalRef(out);
                return nullptr;
            }
        }
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Native fog union build allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native fog union build failure");
        return nullptr;
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildExactPolygonsNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdoubleArray vertex_lats_deg,
    jdoubleArray vertex_lons_deg,
    jintArray cell_vertex_offsets,
    jint cell_count,
    jdoubleArray viewport_opt,
    jboolean include_rings,
    jlongArray out_meta
) {
    try {
        constexpr jsize kMetaLen = 6;
        auto entry = fog_union_registry().get(handle);
        if (!entry) return nullptr;
        std::lock_guard<std::mutex> lock(entry->op_mu);
        entry->exact_ready = false;
        constexpr size_t kMaxTotalVertices = static_cast<size_t>(kMaxFogCells) * 16u;
        if (env == nullptr || vertex_lats_deg == nullptr || vertex_lons_deg == nullptr ||
            cell_vertex_offsets == nullptr || out_meta == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Exact polygon arrays must not be null");
            return nullptr;
        }
        const jsize lats_len = env->GetArrayLength(vertex_lats_deg);
        if (env->ExceptionCheck()) return nullptr;
        const jsize lons_len = env->GetArrayLength(vertex_lons_deg);
        if (env->ExceptionCheck()) return nullptr;
        const jsize offsets_len = env->GetArrayLength(cell_vertex_offsets);
        if (env->ExceptionCheck()) return nullptr;
        const jsize meta_len = env->GetArrayLength(out_meta);
        if (env->ExceptionCheck()) return nullptr;

        if (cell_count < 0 || cell_count > kMaxFogCells ||
            lats_len < 0 || lats_len != lons_len ||
            static_cast<size_t>(lats_len) > kMaxTotalVertices ||
            offsets_len != cell_count + 1 || meta_len < kMetaLen) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Exact polygon array lengths out of bounds");
            return nullptr;
        }

        tv_fog_viewport_bbox_t vp_bbox{};
        bool has_vp = false;
        if (viewport_opt != nullptr) {
            const jsize vp_len = env->GetArrayLength(viewport_opt);
            if (env->ExceptionCheck()) return nullptr;
            if (vp_len < 4) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Viewport bbox length must be >= 4");
                return nullptr;
            }
            jdouble vp_buf[4]{};
            env->GetDoubleArrayRegion(viewport_opt, 0, 4, vp_buf);
            if (env->ExceptionCheck()) return nullptr;
            if (!is_valid_lat_lon(vp_buf[0], vp_buf[2]) || !is_valid_lat_lon(vp_buf[1], vp_buf[3]) ||
                vp_buf[0] > vp_buf[1]) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid viewport bbox coordinates");
                return nullptr;
            }
            vp_bbox = tv_fog_viewport_bbox_t{vp_buf[0], vp_buf[1], vp_buf[2], vp_buf[3]};
            has_vp = true;
        }

        const auto n_offsets = static_cast<size_t>(cell_count) + 1u;
        std::vector<jint> raw_offsets(n_offsets, 0);
        env->GetIntArrayRegion(cell_vertex_offsets, 0, static_cast<jsize>(n_offsets), raw_offsets.data());
        if (env->ExceptionCheck()) return nullptr;
        if (raw_offsets[0] != 0) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Cell vertex offsets must start at 0");
            return nullptr;
        }

        std::vector<uint32_t> u32_offsets(n_offsets, 0u);
        for (size_t i = 0u; i < n_offsets; ++i) {
            if (raw_offsets[i] < 0 || raw_offsets[i] > lats_len) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Cell vertex offset exceeds vertex array length");
                return nullptr;
            }
            u32_offsets[i] = static_cast<uint32_t>(raw_offsets[i]);
        }
        for (size_t c = 0u; c < static_cast<size_t>(cell_count); ++c) {
            if (u32_offsets[c + 1u] < u32_offsets[c]) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Cell vertex offsets must be monotonic");
                return nullptr;
            }
            const uint32_t vcnt = u32_offsets[c + 1u] - u32_offsets[c];
            if (vcnt < 3u || vcnt > 16u) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Cell vertex count must be in [3, 16]");
                return nullptr;
            }
        }

        const uint32_t used_verts = (cell_count > 0) ? u32_offsets[static_cast<size_t>(cell_count)] : 0u;
        if (used_verts != static_cast<uint32_t>(lats_len)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Incomplete exact polygon offsets");
            return nullptr;
        }
        std::vector<jdouble> lats(static_cast<size_t>(used_verts));
        std::vector<jdouble> lons(static_cast<size_t>(used_verts));
        if (used_verts > 0u) {
            env->GetDoubleArrayRegion(vertex_lats_deg, 0, static_cast<jsize>(used_verts), lats.data());
            if (env->ExceptionCheck()) return nullptr;
            env->GetDoubleArrayRegion(vertex_lons_deg, 0, static_cast<jsize>(used_verts), lons.data());
            if (env->ExceptionCheck()) return nullptr;
            for (size_t v = 0u; v < static_cast<size_t>(used_verts); ++v) {
                if (!std::isfinite(lats[v]) || lats[v] < -90.0 || lats[v] > 90.0 ||
                    !std::isfinite(lons[v]) || lons[v] < -360.0 || lons[v] > 360.0) {
                    throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid exact polygon vertex coordinate");
                    return nullptr;
                }
            }
        }

        jlong meta[kMetaLen] = {static_cast<jlong>(TV_FOG_ERR_INVALID_ARG), 0, 0, 0, 0, 0};

        std::vector<uint8_t> payload;
        bool payload_ok = false;
        tv_fog_status_t st = TV_FOG_ERR_INVALID_ARG;
        {
            if (entry->raw != nullptr && entry->mask_ready) {
                tv_fog_union_view_t view{};
                st = tv_fog_union_build_exact_polygons(
                    entry->raw,
                    lats.empty() ? nullptr : lats.data(),
                    lons.empty() ? nullptr : lons.data(),
                    u32_offsets.data(),
                    static_cast<uint32_t>(cell_count),
                    has_vp ? &vp_bbox : nullptr,
                    &view
                );
                tv_fog_union_facets_view_t facets{};
                if (st == TV_FOG_OK) {
                    (void)tv_fog_union_get_facets(entry->raw, &facets);
                    payload_ok = build_fog_union_payload_bytes(
                        view,
                        facets,
                        include_rings == JNI_TRUE,
                        payload
                    );
                }
                meta[0] = static_cast<jlong>(st);
                meta[1] = static_cast<jlong>(view.ring_count);
                meta[2] = static_cast<jlong>(view.total_coord_pairs);
                meta[3] = static_cast<jlong>(facets.facet_segment_count);
                meta[4] = static_cast<jlong>(view.resolved_lod);
                meta[5] = static_cast<jlong>(view.build_time_us);
            }
        }

        env->SetLongArrayRegion(out_meta, 0, kMetaLen, meta);
        if (env->ExceptionCheck() || st != TV_FOG_OK) {
            return nullptr;
        }
        if (!payload_ok) {
            throw_java_exception(env, "java/lang/IllegalStateException", "Exact polygon payload size overflow");
            return nullptr;
        }

        jbyteArray out = env->NewByteArray(static_cast<jsize>(payload.size()));
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        if (!payload.empty()) {
            env->SetByteArrayRegion(
                out,
                0,
                static_cast<jsize>(payload.size()),
                reinterpret_cast<const jbyte*>(payload.data())
            );
            if (env->ExceptionCheck()) {
                env->DeleteLocalRef(out);
                return nullptr;
            }
        }
        entry->exact_ready = true;
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Native exact polygon allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native exact polygon build failure");
        return nullptr;
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildAmphitheaterNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jdouble min_lat,
    jdouble max_lat,
    jdouble min_lon,
    jdouble max_lon,
    jdouble zoom,
    jint lod_override,
    jdouble inset_macro_m,
    jdouble inset_upper_m,
    jlongArray out_meta
) {
    try {
        constexpr jsize kMetaLen = 3;
        constexpr double kMaxInsetM = 2000.0;
        if (env == nullptr || out_meta == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Amphitheater outMeta must not be null");
            return nullptr;
        }
        const jsize meta_len = env->GetArrayLength(out_meta);
        if (env->ExceptionCheck()) {
            return nullptr;
        }
        if (meta_len < kMetaLen ||
            !is_valid_lat_lon(min_lat, min_lon) || !is_valid_lat_lon(max_lat, max_lon) ||
            min_lat > max_lat ||
            !std::isfinite(zoom) || zoom < 0.0 || zoom > 24.0 ||
            lod_override < 0 || lod_override > static_cast<jint>(TV_FOG_UNION_LOD_RES10) ||
            !std::isfinite(inset_macro_m) || !std::isfinite(inset_upper_m) ||
            inset_macro_m < 0.0 || inset_upper_m < inset_macro_m || inset_upper_m > kMaxInsetM) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid amphitheater query parameters");
            return nullptr;
        }

        jlong meta[kMetaLen] = {static_cast<jlong>(TV_FOG_ERR_INVALID_ARG), 0, 0};
        auto entry = fog_union_registry().get(handle);
        if (!entry) {
            env->SetLongArrayRegion(out_meta, 0, kMetaLen, meta);
            return nullptr;
        }

        std::vector<uint8_t> payload;
        bool payload_ok = false;
        tv_fog_status_t st = TV_FOG_ERR_INVALID_ARG;
        {
            std::lock_guard<std::mutex> lock(entry->op_mu);
            if (entry->raw != nullptr && entry->cells_ready && entry->mask_ready) {
                tv_fog_amphitheater_query_t q{};
                q.base.min_lat = min_lat;
                q.base.max_lat = max_lat;
                q.base.min_lon = min_lon;
                q.base.max_lon = max_lon;
                q.base.zoom = zoom;
                q.base.lod_override = static_cast<uint32_t>(lod_override);
                q.base.emit_geojson = 1u;
                q.inset_macro_m = inset_macro_m;
                q.inset_upper_m = inset_upper_m;

                tv_fog_amphitheater_view_t view{};
                st = tv_fog_union_build_amphitheater(entry->raw, &q, &view);
                tv_fog_union_facets_view_t facets{};
                if (st == TV_FOG_OK) {
                    (void)tv_fog_union_get_facets(entry->raw, &facets);
                    payload_ok = build_amphitheater_payload_bytes(view, facets, payload);
                }
                meta[0] = static_cast<jlong>(st);
                meta[1] = static_cast<jlong>(view.resolved_lod);
                meta[2] = static_cast<jlong>(view.build_time_us);
            }
        }

        env->SetLongArrayRegion(out_meta, 0, kMetaLen, meta);
        if (env->ExceptionCheck() || st != TV_FOG_OK) {
            return nullptr;
        }
        if (!payload_ok) {
            throw_java_exception(env, "java/lang/IllegalStateException", "Amphitheater payload size overflow");
            return nullptr;
        }

        jbyteArray out = env->NewByteArray(static_cast<jsize>(payload.size()));
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        if (!payload.empty()) {
            env->SetByteArrayRegion(
                out,
                0,
                static_cast<jsize>(payload.size()),
                reinterpret_cast<const jbyte*>(payload.data())
            );
            if (env->ExceptionCheck()) {
                env->DeleteLocalRef(out);
                return nullptr;
            }
        }
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Native amphitheater allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native amphitheater build failure");
        return nullptr;
    }
}

JNIEXPORT jlong JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterCreate(
    JNIEnv* env,
    jclass /*clazz*/,
    jint max_open_files
) {
    try {
        if (max_open_files < 0) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "maxOpenFiles must be non-negative");
            return 0;
        }
        tv_world_tile_router_t* router = tv_world_tile_router_create(static_cast<uint32_t>(max_open_files));
        if (router == nullptr) {
            throw_java_exception(env, "java/lang/OutOfMemoryError", "World tile router allocation failed");
            return 0;
        }
        return world_router_registry().insert(router);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "World tile router allocation failed");
        return 0;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "World tile router creation failure");
        return 0;
    }
}

JNIEXPORT void JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterDestroy(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle
) {
    try {
        (void)world_router_registry().erase_and_close(handle);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "World tile router destroy failure");
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterSetPacks(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jobjectArray pack_ids,
    jobjectArray paths,
    jdoubleArray bboxes_flat,
    jintArray priorities,
    jbyteArray flags,
    jlongArray out_generation
) {
    try {
        if (env == nullptr || pack_ids == nullptr || paths == nullptr ||
            bboxes_flat == nullptr || priorities == nullptr || flags == nullptr ||
            out_generation == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "World router pack arguments must not be null");
            return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
        }

        const jsize n = env->GetArrayLength(pack_ids);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
        const jsize paths_len = env->GetArrayLength(paths);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
        const jsize bboxes_len = env->GetArrayLength(bboxes_flat);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
        const jsize prio_len = env->GetArrayLength(priorities);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
        const jsize flags_len = env->GetArrayLength(flags);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
        const jsize gen_len = env->GetArrayLength(out_generation);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);

        if (n < 0 || n > kMaxWorldPacks ||
            paths_len != n ||
            prio_len != n ||
            bboxes_len != n * 4 ||
            flags_len != n * 2 ||
            gen_len < 1) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "World router pack array lengths out of bounds");
            return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
        }

        const auto count = static_cast<size_t>(n);
        std::vector<jdouble> bboxes(count * 4u);
        std::vector<jint> prios(count);
        std::vector<jbyte> raw_flags(count * 2u);
        if (count > 0u) {
            env->GetDoubleArrayRegion(bboxes_flat, 0, bboxes_len, bboxes.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
            env->GetIntArrayRegion(priorities, 0, prio_len, prios.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
            env->GetByteArrayRegion(flags, 0, flags_len, raw_flags.data());
            if (env->ExceptionCheck()) return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
        }

        std::vector<std::string> id_storage;
        std::vector<std::string> path_storage;
        id_storage.reserve(count);
        path_storage.reserve(count);

        for (jsize i = 0; i < n; ++i) {
            const size_t idx = static_cast<size_t>(i);
            const double min_lon = bboxes[idx * 4u + 0u];
            const double min_lat = bboxes[idx * 4u + 1u];
            const double max_lon = bboxes[idx * 4u + 2u];
            const double max_lat = bboxes[idx * 4u + 3u];
            if (!std::isfinite(min_lon) || !std::isfinite(min_lat) ||
                !std::isfinite(max_lon) || !std::isfinite(max_lat) ||
                min_lon < -180.0 || max_lon > 180.0 ||
                min_lat < -90.0 || max_lat > 90.0 ||
                min_lon >= max_lon || min_lat >= max_lat ||
                prios[idx] < 0) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid world pack bbox or priority");
                return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
            }

            ScopedJniLocalRef id_ref(env, env->GetObjectArrayElement(pack_ids, i));
            if (env->ExceptionCheck() || id_ref.get() == nullptr) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "World pack ID must not be null");
                return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
            }
            ScopedJniLocalRef path_ref(env, env->GetObjectArrayElement(paths, i));
            if (env->ExceptionCheck() || path_ref.get() == nullptr) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "World pack path must not be null");
                return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
            }

            ScopedJniUtfChars id_utf(env, static_cast<jstring>(id_ref.get()));
            if (env->ExceptionCheck() || !id_utf.valid() || id_utf.size() > 128u) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid world pack ID");
                return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
            }
            ScopedJniUtfChars path_utf(env, static_cast<jstring>(path_ref.get()));
            if (env->ExceptionCheck() || !path_utf.valid() || !is_safe_jni_path(path_utf.c_str(), path_utf.size())) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Unsafe or invalid world pack path");
                return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
            }

            id_storage.emplace_back(id_utf.c_str(), id_utf.size());
            path_storage.emplace_back(path_utf.c_str(), path_utf.size());
        }

        std::vector<tv_world_pack_entry_t> c_entries(count);
        for (size_t i = 0u; i < count; ++i) {
            c_entries[i].pack_id = id_storage[i].c_str();
            c_entries[i].basemap_pmtiles_path = path_storage[i].c_str();
            c_entries[i].min_lon = bboxes[i * 4u + 0u];
            c_entries[i].min_lat = bboxes[i * 4u + 1u];
            c_entries[i].max_lon = bboxes[i * 4u + 2u];
            c_entries[i].max_lat = bboxes[i * 4u + 3u];
            c_entries[i].priority_rank = static_cast<uint32_t>(prios[i]);
            c_entries[i].is_clipped_poly = (raw_flags[i * 2u + 0u] != 0) ? 1u : 0u;
            c_entries[i].is_world_base = (raw_flags[i * 2u + 1u] != 0) ? 1u : 0u;
            c_entries[i].reserved[0] = 0u;
            c_entries[i].reserved[1] = 0u;
        }

        auto entry = world_router_registry().get(handle);
        if (!entry) {
            return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
        }

        uint64_t new_gen = 0u;
        tv_world_tile_status_t st = TV_WORLD_TILE_ERR_INVALID_ARG;
        {
            std::shared_lock<std::shared_mutex> lock(entry->op_mu);
            if (entry->raw != nullptr) {
                st = tv_world_tile_router_set_packs(
                    entry->raw,
                    c_entries.empty() ? nullptr : c_entries.data(),
                    c_entries.size(),
                    &new_gen
                );
            }
        }

        const jlong gen_val = static_cast<jlong>(new_gen);
        env->SetLongArrayRegion(out_generation, 0, 1, &gen_val);
        if (env->ExceptionCheck()) {
            return static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG);
        }
        return static_cast<jint>(st);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "World router pack table allocation failed");
        return static_cast<jint>(TV_WORLD_TILE_ERR_OOM);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "World router setPacks failure");
        return static_cast<jint>(TV_WORLD_TILE_ERR_CORRUPT);
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterGetTile(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jint z,
    jint x,
    jint y,
    jlongArray out_meta
) {
    try {
        constexpr jsize kMetaLen = 5;
        if (env == nullptr || out_meta == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "World router outMeta must not be null");
            return nullptr;
        }
        const jsize meta_len = env->GetArrayLength(out_meta);
        if (env->ExceptionCheck()) return nullptr;
        if (meta_len < kMetaLen) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "World router outMeta length must be >= 5");
            return nullptr;
        }

        jlong meta[kMetaLen] = {static_cast<jlong>(TV_WORLD_TILE_ERR_INVALID_ARG), 0, 0, 0, 0};
        if (z < 0 || z > static_cast<jint>(TV_WORLD_TILE_MAX_ZOOM) || x < 0 || y < 0) {
            env->SetLongArrayRegion(out_meta, 0, kMetaLen, meta);
            return nullptr;
        }
        const uint64_t limit = 1ull << static_cast<unsigned>(z);
        if (static_cast<uint64_t>(x) >= limit || static_cast<uint64_t>(y) >= limit) {
            env->SetLongArrayRegion(out_meta, 0, kMetaLen, meta);
            return nullptr;
        }

        auto entry = world_router_registry().get(handle);
        if (!entry) {
            env->SetLongArrayRegion(out_meta, 0, kMetaLen, meta);
            return nullptr;
        }

        ScopedWorldTileResult scoped_res;
        tv_world_tile_status_t st = TV_WORLD_TILE_ERR_INVALID_ARG;
        {
            std::shared_lock<std::shared_mutex> lock(entry->op_mu);
            if (entry->raw != nullptr) {
                st = tv_world_tile_router_get_tile(
                    entry->raw,
                    static_cast<uint8_t>(z),
                    static_cast<uint32_t>(x),
                    static_cast<uint32_t>(y),
                    &scoped_res.value
                );
            }
        }

        meta[0] = static_cast<jlong>(st);
        meta[1] = static_cast<jlong>(scoped_res.value.generation);
        meta[2] = static_cast<jlong>(scoped_res.value.is_gzipped);
        meta[3] = static_cast<jlong>(scoped_res.value.was_merged);
        meta[4] = static_cast<jlong>(scoped_res.value.source_pack_count);
        env->SetLongArrayRegion(out_meta, 0, kMetaLen, meta);
        if (env->ExceptionCheck() || st != TV_WORLD_TILE_OK) {
            return nullptr;
        }

        if (scoped_res.value.len > static_cast<size_t>(std::numeric_limits<jsize>::max())) {
            throw_java_exception(env, "java/lang/IllegalStateException", "World tile byte size exceeds jsize");
            return nullptr;
        }
        const auto byte_len = static_cast<jsize>(scoped_res.value.len);
        jbyteArray out = env->NewByteArray(byte_len);
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        if (byte_len > 0 && scoped_res.value.data != nullptr) {
            env->SetByteArrayRegion(
                out,
                0,
                byte_len,
                reinterpret_cast<const jbyte*>(scoped_res.value.data)
            );
            if (env->ExceptionCheck()) {
                env->DeleteLocalRef(out);
                return nullptr;
            }
        }
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "World tile allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "World router getTile failure");
        return nullptr;
    }
}

JNIEXPORT jlong JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterGeneration(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong handle
) {
    try {
        auto entry = world_router_registry().get(handle);
        if (!entry) return 0;
        std::shared_lock<std::shared_mutex> lock(entry->op_mu);
        return (entry->raw != nullptr) ? static_cast<jlong>(tv_world_tile_router_generation(entry->raw)) : 0;
    } catch (...) {
        return 0;
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterOpenFdCount(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong handle
) {
    try {
        auto entry = world_router_registry().get(handle);
        if (!entry) return 0;
        std::shared_lock<std::shared_mutex> lock(entry->op_mu);
        return (entry->raw != nullptr) ? static_cast<jint>(tv_world_tile_router_open_fd_count(entry->raw)) : 0;
    } catch (...) {
        return 0;
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogVolumetricSdfAbiVersionNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    return static_cast<jint>(tv_fog_volumetric_sdf_abi_version());
}

JNIEXPORT jdouble JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogVolumetricDissolveWidthMetersNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jdouble zoom
) {
    return tv_fog_volumetric_dissolve_width_meters(zoom);
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildVolumetricNoise3dRgba8Native(
    JNIEnv* env,
    jclass /*clazz*/,
    jint size_px,
    jint seed
) {
    try {
        if (env == nullptr) {
            return nullptr;
        }
        const uint32_t n = (size_px == 0) ? TV_FOG_VOLUMETRIC_NOISE_DEFAULT_SIZE
                                          : (size_px > 0 ? static_cast<uint32_t>(size_px) : 0u);
        if (n < 16u || n > 128u || (n & (n - 1u)) != 0u) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Volumetric noise 3D sizePx must be POT in [16, 128]");
            return nullptr;
        }
        const size_t byte_len = static_cast<size_t>(n) * n * n * 4u;
        std::vector<uint8_t> buf(byte_len);
        const tv_fog_sdf_status_t st = tv_fog_build_volumetric_noise_3d_rgba8(
            n,
            static_cast<uint32_t>(seed),
            buf.data(),
            buf.size()
        );
        if (st == TV_FOG_SDF_ERR_OUT_OF_MEMORY) {
            throw_java_exception(env, "java/lang/OutOfMemoryError", "Volumetric noise 3D allocation failed");
            return nullptr;
        }
        if (st != TV_FOG_SDF_OK) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Volumetric noise 3D generation failed");
            return nullptr;
        }
        jbyteArray out = env->NewByteArray(static_cast<jsize>(byte_len));
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        env->SetByteArrayRegion(
            out,
            0,
            static_cast<jsize>(byte_len),
            reinterpret_cast<const jbyte*>(buf.data())
        );
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(out);
            return nullptr;
        }
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Volumetric noise 3D allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Volumetric noise 3D JNI failure");
        return nullptr;
    }
}

JNIEXPORT jlong JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfSessionCreateNative(
    JNIEnv* env,
    jclass /*clazz*/
) {
    try {
        tv_fog_sdf_session_t* raw = nullptr;
        const tv_fog_sdf_status_t st = tv_fog_sdf_session_create(&raw);
        if (st != TV_FOG_SDF_OK || raw == nullptr) {
            throw_java_exception(env, "java/lang/OutOfMemoryError", "Failed to create native fog SDF session");
            return 0;
        }
        return fog_sdf_registry().insert(raw);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Fog SDF session registry allocation failed");
        return 0;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Fog SDF session create failure");
        return 0;
    }
}

JNIEXPORT void JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfSessionDestroyNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle
) {
    try {
        (void)fog_sdf_registry().erase_and_close(handle);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Fog SDF session destroy failure");
    }
}

static bool read_sdf_viewport(
    JNIEnv* env, jdoubleArray scalar_params, jdoubleArray near_clipped_proj_opt,
    jintArray int_options, jdoubleArray frustum_bbox_opt, jdoubleArray out_double_meta,
    jlongArray out_long_meta, tv_fog_sdf_viewport_params_t& vp
) {
    constexpr jsize kScalarsLen = 9;
    constexpr jsize kIntOptsLen = 2;
    constexpr jsize kDoubleMetaLen = 11;
    constexpr jsize kLongMetaLen = 7;
    if (env == nullptr || scalar_params == nullptr || int_options == nullptr ||
        out_double_meta == nullptr || out_long_meta == nullptr) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog SDF viewport arguments must not be null");
        return false;
    }
    const jsize sc_len = env->GetArrayLength(scalar_params);
    if (env->ExceptionCheck()) return false;
    const jsize io_len = env->GetArrayLength(int_options);
    if (env->ExceptionCheck()) return false;
    const jsize dm_len = env->GetArrayLength(out_double_meta);
    if (env->ExceptionCheck()) return false;
    const jsize lm_len = env->GetArrayLength(out_long_meta);
    if (env->ExceptionCheck()) return false;

    if (sc_len < kScalarsLen || io_len < kIntOptsLen || dm_len < kDoubleMetaLen || lm_len < kLongMetaLen) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog SDF viewport array bounds invalid");
        return false;
    }

    jdouble scalars[kScalarsLen]{};
    env->GetDoubleArrayRegion(scalar_params, 0, kScalarsLen, scalars);
    if (env->ExceptionCheck()) return false;

    jint iopts[kIntOptsLen]{};
    env->GetIntArrayRegion(int_options, 0, kIntOptsLen, iopts);
    if (env->ExceptionCheck()) return false;

    vp.center_lat_deg = scalars[0];
    vp.center_lon_deg = scalars[1];
    vp.zoom = scalars[2];
    vp.pitch_rad = scalars[3];
    vp.bearing_rad = scalars[4];
    vp.fov_rad = scalars[5];
    vp.viewport_width_pt = scalars[6];
    vp.viewport_height_pt = scalars[7];
    vp.overscan_factor = scalars[8];

    if (near_clipped_proj_opt != nullptr) {
        const jsize proj_len = env->GetArrayLength(near_clipped_proj_opt);
        if (env->ExceptionCheck()) return false;
        if (proj_len < 16) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "nearClippedProj length must be >= 16");
            return false;
        }
        env->GetDoubleArrayRegion(near_clipped_proj_opt, 0, 16, vp.near_clipped_proj);
        if (env->ExceptionCheck()) return false;
        vp.has_near_clipped_proj = 1u;
    }

    if (iopts[0] < 0 || iopts[1] < 0) {
        throw_java_exception(env, "java/lang/IllegalArgumentException", "gridSizePx and lodOverride must be non-negative");
        return false;
    }
    vp.grid_size_px = static_cast<uint32_t>(iopts[0]);
    vp.lod_override = static_cast<uint32_t>(iopts[1]);

    if (frustum_bbox_opt != nullptr) {
        const jsize fb_len = env->GetArrayLength(frustum_bbox_opt);
        if (env->ExceptionCheck()) return false;
        if (fb_len < 4) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "frustumBBox length must be >= 4");
            return false;
        }
        jdouble fb[4]{};
        env->GetDoubleArrayRegion(frustum_bbox_opt, 0, 4, fb);
        if (env->ExceptionCheck()) return false;
        vp.has_explicit_frustum_bbox = 1u;
        vp.frustum_min_lat_deg = fb[0];
        vp.frustum_max_lat_deg = fb[1];
        vp.frustum_min_lon_deg = fb[2];
        vp.frustum_max_lon_deg = fb[3];
    }

    return true;
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetH3CellsNative(
    JNIEnv* env, jclass, jlong handle, jlongArray ids
) {
    try {
        auto entry = fog_union_registry().get(handle);
        if (!entry) return TV_FOG_ERR_INVALID_ARG;
        std::lock_guard<std::mutex> lock(entry->op_mu);
        entry->exact_ready = false;
        if (!entry->raw || !ids || !env) return TV_FOG_ERR_INVALID_ARG;
        const auto n = env->GetArrayLength(ids);
        if (env->ExceptionCheck() || n < 0 || n > kMaxFogCells) return TV_FOG_ERR_INVALID_ARG;
        std::vector<jlong> words(static_cast<size_t>(n));
        if (n) env->GetLongArrayRegion(ids, 0, n, words.data());
        if (env->ExceptionCheck()) return TV_FOG_ERR_INVALID_ARG;
        const std::vector<uint64_t> cells(words.begin(), words.end());
        const auto status = traverse::adapters::fog::set_h3_cells(entry->raw, cells.data(), cells.size());
        entry->exact_ready = status == TV_FOG_OK;
        return status;
    } catch (...) {
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfPairNative(
    JNIEnv* env, jclass, jlong session_id, jlong source_id, jint operation, jlong cell,
    jdoubleArray scalars, jdoubleArray projection, jintArray options, jdoubleArray bounds,
    jdoubleArray doubles, jlongArray longs
) {
    try {
        auto s = fog_sdf_registry().get(session_id);
        if (!s || !env) return nullptr;
        std::lock_guard<std::mutex> guard(s->op_mu);
        const bool current = s->published && s->paired_owner == source_id;
        s->published = false;
        if (!s->raw || !doubles || !longs) return nullptr;
        const auto nd = env->GetArrayLength(doubles);
        if (env->ExceptionCheck() || nd < 11) return nullptr;
        const auto nl = env->GetArrayLength(longs);
        if (env->ExceptionCheck() || nl < 15) return nullptr;
        jlong lm[15]{};
        jdouble dm[11]{};
        lm[0] = TV_FOG_SDF_ERR_INVALID_ARG;
        auto u = fog_union_registry().get(source_id);
        if (!u) {
            env->SetLongArrayRegion(longs, 0, 15, lm);
            return nullptr;
        }
        std::lock_guard<std::mutex> source_guard(u->op_mu);
        tv_fog_sdf_paired_view_t pair{};
        tv_fog_sdf_dirty_rect_t rect{};
        if (u->raw && u->sdf_ready()) {
            if (operation == 0) {
                tv_fog_sdf_viewport_params_t vp{};
                if (!read_sdf_viewport(env, scalars, projection, options, bounds, doubles, longs, vp)) return nullptr;
                lm[0] = tv_fog_sdf_build_paired_viewport_r16f(s->raw, u->raw, &vp, &pair);
            } else if (!current) {
                lm[0] = TV_FOG_SDF_NEEDS_FULL_REBUILD;
            } else if (operation == 1) {
                lm[0] = tv_fog_sdf_current_paired_view(s->raw, &pair);
            } else if (operation == 2) {
                lm[0] = traverse::adapters::fog::patch_h3(s->raw, u->raw, static_cast<uint64_t>(cell), &rect, &pair);
            }
        }
        if (lm[0] != TV_FOG_SDF_OK) {
            env->SetDoubleArrayRegion(doubles, 0, 11, dm);
            if (env->ExceptionCheck()) return nullptr;
            env->SetLongArrayRegion(longs, 0, 15, lm);
            if (!env->ExceptionCheck() && lm[0] == TV_FOG_SDF_NO_OP) s->published = current;
            return nullptr;
        }
        const auto& grid = pair.aux_sdf;
        const auto& m = grid.meta;
        if (!grid.r16f_texels || !pair.generation_id || pair.generation_id != m.generation_id ||
            pair.exact_m0.ring_count != m.source_ring_count || pair.exact_m0.resolved_lod != m.resolved_lod ||
            m.width_px > TV_FOG_SDF_MAX_GRID_SIZE || m.width_px != m.height_px ||
            grid.byte_len != static_cast<size_t>(m.width_px) * m.height_px * 2) return nullptr;
        const auto w = operation == 2 ? rect.width : m.width_px;
        const auto h = operation == 2 ? rect.height : m.height_px;
        if (!w || !h || w > m.width_px || h > m.height_px || rect.x0 > m.width_px - w || rect.y0 > m.height_px - h)
            return nullptr;
        std::vector<uint8_t> payload;
        if (!build_fog_union_payload_bytes(pair.exact_m0, {}, true, payload)) return nullptr;
        const size_t bytes = static_cast<size_t>(w) * h * 2;
        if (payload.size() > static_cast<size_t>(std::numeric_limits<jsize>::max()) - bytes) return nullptr;
        payload.reserve(payload.size() + bytes);
        for (uint32_t y = 0; y < h; ++y) {
            const auto* row = grid.r16f_texels + static_cast<size_t>(y + rect.y0) * m.width_px + rect.x0;
            for (uint32_t x = 0; x < w; ++x) {
                payload.push_back(static_cast<uint8_t>(row[x]));
                payload.push_back(static_cast<uint8_t>(row[x] >> 8));
            }
        }
        pack_sdf_grid_meta(m, dm, lm + 1);
        lm[7] = rect.x0; lm[8] = rect.y0; lm[9] = rect.width; lm[10] = rect.height;
        lm[11] = static_cast<jlong>(rect.patch_time_us);
        lm[12] = pair.exact_m0.total_coord_pairs;
        lm[13] = static_cast<jlong>(pair.geometry_revision);
        lm[14] = static_cast<jlong>(pair.mask_revision);
        const auto n = static_cast<jsize>(payload.size());
        auto out = env->NewByteArray(n);
        if (!out || env->ExceptionCheck()) return nullptr;
        env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte*>(payload.data()));
        if (!env->ExceptionCheck()) env->SetDoubleArrayRegion(doubles, 0, 11, dm);
        if (!env->ExceptionCheck()) env->SetLongArrayRegion(longs, 0, 15, lm);
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(out);
            return nullptr;
        }
        s->paired_owner = source_id;
        s->published = true;
        return out;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Paired fog snapshot failed");
        return nullptr;
    }
}

JNIEXPORT jshortArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfBuildViewportR16fNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong sdf_handle,
    jlong union_handle,
    jdoubleArray scalar_params,
    jdoubleArray near_clipped_proj_opt,
    jintArray int_options,
    jdoubleArray frustum_bbox_opt,
    jdoubleArray out_double_meta,
    jlongArray out_long_meta
) {
    try {
        auto sdf_entry = fog_sdf_registry().get(sdf_handle);
        if (!sdf_entry) return nullptr;
        std::lock_guard<std::mutex> sdf_lock(sdf_entry->op_mu);
        sdf_entry->published = false;
        sdf_entry->paired_owner = 0;
        constexpr jsize kDoubleMetaLen = 11;
        constexpr jsize kLongMetaLen = 7;
        tv_fog_sdf_viewport_params_t vp{};
        if (!read_sdf_viewport(env, scalar_params, near_clipped_proj_opt, int_options, frustum_bbox_opt,
                               out_double_meta, out_long_meta, vp)) return nullptr;

        jlong lmeta[kLongMetaLen] = {static_cast<jlong>(TV_FOG_SDF_ERR_INVALID_ARG), 0, 0, 0, 0, 0, 0};
        jdouble dmeta[kDoubleMetaLen]{};

        auto union_entry = fog_union_registry().get(union_handle);
        if (!union_entry) {
            env->SetLongArrayRegion(out_long_meta, 0, kLongMetaLen, lmeta);
            return nullptr;
        }

        std::lock_guard<std::mutex> union_lock(union_entry->op_mu);
        std::vector<jshort> texels_copy;
        tv_fog_sdf_status_t st = TV_FOG_SDF_ERR_INVALID_ARG;
        {
            if (sdf_entry->raw && union_entry->raw && union_entry->sdf_ready()) {
                tv_fog_sdf_view_t view{};
                st = tv_fog_sdf_build_viewport_r16f(sdf_entry->raw, union_entry->raw, &vp, &view);
                lmeta[0] = static_cast<jlong>(st);
                if (st == TV_FOG_SDF_OK && view.r16f_texels != nullptr) {
                    const size_t texel_count = static_cast<size_t>(view.meta.width_px) * view.meta.height_px;
                    texels_copy.resize(texel_count);
                    std::memcpy(texels_copy.data(), view.r16f_texels, texel_count * sizeof(jshort));
                    pack_sdf_grid_meta(view.meta, dmeta, lmeta + 1);
                }
            }
        }

        env->SetDoubleArrayRegion(out_double_meta, 0, kDoubleMetaLen, dmeta);
        if (env->ExceptionCheck()) return nullptr;
        env->SetLongArrayRegion(out_long_meta, 0, kLongMetaLen, lmeta);
        if (env->ExceptionCheck() || st != TV_FOG_SDF_OK) {
            return nullptr;
        }

        jshortArray out = env->NewShortArray(static_cast<jsize>(texels_copy.size()));
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        if (!texels_copy.empty()) {
            env->SetShortArrayRegion(out, 0, static_cast<jsize>(texels_copy.size()), texels_copy.data());
            if (env->ExceptionCheck()) {
                env->DeleteLocalRef(out);
                return nullptr;
            }
        }
        sdf_entry->published = true;
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Fog SDF viewport build allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Fog SDF viewport build failure");
        return nullptr;
    }
}

JNIEXPORT jshortArray JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfPatchUnlockedHexR16fNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong sdf_handle,
    jlong union_handle,
    jdouble center_lat_deg,
    jdouble center_lon_deg,
    jdoubleArray vertex_lats_opt,
    jdoubleArray vertex_lons_opt,
    jdoubleArray out_double_meta,
    jlongArray out_long_meta
) {
    try {
        auto sdf_entry = fog_sdf_registry().get(sdf_handle);
        if (!sdf_entry) return nullptr;
        std::lock_guard<std::mutex> sdf_lock(sdf_entry->op_mu);
        const bool was_published = sdf_entry->published;
        sdf_entry->published = false;
        constexpr jsize kDoubleMetaLen = 11;
        constexpr jsize kLongMetaLen = 12;
        if (env == nullptr || out_double_meta == nullptr || out_long_meta == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog SDF patch output arrays must not be null");
            return nullptr;
        }
        const jsize dm_len = env->GetArrayLength(out_double_meta);
        if (env->ExceptionCheck()) return nullptr;
        const jsize lm_len = env->GetArrayLength(out_long_meta);
        if (env->ExceptionCheck()) return nullptr;
        if (dm_len < kDoubleMetaLen || lm_len < kLongMetaLen) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog SDF patch output array bounds invalid");
            return nullptr;
        }

        if ((vertex_lats_opt == nullptr) != (vertex_lons_opt == nullptr)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog SDF patch vertex lat/lon arrays must both be null or non-null");
            return nullptr;
        }

        std::vector<jdouble> vlats;
        std::vector<jdouble> vlons;
        uint32_t vcnt = 0u;
        if (vertex_lats_opt != nullptr) {
            const jsize la_len = env->GetArrayLength(vertex_lats_opt);
            if (env->ExceptionCheck()) return nullptr;
            const jsize lo_len = env->GetArrayLength(vertex_lons_opt);
            if (env->ExceptionCheck()) return nullptr;
            if (la_len != lo_len || la_len < 3 || la_len > 16) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Fog SDF patch vertex count must be in [3, 16]");
                return nullptr;
            }
            vcnt = static_cast<uint32_t>(la_len);
            vlats.resize(static_cast<size_t>(la_len));
            vlons.resize(static_cast<size_t>(lo_len));
            env->GetDoubleArrayRegion(vertex_lats_opt, 0, la_len, vlats.data());
            if (env->ExceptionCheck()) return nullptr;
            env->GetDoubleArrayRegion(vertex_lons_opt, 0, lo_len, vlons.data());
            if (env->ExceptionCheck()) return nullptr;
        }

        jlong lmeta[kLongMetaLen]{};
        lmeta[0] = static_cast<jlong>(TV_FOG_SDF_ERR_INVALID_ARG);
        jdouble dmeta[kDoubleMetaLen]{};

        auto union_entry = fog_union_registry().get(union_handle);
        if (!union_entry) {
            env->SetLongArrayRegion(out_long_meta, 0, kLongMetaLen, lmeta);
            return nullptr;
        }

        std::lock_guard<std::mutex> union_lock(union_entry->op_mu);
        std::vector<jshort> subrect_texels;
        tv_fog_sdf_status_t st = TV_FOG_SDF_ERR_INVALID_ARG;
        {
            if (sdf_entry->raw && union_entry->raw && union_entry->sdf_ready() && was_published) {
                tv_fog_sdf_dirty_rect_t dirty{};
                tv_fog_sdf_view_t view{};
                st = tv_fog_sdf_patch_unlocked_hex_r16f(
                    sdf_entry->raw,
                    union_entry->raw,
                    center_lat_deg,
                    center_lon_deg,
                    vcnt > 0u ? vlats.data() : nullptr,
                    vcnt > 0u ? vlons.data() : nullptr,
                    vcnt,
                    &dirty,
                    &view
                );
                lmeta[0] = static_cast<jlong>(st);
                if (view.r16f_texels != nullptr) {
                    pack_sdf_grid_meta(view.meta, dmeta, lmeta + 1);
                }
                lmeta[7] = static_cast<jlong>(dirty.x0);
                lmeta[8] = static_cast<jlong>(dirty.y0);
                lmeta[9] = static_cast<jlong>(dirty.width);
                lmeta[10] = static_cast<jlong>(dirty.height);
                lmeta[11] = static_cast<jlong>(dirty.patch_time_us);

                if (st == TV_FOG_SDF_OK && view.r16f_texels != nullptr && dirty.width > 0u && dirty.height > 0u) {
                    const size_t sub_count = static_cast<size_t>(dirty.width) * dirty.height;
                    subrect_texels.resize(sub_count);
                    const size_t stride = static_cast<size_t>(view.meta.width_px);
                    for (uint32_t row = 0u; row < dirty.height; ++row) {
                        const uint16_t* src =
                            view.r16f_texels + (static_cast<size_t>(dirty.y0) + row) * stride + dirty.x0;
                        jshort* dst = subrect_texels.data() + static_cast<size_t>(row) * dirty.width;
                        std::memcpy(dst, src, static_cast<size_t>(dirty.width) * sizeof(jshort));
                    }
                }
            }
        }

        env->SetDoubleArrayRegion(out_double_meta, 0, kDoubleMetaLen, dmeta);
        if (env->ExceptionCheck()) return nullptr;
        env->SetLongArrayRegion(out_long_meta, 0, kLongMetaLen, lmeta);
        if (env->ExceptionCheck()) return nullptr;
        if (st != TV_FOG_SDF_OK) {
            sdf_entry->published = st == TV_FOG_SDF_NO_OP;
            return nullptr;
        }

        jshortArray out = env->NewShortArray(static_cast<jsize>(subrect_texels.size()));
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        if (!subrect_texels.empty()) {
            env->SetShortArrayRegion(out, 0, static_cast<jsize>(subrect_texels.size()), subrect_texels.data());
            if (env->ExceptionCheck()) {
                env->DeleteLocalRef(out);
                return nullptr;
            }
        }
        sdf_entry->published = true;
        return out;
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Fog SDF patch allocation failed");
        return nullptr;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Fog SDF patch failure");
        return nullptr;
    }
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogComputeVolumetricFrameUniformsNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jdoubleArray sdf_meta_opt,
    jdoubleArray camera_scalars,
    jdoubleArray near_clipped_proj_opt,
    jdoubleArray unlock_anims_opt,
    jfloatArray theme_floats,
    jintArray theme_ints,
    jfloatArray out_uniform_floats
) {
    try {
        constexpr jsize kCamScalarsLen = 9;
        constexpr jsize kThemeFloatsLen = 22;
        constexpr jsize kThemeIntsLen = 5;
        constexpr jsize kUniformFloatsLen = 72;
        static_assert(sizeof(tv_fog_volumetric_uniforms_t) == static_cast<size_t>(kUniformFloatsLen) * sizeof(float),
                      "Volumetric UBO float count must be 72");

        if (env == nullptr || camera_scalars == nullptr || theme_floats == nullptr ||
            theme_ints == nullptr || out_uniform_floats == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Volumetric uniform arguments must not be null");
            return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
        }

        const jsize cam_len = env->GetArrayLength(camera_scalars);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
        const jsize tf_len = env->GetArrayLength(theme_floats);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
        const jsize ti_len = env->GetArrayLength(theme_ints);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
        const jsize out_len = env->GetArrayLength(out_uniform_floats);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);

        if (cam_len < kCamScalarsLen || tf_len < kThemeFloatsLen ||
            ti_len < kThemeIntsLen || out_len < kUniformFloatsLen) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Volumetric uniform array bounds invalid");
            return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
        }

        tv_fog_sdf_grid_meta_t meta{};
        bool has_meta = false;
        if (sdf_meta_opt != nullptr) {
            const jsize sm_len = env->GetArrayLength(sdf_meta_opt);
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
            if (sm_len < 7) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "sdfMetaOpt length must be >= 7");
                return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
            }
            jdouble sm[7]{};
            env->GetDoubleArrayRegion(sdf_meta_opt, 0, 7, sm);
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
            meta.anchor_lat_deg = sm[0];
            meta.anchor_lon_deg = sm[1];
            meta.width_meters = sm[2];
            meta.height_meters = sm[3];
            meta.meters_per_texel = sm[4];
            meta.dissolve_width_meters = sm[5];
            meta.subtexel_guard_meters = sm[6];
            has_meta = true;
        }

        jdouble cam_sc[kCamScalarsLen]{};
        env->GetDoubleArrayRegion(camera_scalars, 0, kCamScalarsLen, cam_sc);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);

        tv_fog_camera_frame_t cam{};
        cam.center_lat_deg = cam_sc[0];
        cam.center_lon_deg = cam_sc[1];
        cam.zoom = cam_sc[2];
        cam.pitch_rad = cam_sc[3];
        cam.bearing_rad = cam_sc[4];
        cam.fov_rad = cam_sc[5];
        cam.viewport_width_pt = cam_sc[6];
        cam.viewport_height_pt = cam_sc[7];
        cam.wind_time_seconds = cam_sc[8];

        if (near_clipped_proj_opt != nullptr) {
            const jsize proj_len = env->GetArrayLength(near_clipped_proj_opt);
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
            if (proj_len < 16) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "nearClippedProj length must be >= 16");
                return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
            }
            env->GetDoubleArrayRegion(near_clipped_proj_opt, 0, 16, cam.near_clipped_proj);
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
            cam.has_near_clipped_proj = 1u;
        }

        if (unlock_anims_opt != nullptr) {
            const jsize ua_len = env->GetArrayLength(unlock_anims_opt);
            if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
            if (ua_len < 0 || (ua_len % 4) != 0 || ua_len > static_cast<jsize>(TV_FOG_VOLUMETRIC_MAX_UNLOCK_SLOTS * 4u)) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "unlockAnimsOpt length must be 4*k with k <= 4");
                return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
            }
            if (ua_len > 0) {
                jdouble ua[16]{};
                env->GetDoubleArrayRegion(unlock_anims_opt, 0, ua_len, ua);
                if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
                const auto slots = static_cast<uint32_t>(ua_len / 4);
                cam.unlock_anim_count = slots;
                for (uint32_t i = 0u; i < slots; ++i) {
                    cam.unlock_anims[i].lat_deg = ua[i * 4u + 0u];
                    cam.unlock_anims[i].lon_deg = ua[i * 4u + 1u];
                    cam.unlock_anims[i].radius_meters = static_cast<float>(ua[i * 4u + 2u]);
                    cam.unlock_anims[i].elapsed_ms = static_cast<float>(ua[i * 4u + 3u]);
                }
            }
        }

        jfloat tf[kThemeFloatsLen]{};
        env->GetFloatArrayRegion(theme_floats, 0, kThemeFloatsLen, tf);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
        jint ti[kThemeIntsLen]{};
        env->GetIntArrayRegion(theme_ints, 0, kThemeIntsLen, ti);
        if (env->ExceptionCheck()) return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);

        tv_fog_volumetric_theme_t theme{};
        for (int c = 0; c < 3; ++c) {
            theme.sunlit_crest_rgb[c] = tf[c];
            theme.midtone_body_rgb[c] = tf[3 + c];
            theme.shaded_underbelly_rgb[c] = tf[6 + c];
        }
        for (int c = 0; c < 4; ++c) {
            theme.ground_veil_rgba[c] = tf[9 + c];
        }
        theme.clearing_threshold = tf[13];
        theme.clearing_softness = tf[14];
        theme.trough_alpha_floor = tf[15];
        theme.deck_base_height_m = tf[16];
        theme.deck_top_height_m = tf[17];
        theme.sigma_extinction = tf[18];
        theme.light_energy_floor = tf[19];
        theme.max_cloud_alpha = tf[20];
        theme.relief_peek_through = tf[21];

        theme.palette = ti[0] >= 0 ? static_cast<uint32_t>(ti[0]) : 0u;
        theme.is_sunlight_hud = ti[1] != 0 ? 1u : 0u;
        theme.raymarch_steps = ti[2] >= 0 ? static_cast<uint32_t>(ti[2]) : 0u;
        theme.reduce_motion = ti[3] != 0 ? 1u : 0u;
        theme.freeze_wind = ti[4] != 0 ? 1u : 0u;

        tv_fog_volumetric_uniforms_t ubo{};
        const tv_fog_sdf_status_t st = tv_fog_compute_volumetric_frame_uniforms(
            has_meta ? &meta : nullptr,
            &cam,
            &theme,
            &ubo
        );
        if (st == TV_FOG_SDF_OK) {
            jfloat packed[kUniformFloatsLen]{};
            std::memcpy(packed, &ubo, sizeof(ubo));
            env->SetFloatArrayRegion(out_uniform_floats, 0, kUniformFloatsLen, packed);
            if (env->ExceptionCheck()) {
                return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
            }
        }
        return static_cast<jint>(st);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Volumetric uniforms allocation failed");
        return static_cast<jint>(TV_FOG_SDF_ERR_OUT_OF_MEMORY);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Volumetric uniforms JNI failure");
        return static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG);
    }
}

JNIEXPORT void JNICALL
Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogVolumetricThemeInitDefaultNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jint palette,
    jfloatArray out_theme_floats,
    jintArray out_theme_ints
) {
    try {
        constexpr jsize kThemeFloatsLen = 22;
        constexpr jsize kThemeIntsLen = 5;
        if (env == nullptr || out_theme_floats == nullptr || out_theme_ints == nullptr) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Volumetric theme output arrays must not be null");
            return;
        }
        const jsize tf_len = env->GetArrayLength(out_theme_floats);
        if (env->ExceptionCheck()) return;
        const jsize ti_len = env->GetArrayLength(out_theme_ints);
        if (env->ExceptionCheck()) return;
        if (tf_len < kThemeFloatsLen || ti_len < kThemeIntsLen) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Volumetric theme output array bounds invalid");
            return;
        }

        tv_fog_volumetric_theme_t theme{};
        tv_fog_volumetric_theme_init_default(palette >= 0 ? static_cast<uint32_t>(palette) : 0u, &theme);

        jfloat tf[kThemeFloatsLen]{};
        for (int c = 0; c < 3; ++c) {
            tf[c] = theme.sunlit_crest_rgb[c];
            tf[3 + c] = theme.midtone_body_rgb[c];
            tf[6 + c] = theme.shaded_underbelly_rgb[c];
        }
        for (int c = 0; c < 4; ++c) {
            tf[9 + c] = theme.ground_veil_rgba[c];
        }
        tf[13] = theme.clearing_threshold;
        tf[14] = theme.clearing_softness;
        tf[15] = theme.trough_alpha_floor;
        tf[16] = theme.deck_base_height_m;
        tf[17] = theme.deck_top_height_m;
        tf[18] = theme.sigma_extinction;
        tf[19] = theme.light_energy_floor;
        tf[20] = theme.max_cloud_alpha;
        tf[21] = theme.relief_peek_through;

        jint ti[kThemeIntsLen] = {
            static_cast<jint>(theme.palette),
            theme.is_sunlight_hud != 0u ? 1 : 0,
            static_cast<jint>(theme.raymarch_steps),
            theme.reduce_motion != 0u ? 1 : 0,
            theme.freeze_wind != 0u ? 1 : 0,
        };
        env->SetFloatArrayRegion(out_theme_floats, 0, kThemeFloatsLen, tf);
        if (env->ExceptionCheck()) return;
        env->SetIntArrayRegion(out_theme_ints, 0, kThemeIntsLen, ti);
        (void)env->ExceptionCheck();
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Volumetric theme init JNI failure");
    }
}

}  // extern "C"
