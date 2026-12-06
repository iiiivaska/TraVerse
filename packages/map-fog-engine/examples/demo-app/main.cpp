#include "tv_fog_core.h"

#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <string>

int main(int argc, char** argv) {
    if (tv_fog_abi_version() != TV_FOG_CORE_ABI_VERSION) {
        std::fprintf(stderr, "ABI version mismatch: got %u\n", tv_fog_abi_version());
        return EXIT_FAILURE;
    }
    if (tv_fog_h3_pin_major() != 4u) {
        std::fprintf(stderr, "H3 pin major mismatch: got %u\n", tv_fog_h3_pin_major());
        return EXIT_FAILURE;
    }

    tv_fog_buffer_t buf{};
    if (tv_fog_buffer_alloc(128, &buf) != TV_FOG_OK || buf.data == nullptr || buf.len != 128) {
        std::fprintf(stderr, "Buffer allocation failed\n");
        return EXIT_FAILURE;
    }
    tv_fog_buffer_free(&buf);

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

    std::printf("map-fog-engine standalone demo: PASS (ABI=%u, H3=%u)\n",
                tv_fog_abi_version(), tv_fog_h3_pin_major());
    return EXIT_SUCCESS;
}
