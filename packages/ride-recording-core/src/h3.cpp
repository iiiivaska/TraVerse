#include "rec_internal.h"
#include "h3api.h"
#include <algorithm>
#include <cstdlib>
#include <memory>

tv_rec_status_t tv_rec_lat_lng_to_cell(double lat, double lon, int res, uint64_t* cell) {
    if (!cell || !traverse::rec::detail::is_valid_lat_lon(lat, lon) || res < 0 || res > 15)
        return TV_REC_ERR_INVALID_ARG;
    LatLng point{degsToRads(lat), degsToRads(lon)};
    return latLngToCell(&point, res, cell) == E_SUCCESS ? TV_REC_OK : TV_REC_ERR_INVALID_ARG;
}

tv_rec_status_t tv_rec_cell_to_lat_lng(uint64_t cell, double* lat, double* lon) {
    LatLng center{};
    if (!lat || !lon || !isValidCell(cell) || cellToLatLng(cell, &center) != E_SUCCESS)
        return TV_REC_ERR_INVALID_ARG;
    *lat = radsToDegs(center.lat);
    *lon = radsToDegs(center.lng);
    return TV_REC_OK;
}

tv_rec_status_t tv_rec_cell_to_parent(uint64_t cell, int res, uint64_t* parent) {
    if (!parent || !isValidCell(cell) || res < 0 || res > getResolution(cell))
        return TV_REC_ERR_INVALID_ARG;
    return cellToParent(cell, res, parent) == E_SUCCESS ? TV_REC_OK : TV_REC_ERR_INVALID_ARG;
}

tv_rec_status_t tv_rec_track_to_cells(const tv_rec_gps_fix_t* fixes, size_t count, int res,
                                      uint64_t** output, size_t* size) {
    if (!output || !size) return TV_REC_ERR_INVALID_ARG;
    *output = nullptr;
    *size = 0;
    if (!fixes || res < 0 || res > 15) return TV_REC_ERR_INVALID_ARG;
    tv_rec_anticheat_result_t result{};
    const auto status = tv_rec_classify_segments(fixes, count, nullptr, nullptr, &result);
    if (status != TV_REC_OK) return status;
    std::unique_ptr<tv_rec_anticheat_result_t, decltype(&tv_rec_anticheat_result_free)>
        cleanup(&result, tv_rec_anticheat_result_free);
    try {
        std::vector<uint64_t> cells;
        for (size_t s = 0; s < result.segment_count; ++s) {
            const auto& segment = result.segments[s];
            if (segment.classification != TV_REC_SEG_CLEAN &&
                segment.classification != TV_REC_SEG_INTERPOLATED_GAP) continue;
            const tv_rec_gps_fix_t* previous = nullptr;
            for (size_t i = segment.start_index; i < segment.end_index; ++i) {
                if (result.point_discarded[i]) continue;
                const auto& next = fixes[i];
                const auto& start = previous ? *previous : next;
                const auto distance = traverse::rec::detail::haversine_distance_m(
                    start.lat_deg, start.lon_deg, next.lat_deg, next.lon_deg);
                const int steps = std::max(1, static_cast<int>(std::ceil(distance / 25.0)));
                const double delta = std::remainder(next.lon_deg - start.lon_deg, 360.0);
                for (int step = 1; step <= steps; ++step) {
                    const double t = static_cast<double>(step) / steps;
                    uint64_t cell;
                    const auto converted = tv_rec_lat_lng_to_cell(std::lerp(start.lat_deg, next.lat_deg, t),
                        std::remainder(start.lon_deg + t * delta, 360.0), res, &cell);
                    if (converted != TV_REC_OK) return converted;
                    if (cells.empty() || cells.back() != cell) cells.push_back(cell);
                }
                previous = &next;
            }
        }
        if (cells.empty()) return TV_REC_OK;
        std::sort(cells.begin(), cells.end());
        cells.erase(std::unique(cells.begin(), cells.end()), cells.end());
        auto* owned = static_cast<uint64_t*>(std::malloc(cells.size() * sizeof(uint64_t)));
        if (!owned) return TV_REC_ERR_OUT_OF_MEMORY;
        std::copy(cells.begin(), cells.end(), owned);
        *output = owned;
        *size = cells.size();
        return TV_REC_OK;
    } catch (const std::exception&) {
        return TV_REC_ERR_OUT_OF_MEMORY;
    }
}
