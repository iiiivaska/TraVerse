#ifndef TV_FOG_VOLUMETRIC_INTERNAL_HPP
#define TV_FOG_VOLUMETRIC_INTERNAL_HPP

#include "tv_fog_core.h"

namespace traverse::fog::detail {

bool union_is_privacy_excluded(
    const tv_fog_union_t* handle,
    double lat_deg,
    double lon_deg
) noexcept;

tv_fog_status_t union_build_sharp_rings_for_sdf(
    tv_fog_union_t* handle,
    const tv_fog_union_query_t* query,
    double extra_guard_meters,
    tv_fog_union_view_t* out_view
) noexcept;

} // namespace traverse::fog::detail

#endif /* TV_FOG_VOLUMETRIC_INTERNAL_HPP */
