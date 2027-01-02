#include "route_internal.hpp"
#include "bicycle_index.hpp"
#include <filesystem>
#include <fstream>
#include <unistd.h>

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <exception>
#include <string>
#include <utility>
#include <vector>

namespace {

using namespace traverse::route::detail;

#define REQUIRE(cond)                                                                      \
    do {                                                                                   \
        if (!(cond)) {                                                                     \
            std::fprintf(stderr, "TEST FAILED at %s:%d: %s\n", __FILE__, __LINE__, #cond); \
            std::_Exit(EXIT_FAILURE);                                                      \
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

void test_build_valhalla_config_json_complete() {
    // Regression test for PR #53 Round 2 P1 finding:
    // Valhalla 3.9 loki_worker_t / thor_worker_t require loki.actions as a JSON array,
    // 8-element mvt_min_zoom_road_class, mvt_cache_min_zoom, meili.default.breakage_distance,
    // and full service_limits (isochrone, trace, pedestrian, skadi, bicycle, etc.).
    const std::string cfg = build_valhalla_config_json("/tmp/dir with \"quotes\"/active_tiles_1234567890ab.tar");
    REQUIRE(cfg.find("\"tile_extract\":\"/tmp/dir with \\\"quotes\\\"/active_tiles_1234567890ab.tar\"") !=
            std::string::npos);
    REQUIRE(cfg.find("\"tile_dir\":\"\"") != std::string::npos);
    REQUIRE(cfg.find("\"use_lru_mem_cache\":false") != std::string::npos);
    REQUIRE(cfg.find("\"actions\":[\"locate\",\"route\",\"trace_attributes\"]") != std::string::npos);
    REQUIRE(cfg.find("\"mvt_min_zoom_road_class\":[7,7,8,11,11,12,13,14]") != std::string::npos);
    REQUIRE(cfg.find("\"mvt_cache_min_zoom\":11") != std::string::npos);
    REQUIRE(cfg.find("\"search_cutoff\":500") != std::string::npos);
    REQUIRE(cfg.find("\"breakage_distance\":2000") != std::string::npos);
    REQUIRE(cfg.find("\"max_contours\":4") != std::string::npos);
    REQUIRE(cfg.find("\"max_time_contour\":120") != std::string::npos);
    REQUIRE(cfg.find("\"max_distance_contour\":200") != std::string::npos);
    REQUIRE(cfg.find("\"max_shape\":16000") != std::string::npos);
    REQUIRE(cfg.find("\"max_shape\":750000") != std::string::npos);
    REQUIRE(cfg.find("\"min_resample\":10") != std::string::npos);
    REQUIRE(cfg.find("\"min_multimodal_walking_distance\":1") != std::string::npos);
    REQUIRE(cfg.find("\"max_multimodal_walking_distance\":10000") != std::string::npos);
    REQUIRE(cfg.find("\"max_exclude_locations\":50") != std::string::npos);
    REQUIRE(cfg.find("\"max_exclude_polygons_length\":10000") != std::string::npos);
    REQUIRE(cfg.find("\"max_reachability\":100") != std::string::npos);
    REQUIRE(cfg.find("\"max_radius\":500") != std::string::npos);
    REQUIRE(cfg.find("\"max_alternates\":2") != std::string::npos);

    // Ensure generated JSON is strictly valid JSON by parsing it through parse_valhalla_trace_json
    // (which parses via JsonParser; non-matching schema returns TV_ROUTE_ERR_NO_SUITABLE_EDGES,
    // whereas invalid JSON returns TV_ROUTE_ERR_INTERNAL).
    tv_route_trace_result_t dummy{};
    REQUIRE(parse_valhalla_trace_json(cfg, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
}

void test_build_valhalla_request_json_schemas() {
    // Regression test for PR #53 P1 finding:
    // 1. trace_attributes MUST place search_radius under /trace_options/search_radius (Valhalla 3.9 worker.cc)
    // 2. locate and route MUST pass unsigned integer search_cutoff inside locations[*]
    const std::vector<tv_route_coord_t> shape = {{52.490000, 13.350100}, {52.514500, 13.350100}};
    const std::string trace_custom = build_valhalla_trace_request_json(shape, 125.0);
    REQUIRE(trace_custom.find("\"trace_options\":{\"search_radius\":125.0}") != std::string::npos);
    REQUIRE(trace_custom.find("\"units\":\"kilometers\",\"search_radius\"") == std::string::npos);

    const std::string trace_500 = build_valhalla_trace_request_json(shape, 500.0);
    REQUIRE(trace_500.find("\"trace_options\":{\"search_radius\":500.0}") != std::string::npos);

    const std::string locate_req = build_valhalla_locate_request_json(52.514500, 13.350100, 250.0);
    REQUIRE(locate_req.find("\"search_cutoff\":250}") != std::string::npos);

    const std::string route_req = build_valhalla_route_request_json(shape, 500.0, 50.0);
    REQUIRE(route_req.find("\"radius\":15,\"search_cutoff\":500}") != std::string::npos);
    REQUIRE(route_req.find("\"steps_factor\":50.00}") != std::string::npos);

    const std::string road_req = build_valhalla_route_request_json(shape, 500.0, 50.0, TV_ROUTE_COSTING_BICYCLE_ROAD);
    REQUIRE(road_req.find("\"bicycle_type\":\"Road\"") != std::string::npos);
    const std::string gravel_req = build_valhalla_route_request_json(shape, 500.0, 50.0, TV_ROUTE_COSTING_BICYCLE_GRAVEL);
    REQUIRE(gravel_req.find("\"bicycle_type\":\"Cross\"") != std::string::npos);
    const std::string mtb_req = build_valhalla_route_request_json(shape, 500.0, 50.0, TV_ROUTE_COSTING_BICYCLE_MTB);
    REQUIRE(mtb_req.find("\"bicycle_type\":\"Mountain\"") != std::string::npos);
    const std::string city_req = build_valhalla_route_request_json(shape, 500.0, 50.0, TV_ROUTE_COSTING_BICYCLE_CITY);
    REQUIRE(city_req.find("\"bicycle_type\":\"Hybrid\"") != std::string::npos);

    // Confirm all generated requests are valid JSON
    tv_route_trace_result_t dummy{};
    REQUIRE(parse_valhalla_trace_json(trace_custom, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
    REQUIRE(parse_valhalla_trace_json(locate_req, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
    REQUIRE(parse_valhalla_trace_json(route_req, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
    REQUIRE(parse_valhalla_trace_json(road_req, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
    REQUIRE(parse_valhalla_trace_json(gravel_req, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
    REQUIRE(parse_valhalla_trace_json(mtb_req, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
    REQUIRE(parse_valhalla_trace_json(city_req, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
}

void test_build_valhalla_route_request_v2_matrix() {
    const std::vector<tv_route_coord_t> two_wps = {{55.751000, 37.617000}, {55.762000, 37.635000}};
    const std::vector<tv_route_coord_t> three_wps = {
        {55.751000, 37.617000}, {55.756000, 37.625000}, {55.762000, 37.635000}};

    auto make_opts = [](tv_route_costing_t costing, tv_route_road_pref_t road, tv_route_opt_mode_t opt,
                        uint32_t max_alts, double steps = 50.0) {
        tv_route_options_v2_t o{};
        o.struct_size = static_cast<uint32_t>(sizeof(tv_route_options_v2_t));
        o.bike_costing = costing;
        o.road_pref = road;
        o.opt_mode = opt;
        o.search_cutoff_m = 500.0;
        o.steps_factor = steps;
        o.max_alternates = max_alts;
        o.flags = 0u;
        return o;
    };

    tv_route_trace_result_t dummy{};

    // 1. BIKE_PATHS_QUIET + CITY + FASTEST (never shortest:true, never alternates)
    {
        const auto o = make_opts(TV_ROUTE_COSTING_BICYCLE_CITY, TV_ROUTE_ROAD_BIKE_PATHS_QUIET,
                                 TV_ROUTE_OPT_FASTEST, 2u);
        const std::string q = build_valhalla_route_request_v2_json(two_wps, o, 500.0, 50.0);
        REQUIRE(q.find("\"radius\":15,\"search_cutoff\":500}") != std::string::npos);
        REQUIRE(q.find("\"bicycle_type\":\"Hybrid\"") != std::string::npos);
        REQUIRE(q.find("\"shortest\":false") != std::string::npos);
        REQUIRE(q.find("\"shortest\":true") == std::string::npos);
        REQUIRE(q.find("\"alternates\"") == std::string::npos);
        REQUIRE(q.find("\"use_roads\":0.05") != std::string::npos);
        REQUIRE(q.find("\"use_hills\":0.50") != std::string::npos);
        REQUIRE(q.find("\"use_living_streets\":0.90") != std::string::npos);
        REQUIRE(q.find("\"use_tracks\":0.30") != std::string::npos);
        REQUIRE(q.find("\"avoid_bad_surfaces\":0.75") != std::string::npos);
        REQUIRE(q.find("\"alley_penalty\":750.0") != std::string::npos);
        REQUIRE(q.find("\"service_penalty\":60.0") != std::string::npos);
        REQUIRE(q.find("\"gate_penalty\":1800.0") != std::string::npos);
        REQUIRE(q.find("\"private_access_penalty\":4500.0") != std::string::npos);
        REQUIRE(q.find("\"steps_factor\":80.00") != std::string::npos);
        REQUIRE(q.find("\"use_ferry\":0.0") != std::string::npos);
        REQUIRE(parse_valhalla_trace_json(q, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
    }

    // 2. ROADS_FAST + ROAD + FLATTEST (use_hills=0.0, alternates=2 on 2-waypoint, ROAD adjustments)
    {
        const auto o = make_opts(TV_ROUTE_COSTING_BICYCLE_ROAD, TV_ROUTE_ROAD_FAST_ROADS,
                                 TV_ROUTE_OPT_FLATTEST, 2u, 100.0);
        const std::string q = build_valhalla_route_request_v2_json(two_wps, o, 350.0, 100.0);
        REQUIRE(q.find("\"radius\":15,\"search_cutoff\":350}") != std::string::npos);
        REQUIRE(q.find("\"alternates\":2") != std::string::npos);
        REQUIRE(q.find("\"bicycle_type\":\"Road\"") != std::string::npos);
        REQUIRE(q.find("\"shortest\":false") != std::string::npos);
        REQUIRE(q.find("\"use_roads\":0.88") != std::string::npos);
        REQUIRE(q.find("\"use_hills\":0.00") != std::string::npos);
        REQUIRE(q.find("\"use_living_streets\":0.20") != std::string::npos);
        REQUIRE(q.find("\"use_tracks\":0.05") != std::string::npos);
        REQUIRE(q.find("\"avoid_bad_surfaces\":1.00") != std::string::npos);
        REQUIRE(q.find("\"alley_penalty\":1200.0") != std::string::npos);
        REQUIRE(q.find("\"service_penalty\":90.0") != std::string::npos);
        REQUIRE(q.find("\"steps_factor\":240.00") != std::string::npos);
        REQUIRE(parse_valhalla_trace_json(q, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);

        // Multi-waypoint (>2) MUST omit alternates even for FLATTEST
        const std::string q3 = build_valhalla_route_request_v2_json(three_wps, o, 350.0, 50.0);
        REQUIRE(q3.find("\"alternates\"") == std::string::npos);
        REQUIRE(parse_valhalla_trace_json(q3, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
    }

    // 3. MIXED_TRAILS + MTB + MORE_FOG (use_hills=0.40, MTB adjustments, alternates=2 on 2-wp)
    {
        const auto o = make_opts(TV_ROUTE_COSTING_BICYCLE_MTB, TV_ROUTE_ROAD_MIXED_TRAILS,
                                 TV_ROUTE_OPT_MORE_FOG, 2u);
        const std::string q = build_valhalla_route_request_v2_json(two_wps, o, 500.0, 50.0);
        REQUIRE(q.find("\"alternates\":2") != std::string::npos);
        REQUIRE(q.find("\"bicycle_type\":\"Mountain\"") != std::string::npos);
        REQUIRE(q.find("\"use_roads\":0.10") != std::string::npos);
        REQUIRE(q.find("\"use_hills\":0.40") != std::string::npos);
        REQUIRE(q.find("\"use_living_streets\":0.85") != std::string::npos);
        REQUIRE(q.find("\"use_tracks\":0.90") != std::string::npos);
        REQUIRE(q.find("\"avoid_bad_surfaces\":0.00") != std::string::npos);
        REQUIRE(q.find("\"alley_penalty\":450.0") != std::string::npos);
        REQUIRE(q.find("\"service_penalty\":30.0") != std::string::npos);
        REQUIRE(q.find("\"gate_penalty\":900.0") != std::string::npos);
        REQUIRE(q.find("\"steps_factor\":35.00") != std::string::npos);
        REQUIRE(parse_valhalla_trace_json(q, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
    }

    // 4. ROAD + MIXED_TRAILS clamps use_tracks <= 0.25 and avoid_bad_surfaces >= 0.45
    {
        const auto o = make_opts(TV_ROUTE_COSTING_BICYCLE_ROAD, TV_ROUTE_ROAD_MIXED_TRAILS,
                                 TV_ROUTE_OPT_FASTEST, 0u);
        const std::string q = build_valhalla_route_request_v2_json(two_wps, o, 500.0, 50.0);
        REQUIRE(q.find("\"use_roads\":0.25") != std::string::npos);
        REQUIRE(q.find("\"use_tracks\":0.25") != std::string::npos);
        REQUIRE(q.find("\"avoid_bad_surfaces\":0.45") != std::string::npos);
    }

    // 5. GRAVEL + BIKE_PATHS_QUIET raises use_tracks to >= 0.50
    {
        const auto o = make_opts(TV_ROUTE_COSTING_BICYCLE_GRAVEL, TV_ROUTE_ROAD_BIKE_PATHS_QUIET,
                                 TV_ROUTE_OPT_MORE_FOG, 1u);
        const std::string q = build_valhalla_route_request_v2_json(two_wps, o, 500.0, 50.0);
        REQUIRE(q.find("\"bicycle_type\":\"Cross\"") != std::string::npos);
        REQUIRE(q.find("\"use_tracks\":0.50") != std::string::npos);
        REQUIRE(q.find("\"alternates\":1") != std::string::npos);
    }

    // 6. Extreme steps_factor (1e300) clamps safely at 10000.0 (no +inf overflow or opts_buf truncation)
    {
        const auto o = make_opts(TV_ROUTE_COSTING_BICYCLE_ROAD, TV_ROUTE_ROAD_FAST_ROADS,
                                 TV_ROUTE_OPT_FASTEST, 0u, 1e300);
        const std::string q = build_valhalla_route_request_v2_json(two_wps, o, 500.0, 1e300);
        REQUIRE(q.find("\"steps_factor\":24000.00") != std::string::npos);
        REQUIRE(q.find("\"use_ferry\":0.0}}}") != std::string::npos);
        REQUIRE(parse_valhalla_trace_json(q, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);

        const std::string v1_q = build_valhalla_route_request_json(two_wps, 500.0, 1e300);
        REQUIRE(v1_q.find("\"steps_factor\":10000.00}") != std::string::npos);
        REQUIRE(parse_valhalla_trace_json(v1_q, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
    }
}

void test_parse_valhalla_route_v2_alternates_and_malformed_guards() {
    const std::vector<tv_route_coord_t> primary_pts = {
        {52.514500, 13.350100}, {52.518200, 13.376100}};
    const std::vector<tv_route_coord_t> alt1_pts = {
        {52.514500, 13.350100}, {52.521000, 13.362000}, {52.518200, 13.376100}};
    const std::vector<tv_route_coord_t> alt2_pts = {
        {52.514500, 13.350100}, {52.510500, 13.364000}, {52.518200, 13.376100}};

    const std::string p_poly = encode_polyline6(primary_pts);
    const std::string a1_poly = encode_polyline6(alt1_pts);
    const std::string a2_poly = encode_polyline6(alt2_pts);

    const std::string full_json =
        "{\"trip\":{\"units\":\"kilometers\",\"summary\":{\"length\":2.10,\"time\":420.0},"
        "\"legs\":[{\"shape\":\"" + json_escape(p_poly) + "\"}]},"
        "\"alternates\":["
        "{\"trip\":{\"units\":\"kilometers\",\"summary\":{\"length\":2.65,\"time\":510.0},"
        "\"legs\":[{\"shape\":\"" + json_escape(a1_poly) + "\"}]}},"
        "{\"trip\":{\"units\":\"kilometers\",\"summary\":{\"length\":2.85,\"time\":540.0},"
        "\"legs\":[{\"shape\":\"" + json_escape(a2_poly) + "\"}]}}]}";

    tv_route_response_t primary{};
    tv_route_response_t alts[2]{};
    uint32_t alt_count = 99u;
    REQUIRE(parse_valhalla_route_json_v2(full_json, primary_pts, &primary, alts, 2u, &alt_count) ==
            TV_ROUTE_OK);
    REQUIRE(alt_count == 2u);
    REQUIRE(std::abs(primary.distance_m - 2100.0) < 0.1);
    REQUIRE(std::abs(alts[0].distance_m - 2650.0) < 0.1);
    REQUIRE(std::abs(alts[0].duration_s - 510.0) < 0.1);
    REQUIRE(alts[0].polyline6 != nullptr && std::string_view(alts[0].polyline6) == a1_poly);
    REQUIRE(std::abs(alts[1].distance_m - 2850.0) < 0.1);
    REQUIRE(alts[1].polyline6 != nullptr && std::string_view(alts[1].polyline6) == a2_poly);
    tv_route_response_free(&primary);
    tv_route_response_free(&alts[0]);
    tv_route_response_free(&alts[1]);

    // Cap at max_alternates = 1
    alt_count = 99u;
    REQUIRE(parse_valhalla_route_json_v2(full_json, primary_pts, &primary, alts, 1u, &alt_count) ==
            TV_ROUTE_OK);
    REQUIRE(alt_count == 1u);
    REQUIRE(alts[1].polyline6 == nullptr);
    tv_route_response_free(&primary);
    tv_route_response_free(&alts[0]);

    // Malformed / null / partial alternates MUST be skipped cleanly without failing primary or leaking
    const std::string noisy_json =
        "{\"trip\":{\"units\":\"kilometers\",\"summary\":{\"length\":2.10,\"time\":420.0},"
        "\"legs\":[{\"shape\":\"" + json_escape(p_poly) + "\"}]},"
        "\"alternates\":[null, 42, {}, {\"trip\":null},"
        "{\"trip\":{\"summary\":{\"length\":-1.0,\"time\":10.0},\"legs\":[{\"shape\":\"\"}]}},"
        "{\"trip\":{\"units\":\"kilometers\",\"summary\":{\"length\":2.65,\"time\":510.0},"
        "\"legs\":[{\"shape\":\"" + json_escape(a1_poly) + "\"}]}}]}";

    alt_count = 99u;
    REQUIRE(parse_valhalla_route_json_v2(noisy_json, primary_pts, &primary, alts, 2u, &alt_count) ==
            TV_ROUTE_OK);
    REQUIRE(alt_count == 1u);
    REQUIRE(std::abs(primary.distance_m - 2100.0) < 0.1);
    REQUIRE(std::abs(alts[0].distance_m - 2650.0) < 0.1);
    tv_route_response_free(&primary);
    tv_route_response_free(&alts[0]);
}

bool is_valid_utf8(std::string_view s) noexcept {
    size_t i = 0u;
    while (i < s.size()) {
        const unsigned char c = static_cast<unsigned char>(s[i]);
        if (c <= 0x7fu) {
            ++i;
        } else if ((c & 0xe0u) == 0xc0u) {
            if (i + 1u >= s.size() || (static_cast<unsigned char>(s[i + 1u]) & 0xc0u) != 0x80u) {
                return false;
            }
            i += 2u;
        } else if ((c & 0xf0u) == 0xe0u) {
            if (i + 2u >= s.size() ||
                (static_cast<unsigned char>(s[i + 1u]) & 0xc0u) != 0x80u ||
                (static_cast<unsigned char>(s[i + 2u]) & 0xc0u) != 0x80u) {
                return false;
            }
            i += 3u;
        } else if ((c & 0xf8u) == 0xf0u) {
            if (i + 3u >= s.size() ||
                (static_cast<unsigned char>(s[i + 1u]) & 0xc0u) != 0x80u ||
                (static_cast<unsigned char>(s[i + 2u]) & 0xc0u) != 0x80u ||
                (static_cast<unsigned char>(s[i + 3u]) & 0xc0u) != 0x80u) {
                return false;
            }
            i += 4u;
        } else {
            return false;
        }
    }
    return true;
}

void test_build_valhalla_route_request_v3_directions_options() {
    const std::vector<tv_route_coord_t> wps = {{55.751000, 37.617000}, {55.762000, 37.635000}};
    tv_route_options_v3_t opts{};
    opts.base.struct_size = static_cast<uint32_t>(sizeof(tv_route_options_v2_t));
    opts.base.bike_costing = TV_ROUTE_COSTING_BICYCLE_CITY;
    opts.base.road_pref = TV_ROUTE_ROAD_BIKE_PATHS_QUIET;
    opts.base.opt_mode = TV_ROUTE_OPT_FASTEST;
    opts.base.search_cutoff_m = 500.0;
    opts.base.steps_factor = 50.0;
    opts.language = static_cast<uint32_t>(TV_ROUTE_LANG_RU);

    tv_route_trace_result_t dummy{};
    const std::string q_ru = build_valhalla_route_request_v3_json(wps, opts, 500.0, 50.0);
    REQUIRE(q_ru.find("\"directions_options\":{\"units\":\"kilometers\",\"language\":\"ru-RU\"}") !=
            std::string::npos);
    REQUIRE(q_ru.find("\"alternates\"") == std::string::npos);
    const std::vector<tv_route_coord_t> loop = {wps[0], wps[1], wps[0]};
    REQUIRE(build_valhalla_route_request_v3_json(loop, opts, 500, 50).find("break_through") == std::string::npos);
    const auto indexed = build_valhalla_route_request_v3_json(loop, opts, 500, 50, true);
    const auto via = indexed.find("break_through");
    REQUIRE(via != std::string::npos && indexed.find("break_through", via + 1) == std::string::npos);
    REQUIRE(build_valhalla_route_request_v3_json(wps, opts, 500, 50, true) == q_ru);
    REQUIRE(parse_valhalla_trace_json(q_ru, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);

    opts.language = static_cast<uint32_t>(TV_ROUTE_LANG_EN);
    const std::string q_en = build_valhalla_route_request_v3_json(wps, opts, 500.0, 50.0);
    REQUIRE(q_en.find("\"directions_options\":{\"units\":\"kilometers\",\"language\":\"en-US\"}") !=
            std::string::npos);
    REQUIRE(parse_valhalla_trace_json(q_en, &dummy) == TV_ROUTE_ERR_NO_SUITABLE_EDGES);
}

void test_parse_valhalla_route_v3_odin_maneuvers_cyrillic_roundabout_and_multileg() {
    // Leg 0: 4 points (indices 0..3)
    const std::vector<tv_route_coord_t> leg0_pts = {
        {55.748000, 37.614000},
        {55.749500, 37.616000},
        {55.751000, 37.618000},
        {55.752500, 37.620000},
    };
    // Leg 1: 3 points starting at EXACT same point as leg0[3] (seam deduplicated -> merged indices 3..5)
    const std::vector<tv_route_coord_t> leg1_pts = {
        {55.752500, 37.620000},
        {55.754000, 37.622500},
        {55.756000, 37.625000},
    };
    // Leg 2: 2 points starting > 1m from leg1[2] (non-deduplicated -> merged indices 6..7)
    const std::vector<tv_route_coord_t> leg2_pts = {
        {55.756500, 37.626000},
        {55.758000, 37.628000},
    };

    const std::string s0 = encode_polyline6(leg0_pts);
    const std::string s1 = encode_polyline6(leg1_pts);
    const std::string s2 = encode_polyline6(leg2_pts);

    const std::string street_ru = "\xD0\x9A\xD1\x80\xD0\xB5\xD0\xBC\xD0\xBB\xD1\x91\xD0\xB2\xD1\x81\xD0\xBA\xD0\xB0\xD1\x8F \xD0\xBD\xD0\xB0\xD0\xB1\xD0\xB5\xD1\x80\xD0\xB5\xD0\xB6\xD0\xBD\xD0\xB0\xD1\x8F";
    const std::string instr_ru = "\xD0\x9F\xD0\xBE\xD0\xB2\xD0\xB5\xD1\x80\xD0\xBD\xD0\xB8\xD1\x82\xD0\xB5 \xD0\xBD\xD0\xB0\xD0\xBF\xD1\x80\xD0\xB0\xD0\xB2\xD0\xBE \xD0\xBD\xD0\xB0 \xD0\x9A\xD1\x80\xD0\xB5\xD0\xBC\xD0\xBB\xD1\x91\xD0\xB2\xD1\x81\xD0\xBA\xD1\x83\xD1\x8E \xD0\xBD\xD0\xB0\xD0\xB1\xD0\xB5\xD1\x80\xD0\xB5\xD0\xB6\xD0\xBD\xD1\x83\xD1\x8E.";
    const std::string rb_instr = "\xD0\x9D\xD0\xB0 \xD0\xBA\xD1\x80\xD1\x83\xD0\xB3\xD0\xBE\xD0\xB2\xD0\xBE\xD0\xBC \xD0\xB4\xD0\xB2\xD0\xB8\xD0\xB6\xD0\xB5\xD0\xBD\xD0\xB8\xD0\xB8 2-\xD0\xB9 \xD1\x81\xD1\x8A\xD0\xB5\xD0\xB7\xD0\xB4.";

    const std::string json =
        "{\"trip\":{\"units\":\"kilometers\",\"summary\":{\"length\":1.85,\"time\":370.0},"
        "\"legs\":["
        "{\"shape\":\"" + json_escape(s0) + "\",\"maneuvers\":["
        "{\"type\":1,\"begin_shape_index\":0,\"end_shape_index\":2,\"length\":0.65,\"time\":130.0,"
        "\"street_names\":[\"" + street_ru + "\"],\"instruction\":\"" + instr_ru + "\"},"
        "{\"type\":26,\"begin_shape_index\":2,\"end_shape_index\":3,\"roundabout_exit_count\":2,"
        "\"length\":0.25,\"time\":50.0,\"verbal_pre_transition_instruction\":\"" + rb_instr + "\"}"
        "]},"
        "{\"shape\":\"" + json_escape(s1) + "\",\"maneuvers\":["
        "{\"type\":10,\"begin_shape_index\":0,\"end_shape_index\":2,\"length\":0.55,\"time\":110.0,"
        "\"street_names\":[\"Tverskaya Street\"],\"instruction\":\"Turn right onto Tverskaya Street.\"}"
        "]},"
        "{\"shape\":\"" + json_escape(s2) + "\",\"maneuvers\":["
        "{\"type\":4,\"begin_shape_index\":1,\"end_shape_index\":1,\"length\":0.0,\"time\":0.0,"
        "\"instruction\":\"Arrived.\"}"
        "]}]}}";

    tv_route_response_v3_t resp{};
    REQUIRE(parse_valhalla_route_json_v3(
                json, {leg0_pts.front(), leg1_pts.front(), leg2_pts.back()}, &resp) == TV_ROUTE_OK);
    REQUIRE(resp.base.point_count == 8u);
    REQUIRE(std::abs(resp.base.distance_m - 1850.0) < 0.1);
    REQUIRE(resp.maneuver_count == 4u);
    REQUIRE(resp.maneuvers != nullptr);

    // Maneuver 0: Cyrillic street name + instruction, leg 0 indices 0..2
    REQUIRE(resp.maneuvers[0].type == 1u);
    REQUIRE(resp.maneuvers[0].begin_shape_index == 0u);
    REQUIRE(resp.maneuvers[0].end_shape_index == 2u);
    REQUIRE(resp.maneuvers[0].roundabout_exit_count == 0u);
    REQUIRE(std::abs(resp.maneuvers[0].length_m - 650.0) < 0.01);
    REQUIRE(std::abs(resp.maneuvers[0].time_s - 130.0) < 0.01);
    REQUIRE(std::string_view(resp.maneuvers[0].street_name) == street_ru);
    REQUIRE(std::string_view(resp.maneuvers[0].instruction) == instr_ru);

    // Maneuver 1: Roundabout exit count = 2, empty street_name, verbal fallback
    REQUIRE(resp.maneuvers[1].type == 26u);
    REQUIRE(resp.maneuvers[1].begin_shape_index == 2u);
    REQUIRE(resp.maneuvers[1].end_shape_index == 3u);
    REQUIRE(resp.maneuvers[1].roundabout_exit_count == 2u);
    REQUIRE(std::abs(resp.maneuvers[1].length_m - 250.0) < 0.01);
    REQUIRE(resp.maneuvers[1].street_name[0] == '\0');
    REQUIRE(std::string_view(resp.maneuvers[1].instruction) == rb_instr);

    // Maneuver 2: Leg 1 deduplicated seam -> offset 3 (0..2 -> 3..5)
    REQUIRE(resp.maneuvers[2].type == 10u);
    REQUIRE(resp.maneuvers[2].begin_shape_index == 3u);
    REQUIRE(resp.maneuvers[2].end_shape_index == 5u);
    REQUIRE(std::string_view(resp.maneuvers[2].street_name) == "Tverskaya Street");

    // Maneuver 3: Leg 2 non-deduplicated seam -> offset 6 (1..1 -> 7..7)
    REQUIRE(resp.maneuvers[3].type == 4u);
    REQUIRE(resp.maneuvers[3].begin_shape_index == 7u);
    REQUIRE(resp.maneuvers[3].end_shape_index == 7u);

    tv_route_response_v3_free(&resp);
    REQUIRE(resp.maneuvers == nullptr);
    REQUIRE(resp.maneuver_count == 0u);
    REQUIRE(resp.base.polyline6 == nullptr);
    // Idempotent double-free and NULL free
    tv_route_response_v3_free(&resp);
    tv_route_response_v3_free(nullptr);
}

void test_utf8_boundary_truncation_and_maneuver_cap() {
    // 70 copies of 2-byte Cyrillic "Ж" (0xD0 0x96) = 140 bytes -> crosses 127-byte boundary cleanly at 126 bytes
    std::string long_cyrillic;
    for (int i = 0; i < 70; ++i) {
        long_cyrillic += "\xD0\x96";
    }
    char name_buf[128]{};
    copy_utf8_truncated(long_cyrillic, name_buf, sizeof(name_buf));
    const size_t name_len = std::strlen(name_buf);
    REQUIRE(name_len == 126u);
    REQUIRE(is_valid_utf8(std::string_view(name_buf, name_len)));

    // 1 ASCII byte + 127 copies of 2-byte Cyrillic = 255 bytes exact fit, +1 more = 257 bytes -> truncates at 255
    std::string mixed = "A";
    for (int i = 0; i < 130; ++i) {
        mixed += "\xD0\xAF";
    }
    char instr_buf[256]{};
    copy_utf8_truncated(mixed, instr_buf, sizeof(instr_buf));
    const size_t instr_len = std::strlen(instr_buf);
    REQUIRE(instr_len == 255u);
    REQUIRE(is_valid_utf8(std::string_view(instr_buf, instr_len)));

    // 4-byte UTF-8 right on the 127-byte boundary (125 ASCII + 4-byte emoji = 129 bytes -> truncates to 125)
    std::string emoji_edge(125u, 'x');
    emoji_edge += "\xF0\x9F\x9A\xB2";
    copy_utf8_truncated(emoji_edge, name_buf, sizeof(name_buf));
    REQUIRE(std::strlen(name_buf) == 125u);
    REQUIRE(is_valid_utf8(name_buf));

    // Verify maneuver cap at TV_ROUTE_MAX_MANEUVERS (4096)
    const std::string poly = encode_polyline6({{55.75, 37.61}, {55.76, 37.62}});
    std::string many_json =
        "{\"trip\":{\"units\":\"kilometers\",\"summary\":{\"length\":1.0,\"time\":100.0},"
        "\"legs\":[{\"shape\":\"" + json_escape(poly) + "\",\"maneuvers\":[";
    for (size_t i = 0u; i < TV_ROUTE_MAX_MANEUVERS + 25u; ++i) {
        if (i > 0u) many_json += ",";
        many_json += "{\"type\":8,\"begin_shape_index\":0,\"end_shape_index\":1,\"length\":0.01,\"time\":1.0}";
    }
    many_json += "]}]}}";

    tv_route_response_v3_t resp{};
    REQUIRE(parse_valhalla_route_json_v3(many_json, {{55.75, 37.61}, {55.76, 37.62}}, &resp) == TV_ROUTE_OK);
    REQUIRE(resp.maneuver_count == TV_ROUTE_MAX_MANEUVERS);
    tv_route_response_v3_free(&resp);
}

void test_odin_maneuver_type_range_0_to_43_and_out_of_range_to_none() {
    const std::string poly = encode_polyline6({{55.75, 37.61}, {55.76, 37.62}});
    const std::string json =
        "{\"trip\":{\"units\":\"kilometers\",\"summary\":{\"length\":1.0,\"time\":100.0},"
        "\"legs\":[{\"shape\":\"" + json_escape(poly) + "\",\"maneuvers\":["
        "{\"type\":40,\"begin_shape_index\":0,\"end_shape_index\":1,\"length\":0.1,\"time\":10.0},"
        "{\"type\":43,\"begin_shape_index\":0,\"end_shape_index\":1,\"length\":0.1,\"time\":10.0},"
        "{\"type\":99,\"begin_shape_index\":0,\"end_shape_index\":1,\"length\":0.1,\"time\":10.0},"
        "{\"type\":-1,\"begin_shape_index\":0,\"end_shape_index\":1,\"length\":0.1,\"time\":10.0}"
        "]}]}}";

    tv_route_response_v3_t resp{};
    REQUIRE(parse_valhalla_route_json_v3(json, {{55.75, 37.61}, {55.76, 37.62}}, &resp) == TV_ROUTE_OK);
    REQUIRE(resp.maneuver_count == 4u);
    REQUIRE(resp.maneuvers[0].type == 40u); // kStepsEnter preserved
    REQUIRE(resp.maneuvers[1].type == 43u); // kElevatorExit preserved
    REQUIRE(resp.maneuvers[2].type == 0u);  // >43 maps to kNone (0), never clamped to 38/43
    REQUIRE(resp.maneuvers[3].type == 0u);  // <0 maps to kNone (0)
    tv_route_response_v3_free(&resp);
}

void test_normalize_ru_start_cardinal_preposition() {
    static constexpr const char* kBadPrefix =
        "\xD0\x94\xD0\xB2\xD0\xB8\xD0\xB3\xD0\xB0\xD0\xB9\xD1\x82\xD0\xB5\xD1\x81\xD1\x8C \xD0\xBF\xD0\xBE ";
    static constexpr const char* kGoodPrefix =
        "\xD0\x94\xD0\xB2\xD0\xB8\xD0\xB3\xD0\xB0\xD0\xB9\xD1\x82\xD0\xB5\xD1\x81\xD1\x8C \xD0\xBD\xD0\xB0 ";
    static constexpr const char* kFollowPrefix = " \xD0\xBF\xD0\xBE ";
    static constexpr const char* kFollowThen =
        ". \xD0\xA1\xD0\xBB\xD0\xB5\xD0\xB4\xD1\x83\xD0\xB9\xD1\x82\xD0\xB5 \xD0\xB4\xD0\xB0\xD0\xBB\xD0\xB5\xD0\xB5 \xD0\xBF\xD0\xBE ";
    static constexpr const char* kStreet =
        "\xD1\x83\xD0\xBB\xD0\xB8\xD1\x86\xD0\xB0 \xD0\xA1\xD0\xB2\xD0\xBE\xD0\xB1\xD0\xBE\xD0\xB4\xD1\x8B";
    static constexpr const char* kBeginStreet =
        "\xD1\x83\xD0\xBB\xD0\xB8\xD1\x86\xD0\xB0 \xD0\x9B\xD0\xB5\xD0\xBD\xD0\xB8\xD0\xBD\xD0\xB0";
    static constexpr const char* kNextStreet =
        "\xD0\xBF\xD1\x80\xD0\xBE\xD1\x81\xD0\xBF\xD0\xB5\xD0\xBA\xD1\x82 \xD0\x9C\xD0\xB8\xD1\x80\xD0\xB0";
    static constexpr const char* kCardinals[8] = {
        "\xD1\x81\xD0\xB5\xD0\xB2\xD0\xB5\xD1\x80",
        "\xD1\x81\xD0\xB5\xD0\xB2\xD0\xB5\xD1\x80\xD0\xBE-\xD0\xB2\xD0\xBE\xD1\x81\xD1\x82\xD0\xBE\xD0\xBA",
        "\xD0\xB2\xD0\xBE\xD1\x81\xD1\x82\xD0\xBE\xD0\xBA",
        "\xD1\x8E\xD0\xB3\xD0\xBE-\xD0\xB2\xD0\xBE\xD1\x81\xD1\x82\xD0\xBE\xD0\xBA",
        "\xD1\x8E\xD0\xB3",
        "\xD1\x8E\xD0\xB3\xD0\xBE-\xD0\xB7\xD0\xB0\xD0\xBF\xD0\xB0\xD0\xB4",
        "\xD0\xB7\xD0\xB0\xD0\xBF\xD0\xB0\xD0\xB4",
        "\xD1\x81\xD0\xB5\xD0\xB2\xD0\xB5\xD1\x80\xD0\xBE-\xD0\xB7\xD0\xB0\xD0\xBF\xD0\xB0\xD0\xB4",
    };

    const std::string poly = encode_polyline6({{55.7600, 37.4862}, {55.7600, 37.5150}});
    const std::vector<tv_route_coord_t> wps = {{55.7600, 37.4862}, {55.7600, 37.5150}};

    auto parse_one = [&](uint32_t type, const std::string& field, const std::string& text) -> std::string {
        const std::string json =
            "{\"trip\":{\"units\":\"kilometers\",\"summary\":{\"length\":0.9,\"time\":180.0},"
            "\"legs\":[{\"shape\":\"" + json_escape(poly) + "\",\"maneuvers\":[{"
            "\"type\":" + std::to_string(type) + ",\"begin_shape_index\":0,\"end_shape_index\":1,"
            "\"length\":0.9,\"time\":180.0,\"street_names\":[\"E12412\"],\"" +
            field + "\":\"" + json_escape(text) + "\"}]}]}}";
        tv_route_response_v3_t resp{};
        REQUIRE(parse_valhalla_route_json_v3(json, wps, &resp) == TV_ROUTE_OK);
        REQUIRE(resp.maneuver_count == 1u);
        std::string got(resp.maneuvers[0].instruction);
        REQUIRE(std::string_view(resp.maneuvers[0].street_name) == "E12412");
        tv_route_response_v3_free(&resp);
        return got;
    };

    // Exact QA UI-1 repro
    const std::string bad_east = std::string(kBadPrefix) + kCardinals[2] + kFollowPrefix + "E12412.";
    const std::string good_east = std::string(kGoodPrefix) + kCardinals[2] + kFollowPrefix + "E12412.";
    const std::string parsed_east = parse_one(1u, "instruction", bad_east);
    REQUIRE(parsed_east == good_east);
    REQUIRE(parsed_east.find(std::string("\xD0\xBF\xD0\xBE ") + kCardinals[2]) == std::string::npos);

    // All 8 Russian cardinals across Valhalla ru-RU.json start phrases 16, 17, 18
    for (const char* dir : kCardinals) {
        const std::string p16_bad = std::string(kBadPrefix) + dir + ".";
        const std::string p16_good = std::string(kGoodPrefix) + dir + ".";
        REQUIRE(parse_one(1u, "instruction", p16_bad) == p16_good);

        const std::string p17_bad = std::string(kBadPrefix) + dir + kFollowPrefix + kStreet + ".";
        const std::string p17_good = std::string(kGoodPrefix) + dir + kFollowPrefix + kStreet + ".";
        REQUIRE(parse_one(2u, "instruction", p17_bad) == p17_good);

        const std::string p18_bad =
            std::string(kBadPrefix) + dir + kFollowPrefix + kBeginStreet + kFollowThen + kNextStreet + ".";
        const std::string p18_good =
            std::string(kGoodPrefix) + dir + kFollowPrefix + kBeginStreet + kFollowThen + kNextStreet + ".";
        REQUIRE(parse_one(3u, "verbal_pre_transition_instruction", p18_bad) == p18_good);
    }

    // Negative guards: street names, inflections, capitalized names, non-start types, en-US
    const std::vector<std::pair<uint32_t, std::string>> unchanged = {
        {1u, "\xD0\x94\xD0\xB2\xD0\xB8\xD0\xB3\xD0\xB0\xD0\xB9\xD1\x82\xD0\xB5\xD1\x81\xD1\x8C \xD0\xBF\xD0\xBE \xD1\x83\xD0\xBB. \xD0\xA1\xD0\xB2\xD0\xBE\xD0\xB1\xD0\xBE\xD0\xB4\xD1\x8B."},
        {1u, "\xD0\x94\xD0\xB2\xD0\xB8\xD0\xB3\xD0\xB0\xD0\xB9\xD1\x82\xD0\xB5\xD1\x81\xD1\x8C \xD0\xBF\xD0\xBE \xD0\x92\xD0\xBE\xD1\x81\xD1\x82\xD0\xBE\xD0\xBA."},
        {1u, "\xD0\x94\xD0\xB2\xD0\xB8\xD0\xB3\xD0\xB0\xD0\xB9\xD1\x82\xD0\xB5\xD1\x81\xD1\x8C \xD0\xBF\xD0\xBE \xD0\xB2\xD0\xBE\xD1\x81\xD1\x82\xD0\xBE\xD1\x87\xD0\xBD\xD0\xBE\xD0\xB9 \xD0\xBD\xD0\xB0\xD0\xB1\xD0\xB5\xD1\x80\xD0\xB5\xD0\xB6\xD0\xBD\xD0\xBE\xD0\xB9."},
        {1u, "\xD0\x94\xD0\xB2\xD0\xB8\xD0\xB3\xD0\xB0\xD0\xB9\xD1\x82\xD0\xB5\xD1\x81\xD1\x8C \xD0\xBF\xD0\xBE \xD1\x81\xD0\xB5\xD0\xB2\xD0\xB5\xD1\x80\xD1\x83."},
        {1u, "\xD0\x94\xD0\xB2\xD0\xB8\xD0\xB3\xD0\xB0\xD0\xB9\xD1\x82\xD0\xB5\xD1\x81\xD1\x8C \xD0\xBF\xD0\xBE \xD1\x81\xD0\xB5\xD0\xB2\xD0\xB5\xD1\x80-\xD1\x83\xD0\xBB\xD0\xB8\xD1\x86\xD0\xB5."},
        {8u, bad_east},
        {10u, bad_east},
        {1u, "Head east on E12412."},
    };
    for (const auto& [type, text] : unchanged) {
        REQUIRE(parse_one(type, "instruction", text) == text);
    }
}

void test_local_bicycle_index_binding() {
    namespace fs = std::filesystem;
    const auto dir = fs::temp_directory_path() / ("access-fixture-" + std::to_string(::getpid()));
    REQUIRE(fs::create_directory(dir));
    const auto path = (dir / "routing.tar").string();
    auto sha = [](const std::string& data) {
        Sha256 hash;
        hash.update(data);
        return hash.finalize();
    };
    auto write = [&](const std::string& bytes) {
        std::ofstream(path + ".tvba", std::ios::binary) << bytes;
        return "tvba1-" + Sha256::to_hex(sha(bytes));
    };
    std::ofstream(path) << "archive";
    const auto graph = sha("tiles");
    std::string bytes(160 + 32 + 48, 0);
    bytes.replace(0, 8, "TVBA0001");
    auto* buf = reinterpret_cast<uint8_t*>(bytes.data());
    encode_le_u32(30903, buf + 8);
    encode_le_u32(1, buf + 12);
    encode_le_u32(1, buf + 16);
    encode_le_u32(2, buf + 20);
    encode_le_u32(30, buf + 28);
    const auto lua = "78e9a0ba023c6e1a036ee587fce0a5958f1cff929995b5346582c3e85283f437";
    for (size_t i = 0; i < 32; ++i) {
        buf[32+i] = static_cast<uint8_t>(std::stoul(std::string(lua + 2*i, 2), nullptr, 16));
    }
    std::memcpy(buf + 64, sha("source").data(), 32);
    std::memcpy(buf + 96, sha("archive").data(), 32);
    std::memcpy(buf + 128, graph.data(), 32);
    encode_le_u64(42, buf + 160);
    encode_le_u64(1, buf + 168);
    encode_le_u64(2, buf + 176);
    encode_le_u32(9, buf + 184);
    encode_le_u32(4, buf + 188);
    for (size_t i = 0; i < 2; ++i) {
        auto* n = buf + 192 + i * 24;
        encode_le_u64(i + 1, n);
        encode_le_u32(static_cast<uint32_t>(i * 10000000), n + 8);
        encode_le_u32(9, n + 16);
        encode_le_u32(9, n + 20);
    }
    const auto epoch = write(bytes);
    BicycleIndex proof;
    REQUIRE(proof.load(path, epoch, graph));
    REQUIRE(proof.verify_contents(path, epoch, graph));
    REQUIRE(!proof.verify_contents(path, epoch, sha("other graph")));
    REQUIRE(!proof.verify_contents(path, "another epoch", graph));
    REQUIRE(proof.traversal(42, true, 0, 0, 1, 0).edge == TV_ROUTE_ACCESS_VERIFIED);
    REQUIRE(proof.traversal(42, false, 1, 0, 0, 0).edge == TV_ROUTE_ACCESS_DIRECTION);
    REQUIRE(proof.traversal(43, true, 0, 0, 1, 0).edge == TV_ROUTE_ACCESS_INCOMPLETE);
    REQUIRE(proof.traversal(42, true, 0, 0, 0, 1).edge == TV_ROUTE_ACCESS_INCOMPLETE);
    REQUIRE(!BicycleIndex{}.load(path, epoch, sha("other tiles")));
    REQUIRE(!BicycleIndex{}.load(path, "tvba1-" + Sha256::to_hex(sha("new")), graph));
    const auto stamp = fs::last_write_time(path + ".tvba");
    auto wet = bytes;
    wet[184] = TV_ROUTE_ACCESS_CONDITIONAL;
    std::ofstream(path + ".next", std::ios::binary) << wet;
    fs::last_write_time(path + ".next", stamp);
    fs::rename(path + ".next", path + ".tvba");
    REQUIRE(fs::file_size(path + ".tvba") == bytes.size());
    REQUIRE(fs::last_write_time(path + ".tvba") == stamp);
    REQUIRE(!proof.verify_contents(path, epoch, graph));
    REQUIRE(!BicycleIndex{}.load(path, epoch, graph));
    REQUIRE(proof.load(path, write(bytes), graph));
    const auto raw_stamp = fs::last_write_time(path);
    std::ofstream(path) << "changed";
    fs::last_write_time(path, raw_stamp);
    REQUIRE(!proof.verify_contents(path, epoch, graph));
    REQUIRE(!proof.current(path, epoch));
    REQUIRE(!BicycleIndex{}.load(path, epoch, graph));
    std::ofstream(path) << "archive";
    REQUIRE(!BicycleIndex{}.load(path, write(""), graph));
    REQUIRE(!BicycleIndex{}.load(path, write(bytes.substr(0, 192)), graph));
    encode_le_u32(2, buf + 12);
    REQUIRE(!BicycleIndex{}.load(path, write(bytes), graph));
    fs::remove(path + ".tvba");
    REQUIRE(!BicycleIndex{}.load(path, epoch, graph));
    fs::remove(path);
    fs::remove(dir);
}

} // namespace

int main() {
    try {
        test_local_bicycle_index_binding();
        test_polyline6_roundtrip();
        test_parse_valhalla_route_preserves_detour_distance_and_duration();
        test_parse_valhalla_locate_and_171_empty_edges();
        test_parse_valhalla_trace_attributes();
        test_build_valhalla_config_json_complete();
        test_build_valhalla_request_json_schemas();
        test_build_valhalla_route_request_v2_matrix();
        test_parse_valhalla_route_v2_alternates_and_malformed_guards();
        test_build_valhalla_route_request_v3_directions_options();
        test_parse_valhalla_route_v3_odin_maneuvers_cyrillic_roundabout_and_multileg();
        test_utf8_boundary_truncation_and_maneuver_cap();
        test_odin_maneuver_type_range_0_to_43_and_out_of_range_to_none();
        test_normalize_ru_start_cardinal_preposition();
        std::printf("offline-routing-core Valhalla JSON parser regression tests: PASS\n");
        return EXIT_SUCCESS;
    } catch (const std::exception& e) {
        std::fprintf(stderr, "TEST FAILED: uncaught exception: %s\n", e.what());
        return EXIT_FAILURE;
    }
}
