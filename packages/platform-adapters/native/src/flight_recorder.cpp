#include "tv_flight_recorder.hpp"
#include "tv_mmap_blackbox.hpp"

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cstring>
#include <fcntl.h>
#include <memory>
#include <new>
#include <poll.h>
#include <pthread.h>
#include <unistd.h>

#if defined(__APPLE__)
#include <mach/mach_time.h>
#elif defined(__linux__)
#include <sys/syscall.h>
#include <time.h>
#endif

static_assert(sizeof(tv_rec_log_record_t) == sizeof(traverse::adapters::obs::CanonicalLogPayload));
static_assert(sizeof(tv_route_log_record_t) == sizeof(traverse::adapters::obs::CanonicalLogPayload));
static_assert(sizeof(tv_fog_log_record_t) == sizeof(traverse::adapters::obs::CanonicalLogPayload));

namespace traverse::adapters::obs {

namespace {

template <typename SdkRecordT>
void forward_sdk_record(const SdkRecordT* rec, void* ctx, SourceSdk sdk) noexcept {
    if (rec == nullptr || ctx == nullptr || rec->struct_size != sizeof(SdkRecordT)) {
        return;
    }
    CanonicalLogPayload payload{};
    std::memcpy(&payload, rec, sizeof(CanonicalLogPayload));
    if (payload.mono_ns == 0ull) {
        payload.mono_ns = monotonic_boot_ns();
    }
    static_cast<FlightRecorder*>(ctx)->enqueue(sdk, payload);
}

void rec_sink_trampoline(const tv_rec_log_record_t* rec, void* ctx) {
    forward_sdk_record(rec, ctx, SourceSdk::Rec);
}

void route_sink_trampoline(const tv_route_log_record_t* rec, void* ctx) {
    forward_sdk_record(rec, ctx, SourceSdk::Route);
}

void fog_sink_trampoline(const tv_fog_log_record_t* rec, void* ctx) {
    forward_sdk_record(rec, ctx, SourceSdk::Fog);
}

void set_fd_nonblock_cloexec(int fd) noexcept {
    if (fd < 0) {
        return;
    }
    const int flags = ::fcntl(fd, F_GETFL, 0);
    if (flags >= 0) {
        (void)::fcntl(fd, F_SETFL, flags | O_NONBLOCK);
    }
    const int fd_flags = ::fcntl(fd, F_GETFD, 0);
    if (fd_flags >= 0) {
        (void)::fcntl(fd, F_SETFD, fd_flags | FD_CLOEXEC);
    }
}

uint64_t hash_rate_key(uint64_t key) noexcept {
    key ^= key >> 33u;
    key *= 0xff51afd7ed558ccdull;
    key ^= key >> 33u;
    key *= 0xc4ceb9fe1a85ec53ull;
    key ^= key >> 33u;
    return key;
}

} // namespace

uint64_t monotonic_boot_ns() noexcept {
#if defined(__APPLE__)
    static mach_timebase_info_data_t tb = []() noexcept {
        mach_timebase_info_data_t info{1u, 1u};
        (void)::mach_timebase_info(&info);
        if (info.denom == 0u) {
            info.numer = 1u;
            info.denom = 1u;
        }
        return info;
    }();
    // INVARIANT (ADR-006 §4.2): mach_continuous_time advances during sleep, matching CLOCK_BOOTTIME.
    const uint64_t ticks = ::mach_continuous_time();
    return static_cast<uint64_t>((static_cast<unsigned __int128>(ticks) * tb.numer) / tb.denom);
#elif defined(__linux__)
    struct timespec ts{};
    if (::clock_gettime(CLOCK_BOOTTIME, &ts) != 0) {
        (void)::clock_gettime(CLOCK_MONOTONIC, &ts);
    }
    return static_cast<uint64_t>(ts.tv_sec) * 1000000000ull + static_cast<uint64_t>(ts.tv_nsec);
#else
    return static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now().time_since_epoch())
            .count());
#endif
}

uint32_t current_thread_id_hash() noexcept {
    uint64_t raw_tid = 0u;
#if defined(__APPLE__)
    (void)::pthread_threadid_np(nullptr, &raw_tid);
#elif defined(__linux__)
    raw_tid = static_cast<uint64_t>(::syscall(SYS_gettid));
#else
    raw_tid = reinterpret_cast<uintptr_t>(::pthread_self());
#endif
    uint64_t x = raw_tid ^ 0x9e3779b97f4a7c15ull;
    x = (x ^ (x >> 30u)) * 0xbf58476d1ce4e5b9ull;
    x = (x ^ (x >> 27u)) * 0x94d049bb133111ebull;
    return static_cast<uint32_t>(x ^ (x >> 31u));
}

size_t FlightRecorder::normalize_power_of_two(size_t n) noexcept {
    if (n < 16u) {
        return 16u;
    }
    size_t p = 16u;
    while (p < n && p < (size_t{1u} << 20u)) {
        p <<= 1u;
    }
    return p;
}

FlightRecorder::FlightRecorder(FlightRecorderConfig config)
    : config_(config), blackbox_(std::make_unique<MmapWarnBlackBox>()) {
    config_.capacity_slots = normalize_power_of_two(config_.capacity_slots);
    configured_capacity_atomic_.store(config_.capacity_slots, std::memory_order_relaxed);
    if (config_.max_retained_drained_records == 0u) {
        config_.max_retained_drained_records = kMaxDrainedQueueRecords;
    }

    int fds[2] = {-1, -1};
    if (::pipe(fds) == 0) {
        wake_pipe_rd_ = fds[0];
        wake_pipe_wr_ = fds[1];
        set_fd_nonblock_cloexec(wake_pipe_rd_);
        set_fd_nonblock_cloexec(wake_pipe_wr_);
    }

    if (!config_.lazy_allocation) {
        std::lock_guard<std::mutex> lock(lifecycle_mu_);
        allocate_ring_locked(config_.capacity_slots);
    }

    if (config_.start_drainer_thread) {
        drainer_thread_ = std::thread([this]() { drainer_loop(); });
    }
}

FlightRecorder::~FlightRecorder() {
    shutting_down_.store(true, std::memory_order_release);
    {
        std::lock_guard<std::mutex> lock(lifecycle_mu_);
        flush_cv_.notify_all();
    }

    // Prevent any new producers from entering slots_ or signaling wake_pipe_wr_.
    ctrl_.fetch_and(~kLiveBit, std::memory_order_acq_rel);
    while ((ctrl_.load(std::memory_order_acquire) >> 1u) != 0u) {
        std::this_thread::yield();
    }

    if (drainer_thread_.joinable()) {
        if (wake_pipe_wr_ >= 0) {
            const uint8_t byte = 1u;
            (void)::write(wake_pipe_wr_, &byte, 1u);
        }
        drainer_thread_.join();
    }

    {
        std::lock_guard<std::mutex> lock(lifecycle_mu_);
        (void)drain_available_locked();
        free_ring_locked();
    }

    if (wake_pipe_wr_ >= 0) {
        ::close(wake_pipe_wr_);
        wake_pipe_wr_ = -1;
    }
    if (wake_pipe_rd_ >= 0) {
        ::close(wake_pipe_rd_);
        wake_pipe_rd_ = -1;
    }

    if (blackbox_) {
        blackbox_->close();
    }
}

void FlightRecorder::set_drain_callback(DrainCallback cb) {
    std::lock_guard<std::mutex> lock(output_mu_);
    drain_cb_ = std::move(cb);
}

void FlightRecorder::allocate_ring_locked(size_t slots) noexcept {
    if (slots_ != nullptr) {
        return;
    }
    const size_t cap = normalize_power_of_two(slots);
    void* raw = ::operator new(cap * sizeof(RingSlot), std::align_val_t{alignof(RingSlot)}, std::nothrow);
    if (raw == nullptr) {
        return;
    }
    auto* arr = static_cast<RingSlot*>(raw);
    for (size_t i = 0u; i < cap; ++i) {
        new (&arr[i]) RingSlot();
        arr[i].seq.store(static_cast<uint64_t>(i), std::memory_order_relaxed);
    }
    slots_ = arr;
    active_capacity_ = cap;
    capacity_mask_ = cap - 1u;
    enqueue_pos_.store(0u, std::memory_order_relaxed);
    dequeue_pos_.store(0u, std::memory_order_relaxed);
    drain_target_pos_.store(0u, std::memory_order_relaxed);
    flush_target_pos_.store(0u, std::memory_order_relaxed);
    ring_epoch_.fetch_add(1u, std::memory_order_release);
    active_capacity_atomic_.store(cap, std::memory_order_release);
    allocated_bytes_atomic_.store(cap * sizeof(RingSlot), std::memory_order_release);
    ctrl_.fetch_or(kLiveBit, std::memory_order_release);
}

void FlightRecorder::free_ring_locked() noexcept {
    if (slots_ == nullptr) {
        return;
    }
    const size_t cap = active_capacity_;
    for (size_t i = 0u; i < cap; ++i) {
        slots_[i].~RingSlot();
    }
    ::operator delete(slots_, std::align_val_t{alignof(RingSlot)});
    slots_ = nullptr;
    active_capacity_ = 0u;
    capacity_mask_ = 0u;
    active_capacity_atomic_.store(0u, std::memory_order_release);
    allocated_bytes_atomic_.store(0u, std::memory_order_release);
    drain_target_pos_.store(0u, std::memory_order_relaxed);
    flush_target_pos_.store(0u, std::memory_order_relaxed);
    ring_epoch_.fetch_add(1u, std::memory_order_release);
}

bool FlightRecorder::try_lazy_allocate_nonblocking() noexcept {
    if (shutting_down_.load(std::memory_order_acquire)) {
        return false;
    }
    std::unique_lock<std::mutex> lock(lifecycle_mu_, std::try_to_lock);
    if (!lock.owns_lock()) {
        return false;
    }
    if (shutting_down_.load(std::memory_order_acquire)) {
        return false;
    }
    if ((ctrl_.load(std::memory_order_relaxed) & kLiveBit) == 0u) {
        allocate_ring_locked(configured_capacity_atomic_.load(std::memory_order_relaxed));
    }
    return (ctrl_.load(std::memory_order_acquire) & kLiveBit) != 0u;
}

bool FlightRecorder::allow_rate_limited(
    SourceSdk source,
    uint16_t channel_id,
    uint16_t event_id,
    uint8_t level,
    uint64_t mono_ns,
    uint32_t& out_suppressed_rollover
) noexcept {
    out_suppressed_rollover = 0u;
    // INVARIANT (ADR-006 §4.3): FATAL is strictly exempt from producer-side rate limiting.
    if (level >= 5u || config_.rate_window_ns == 0u || config_.rate_max_per_window == 0u) {
        return true;
    }

    const uint64_t key =
        (static_cast<uint64_t>(source) << 32u) |
        (static_cast<uint64_t>(channel_id) << 16u) |
        static_cast<uint64_t>(event_id) |
        (1ull << 48u);

    const size_t start = static_cast<size_t>(hash_rate_key(key)) & (kRateLimiterBuckets - 1u);
    RateBucket* bucket = nullptr;
    for (size_t probe = 0u; probe < 8u; ++probe) {
        RateBucket& candidate = rate_buckets_[(start + probe) & (kRateLimiterBuckets - 1u)];
        uint64_t existing = candidate.key.load(std::memory_order_relaxed);
        if (existing == key) {
            bucket = &candidate;
            break;
        }
        if (existing == 0u) {
            if (candidate.key.compare_exchange_strong(
                    existing, key, std::memory_order_acq_rel, std::memory_order_relaxed)) {
                bucket = &candidate;
                break;
            }
            if (existing == key) {
                bucket = &candidate;
                break;
            }
        }
    }
    if (bucket == nullptr) {
        bucket = &rate_buckets_[start];
    }

    const uint64_t win_raw = (mono_ns / config_.rate_window_ns) + 1ull;
    const uint64_t cur_win = win_raw & ((1ull << 40u) - 1ull);
    constexpr uint32_t kMaxCountField = 0xFFFFFFu;

    uint64_t old_state = bucket->state.load(std::memory_order_relaxed);
    for (uint32_t attempt = 0u; attempt < 64u; ++attempt) {
        const uint64_t old_win = old_state >> 24u;
        const uint32_t old_cnt = static_cast<uint32_t>(old_state & kMaxCountField);
        if (old_win == cur_win) {
            const uint32_t next_cnt = (old_cnt < kMaxCountField) ? (old_cnt + 1u) : kMaxCountField;
            const uint64_t next_state = (cur_win << 24u) | static_cast<uint64_t>(next_cnt);
            if (bucket->state.compare_exchange_weak(
                    old_state, next_state, std::memory_order_acq_rel, std::memory_order_relaxed)) {
                return old_cnt < config_.rate_max_per_window;
            }
        } else {
            const uint64_t next_state = (cur_win << 24u) | 1ull;
            if (bucket->state.compare_exchange_weak(
                    old_state, next_state, std::memory_order_acq_rel, std::memory_order_relaxed)) {
                if (old_state != 0u && old_cnt > config_.rate_max_per_window) {
                    out_suppressed_rollover = old_cnt - config_.rate_max_per_window;
                }
                return true;
            }
        }
    }
    return true;
}

void FlightRecorder::advance_drain_target(uint64_t target_pos) noexcept {
    uint64_t cur = drain_target_pos_.load(std::memory_order_relaxed);
    while (cur < target_pos &&
           !drain_target_pos_.compare_exchange_weak(
               cur, target_pos, std::memory_order_seq_cst, std::memory_order_relaxed)) {
    }
}

void FlightRecorder::advance_flush_target(uint64_t target_pos) noexcept {
    uint64_t cur = flush_target_pos_.load(std::memory_order_relaxed);
    while (cur < target_pos &&
           !flush_target_pos_.compare_exchange_weak(
               cur, target_pos, std::memory_order_seq_cst, std::memory_order_relaxed)) {
    }
}

void FlightRecorder::signal_drainer_nonblocking() noexcept {
    if (wake_pipe_wr_ < 0) {
        return;
    }
    if (!wake_armed_.exchange(true, std::memory_order_acq_rel)) {
        const uint8_t byte = 1u;
        (void)::write(wake_pipe_wr_, &byte, 1u);
    }
}

EnqueueStatus FlightRecorder::enqueue(SourceSdk source, const CanonicalLogPayload& input_payload) noexcept {
    if (shutting_down_.load(std::memory_order_acquire)) {
        return EnqueueStatus::Inactive;
    }

    CanonicalLogPayload payload = input_payload;
    if (payload.mono_ns == 0ull) {
        payload.mono_ns = monotonic_boot_ns();
    }

    uint32_t suppressed_rollover = 0u;
    if (!allow_rate_limited(
            source, payload.channel_id, payload.event_id, payload.level, payload.mono_ns, suppressed_rollover)) {
        rate_suppressed_count_.fetch_add(1u, std::memory_order_relaxed);
        return EnqueueStatus::RateLimited;
    }

    // INVARIANT: ADR-006 §4.4 — mirror WARN/ERROR/FATAL into lock-free circular mmap black box (0 msync/fsync/mutexes/heap).
    if (payload.level >= 3u && payload.level <= 5u && blackbox_) {
        (void)blackbox_->record_warn_plus(source, payload, suppressed_rollover);
    }

    if ((ctrl_.load(std::memory_order_relaxed) & kLiveBit) == 0u) {
        if (!try_lazy_allocate_nonblocking()) {
            dropped_count_.fetch_add(1u, std::memory_order_relaxed);
            return EnqueueStatus::DroppedFull;
        }
    }

    const uint64_t prev_ctrl = ctrl_.fetch_add(kRefStep, std::memory_order_acquire);
    if ((prev_ctrl & kLiveBit) == 0u) {
        ctrl_.fetch_sub(kRefStep, std::memory_order_release);
        dropped_count_.fetch_add(1u, std::memory_order_relaxed);
        return EnqueueStatus::DroppedFull;
    }

    // INVARIANT (ADR-006 §4.1): Vyukov bounded MPSC — zero locks, drop-and-count when full even on FATAL.
    RingSlot* const ring = slots_;
    const uint64_t mask = static_cast<uint64_t>(capacity_mask_);
    const uint64_t cap = static_cast<uint64_t>(active_capacity_);
    uint64_t pos = enqueue_pos_.load(std::memory_order_relaxed);
    bool claimed = false;

    for (uint32_t attempt = 0u; attempt < 1024u; ++attempt) {
        RingSlot& slot = ring[pos & mask];
        const uint64_t seq = slot.seq.load(std::memory_order_acquire);
        const int64_t diff = static_cast<int64_t>(seq) - static_cast<int64_t>(pos);
        if (diff == 0) {
            if (enqueue_pos_.compare_exchange_weak(
                    pos, pos + 1u, std::memory_order_relaxed, std::memory_order_relaxed)) {
                if (config_.test_after_claim_hook) [[unlikely]] {
                    config_.test_after_claim_hook(pos);
                }
                slot.source_sdk = static_cast<uint8_t>(source);
                slot.flags = 0u;
                slot.suppressed_count = suppressed_rollover;
                slot.payload = payload;
                // INVARIANT: seq_cst store pairs with drain_target_pos_ seq_cst load so a delayed
                // producer completing an earlier slot always re-wakes the drainer for pending WARN+/watermark drains.
                slot.seq.store(pos + 1u, std::memory_order_seq_cst);
                claimed = true;
                break;
            }
        } else if (diff < 0) {
            break;
        } else {
            pos = enqueue_pos_.load(std::memory_order_relaxed);
        }
    }

    if (claimed) {
        enqueued_count_.fetch_add(1u, std::memory_order_relaxed);
        const uint64_t deq = dequeue_pos_.load(std::memory_order_relaxed);
        const uint64_t fill = (pos + 1u > deq) ? (pos + 1u - deq) : 0u;
        const bool watermark_hit = (fill * 4u >= cap * 3u);
        const bool pending_drain_covers_slot =
            (pos < drain_target_pos_.load(std::memory_order_seq_cst));
        if (watermark_hit) {
            advance_drain_target(pos + 1u);
            signal_drainer_nonblocking();
        } else if (pending_drain_covers_slot) {
            if (payload.level >= 3u) {
                advance_drain_target(pos + 1u);
            }
            signal_drainer_nonblocking();
        } else if (payload.level >= 3u) {
            advance_drain_target(pos + 1u);
            const uint64_t now_ns = payload.mono_ns;
            uint64_t prev_warn = last_warn_wake_ns_.load(std::memory_order_relaxed);
            if (prev_warn == 0ull || now_ns >= prev_warn + config_.warn_debounce_ns) {
                if (last_warn_wake_ns_.compare_exchange_strong(
                        prev_warn, now_ns, std::memory_order_acq_rel, std::memory_order_relaxed)) {
                    signal_drainer_nonblocking();
                } else if (!warn_deferred_.exchange(true, std::memory_order_acq_rel)) {
                    signal_drainer_nonblocking();
                }
            } else if (!warn_deferred_.exchange(true, std::memory_order_acq_rel)) {
                signal_drainer_nonblocking();
            }
        }
        ctrl_.fetch_sub(kRefStep, std::memory_order_release);
        return EnqueueStatus::Enqueued;
    }

    dropped_count_.fetch_add(1u, std::memory_order_relaxed);
    advance_drain_target(enqueue_pos_.load(std::memory_order_relaxed));
    signal_drainer_nonblocking();
    ctrl_.fetch_sub(kRefStep, std::memory_order_release);
    return EnqueueStatus::DroppedFull;
}

size_t FlightRecorder::drain_available_locked() {
    if (slots_ == nullptr || active_capacity_ == 0u) {
        return 0u;
    }
    RingSlot* const ring = slots_;
    const uint64_t mask = static_cast<uint64_t>(capacity_mask_);
    const uint64_t cap = static_cast<uint64_t>(active_capacity_);
    uint64_t pos = dequeue_pos_.load(std::memory_order_relaxed);
    size_t count = 0u;

    for (;;) {
        RingSlot& slot = ring[pos & mask];
        const uint64_t seq = slot.seq.load(std::memory_order_acquire);
        if (seq != pos + 1u) {
            break;
        }
        DrainedRecord rec{};
        rec.dropped_count = dropped_count_.load(std::memory_order_relaxed);
        rec.suppressed_count = slot.suppressed_count;
        rec.source_sdk = static_cast<SourceSdk>(slot.source_sdk);
        rec.payload = slot.payload;

        slot.seq.store(pos + cap, std::memory_order_release);
        ++pos;
        dequeue_pos_.store(pos, std::memory_order_release);
        ++count;

        DrainCallback cb_copy;
        {
            std::lock_guard<std::mutex> out_lock(output_mu_);
            rec.seq = next_drained_seq_++;
            if (drained_queue_.size() >= config_.max_retained_drained_records) {
                drained_queue_.pop_front();
            }
            drained_queue_.push_back(rec);
            cb_copy = drain_cb_;
        }
        if (cb_copy) {
            cb_copy(rec);
        }
    }

    if (count > 0u) {
        drained_count_.fetch_add(count, std::memory_order_relaxed);
    }
    return count;
}

void FlightRecorder::drainer_loop() {
    uint8_t scratch[64];
    int next_poll_timeout_ms = -1; // INVARIANT (ADR-006 §4.3): -1 = infinite sleep (0 idle timers).

    while (!shutting_down_.load(std::memory_order_acquire)) {
        if (wake_pipe_rd_ >= 0) {
            struct pollfd pfd{};
            pfd.fd = wake_pipe_rd_;
            pfd.events = POLLIN;
            const int rc = ::poll(&pfd, 1u, next_poll_timeout_ms);
            if (rc < 0 && errno == EINTR) {
                continue;
            }
            // INVARIANT: drain pipe BEFORE clearing wake_armed_ so no producer byte is swallowed while wake_armed_ stays true.
            while (::read(wake_pipe_rd_, scratch, sizeof(scratch)) > 0) {
            }
            wake_armed_.store(false, std::memory_order_seq_cst);
        } else {
            break;
        }

        drainer_wakeups_.fetch_add(1u, std::memory_order_relaxed);

        const uint64_t req_gen = flush_request_gen_.load(std::memory_order_acquire);
        const uint64_t done_gen = flush_completed_gen_.load(std::memory_order_relaxed);
        const bool explicit_flush = (req_gen > done_gen);
        const bool flush_pending =
            explicit_flush ||
            (dequeue_pos_.load(std::memory_order_relaxed) < flush_target_pos_.load(std::memory_order_acquire));
        const bool shutting = shutting_down_.load(std::memory_order_acquire);

        bool defer_drain = false;
        next_poll_timeout_ms = -1;

        if (!flush_pending && !shutting && warn_deferred_.load(std::memory_order_acquire)) {
            const uint64_t now_ns = monotonic_boot_ns();
            const uint64_t last_ns = last_warn_wake_ns_.load(std::memory_order_relaxed);
            const uint64_t cap = active_capacity_atomic_.load(std::memory_order_relaxed);
            const uint64_t enq = enqueue_pos_.load(std::memory_order_relaxed);
            const uint64_t deq = dequeue_pos_.load(std::memory_order_relaxed);
            const uint64_t fill = (enq > deq) ? (enq - deq) : 0u;
            const bool watermark_hit = (cap > 0u) && (fill * 4u >= cap * 3u);

            if (!watermark_hit && now_ns < last_ns + config_.warn_debounce_ns) {
                const uint64_t rem_ns = (last_ns + config_.warn_debounce_ns) - now_ns;
                next_poll_timeout_ms = static_cast<int>(std::max<uint64_t>(1ull, (rem_ns + 999999ull) / 1000000ull));
                defer_drain = true;
            } else {
                warn_deferred_.store(false, std::memory_order_release);
                last_warn_wake_ns_.store(now_ns, std::memory_order_release);
            }
        }

        if (!defer_drain) {
            std::lock_guard<std::mutex> lock(lifecycle_mu_);
            size_t drained = drain_available_locked();
            const uint64_t enq_now = enqueue_pos_.load(std::memory_order_acquire);
            if (dequeue_pos_.load(std::memory_order_relaxed) < enq_now) {
                // Gap caused by an in-flight earlier slot: record target and re-check once to close Dekker window.
                advance_drain_target(enq_now);
                drained += drain_available_locked();
            }
            if (explicit_flush) {
                flush_completed_gen_.store(req_gen, std::memory_order_release);
            }
            if (explicit_flush || drained > 0u) {
                flush_cv_.notify_all();
            }
        }

        if (flush_request_gen_.load(std::memory_order_acquire) >
            flush_completed_gen_.load(std::memory_order_relaxed)) {
            next_poll_timeout_ms = 0;
        }
    }
}

size_t FlightRecorder::drain_now() {
    std::lock_guard<std::mutex> lock(lifecycle_mu_);
    return drain_available_locked();
}

bool FlightRecorder::flush(uint32_t timeout_ms) {
    if (!drainer_thread_.joinable()) {
        const uint64_t target_pos = enqueue_pos_.load(std::memory_order_acquire);
        (void)drain_now();
        return dequeue_pos_.load(std::memory_order_acquire) >= target_pos;
    }
    const uint64_t start_epoch = ring_epoch_.load(std::memory_order_acquire);
    const uint64_t target_pos = enqueue_pos_.load(std::memory_order_acquire);
    const uint64_t target_gen = flush_request_gen_.fetch_add(1u, std::memory_order_seq_cst) + 1u;
    advance_flush_target(target_pos);
    advance_drain_target(target_pos);
    if (wake_pipe_wr_ >= 0) {
        const uint8_t byte = 1u;
        (void)::write(wake_pipe_wr_, &byte, 1u);
    }
    std::unique_lock<std::mutex> lock(lifecycle_mu_);
    const bool woke = flush_cv_.wait_for(
        lock,
        std::chrono::milliseconds(timeout_ms),
        [this, start_epoch, target_pos, target_gen]() {
            if (shutting_down_.load(std::memory_order_acquire)) {
                return true;
            }
            if (ring_epoch_.load(std::memory_order_acquire) != start_epoch) {
                return true;
            }
            return flush_completed_gen_.load(std::memory_order_acquire) >= target_gen &&
                   dequeue_pos_.load(std::memory_order_acquire) >= target_pos;
        });
    if (!woke) {
        return false;
    }
    if (ring_epoch_.load(std::memory_order_acquire) != start_epoch) {
        return true;
    }
    return flush_completed_gen_.load(std::memory_order_acquire) >= target_gen &&
           dequeue_pos_.load(std::memory_order_acquire) >= target_pos;
}

void FlightRecorder::on_memory_warning(size_t target_slots) {
    std::lock_guard<std::mutex> lock(lifecycle_mu_);
    ctrl_.fetch_and(~kLiveBit, std::memory_order_acq_rel);
    while ((ctrl_.load(std::memory_order_acquire) >> 1u) != 0u) {
        std::this_thread::yield();
    }
    (void)drain_available_locked();
    free_ring_locked();
    if (target_slots > 0u) {
        const size_t normalized = normalize_power_of_two(target_slots);
        configured_capacity_atomic_.store(normalized, std::memory_order_release);
        allocate_ring_locked(normalized);
    }
    flush_cv_.notify_all();
}

std::vector<DrainedRecord> FlightRecorder::poll_drained(size_t max_records) {
    std::vector<DrainedRecord> out;
    std::lock_guard<std::mutex> lock(output_mu_);
    const size_t n = std::min(max_records, drained_queue_.size());
    out.reserve(n);
    for (size_t i = 0u; i < n; ++i) {
        out.push_back(drained_queue_.front());
        drained_queue_.pop_front();
    }
    return out;
}

bool FlightRecorder::configure_blackbox(const BlackBoxConfig& config) noexcept {
    return blackbox_ ? blackbox_->open(config) : false;
}

void FlightRecorder::disable_blackbox(bool mark_fallback) noexcept {
    if (blackbox_) {
        blackbox_->close(mark_fallback);
    }
}

BlackBoxStats FlightRecorder::blackbox_stats() const noexcept {
    return blackbox_ ? blackbox_->stats() : BlackBoxStats{};
}

std::vector<DrainedRecord> FlightRecorder::poll_recovered_blackbox(size_t max_records) {
    return blackbox_ ? blackbox_->poll_recovered_records(max_records) : std::vector<DrainedRecord>{};
}

FlightRecorderStats FlightRecorder::stats() const noexcept {
    FlightRecorderStats s{};
    s.enqueued_count = enqueued_count_.load(std::memory_order_relaxed);
    s.drained_count = drained_count_.load(std::memory_order_relaxed);
    s.dropped_count = dropped_count_.load(std::memory_order_relaxed);
    s.rate_suppressed_count = rate_suppressed_count_.load(std::memory_order_relaxed);
    s.drainer_wakeups = drainer_wakeups_.load(std::memory_order_relaxed);
    s.configured_capacity_slots = configured_capacity_atomic_.load(std::memory_order_acquire);
    s.active_capacity_slots = active_capacity_atomic_.load(std::memory_order_acquire);
    s.allocated_bytes = allocated_bytes_atomic_.load(std::memory_order_acquire);
    return s;
}

namespace {

std::mutex g_global_init_mu;
std::unique_ptr<FlightRecorder> g_global_recorder;
bool g_l0_sinks_attached = false;

} // namespace

FlightRecorder& global_flight_recorder() {
    std::lock_guard<std::mutex> lock(g_global_init_mu);
    if (!g_global_recorder) {
        FlightRecorderConfig cfg{};
#if defined(NDEBUG)
        cfg.capacity_slots = kReleaseDefaultSlots;
        cfg.lazy_allocation = true;
#else
        cfg.capacity_slots = kDebugDefaultSlots;
        cfg.lazy_allocation = false;
#endif
        g_global_recorder = std::make_unique<FlightRecorder>(cfg);
    }
    return *g_global_recorder;
}

bool attach_all_l0_sinks(FlightRecorder& recorder) noexcept {
    const tv_rec_status_t r1 = tv_rec_log_register_sink(&rec_sink_trampoline, &recorder);
    const tv_route_status_t r2 = tv_route_log_register_sink(&route_sink_trampoline, &recorder);
    const tv_fog_status_t r3 = tv_fog_log_register_sink(&fog_sink_trampoline, &recorder);
    return (r1 == TV_REC_OK) && (r2 == TV_ROUTE_OK) && (r3 == TV_FOG_OK);
}

bool init_global_flight_recorder(bool is_debug, int profile_code) {
    std::lock_guard<std::mutex> lock(g_global_init_mu);
    if (!g_global_recorder) {
        FlightRecorderConfig cfg{};
        cfg.capacity_slots = is_debug ? kDebugDefaultSlots : kReleaseDefaultSlots;
        cfg.lazy_allocation = !is_debug;
        g_global_recorder = std::make_unique<FlightRecorder>(cfg);
    }
    const auto route_profile = (profile_code == 2)
        ? TV_ROUTE_PROFILE_DEBUG
        : (profile_code == 1 ? TV_ROUTE_PROFILE_BETA_DIAGNOSTIC : TV_ROUTE_PROFILE_RELEASE);
    const auto fog_profile = (profile_code == 2)
        ? TV_FOG_PROFILE_DEBUG
        : (profile_code == 1 ? TV_FOG_PROFILE_BETA_DIAGNOSTIC : TV_FOG_PROFILE_RELEASE);
    tv_route_log_set_runtime_profile(route_profile);
    tv_fog_log_set_runtime_profile(fog_profile);

    if (!g_l0_sinks_attached) {
        g_l0_sinks_attached = attach_all_l0_sinks(*g_global_recorder);
    }
    return g_l0_sinks_attached;
}

} // namespace traverse::adapters::obs
