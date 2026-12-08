#include <jni.h>

#include "tv_flight_recorder.hpp"
#include "tv_fog_core.h"
#include "tv_rec_core.h"
#include "tv_route_core.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <thread>
#include <type_traits>
#include <unistd.h>
#include <unordered_set>
#include <vector>

using namespace traverse::adapters::obs;

extern "C" {
JNIEXPORT jlong JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_monotonicBootNsNative(JNIEnv*, jclass);
JNIEXPORT jboolean JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_initAndAttachL0SinksNative(JNIEnv*, jclass, jboolean, jint);
JNIEXPORT void JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_setChannelLevelNative(JNIEnv*, jclass, jint, jint, jint);
JNIEXPORT void JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_setRuntimeProfileNative(JNIEnv*, jclass, jint);
JNIEXPORT jboolean JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_enqueueManagedEventNative(JNIEnv*, jclass, jint, jint, jint, jint, jintArray, jlongArray);
JNIEXPORT jboolean JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_flushNative(JNIEnv*, jclass, jint);
JNIEXPORT void JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_onMemoryWarningNative(JNIEnv*, jclass, jint);
JNIEXPORT jlongArray JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_getStatsNative(JNIEnv*, jclass);
JNIEXPORT jlongArray JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_pollDrainedBatchNative(JNIEnv*, jclass, jint);
JNIEXPORT jstring JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_decodeEventNameNative(JNIEnv*, jclass, jint, jint);
JNIEXPORT jstring JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_decodeChannelNameNative(JNIEnv*, jclass, jint, jint);
JNIEXPORT jstring JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_decodeKeyNameNative(JNIEnv*, jclass, jint, jint);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_dictVersionNative(JNIEnv*, jclass, jint);
}

namespace {

#define REQUIRE(cond, msg)                                                                  \
    do {                                                                                    \
        if (!(cond)) {                                                                      \
            std::fprintf(stderr, "FAIL [%s:%d]: %s\n", __FILE__, __LINE__, (msg));          \
            return EXIT_FAILURE;                                                            \
        }                                                                                   \
    } while (0)

CanonicalLogPayload make_payload(uint16_t ch, uint16_t ev, uint8_t lvl, uint64_t mono_ns = 0ull) {
    CanonicalLogPayload p{};
    p.struct_size = static_cast<uint32_t>(sizeof(CanonicalLogPayload));
    p.abi_version = 1u;
    p.dict_version = 1u;
    p.channel_id = ch;
    p.event_id = ev;
    p.level = lvl;
    p.status_code = 0;
    p.tid_hash = current_thread_id_hash();
    p.mono_ns = mono_ns != 0ull ? mono_ns : monotonic_boot_ns();
    return p;
}

enum class MockKind { Class, String, IntArray, LongArray };

struct MockObj {
    MockKind kind;
    std::string str;
    std::vector<jint> ints;
    std::vector<jlong> longs;
};

struct MockJni {
    using JniTableT = std::remove_const_t<std::remove_pointer_t<decltype(JNIEnv::functions)>>;
    JNIEnv env{};
    JniTableT table{};
    std::unordered_set<MockObj*> live_refs;
    bool exception_pending{false};

    static MockJni* from(JNIEnv* e) { return reinterpret_cast<MockJni*>(e); }

    MockObj* alloc(MockKind k) {
        auto* o = new MockObj();
        o->kind = k;
        live_refs.insert(o);
        return o;
    }

    void release(jobject ref) {
        auto* o = reinterpret_cast<MockObj*>(ref);
        if (o != nullptr && live_refs.erase(o) > 0u) {
            delete o;
        }
    }

    ~MockJni() {
        for (MockObj* o : live_refs) {
            delete o;
        }
        live_refs.clear();
    }
};

jclass m_FindClass(JNIEnv* env, const char* name) {
    auto* o = MockJni::from(env)->alloc(MockKind::Class);
    o->str = name ? name : "";
    return reinterpret_cast<jclass>(o);
}
jint m_ThrowNew(JNIEnv* env, jclass, const char*) {
    MockJni::from(env)->exception_pending = true;
    return 0;
}
jboolean m_ExceptionCheck(JNIEnv* env) {
    return MockJni::from(env)->exception_pending ? JNI_TRUE : JNI_FALSE;
}
void m_DeleteLocalRef(JNIEnv* env, jobject ref) {
    MockJni::from(env)->release(ref);
}
jstring m_NewStringUTF(JNIEnv* env, const char* utf) {
    auto* o = MockJni::from(env)->alloc(MockKind::String);
    o->str = utf ? utf : "";
    return reinterpret_cast<jstring>(o);
}
jsize m_GetArrayLength(JNIEnv*, jarray arr) {
    auto* o = reinterpret_cast<MockObj*>(arr);
    if (!o) return 0;
    return o->kind == MockKind::IntArray ? static_cast<jsize>(o->ints.size())
                                         : static_cast<jsize>(o->longs.size());
}
jlongArray m_NewLongArray(JNIEnv* env, jsize len) {
    auto* o = MockJni::from(env)->alloc(MockKind::LongArray);
    o->longs.assign(static_cast<size_t>(len), 0);
    return reinterpret_cast<jlongArray>(o);
}
void m_GetIntArrayRegion(JNIEnv*, jintArray arr, jsize start, jsize len, jint* buf) {
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(buf, o->ints.data() + start, static_cast<size_t>(len) * sizeof(jint));
}
void m_GetLongArrayRegion(JNIEnv*, jlongArray arr, jsize start, jsize len, jlong* buf) {
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(buf, o->longs.data() + start, static_cast<size_t>(len) * sizeof(jlong));
}
void m_SetLongArrayRegion(JNIEnv*, jlongArray arr, jsize start, jsize len, const jlong* buf) {
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(o->longs.data() + start, buf, static_cast<size_t>(len) * sizeof(jlong));
}

void init_mock_jni(MockJni& jni) {
    std::memset(&jni.table, 0, sizeof(jni.table));
    jni.table.FindClass = m_FindClass;
    jni.table.ThrowNew = m_ThrowNew;
    jni.table.ExceptionCheck = m_ExceptionCheck;
    jni.table.DeleteLocalRef = m_DeleteLocalRef;
    jni.table.NewStringUTF = m_NewStringUTF;
    jni.table.GetArrayLength = m_GetArrayLength;
    jni.table.NewLongArray = m_NewLongArray;
    jni.table.GetIntArrayRegion = m_GetIntArrayRegion;
    jni.table.GetLongArrayRegion = m_GetLongArrayRegion;
    jni.table.SetLongArrayRegion = m_SetLongArrayRegion;
    jni.env.functions = &jni.table;
}

int test_sizing_and_lazy_memory_warning() {
    static_assert(kReleaseDefaultSlots * sizeof(RingSlot) == static_cast<size_t>(3u) * 1024u * 1024u,
                  "Release ring must be 3.0 MiB (within 2-4 MiB)");
    static_assert(kDebugDefaultSlots * sizeof(RingSlot) == static_cast<size_t>(12u) * 1024u * 1024u,
                  "Debug ring must be 12.0 MiB (within 8-16 MiB)");

    // Release lazy allocation: 0 B before first emit -> 3.0 MiB on first emit -> 0 B on memory warning.
    {
        FlightRecorderConfig cfg{};
        cfg.capacity_slots = kReleaseDefaultSlots;
        cfg.lazy_allocation = true;
        cfg.start_drainer_thread = false;
        FlightRecorder fr(cfg);

        REQUIRE(fr.stats().allocated_bytes == 0u, "lazy Release ring must allocate 0 B before first emit");
        REQUIRE(fr.enqueue(SourceSdk::Rec, make_payload(0u, 1u, 2u)) == EnqueueStatus::Enqueued,
                "first emit triggers lazy allocation");
        REQUIRE(fr.stats().allocated_bytes == static_cast<size_t>(3u) * 1024u * 1024u, "lazy Release ring allocates 3.0 MiB");

        fr.on_memory_warning(0u);
        REQUIRE(fr.stats().allocated_bytes == 0u, "memory warning (0) must free ring RAM");
        REQUIRE(fr.stats().drained_count == 1u, "memory warning drains pending record before free");

        REQUIRE(fr.enqueue(SourceSdk::Rec, make_payload(0u, 2u, 2u)) == EnqueueStatus::Enqueued,
                "re-allocates lazily after memory warning");
        fr.on_memory_warning(1024u);
        REQUIRE(fr.stats().allocated_bytes == 1024u * sizeof(RingSlot), "memory warning shrink to 1024 slots");
    }

    // Debug eager allocation: 12.0 MiB immediately.
    {
        FlightRecorderConfig cfg{};
        cfg.capacity_slots = kDebugDefaultSlots;
        cfg.lazy_allocation = false;
        cfg.start_drainer_thread = false;
        FlightRecorder fr(cfg);
        REQUIRE(fr.stats().allocated_bytes == static_cast<size_t>(12u) * 1024u * 1024u, "Debug ring allocates 12.0 MiB eagerly");
    }
    return EXIT_SUCCESS;
}

int test_drop_and_count_even_on_fatal() {
    FlightRecorderConfig cfg{};
    cfg.capacity_slots = 32u;
    cfg.lazy_allocation = false;
    cfg.start_drainer_thread = false;
    cfg.rate_window_ns = 0u; // Disable rate limiter to test pure Vyukov ring overflow.
    FlightRecorder fr(cfg);

    for (uint16_t i = 0u; i < 32u; ++i) {
        REQUIRE(fr.enqueue(SourceSdk::Rec, make_payload(0u, i, 2u)) == EnqueueStatus::Enqueued,
                "first 32 events must enqueue");
    }

    const auto t0 = std::chrono::steady_clock::now();
    REQUIRE(fr.enqueue(SourceSdk::Rec, make_payload(0u, 99u, 2u)) == EnqueueStatus::DroppedFull,
            "33rd INFO must drop-and-count immediately");
    REQUIRE(fr.enqueue(SourceSdk::Rec, make_payload(0u, 100u, 5u)) == EnqueueStatus::DroppedFull,
            "34th FATAL must ALSO drop-and-count without blocking or spinning");
    const auto elapsed_ms =
        std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count();
    REQUIRE(elapsed_ms < 50, "overflow on FATAL must return immediately with 0 stalls");

    const size_t drained = fr.drain_now();
    REQUIRE(drained == 32u, "must drain all 32 ring records");
    REQUIRE(fr.stats().dropped_count == 2u, "dropped_count must be exactly 2");

    auto batch = fr.poll_drained(64u);
    REQUIRE(batch.size() == 32u, "poll_drained returns 32 records");
    REQUIRE(batch.back().dropped_count == 2u, "drained records carry cumulative dropped_count");
    return EXIT_SUCCESS;
}

int test_rate_limiter_5_per_10s_and_fatal_exempt() {
    FlightRecorderConfig cfg{};
    cfg.capacity_slots = 256u;
    cfg.lazy_allocation = false;
    cfg.start_drainer_thread = false;
    cfg.rate_window_ns = kDefaultRateWindowNs; // 10 s
    cfg.rate_max_per_window = kDefaultRateMaxPerWindow; // 5
    FlightRecorder fr(cfg);

    const uint64_t win0_ns = 100ull * 1000000000ull; // t = 100 s
    uint32_t enq = 0u;
    uint32_t sup = 0u;
    for (int i = 0; i < 100; ++i) {
        const auto st = fr.enqueue(SourceSdk::Rec, make_payload(0u, 7u, 3u, win0_ns + static_cast<uint64_t>(i)));
        if (st == EnqueueStatus::Enqueued) ++enq;
        else if (st == EnqueueStatus::RateLimited) ++sup;
    }
    REQUIRE(enq == 5u && sup == 95u, "rate limiter must allow exactly 5 per 10s window and suppress 95");

    // FATAL with same event_id in same 10s window is strictly exempt from rate limiting!
    for (int i = 0; i < 3; ++i) {
        REQUIRE(fr.enqueue(SourceSdk::Rec, make_payload(0u, 7u, 5u, win0_ns + 500ull + static_cast<uint64_t>(i))) ==
                    EnqueueStatus::Enqueued,
                "FATAL must NEVER be suppressed by rate limiter");
    }

    // Next 10s window rollover emits allowed record carrying suppressed_count == 95.
    const uint64_t win1_ns = 110ull * 1000000000ull; // t = 110 s
    REQUIRE(fr.enqueue(SourceSdk::Rec, make_payload(0u, 7u, 3u, win1_ns)) == EnqueueStatus::Enqueued,
            "rollover event in next 10s window must succeed");

    REQUIRE(fr.drain_now() == 9u, "expected 5 + 3 FATAL + 1 rollover = 9 drained records");
    auto batch = fr.poll_drained(16u);
    REQUIRE(batch.size() == 9u, "poll 9 records");
    REQUIRE(batch.back().suppressed_count == 95u, "rollover record must carry exact suppressed_count == 95");
    return EXIT_SUCCESS;
}

int test_event_driven_drainer_zero_idle_timers() {
    FlightRecorderConfig cfg{};
    cfg.capacity_slots = 256u;
    cfg.lazy_allocation = false;
    cfg.start_drainer_thread = true;
    cfg.rate_window_ns = 0u;
    cfg.warn_debounce_ns = 40000000ull; // 40 ms debounce for fast deterministic test
    FlightRecorder fr(cfg);

    // 1. Idle period: ZERO periodic polling wakeups (no 250-500 ms timer!).
    std::this_thread::sleep_for(std::chrono::milliseconds(150));
    REQUIRE(fr.stats().drainer_wakeups == 0u, "idle drainer MUST have 0 wakeups (zero periodic timers)");

    // 2. Below 75% watermark with INFO events: does NOT wake drainer.
    for (uint16_t i = 0u; i < 10u; ++i) {
        REQUIRE(fr.enqueue(SourceSdk::Rec, make_payload(0u, i, 2u)) == EnqueueStatus::Enqueued, "enqueue low INFO");
    }
    std::this_thread::sleep_for(std::chrono::milliseconds(30));
    REQUIRE(fr.stats().drainer_wakeups == 0u, "low-fill INFO must not wake drainer");

    // 3. Explicit lifecycle flush wakes and drains all 10 INFO records.
    REQUIRE(fr.flush(1000u), "explicit flush must succeed");
    REQUIRE(fr.stats().drained_count == 10u, "flush drained 10 INFO records");

    // 4. Watermark >= 75% (192 of 256 slots) triggers automatic drain without flush().
    for (uint16_t i = 0u; i < 200u; ++i) {
        (void)fr.enqueue(SourceSdk::Rec, make_payload(0u, i, 2u));
    }
    const auto wm_deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(500);
    while (fr.stats().drained_count < 210u && std::chrono::steady_clock::now() < wm_deadline) {
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    REQUIRE(fr.stats().drained_count == 210u, "75% watermark must auto-drain without explicit flush");

    // 5. WARN escalation + debounce coalesces bursts instead of thrashing.
    const uint64_t wakeups_before_warn = fr.stats().drainer_wakeups;
    for (uint16_t i = 0u; i < 30u; ++i) {
        REQUIRE(fr.enqueue(SourceSdk::Route, make_payload(0u, i, 3u)) == EnqueueStatus::Enqueued, "enqueue WARN burst");
    }
    const auto warn_deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(500);
    while (fr.stats().drained_count < 240u && std::chrono::steady_clock::now() < warn_deadline) {
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    REQUIRE(fr.stats().drained_count == 240u, "WARN burst must drain after debounce window");
    const uint64_t wakeups_delta = fr.stats().drainer_wakeups - wakeups_before_warn;
    REQUIRE(wakeups_delta <= 5u, "WARN debounce must coalesce burst wakeups");

    return EXIT_SUCCESS;
}

int test_delayed_info_slot_rewakes_drainer_for_pending_fatal() {
    // Regression test for PR #87 Codex [P1]:
    // Producer A claims slot 0 (INFO) and pauses before publishing seq=1;
    // Producer B publishes slot 1 (FATAL) and wakes drainer (drainer sees gap at slot 0 and sleeps);
    // Producer A resumes and finishes slot 0 -> MUST re-wake drainer automatically so BOTH drain without flush().
    std::atomic<bool> slot0_claimed{false};
    std::atomic<bool> release_slot0{false};

    FlightRecorderConfig cfg{};
    cfg.capacity_slots = 64u;
    cfg.lazy_allocation = false;
    cfg.start_drainer_thread = true;
    cfg.rate_window_ns = 0u;
    cfg.test_after_claim_hook = [&](uint64_t pos) {
        if (pos == 0u) {
            slot0_claimed.store(true, std::memory_order_release);
            while (!release_slot0.load(std::memory_order_acquire)) {
                std::this_thread::yield();
            }
        }
    };

    FlightRecorder fr(cfg);

    std::thread producer_a([&]() {
        (void)fr.enqueue(SourceSdk::Rec, make_payload(0u, 1u, 2u)); // INFO at slot 0
    });

    while (!slot0_claimed.load(std::memory_order_acquire)) {
        std::this_thread::yield();
    }

    // Producer B enqueues FATAL at slot 1 and wakes drainer while slot 0 is still unpublished.
    REQUIRE(fr.enqueue(SourceSdk::Rec, make_payload(0u, 2u, 5u)) == EnqueueStatus::Enqueued,
            "slot 1 FATAL must enqueue");

    const auto wake_deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(500);
    while (fr.stats().drainer_wakeups == 0u && std::chrono::steady_clock::now() < wake_deadline) {
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    REQUIRE(fr.stats().drainer_wakeups >= 1u, "drainer must wake on slot 1 FATAL");
    REQUIRE(fr.stats().drained_count == 0u, "slot 0 gap prevents draining before Producer A publishes");

    // Release Producer A; it publishes INFO at slot 0 and MUST re-wake drainer automatically.
    release_slot0.store(true, std::memory_order_release);
    producer_a.join();

    const auto drain_deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(500);
    while (fr.stats().drained_count < 2u && std::chrono::steady_clock::now() < drain_deadline) {
        std::this_thread::sleep_for(std::chrono::milliseconds(2));
    }
    REQUIRE(fr.stats().drained_count == 2u,
            "publishing blocking INFO slot must re-wake drainer so pending FATAL drains without explicit flush()");

    auto batch = fr.poll_drained(4u);
    REQUIRE(batch.size() == 2u && batch[0].payload.level == 2u && batch[1].payload.level == 5u,
            "drained order must preserve slot 0 INFO followed by slot 1 FATAL");
    return EXIT_SUCCESS;
}

int test_flush_waits_for_target_pos_or_times_out() {
    // Regression test for PR #87 Codex Round 2 [P1]:
    // flush() MUST NOT return true before consumer reaches the target_pos captured at flush() call time.
    std::atomic<bool> slot0_claimed{false};
    std::atomic<bool> release_slot0{false};

    FlightRecorderConfig cfg{};
    cfg.capacity_slots = 64u;
    cfg.lazy_allocation = false;
    cfg.start_drainer_thread = true;
    cfg.rate_window_ns = 0u;
    cfg.test_after_claim_hook = [&](uint64_t pos) {
        if (pos == 0u) {
            slot0_claimed.store(true, std::memory_order_release);
            while (!release_slot0.load(std::memory_order_acquire)) {
                std::this_thread::yield();
            }
        }
    };

    FlightRecorder fr(cfg);

    std::thread producer_a([&]() {
        (void)fr.enqueue(SourceSdk::Rec, make_payload(0u, 10u, 2u)); // INFO at slot 0
    });

    while (!slot0_claimed.load(std::memory_order_acquire)) {
        std::this_thread::yield();
    }

    REQUIRE(fr.enqueue(SourceSdk::Rec, make_payload(0u, 11u, 5u)) == EnqueueStatus::Enqueued,
            "slot 1 FATAL must enqueue");

    // While slot 0 is unpublished, a short flush() MUST return false (timeout), NOT premature true.
    REQUIRE(!fr.flush(30u), "flush() must time out instead of returning premature true while slot 0 blocks");
    REQUIRE(fr.stats().drained_count == 0u, "drained_count still 0 while slot 0 is unpublished");

    // Start blocking flush(1000) and release slot 0 after 15 ms -> flush() returns true ONLY after both drain.
    std::thread releaser([&]() {
        std::this_thread::sleep_for(std::chrono::milliseconds(15));
        release_slot0.store(true, std::memory_order_release);
    });
    REQUIRE(fr.flush(1000u), "flush() must return true once blocking slot 0 publishes and target_pos drains");
    releaser.join();
    producer_a.join();

    REQUIRE(fr.stats().drained_count == 2u, "drained_count must be 2 immediately upon flush() returning true");
    auto batch = fr.poll_drained(4u);
    REQUIRE(batch.size() == 2u && batch[0].payload.event_id == 10u && batch[1].payload.event_id == 11u,
            "poll_drained immediately after flush() must contain both slot 0 and slot 1");
    return EXIT_SUCCESS;
}

int test_multithreaded_tsan_storm() {
    FlightRecorderConfig cfg{};
    cfg.capacity_slots = 1024u;
    cfg.lazy_allocation = true;
    cfg.start_drainer_thread = true;
    cfg.rate_window_ns = 10000000000ull;
    cfg.rate_max_per_window = 50u;
    cfg.warn_debounce_ns = 20000000ull;
    cfg.max_retained_drained_records = 512u;
    FlightRecorder fr(cfg);

    std::atomic<uint64_t> last_seq{0u};
    std::atomic<bool> seq_ok{true};
    fr.set_drain_callback([&](const DrainedRecord& r) {
        const uint64_t prev = last_seq.exchange(r.seq, std::memory_order_relaxed);
        if (r.seq <= prev) {
            seq_ok.store(false, std::memory_order_relaxed);
        }
    });

    constexpr int kThreads = 8;
    constexpr int kEventsPerThread = 2000; // 16,000 events storm across 8 threads
    std::vector<std::thread> producers;
    producers.reserve(kThreads);

    for (int t = 0; t < kThreads; ++t) {
        producers.emplace_back([&, t]() {
            const SourceSdk sdk = static_cast<SourceSdk>((t % 4) + 1);
            for (int i = 0; i < kEventsPerThread; ++i) {
                // Mix distinct event_ids, tunnel-storm repeated event_ids, and FATAL records.
                const uint16_t ev = (i % 4 == 0) ? 1u : static_cast<uint16_t>((i % 64) + 2);
                const uint8_t lvl = (i % 97 == 0) ? 5u : static_cast<uint8_t>((i % 4) + 1);
                (void)fr.enqueue(sdk, make_payload(static_cast<uint16_t>(t % 3), ev, lvl));
            }
        });
    }

    // Exercise concurrent memory-warning shrink while 8 producer threads are active!
    std::this_thread::sleep_for(std::chrono::milliseconds(5));
    fr.on_memory_warning(1024u);

    for (auto& th : producers) {
        th.join();
    }
    REQUIRE(fr.flush(2000u), "post-storm flush must succeed");

    const FlightRecorderStats s = fr.stats();
    const uint64_t total_accounted = s.enqueued_count + s.dropped_count + s.rate_suppressed_count;
    REQUIRE(total_accounted == static_cast<uint64_t>(kThreads * kEventsPerThread),
            "every attempted storm event must be accounted for (enqueued + dropped + rate_suppressed)");
    REQUIRE(s.drained_count == s.enqueued_count, "all enqueued storm records must be drained");
    REQUIRE(seq_ok.load(), "drainer sequence numbers must be strictly monotonic");
    return EXIT_SUCCESS;
}

int test_three_sdk_wiring_and_jni_bridge() {
    MockJni jni;
    init_mock_jni(jni);
    JNIEnv* env = &jni.env;

    const jlong t0 = Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_monotonicBootNsNative(env, nullptr);
    const jlong t1 = Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_monotonicBootNsNative(env, nullptr);
    REQUIRE(t0 > 0 && t1 >= t0, "monotonicBootNsNative must be positive and non-decreasing");

    // Register global Flight Recorder as sink for ALL 3 L0 SDKs before opening any handles.
    REQUIRE(Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_initAndAttachL0SinksNative(
                env, nullptr, JNI_TRUE, 2) == JNI_TRUE,
            "initAndAttachL0SinksNative must attach all 3 L0 sinks");

    // Enable DEBUG across all 3 SDK channels.
    for (int ch = 0; ch < 5; ++ch) {
        Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_setChannelLevelNative(env, nullptr, 1, ch, 1);
    }
    for (int ch = 0; ch < 3; ++ch) {
        Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_setChannelLevelNative(env, nullptr, 2, ch, 1);
    }
    for (int ch = 0; ch < 4; ++ch) {
        Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_setChannelLevelNative(env, nullptr, 3, ch, 1);
    }

    // 1. Emit from ride-recording-core (WAL open/close).
    std::string wal_path = "/tmp/tv_fr_3sdk_" + std::to_string(::getpid()) + ".wal";
    ::unlink(wal_path.c_str());
    tv_rec_wal_t* wal = nullptr;
    REQUIRE(tv_rec_wal_open(wal_path.c_str(), &wal) == TV_REC_OK, "wal open");
    REQUIRE(tv_rec_wal_close(wal) == TV_REC_OK, "wal close");
    ::unlink(wal_path.c_str());

    // 2. Emit from offline-routing-core (midgard error 171).
    tv_route_midgard_ingest_message(TV_ROUTE_LOG_ERROR, "No suitable edges 171", 171);

    // 3. Emit from map-fog-engine (prep create/destroy + maplibre tile error).
    tv_fog_prep_t* prep = nullptr;
    REQUIRE(tv_fog_prep_create(&prep) == TV_FOG_OK, "fog create");
    tv_fog_prep_destroy(prep);
    tv_fog_maplibre_ingest_event(TV_FOG_LOG_ERROR, 1u, 404);

    // 4. Emit managed event over JNI with NONE, GEO, PHI, PATH KVs.
    MockObj* kv_meta = jni.alloc(MockKind::IntArray);
    kv_meta->ints = {
        1, 2, 0, // key=1, U64, NONE
        2, 2, 1, // key=2, U64, GEO
        3, 2, 2, // key=3, U64, PHI
        4, 2, 3, // key=4, U64, PATH
    };
    MockObj* kv_vals = jni.alloc(MockKind::LongArray);
    kv_vals->longs = {10, 20, 30, 40};
    REQUIRE(Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_enqueueManagedEventNative(
                env, nullptr, 100, 200, 3, 0,
                reinterpret_cast<jintArray>(kv_meta),
                reinterpret_cast<jlongArray>(kv_vals)) == JNI_TRUE,
            "enqueueManagedEventNative must succeed");
    jni.release(reinterpret_cast<jobject>(kv_meta));
    jni.release(reinterpret_cast<jobject>(kv_vals));

    REQUIRE(Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_flushNative(env, nullptr, 2000) == JNI_TRUE,
            "flushNative must succeed");

    jlongArray stats_arr = Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_getStatsNative(env, nullptr);
    REQUIRE(stats_arr != nullptr, "getStatsNative non-null");
    auto* stats_obj = reinterpret_cast<MockObj*>(stats_arr);
    REQUIRE(stats_obj->longs.size() == 7u && stats_obj->longs[1] >= 6, "drained >= 6 records across 3 SDKs + managed");
    jni.release(stats_arr);

    jlongArray batch_arr = Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_pollDrainedBatchNative(env, nullptr, 64);
    REQUIRE(batch_arr != nullptr, "pollDrainedBatchNative non-null");
    auto* batch_obj = reinterpret_cast<MockObj*>(batch_arr);
    REQUIRE(batch_obj->longs.size() >= static_cast<size_t>(6u) * 32u && (batch_obj->longs.size() % 32u) == 0u,
            "packed batch stride == 32");

    bool saw_rec = false, saw_route = false, saw_fog = false, saw_managed = false;
    const size_t nrec = batch_obj->longs.size() / 32u;
    for (size_t i = 0u; i < nrec; ++i) {
        const jlong src = batch_obj->longs[i * 32u + 3u];
        const jlong mono = batch_obj->longs[i * 32u + 9u];
        REQUIRE(mono > 0, "all drained records carry mono_ns > 0");
        if (src == 1) saw_rec = true;
        if (src == 2) saw_route = true;
        if (src == 3) saw_fog = true;
        if (src == 4) saw_managed = true;
    }
    REQUIRE(saw_rec && saw_route && saw_fog && saw_managed,
            "must capture events from all 3 L0 SDKs plus Managed JNI");
    jni.release(batch_arr);

    // Verify JNI decoders return non-null static names and dict versions.
    jstring ev_rec = Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_decodeEventNameNative(env, nullptr, 1, TV_REC_EV_WAL_OPEN);
    jstring ch_route = Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_decodeChannelNameNative(env, nullptr, 2, TV_ROUTE_LOG_CH_MIDGARD);
    jstring key_fog = Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_decodeKeyNameNative(env, nullptr, 3, TV_FOG_KEY_PREP_US);
    REQUIRE(reinterpret_cast<MockObj*>(ev_rec)->str == "WAL_OPEN", "decodeEventNameNative rec");
    REQUIRE(reinterpret_cast<MockObj*>(ch_route)->str == "sdk.route.midgard", "decodeChannelNameNative route");
    REQUIRE(reinterpret_cast<MockObj*>(key_fog)->str == "prep_us", "decodeKeyNameNative fog");
    REQUIRE(Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_dictVersionNative(env, nullptr, 1) == 1, "dictVersion rec");
    REQUIRE(Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_dictVersionNative(env, nullptr, 2) == 1, "dictVersion route");
    REQUIRE(Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_dictVersionNative(env, nullptr, 3) == 1, "dictVersion fog");
    jni.release(ev_rec);
    jni.release(ch_route);
    jni.release(key_fog);

    REQUIRE(jni.live_refs.empty(), "zero leaked JNI local references");
    return EXIT_SUCCESS;
}

} // namespace

int main() {
    try {
        if (test_sizing_and_lazy_memory_warning() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_drop_and_count_even_on_fatal() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_rate_limiter_5_per_10s_and_fatal_exempt() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_event_driven_drainer_zero_idle_timers() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_delayed_info_slot_rewakes_drainer_for_pending_fatal() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_flush_waits_for_target_pos_or_times_out() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_multithreaded_tsan_storm() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_three_sdk_wiring_and_jni_bridge() != EXIT_SUCCESS) return EXIT_FAILURE;

        std::printf("test_flight_recorder: PASS (Vyukov MPSC + rate limiter + zero-timer drainer + 3-SDK JNI bridge)\n");
        return EXIT_SUCCESS;
    } catch (...) {
        std::fprintf(stderr, "test_flight_recorder: uncaught exception\n");
        return EXIT_FAILURE;
    }
}
