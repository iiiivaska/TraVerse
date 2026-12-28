#ifndef TV_WORLD_TILE_INTERNAL_HPP
#define TV_WORLD_TILE_INTERNAL_HPP

#include "tv_world_tile_router.h"

#include <cstddef>
#include <cstdint>
#include <vector>

namespace traverse::world_tiles {

constexpr size_t kMaxMvtMergedBytes = static_cast<size_t>(32u) * 1024u * 1024u;

tv_world_tile_status_t merge_mvt_tiles_to_vector(
    const tv_world_mvt_slice_t* tiles,
    size_t tile_count,
    std::vector<uint8_t>& out_bytes
);

}  // namespace traverse::world_tiles

#endif  // TV_WORLD_TILE_INTERNAL_HPP
