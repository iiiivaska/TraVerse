#include "route_internal.hpp"

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <exception>
#include <string>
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

} // namespace

int main() {
    try {
        test_polyline6_roundtrip();
        test_parse_valhalla_route_preserves_detour_distance_and_duration();
        test_parse_valhalla_locate_and_171_empty_edges();
        test_parse_valhalla_trace_attributes();
        test_build_valhalla_config_json_complete();
        test_build_valhalla_request_json_schemas();
        test_build_valhalla_route_request_v2_matrix();
        test_parse_valhalla_route_v2_alternates_and_malformed_guards();
        std::printf("offline-routing-core Valhalla JSON parser regression tests: PASS\n");
        return EXIT_SUCCESS;
    } catch (const std::exception& e) {
        std::fprintf(stderr, "TEST FAILED: uncaught exception: %s\n", e.what());
        return EXIT_FAILURE;
    }
}
