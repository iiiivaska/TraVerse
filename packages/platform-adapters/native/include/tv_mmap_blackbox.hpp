#ifndef TV_MMAP_BLACKBOX_HPP
#define TV_MMAP_BLACKBOX_HPP

#include "tv_flight_recorder.hpp"

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <deque>
#include <memory>
#include <mutex>
#include <string>
#include <type_traits>
#include <vector>

namespace traverse::adapters::obs {

inline constexpr uint64_t kBlackBoxFileMagic = 0x54564242584D4D31ull; // "TVBBXMM1"
inline constexpr uint32_t kBlackBoxFormatVersion = 1u;
inline constexpr uint32_t kBlackBoxSlotMagic = 0x5456534Cu; // "TVSL"
inline constexpr size_t kBlackBoxHeaderBytes = 4096u;
inline constexpr size_t kBlackBoxSlotBytes = 256u;
// INVARIANT: ADR-006 §4.4 — production circular mmap WARN+ black box is strictly 1-2 MiB (4096-8192 * 256 B).
inline constexpr size_t kBlackBoxMinSlotsProd = 4096u;
inline constexpr size_t kBlackBoxMaxSlotsProd = 8192u;
inline constexpr size_t kBlackBoxDefaultSlots = kBlackBoxMinSlotsProd;
inline constexpr size_t kBlackBoxMinSlotsTest = 8u;
// INVARIANT: ADR-002 §2.3 & ADR-006 §4.4 — 150 MiB WAL safety reserve and <= 20 MiB total diagnostic disk cap.
inline constexpr uint64_t kBlackBoxWalReserveBytes = 150ull * 1024ull * 1024ull;
inline constexpr uint64_t kBlackBoxDiagnosticCapBytes = 20ull * 1024ull * 1024ull;

struct BlackBoxHeader {
    uint64_t magic{0u};
    uint32_t format_version{0u};
    uint32_t slot_size{0u};
    uint32_t slot_count{0u};
    uint32_t header_crc32c{0u};
    uint64_t session_gen{0u};
    uint64_t created_mono_ns{0u};
    uint8_t reserved[kBlackBoxHeaderBytes - 40u]{};
};

static_assert(sizeof(BlackBoxHeader) == kBlackBoxHeaderBytes, "BlackBoxHeader must be exactly 4096 bytes");
static_assert(std::is_standard_layout_v<BlackBoxHeader> && std::is_trivially_copyable_v<BlackBoxHeader>,
              "BlackBoxHeader must be trivially copyable POD");

struct alignas(64) BlackBoxSlot {
    uint32_t slot_magic{0u};
    uint32_t crc32c{0u};
    uint64_t generation_seq{0u};
    uint64_t session_gen{0u};
    uint32_t suppressed_count{0u};
    uint8_t source_sdk{0u};
    uint8_t flags{0u};
    uint16_t reserved_u16{0u};
    uint8_t reserved_hdr[32]{};
    CanonicalLogPayload payload{};
    uint8_t reserved_tail[64]{};
};

static_assert(sizeof(BlackBoxSlot) == kBlackBoxSlotBytes, "BlackBoxSlot must be exactly 256 bytes");
static_assert(alignof(BlackBoxSlot) == 64u, "BlackBoxSlot must be 64-byte aligned");
static_assert(offsetof(BlackBoxSlot, generation_seq) == 8u, "BlackBoxSlot generation_seq must start at offset 8");
static_assert(offsetof(BlackBoxSlot, session_gen) == 16u, "BlackBoxSlot session_gen must start at offset 16");
static_assert(offsetof(BlackBoxSlot, payload) == 64u, "BlackBoxSlot payload must start at offset 64");
static_assert(std::is_standard_layout_v<BlackBoxSlot> && std::is_trivially_copyable_v<BlackBoxSlot>,
              "BlackBoxSlot must be trivially copyable POD");

struct BlackBoxConfig {
    std::string file_path{};
    size_t slot_count{kBlackBoxDefaultSlots};
    bool allow_small_size_for_tests{false};
    uint64_t wal_reserve_bytes{kBlackBoxWalReserveBytes};
    uint64_t max_diagnostic_disk_bytes{kBlackBoxDiagnosticCapBytes};
    uint64_t test_free_space_override_bytes{UINT64_MAX};
};

struct BlackBoxStats {
    bool active{false};
    bool fallback_to_ram{false};
    uint64_t written_slots{0u};
    uint64_t dropped_slots{0u};
    uint64_t recovered_count{0u};
    uint64_t corrupt_slots_skipped{0u};
    uint64_t session_gen{0u};
    size_t file_size_bytes{0u};
    size_t slot_count{0u};
};

uint32_t crc32c_compute(const void* data, size_t len) noexcept;
uint32_t blackbox_header_crc32c(const BlackBoxHeader& header) noexcept;
uint32_t blackbox_slot_crc32c(const BlackBoxSlot& slot) noexcept;

class MmapWarnBlackBox {
public:
    MmapWarnBlackBox() = default;
    ~MmapWarnBlackBox();

    MmapWarnBlackBox(const MmapWarnBlackBox&) = delete;
    MmapWarnBlackBox& operator=(const MmapWarnBlackBox&) = delete;

    // Cold-launch open: recovers CRC32C-valid prior slots first, then preallocates + zero-fills + fsyncs before mmap.
    bool open(const BlackBoxConfig& config) noexcept;

    void close(bool mark_fallback = false) noexcept;

    // INVARIANT: ADR-006 §4.4 — hot-path WARN+ only; 0 msync, 0 fsync, 0 write, 0 mutexes, 0 heap allocs even on FATAL.
    bool record_warn_plus(SourceSdk source, const CanonicalLogPayload& payload, uint32_t suppressed_count = 0u) noexcept;

    std::vector<DrainedRecord> take_recovered_records();
    std::vector<DrainedRecord> poll_recovered_records(size_t max_records);

    BlackBoxStats stats() const noexcept;

    static bool is_valid_slot_count(size_t slot_count, bool allow_small_for_tests) noexcept;

private:
    void unmap_locked() noexcept;
    void recover_existing_file(
        const std::string& path,
        uint64_t& out_prev_session_gen,
        uint64_t& out_corrupt_skipped,
        std::vector<DrainedRecord>& out_recovered
    ) noexcept;

    static constexpr uint64_t kLiveBit = 1ull;
    static constexpr uint64_t kRefStep = 2ull;

    alignas(64) std::atomic<uint64_t> ctrl_{0u};
    alignas(64) std::atomic<uint64_t> write_cursor_{0u};
    alignas(64) std::atomic<uint64_t> next_gen_seq_{0u};

    void* mapped_base_{nullptr};
    size_t mapped_size_{0u};
    BlackBoxSlot* slots_{nullptr};
    size_t slot_count_{0u};
    size_t slot_mask_{0u};
    uint64_t session_gen_{0u};
    std::unique_ptr<std::atomic<uint8_t>[]> slot_in_use_{};

    std::atomic<bool> active_atomic_{false};
    std::atomic<bool> fallback_to_ram_atomic_{false};
    std::atomic<uint64_t> written_slots_{0u};
    std::atomic<uint64_t> dropped_slots_{0u};
    std::atomic<uint64_t> recovered_count_atomic_{0u};
    std::atomic<uint64_t> corrupt_slots_skipped_atomic_{0u};
    std::atomic<uint64_t> session_gen_atomic_{0u};
    std::atomic<size_t> file_size_bytes_atomic_{0u};
    std::atomic<size_t> slot_count_atomic_{0u};

    mutable std::mutex lifecycle_mu_;
    std::deque<DrainedRecord> recovered_records_;
};

} // namespace traverse::adapters::obs

#endif /* TV_MMAP_BLACKBOX_HPP */
