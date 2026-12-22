#ifndef TV_GAZETTEER_H
#define TV_GAZETTEER_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#if defined(_WIN32) || defined(__CYGWIN__)
#  define TV_GAZETTEER_API __declspec(dllexport)
#elif defined(__GNUC__) || defined(__clang__)
#  define TV_GAZETTEER_API __attribute__((visibility("default")))
#else
#  define TV_GAZETTEER_API
#endif

#define TV_GAZETTEER_OK 0
#define TV_GAZETTEER_ERR_INVALID_ARG 1
#define TV_GAZETTEER_ERR_IO 2
#define TV_GAZETTEER_ERR_FORMAT 3
#define TV_GAZETTEER_ERR_DECOMPRESS 4
#define TV_GAZETTEER_ERR_OOM 5
#define TV_GAZETTEER_ERR_UNSUPPORTED 6

#define TV_GAZETTEER_KIND_PLACE_CITY 1u
#define TV_GAZETTEER_KIND_PLACE_DISTRICT 2u
#define TV_GAZETTEER_KIND_PARK 3u
#define TV_GAZETTEER_KIND_WATER 4u
#define TV_GAZETTEER_KIND_STREET 5u

#define TV_GAZETTEER_FORMAT_VERSION 1u
#define TV_GAZETTEER_MAX_ENTRIES 250000u

typedef struct tv_gazetteer_stats {
    uint32_t tiles_scanned;
    uint32_t entries_written;
    uint32_t elapsed_ms;
} tv_gazetteer_stats_t;

/* Returns 0 on success, non-zero error code on failure. Writes atomically (.tmp + rename). */
TV_GAZETTEER_API int tv_gazetteer_build_from_pmtiles(
    const char* pmtiles_path,
    const char* output_bin_path,
    tv_gazetteer_stats_t* out_stats
);

#ifdef __cplusplus
}
#endif

#endif /* TV_GAZETTEER_H */
