# `map-fog-engine` C11 ABI Contract (`fog-prep/include/tv_fog_core.h`)

- **ABI Version**: `TV_FOG_CORE_ABI_VERSION = 1u`
- **Export Prefix**: `tv_fog_*` (compiled with `-fvisibility=hidden`; public symbols marked `TV_FOG_API`)
- **Cross-`.so` Boundary**: Only flat C11 POD `tv_fog_geometry_t` handles cross into `libtraverse_mapfog_gl.so`.

## Public Symbols (`v0.1.0`)

| Symbol | Signature | Semantics |
| --- | --- | --- |
| `tv_fog_abi_version` | `uint32_t tv_fog_abi_version(void)` | Returns `TV_FOG_CORE_ABI_VERSION` (`1u`). |
| `tv_fog_h3_pin_major` | `uint32_t tv_fog_h3_pin_major(void)` | Returns pinned H3 major version (`4u`). |
| `tv_fog_buffer_alloc` | `tv_fog_status_t tv_fog_buffer_alloc(size_t len, tv_fog_buffer_t* out_buf)` | Allocates a zero-initialized byte buffer owned by `fog-prep`. |
| `tv_fog_buffer_free` | `void tv_fog_buffer_free(tv_fog_buffer_t* buf)` | Frees a buffer allocated by `tv_fog_*` and resets fields to zero. |
