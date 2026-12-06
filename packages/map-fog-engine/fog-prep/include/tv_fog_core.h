#ifndef TV_FOG_CORE_H
#define TV_FOG_CORE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define TV_FOG_CORE_ABI_VERSION 1u
#define TV_FOG_H3_PIN_MAJOR 4u

#if defined(_WIN32) || defined(__CYGWIN__)
#  define TV_FOG_API __declspec(dllexport)
#elif defined(__GNUC__) || defined(__clang__)
#  define TV_FOG_API __attribute__((visibility("default")))
#else
#  define TV_FOG_API
#endif

typedef enum tv_fog_status_t {
    TV_FOG_OK = 0,
    TV_FOG_ERR_INVALID_ARG = 1,
    TV_FOG_ERR_OUT_OF_MEMORY = 2,
    TV_FOG_ERR_STALE_GENERATION = 3
} tv_fog_status_t;

typedef struct tv_fog_buffer_t {
    uint8_t* data;
    size_t len;
} tv_fog_buffer_t;

/* Flat POD viewport geometry handle handed across C11 ABI to Metal / isolated GLES adapter. */
typedef struct tv_fog_geometry_t {
    uint64_t generation;
    const float* vertices_xy;
    uint32_t vertex_count;
    uint32_t reserved;
} tv_fog_geometry_t;

/* Returns the compiled C11 ABI version for map-fog-engine/fog-prep. */
TV_FOG_API uint32_t tv_fog_abi_version(void);

/* Returns the pinned Uber H3 major version (4) for cross-SDK parity checks. */
TV_FOG_API uint32_t tv_fog_h3_pin_major(void);

/* Allocates a zero-initialized byte buffer owned by fog-prep. */
TV_FOG_API tv_fog_status_t tv_fog_buffer_alloc(size_t len, tv_fog_buffer_t* out_buf);

/* Releases a buffer allocated by tv_fog_* APIs and resets its fields to zero. */
TV_FOG_API void tv_fog_buffer_free(tv_fog_buffer_t* buf);

#ifdef __cplusplus
}
#endif

#endif /* TV_FOG_CORE_H */
