#include "tv_route_core.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>

namespace {

double haversine_meters(double lat1, double lon1, double lat2, double lon2) {
    constexpr double kEarthRadiusM = 6371008.8;
    constexpr double kDegToRad = 3.14159265358979323846 / 180.0;
    const double dlat = (lat2 - lat1) * kDegToRad;
    const double dlon = (lon2 - lon1) * kDegToRad;
    const double a = std::sin(dlat * 0.5) * std::sin(dlat * 0.5) +
                     std::cos(lat1 * kDegToRad) * std::cos(lat2 * kDegToRad) *
                         std::sin(dlon * 0.5) * std::sin(dlon * 0.5);
    const double c = 2.0 * std::atan2(std::sqrt(a), std::sqrt(std::max(0.0, 1.0 - a)));
    return kEarthRadiusM * c;
}

bool parse_double_arg(const char* raw, double* out) {
    char* end = nullptr;
    const double val = std::strtod(raw, &end);
    if (!end || *end != '\0' || !std::isfinite(val)) return false;
    *out = val;
    return true;
}

}  // namespace

int main(int argc, char** argv) {
    if (argc != 4 && argc != 8 && argc != 9) return 1;
    const tv_route_pack_input_t pack{argv[1], argv[2]};
    tv_route_assembly_result_t assembled{};
    if (tv_route_assemble_packs(&pack, 1, argv[3], 1024, 512ULL << 20, &assembled) != TV_ROUTE_OK)
        return 2;
    tv_route_actor_t* actor = nullptr;
    if (tv_route_actor_open(assembled.combined_tar_path, &actor) != TV_ROUTE_OK) return 3;

    tv_route_coord_t stops[2] = {{55.7298, 37.6014}, {55.7158, 37.5537}};
    double min_distance_m = 3000.0;
    double max_distance_m = 12000.0;
    if (argc >= 8) {
        if (!parse_double_arg(argv[4], &stops[0].lat) ||
            !parse_double_arg(argv[5], &stops[0].lon) ||
            !parse_double_arg(argv[6], &stops[1].lat) ||
            !parse_double_arg(argv[7], &stops[1].lon)) {
            tv_route_actor_close(actor);
            return 1;
        }
        const double straight_m =
            haversine_meters(stops[0].lat, stops[0].lon, stops[1].lat, stops[1].lon);
        min_distance_m = std::min(500.0, straight_m * 0.5);
        max_distance_m = std::max(50000.0, straight_m * 3.0);
        if (argc == 9) {
            if (!parse_double_arg(argv[8], &max_distance_m) || max_distance_m <= min_distance_m) {
                tv_route_actor_close(actor);
                return 1;
            }
        }
    }

    const tv_route_request_t request{stops, 2, TV_ROUTE_COSTING_BICYCLE, 500.0, 50.0};
    tv_route_response_t route{};
    const auto status = tv_route_actor_route(actor, &request, &route);
    const auto polyline_size = route.polyline6 ? std::strlen(route.polyline6) : 0;
    std::printf(
        "status=%d distance_m=%.1f max_distance_m=%.1f duration_s=%.1f tiles=%u points=%u polyline6_bytes=%zu\n",
        status, route.distance_m, max_distance_m, route.duration_s, route.tiles_traversed,
        route.point_count, polyline_size);
    const bool valid = status == TV_ROUTE_OK && polyline_size && route.tiles_traversed &&
                       route.point_count >= 2 && route.distance_m >= min_distance_m &&
                       route.distance_m <= max_distance_m;
    tv_route_response_free(&route);
    tv_route_actor_close(actor);
    return valid ? 0 : 4;
}
