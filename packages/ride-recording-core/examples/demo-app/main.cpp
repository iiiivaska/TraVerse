#include "tv_rec_core.h"

#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <string>

int main(int argc, char** argv) {
    if (tv_rec_abi_version() != TV_REC_CORE_ABI_VERSION) {
        std::fprintf(stderr, "ABI version mismatch: got %u\n", tv_rec_abi_version());
        return EXIT_FAILURE;
    }
    if (tv_rec_h3_pin_major() != 4u) {
        std::fprintf(stderr, "Unexpected H3 major pin: got %u\n", tv_rec_h3_pin_major());
        return EXIT_FAILURE;
    }

    tv_rec_buffer_t buf{};
    if (tv_rec_buffer_alloc(128, &buf) != TV_REC_OK || buf.data == nullptr || buf.len != 128) {
        std::fprintf(stderr, "Buffer allocation failed\n");
        return EXIT_FAILURE;
    }
    tv_rec_buffer_free(&buf);

    if (argc > 1) {
        std::ifstream fixture(argv[1]);
        if (!fixture.good()) {
            std::fprintf(stderr, "Failed to open synthetic fixture: %s\n", argv[1]);
            return EXIT_FAILURE;
        }
        std::string line;
        std::getline(fixture, line);
        if (line.empty()) {
            std::fprintf(stderr, "Synthetic fixture is empty: %s\n", argv[1]);
            return EXIT_FAILURE;
        }
    }

    std::printf("ride-recording-core standalone demo: PASS (ABI=%u, H3=%u)\n",
                tv_rec_abi_version(), tv_rec_h3_pin_major());
    return EXIT_SUCCESS;
}
