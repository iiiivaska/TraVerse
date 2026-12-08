#include <jni.h>

#include "tv_flight_recorder.hpp"
#include "tv_fog_core.h"
#include "tv_mmap_blackbox.hpp"
#include "tv_rec_core.h"
#include "tv_route_core.h"

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

namespace traverse::adapters::obs_jni {

constexpr jsize kMaxPollRecords = 512;
constexpr jsize kPackedRecordStride = 32; // [seq, dropped, suppressed, sourceSdk, channelId, eventId, level, status, tid, monoNs, dictV, kvCount, 6*(keyId,type,sens,bits)]

void throw_java_exception(JNIEnv* env, const char* class_name, const char* message) noexcept {
    if (env == nullptr || env->ExceptionCheck()) {
        return;
    }
    jclass ex_class = env->FindClass(class_name);
    if (ex_class != nullptr) {
        env->ThrowNew(ex_class, message);
        env->DeleteLocalRef(ex_class);
    }
}

jstring new_sanitized_ascii_jstring(JNIEnv* env, const char* raw) {
    if (env == nullptr || env->ExceptionCheck() || raw == nullptr) {
        return nullptr;
    }
    const size_t len = std::min<size_t>(std::strlen(raw), 256u);
    std::string safe;
    safe.reserve(len);
    for (size_t i = 0u; i < len; ++i) {
        const auto ch = static_cast<unsigned char>(raw[i]);
        safe.push_back((ch >= 0x20u && ch <= 0x7Eu) ? static_cast<char>(ch) : '?');
    }
    return env->NewStringUTF(safe.c_str());
}

jlongArray pack_drained_records(JNIEnv* env, const std::vector<traverse::adapters::obs::DrainedRecord>& batch) {
    const jsize total_longs = static_cast<jsize>(batch.size()) * kPackedRecordStride;
    std::vector<jlong> packed(static_cast<size_t>(total_longs), 0);
    for (size_t i = 0u; i < batch.size(); ++i) {
        const auto& r = batch[i];
        const size_t base = i * static_cast<size_t>(kPackedRecordStride);
        packed[base + 0u] = static_cast<jlong>(r.seq);
        packed[base + 1u] = static_cast<jlong>(r.dropped_count);
        packed[base + 2u] = static_cast<jlong>(r.suppressed_count);
        packed[base + 3u] = static_cast<jlong>(r.source_sdk);
        packed[base + 4u] = static_cast<jlong>(r.payload.channel_id);
        packed[base + 5u] = static_cast<jlong>(r.payload.event_id);
        packed[base + 6u] = static_cast<jlong>(r.payload.level);
        packed[base + 7u] = static_cast<jlong>(r.payload.status_code);
        packed[base + 8u] = static_cast<jlong>(r.payload.tid_hash);
        packed[base + 9u] = static_cast<jlong>(r.payload.mono_ns);
        packed[base + 10u] = static_cast<jlong>(r.payload.dict_version);
        packed[base + 11u] = static_cast<jlong>(r.payload.kv_count);
        for (size_t k = 0u; k < 6u; ++k) {
            const size_t kv_base = base + 12u + k * 3u;
            const uint64_t packed_meta =
                (static_cast<uint64_t>(r.payload.kvs[k].key_id)) |
                (static_cast<uint64_t>(r.payload.kvs[k].type) << 16u) |
                (static_cast<uint64_t>(r.payload.kvs[k].sensitivity) << 24u);
            packed[kv_base + 0u] = static_cast<jlong>(packed_meta);
            packed[kv_base + 1u] = static_cast<jlong>(r.payload.kvs[k].value.u64);
            packed[kv_base + 2u] = 0;
        }
    }

    jlongArray out = env->NewLongArray(total_longs);
    if (out == nullptr || env->ExceptionCheck()) {
        return nullptr;
    }
    if (total_longs > 0) {
        env->SetLongArrayRegion(out, 0, total_longs, packed.data());
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(out);
            return nullptr;
        }
    }
    return out;
}

const char* decode_managed_channel_name(uint16_t channel_id) noexcept {
    switch (channel_id) {
        case 1u: return "core.adapter.observability";
        case 2u: return "core.storage.hk";
        case 3u: return "app.android.lifecycle";
        default: return "core.unknown";
    }
}

const char* decode_managed_event_name(uint16_t event_id) noexcept {
    switch (event_id) {
        case 1u: return "OBS_BLACKBOX_RECOVERED";
        case 2u: return "HK_READ_DEFERRED";
        case 3u: return "KMP_UNHANDLED_EXCEPTION";
        default: return "UNKNOWN_EVENT";
    }
}

const char* decode_managed_key_name(uint16_t key_id) noexcept {
    switch (key_id) {
        case 1u: return "status_code";
        case 2u: return "fatal";
        case 3u: return "heart_rate";
        case 4u: return "workout_count";
        case 5u: return "lat_deg";
        case 6u: return "path_hash";
        default: return "unknown_key";
    }
}

} // namespace traverse::adapters::obs_jni

using namespace traverse::adapters::obs;
using namespace traverse::adapters::obs_jni;

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_monotonicBootNsNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    return static_cast<jlong>(monotonic_boot_ns());
}

JNIEXPORT jboolean JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_initAndAttachL0SinksNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jboolean is_debug,
    jint profile_code
) {
    try {
        return init_global_flight_recorder(is_debug == JNI_TRUE, static_cast<int>(profile_code))
            ? JNI_TRUE
            : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

JNIEXPORT void JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_setChannelLevelNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jint sdk_code,
    jint channel_id,
    jint min_level
) {
    if (channel_id < 0 || channel_id > 0xFFFF || min_level < 0 || min_level > 6) {
        return;
    }
    const auto ch = static_cast<uint16_t>(channel_id);
    if (sdk_code == static_cast<jint>(SourceSdk::Rec)) {
        tv_rec_log_set_channel_level(ch, static_cast<tv_rec_log_level_t>(min_level));
    } else if (sdk_code == static_cast<jint>(SourceSdk::Route)) {
        tv_route_log_set_channel_level(ch, static_cast<tv_route_log_level_t>(min_level));
    } else if (sdk_code == static_cast<jint>(SourceSdk::Fog)) {
        tv_fog_log_set_channel_level(ch, static_cast<tv_fog_log_level_t>(min_level));
    }
}

JNIEXPORT void JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_setRuntimeProfileNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jint profile_code
) {
    const auto route_profile = (profile_code == 2)
        ? TV_ROUTE_PROFILE_DEBUG
        : (profile_code == 1 ? TV_ROUTE_PROFILE_BETA_DIAGNOSTIC : TV_ROUTE_PROFILE_RELEASE);
    const auto fog_profile = (profile_code == 2)
        ? TV_FOG_PROFILE_DEBUG
        : (profile_code == 1 ? TV_FOG_PROFILE_BETA_DIAGNOSTIC : TV_FOG_PROFILE_RELEASE);
    tv_route_log_set_runtime_profile(route_profile);
    tv_fog_log_set_runtime_profile(fog_profile);
}

JNIEXPORT jboolean JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_enqueueManagedEventNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jint channel_id,
    jint event_id,
    jint level,
    jint status_code,
    jintArray kv_meta,
    jlongArray kv_values
) {
    try {
        if (channel_id < 0 || channel_id > 0xFFFF || event_id < 0 || event_id > 0xFFFF ||
            level < 0 || level > 6) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid observability event fields");
            return JNI_FALSE;
        }
        CanonicalLogPayload payload{};
        payload.struct_size = static_cast<uint32_t>(sizeof(CanonicalLogPayload));
        payload.abi_version = 1u;
        payload.dict_version = 1u;
        payload.channel_id = static_cast<uint16_t>(channel_id);
        payload.event_id = static_cast<uint16_t>(event_id);
        payload.level = static_cast<uint8_t>(level);
        payload.status_code = static_cast<int32_t>(status_code);
        payload.tid_hash = current_thread_id_hash();
        payload.mono_ns = monotonic_boot_ns();

        if ((kv_meta == nullptr) != (kv_values == nullptr)) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "KV meta and values arrays must both be null or non-null");
            return JNI_FALSE;
        }
        if (kv_meta != nullptr && kv_values != nullptr && env != nullptr) {
            const jsize meta_len = env->GetArrayLength(kv_meta);
            const jsize val_len = env->GetArrayLength(kv_values);
            if (meta_len < 0 || val_len < 0 || meta_len != val_len * 3 || val_len > 6) {
                throw_java_exception(env, "java/lang/IllegalArgumentException", "Invalid KV array bounds");
                return JNI_FALSE;
            }
            if (val_len > 0) {
                jint meta_buf[18]{};
                jlong val_buf[6]{};
                env->GetIntArrayRegion(kv_meta, 0, meta_len, meta_buf);
                if (env->ExceptionCheck()) return JNI_FALSE;
                env->GetLongArrayRegion(kv_values, 0, val_len, val_buf);
                if (env->ExceptionCheck()) return JNI_FALSE;
                for (jsize i = 0; i < val_len; ++i) {
                    const size_t base = static_cast<size_t>(i) * 3u;
                    payload.kvs[i].key_id = static_cast<uint16_t>(meta_buf[base]);
                    payload.kvs[i].type = static_cast<uint8_t>(meta_buf[base + 1u]);
                    payload.kvs[i].sensitivity = static_cast<uint8_t>(meta_buf[base + 2u]);
                    payload.kvs[i].reserved = 0u;
                    payload.kvs[i].value.i64 = static_cast<int64_t>(val_buf[i]);
                }
                payload.kv_count = static_cast<uint8_t>(val_len);
            }
        }

        const EnqueueStatus st = global_flight_recorder().enqueue(SourceSdk::Managed, payload);
        return (st == EnqueueStatus::Enqueued) ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native flight recorder enqueue failure");
        return JNI_FALSE;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_flushNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jint timeout_ms
) {
    try {
        const uint32_t clamped_ms = static_cast<uint32_t>(std::clamp<jint>(timeout_ms, 1, 10000));
        return global_flight_recorder().flush(clamped_ms) ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

JNIEXPORT void JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_onMemoryWarningNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jint target_slots
) {
    try {
        const size_t slots = (target_slots > 0) ? static_cast<size_t>(target_slots) : 0u;
        global_flight_recorder().on_memory_warning(slots);
    } catch (...) {
        return;
    }
}

JNIEXPORT jlongArray JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_getStatsNative(
    JNIEnv* env,
    jclass /*clazz*/
) {
    try {
        if (env == nullptr) {
            return nullptr;
        }
        const FlightRecorderStats s = global_flight_recorder().stats();
        const jlong packed[7] = {
            static_cast<jlong>(s.enqueued_count),
            static_cast<jlong>(s.drained_count),
            static_cast<jlong>(s.dropped_count),
            static_cast<jlong>(s.rate_suppressed_count),
            static_cast<jlong>(s.active_capacity_slots),
            static_cast<jlong>(s.allocated_bytes),
            static_cast<jlong>(s.drainer_wakeups),
        };
        jlongArray out = env->NewLongArray(7);
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        env->SetLongArrayRegion(out, 0, 7, packed);
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(out);
            return nullptr;
        }
        return out;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native flight recorder stats failure");
        return nullptr;
    }
}

JNIEXPORT jlongArray JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_pollDrainedBatchNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jint max_records
) {
    try {
        if (env == nullptr || max_records <= 0) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "max_records must be positive");
            return nullptr;
        }
        const jsize capped = std::min<jsize>(static_cast<jsize>(max_records), kMaxPollRecords);
        const std::vector<DrainedRecord> batch = global_flight_recorder().poll_drained(static_cast<size_t>(capped));
        return pack_drained_records(env, batch);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native flight recorder poll failure");
        return nullptr;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_configureBlackBoxNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jstring path,
    jint slot_count,
    jboolean allow_small_for_tests
) {
    try {
        if (env == nullptr || path == nullptr || slot_count <= 0) {
            return JNI_FALSE;
        }
        const jsize utf_len = env->GetStringUTFLength(path);
        if (env->ExceptionCheck() || utf_len <= 0 || utf_len > 4096) {
            return JNI_FALSE;
        }
        const char* chars = env->GetStringUTFChars(path, nullptr);
        if (chars == nullptr || env->ExceptionCheck()) {
            return JNI_FALSE;
        }
        std::string file_path(chars, static_cast<size_t>(utf_len));
        env->ReleaseStringUTFChars(path, chars);

        BlackBoxConfig cfg{};
        cfg.file_path = std::move(file_path);
        cfg.slot_count = static_cast<size_t>(slot_count);
        cfg.allow_small_size_for_tests = (allow_small_for_tests == JNI_TRUE);
        return global_flight_recorder().configure_blackbox(cfg) ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

JNIEXPORT void JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_disableBlackBoxNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    try {
        global_flight_recorder().disable_blackbox(false);
    } catch (...) {
        return;
    }
}

JNIEXPORT void JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_evictBlackBoxForLowDiskNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/
) {
    try {
        // INVARIANT: ADR-006 §4.4 — unmap blackbox.bin before unlink on WAL reserve breach so OS immediately reclaims blocks.
        global_flight_recorder().disable_blackbox(true);
    } catch (...) {
        return;
    }
}

JNIEXPORT jlongArray JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_getBlackBoxStatsNative(
    JNIEnv* env,
    jclass /*clazz*/
) {
    try {
        if (env == nullptr) {
            return nullptr;
        }
        const BlackBoxStats s = global_flight_recorder().blackbox_stats();
        const jlong packed[9] = {
            s.active ? 1 : 0,
            s.fallback_to_ram ? 1 : 0,
            static_cast<jlong>(s.written_slots),
            static_cast<jlong>(s.dropped_slots),
            static_cast<jlong>(s.recovered_count),
            static_cast<jlong>(s.corrupt_slots_skipped),
            static_cast<jlong>(s.session_gen),
            static_cast<jlong>(s.file_size_bytes),
            static_cast<jlong>(s.slot_count),
        };
        jlongArray out = env->NewLongArray(9);
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        env->SetLongArrayRegion(out, 0, 9, packed);
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(out);
            return nullptr;
        }
        return out;
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native blackbox stats failure");
        return nullptr;
    }
}

JNIEXPORT jlongArray JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_pollRecoveredBlackBoxBatchNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jint max_records
) {
    try {
        if (env == nullptr || max_records <= 0) {
            throw_java_exception(env, "java/lang/IllegalArgumentException", "max_records must be positive");
            return nullptr;
        }
        const jsize capped = std::min<jsize>(static_cast<jsize>(max_records), kMaxPollRecords);
        const std::vector<DrainedRecord> batch =
            global_flight_recorder().poll_recovered_blackbox(static_cast<size_t>(capped));
        return pack_drained_records(env, batch);
    } catch (...) {
        throw_java_exception(env, "java/lang/RuntimeException", "Native blackbox poll failure");
        return nullptr;
    }
}

JNIEXPORT jstring JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_decodeEventNameNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jint sdk_code,
    jint event_id
) {
    const uint16_t id = (event_id >= 0 && event_id <= 0xFFFF) ? static_cast<uint16_t>(event_id) : 0u;
    const char* name = "UNKNOWN_EVENT";
    if (sdk_code == static_cast<jint>(SourceSdk::Rec)) {
        name = tv_rec_log_event_name(id);
    } else if (sdk_code == static_cast<jint>(SourceSdk::Route)) {
        name = tv_route_log_event_name(id);
    } else if (sdk_code == static_cast<jint>(SourceSdk::Fog)) {
        name = tv_fog_log_event_name(id);
    } else if (sdk_code == static_cast<jint>(SourceSdk::Managed)) {
        name = decode_managed_event_name(id);
    }
    return new_sanitized_ascii_jstring(env, name);
}

JNIEXPORT jstring JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_decodeChannelNameNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jint sdk_code,
    jint channel_id
) {
    const uint16_t id = (channel_id >= 0 && channel_id <= 0xFFFF) ? static_cast<uint16_t>(channel_id) : 0xFFFFu;
    const char* name = "core.unknown";
    if (sdk_code == static_cast<jint>(SourceSdk::Rec)) {
        name = tv_rec_log_channel_name(id);
    } else if (sdk_code == static_cast<jint>(SourceSdk::Route)) {
        name = tv_route_log_channel_name(id);
    } else if (sdk_code == static_cast<jint>(SourceSdk::Fog)) {
        name = tv_fog_log_channel_name(id);
    } else if (sdk_code == static_cast<jint>(SourceSdk::Managed)) {
        name = decode_managed_channel_name(id);
    }
    return new_sanitized_ascii_jstring(env, name);
}

JNIEXPORT jstring JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_decodeKeyNameNative(
    JNIEnv* env,
    jclass /*clazz*/,
    jint sdk_code,
    jint key_id
) {
    const uint16_t id = (key_id >= 0 && key_id <= 0xFFFF) ? static_cast<uint16_t>(key_id) : 0xFFFFu;
    const char* name = "unknown_key";
    if (sdk_code == static_cast<jint>(SourceSdk::Rec)) {
        name = tv_rec_log_key_name(id);
    } else if (sdk_code == static_cast<jint>(SourceSdk::Route)) {
        name = tv_route_log_key_name(id);
    } else if (sdk_code == static_cast<jint>(SourceSdk::Fog)) {
        name = tv_fog_log_key_name(id);
    } else if (sdk_code == static_cast<jint>(SourceSdk::Managed)) {
        name = decode_managed_key_name(id);
    }
    return new_sanitized_ascii_jstring(env, name);
}

JNIEXPORT jint JNICALL
Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_dictVersionNative(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jint sdk_code
) {
    if (sdk_code == static_cast<jint>(SourceSdk::Rec)) {
        return static_cast<jint>(tv_rec_log_dict_version());
    }
    if (sdk_code == static_cast<jint>(SourceSdk::Route)) {
        return static_cast<jint>(tv_route_log_dict_version());
    }
    if (sdk_code == static_cast<jint>(SourceSdk::Fog)) {
        return static_cast<jint>(tv_fog_log_dict_version());
    }
    return 1;
}

} // extern "C"
