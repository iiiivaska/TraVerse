#include "tv_h3_boundary.h"
#include <math.h>
#include <stddef.h>

/* WHY: SwiftPM forbids headerSearchPath outside the package root and rejects .unsafeFlags;
 * wrapping vendored H3 v4 in hidden visibility + H3_PREFIX avoids any symbol collision with TraVerseNativeCore.
 * Includes the complete H3 v4 closure needed by the 5 tv_h3_* entry points (zero undefined H3 symbols). */
#pragma GCC visibility push(hidden)
#include "../../../../packages/ride-recording-core/vendor/h3/lib/algos.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/baseCells.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/bbox.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/coordijk.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/directedEdge.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/faceijk.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/h3Assert.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/h3Index.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/iterators.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/latLng.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/linkedGeo.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/mathExtensions.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/polygon.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/vec2d.c"
#include "../../../../packages/ride-recording-core/vendor/h3/lib/vec3d.c"
/* WHY: vertex.c defines a file-scoped static DIRECTIONS array colliding with algos.c in a unity build. */
#define DIRECTIONS tv_h3_vertex_DIRECTIONS
#include "../../../../packages/ride-recording-core/vendor/h3/lib/vertex.c"
#undef DIRECTIONS
#include "../../../../packages/ride-recording-core/vendor/h3/lib/vertexGraph.c"
#pragma GCC visibility pop

int tv_h3_is_valid_cell(uint64_t cell) {
    return H3_EXPORT(isValidCell)(cell) ? 1 : 0;
}

int tv_h3_lat_lng_to_cell(double lat_deg, double lon_deg, int resolution, uint64_t *out_cell) {
    if (!out_cell || !isfinite(lat_deg) || !isfinite(lon_deg) || resolution < 0 || resolution > 15) {
        return 1;
    }
    if (lat_deg < -90.0 || lat_deg > 90.0 || lon_deg < -180.0 || lon_deg > 180.0) {
        return 1;
    }
    LatLng ll;
    ll.lat = H3_EXPORT(degsToRads)(lat_deg);
    ll.lng = H3_EXPORT(degsToRads)(lon_deg);
    H3Index cell = H3_NULL;
    if (H3_EXPORT(latLngToCell)(&ll, resolution, &cell) != E_SUCCESS || cell == H3_NULL) {
        return 1;
    }
    *out_cell = cell;
    return 0;
}

int tv_h3_cell_to_lat_lng(uint64_t cell, double *out_lat_deg, double *out_lon_deg) {
    if (!out_lat_deg || !out_lon_deg || !H3_EXPORT(isValidCell)(cell)) {
        return 1;
    }
    LatLng ll;
    if (H3_EXPORT(cellToLatLng)(cell, &ll) != E_SUCCESS) {
        return 1;
    }
    *out_lat_deg = H3_EXPORT(radsToDegs)(ll.lat);
    *out_lon_deg = H3_EXPORT(radsToDegs)(ll.lng);
    return 0;
}

int tv_h3_cell_to_boundary(
    uint64_t cell,
    double *out_lats_deg,
    double *out_lons_deg,
    int *out_count
) {
    if (!out_lats_deg || !out_lons_deg || !out_count || !H3_EXPORT(isValidCell)(cell)) {
        return 1;
    }
    CellBoundary boundary;
    if (H3_EXPORT(cellToBoundary)(cell, &boundary) != E_SUCCESS) {
        return 1;
    }
    if (boundary.numVerts < 3 || boundary.numVerts > TV_H3_MAX_BOUNDARY_VERTS) {
        return 1;
    }
    for (int i = 0; i < boundary.numVerts; ++i) {
        out_lats_deg[i] = H3_EXPORT(radsToDegs)(boundary.verts[i].lat);
        out_lons_deg[i] = H3_EXPORT(radsToDegs)(boundary.verts[i].lng);
    }
    *out_count = boundary.numVerts;
    return 0;
}

int tv_h3_grid_disk_k1(uint64_t origin_cell, uint64_t *out_cells, int *out_count) {
    if (!out_cells || !out_count || !H3_EXPORT(isValidCell)(origin_cell)) {
        return 1;
    }
    H3Index ring[7] = {0};
    if (H3_EXPORT(gridDisk)(origin_cell, 1, ring) != E_SUCCESS) {
        return 1;
    }
    int count = 0;
    for (int i = 0; i < 7; ++i) {
        if (ring[i] != H3_NULL) {
            out_cells[count++] = ring[i];
        }
    }
    *out_count = count;
    return 0;
}
