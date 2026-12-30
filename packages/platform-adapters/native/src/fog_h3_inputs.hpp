#pragma once

#include "tv_fog_h3_adapter.h"
#include "../../../ride-recording-core/vendor/h3/include/h3api.h"

#include <algorithm>
#include <numbers>
#include <vector>

namespace traverse::adapters::fog {
constexpr double degrees = 180. / std::numbers::pi;

inline tv_fog_status_t set_h3_cells(tv_fog_union_t* source, const uint64_t* cells, size_t count) noexcept {
    // Invalidate before H3 validation or allocation, including failures before the CSR reaches L0.
    const auto invalid = tv_fog_union_set_exact_cells(source, nullptr, nullptr, nullptr, 0, 0, TV_FOG_UNION_LOD_AUTO);
    if (!source || (count && !cells) || count > 2000000u) return invalid;
    try {
        std::vector<uint64_t> ids;
        if (count) ids.assign(cells, cells + count);
        std::sort(ids.begin(), ids.end());
        ids.erase(std::unique(ids.begin(), ids.end()), ids.end());
        const int resolution = ids.empty() ? 10 : getResolution(ids.front());
        if (resolution != 7 && resolution != 8 && resolution != 10) return invalid;
        const auto lod = resolution == 7 ? TV_FOG_UNION_LOD_RES7 :
                         resolution == 8 ? TV_FOG_UNION_LOD_RES8 : TV_FOG_UNION_LOD_RES10;
        std::vector<double> lat, lon;
        std::vector<uint32_t> offsets{0};
        lat.reserve(ids.size() * 6);
        lon.reserve(ids.size() * 6);
        offsets.reserve(ids.size() + 1);
        for (auto id : ids) {
            CellBoundary cell{};
            if (!isValidCell(id) || getResolution(id) != resolution || cellToBoundary(id, &cell) != E_SUCCESS)
                return invalid;
            for (int i = 0; i < cell.numVerts; ++i) {
                lat.push_back(cell.verts[i].lat * degrees);
                lon.push_back(cell.verts[i].lng * degrees);
            }
            offsets.push_back(static_cast<uint32_t>(lat.size()));
        }
        return tv_fog_union_set_exact_cells(source, lat.data(), lon.data(), offsets.data(),
            static_cast<uint32_t>(ids.size()), offsets.back(), lod);
    } catch (...) {
        return TV_FOG_ERR_OUT_OF_MEMORY;
    }
}

inline tv_fog_sdf_status_t patch_h3(tv_fog_sdf_session_t* session, const tv_fog_union_t* source, uint64_t id,
                                    tv_fog_sdf_dirty_rect_t* rect, tv_fog_sdf_paired_view_t* out) noexcept {
    LatLng center{};
    CellBoundary cell{};
    if (!isValidCell(id) || getResolution(id) != 10 || cellToLatLng(id, &center) != E_SUCCESS ||
        cellToBoundary(id, &cell) != E_SUCCESS) {
        return tv_fog_sdf_patch_paired_hex_r16f(session, source, 0., 0., nullptr, nullptr, 1, rect, out);
    }
    double lat[MAX_CELL_BNDRY_VERTS]{}, lon[MAX_CELL_BNDRY_VERTS]{};
    for (int i = 0; i < cell.numVerts; ++i) {
        lat[i] = cell.verts[i].lat * degrees;
        lon[i] = cell.verts[i].lng * degrees;
    }
    return tv_fog_sdf_patch_paired_hex_r16f(session, source, center.lat * degrees, center.lng * degrees,
        lat, lon, static_cast<uint32_t>(cell.numVerts), rect, out);
}
} // namespace traverse::adapters::fog
