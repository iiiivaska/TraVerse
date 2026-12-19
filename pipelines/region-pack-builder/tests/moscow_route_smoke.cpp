#include "tv_route_core.h"

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>

int main(int argc, char** argv) {
    if (argc != 4 && argc != 8) return 1;
    const tv_route_pack_input_t pack{argv[1], argv[2]};
    tv_route_assembly_result_t assembled{};
    if (tv_route_assemble_packs(&pack, 1, argv[3], 1024, 512ULL << 20, &assembled) != TV_ROUTE_OK)
        return 2;
    tv_route_actor_t* actor = nullptr;
    if (tv_route_actor_open(assembled.combined_tar_path, &actor) != TV_ROUTE_OK) return 3;

    tv_route_coord_t stops[2] = {{55.7298, 37.6014}, {55.7158, 37.5537}};
    double min_distance_m = 3000.0;
    double max_distance_m = 12000.0;
    if (argc == 8) {
        char* end = nullptr;
        stops[0].lat = std::strtod(argv[4], &end);
        if (!end || *end != '\0' || !std::isfinite(stops[0].lat)) return 1;
        stops[0].lon = std::strtod(argv[5], &end);
        if (!end || *end != '\0' || !std::isfinite(stops[0].lon)) return 1;
        stops[1].lat = std::strtod(argv[6], &end);
        if (!end || *end != '\0' || !std::isfinite(stops[1].lat)) return 1;
        stops[1].lon = std::strtod(argv[7], &end);
        if (!end || *end != '\0' || !std::isfinite(stops[1].lon)) return 1;
        min_distance_m = 500.0;
        max_distance_m = 50000.0;
    }

    const tv_route_request_t request{stops, 2, TV_ROUTE_COSTING_BICYCLE, 500.0, 50.0};
    tv_route_response_t route{};
    const auto status = tv_route_actor_route(actor, &request, &route);
    const auto polyline_size = route.polyline6 ? std::strlen(route.polyline6) : 0;
    std::printf("status=%d distance_m=%.1f duration_s=%.1f tiles=%u points=%u polyline6_bytes=%zu\n",
                status, route.distance_m, route.duration_s, route.tiles_traversed, route.point_count, polyline_size);
    const bool valid = status == TV_ROUTE_OK && polyline_size && route.tiles_traversed &&
                       route.point_count >= 2 && route.distance_m >= min_distance_m &&
                       route.distance_m <= max_distance_m;
    tv_route_response_free(&route);
    tv_route_actor_close(actor);
    return valid ? 0 : 4;
}
