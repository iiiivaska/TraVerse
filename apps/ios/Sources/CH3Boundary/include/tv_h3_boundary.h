#ifndef TV_H3_BOUNDARY_H
#define TV_H3_BOUNDARY_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define TV_H3_MAX_BOUNDARY_VERTS 10

/* Returns 1 if `cell` is a valid Uber H3 v4 cell index, 0 otherwise. */
int tv_h3_is_valid_cell(uint64_t cell);

/* Converts WGS84 (lat_deg, lon_deg) at resolution [0..15] to an H3 v4 cell ID. Returns 0 on success. */
int tv_h3_lat_lng_to_cell(double lat_deg, double lon_deg, int resolution, uint64_t *out_cell);

/* Returns the geographic center (lat_deg, lon_deg) of a valid H3 v4 cell. Returns 0 on success. */
int tv_h3_cell_to_lat_lng(uint64_t cell, double *out_lat_deg, double *out_lon_deg);

/* Returns the exact CCW geographic boundary vertices (in degrees) of a valid H3 v4 cell.
 * `out_lats_deg` and `out_lons_deg` must have capacity >= TV_H3_MAX_BOUNDARY_VERTS (10).
 * Returns 0 on success.
 */
int tv_h3_cell_to_boundary(
    uint64_t cell,
    double *out_lats_deg,
    double *out_lons_deg,
    int *out_count
);

/* Returns k=1 gridDisk (up to 7 cells: center + immediate H3 neighbors). Returns 0 on success. */
int tv_h3_grid_disk_k1(uint64_t origin_cell, uint64_t *out_cells, int *out_count);

#ifdef __cplusplus
}
#endif

#endif /* TV_H3_BOUNDARY_H */
