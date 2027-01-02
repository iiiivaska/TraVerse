#include "route_internal.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <map>
#include <set>
#include <string>
#include <string_view>
#include <unordered_set>
#include <utility>
#include <variant>
#include <vector>

namespace traverse::route::detail {

namespace {

constexpr size_t kMaxJsonDepth = 32u;

struct JsonValue;
using JsonArray = std::vector<JsonValue>;
using JsonObject = std::map<std::string, JsonValue, std::less<>>;

struct JsonValue {
    std::variant<std::nullptr_t, bool, double, std::string, JsonArray, JsonObject> data = nullptr;

    [[nodiscard]] bool is_object() const noexcept { return std::holds_alternative<JsonObject>(data); }
    [[nodiscard]] bool is_array() const noexcept { return std::holds_alternative<JsonArray>(data); }
    [[nodiscard]] bool is_string() const noexcept { return std::holds_alternative<std::string>(data); }
    [[nodiscard]] bool is_number() const noexcept { return std::holds_alternative<double>(data); }

    [[nodiscard]] const JsonObject* as_object() const noexcept { return std::get_if<JsonObject>(&data); }
    [[nodiscard]] const JsonArray* as_array() const noexcept { return std::get_if<JsonArray>(&data); }
    [[nodiscard]] const std::string* as_string() const noexcept { return std::get_if<std::string>(&data); }
    [[nodiscard]] const double* as_number() const noexcept { return std::get_if<double>(&data); }

    [[nodiscard]] const JsonValue* find(std::string_view key) const noexcept {
        const auto* obj = as_object();
        if (obj == nullptr) {
            return nullptr;
        }
        auto it = obj->find(key);
        return it == obj->end() ? nullptr : &it->second;
    }
};

class JsonParser {
public:
    explicit JsonParser(std::string_view input) noexcept : input_(input) {}

    bool parse(JsonValue& out) {
        skip_ws();
        if (!parse_value(out, 0u)) {
            return false;
        }
        skip_ws();
        return pos_ == input_.size();
    }

private:
    void skip_ws() noexcept {
        while (pos_ < input_.size()) {
            const char c = input_[pos_];
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                ++pos_;
            } else {
                break;
            }
        }
    }

    bool parse_value(JsonValue& out, size_t depth) {
        if (depth > kMaxJsonDepth || pos_ >= input_.size()) {
            return false;
        }
        skip_ws();
        if (pos_ >= input_.size()) {
            return false;
        }
        const char c = input_[pos_];
        if (c == '{') {
            return parse_object(out, depth + 1u);
        }
        if (c == '[') {
            return parse_array(out, depth + 1u);
        }
        if (c == '"') {
            std::string s;
            if (!parse_string(s)) {
                return false;
            }
            out.data = std::move(s);
            return true;
        }
        if (c == 't' && input_.substr(pos_, 4u) == "true") {
            pos_ += 4u;
            out.data = true;
            return true;
        }
        if (c == 'f' && input_.substr(pos_, 5u) == "false") {
            pos_ += 5u;
            out.data = false;
            return true;
        }
        if (c == 'n' && input_.substr(pos_, 4u) == "null") {
            pos_ += 4u;
            out.data = nullptr;
            return true;
        }
        if (c == '-' || (c >= '0' && c <= '9')) {
            double num = 0.0;
            if (!parse_number(num)) {
                return false;
            }
            out.data = num;
            return true;
        }
        return false;
    }

    bool parse_object(JsonValue& out, size_t depth) {
        ++pos_; // '{'
        JsonObject obj;
        skip_ws();
        if (pos_ < input_.size() && input_[pos_] == '}') {
            ++pos_;
            out.data = std::move(obj);
            return true;
        }
        while (pos_ < input_.size()) {
            skip_ws();
            if (pos_ >= input_.size() || input_[pos_] != '"') {
                return false;
            }
            std::string key;
            if (!parse_string(key)) {
                return false;
            }
            skip_ws();
            if (pos_ >= input_.size() || input_[pos_] != ':') {
                return false;
            }
            ++pos_;
            JsonValue val;
            if (!parse_value(val, depth)) {
                return false;
            }
            obj.insert_or_assign(std::move(key), std::move(val));
            skip_ws();
            if (pos_ >= input_.size()) {
                return false;
            }
            if (input_[pos_] == '}') {
                ++pos_;
                out.data = std::move(obj);
                return true;
            }
            if (input_[pos_] != ',') {
                return false;
            }
            ++pos_;
        }
        return false;
    }

    bool parse_array(JsonValue& out, size_t depth) {
        ++pos_; // '['
        JsonArray arr;
        skip_ws();
        if (pos_ < input_.size() && input_[pos_] == ']') {
            ++pos_;
            out.data = std::move(arr);
            return true;
        }
        while (pos_ < input_.size()) {
            JsonValue elem;
            if (!parse_value(elem, depth)) {
                return false;
            }
            arr.push_back(std::move(elem));
            skip_ws();
            if (pos_ >= input_.size()) {
                return false;
            }
            if (input_[pos_] == ']') {
                ++pos_;
                out.data = std::move(arr);
                return true;
            }
            if (input_[pos_] != ',') {
                return false;
            }
            ++pos_;
        }
        return false;
    }

    static bool parse_hex4(std::string_view hex, uint32_t& out) noexcept {
        if (hex.size() != 4u) {
            return false;
        }
        uint32_t v = 0u;
        for (char c : hex) {
            v <<= 4u;
            if (c >= '0' && c <= '9') {
                v |= static_cast<uint32_t>(c - '0');
            } else if (c >= 'a' && c <= 'f') {
                v |= static_cast<uint32_t>(c - 'a' + 10);
            } else if (c >= 'A' && c <= 'F') {
                v |= static_cast<uint32_t>(c - 'A' + 10);
            } else {
                return false;
            }
        }
        out = v;
        return true;
    }

    static void append_utf8(std::string& out, uint32_t cp) {
        if (cp <= 0x7fu) {
            out.push_back(static_cast<char>(cp));
        } else if (cp <= 0x7ffu) {
            out.push_back(static_cast<char>(0xc0u | ((cp >> 6u) & 0x1fu)));
            out.push_back(static_cast<char>(0x80u | (cp & 0x3fu)));
        } else if (cp <= 0xffffu) {
            out.push_back(static_cast<char>(0xe0u | ((cp >> 12u) & 0x0fu)));
            out.push_back(static_cast<char>(0x80u | ((cp >> 6u) & 0x3fu)));
            out.push_back(static_cast<char>(0x80u | (cp & 0x3fu)));
        } else if (cp <= 0x10ffffu) {
            out.push_back(static_cast<char>(0xf0u | ((cp >> 18u) & 0x07u)));
            out.push_back(static_cast<char>(0x80u | ((cp >> 12u) & 0x3fu)));
            out.push_back(static_cast<char>(0x80u | ((cp >> 6u) & 0x3fu)));
            out.push_back(static_cast<char>(0x80u | (cp & 0x3fu)));
        }
    }

    bool parse_string(std::string& out) {
        ++pos_; // '"'
        out.clear();
        while (pos_ < input_.size()) {
            const char c = input_[pos_++];
            if (c == '"') {
                return true;
            }
            if (static_cast<unsigned char>(c) < 0x20u) {
                return false;
            }
            if (c != '\\') {
                out.push_back(c);
                continue;
            }
            if (pos_ >= input_.size()) {
                return false;
            }
            const char esc = input_[pos_++];
            switch (esc) {
                case '"':
                case '\\':
                case '/':
                    out.push_back(esc);
                    break;
                case 'b':
                    out.push_back('\b');
                    break;
                case 'f':
                    out.push_back('\f');
                    break;
                case 'n':
                    out.push_back('\n');
                    break;
                case 'r':
                    out.push_back('\r');
                    break;
                case 't':
                    out.push_back('\t');
                    break;
                case 'u': {
                    if (input_.size() - pos_ < 4u) {
                        return false;
                    }
                    uint32_t cp = 0u;
                    if (!parse_hex4(input_.substr(pos_, 4u), cp)) {
                        return false;
                    }
                    pos_ += 4u;
                    if (cp >= 0xd800u && cp <= 0xdbffu) {
                        if (input_.size() - pos_ < 6u || input_[pos_] != '\\' || input_[pos_ + 1u] != 'u') {
                            return false;
                        }
                        uint32_t low = 0u;
                        if (!parse_hex4(input_.substr(pos_ + 2u, 4u), low) ||
                            low < 0xdc00u || low > 0xdfffu) {
                            return false;
                        }
                        pos_ += 6u;
                        cp = 0x10000u + (((cp - 0xd800u) << 10u) | (low - 0xdc00u));
                    } else if (cp >= 0xdc00u && cp <= 0xdfffu) {
                        return false;
                    }
                    append_utf8(out, cp);
                    break;
                }
                default:
                    return false;
            }
        }
        return false;
    }

    bool parse_number(double& out) noexcept {
        const size_t start = pos_;
        bool neg = false;
        if (pos_ < input_.size() && input_[pos_] == '-') {
            neg = true;
            ++pos_;
        }
        if (pos_ >= input_.size() || input_[pos_] < '0' || input_[pos_] > '9') {
            return false;
        }
        double mantissa = 0.0;
        if (input_[pos_] == '0') {
            ++pos_;
        } else {
            while (pos_ < input_.size() && input_[pos_] >= '0' && input_[pos_] <= '9') {
                mantissa = mantissa * 10.0 + static_cast<double>(input_[pos_] - '0');
                ++pos_;
            }
        }
        if (pos_ < input_.size() && input_[pos_] == '.') {
            ++pos_;
            if (pos_ >= input_.size() || input_[pos_] < '0' || input_[pos_] > '9') {
                return false;
            }
            double scale = 0.1;
            while (pos_ < input_.size() && input_[pos_] >= '0' && input_[pos_] <= '9') {
                mantissa += static_cast<double>(input_[pos_] - '0') * scale;
                scale *= 0.1;
                ++pos_;
            }
        }
        int exp_val = 0;
        if (pos_ < input_.size() && (input_[pos_] == 'e' || input_[pos_] == 'E')) {
            ++pos_;
            bool exp_neg = false;
            if (pos_ < input_.size() && (input_[pos_] == '+' || input_[pos_] == '-')) {
                exp_neg = (input_[pos_] == '-');
                ++pos_;
            }
            if (pos_ >= input_.size() || input_[pos_] < '0' || input_[pos_] > '9') {
                return false;
            }
            while (pos_ < input_.size() && input_[pos_] >= '0' && input_[pos_] <= '9') {
                if (exp_val < 1000) {
                    exp_val = exp_val * 10 + (input_[pos_] - '0');
                }
                ++pos_;
            }
            if (exp_neg) {
                exp_val = -exp_val;
            }
        }
        if (pos_ == start) {
            return false;
        }
        double val = (exp_val == 0) ? mantissa : mantissa * std::pow(10.0, static_cast<double>(exp_val));
        if (neg) {
            val = -val;
        }
        if (!std::isfinite(val)) {
            return false;
        }
        out = val;
        return true;
    }

    std::string_view input_;
    size_t pos_ = 0u;
};

bool decode_signed_polyline_value(std::string_view encoded, size_t& pos, int64_t& out_delta) noexcept {
    uint64_t result = 0u;
    unsigned shift = 0u;
    while (pos < encoded.size()) {
        const int raw = static_cast<unsigned char>(encoded[pos++]) - 63;
        if (raw < 0) {
            return false;
        }
        const uint64_t byte_val = static_cast<uint64_t>(raw);
        if (shift >= 60u) {
            return false;
        }
        result |= (byte_val & 0x1fu) << shift;
        shift += 5u;
        if ((byte_val & 0x20u) == 0u) {
            const int64_t signed_val =
                (result & 1u) != 0u ? -static_cast<int64_t>((result >> 1u) + 1u)
                                    : static_cast<int64_t>(result >> 1u);
            out_delta = signed_val;
            return true;
        }
    }
    return false;
}

double unit_length_to_meters(const JsonValue& container) noexcept {
    if (const auto* u = container.find("units")) {
        if (const auto* s = u->as_string()) {
            if (*s == "miles" || *s == "mi") {
                return 1609.344;
            }
        }
    }
    return 1000.0; // Valhalla defaults to kilometers
}

std::string escape_json_string(std::string_view input) {
    std::string out;
    out.reserve(input.size() + 8u);
    for (unsigned char c : input) {
        switch (c) {
            case '"':
                out += "\\\"";
                break;
            case '\\':
                out += "\\\\";
                break;
            case '\b':
                out += "\\b";
                break;
            case '\f':
                out += "\\f";
                break;
            case '\n':
                out += "\\n";
                break;
            case '\r':
                out += "\\r";
                break;
            case '\t':
                out += "\\t";
                break;
            default:
                if (c < 0x20u) {
                    char buf[8]{};
                    std::snprintf(buf, sizeof(buf), "\\u%04x", static_cast<unsigned>(c));
                    out += buf;
                } else {
                    out.push_back(static_cast<char>(c));
                }
                break;
        }
    }
    return out;
}

} // namespace

std::string build_valhalla_config_json(std::string_view tiles_tar_path) {
    const std::string escaped_tar = escape_json_string(tiles_tar_path);
    std::string cfg;
    cfg.reserve(2600u);
    cfg += "{";
    cfg += "\"additional_data\":{\"elevation\":\"\"},";
    cfg += "\"mjolnir\":{";
    cfg += "\"tile_extract\":\"" + escaped_tar + "\",";
    cfg += "\"tile_dir\":\"\",";
    cfg += "\"traffic_extract\":\"\",";
    cfg += "\"admin\":\"\",";
    cfg += "\"timezone\":\"\",";
    cfg += "\"landmarks\":\"\",";
    cfg += "\"use_lru_mem_cache\":false,";
    cfg += "\"lru_mem_cache_hard_control\":false,";
    cfg += "\"max_cache_size\":67108864,";
    cfg += "\"logging\":{\"type\":\"\"}";
    cfg += "},";
    cfg += "\"loki\":{";
    cfg += "\"actions\":[\"locate\",\"route\",\"trace_attributes\"],";
    cfg += "\"use_connectivity\":true,";
    cfg += "\"logging\":{\"type\":\"\"},";
    cfg += "\"service_defaults\":{";
    cfg += "\"minimum_reachability\":50,";
    cfg += "\"radius\":0,";
    cfg += "\"search_cutoff\":500,";
    cfg += "\"node_snap_tolerance\":5,";
    cfg += "\"street_side_tolerance\":5,";
    cfg += "\"street_side_max_distance\":1000,";
    cfg += "\"heading_tolerance\":60,";
    cfg += "\"mvt_min_zoom_road_class\":[7,7,8,11,11,12,13,14],";
    cfg += "\"mvt_cache_dir\":\"\",";
    cfg += "\"mvt_cache_min_zoom\":11,";
    cfg += "\"mvt_max_age\":\"1800\"";
    cfg += "}";
    cfg += "},";
    cfg += "\"thor\":{";
    cfg += "\"logging\":{\"type\":\"\"},";
    cfg += "\"source_to_target_algorithm\":\"select_optimal\",";
    cfg += "\"clear_reserved_memory\":false,";
    cfg += "\"extended_search\":false,";
    cfg += "\"max_reserved_labels_count_astar\":2000000,";
    cfg += "\"max_reserved_labels_count_bidir_astar\":1000000,";
    cfg += "\"max_reserved_labels_count_dijkstras\":4000000,";
    cfg += "\"max_reserved_labels_count_bidir_dijkstras\":2000000,";
    cfg += "\"costmatrix\":{\"allow_second_pass\":false}";
    cfg += "},";
    cfg += "\"odin\":{";
    cfg += "\"logging\":{\"type\":\"\"},";
    cfg += "\"markup_formatter\":{\"markup_enabled\":false}";
    cfg += "},";
    cfg += "\"meili\":{";
    cfg += "\"mode\":\"bicycle\",";
    cfg += "\"customizable\":[\"mode\",\"search_radius\",\"turn_penalty_factor\","
           "\"gps_accuracy\",\"interpolation_distance\",\"sigma_z\",\"beta\","
           "\"max_route_distance_factor\",\"max_route_time_factor\"],";
    cfg += "\"verbose\":false,";
    cfg += "\"default\":{";
    cfg += "\"sigma_z\":4.07,";
    cfg += "\"gps_accuracy\":5.0,";
    cfg += "\"beta\":3,";
    cfg += "\"max_route_distance_factor\":5,";
    cfg += "\"max_route_time_factor\":5,";
    cfg += "\"max_search_radius\":500,";
    cfg += "\"breakage_distance\":2000,";
    cfg += "\"interpolation_distance\":10,";
    cfg += "\"search_radius\":50,";
    cfg += "\"geometry\":false,";
    cfg += "\"route\":true,";
    cfg += "\"turn_penalty_factor\":0";
    cfg += "},";
    cfg += "\"bicycle\":{\"turn_penalty_factor\":140}";
    cfg += "},";
    cfg += "\"service_limits\":{";
    cfg += "\"auto\":{\"max_distance\":5000000,\"max_locations\":20,"
           "\"max_matrix_distance\":400000,\"max_matrix_location_pairs\":2500},";
    cfg += "\"bicycle\":{\"max_distance\":500000,\"max_locations\":50,"
           "\"max_matrix_distance\":200000,\"max_matrix_location_pairs\":2500},";
    cfg += "\"pedestrian\":{\"max_distance\":250000,\"max_locations\":50,"
           "\"max_matrix_distance\":200000,\"max_matrix_location_pairs\":2500,"
           "\"min_multimodal_walking_distance\":1,\"max_multimodal_walking_distance\":10000,"
           "\"min_transit_walking_distance\":1,\"max_transit_walking_distance\":10000},";
    cfg += "\"isochrone\":{\"max_contours\":4,\"max_time_contour\":120,"
           "\"max_distance\":25000,\"max_locations\":1,\"max_distance_contour\":200},";
    cfg += "\"trace\":{\"max_distance\":200000,\"max_gps_accuracy\":100,"
           "\"max_search_radius\":500,\"max_shape\":16000,"
           "\"max_alternates\":3,\"max_alternates_shape\":100},";
    cfg += "\"centroid\":{\"max_distance\":200000,\"max_locations\":5},";
    cfg += "\"skadi\":{\"max_shape\":750000,\"min_resample\":10},";
    cfg += "\"status\":{\"allow_verbose\":false},";
    cfg += "\"max_alternates\":2,";
    cfg += "\"max_exclude_locations\":50,";
    cfg += "\"max_exclude_polygons_length\":10000,";
    cfg += "\"max_exclude_polygons_vertices\":100,";
    cfg += "\"max_radius\":500,";
    cfg += "\"max_reachability\":100,";
    cfg += "\"max_timedep_distance\":500000,";
    cfg += "\"max_timedep_distance_matrix\":0,";
    cfg += "\"max_distance_disable_hierarchy_culling\":0,";
    cfg += "\"allow_hard_exclusions\":false";
    cfg += "}";
    cfg += "}";
    return cfg;
}

std::string build_valhalla_locate_request_json(double lat, double lon, double cutoff_m) {
    const auto cutoff_u = static_cast<unsigned int>(std::max<long>(1L, std::lround(cutoff_m)));
    char req_buf[256]{};
    std::snprintf(
        req_buf,
        sizeof(req_buf),
        "{\"locations\":[{\"lat\":%.6f,\"lon\":%.6f,\"search_cutoff\":%u}],"
        "\"costing\":\"bicycle\",\"costing_options\":{\"bicycle\":{\"steps_factor\":50.0}}}",
        lat,
        lon,
        cutoff_u);
    return std::string(req_buf);
}

std::string build_valhalla_route_request_json(
    const std::vector<tv_route_coord_t>& waypoints,
    double cutoff_m,
    double steps_factor,
    tv_route_costing_t costing
) {
    const auto cutoff_u = static_cast<unsigned int>(std::max<long>(1L, std::lround(cutoff_m)));
    std::string req_json = "{\"locations\":[";
    for (size_t i = 0; i < waypoints.size(); ++i) {
        if (i > 0u) {
            req_json += ",";
        }
        char loc_buf[128]{};
        std::snprintf(
            loc_buf,
            sizeof(loc_buf),
            "{\"lat\":%.6f,\"lon\":%.6f,\"radius\":15,\"search_cutoff\":%u}",
            waypoints[i].lat,
            waypoints[i].lon,
            cutoff_u);
        req_json += loc_buf;
    }
    const char* bicycle_type = nullptr;
    switch (costing) {
        case TV_ROUTE_COSTING_BICYCLE_ROAD:
            bicycle_type = "Road";
            break;
        case TV_ROUTE_COSTING_BICYCLE_GRAVEL:
            bicycle_type = "Cross";
            break;
        case TV_ROUTE_COSTING_BICYCLE_MTB:
            bicycle_type = "Mountain";
            break;
        case TV_ROUTE_COSTING_BICYCLE_CITY:
            bicycle_type = "Hybrid";
            break;
        case TV_ROUTE_COSTING_BICYCLE:
        default:
            bicycle_type = nullptr;
            break;
    }
    constexpr double kMaxStepsFactor = 10000.0;
    const double clamped_steps =
        (!std::isfinite(steps_factor) || steps_factor <= 0.0)
            ? TV_ROUTE_DEFAULT_STEPS_FACTOR
            : std::min(steps_factor, kMaxStepsFactor);
    char tail_buf[192]{};
    if (bicycle_type != nullptr) {
        std::snprintf(
            tail_buf,
            sizeof(tail_buf),
            "],\"costing\":\"bicycle\",\"units\":\"kilometers\","
            "\"costing_options\":{\"bicycle\":{\"bicycle_type\":\"%s\",\"steps_factor\":%.2f}}}",
            bicycle_type,
            clamped_steps);
    } else {
        std::snprintf(
            tail_buf,
            sizeof(tail_buf),
            "],\"costing\":\"bicycle\",\"units\":\"kilometers\","
            "\"costing_options\":{\"bicycle\":{\"steps_factor\":%.2f}}}",
            clamped_steps);
    }
    req_json += tail_buf;
    return req_json;
}

std::string build_valhalla_route_request_v2_json(
    const std::vector<tv_route_coord_t>& waypoints,
    const tv_route_options_v2_t& opts,
    double cutoff_m,
    double steps_factor,
    bool through
) {
    const auto cutoff_u = static_cast<unsigned int>(std::max<long>(1L, std::lround(cutoff_m)));
    std::string req_json = "{\"locations\":[";
    for (size_t i = 0; i < waypoints.size(); ++i) {
        if (i > 0u) {
            req_json += ",";
        }
        char loc_buf[128]{};
        std::snprintf(
            loc_buf,
            sizeof(loc_buf),
            "{\"lat\":%.6f,\"lon\":%.6f,\"radius\":15,\"search_cutoff\":%u}",
            waypoints[i].lat,
            waypoints[i].lon,
            cutoff_u);
        req_json += loc_buf;
        // An intermediate break permits a mid-edge U-turn with no verified junction.
        if (through && i != 0 && i + 1 < waypoints.size()) {
            req_json.pop_back();
            req_json += ",\"type\":\"break_through\"}";
        }
    }

    double use_roads = 0.05;
    double use_living_streets = 0.90;
    double use_tracks = 0.30;
    double avoid_bad_surfaces = 0.75;
    double alley_penalty = 750.0;
    double service_penalty = 60.0;
    double gate_penalty = 1800.0;
    double private_access_penalty = 4500.0;
    double base_steps_factor = 80.0;
    constexpr double kUseFerry = 0.0;

    switch (opts.road_pref) {
        case TV_ROUTE_ROAD_FAST_ROADS:
            use_roads = 0.78;
            use_living_streets = 0.20;
            use_tracks = 0.05;
            avoid_bad_surfaces = 0.92;
            alley_penalty = 1200.0;
            service_penalty = 90.0;
            gate_penalty = 1800.0;
            private_access_penalty = 4500.0;
            base_steps_factor = 120.0;
            break;
        case TV_ROUTE_ROAD_MIXED_TRAILS:
            use_roads = 0.15;
            use_living_streets = 0.85;
            use_tracks = 0.90;
            avoid_bad_surfaces = 0.10;
            alley_penalty = 450.0;
            service_penalty = 30.0;
            gate_penalty = 900.0;
            private_access_penalty = 4500.0;
            base_steps_factor = 35.0;
            break;
        case TV_ROUTE_ROAD_BIKE_PATHS_QUIET:
        default:
            break;
    }

    const char* bicycle_type = nullptr;
    switch (opts.bike_costing) {
        case TV_ROUTE_COSTING_BICYCLE_ROAD:
            bicycle_type = "Road";
            use_roads = std::min(0.90, use_roads + 0.10);
            use_tracks = std::min(use_tracks, 0.25);
            avoid_bad_surfaces = (opts.road_pref == TV_ROUTE_ROAD_MIXED_TRAILS)
                                     ? std::max(avoid_bad_surfaces, 0.45)
                                     : 1.0;
            break;
        case TV_ROUTE_COSTING_BICYCLE_GRAVEL:
            bicycle_type = "Cross";
            if (opts.road_pref == TV_ROUTE_ROAD_BIKE_PATHS_QUIET ||
                opts.road_pref == TV_ROUTE_ROAD_MIXED_TRAILS) {
                use_tracks = std::max(use_tracks, 0.50);
            }
            break;
        case TV_ROUTE_COSTING_BICYCLE_MTB:
            bicycle_type = "Mountain";
            use_roads = std::max(0.0, use_roads - 0.05);
            if (opts.road_pref == TV_ROUTE_ROAD_BIKE_PATHS_QUIET ||
                opts.road_pref == TV_ROUTE_ROAD_MIXED_TRAILS) {
                use_tracks = std::max(use_tracks, 0.50);
            }
            if (opts.road_pref == TV_ROUTE_ROAD_MIXED_TRAILS) {
                avoid_bad_surfaces = 0.0;
            }
            break;
        case TV_ROUTE_COSTING_BICYCLE_CITY:
            bicycle_type = "Hybrid";
            break;
        case TV_ROUTE_COSTING_BICYCLE:
        default:
            bicycle_type = nullptr;
            break;
    }

    constexpr double kMaxStepsFactor = 10000.0;
    const double clamped_steps =
        (!std::isfinite(steps_factor) || steps_factor <= 0.0)
            ? TV_ROUTE_DEFAULT_STEPS_FACTOR
            : std::min(steps_factor, kMaxStepsFactor);
    const double effective_steps =
        base_steps_factor * (clamped_steps / TV_ROUTE_DEFAULT_STEPS_FACTOR);

    double use_hills = 0.50;
    uint32_t effective_alternates = 0u;
    switch (opts.opt_mode) {
        case TV_ROUTE_OPT_FLATTEST:
            use_hills = 0.0;
            if (waypoints.size() == 2u && opts.max_alternates > 0u) {
                effective_alternates = std::min<uint32_t>(opts.max_alternates, TV_ROUTE_MAX_ALTERNATES);
            }
            break;
        case TV_ROUTE_OPT_MORE_FOG:
            use_hills = 0.40;
            if (waypoints.size() == 2u && opts.max_alternates > 0u) {
                effective_alternates = std::min<uint32_t>(opts.max_alternates, TV_ROUTE_MAX_ALTERNATES);
            }
            break;
        case TV_ROUTE_OPT_FASTEST:
        default:
            use_hills = 0.50;
            effective_alternates = 0u;
            break;
    }

    req_json += "],\"costing\":\"bicycle\",\"units\":\"kilometers\"";
    if (effective_alternates > 0u) {
        char alt_buf[32]{};
        std::snprintf(alt_buf, sizeof(alt_buf), ",\"alternates\":%u", effective_alternates);
        req_json += alt_buf;
    }
    req_json += ",\"costing_options\":{\"bicycle\":{";
    if (bicycle_type != nullptr) {
        req_json += "\"bicycle_type\":\"";
        req_json += bicycle_type;
        req_json += "\",";
    }
    // INVARIANT: Never set "shortest":true; Valhalla thor disables surface/road/hill penalties under shortest.
    char opts_buf[512]{};
    std::snprintf(
        opts_buf,
        sizeof(opts_buf),
        "\"shortest\":false,"
        "\"use_roads\":%.2f,"
        "\"use_hills\":%.2f,"
        "\"use_living_streets\":%.2f,"
        "\"use_tracks\":%.2f,"
        "\"avoid_bad_surfaces\":%.2f,"
        "\"alley_penalty\":%.1f,"
        "\"service_penalty\":%.1f,"
        "\"gate_penalty\":%.1f,"
        "\"private_access_penalty\":%.1f,"
        "\"steps_factor\":%.2f,"
        "\"use_ferry\":%.1f}}}",
        use_roads,
        use_hills,
        use_living_streets,
        use_tracks,
        avoid_bad_surfaces,
        alley_penalty,
        service_penalty,
        gate_penalty,
        private_access_penalty,
        effective_steps,
        kUseFerry);
    req_json += opts_buf;
    return req_json;
}

std::string build_valhalla_route_request_v3_json(
    const std::vector<tv_route_coord_t>& waypoints,
    const tv_route_options_v3_t& opts,
    double cutoff_m,
    double steps_factor,
    bool through
) {
    tv_route_options_v2_t v2_no_alts = opts.base;
    v2_no_alts.max_alternates = 0u;
    std::string req_json = build_valhalla_route_request_v2_json(waypoints, v2_no_alts, cutoff_m, steps_factor, through);
    const char* lang_tag =
        (opts.language == static_cast<uint32_t>(TV_ROUTE_LANG_EN)) ? "en-US" : "ru-RU";
    if (!req_json.empty() && req_json.back() == '}') {
        req_json.pop_back();
        req_json += ",\"directions_options\":{\"units\":\"kilometers\",\"language\":\"";
        req_json += lang_tag;
        req_json += "\"}}";
    }
    return req_json;
}

void copy_utf8_truncated(std::string_view src, char* dst, size_t dst_cap) noexcept {
    if (dst == nullptr || dst_cap == 0u) {
        return;
    }
    size_t limit = std::min(src.size(), dst_cap - 1u);
    if (limit < src.size()) {
        while (limit > 0u && (static_cast<unsigned char>(src[limit]) & 0xc0u) == 0x80u) {
            --limit;
        }
    }
    if (limit > 0u) {
        size_t lead_pos = limit - 1u;
        while (lead_pos > 0u && (static_cast<unsigned char>(src[lead_pos]) & 0xc0u) == 0x80u) {
            --lead_pos;
        }
        const unsigned char lead = static_cast<unsigned char>(src[lead_pos]);
        size_t expected_len = 1u;
        if ((lead & 0x80u) == 0u) {
            expected_len = 1u;
        } else if ((lead & 0xe0u) == 0xc0u) {
            expected_len = 2u;
        } else if ((lead & 0xf0u) == 0xe0u) {
            expected_len = 3u;
        } else if ((lead & 0xf8u) == 0xf0u) {
            expected_len = 4u;
        } else {
            limit = lead_pos;
            expected_len = 0u;
        }
        if (expected_len > 0u && lead_pos + expected_len > limit) {
            limit = lead_pos;
        }
    }
    if (limit > 0u) {
        std::memcpy(dst, src.data(), limit);
    }
    dst[limit] = '\0';
}

std::string build_valhalla_trace_request_json(
    const std::vector<tv_route_coord_t>& shape,
    double cutoff_m
) {
    std::string req_json = "{\"shape\":[";
    for (size_t i = 0; i < shape.size(); ++i) {
        if (i > 0u) {
            req_json += ",";
        }
        char coord_buf[96]{};
        std::snprintf(coord_buf, sizeof(coord_buf), "{\"lat\":%.6f,\"lon\":%.6f}",
                      shape[i].lat, shape[i].lon);
        req_json += coord_buf;
    }
    char tail_buf[192]{};
    std::snprintf(
        tail_buf,
        sizeof(tail_buf),
        "],\"costing\":\"bicycle\",\"shape_match\":\"map_snap\",\"units\":\"kilometers\","
        "\"trace_options\":{\"search_radius\":%.1f},"
        "\"costing_options\":{\"bicycle\":{\"steps_factor\":50.0}}}",
        cutoff_m);
    req_json += tail_buf;
    return req_json;
}

bool decode_polyline6(std::string_view encoded, std::vector<tv_route_coord_t>& out_points) {
    out_points.clear();
    if (encoded.empty()) {
        return false;
    }
    size_t pos = 0u;
    int64_t lat = 0;
    int64_t lon = 0;
    while (pos < encoded.size()) {
        int64_t dlat = 0;
        int64_t dlon = 0;
        if (!decode_signed_polyline_value(encoded, pos, dlat) ||
            !decode_signed_polyline_value(encoded, pos, dlon)) {
            out_points.clear();
            return false;
        }
        lat += dlat;
        lon += dlon;
        const double lat_deg = static_cast<double>(lat) * 1e-6;
        const double lon_deg = static_cast<double>(lon) * 1e-6;
        if (!std::isfinite(lat_deg) || !std::isfinite(lon_deg) ||
            lat_deg < -90.0 || lat_deg > 90.0 || lon_deg < -180.0 || lon_deg > 180.0) {
            out_points.clear();
            return false;
        }
        out_points.push_back(tv_route_coord_t{lat_deg, lon_deg});
    }
    return !out_points.empty();
}

namespace {

constexpr uint32_t kMaxValhallaManeuverType = 43u;
constexpr uint32_t kMaxRoundaboutExitCount = 1000u;

bool normalize_ru_start_cardinal_preposition(
    uint32_t maneuver_type,
    std::string_view instr,
    std::string& out
) {
    if (maneuver_type < 1u || maneuver_type > 3u) {
        return false;
    }
    // INVARIANT (Valhalla 3.9.3 Odin ru-RU.json start phrases 16-18): cycling starts emit "Двигайтесь по <cardinal>" instead of "на".
    static constexpr std::string_view kBadPrefix =
        "\xD0\x94\xD0\xB2\xD0\xB8\xD0\xB3\xD0\xB0\xD0\xB9\xD1\x82\xD0\xB5\xD1\x81\xD1\x8C \xD0\xBF\xD0\xBE ";
    static constexpr std::string_view kGoodPrefix =
        "\xD0\x94\xD0\xB2\xD0\xB8\xD0\xB3\xD0\xB0\xD0\xB9\xD1\x82\xD0\xB5\xD1\x81\xD1\x8C \xD0\xBD\xD0\xB0 ";
    static constexpr std::array<std::string_view, 8> kRuCardinals = {{
        "\xD1\x81\xD0\xB5\xD0\xB2\xD0\xB5\xD1\x80",
        "\xD1\x81\xD0\xB5\xD0\xB2\xD0\xB5\xD1\x80\xD0\xBE-\xD0\xB2\xD0\xBE\xD1\x81\xD1\x82\xD0\xBE\xD0\xBA",
        "\xD0\xB2\xD0\xBE\xD1\x81\xD1\x82\xD0\xBE\xD0\xBA",
        "\xD1\x8E\xD0\xB3\xD0\xBE-\xD0\xB2\xD0\xBE\xD1\x81\xD1\x82\xD0\xBE\xD0\xBA",
        "\xD1\x8E\xD0\xB3",
        "\xD1\x8E\xD0\xB3\xD0\xBE-\xD0\xB7\xD0\xB0\xD0\xBF\xD0\xB0\xD0\xB4",
        "\xD0\xB7\xD0\xB0\xD0\xBF\xD0\xB0\xD0\xB4",
        "\xD1\x81\xD0\xB5\xD0\xB2\xD0\xB5\xD1\x80\xD0\xBE-\xD0\xB7\xD0\xB0\xD0\xBF\xD0\xB0\xD0\xB4",
    }};

    if (instr.size() <= kBadPrefix.size() || !instr.starts_with(kBadPrefix)) {
        return false;
    }
    const std::string_view rest = instr.substr(kBadPrefix.size());
    for (const std::string_view dir : kRuCardinals) {
        if (!rest.starts_with(dir)) {
            continue;
        }
        if (rest.size() == dir.size() || rest[dir.size()] == ' ' || rest[dir.size()] == '.') {
            out.clear();
            out.reserve(kGoodPrefix.size() + rest.size());
            out.append(kGoodPrefix);
            out.append(rest);
            return true;
        }
    }
    return false;
}

tv_route_status_t parse_valhalla_trip_object(
    const JsonValue* trip,
    const std::vector<tv_route_coord_t>& req_waypoints,
    tv_route_response_t* out_resp,
    std::vector<tv_route_maneuver_t>* out_maneuvers = nullptr
) {
    if (out_resp == nullptr) {
        return TV_ROUTE_ERR_INVALID_ARG;
    }
    std::memset(out_resp, 0, sizeof(*out_resp));
    if (out_maneuvers != nullptr) {
        out_maneuvers->clear();
    }

    if (trip == nullptr || !trip->is_object()) {
        return TV_ROUTE_ERR_NO_PATH;
    }
    const JsonValue* summary = trip->find("summary");
    const JsonValue* legs_val = trip->find("legs");
    if (summary == nullptr || !summary->is_object() || legs_val == nullptr || !legs_val->is_array()) {
        return TV_ROUTE_ERR_NO_PATH;
    }
    const auto* legs = legs_val->as_array();
    if (legs == nullptr || legs->empty()) {
        return TV_ROUTE_ERR_NO_PATH;
    }

    const double* len_num = summary->find("length") != nullptr ? summary->find("length")->as_number() : nullptr;
    const double* time_num = summary->find("time") != nullptr ? summary->find("time")->as_number() : nullptr;
    if (len_num == nullptr || time_num == nullptr || *len_num < 0.0 || *time_num < 0.0) {
        return TV_ROUTE_ERR_INTERNAL;
    }

    const double scale = unit_length_to_meters(*trip);
    std::vector<tv_route_coord_t> merged_geom;
    std::string single_leg_poly;
    double max_snap_m = 0.0;
    for (size_t i = 0; i < legs->size(); ++i) {
        const JsonValue* shape_val = (*legs)[i].find("shape");
        const std::string* shape_str = shape_val != nullptr ? shape_val->as_string() : nullptr;
        if (shape_str == nullptr || shape_str->empty()) {
            return TV_ROUTE_ERR_INTERNAL;
        }
        if (legs->size() == 1u) {
            single_leg_poly = *shape_str;
        }
        std::vector<tv_route_coord_t> leg_pts;
        if (!decode_polyline6(*shape_str, leg_pts)) {
            return TV_ROUTE_ERR_INTERNAL;
        }
        if (i < req_waypoints.size()) {
            max_snap_m = std::max(
                max_snap_m,
                haversine_m(req_waypoints[i].lat, req_waypoints[i].lon,
                            leg_pts.front().lat, leg_pts.front().lon));
        }
        if (i + 1u < req_waypoints.size()) {
            max_snap_m = std::max(
                max_snap_m,
                haversine_m(req_waypoints[i + 1u].lat, req_waypoints[i + 1u].lon,
                            leg_pts.back().lat, leg_pts.back().lon));
        }

        const size_t leg_base_offset = merged_geom.size();
        bool skipped_first = false;
        for (size_t j = 0; j < leg_pts.size(); ++j) {
            if (!merged_geom.empty() && j == 0u &&
                haversine_m(merged_geom.back().lat, merged_geom.back().lon, leg_pts[0].lat, leg_pts[0].lon) < 0.1) {
                skipped_first = true;
                continue;
            }
            merged_geom.push_back(leg_pts[j]);
        }

        if (out_maneuvers != nullptr && out_maneuvers->size() < TV_ROUTE_MAX_MANEUVERS) {
            const JsonValue* mans_val = (*legs)[i].find("maneuvers");
            const auto* mans = (mans_val != nullptr) ? mans_val->as_array() : nullptr;
            if (mans != nullptr && !mans->empty() && !leg_pts.empty()) {
                const size_t leg_shape_offset = skipped_first ? (leg_base_offset - 1u) : leg_base_offset;
                const size_t leg_max_idx = leg_pts.size() - 1u;
                for (const auto& man_val : *mans) {
                    if (out_maneuvers->size() >= TV_ROUTE_MAX_MANEUVERS) {
                        break;
                    }
                    if (!man_val.is_object()) {
                        continue;
                    }
                    tv_route_maneuver_t m{};

                    if (const JsonValue* tv = man_val.find("type")) {
                        if (const double* tn = tv->as_number();
                            tn != nullptr && std::isfinite(*tn) && *tn >= 0.0 &&
                            *tn <= static_cast<double>(kMaxValhallaManeuverType)) {
                            const long long rounded = std::llround(*tn);
                            if (rounded >= 0 && rounded <= static_cast<long long>(kMaxValhallaManeuverType)) {
                                m.type = static_cast<uint32_t>(rounded);
                            }
                        }
                    }

                    size_t begin_local = 0u;
                    if (const JsonValue* bv = man_val.find("begin_shape_index")) {
                        if (const double* bn = bv->as_number();
                            bn != nullptr && std::isfinite(*bn) && *bn >= 0.0) {
                            const double clamped = std::min(*bn, static_cast<double>(leg_max_idx));
                            begin_local = static_cast<size_t>(std::llround(clamped));
                        }
                    }
                    size_t end_local = begin_local;
                    if (const JsonValue* ev = man_val.find("end_shape_index")) {
                        if (const double* en = ev->as_number();
                            en != nullptr && std::isfinite(*en) && *en >= 0.0) {
                            const double clamped = std::min(*en, static_cast<double>(leg_max_idx));
                            end_local = std::max(begin_local, static_cast<size_t>(std::llround(clamped)));
                        }
                    }
                    const size_t max_merged_idx = merged_geom.empty() ? 0u : (merged_geom.size() - 1u);
                    const size_t begin_merged = std::min(leg_shape_offset + begin_local, max_merged_idx);
                    const size_t end_merged =
                        std::min(std::max(begin_merged, leg_shape_offset + end_local), max_merged_idx);
                    m.begin_shape_index = static_cast<uint32_t>(begin_merged);
                    m.end_shape_index = static_cast<uint32_t>(end_merged);

                    if (const JsonValue* rv = man_val.find("roundabout_exit_count")) {
                        if (const double* rn = rv->as_number();
                            rn != nullptr && std::isfinite(*rn) && *rn >= 0.0) {
                            const double clamped = std::min(*rn, static_cast<double>(kMaxRoundaboutExitCount));
                            m.roundabout_exit_count = static_cast<uint32_t>(std::llround(clamped));
                        }
                    }

                    if (const JsonValue* lv = man_val.find("length")) {
                        if (const double* ln = lv->as_number();
                            ln != nullptr && std::isfinite(*ln) && *ln >= 0.0) {
                            m.length_m = (*ln) * scale;
                        }
                    }
                    if (const JsonValue* tmv = man_val.find("time")) {
                        if (const double* tmn = tmv->as_number();
                            tmn != nullptr && std::isfinite(*tmn) && *tmn >= 0.0) {
                            m.time_s = *tmn;
                        }
                    }

                    if (const JsonValue* snv = man_val.find("street_names")) {
                        if (const auto* sn_arr = snv->as_array(); sn_arr != nullptr && !sn_arr->empty()) {
                            if (const std::string* first_name = (*sn_arr)[0].as_string();
                                first_name != nullptr && !first_name->empty()) {
                                copy_utf8_truncated(*first_name, m.street_name, sizeof(m.street_name));
                            }
                        }
                    }

                    const std::string* instr = nullptr;
                    if (const JsonValue* iv = man_val.find("instruction")) {
                        if (const std::string* s = iv->as_string(); s != nullptr && !s->empty()) {
                            instr = s;
                        }
                    }
                    if (instr == nullptr) {
                        if (const JsonValue* vv = man_val.find("verbal_pre_transition_instruction")) {
                            if (const std::string* s = vv->as_string(); s != nullptr && !s->empty()) {
                                instr = s;
                            }
                        }
                    }
                    if (instr != nullptr) {
                        std::string normalized;
                        const std::string_view final_instr =
                            normalize_ru_start_cardinal_preposition(m.type, *instr, normalized)
                                ? std::string_view(normalized)
                                : std::string_view(*instr);
                        copy_utf8_truncated(final_instr, m.instruction, sizeof(m.instruction));
                    }

                    out_maneuvers->push_back(m);
                }
            }
        }
    }
    if (merged_geom.empty()) {
        return TV_ROUTE_ERR_NO_PATH;
    }

    std::unordered_set<uint32_t> touched_tiles;
    for (const auto& pt : merged_geom) {
        CanonicalTileKey k{};
        if (tile_for_lat_lon(pt.lat, pt.lon, 2u, k)) {
            touched_tiles.insert(k.packed_graph_id());
        }
    }

    const std::string final_poly =
        (legs->size() == 1u && !single_leg_poly.empty()) ? single_leg_poly : encode_polyline6(merged_geom);

    auto* pts_copy =
        static_cast<tv_route_coord_t*>(std::calloc(merged_geom.size(), sizeof(tv_route_coord_t)));
    auto* poly_copy = static_cast<char*>(std::calloc(final_poly.size() + 1u, sizeof(char)));
    if (pts_copy == nullptr || poly_copy == nullptr) {
        std::free(pts_copy);
        std::free(poly_copy);
        return TV_ROUTE_ERR_OUT_OF_MEMORY;
    }
    std::memcpy(pts_copy, merged_geom.data(), merged_geom.size() * sizeof(tv_route_coord_t));
    std::memcpy(poly_copy, final_poly.c_str(), final_poly.size() + 1u);

    out_resp->distance_m = (*len_num) * scale;
    out_resp->duration_s = *time_num;
    out_resp->max_snap_distance_m = max_snap_m;
    out_resp->tiles_traversed = static_cast<uint32_t>(touched_tiles.size());
    out_resp->point_count = static_cast<uint32_t>(merged_geom.size());
    out_resp->geometry_points = pts_copy;
    out_resp->polyline6 = poly_copy;
    return TV_ROUTE_OK;
}

} // namespace

tv_route_status_t parse_valhalla_route_json_v2(
    std::string_view json,
    const std::vector<tv_route_coord_t>& req_waypoints,
    tv_route_response_t* out_primary,
    tv_route_response_t* out_alternates,
    uint32_t max_alternates,
    uint32_t* out_alternate_count
) {
    if (out_primary == nullptr) {
        return TV_ROUTE_ERR_INVALID_ARG;
    }
    std::memset(out_primary, 0, sizeof(*out_primary));
    if (out_alternate_count != nullptr) {
        *out_alternate_count = 0u;
    }
    if (out_alternates != nullptr && max_alternates > 0u) {
        std::memset(out_alternates, 0, sizeof(tv_route_response_t) * static_cast<size_t>(max_alternates));
    }

    JsonValue root;
    JsonParser parser(json);
    if (!parser.parse(root)) {
        return TV_ROUTE_ERR_INTERNAL;
    }

    const tv_route_status_t primary_st =
        parse_valhalla_trip_object(root.find("trip"), req_waypoints, out_primary);
    if (primary_st != TV_ROUTE_OK) {
        return primary_st;
    }

    if (max_alternates == 0u || out_alternates == nullptr || out_alternate_count == nullptr) {
        return TV_ROUTE_OK;
    }

    const JsonValue* alts_val = root.find("alternates");
    const auto* alts = (alts_val != nullptr) ? alts_val->as_array() : nullptr;
    if (alts == nullptr || alts->empty()) {
        return TV_ROUTE_OK;
    }

    uint32_t parsed_count = 0u;
    for (const auto& alt_entry : *alts) {
        if (parsed_count >= max_alternates) {
            break;
        }
        if (!alt_entry.is_object()) {
            continue;
        }
        const JsonValue* alt_trip = alt_entry.find("trip");
        if (alt_trip == nullptr || !alt_trip->is_object()) {
            continue;
        }
        tv_route_response_t alt_resp{};
        const tv_route_status_t alt_st =
            parse_valhalla_trip_object(alt_trip, req_waypoints, &alt_resp);
        if (alt_st == TV_ROUTE_OK) {
            out_alternates[parsed_count++] = alt_resp;
        } else if (alt_st == TV_ROUTE_ERR_OUT_OF_MEMORY) {
            tv_route_response_free(out_primary);
            for (uint32_t k = 0u; k < parsed_count; ++k) {
                tv_route_response_free(&out_alternates[k]);
            }
            *out_alternate_count = 0u;
            return TV_ROUTE_ERR_OUT_OF_MEMORY;
        } else {
            tv_route_response_free(&alt_resp);
        }
    }
    *out_alternate_count = parsed_count;
    return TV_ROUTE_OK;
}

tv_route_status_t parse_valhalla_route_json(
    std::string_view json,
    const std::vector<tv_route_coord_t>& req_waypoints,
    tv_route_response_t* out_resp
) {
    return parse_valhalla_route_json_v2(json, req_waypoints, out_resp, nullptr, 0u, nullptr);
}

tv_route_status_t parse_valhalla_route_json_v3(
    std::string_view json,
    const std::vector<tv_route_coord_t>& req_waypoints,
    tv_route_response_v3_t* out_resp
) {
    if (out_resp == nullptr) {
        return TV_ROUTE_ERR_INVALID_ARG;
    }
    std::memset(out_resp, 0, sizeof(*out_resp));

    JsonValue root;
    JsonParser parser(json);
    if (!parser.parse(root)) {
        return TV_ROUTE_ERR_INTERNAL;
    }

    std::vector<tv_route_maneuver_t> maneuvers;
    const tv_route_status_t st =
        parse_valhalla_trip_object(root.find("trip"), req_waypoints, &out_resp->base, &maneuvers);
    if (st != TV_ROUTE_OK) {
        return st;
    }

    if (!maneuvers.empty()) {
        auto* man_copy = static_cast<tv_route_maneuver_t*>(
            std::calloc(maneuvers.size(), sizeof(tv_route_maneuver_t)));
        if (man_copy == nullptr) {
            tv_route_response_free(&out_resp->base);
            std::memset(out_resp, 0, sizeof(*out_resp));
            return TV_ROUTE_ERR_OUT_OF_MEMORY;
        }
        std::memcpy(man_copy, maneuvers.data(), maneuvers.size() * sizeof(tv_route_maneuver_t));
        out_resp->maneuvers = man_copy;
        out_resp->maneuver_count = maneuvers.size();
    }
    return TV_ROUTE_OK;
}

tv_route_status_t parse_valhalla_locate_json(
    std::string_view json,
    double query_lat,
    double query_lon,
    double cutoff_m,
    uint32_t (*tile_size_lookup)(uint32_t packed_tile_id, void* ctx),
    void* lookup_ctx,
    tv_route_locate_result_t* out_loc
) {
    if (out_loc == nullptr) {
        return TV_ROUTE_ERR_INVALID_ARG;
    }
    std::memset(out_loc, 0, sizeof(*out_loc));

    JsonValue root;
    JsonParser parser(json);
    if (!parser.parse(root) || !root.is_array()) {
        return TV_ROUTE_ERR_INTERNAL;
    }
    const auto* arr = root.as_array();
    if (arr == nullptr || arr->empty()) {
        return TV_ROUTE_ERR_NO_SUITABLE_EDGES;
    }
    const JsonValue* edges_val = (*arr)[0].find("edges");
    const auto* edges = edges_val != nullptr ? edges_val->as_array() : nullptr;
    if (edges == nullptr || edges->empty()) {
        return TV_ROUTE_ERR_NO_SUITABLE_EDGES;
    }

    bool found = false;
    double best_dist = std::numeric_limits<double>::infinity();
    tv_route_locate_result_t best{};

    for (const auto& edge : *edges) {
        const JsonValue* lat_v = edge.find("correlated_lat");
        const JsonValue* lon_v = edge.find("correlated_lon");
        const double* slat = lat_v != nullptr ? lat_v->as_number() : nullptr;
        const double* slon = lon_v != nullptr ? lon_v->as_number() : nullptr;
        if (slat == nullptr || slon == nullptr) {
            continue;
        }
        const double d = haversine_m(query_lat, query_lon, *slat, *slon);
        if (d > cutoff_m) {
            continue;
        }

        CanonicalTileKey key{};
        bool has_key = false;
        if (const JsonValue* eid = edge.find("edge_id")) {
            const double* lvl_n = eid->find("level") != nullptr ? eid->find("level")->as_number() : nullptr;
            const double* tid_n = eid->find("tile_id") != nullptr ? eid->find("tile_id")->as_number() : nullptr;
            if (lvl_n != nullptr && tid_n != nullptr && *lvl_n >= 0.0 && *lvl_n <= 2.0 && *tid_n >= 0.0) {
                CanonicalTileKey cand{static_cast<uint8_t>(*lvl_n), static_cast<uint32_t>(*tid_n)};
                if (is_valid_tile_key(cand)) {
                    key = cand;
                    has_key = true;
                }
            }
        }
        if (!has_key && !tile_for_lat_lon(*slat, *slon, 2u, key)) {
            continue;
        }

        if (d < best_dist) {
            best_dist = d;
            best.snapped = tv_route_coord_t{*slat, *slon};
            best.snap_distance_m = d;
            best.packed_tile_id = key.packed_graph_id();
            best.tile_level = key.level;
            best.tile_index = key.tile_index;
            best.tile_byte_size =
                (tile_size_lookup != nullptr) ? tile_size_lookup(best.packed_tile_id, lookup_ctx) : 0u;
            found = true;
        }
    }

    if (!found) {
        return TV_ROUTE_ERR_NO_SUITABLE_EDGES;
    }
    *out_loc = best;
    return TV_ROUTE_OK;
}

tv_route_status_t parse_valhalla_trace_json(
    std::string_view json,
    tv_route_trace_result_t* out_res
) {
    if (out_res == nullptr) {
        return TV_ROUTE_ERR_INVALID_ARG;
    }
    std::memset(out_res, 0, sizeof(*out_res));

    JsonValue root;
    JsonParser parser(json);
    if (!parser.parse(root) || !root.is_object()) {
        return TV_ROUTE_ERR_INTERNAL;
    }

    std::vector<tv_route_coord_t> matched_pts;
    if (const JsonValue* mp_val = root.find("matched_points")) {
        if (const auto* mp_arr = mp_val->as_array()) {
            for (const auto& item : *mp_arr) {
                const JsonValue* type_v = item.find("type");
                if (type_v != nullptr && type_v->as_string() != nullptr &&
                    *type_v->as_string() == "unmatched") {
                    return TV_ROUTE_ERR_NO_SUITABLE_EDGES;
                }
                const double* lat_n = item.find("lat") != nullptr ? item.find("lat")->as_number() : nullptr;
                const double* lon_n = item.find("lon") != nullptr ? item.find("lon")->as_number() : nullptr;
                if (lat_n != nullptr && lon_n != nullptr) {
                    matched_pts.push_back(tv_route_coord_t{*lat_n, *lon_n});
                }
            }
        }
    }
    if (matched_pts.empty()) {
        if (const JsonValue* shape_v = root.find("shape")) {
            if (const auto* shape_s = shape_v->as_string()) {
                (void)decode_polyline6(*shape_s, matched_pts);
            }
        }
    }
    if (matched_pts.empty()) {
        return TV_ROUTE_ERR_NO_SUITABLE_EDGES;
    }

    std::set<uint32_t> distinct_tiles;
    for (const auto& pt : matched_pts) {
        CanonicalTileKey key{};
        if (tile_for_lat_lon(pt.lat, pt.lon, 2u, key)) {
            distinct_tiles.insert(key.packed_graph_id());
        }
    }

    double matched_dist_m = 0.0;
    bool has_edge_len = false;
    if (const JsonValue* edges_v = root.find("edges")) {
        if (const auto* edges = edges_v->as_array()) {
            const double scale = unit_length_to_meters(root);
            for (const auto& edge : *edges) {
                const double* len_n =
                    edge.find("length") != nullptr ? edge.find("length")->as_number() : nullptr;
                if (len_n != nullptr && *len_n >= 0.0) {
                    matched_dist_m += (*len_n) * scale;
                    has_edge_len = true;
                }
            }
        }
    }
    if (!has_edge_len) {
        for (size_t i = 0; i + 1u < matched_pts.size(); ++i) {
            matched_dist_m += haversine_m(matched_pts[i].lat, matched_pts[i].lon,
                                          matched_pts[i + 1u].lat, matched_pts[i + 1u].lon);
        }
    }

    uint32_t* ids_copy = nullptr;
    if (!distinct_tiles.empty()) {
        ids_copy = static_cast<uint32_t*>(std::calloc(distinct_tiles.size(), sizeof(uint32_t)));
        if (ids_copy == nullptr) {
            return TV_ROUTE_ERR_OUT_OF_MEMORY;
        }
        size_t idx = 0u;
        for (uint32_t tid : distinct_tiles) {
            ids_copy[idx++] = tid;
        }
    }

    out_res->matched_distance_m = matched_dist_m;
    out_res->matched_point_count = static_cast<uint32_t>(matched_pts.size());
    out_res->tiles_touched = static_cast<uint32_t>(distinct_tiles.size());
    out_res->tile_ids = ids_copy;
    return TV_ROUTE_OK;
}

} // namespace traverse::route::detail
