#ifndef TV_REC_CORE_H
#define TV_REC_CORE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define TV_REC_CORE_ABI_VERSION 1u
#define TV_REC_H3_PIN_MAJOR 4u

#if defined(_WIN32) || defined(__CYGWIN__)
#  define TV_REC_API __declspec(dllexport)
#elif defined(__GNUC__) || defined(__clang__)
#  define TV_REC_API __attribute__((visibility("default")))
#else
#  define TV_REC_API
#endif

typedef enum tv_rec_status_t {
    TV_REC_OK = 0,
    TV_REC_ERR_INVALID_ARG = 1,
    TV_REC_ERR_OUT_OF_MEMORY = 2,
    TV_REC_ERR_IO = 3,
    TV_REC_ERR_CORRUPT_DATA = 4,
    TV_REC_ERR_UNSUPPORTED_VERSION = 5
} tv_rec_status_t;

typedef struct tv_rec_buffer_t {
    uint8_t* data;
    size_t len;
} tv_rec_buffer_t;

/* Returns the compiled C11 ABI version for ride-recording-core. */
TV_REC_API uint32_t tv_rec_abi_version(void);

/* Returns the pinned Uber H3 major version (4) for cross-SDK parity checks. */
TV_REC_API uint32_t tv_rec_h3_pin_major(void);

/* Allocates a zero-initialized byte buffer owned by the SDK allocator. */
TV_REC_API tv_rec_status_t tv_rec_buffer_alloc(size_t len, tv_rec_buffer_t* out_buf);

/* Releases a buffer allocated by tv_rec_* APIs and resets its fields to zero. */
TV_REC_API void tv_rec_buffer_free(tv_rec_buffer_t* buf);

#ifdef __cplusplus
}
#endif

#endif /* TV_REC_CORE_H */
