#ifndef TV_ROUTE_CORE_H
#define TV_ROUTE_CORE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define TV_ROUTE_CORE_ABI_VERSION 1u

#if defined(_WIN32) || defined(__CYGWIN__)
#  define TV_ROUTE_API __declspec(dllexport)
#elif defined(__GNUC__) || defined(__clang__)
#  define TV_ROUTE_API __attribute__((visibility("default")))
#else
#  define TV_ROUTE_API
#endif

typedef enum tv_route_status_t {
    TV_ROUTE_OK = 0,
    TV_ROUTE_ERR_INVALID_ARG = 1,
    TV_ROUTE_ERR_OUT_OF_MEMORY = 2,
    TV_ROUTE_ERR_IO = 3,
    TV_ROUTE_ERR_NO_PATH = 4,
    TV_ROUTE_ERR_EPOCH_MISMATCH = 5,
    TV_ROUTE_ERR_ENOSPC = 6
} tv_route_status_t;

typedef struct tv_route_buffer_t {
    uint8_t* data;
    size_t len;
} tv_route_buffer_t;

/* Returns the compiled C11 ABI version for offline-routing-core. */
TV_ROUTE_API uint32_t tv_route_abi_version(void);

/* Allocates a zero-initialized byte buffer owned by the SDK allocator. */
TV_ROUTE_API tv_route_status_t tv_route_buffer_alloc(size_t len, tv_route_buffer_t* out_buf);

/* Releases a buffer allocated by tv_route_* APIs and resets its fields to zero. */
TV_ROUTE_API void tv_route_buffer_free(tv_route_buffer_t* buf);

#ifdef __cplusplus
}
#endif

#endif /* TV_ROUTE_CORE_H */
