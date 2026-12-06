#include "tv_route_core.h"

#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <string>

int main(int argc, char** argv) {
    if (tv_route_abi_version() != TV_ROUTE_CORE_ABI_VERSION) {
        std::fprintf(stderr, "ABI version mismatch: got %u\n", tv_route_abi_version());
        return EXIT_FAILURE;
    }

    tv_route_buffer_t buf{};
    if (tv_route_buffer_alloc(64, &buf) != TV_ROUTE_OK || buf.data == nullptr || buf.len != 64) {
        std::fprintf(stderr, "Buffer allocation failed\n");
        return EXIT_FAILURE;
    }
    tv_route_buffer_free(&buf);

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

    std::printf("offline-routing-core standalone demo: PASS (ABI=%u)\n", tv_route_abi_version());
    return EXIT_SUCCESS;
}
