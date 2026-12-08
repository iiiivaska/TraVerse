#include "tv_mmap_blackbox.hpp"

#include <algorithm>
#include <array>
#include <cerrno>
#include <cstring>
#include <fcntl.h>
#include <filesystem>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <thread>
#include <unistd.h>

namespace traverse::adapters::obs {

namespace {

constexpr uint32_t kCrc32cPolyReflected = 0x82F63B78u;

constexpr std::array<uint32_t, 256u> make_crc32c_table() noexcept {
    std::array<uint32_t, 256u> table{};
    for (uint32_t i = 0u; i < 256u; ++i) {
        uint32_t c = i;
        for (int bit = 0; bit < 8; ++bit) {
            c = (c & 1u) ? (kCrc32cPolyReflected ^ (c >> 1u)) : (c >> 1u);
        }
        table[i] = c;
    }
    return table;
}

constexpr std::array<uint32_t, 256u> kCrc32cTable = make_crc32c_table();

bool pread_all(int fd, void* buf, size_t len, off_t offset) noexcept {
    auto* dst = static_cast<uint8_t*>(buf);
    size_t done = 0u;
    while (done < len) {
        const ssize_t n = ::pread(fd, dst + done, len - done, offset + static_cast<off_t>(done));
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            return false;
        }
        if (n == 0) {
            return false;
        }
        done += static_cast<size_t>(n);
    }
    return true;
}

bool pwrite_all(int fd, const void* buf, size_t len, off_t offset) noexcept {
    const auto* src = static_cast<const uint8_t*>(buf);
    size_t done = 0u;
    while (done < len) {
        const ssize_t n = ::pwrite(fd, src + done, len - done, offset + static_cast<off_t>(done));
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            return false;
        }
        if (n == 0) {
            return false;
        }
        done += static_cast<size_t>(n);
    }
    return true;
}

bool fsync_retry(int fd) noexcept {
    for (;;) {
        if (::fsync(fd) == 0) {
            return true;
        }
        if (errno == EINTR) {
            continue;
        }
        return false;
    }
}

bool is_all_zero(const void* data, size_t len) noexcept {
    const auto* bytes = static_cast<const uint8_t*>(data);
    uint8_t acc = 0u;
    for (size_t i = 0u; i < len; ++i) {
        acc |= bytes[i];
    }
    return acc == 0u;
}

void split_parent_and_base(const std::string& path, std::string& out_dir, std::string& out_base) {
    const size_t slash = path.find_last_of('/');
    if (slash == std::string::npos) {
        out_dir = ".";
        out_base = path;
    } else if (slash == 0u) {
        out_dir = "/";
        out_base = path.substr(1u);
    } else {
        out_dir = path.substr(0u, slash);
        out_base = path.substr(slash + 1u);
    }
}

bool query_available_bytes(const std::string& dir_path, uint64_t& out_avail) noexcept {
    struct statvfs st{};
    if (::statvfs(dir_path.c_str(), &st) != 0) {
        return false;
    }
    const uint64_t block_size = (st.f_frsize > 0u) ? static_cast<uint64_t>(st.f_frsize)
                                                    : static_cast<uint64_t>(st.f_bsize);
    const unsigned __int128 prod = static_cast<unsigned __int128>(st.f_bavail) * block_size;
    out_avail = (prod > static_cast<unsigned __int128>(UINT64_MAX))
                    ? UINT64_MAX
                    : static_cast<uint64_t>(prod);
    return true;
}

bool compute_other_diagnostic_bytes(
    const std::string& dir_path,
    const std::string& exclude_basename,
    uint64_t& out_total
) noexcept {
    out_total = 0u;
    try {
        std::error_code ec;
        std::filesystem::directory_iterator it(dir_path, ec);
        if (ec) {
            return false;
        }
        for (const auto& entry : it) {
            const std::string name = entry.path().filename().string();
            if (exclude_basename == name) {
                continue;
            }
            struct stat st{};
            if (::lstat(entry.path().c_str(), &st) == 0 && S_ISREG(st.st_mode) && st.st_size > 0) {
                const uint64_t sz = static_cast<uint64_t>(st.st_size);
                if (UINT64_MAX - out_total < sz) {
                    out_total = UINT64_MAX;
                } else {
                    out_total += sz;
                }
            }
        }
        return true;
    } catch (...) {
        return false;
    }
}

bool preallocate_and_zero_fill(int fd, size_t total_size) noexcept {
    if (::ftruncate(fd, 0) != 0) {
        return false;
    }

    // INVARIANT: ADR-006 §4.4 — physical preallocation + explicit zero-fill + fsync before mmap prevents SIGBUS on ENOSPC.
#if defined(__APPLE__)
    fstore_t store{};
    store.fst_flags = F_ALLOCATECONTIG;
    store.fst_posmode = F_PEOFPOSMODE;
    store.fst_offset = 0;
    store.fst_length = static_cast<off_t>(total_size);
    if (::fcntl(fd, F_PREALLOCATE, &store) == -1) {
        store.fst_flags = F_ALLOCATEALL;
        if (::fcntl(fd, F_PREALLOCATE, &store) == -1 && errno == ENOSPC) {
            return false;
        }
    }
    if (::ftruncate(fd, static_cast<off_t>(total_size)) != 0) {
        return false;
    }
#elif defined(__linux__)
    const int falloc_rc = ::posix_fallocate(fd, 0, static_cast<off_t>(total_size));
    if (falloc_rc != 0) {
        if (falloc_rc != EOPNOTSUPP && falloc_rc != EINVAL && falloc_rc != ENOSYS) {
            return false;
        }
        if (::ftruncate(fd, static_cast<off_t>(total_size)) != 0) {
            return false;
        }
    }
#else
    if (::ftruncate(fd, static_cast<off_t>(total_size)) != 0) {
        return false;
    }
#endif

    alignas(64) std::array<uint8_t, 65536u> zero_chunk{};
    size_t offset = 0u;
    while (offset < total_size) {
        const size_t n = std::min(zero_chunk.size(), total_size - offset);
        if (!pwrite_all(fd, zero_chunk.data(), n, static_cast<off_t>(offset))) {
            return false;
        }
        offset += n;
    }
    return true;
}

} // namespace

uint32_t crc32c_compute(const void* data, size_t len) noexcept {
    const auto* bytes = static_cast<const uint8_t*>(data);
    uint32_t crc = 0xFFFFFFFFu;
    for (size_t i = 0u; i < len; ++i) {
        crc = kCrc32cTable[(crc ^ bytes[i]) & 0xFFu] ^ (crc >> 8u);
    }
    return crc ^ 0xFFFFFFFFu;
}

uint32_t blackbox_header_crc32c(const BlackBoxHeader& header) noexcept {
    BlackBoxHeader copy{};
    std::memcpy(&copy, &header, 40u);
    copy.header_crc32c = 0u;
    return crc32c_compute(&copy, 40u);
}

uint32_t blackbox_slot_crc32c(const BlackBoxSlot& slot) noexcept {
    const auto* base = reinterpret_cast<const uint8_t*>(&slot);
    constexpr size_t kStart = offsetof(BlackBoxSlot, generation_seq);
    return crc32c_compute(base + kStart, sizeof(BlackBoxSlot) - kStart);
}

bool MmapWarnBlackBox::is_valid_slot_count(size_t slot_count, bool allow_small_for_tests) noexcept {
    if (slot_count == 0u || (slot_count & (slot_count - 1u)) != 0u) {
        return false;
    }
    const size_t min_slots = allow_small_for_tests ? kBlackBoxMinSlotsTest : kBlackBoxMinSlotsProd;
    return slot_count >= min_slots && slot_count <= kBlackBoxMaxSlotsProd;
}

MmapWarnBlackBox::~MmapWarnBlackBox() {
    close();
}

void MmapWarnBlackBox::unmap_locked() noexcept {
    ctrl_.fetch_and(~kLiveBit, std::memory_order_acq_rel);
    while ((ctrl_.load(std::memory_order_acquire) >> 1u) != 0u) {
        std::this_thread::yield();
    }
    if (mapped_base_ != nullptr && mapped_size_ > 0u) {
        (void)::munmap(mapped_base_, mapped_size_);
    }
    mapped_base_ = nullptr;
    mapped_size_ = 0u;
    slots_ = nullptr;
    slot_count_ = 0u;
    slot_mask_ = 0u;
    slot_in_use_.reset();
    active_atomic_.store(false, std::memory_order_release);
    file_size_bytes_atomic_.store(0u, std::memory_order_release);
    slot_count_atomic_.store(0u, std::memory_order_release);
}

void MmapWarnBlackBox::close(bool mark_fallback) noexcept {
    std::lock_guard<std::mutex> lock(lifecycle_mu_);
    unmap_locked();
    if (mark_fallback) {
        fallback_to_ram_atomic_.store(true, std::memory_order_release);
    }
}

void MmapWarnBlackBox::recover_existing_file(
    const std::string& path,
    uint64_t& out_prev_session_gen,
    uint64_t& out_corrupt_skipped,
    std::vector<DrainedRecord>& out_recovered
) noexcept {
    out_prev_session_gen = 0u;
    out_corrupt_skipped = 0u;
    out_recovered.clear();

    const int fd = ::open(path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    if (fd < 0) {
        return;
    }

    struct stat st{};
    if (::fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
        ::close(fd);
        return;
    }
    if (st.st_size == 0) {
        ::close(fd);
        return;
    }
    if (st.st_size < static_cast<off_t>(kBlackBoxHeaderBytes)) {
        out_corrupt_skipped += 1u;
        ::close(fd);
        return;
    }

    BlackBoxHeader hdr{};
    if (!pread_all(fd, &hdr, sizeof(hdr), 0)) {
        out_corrupt_skipped += 1u;
        ::close(fd);
        return;
    }

    const bool header_valid =
        hdr.magic == kBlackBoxFileMagic &&
        hdr.format_version == kBlackBoxFormatVersion &&
        hdr.slot_size == kBlackBoxSlotBytes &&
        hdr.session_gen > 0u &&
        is_valid_slot_count(hdr.slot_count, true) &&
        hdr.header_crc32c == blackbox_header_crc32c(hdr);
    if (!header_valid) {
        out_corrupt_skipped += 1u;
        ::close(fd);
        return;
    }

    out_prev_session_gen = hdr.session_gen;
    const uint64_t data_bytes = static_cast<uint64_t>(st.st_size) - kBlackBoxHeaderBytes;
    const size_t full_slots_on_disk = static_cast<size_t>(
        std::min<uint64_t>(hdr.slot_count, data_bytes / kBlackBoxSlotBytes));
    if (data_bytes % kBlackBoxSlotBytes != 0u) {
        out_corrupt_skipped += 1u;
    }

    struct RecoveredItem {
        uint64_t gen_seq{0u};
        DrainedRecord record{};
    };
    try {
        std::vector<RecoveredItem> items;
        constexpr size_t kChunkSlots = 64u;
        std::vector<BlackBoxSlot> chunk(kChunkSlots);

        size_t slot_idx = 0u;
        while (slot_idx < full_slots_on_disk) {
            const size_t batch = std::min(kChunkSlots, full_slots_on_disk - slot_idx);
            const off_t file_off =
                static_cast<off_t>(kBlackBoxHeaderBytes) +
                static_cast<off_t>(slot_idx) * static_cast<off_t>(kBlackBoxSlotBytes);
            if (!pread_all(fd, chunk.data(), batch * kBlackBoxSlotBytes, file_off)) {
                out_corrupt_skipped += 1u;
                break;
            }
            for (size_t i = 0u; i < batch; ++i) {
                const BlackBoxSlot& slot = chunk[i];
                if (is_all_zero(&slot, sizeof(BlackBoxSlot))) {
                    continue;
                }
                const bool valid =
                    slot.slot_magic == kBlackBoxSlotMagic &&
                    slot.generation_seq > 0u &&
                    slot.session_gen == hdr.session_gen &&
                    slot.source_sdk >= static_cast<uint8_t>(SourceSdk::Rec) &&
                    slot.source_sdk <= static_cast<uint8_t>(SourceSdk::Managed) &&
                    slot.payload.struct_size == sizeof(CanonicalLogPayload) &&
                    slot.payload.level >= 3u &&
                    slot.payload.level <= 5u &&
                    slot.payload.kv_count <= 6u &&
                    slot.crc32c == blackbox_slot_crc32c(slot);
                if (!valid) {
                    out_corrupt_skipped += 1u;
                    continue;
                }
                DrainedRecord rec{};
                rec.seq = slot.generation_seq;
                rec.dropped_count = 0u;
                rec.suppressed_count = slot.suppressed_count;
                rec.source_sdk = static_cast<SourceSdk>(slot.source_sdk);
                rec.payload = slot.payload;
                items.push_back(RecoveredItem{slot.generation_seq, rec});
            }
            slot_idx += batch;
        }

        ::close(fd);

        std::sort(items.begin(), items.end(), [](const RecoveredItem& a, const RecoveredItem& b) {
            if (a.record.payload.mono_ns != b.record.payload.mono_ns) {
                return a.record.payload.mono_ns < b.record.payload.mono_ns;
            }
            return a.gen_seq < b.gen_seq;
        });

        out_recovered.reserve(items.size());
        for (const auto& item : items) {
            out_recovered.push_back(item.record);
        }
    } catch (...) {
        ::close(fd);
        out_recovered.clear();
    }
}

bool MmapWarnBlackBox::open(const BlackBoxConfig& config) noexcept {
    std::lock_guard<std::mutex> lock(lifecycle_mu_);
    unmap_locked();
    recovered_records_.clear();
    recovered_count_atomic_.store(0u, std::memory_order_release);
    corrupt_slots_skipped_atomic_.store(0u, std::memory_order_release);

    auto mark_fallback = [&]() noexcept -> bool {
        active_atomic_.store(false, std::memory_order_release);
        fallback_to_ram_atomic_.store(true, std::memory_order_release);
        file_size_bytes_atomic_.store(0u, std::memory_order_release);
        slot_count_atomic_.store(0u, std::memory_order_release);
        return false;
    };

    try {
        if (config.file_path.empty() ||
            !is_valid_slot_count(config.slot_count, config.allow_small_size_for_tests)) {
            return mark_fallback();
        }

        const size_t total_file_bytes = kBlackBoxHeaderBytes + config.slot_count * kBlackBoxSlotBytes;
        std::string parent_dir;
        std::string base_name;
        split_parent_and_base(config.file_path, parent_dir, base_name);
        if (base_name.empty()) {
            return mark_fallback();
        }

        // Recover existing valid slots BEFORE checking disk budget or re-initializing the file.
        uint64_t prev_session_gen = 0u;
        uint64_t corrupt_skipped = 0u;
        std::vector<DrainedRecord> recovered;
        recover_existing_file(config.file_path, prev_session_gen, corrupt_skipped, recovered);
        recovered_records_.assign(recovered.begin(), recovered.end());
        recovered_count_atomic_.store(recovered_records_.size(), std::memory_order_release);
        corrupt_slots_skipped_atomic_.store(corrupt_skipped, std::memory_order_release);

        uint64_t other_diag_bytes = 0u;
        if (!compute_other_diagnostic_bytes(parent_dir, base_name, other_diag_bytes)) {
            return mark_fallback();
        }
        if (other_diag_bytes > config.max_diagnostic_disk_bytes ||
            total_file_bytes > config.max_diagnostic_disk_bytes - other_diag_bytes) {
            return mark_fallback();
        }

        uint64_t avail_bytes = 0u;
        if (config.test_free_space_override_bytes != UINT64_MAX) {
            avail_bytes = config.test_free_space_override_bytes;
        } else if (!query_available_bytes(parent_dir, avail_bytes)) {
            return mark_fallback();
        }
        const uint64_t required_free =
            (UINT64_MAX - config.wal_reserve_bytes < total_file_bytes)
                ? UINT64_MAX
                : (config.wal_reserve_bytes + total_file_bytes);
        if (avail_bytes < required_free) {
            return mark_fallback();
        }

        const int fd = ::open(config.file_path.c_str(), O_RDWR | O_CREAT | O_NOFOLLOW | O_CLOEXEC, 0600);
        if (fd < 0) {
            return mark_fallback();
        }

        struct stat st{};
        if (::fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
            ::close(fd);
            return mark_fallback();
        }

        if (!preallocate_and_zero_fill(fd, total_file_bytes)) {
            ::close(fd);
            (void)::unlink(config.file_path.c_str());
            return mark_fallback();
        }

        const uint64_t next_session_gen = (prev_session_gen == UINT64_MAX) ? 1u : (prev_session_gen + 1u);
        BlackBoxHeader hdr{};
        hdr.magic = kBlackBoxFileMagic;
        hdr.format_version = kBlackBoxFormatVersion;
        hdr.slot_size = static_cast<uint32_t>(kBlackBoxSlotBytes);
        hdr.slot_count = static_cast<uint32_t>(config.slot_count);
        hdr.session_gen = next_session_gen;
        hdr.created_mono_ns = monotonic_boot_ns();
        hdr.header_crc32c = blackbox_header_crc32c(hdr);

        if (!pwrite_all(fd, &hdr, sizeof(hdr), 0) || !fsync_retry(fd)) {
            ::close(fd);
            (void)::unlink(config.file_path.c_str());
            return mark_fallback();
        }

        void* mapped = ::mmap(nullptr, total_file_bytes, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
        ::close(fd);
        if (mapped == MAP_FAILED || mapped == nullptr) {
            return mark_fallback();
        }

        auto locks = std::make_unique<std::atomic<uint8_t>[]>(config.slot_count);
        for (size_t i = 0u; i < config.slot_count; ++i) {
            locks[i].store(0u, std::memory_order_relaxed);
        }

        mapped_base_ = mapped;
        mapped_size_ = total_file_bytes;
        slots_ = reinterpret_cast<BlackBoxSlot*>(static_cast<uint8_t*>(mapped) + kBlackBoxHeaderBytes);
        slot_count_ = config.slot_count;
        slot_mask_ = config.slot_count - 1u;
        session_gen_ = next_session_gen;
        slot_in_use_ = std::move(locks);

        write_cursor_.store(0u, std::memory_order_relaxed);
        next_gen_seq_.store(0u, std::memory_order_relaxed);
        written_slots_.store(0u, std::memory_order_relaxed);
        dropped_slots_.store(0u, std::memory_order_relaxed);
        session_gen_atomic_.store(next_session_gen, std::memory_order_release);
        file_size_bytes_atomic_.store(total_file_bytes, std::memory_order_release);
        slot_count_atomic_.store(config.slot_count, std::memory_order_release);
        fallback_to_ram_atomic_.store(false, std::memory_order_release);
        active_atomic_.store(true, std::memory_order_release);
        ctrl_.store(kLiveBit, std::memory_order_release);
        return true;
    } catch (...) {
        return mark_fallback();
    }
}

bool MmapWarnBlackBox::record_warn_plus(
    SourceSdk source,
    const CanonicalLogPayload& payload,
    uint32_t suppressed_count
) noexcept {
    // INVARIANT: ADR-006 §4.4 — only WARN(3), ERROR(4), FATAL(5) touch blackbox.bin; TRACE/DEBUG/INFO never do.
    if (payload.level < 3u || payload.level > 5u) {
        return false;
    }
    if ((ctrl_.load(std::memory_order_relaxed) & kLiveBit) == 0u) {
        return false;
    }
    const uint64_t prev_ctrl = ctrl_.fetch_add(kRefStep, std::memory_order_acquire);
    if ((prev_ctrl & kLiveBit) == 0u) {
        ctrl_.fetch_sub(kRefStep, std::memory_order_release);
        return false;
    }

    // INVARIANT: Per-slot atomic try-claim guarantees TSan-clean concurrent wrap-around with 0 locks and 0 blocking.
    const size_t mask = slot_mask_;
    const size_t max_probes = std::min<size_t>(slot_count_, 8u);
    size_t claimed_idx = slot_count_;
    for (size_t probe = 0u; probe < max_probes; ++probe) {
        const uint64_t cursor = write_cursor_.fetch_add(1u, std::memory_order_relaxed);
        const size_t idx = static_cast<size_t>(cursor) & mask;
        if (slot_in_use_[idx].exchange(1u, std::memory_order_acq_rel) == 0u) {
            claimed_idx = idx;
            break;
        }
    }

    if (claimed_idx >= slot_count_) {
        dropped_slots_.fetch_add(1u, std::memory_order_relaxed);
        ctrl_.fetch_sub(kRefStep, std::memory_order_release);
        return false;
    }

    const uint64_t gen_seq = next_gen_seq_.fetch_add(1u, std::memory_order_relaxed) + 1u;

    BlackBoxSlot staged{};
    staged.slot_magic = kBlackBoxSlotMagic;
    staged.generation_seq = gen_seq;
    staged.session_gen = session_gen_;
    staged.suppressed_count = suppressed_count;
    staged.source_sdk = static_cast<uint8_t>(source);
    staged.flags = 0u;
    staged.reserved_u16 = 0u;
    staged.payload = payload;
    staged.crc32c = blackbox_slot_crc32c(staged);

    BlackBoxSlot* const dst = &slots_[claimed_idx];
    // INVARIANT: Invalidate generation_seq=0 before overwriting payload, then commit generation_seq with release semantics.
    __atomic_store_n(&dst->generation_seq, 0ull, __ATOMIC_SEQ_CST);
    std::atomic_thread_fence(std::memory_order_acquire);
    dst->slot_magic = staged.slot_magic;
    dst->crc32c = staged.crc32c;
    std::memcpy(
        reinterpret_cast<uint8_t*>(dst) + offsetof(BlackBoxSlot, session_gen),
        reinterpret_cast<const uint8_t*>(&staged) + offsetof(BlackBoxSlot, session_gen),
        sizeof(BlackBoxSlot) - offsetof(BlackBoxSlot, session_gen)
    );
    __atomic_store_n(&dst->generation_seq, staged.generation_seq, __ATOMIC_RELEASE);

    slot_in_use_[claimed_idx].store(0u, std::memory_order_release);
    written_slots_.fetch_add(1u, std::memory_order_relaxed);
    ctrl_.fetch_sub(kRefStep, std::memory_order_release);
    return true;
}

std::vector<DrainedRecord> MmapWarnBlackBox::take_recovered_records() {
    std::lock_guard<std::mutex> lock(lifecycle_mu_);
    std::vector<DrainedRecord> out(recovered_records_.begin(), recovered_records_.end());
    recovered_records_.clear();
    return out;
}

std::vector<DrainedRecord> MmapWarnBlackBox::poll_recovered_records(size_t max_records) {
    std::lock_guard<std::mutex> lock(lifecycle_mu_);
    const size_t n = std::min(max_records, recovered_records_.size());
    std::vector<DrainedRecord> out;
    out.reserve(n);
    for (size_t i = 0u; i < n; ++i) {
        out.push_back(recovered_records_.front());
        recovered_records_.pop_front();
    }
    return out;
}

BlackBoxStats MmapWarnBlackBox::stats() const noexcept {
    BlackBoxStats s{};
    s.active = active_atomic_.load(std::memory_order_acquire);
    s.fallback_to_ram = fallback_to_ram_atomic_.load(std::memory_order_acquire);
    s.written_slots = written_slots_.load(std::memory_order_relaxed);
    s.dropped_slots = dropped_slots_.load(std::memory_order_relaxed);
    s.recovered_count = recovered_count_atomic_.load(std::memory_order_acquire);
    s.corrupt_slots_skipped = corrupt_slots_skipped_atomic_.load(std::memory_order_acquire);
    s.session_gen = session_gen_atomic_.load(std::memory_order_acquire);
    s.file_size_bytes = file_size_bytes_atomic_.load(std::memory_order_acquire);
    s.slot_count = slot_count_atomic_.load(std::memory_order_acquire);
    return s;
}

} // namespace traverse::adapters::obs
