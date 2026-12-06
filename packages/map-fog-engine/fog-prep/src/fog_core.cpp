#include "tv_fog_core.h"

#include <cstdlib>
#include <type_traits>

static_assert(std::is_standard_layout_v<tv_fog_geometry_t>,
              "tv_fog_geometry_t must stay flat C11 standard-layout POD");
static_assert(std::is_trivially_copyable_v<tv_fog_geometry_t>,
              "tv_fog_geometry_t must stay trivially copyable across .so boundaries");

namespace traverse::fog::detail {

// Deliberately non-static internal C++ symbol used to verify symbol hygiene:
// MUST stay hidden from exported dynamic symbol tables.
uint32_t internal_double_buffer_slots() noexcept {
    return 2u;
}

bool validate_fog_buffer_len(size_t len) noexcept {
    constexpr size_t kMaxFogBufferBytes = 32u * 1024u * 1024u;
    return len > 0u && len <= kMaxFogBufferBytes && internal_double_buffer_slots() == 2u;
}

} // namespace traverse::fog::detail

extern "C" {

TV_FOG_API uint32_t tv_fog_abi_version(void) {
    return TV_FOG_CORE_ABI_VERSION;
}

TV_FOG_API uint32_t tv_fog_h3_pin_major(void) {
    return TV_FOG_H3_PIN_MAJOR;
}

TV_FOG_API tv_fog_status_t tv_fog_buffer_alloc(size_t len, tv_fog_buffer_t* out_buf) {
    if (out_buf == nullptr) {
        return TV_FOG_ERR_INVALID_ARG;
    }
    out_buf->data = nullptr;
    out_buf->len = 0u;

    if (!traverse::fog::detail::validate_fog_buffer_len(len)) {
        return TV_FOG_ERR_INVALID_ARG;
    }

    auto* raw = static_cast<uint8_t*>(std::calloc(len, sizeof(uint8_t)));
    if (raw == nullptr) {
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }

    out_buf->data = raw;
    out_buf->len = len;
    return TV_FOG_OK;
}

TV_FOG_API void tv_fog_buffer_free(tv_fog_buffer_t* buf) {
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
