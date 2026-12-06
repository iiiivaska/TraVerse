# `offline-routing-core` C11 ABI Contract (`tv_route_core.h`)

- **ABI Version**: `TV_ROUTE_CORE_ABI_VERSION = 1u`
- **Export Prefix**: `tv_route_*` (compiled with `-fvisibility=hidden`; public symbols marked `TV_ROUTE_API`)
- **Exception Boundary**: Zero C++ exceptions cross the C11 ABI.

## Public Symbols (`v0.1.0`)

| Symbol | Signature | Semantics |
| --- | --- | --- |
| `tv_route_abi_version` | `uint32_t tv_route_abi_version(void)` | Returns `TV_ROUTE_CORE_ABI_VERSION` (`1u`). |
| `tv_route_buffer_alloc` | `tv_route_status_t tv_route_buffer_alloc(size_t len, tv_route_buffer_t* out_buf)` | Allocates a zero-initialized byte buffer owned by the SDK allocator. |
| `tv_route_buffer_free` | `void tv_route_buffer_free(tv_route_buffer_t* buf)` | Frees a buffer allocated by `tv_route_*` and resets fields to zero. |
