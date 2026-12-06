# `ride-recording-core` C11 ABI Contract (`tv_rec_core.h`)

- **ABI Version**: `TV_REC_CORE_ABI_VERSION = 1u`
- **Export Prefix**: `tv_rec_*` (compiled with `-fvisibility=hidden`; public symbols marked `TV_REC_API`)
- **Exception Boundary**: Zero C++ exceptions cross the C11 ABI.

## Public Symbols (`v0.1.0`)

| Symbol | Signature | Semantics |
| --- | --- | --- |
| `tv_rec_abi_version` | `uint32_t tv_rec_abi_version(void)` | Returns `TV_REC_CORE_ABI_VERSION` (`1u`). |
| `tv_rec_h3_pin_major` | `uint32_t tv_rec_h3_pin_major(void)` | Returns pinned H3 major version (`4u`). |
| `tv_rec_buffer_alloc` | `tv_rec_status_t tv_rec_buffer_alloc(size_t len, tv_rec_buffer_t* out_buf)` | Allocates a zero-initialized byte buffer owned by the SDK allocator. |
| `tv_rec_buffer_free` | `void tv_rec_buffer_free(tv_rec_buffer_t* buf)` | Frees a buffer allocated by `tv_rec_*` and resets fields to zero. |
