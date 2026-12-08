#include <jni.h>

#include "tv_fog_core.h"
#include "tv_rec_core.h"
#include "tv_rec_mobile.h"
#include "tv_route_core.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <bit>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

namespace traverse::adapters::jni_detail {

constexpr jsize kMaxPathChars = 4096;
constexpr jsize kMaxTrackPoints = 250000;
constexpr jsize kMaxCircles = 32;
constexpr jsize kMaxWaypoints = 64;
constexpr jsize kMaxFogCells = 200000;
constexpr size_t kMaxPolylineBytes = 4u * 1024u * 1024u;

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

struct ScopedClassifications {
    tv_rec_anticheat_result_t value{};
    ~ScopedClassifications() noexcept { tv_rec_anticheat_result_free(&value); }
};

struct ScopedParsedTrack {
    tv_rec_parsed_track_t value{};
    ~ScopedParsedTrack() noexcept { tv_rec_parsed_track_free(&value); }
};

struct ScopedRouteResponse {
    tv_route_response_t value{};
    ~ScopedRouteResponse() noexcept { tv_route_response_free(&value); }
};

template <typename T, void (*Closer)(T*)>
class HandleRegistry {
public:
    struct Entry {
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
Java_com_traverse_app_ui_io_AndroidImportHexes_quarantinedEdgesNative(
    JNIEnv* env, jobject, jlongArray input) {
    try {
        const jsize n = input ? env->GetArrayLength(input) : 0;
        if (env->ExceptionCheck()) return nullptr;
        if (n <= 0 || n % TV_REC_FIX_WORDS || n / TV_REC_FIX_WORDS > TV_REC_MOBILE_POINT_LIMIT) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid import track length");
            return nullptr;
        }
        std::vector<tv_rec_gps_fix_t> fixes;
        fixes.reserve(n / TV_REC_FIX_WORDS);
        std::array<jlong, TV_REC_FIX_WORDS * 128> buffer;
        for (jsize offset = 0; offset < n;) {
            const jsize length = std::min(n - offset, static_cast<jsize>(buffer.size()));
            env->GetLongArrayRegion(input, offset, length, buffer.data());
            if (env->ExceptionCheck()) return nullptr;
            for (jsize i = 0; i < length; i += TV_REC_FIX_WORDS) {
                const auto* p = buffer.data() + i;
                fixes.push_back({p[0], std::bit_cast<double>(p[1]), std::bit_cast<double>(p[2]),
                    std::bit_cast<float>(static_cast<uint32_t>(p[3])),
                    std::bit_cast<float>(static_cast<uint32_t>(p[4])),
                    std::bit_cast<float>(static_cast<uint32_t>(p[5])),
                    static_cast<uint32_t>(p[6]), static_cast<uint32_t>(p[7])});
            }
            offset += length;
        }
        ScopedClassifications result;
        if (tv_rec_classify_segments(fixes.data(), fixes.size(), nullptr, nullptr, &result.value) != TV_REC_OK) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Import classification failed");
            return nullptr;
        }
        std::vector<jlong> edges;
        for (size_t s = 0; s < result.value.segment_count; ++s) {
            const auto& segment = result.value.segments[s];
            if (segment.classification != TV_REC_SEG_SUSPECTED_MOTORIZED &&
                segment.classification != TV_REC_SEG_BREAK_TELEPORT) continue;
            size_t previous = segment.start_index;
            for (size_t i = previous + 1; i < segment.end_index; ++i) {
                if (result.value.point_discarded[i]) continue;
                double max_speed = segment.max_speed_kmh;
                // Rules 3 and 4 share one class. A merged span can contain a descent followed by an extreme edge.
                if (segment.classification == TV_REC_SEG_SUSPECTED_MOTORIZED && max_speed > 75.0 &&
                    segment.end_index - segment.start_index > 2) {
                    const tv_rec_gps_fix_t pair[] = {fixes[previous], fixes[i]};
                    ScopedClassifications edge;
                    if (tv_rec_classify_segments(pair, 2, nullptr, nullptr, &edge.value) != TV_REC_OK ||
                        edge.value.segment_count != 1) {
                        throw_java_exception(env, "java/lang/IllegalArgumentException", "Import edge classification failed");
                        return nullptr;
                    }
                    max_speed = edge.value.segments[0].max_speed_kmh;
                }
                edges.insert(edges.end(), {static_cast<jlong>(previous), static_cast<jlong>(i),
                    static_cast<jlong>(segment.classification), std::bit_cast<jlong>(max_speed)});
                previous = i;
            }
        }
        return new_long_array(env, edges);
    } catch (const std::bad_alloc&) {
        throw_java_exception(env, "java/lang/OutOfMemoryError", "Import classification allocation failed");
        return nullptr;
    }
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
                req.costing = TV_ROUTE_COSTING_BICYCLE;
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
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native route compute failure");
        return nullptr;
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

}  // extern "C"
