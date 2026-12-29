#ifndef TV_WORLD_TILE_ROUTER_H
#define TV_WORLD_TILE_ROUTER_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define TV_WORLD_TILE_ROUTER_ABI_VERSION 1u
#define TV_WORLD_TILE_ROUTER_DEFAULT_MAX_OPEN_FILES 16u
#define TV_WORLD_TILE_ROUTER_MIN_OPEN_FILES 4u
#define TV_WORLD_TILE_ROUTER_MAX_OPEN_FILES 32u
#define TV_WORLD_TILE_MAX_ZOOM 22u

#ifndef TV_FOG_API
#  if defined(_WIN32) || defined(__CYGWIN__)
#    define TV_FOG_API __declspec(dllexport)
#  elif defined(__GNUC__) || defined(__clang__)
#    define TV_FOG_API __attribute__((visibility("default")))
#  else
#    define TV_FOG_API
#  endif
#endif

typedef enum tv_world_tile_status_t {
    TV_WORLD_TILE_OK = 0,
    TV_WORLD_TILE_NOT_FOUND = 1,
    TV_WORLD_TILE_ERR_INVALID_ARG = 2,
    TV_WORLD_TILE_ERR_IO = 3,
    TV_WORLD_TILE_ERR_CORRUPT = 4,
    TV_WORLD_TILE_ERR_OOM = 5
} tv_world_tile_status_t;

/* Fixed LP64 layout (56 bytes): verified by static_assert and Swift ABI tests. */
typedef struct tv_world_pack_entry_t {
    const char* pack_id;
    const char* basemap_pmtiles_path;
    double min_lon;
    double min_lat;
    double max_lon;
    double max_lat;
    uint32_t priority_rank;
    uint8_t is_clipped_poly;
    uint8_t is_world_base;
    uint8_t reserved[2];
} tv_world_pack_entry_t;

/* Fixed LP64 layout (32 bytes): verified by static_assert and Swift ABI tests. */
typedef struct tv_world_tile_result_t {
    uint8_t* data;
    size_t len;
    uint64_t generation;
    uint8_t is_gzipped;
    uint8_t was_merged;
    uint16_t source_pack_count;
    uint32_t reserved;
} tv_world_tile_result_t;

typedef struct tv_world_mvt_slice_t {
    const uint8_t* data;
    size_t len;
} tv_world_mvt_slice_t;

typedef struct tv_world_tile_router_t tv_world_tile_router_t;

TV_FOG_API uint32_t tv_world_tile_router_abi_version(void);

/* max_open_files == 0 uses default 16; non-zero is clamped to [4, 32]. */
TV_FOG_API tv_world_tile_router_t* tv_world_tile_router_create(uint32_t max_open_files);

TV_FOG_API void tv_world_tile_router_destroy(tv_world_tile_router_t* router);

TV_FOG_API tv_world_tile_status_t tv_world_tile_router_set_packs(
    tv_world_tile_router_t* router,
    const tv_world_pack_entry_t* entries,
    size_t count,
    uint64_t* out_generation
);

TV_FOG_API uint64_t tv_world_tile_router_generation(const tv_world_tile_router_t* router);

TV_FOG_API uint32_t tv_world_tile_router_open_fd_count(const tv_world_tile_router_t* router);

TV_FOG_API uint32_t tv_world_tile_router_max_open_files(const tv_world_tile_router_t* router);

TV_FOG_API tv_world_tile_status_t tv_world_tile_router_get_tile(
    tv_world_tile_router_t* router,
    uint8_t z,
    uint32_t x,
    uint32_t y,
    tv_world_tile_result_t* out
);

TV_FOG_API void tv_world_tile_result_destroy(tv_world_tile_result_t* res);

/* True MVT v2 layer-level protobuf merger (uncompressed MVT inputs -> merged uncompressed MVT). */
TV_FOG_API tv_world_tile_status_t tv_world_mvt_merge_tiles(
    const tv_world_mvt_slice_t* tiles,
    size_t tile_count,
    tv_world_tile_result_t* out
);

#ifdef __cplusplus
}
#endif

#endif /* TV_WORLD_TILE_ROUTER_H */
