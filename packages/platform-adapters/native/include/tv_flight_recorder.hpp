#ifndef TV_FLIGHT_RECORDER_HPP
#define TV_FLIGHT_RECORDER_HPP

#include "tv_fog_core.h"
#include "tv_rec_core.h"
#include "tv_route_core.h"

#include <atomic>
#include <condition_variable>
#include <cstddef>
#include <cstdint>
#include <deque>
#include <functional>
#include <memory>
#include <mutex>
#include <thread>
#include <type_traits>
#include <vector>

namespace traverse::adapters::obs {

struct BlackBoxConfig;
struct BlackBoxStats;
class MmapWarnBlackBox;

inline constexpr size_t kReleaseDefaultSlots = 16384u; // 16384 * 192 B = 3.0 MiB (ADR-006 §4.4: 2-4 MiB)
inline constexpr size_t kDebugDefaultSlots = 65536u;   // 65536 * 192 B = 12.0 MiB (ADR-006 §4.4: 8-16 MiB)
inline constexpr uint64_t kDefaultRateWindowNs = 10000000000ull; // 10 s
inline constexpr uint32_t kDefaultRateMaxPerWindow = 5u;
inline constexpr uint64_t kDefaultWarnDebounceNs = 100000000ull; // 100 ms
inline constexpr size_t kRateLimiterBuckets = 256u;
inline constexpr size_t kMaxDrainedQueueRecords = 4096u;

enum class SourceSdk : uint8_t {
    Rec = 1,
    Route = 2,
    Fog = 3,
    Managed = 4,
};

enum class EnqueueStatus : uint8_t {
    Enqueued = 0,
    DroppedFull = 1,
    RateLimited = 2,
    Inactive = 3,
};

struct CanonicalLogKv {
    uint16_t key_id{0u};
    uint8_t type{0u};
    uint8_t sensitivity{0u};
    uint32_t reserved{0u};
    union {
        int64_t i64;
        uint64_t u64;
        double f64;
    } value{0};
};

// Layout-identical to tv_rec_log_record_t / tv_route_log_record_t / tv_fog_log_record_t (128 B).
struct CanonicalLogPayload {
    uint32_t struct_size{128u};
    uint16_t abi_version{1u};
    uint16_t dict_version{1u};
    uint16_t channel_id{0u};
    uint16_t event_id{0u};
    uint8_t level{0u};
    uint8_t kv_count{0u};
    uint16_t reserved{0u};
    int32_t status_code{0};
    uint32_t tid_hash{0u};
    uint64_t mono_ns{0u};
    CanonicalLogKv kvs[6]{};
};

static_assert(sizeof(CanonicalLogKv) == 16u, "CanonicalLogKv must be 16 bytes");
static_assert(sizeof(CanonicalLogPayload) == 128u, "CanonicalLogPayload must be 128 bytes");
static_assert(std::is_standard_layout_v<CanonicalLogPayload> &&
                  std::is_trivially_copyable_v<CanonicalLogPayload>,
              "CanonicalLogPayload must remain trivially copyable POD");

// INVARIANT (ADR-006 §4.1): 192 B = 3 * 64 B cache lines (64 B header with Vyukov seq + 128 B payload).
struct alignas(64) RingSlot {
    std::atomic<uint64_t> seq{0u};
    uint64_t reserved_u64{0u};
    uint32_t suppressed_count{0u};
    uint8_t source_sdk{0u};
    uint8_t flags{0u};
    uint16_t reserved_u16{0u};
    uint8_t header_pad[40]{};
    CanonicalLogPayload payload{};
};

static_assert(sizeof(RingSlot) == 192u, "RingSlot must be exactly 192 bytes (3 cache lines)");
static_assert(alignof(RingSlot) == 64u, "RingSlot must be 64-byte cache-line aligned");
static_assert(offsetof(RingSlot, payload) == 64u, "RingSlot payload must start at cache line 1");

struct DrainedRecord {
    uint64_t seq{0u};
    uint64_t dropped_count{0u};
    uint32_t suppressed_count{0u};
    SourceSdk source_sdk{SourceSdk::Managed};
    CanonicalLogPayload payload{};
};

struct FlightRecorderConfig {
    size_t capacity_slots{kReleaseDefaultSlots}; // Must be power-of-2 (>= 16)
    bool lazy_allocation{true};                  // Release: true (0 B until first emit), Debug: false
    bool start_drainer_thread{true};
    uint64_t rate_window_ns{kDefaultRateWindowNs};
    uint32_t rate_max_per_window{kDefaultRateMaxPerWindow};
    uint64_t warn_debounce_ns{kDefaultWarnDebounceNs};
    size_t max_retained_drained_records{kMaxDrainedQueueRecords};
    std::function<void(uint64_t pos)> test_after_claim_hook{};
};

struct FlightRecorderStats {
    uint64_t enqueued_count{0u};
    uint64_t drained_count{0u};
    uint64_t dropped_count{0u};
    uint64_t rate_suppressed_count{0u};
    uint64_t drainer_wakeups{0u};
    size_t configured_capacity_slots{0u};
    size_t active_capacity_slots{0u};
    size_t allocated_bytes{0u};
};

// Sleep-inclusive monotonic boot clock: CLOCK_BOOTTIME (Linux/Android) / mach_continuous_time (Apple).
uint64_t monotonic_boot_ns() noexcept;
uint32_t current_thread_id_hash() noexcept;

class FlightRecorder {
public:
    using DrainCallback = std::function<void(const DrainedRecord&)>;

    explicit FlightRecorder(FlightRecorderConfig config = FlightRecorderConfig{});
    ~FlightRecorder();

    FlightRecorder(const FlightRecorder&) = delete;
    FlightRecorder& operator=(const FlightRecorder&) = delete;

    // Optional callback invoked on single drainer thread for every drained record.
    void set_drain_callback(DrainCallback cb);

    // Wait-free / lock-free producer entry (zero mutexes, zero heap allocs on hot path, zero sync flush).
    EnqueueStatus enqueue(SourceSdk source, const CanonicalLogPayload& payload) noexcept;

    // Explicit lifecycle flush (background, ride start/finish, Diagnostic .zip export).
    bool flush(uint32_t timeout_ms = 2000u);

    // Synchronous drain helper for tests with start_drainer_thread=false.
    size_t drain_now();

    // Release memory-warning handler: shrinks to `target_slots` (power-of-2) or frees all RAM when 0.
    void on_memory_warning(size_t target_slots = 0u);

    // Pulls drained records stored in the bounded output queue (for JNI / managed consumers).
    std::vector<DrainedRecord> poll_drained(size_t max_records);

    // Phase 2 optional circular mmap WARN+ black box (ADR-006 §4.4).
    bool configure_blackbox(const BlackBoxConfig& config) noexcept;
    void disable_blackbox(bool mark_fallback = false) noexcept;
    BlackBoxStats blackbox_stats() const noexcept;
    std::vector<DrainedRecord> poll_recovered_blackbox(size_t max_records);

    FlightRecorderStats stats() const noexcept;

private:
    struct alignas(64) RateBucket {
        std::atomic<uint64_t> key{0u};
        std::atomic<uint64_t> state{0u}; // [63:24] window_id+1, [23:0] count_in_window
    };

    static size_t normalize_power_of_two(size_t n) noexcept;
    bool allow_rate_limited(
        SourceSdk source,
        uint16_t channel_id,
        uint16_t event_id,
        uint8_t level,
        uint64_t mono_ns,
        uint32_t& out_suppressed_rollover
    ) noexcept;
    bool try_lazy_allocate_nonblocking() noexcept;
    void allocate_ring_locked(size_t slots) noexcept;
    void free_ring_locked() noexcept;
    void signal_drainer_nonblocking() noexcept;
    void advance_drain_target(uint64_t target_pos) noexcept;
    void advance_flush_target(uint64_t target_pos) noexcept;
    void drainer_loop();
    size_t drain_available_locked();

    FlightRecorderConfig config_{};

    // Bit 0: kLiveBit (slots_ allocated and safe to access); Bits 1..63: active producer count.
    static constexpr uint64_t kLiveBit = 1ull;
    static constexpr uint64_t kRefStep = 2ull;
    alignas(64) std::atomic<uint64_t> ctrl_{0u};

    RingSlot* slots_{nullptr};
    size_t active_capacity_{0u};
    size_t capacity_mask_{0u};

    alignas(64) std::atomic<uint64_t> enqueue_pos_{0u};
    alignas(64) std::atomic<uint64_t> dequeue_pos_{0u};
    alignas(64) std::atomic<uint64_t> drain_target_pos_{0u};
    std::atomic<uint64_t> flush_target_pos_{0u};

    alignas(64) std::atomic<uint64_t> enqueued_count_{0u};
    std::atomic<uint64_t> drained_count_{0u};
    std::atomic<uint64_t> dropped_count_{0u};
    std::atomic<uint64_t> rate_suppressed_count_{0u};
    std::atomic<uint64_t> drainer_wakeups_{0u};
    std::atomic<size_t> configured_capacity_atomic_{0u};
    std::atomic<size_t> active_capacity_atomic_{0u};
    std::atomic<size_t> allocated_bytes_atomic_{0u};

    std::atomic<uint64_t> last_warn_wake_ns_{0u};
    std::atomic<bool> warn_deferred_{false};
    std::atomic<bool> wake_armed_{false};
    std::atomic<bool> shutting_down_{false};
    std::atomic<uint64_t> flush_request_gen_{0u};
    std::atomic<uint64_t> flush_completed_gen_{0u};
    std::atomic<uint64_t> ring_epoch_{0u};

    RateBucket rate_buckets_[kRateLimiterBuckets]{};

    int wake_pipe_rd_{-1};
    int wake_pipe_wr_{-1};

    mutable std::mutex lifecycle_mu_;
    std::condition_variable flush_cv_;
    std::thread drainer_thread_;

    mutable std::mutex output_mu_;
    DrainCallback drain_cb_;
    std::deque<DrainedRecord> drained_queue_;
    uint64_t next_drained_seq_{1u};

    std::unique_ptr<MmapWarnBlackBox> blackbox_;
};

// Process-wide singleton Flight Recorder wired to all 3 Layer-0 SDK sinks.
FlightRecorder& global_flight_recorder();

// One-time initialization of the global Flight Recorder + registration of all 3 L0 C11 log sinks.
bool init_global_flight_recorder(bool is_debug, int profile_code);

// Attach all 3 L0 C11 sinks (tv_rec_log_*, tv_route_log_*, tv_fog_log_*) to `recorder`.
bool attach_all_l0_sinks(FlightRecorder& recorder) noexcept;

} // namespace traverse::adapters::obs

#endif /* TV_FLIGHT_RECORDER_HPP */
