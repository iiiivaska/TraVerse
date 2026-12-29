#ifndef TV_FOG_VOLUMETRIC_INTERNAL_HPP
#define TV_FOG_VOLUMETRIC_INTERNAL_HPP

#include "tv_fog_core.h"

#include <atomic>
#include <memory>

namespace traverse::fog::detail {

struct UnionRevision {
    std::atomic<uint64_t> geometry{0};
    std::atomic<uint64_t> mask{0};
};

std::shared_ptr<const UnionRevision> union_revision(const tv_fog_union_t* handle) noexcept;
bool union_uses_exact_cells(const tv_fog_union_t* handle) noexcept;
double union_exact_inradius_merc(const tv_fog_union_t* handle) noexcept;
double lattice_inradius_merc(uint32_t lod) noexcept;
uint32_t union_sdf_lod(tv_fog_union_t* handle, double zoom, uint32_t requested) noexcept;

bool union_is_privacy_excluded(
    const tv_fog_union_t* handle,
    uint32_t lod,
    double lat_deg,
    double lon_deg,
    const double* vertex_lats,
    const double* vertex_lons,
    uint32_t vertex_count
) noexcept;

tv_fog_status_t union_build_sharp_rings_for_sdf(
    tv_fog_union_t* handle,
    const tv_fog_union_query_t* query,
    double extra_guard_meters,
    tv_fog_union_view_t* out_view
) noexcept;

} // namespace traverse::fog::detail

#endif /* TV_FOG_VOLUMETRIC_INTERNAL_HPP */
