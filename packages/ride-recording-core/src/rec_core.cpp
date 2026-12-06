#include "tv_rec_core.h"

#include <cstdlib>
#include <cstring>
#include <new>

namespace traverse::rec::detail {

// Deliberately non-static internal C++ symbol used to verify symbol hygiene:
// compiled with -fvisibility=hidden and excluded by linker export scripts so it
// MUST NEVER appear in exported dynamic symbol tables.
uint32_t internal_wal_magic_header() noexcept {
    return 0x54565231u; // "TVR1"
}

bool validate_buffer_capacity(size_t len) noexcept {
    constexpr size_t kMaxSingleAllocBytes = 64u * 1024u * 1024u;
    return len > 0u && len <= kMaxSingleAllocBytes && internal_wal_magic_header() != 0u;
}

} // namespace traverse::rec::detail

extern "C" {

TV_REC_API uint32_t tv_rec_abi_version(void) {
    return TV_REC_CORE_ABI_VERSION;
}

TV_REC_API uint32_t tv_rec_h3_pin_major(void) {
    return TV_REC_H3_PIN_MAJOR;
}

TV_REC_API tv_rec_status_t tv_rec_buffer_alloc(size_t len, tv_rec_buffer_t* out_buf) {
    if (out_buf == nullptr) {
        return TV_REC_ERR_INVALID_ARG;
    }
    out_buf->data = nullptr;
    out_buf->len = 0u;

    if (!traverse::rec::detail::validate_buffer_capacity(len)) {
        return TV_REC_ERR_INVALID_ARG;
    }

    auto* raw = static_cast<uint8_t*>(std::calloc(len, sizeof(uint8_t)));
    if (raw == nullptr) {
        return TV_REC_ERR_OUT_OF_MEMORY;
    }

    out_buf->data = raw;
    out_buf->len = len;
    return TV_REC_OK;
}

TV_REC_API void tv_rec_buffer_free(tv_rec_buffer_t* buf) {
    if (buf == nullptr) {
        return;
    }
    if (buf->data != nullptr) {
        std::free(buf->data);
        buf->data = nullptr;
    }
    buf->len = 0u;
}

} // extern "C"
