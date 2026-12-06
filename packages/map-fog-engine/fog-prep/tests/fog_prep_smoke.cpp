#include "tv_fog_core.h"

#include <cstdio>
#include <cstdlib>

int main() {
    if (tv_fog_abi_version() != TV_FOG_CORE_ABI_VERSION) {
        std::fprintf(stderr, "ABI version mismatch: got %u\n", tv_fog_abi_version());
        return EXIT_FAILURE;
    }
    if (tv_fog_h3_pin_major() != 4u) {
        std::fprintf(stderr, "H3 pin major mismatch: got %u\n", tv_fog_h3_pin_major());
        return EXIT_FAILURE;
    }

    tv_fog_buffer_t buf{};
    if (tv_fog_buffer_alloc(96, &buf) != TV_FOG_OK || buf.data == nullptr || buf.len != 96) {
        std::fprintf(stderr, "Buffer allocation failed\n");
        return EXIT_FAILURE;
    }
    tv_fog_buffer_free(&buf);

    std::printf("fog-prep standalone smoke: PASS (ABI=%u, H3=%u)\n",
                tv_fog_abi_version(), tv_fog_h3_pin_major());
    return EXIT_SUCCESS;
}
