#include <jni.h>

#include "tv_flight_recorder.hpp"
#include "tv_mmap_blackbox.hpp"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <string>
#include <sys/stat.h>
#include <sys/wait.h>
#include <thread>
#include <type_traits>
#include <unistd.h>
#include <unordered_set>
#include <vector>

using namespace traverse::adapters::obs;

extern "C" {
JNIEXPORT jboolean JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_configureBlackBoxNative(JNIEnv*, jclass, jstring, jint, jboolean);
JNIEXPORT void JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_disableBlackBoxNative(JNIEnv*, jclass);
JNIEXPORT void JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_evictBlackBoxForLowDiskNative(JNIEnv*, jclass);
JNIEXPORT jlongArray JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_getBlackBoxStatsNative(JNIEnv*, jclass);
JNIEXPORT jlongArray JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_pollRecoveredBlackBoxBatchNative(JNIEnv*, jclass, jint);
JNIEXPORT jboolean JNICALL Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_enqueueManagedEventNative(JNIEnv*, jclass, jint, jint, jint, jint, jintArray, jlongArray);
}

namespace {

#define REQUIRE(cond, msg)                                                                  \
    do {                                                                                    \
        if (!(cond)) {                                                                      \
            std::fprintf(stderr, "FAIL [%s:%d]: %s\n", __FILE__, __LINE__, (msg));          \
            return EXIT_FAILURE;                                                            \
        }                                                                                   \
    } while (0)

std::string make_temp_dir(const char* tag) {
    std::string tmpl = std::string("/tmp/tv_bb_") + tag + "_XXXXXX";
    std::vector<char> buf(tmpl.begin(), tmpl.end());
    buf.push_back('\0');
    char* res = ::mkdtemp(buf.data());
    return res ? std::string(res) : std::string();
}

void remove_file_and_dir(const std::string& dir, const std::vector<std::string>& files) {
    for (const auto& f : files) {
        (void)::unlink(f.c_str());
    }
    if (!dir.empty()) {
        (void)::rmdir(dir.c_str());
    }
}

CanonicalLogPayload make_payload(uint16_t ch, uint16_t ev, uint8_t lvl, uint64_t mono_ns, int32_t status = 0) {
    CanonicalLogPayload p{};
    p.struct_size = static_cast<uint32_t>(sizeof(CanonicalLogPayload));
    p.abi_version = 1u;
    p.dict_version = 1u;
    p.channel_id = ch;
    p.event_id = ev;
    p.level = lvl;
    p.status_code = status;
    p.tid_hash = current_thread_id_hash();
    p.mono_ns = mono_ns;
    p.kv_count = 1u;
    p.kvs[0].key_id = 1u;
    p.kvs[0].type = 1u;
    p.kvs[0].sensitivity = 0u;
    p.kvs[0].value.i64 = static_cast<int64_t>(ev) * 10;
    return p;
}

int test_crc32c_and_production_size_validation() {
    const char* vec = "123456789";
    REQUIRE(crc32c_compute(vec, 9u) == 0xE3069283u, "CRC-32C Castagnoli standard check vector mismatch");
    REQUIRE(MmapWarnBlackBox::is_valid_slot_count(4096u, false), "1 MiB (4096 slots) must be valid in production");
    REQUIRE(MmapWarnBlackBox::is_valid_slot_count(8192u, false), "2 MiB (8192 slots) must be valid in production");
    REQUIRE(!MmapWarnBlackBox::is_valid_slot_count(2048u, false), "512 KiB must be rejected in production");
    REQUIRE(!MmapWarnBlackBox::is_valid_slot_count(16384u, false), "4 MiB must be rejected in production");
    REQUIRE(!MmapWarnBlackBox::is_valid_slot_count(5000u, false), "non-power-of-2 must be rejected");
    REQUIRE(MmapWarnBlackBox::is_valid_slot_count(16u, true), "small power-of-2 allowed when test flag is set");
    REQUIRE(!MmapWarnBlackBox::is_valid_slot_count(4u, true), "below minimum test slot count must be rejected");
    return EXIT_SUCCESS;
}

int test_sigkill_subprocess_recovery_and_warn_only_filter() {
    const std::string dir = make_temp_dir("sigkill");
    REQUIRE(!dir.empty(), "mkdtemp failed");
    const std::string path = dir + "/blackbox.bin";

    // Run subprocess BEFORE spawning any threads so fork() is strictly single-threaded and TSan-clean.
    const pid_t pid = ::fork();
    REQUIRE(pid >= 0, "fork failed");
    if (pid == 0) {
        FlightRecorderConfig cfg{};
        cfg.capacity_slots = 64u;
        cfg.lazy_allocation = false;
        cfg.start_drainer_thread = false;
        cfg.rate_window_ns = 0u;
        FlightRecorder fr(cfg);

        BlackBoxConfig bb_cfg{};
        bb_cfg.file_path = path;
        bb_cfg.slot_count = kBlackBoxDefaultSlots; // Full 1 MiB production preallocation
        bb_cfg.allow_small_size_for_tests = false;
        if (!fr.configure_blackbox(bb_cfg)) {
            ::_exit(2);
        }

        // TRACE/DEBUG/INFO MUST NOT enter blackbox.bin
        (void)fr.enqueue(SourceSdk::Rec, make_payload(0u, 1u, 0u, 1000ull));
        (void)fr.enqueue(SourceSdk::Rec, make_payload(0u, 2u, 1u, 2000ull));
        (void)fr.enqueue(SourceSdk::Rec, make_payload(0u, 3u, 2u, 3000ull));
        if (fr.blackbox_stats().written_slots != 0u) {
            ::_exit(3);
        }

        // WARN/ERROR/FATAL MUST land in mmap without msync/fsync/close
        (void)fr.enqueue(SourceSdk::Rec, make_payload(0u, 10u, 3u, 50000ull, 11));
        (void)fr.enqueue(SourceSdk::Route, make_payload(1u, 20u, 4u, 40000ull, 171));
        (void)fr.enqueue(SourceSdk::Fog, make_payload(2u, 30u, 5u, 60000ull, 99));

        // Abrupt termination simulating SIGKILL / iOS Jetsam (0 munmap, 0 msync, 0 destructors).
        ::_exit(137);
    }

    int status = 0;
    REQUIRE(::waitpid(pid, &status, 0) == pid, "waitpid failed");
    REQUIRE(WIFEXITED(status) && WEXITSTATUS(status) == 137, "child should exit cleanly via abrupt _exit(137)");

    // Verify physical preallocation (exact 4096 + 1 MiB size, non-sparse blocks).
    struct stat st{};
    REQUIRE(::stat(path.c_str(), &st) == 0, "blackbox.bin must exist after abrupt kill");
    const off_t expected_size =
        static_cast<off_t>(kBlackBoxHeaderBytes) +
        static_cast<off_t>(kBlackBoxDefaultSlots) * static_cast<off_t>(kBlackBoxSlotBytes);
    REQUIRE(st.st_size == expected_size, "blackbox.bin size must equal 4096 + 1 MiB");
    REQUIRE(st.st_blocks * 512 >= expected_size, "blackbox.bin must be physically preallocated (non-sparse)");

    // Cold-launch recovery on next boot.
    MmapWarnBlackBox bb_recover;
    BlackBoxConfig cfg{};
    cfg.file_path = path;
    cfg.slot_count = kBlackBoxDefaultSlots;
    REQUIRE(bb_recover.open(cfg), "reopen after abrupt kill must succeed");

    const BlackBoxStats s1 = bb_recover.stats();
    REQUIRE(s1.active && !s1.fallback_to_ram, "recovered blackbox must be active");
    REQUIRE(s1.recovered_count == 3u, "must recover exactly 3 WARN+ records (0 TRACE/DEBUG/INFO)");
    REQUIRE(s1.corrupt_slots_skipped == 0u, "0 corrupt slots expected");
    REQUIRE(s1.session_gen == 2u, "session_gen must increment on cold-launch re-init");

    const auto recs = bb_recover.take_recovered_records();
    REQUIRE(recs.size() == 3u, "take_recovered_records returns 3 records");
    // Deterministic ordering by (mono_ns, generation_seq): 40000 -> 50000 -> 60000.
    REQUIRE(recs[0].payload.mono_ns == 40000ull && recs[0].payload.event_id == 20u && recs[0].payload.level == 4u,
            "first recovered record must be mono_ns=40000 ERROR");
    REQUIRE(recs[1].payload.mono_ns == 50000ull && recs[1].payload.event_id == 10u && recs[1].payload.level == 3u,
            "second recovered record must be mono_ns=50000 WARN");
    REQUIRE(recs[2].payload.mono_ns == 60000ull && recs[2].payload.event_id == 30u && recs[2].payload.level == 5u,
            "third recovered record must be mono_ns=60000 FATAL");
    bb_recover.close();

    // Subsequent clean restart MUST NOT duplicate previously recovered records.
    MmapWarnBlackBox bb_clean;
    REQUIRE(bb_clean.open(cfg), "second restart must succeed");
    REQUIRE(bb_clean.stats().recovered_count == 0u, "re-initialized blackbox must not duplicate old records");
    REQUIRE(bb_clean.stats().session_gen == 3u, "session_gen must increment to 3");
    bb_clean.close();

    remove_file_and_dir(dir, {path});
    return EXIT_SUCCESS;
}

int test_torn_write_and_corrupt_slot_skipped() {
    const std::string dir = make_temp_dir("torn");
    REQUIRE(!dir.empty(), "mkdtemp failed");
    const std::string path = dir + "/blackbox.bin";

    BlackBoxConfig cfg{};
    cfg.file_path = path;
    cfg.slot_count = 16u;
    cfg.allow_small_size_for_tests = true;

    {
        MmapWarnBlackBox bb;
        REQUIRE(bb.open(cfg), "open small test blackbox");
        REQUIRE(bb.record_warn_plus(SourceSdk::Rec, make_payload(0u, 101u, 3u, 5000ull)), "slot 0");
        REQUIRE(bb.record_warn_plus(SourceSdk::Rec, make_payload(0u, 102u, 4u, 2000ull)), "slot 1");
        REQUIRE(bb.record_warn_plus(SourceSdk::Route, make_payload(1u, 103u, 5u, 4000ull)), "slot 2 (will corrupt CRC)");
        REQUIRE(bb.record_warn_plus(SourceSdk::Fog, make_payload(2u, 104u, 3u, 3000ull)), "slot 3 (will zero gen_seq)");
        REQUIRE(bb.record_warn_plus(SourceSdk::Rec, make_payload(0u, 105u, 4u, 1000ull)), "slot 4");
        bb.close();
    }

    // Corrupt 1 payload byte in slot 2 (CRC mismatch) and zero generation_seq in slot 3 (mid-write SIGKILL).
    const int fd = ::open(path.c_str(), O_RDWR);
    REQUIRE(fd >= 0, "open for corruption");
    const off_t slot2_byte_off =
        static_cast<off_t>(kBlackBoxHeaderBytes) +
        static_cast<off_t>(2) * static_cast<off_t>(kBlackBoxSlotBytes) + static_cast<off_t>(80);
    uint8_t byte_val = 0u;
    REQUIRE(::pread(fd, &byte_val, 1u, slot2_byte_off) == 1, "pread slot2 byte");
    byte_val ^= 0xFFu;
    REQUIRE(::pwrite(fd, &byte_val, 1u, slot2_byte_off) == 1, "pwrite corrupted slot2 byte");

    const off_t slot3_gen_off =
        static_cast<off_t>(kBlackBoxHeaderBytes) +
        static_cast<off_t>(3) * static_cast<off_t>(kBlackBoxSlotBytes) +
        static_cast<off_t>(offsetof(BlackBoxSlot, generation_seq));
    const uint64_t zero_gen = 0ull;
    REQUIRE(::pwrite(fd, &zero_gen, sizeof(zero_gen), slot3_gen_off) == static_cast<ssize_t>(sizeof(zero_gen)),
            "pwrite zero gen_seq in slot3");
    (void)::fsync(fd);
    ::close(fd);

    MmapWarnBlackBox bb_recover;
    REQUIRE(bb_recover.open(cfg), "reopen with 2 torn/corrupt slots must succeed");
    const BlackBoxStats st = bb_recover.stats();
    REQUIRE(st.recovered_count == 3u, "must recover exactly 3 intact slots");
    REQUIRE(st.corrupt_slots_skipped == 2u, "must report exactly 2 corrupt/torn slots skipped");

    const auto recs = bb_recover.take_recovered_records();
    REQUIRE(recs.size() == 3u, "3 intact records returned");
    REQUIRE(recs[0].payload.event_id == 105u && recs[0].payload.mono_ns == 1000ull, "sorted #0");
    REQUIRE(recs[1].payload.event_id == 102u && recs[1].payload.mono_ns == 2000ull, "sorted #1");
    REQUIRE(recs[2].payload.event_id == 101u && recs[2].payload.mono_ns == 5000ull, "sorted #2");
    bb_recover.close();

    remove_file_and_dir(dir, {path});
    return EXIT_SUCCESS;
}

int test_circular_wrap_around_recovers_strictly_last_n() {
    const std::string dir = make_temp_dir("wrap");
    REQUIRE(!dir.empty(), "mkdtemp failed");
    const std::string path = dir + "/blackbox.bin";

    BlackBoxConfig cfg{};
    cfg.file_path = path;
    cfg.slot_count = 16u;
    cfg.allow_small_size_for_tests = true;

    constexpr uint16_t kTotalWrites = 53u; // > 3 full circular revolutions
    {
        MmapWarnBlackBox bb;
        REQUIRE(bb.open(cfg), "open wrap test blackbox");
        for (uint16_t i = 1u; i <= kTotalWrites; ++i) {
            const uint8_t lvl = static_cast<uint8_t>(3u + (i % 3u)); // WARN/ERROR/FATAL
            REQUIRE(bb.record_warn_plus(SourceSdk::Rec, make_payload(0u, i, lvl, static_cast<uint64_t>(i) * 1000ull)),
                    "wrap write");
        }
        REQUIRE(bb.stats().written_slots == kTotalWrites, "written_slots must count all 53 writes");
        bb.close();
    }

    MmapWarnBlackBox bb_recover;
    REQUIRE(bb_recover.open(cfg), "reopen after wrap-around");
    REQUIRE(bb_recover.stats().recovered_count == 16u, "must recover strictly last 16 slots");
    REQUIRE(bb_recover.stats().corrupt_slots_skipped == 0u, "0 corrupt slots after clean wrap-around");

    // Verify batched polling (poll 5 at a time) returns all 16 without drops or duplicates.
    std::vector<DrainedRecord> all;
    for (;;) {
        auto batch = bb_recover.poll_recovered_records(5u);
        if (batch.empty()) break;
        all.insert(all.end(), batch.begin(), batch.end());
    }
    REQUIRE(all.size() == 16u, "batched poll must return all 16 recovered records");
    for (size_t i = 0u; i < 16u; ++i) {
        const uint16_t expected_ev = static_cast<uint16_t>(kTotalWrites - 16u + 1u + i);
        REQUIRE(all[i].payload.event_id == expected_ev, "strictly last 16 events in mono_ns order");
        REQUIRE(all[i].payload.mono_ns == static_cast<uint64_t>(expected_ev) * 1000ull, "mono_ns matches event");
    }
    bb_recover.close();

    remove_file_and_dir(dir, {path});
    return EXIT_SUCCESS;
}

int test_enospc_wal_reserve_diag_cap_and_readonly_fallback() {
    const std::string dir = make_temp_dir("fallback");
    REQUIRE(!dir.empty(), "mkdtemp failed");
    const std::string path = dir + "/blackbox.bin";

    // 1. Free space below 150 MiB WAL reserve -> silent RAM fallback, file not created.
    {
        FlightRecorderConfig fr_cfg{};
        fr_cfg.capacity_slots = 64u;
        fr_cfg.lazy_allocation = false;
        fr_cfg.start_drainer_thread = false;
        FlightRecorder fr(fr_cfg);

        BlackBoxConfig bb_cfg{};
        bb_cfg.file_path = path;
        bb_cfg.slot_count = kBlackBoxDefaultSlots;
        bb_cfg.test_free_space_override_bytes = 149ull * 1024ull * 1024ull;
        REQUIRE(!fr.configure_blackbox(bb_cfg), "must refuse allocation below 150 MiB WAL reserve");
        const BlackBoxStats st = fr.blackbox_stats();
        REQUIRE(!st.active && st.fallback_to_ram, "must silently fall back to RAM");
        struct stat fstat_buf{};
        REQUIRE(::stat(path.c_str(), &fstat_buf) != 0, "blackbox.bin must not be created on WAL reserve breach");

        // RAM FlightRecorder continues working with zero errors.
        REQUIRE(fr.enqueue(SourceSdk::Rec, make_payload(0u, 7u, 5u, 9000ull)) == EnqueueStatus::Enqueued,
                "FlightRecorder RAM ring must still enqueue FATAL on blackbox fallback");
        REQUIRE(fr.drain_now() == 1u, "RAM ring drained normally");
    }

    // 2. Existing diagnostic files pushing total above 20 MiB cap -> silent RAM fallback.
    {
        const std::string big_file = dir + "/existing_diag.jsonl";
        const int bfd = ::open(big_file.c_str(), O_RDWR | O_CREAT | O_TRUNC, 0600);
        REQUIRE(bfd >= 0, "create dummy diag file");
        REQUIRE(::ftruncate(bfd, static_cast<off_t>(19u * 1024u * 1024u + 512u * 1024u)) == 0, "size dummy diag file");
        ::close(bfd);

        MmapWarnBlackBox bb;
        BlackBoxConfig bb_cfg{};
        bb_cfg.file_path = path;
        bb_cfg.slot_count = kBlackBoxDefaultSlots; // 1 MiB + 4 KiB > remaining 512 KiB
        REQUIRE(!bb.open(bb_cfg), "must refuse allocation exceeding 20 MiB diagnostic disk cap");
        REQUIRE(!bb.stats().active && bb.stats().fallback_to_ram, "20 MiB cap breach falls back to RAM");
        (void)::unlink(big_file.c_str());
    }

    // 3. Missing directory -> silent RAM fallback.
    {
        MmapWarnBlackBox bb;
        BlackBoxConfig bb_cfg{};
        bb_cfg.file_path = dir + "/nonexistent_subdir/blackbox.bin";
        bb_cfg.slot_count = 16u;
        bb_cfg.allow_small_size_for_tests = true;
        REQUIRE(!bb.open(bb_cfg), "nonexistent parent dir must fail cleanly");
        REQUIRE(!bb.stats().active && bb.stats().fallback_to_ram, "missing dir falls back to RAM");
    }

    // 4. Read-only directory -> silent RAM fallback (skip permission check only if running as root).
    if (::geteuid() != 0) {
        const std::string ro_dir = dir + "/ro";
        REQUIRE(::mkdir(ro_dir.c_str(), 0700) == 0, "mkdir ro");
        REQUIRE(::chmod(ro_dir.c_str(), 0500) == 0, "chmod 0500 ro");

        MmapWarnBlackBox bb;
        BlackBoxConfig bb_cfg{};
        bb_cfg.file_path = ro_dir + "/blackbox.bin";
        bb_cfg.slot_count = 16u;
        bb_cfg.allow_small_size_for_tests = true;
        REQUIRE(!bb.open(bb_cfg), "read-only dir must fail cleanly");
        REQUIRE(!bb.stats().active && bb.stats().fallback_to_ram, "read-only dir falls back to RAM");

        (void)::chmod(ro_dir.c_str(), 0700);
        (void)::rmdir(ro_dir.c_str());
    }

    // 5. Existing valid blackbox.bin still recovers prior records even if next boot hits low free space!
    {
        BlackBoxConfig ok_cfg{};
        ok_cfg.file_path = path;
        ok_cfg.slot_count = 16u;
        ok_cfg.allow_small_size_for_tests = true;
        MmapWarnBlackBox writer;
        REQUIRE(writer.open(ok_cfg), "seed blackbox before low-space boot");
        REQUIRE(writer.record_warn_plus(SourceSdk::Rec, make_payload(0u, 77u, 5u, 12345ull)), "write fatal");
        writer.close();

        BlackBoxConfig low_cfg = ok_cfg;
        low_cfg.test_free_space_override_bytes = 50ull * 1024ull * 1024ull; // < 150 MiB
        MmapWarnBlackBox reader;
        REQUIRE(!reader.open(low_cfg), "low space boot falls back to RAM");
        REQUIRE(reader.stats().fallback_to_ram && !reader.stats().active, "fallback_to_ram set");
        REQUIRE(reader.stats().recovered_count == 1u, "prior crash record still recovered before fallback");
        auto recs = reader.take_recovered_records();
        REQUIRE(recs.size() == 1u && recs[0].payload.event_id == 77u, "recovered prior FATAL record intact");
    }

    remove_file_and_dir(dir, {path});
    return EXIT_SUCCESS;
}

int test_multithreaded_8_producers_tsan_storm() {
    const std::string dir = make_temp_dir("tsan");
    REQUIRE(!dir.empty(), "mkdtemp failed");
    const std::string path = dir + "/blackbox.bin";

    FlightRecorderConfig fr_cfg{};
    fr_cfg.capacity_slots = 512u;
    fr_cfg.lazy_allocation = true;
    fr_cfg.start_drainer_thread = true;
    fr_cfg.rate_window_ns = 0u;
    fr_cfg.warn_debounce_ns = 10000000ull;
    FlightRecorder fr(fr_cfg);

    BlackBoxConfig bb_cfg{};
    bb_cfg.file_path = path;
    bb_cfg.slot_count = 16u; // Deliberately small to force heavy wrap-around slot contention across 8 threads under TSan!
    bb_cfg.allow_small_size_for_tests = true;
    REQUIRE(fr.configure_blackbox(bb_cfg), "configure small blackbox for TSan storm");

    constexpr int kThreads = 8;
    constexpr int kEventsPerThread = 500;
    std::vector<std::thread> producers;
    producers.reserve(kThreads);

    for (int t = 0; t < kThreads; ++t) {
        producers.emplace_back([&, t]() {
            const SourceSdk sdk = static_cast<SourceSdk>((t % 4) + 1);
            for (int i = 0; i < kEventsPerThread; ++i) {
                const uint8_t lvl = (i % 5 == 0) ? 5u : ((i % 3 == 0) ? 4u : ((i % 2 == 0) ? 3u : 2u));
                const uint64_t mono = monotonic_boot_ns();
                (void)fr.enqueue(sdk, make_payload(static_cast<uint16_t>(t % 3), static_cast<uint16_t>(i + 1), lvl, mono));
            }
        });
    }

    // Concurrently exercise memory warnings and flushes while 8 threads hammer blackbox.bin!
    std::this_thread::sleep_for(std::chrono::milliseconds(2));
    fr.on_memory_warning(256u);
    (void)fr.flush(1000u);

    for (auto& th : producers) {
        th.join();
    }
    REQUIRE(fr.flush(2000u), "post-storm flush must succeed");

    const BlackBoxStats st = fr.blackbox_stats();
    REQUIRE(st.active && !st.fallback_to_ram, "blackbox remains active after storm");
    REQUIRE(st.written_slots + st.dropped_slots > 0u, "WARN+ events exercised blackbox");
    fr.disable_blackbox();

    // Reopen and verify every committed slot passes CRC32C with 0 corruption.
    MmapWarnBlackBox verifier;
    REQUIRE(verifier.open(bb_cfg), "reopen after 8-thread storm");
    REQUIRE(verifier.stats().corrupt_slots_skipped == 0u, "0 corrupt slots after 8-thread lock-free storm");
    const auto recovered = verifier.take_recovered_records();
    REQUIRE(!recovered.empty() && recovered.size() <= 16u, "recovered intact wrap-around slots");
    for (const auto& r : recovered) {
        REQUIRE(r.payload.level >= 3u && r.payload.level <= 5u, "only WARN+ records in recovered blackbox");
    }
    verifier.close();

    remove_file_and_dir(dir, {path});
    return EXIT_SUCCESS;
}

enum class MockKind { Class, String, LongArray };

struct MockObj {
    MockKind kind;
    std::string str;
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
jsize m_GetStringUTFLength(JNIEnv*, jstring str) {
    auto* o = reinterpret_cast<MockObj*>(str);
    return o ? static_cast<jsize>(o->str.size()) : 0;
}
const char* m_GetStringUTFChars(JNIEnv*, jstring str, jboolean* isCopy) {
    if (isCopy) *isCopy = JNI_FALSE;
    auto* o = reinterpret_cast<MockObj*>(str);
    return o ? o->str.c_str() : nullptr;
}
void m_ReleaseStringUTFChars(JNIEnv*, jstring, const char*) {}
jlongArray m_NewLongArray(JNIEnv* env, jsize len) {
    auto* o = MockJni::from(env)->alloc(MockKind::LongArray);
    o->longs.assign(static_cast<size_t>(len), 0);
    return reinterpret_cast<jlongArray>(o);
}
void m_SetLongArrayRegion(JNIEnv*, jlongArray arr, jsize start, jsize len, const jlong* buf) {
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(o->longs.data() + start, buf, static_cast<size_t>(len) * sizeof(jlong));
}

int test_jni_blackbox_bridge() {
    const std::string dir = make_temp_dir("jni");
    REQUIRE(!dir.empty(), "mkdtemp failed");
    const std::string path = dir + "/blackbox.bin";

    MockJni jni;
    std::memset(&jni.table, 0, sizeof(jni.table));
    jni.table.FindClass = m_FindClass;
    jni.table.ThrowNew = m_ThrowNew;
    jni.table.ExceptionCheck = m_ExceptionCheck;
    jni.table.DeleteLocalRef = m_DeleteLocalRef;
    jni.table.GetStringUTFLength = m_GetStringUTFLength;
    jni.table.GetStringUTFChars = m_GetStringUTFChars;
    jni.table.ReleaseStringUTFChars = m_ReleaseStringUTFChars;
    jni.table.NewLongArray = m_NewLongArray;
    jni.table.SetLongArrayRegion = m_SetLongArrayRegion;
    jni.env.functions = &jni.table;
    JNIEnv* env = &jni.env;

    MockObj* path_str = jni.alloc(MockKind::String);
    path_str->str = path;

    REQUIRE(Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_configureBlackBoxNative(
                env, nullptr, reinterpret_cast<jstring>(path_str), 16, JNI_TRUE) == JNI_TRUE,
            "configureBlackBoxNative initial open");

    // Emit INFO (skipped) + WARN + FATAL via managed JNI.
    REQUIRE(Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_enqueueManagedEventNative(
                env, nullptr, 3, 3, 2, 0, nullptr, nullptr) == JNI_TRUE,
            "enqueue INFO");
    REQUIRE(Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_enqueueManagedEventNative(
                env, nullptr, 2, 2, 3, 6, nullptr, nullptr) == JNI_TRUE,
            "enqueue WARN");
    REQUIRE(Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_enqueueManagedEventNative(
                env, nullptr, 3, 3, 5, 1, nullptr, nullptr) == JNI_TRUE,
            "enqueue FATAL");

    // Reopen via JNI -> recovers exactly 2 WARN+ records.
    REQUIRE(Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_configureBlackBoxNative(
                env, nullptr, reinterpret_cast<jstring>(path_str), 16, JNI_TRUE) == JNI_TRUE,
            "configureBlackBoxNative reopen");

    jlongArray stats_arr =
        Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_getBlackBoxStatsNative(env, nullptr);
    REQUIRE(stats_arr != nullptr, "getBlackBoxStatsNative non-null");
    auto* stats_obj = reinterpret_cast<MockObj*>(stats_arr);
    REQUIRE(stats_obj->longs.size() == 9u, "stats length == 9");
    REQUIRE(stats_obj->longs[0] == 1 && stats_obj->longs[1] == 0, "active=1, fallback=0");
    REQUIRE(stats_obj->longs[4] == 2 && stats_obj->longs[5] == 0, "recovered=2, corrupt=0");
    REQUIRE(stats_obj->longs[6] == 2, "session_gen=2");
    jni.release(stats_arr);

    jlongArray batch_arr =
        Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_pollRecoveredBlackBoxBatchNative(
            env, nullptr, 16);
    REQUIRE(batch_arr != nullptr, "pollRecoveredBlackBoxBatchNative non-null");
    auto* batch_obj = reinterpret_cast<MockObj*>(batch_arr);
    REQUIRE(batch_obj->longs.size() == static_cast<size_t>(2u) * 32u, "recovered batch must contain 2 packed records");
    REQUIRE(batch_obj->longs[6] == 3 && batch_obj->longs[32 + 6] == 5, "recovered levels WARN then FATAL");
    jni.release(batch_arr);

    Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_evictBlackBoxForLowDiskNative(env, nullptr);
    jlongArray evicted_stats =
        Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_getBlackBoxStatsNative(env, nullptr);
    REQUIRE(evicted_stats != nullptr, "getBlackBoxStatsNative after low-disk eviction");
    auto* evicted_obj = reinterpret_cast<MockObj*>(evicted_stats);
    REQUIRE(evicted_obj->longs[0] == 0 && evicted_obj->longs[1] == 1,
            "evictBlackBoxForLowDiskNative must unmap and set active=0, fallback_to_ram=1");
    jni.release(evicted_stats);

    Java_com_traverse_adapters_observability_NativeFlightRecorderBridge_disableBlackBoxNative(env, nullptr);
    jni.release(reinterpret_cast<jobject>(path_str));
    REQUIRE(jni.live_refs.empty(), "zero leaked JNI local references");

    remove_file_and_dir(dir, {path});
    return EXIT_SUCCESS;
}

} // namespace

int main() {
    try {
        if (test_crc32c_and_production_size_validation() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_sigkill_subprocess_recovery_and_warn_only_filter() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_torn_write_and_corrupt_slot_skipped() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_circular_wrap_around_recovers_strictly_last_n() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_enospc_wal_reserve_diag_cap_and_readonly_fallback() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_multithreaded_8_producers_tsan_storm() != EXIT_SUCCESS) return EXIT_FAILURE;
        if (test_jni_blackbox_bridge() != EXIT_SUCCESS) return EXIT_FAILURE;

        std::printf("test_mmap_blackbox: PASS (CRC32C + SIGKILL recovery + torn write + wrap-around + ENOSPC fallback + 8-thread TSan + JNI)\n");
        return EXIT_SUCCESS;
    } catch (...) {
        std::fprintf(stderr, "test_mmap_blackbox: uncaught exception\n");
        return EXIT_FAILURE;
    }
}
