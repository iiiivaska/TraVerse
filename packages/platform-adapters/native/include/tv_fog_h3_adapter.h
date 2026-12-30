#pragma once

#include "tv_fog_volumetric_sdf.h"

#ifdef __cplusplus
extern "C" {
#endif

TV_FOG_API tv_fog_status_t tv_fog_core_set_h3_cells(tv_fog_union_t* source, const uint64_t* cells, size_t count);
TV_FOG_API tv_fog_sdf_status_t tv_fog_core_patch_paired_h3(
    tv_fog_sdf_session_t* session, const tv_fog_union_t* source, uint64_t cell,
    tv_fog_sdf_dirty_rect_t* rect, tv_fog_sdf_paired_view_t* out
);

#ifdef __cplusplus
}
#endif
