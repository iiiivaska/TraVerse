#include "tv_route_core.h"

#include <cstdlib>

namespace traverse::route::detail {

// Deliberately non-static internal C++ symbol used to verify symbol hygiene:
// MUST stay hidden from exported dynamic symbol tables.
uint32_t internal_default_search_cutoff() noexcept {
    return 500u;
}

bool validate_route_buffer_len(size_t len) noexcept {
    constexpr size_t kMaxRouteBufferBytes = 32u * 1024u * 1024u;
    return len > 0u && len <= kMaxRouteBufferBytes && internal_default_search_cutoff() == 500u;
}

} // namespace traverse::route::detail

extern "C" {

TV_ROUTE_API uint32_t tv_route_abi_version(void) {
    return TV_ROUTE_CORE_ABI_VERSION;
}

TV_ROUTE_API tv_route_status_t tv_route_buffer_alloc(size_t len, tv_route_buffer_t* out_buf) {
    if (out_buf == nullptr) {
        return TV_ROUTE_ERR_INVALID_ARG;
    }
    out_buf->data = nullptr;
    out_buf->len = 0u;

    if (!traverse::route::detail::validate_route_buffer_len(len)) {
        return TV_ROUTE_ERR_INVALID_ARG;
    }

    auto* raw = static_cast<uint8_t*>(std::calloc(len, sizeof(uint8_t)));
    if (raw == nullptr) {
        return TV_ROUTE_ERR_OUT_OF_MEMORY;
    }

    out_buf->data = raw;
    out_buf->len = len;
    return TV_ROUTE_OK;
}

TV_ROUTE_API void tv_route_buffer_free(tv_route_buffer_t* buf) {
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
