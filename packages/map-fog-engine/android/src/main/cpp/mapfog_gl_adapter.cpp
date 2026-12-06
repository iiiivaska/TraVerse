#include <cstdint>
#include <type_traits>

extern "C" {

// ABI-locked POD layout matching tv_fog_geometry_t (TV_FOG_CORE_ABI_VERSION = 1).
// No C++ STL objects ever cross the boundary between libtraverse_native_core.so
// and libtraverse_mapfog_gl.so.
typedef struct tv_fog_gl_geometry_view_t {
    uint64_t generation;
    const float* vertices_xy;
    uint32_t vertex_count;
    uint32_t reserved;
} tv_fog_gl_geometry_view_t;

static_assert(std::is_standard_layout_v<tv_fog_gl_geometry_view_t>,
              "POD layout required across .so boundary");
static_assert(std::is_trivially_copyable_v<tv_fog_gl_geometry_view_t>,
              "Trivially copyable POD required across .so boundary");

__attribute__((visibility("default")))
uint32_t tv_fog_gl_adapter_abi_version(void) {
    return 1u;
}

} // extern "C"
