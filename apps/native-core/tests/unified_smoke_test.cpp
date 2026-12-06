#include "tv_fog_core.h"
#include "tv_rec_core.h"
#include "tv_route_core.h"

#include <cstdio>
#include <cstdlib>

int main() {
    if (tv_rec_abi_version() != TV_REC_CORE_ABI_VERSION) {
        std::fprintf(stderr, "FAIL: tv_rec_abi_version mismatch\n");
        return EXIT_FAILURE;
    }
    if (tv_route_abi_version() != TV_ROUTE_CORE_ABI_VERSION) {
        std::fprintf(stderr, "FAIL: tv_route_abi_version mismatch\n");
        return EXIT_FAILURE;
    }
    if (tv_fog_abi_version() != TV_FOG_CORE_ABI_VERSION) {
        std::fprintf(stderr, "FAIL: tv_fog_abi_version mismatch\n");
        return EXIT_FAILURE;
    }
    if (tv_rec_h3_pin_major() != tv_fog_h3_pin_major() || tv_rec_h3_pin_major() != 4u) {
        std::fprintf(stderr, "FAIL: H3 pin parity mismatch\n");
        return EXIT_FAILURE;
    }

    tv_rec_buffer_t rec_buf{};
    if (tv_rec_buffer_alloc(16, &rec_buf) != TV_REC_OK || rec_buf.data == nullptr || rec_buf.len != 16) {
        std::fprintf(stderr, "FAIL: tv_rec_buffer_alloc failed\n");
        return EXIT_FAILURE;
    }
    tv_rec_buffer_free(&rec_buf);
    if (rec_buf.data != nullptr || rec_buf.len != 0) {
        std::fprintf(stderr, "FAIL: tv_rec_buffer_free did not reset buffer\n");
        return EXIT_FAILURE;
    }

    tv_route_buffer_t route_buf{};
    if (tv_route_buffer_alloc(32, &route_buf) != TV_ROUTE_OK || route_buf.data == nullptr || route_buf.len != 32) {
        std::fprintf(stderr, "FAIL: tv_route_buffer_alloc failed\n");
        return EXIT_FAILURE;
    }
    tv_route_buffer_free(&route_buf);

    tv_fog_buffer_t fog_buf{};
    if (tv_fog_buffer_alloc(64, &fog_buf) != TV_FOG_OK || fog_buf.data == nullptr || fog_buf.len != 64) {
        std::fprintf(stderr, "FAIL: tv_fog_buffer_alloc failed\n");
        return EXIT_FAILURE;
    }
    tv_fog_buffer_free(&fog_buf);

    std::printf("Unified TraVerseNativeCore smoke test: PASS (ABI rec=%u route=%u fog=%u, H3=%u)\n",
                tv_rec_abi_version(), tv_route_abi_version(), tv_fog_abi_version(), tv_rec_h3_pin_major());
    return EXIT_SUCCESS;
}
