#include "route_internal.hpp"

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

namespace {

using namespace traverse::route::detail;

#define REQUIRE(cond)                                                                      \
    do {                                                                                   \
        if (!(cond)) {                                                                     \
            std::fprintf(stderr, "TEST FAILED at %s:%d: %s\n", __FILE__, __LINE__, #cond); \
            std::exit(EXIT_FAILURE);                                                       \
        }                                                                                  \
    } while (0)

std::string json_escape(std::string_view raw) {
    std::string out;
    out.reserve(raw.size() + 8u);
    for (char c : raw) {
        if (c == '\\' || c == '"') {
            out.push_back('\\');
        }
        out.push_back(c);
    }
    return out;
}

uint32_t mock_tile_size(uint32_t packed_id, void* /*ctx*/) noexcept {
    if (packed_id == ((821573u << 3u) | 2u)) {
        return 32768u;
    }
    return 0u;
}

void test_polyline6_roundtrip() {
    const std::vector<tv_route_coord_t> detour = {
        {52.514500, 13.350100},
        {52.519800, 13.358400}, // Curved park detour inside single L2 tile
        {52.521200, 13.368900},
        {52.518200, 13.376100},
    };
    const std::string encoded = encode_polyline6(detour);
    REQUIRE(!encoded.empty());

    std::vector<tv_route_coord_t> decoded;
    REQUIRE(decode_polyline6(encoded, decoded));
    REQUIRE(decoded.size() == detour.size());
    for (size_t i = 0; i < detour.size(); ++i) {
        REQUIRE(std::abs(decoded[i].lat - detour[i].lat) < 1e-5);
        REQUIRE(std::abs(decoded[i].lon - detour[i].lon) < 1e-5);
    }
}

void test_parse_valhalla_route_preserves_detour_distance_and_duration() {
    // Regression test for PR #53 P1 finding:
    // Valhalla route response inside a single tile with a real road detour (3.42 km, 912 s)
    // MUST preserve Valhalla's polyline geometry, distance, and duration (not straight line / 5 m/s).
    const std::vector<tv_route_coord_t> detour = {
        {52.514500, 13.350100},
        {52.521000, 13.362000},
        {52.518200, 13.376100},
    };
    const std::string poly6 = encode_polyline6(detour);
    const std::string json =
        "{\"trip\":{\"units\":\"kilometers\",\"summary\":{\"length\":3.421,\"time\":912.5},"
        "\"legs\":[{\"shape\":\"" +
        json_escape(poly6) + "\",\"summary\":{\"length\":3.421,\"time\":912.5}}]}}";

    const std::vector<tv_route_coord_t> req_wps = {{52.514500, 13.350100}, {52.518200, 13.376100}};
    tv_route_response_t resp{};
    REQUIRE(parse_valhalla_route_json(json, req_wps, &resp) == TV_ROUTE_OK);
    REQUIRE(std::abs(resp.distance_m - 3421.0) < 0.01);
    REQUIRE(std::abs(resp.duration_s - 912.5) < 0.01);
    REQUIRE(resp.point_count == 3u);
    REQUIRE(std::abs(resp.geometry_points[1].lat - 52.521000) < 1e-5);
    REQUIRE(std::abs(resp.geometry_points[1].lon - 13.362000) < 1e-5);
    REQUIRE(resp.polyline6 != nullptr && std::string_view(resp.polyline6) == poly6);
    REQUIRE(resp.tiles_traversed == 1u);
    tv_route_response_free(&resp);

    // Also verify miles unit conversion and multi-leg merge
    const std::string miles_json =
        "{\"trip\":{\"units\":\"miles\",\"summary\":{\"length\":2.0,\"time\":480.0},"
        "\"legs\":[{\"shape\":\"" +
        json_escape(encode_polyline6({{52.490000, 13.350100}, {52.500000, 13.350100}})) +
        "\"},{\"shape\":\"" +
        json_escape(encode_polyline6({{52.500000, 13.350100}, {52.514500, 13.350100}})) +
        "\"}]}}";
    REQUIRE(parse_valhalla_route_json(miles_json, {{52.49, 13.3501}, {52.5145, 13.3501}}, &resp) ==
            TV_ROUTE_OK);
    REQUIRE(std::abs(resp.distance_m - 3218.688) < 0.01);
    REQUIRE(resp.point_count == 3u); // Shared seam point deduplicated
    REQUIRE(resp.tiles_traversed == 2u);
    tv_route_response_free(&resp);
}

void test_parse_valhalla_locate_and_171_empty_edges() {
    const std::string ok_json =
        "[{\"input_lat\":52.5145,\"input_lon\":13.3501,\"edges\":["
        "{\"correlated_lat\":52.51455,\"correlated_lon\":13.35020,"
        "\"edge_id\":{\"level\":2,\"tile_id\":821573,\"id\":77}}]}]";

    tv_route_locate_result_t loc{};
    REQUIRE(parse_valhalla_locate_json(ok_json, 52.5145, 13.3501, 500.0, &mock_tile_size, nullptr, &loc) ==
            TV_ROUTE_OK);
    REQUIRE(loc.tile_level == 2u);
    REQUIRE(loc.tile_index == 821573u);
    REQUIRE(loc.packed_tile_id == ((821573u << 3u) | 2u));
    REQUIRE(loc.tile_byte_size == 32768u);
    REQUIRE(loc.snap_distance_m > 1.0 && loc.snap_distance_m < 25.0);

    // Empty edges array -> canonical error 171
    const std::string empty_json = "[{\"input_lat\":52.5145,\"input_lon\":13.3501,\"edges\":[]}]";
    REQUIRE(parse_valhalla_locate_json(empty_json, 52.5145, 13.3501, 500.0, nullptr, nullptr, &loc) ==
            TV_ROUTE_ERR_NO_SUITABLE_EDGES);

    // Edge beyond search_cutoff_m -> canonical error 171
    const std::string far_json =
        "[{\"input_lat\":52.5145,\"input_lon\":13.3501,\"edges\":["
        "{\"correlated_lat\":52.4900,\"correlated_lon\":13.3501,"
        "\"edge_id\":{\"level\":2,\"tile_id\":820133,\"id\":12}}]}]";
    REQUIRE(parse_valhalla_locate_json(far_json, 52.5145, 13.3501, 500.0, nullptr, nullptr, &loc) ==
            TV_ROUTE_ERR_NO_SUITABLE_EDGES);
}

void test_parse_valhalla_trace_attributes() {
    const std::string ok_trace =
        "{\"units\":\"kilometers\",\"edges\":[{\"length\":1.35},{\"length\":1.40}],"
        "\"matched_points\":["
        "{\"lat\":52.4900,\"lon\":13.3501,\"type\":\"matched\"},"
        "{\"lat\":52.5145,\"lon\":13.3501,\"type\":\"matched\"}]}";

    tv_route_trace_result_t res{};
    REQUIRE(parse_valhalla_trace_json(ok_trace, &res) == TV_ROUTE_OK);
    REQUIRE(std::abs(res.matched_distance_m - 2750.0) < 0.01);
    REQUIRE(res.matched_point_count == 2u);
    REQUIRE(res.tiles_touched == 2u);
    REQUIRE(res.tile_ids != nullptr);
    tv_route_trace_result_free(&res);

    const std::string unmatched_trace =
        "{\"edges\":[],\"matched_points\":[{\"lat\":52.5145,\"lon\":13.3501,\"type\":\"unmatched\"}]}";
    REQUIRE(parse_valhalla_trace_json(unmatched_trace, &res) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
}

} // namespace

int main() {
    test_polyline6_roundtrip();
    test_parse_valhalla_route_preserves_detour_distance_and_duration();
    test_parse_valhalla_locate_and_171_empty_edges();
    test_parse_valhalla_trace_attributes();
    std::printf("offline-routing-core Valhalla JSON parser regression tests: PASS\n");
    return EXIT_SUCCESS;
}
