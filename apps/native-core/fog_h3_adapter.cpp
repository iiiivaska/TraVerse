#include "../../packages/platform-adapters/native/src/fog_h3_inputs.hpp"

extern "C" TV_FOG_API tv_fog_status_t tv_fog_core_set_h3_cells(
    tv_fog_union_t* source, const uint64_t* cells, size_t count
) {
    return traverse::adapters::fog::set_h3_cells(source, cells, count);
}

extern "C" TV_FOG_API tv_fog_sdf_status_t tv_fog_core_patch_paired_h3(
    tv_fog_sdf_session_t* session, const tv_fog_union_t* source, uint64_t cell,
    tv_fog_sdf_dirty_rect_t* rect, tv_fog_sdf_paired_view_t* out
) {
    return traverse::adapters::fog::patch_h3(session, source, cell, rect, out);
}
