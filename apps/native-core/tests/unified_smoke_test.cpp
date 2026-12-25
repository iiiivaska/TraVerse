#include "tv_fog_core.h"
#include "tv_rec_core.h"
#include "tv_route_core.h"

#include <cstdio>
#include <cstdlib>
#include <cstring>

int main() {
    if (tv_rec_abi_version() != TV_REC_CORE_ABI_VERSION) {
        std::fprintf(stderr, "FAIL: tv_rec_abi_version mismatch\n");
        return EXIT_FAILURE;
    }
    if (tv_route_abi_version() != TV_ROUTE_CORE_ABI_VERSION) {
        std::fprintf(stderr, "FAIL: tv_route_abi_version mismatch\n");
        return EXIT_FAILURE;
    }
    if (tv_fog_abi_version() != TV_FOG_CORE_ABI_VERSION) {
        std::fprintf(stderr, "FAIL: tv_fog_abi_version mismatch\n");
        return EXIT_FAILURE;
    }
    if (tv_rec_h3_pin_major() != tv_fog_h3_pin_major() || tv_rec_h3_pin_major() != 4u) {
        std::fprintf(stderr, "FAIL: H3 pin parity mismatch\n");
        return EXIT_FAILURE;
    }

    tv_rec_buffer_t rec_buf{};
    if (tv_rec_buffer_alloc(16, &rec_buf) != TV_REC_OK || rec_buf.data == nullptr || rec_buf.len != 16) {
        std::fprintf(stderr, "FAIL: tv_rec_buffer_alloc failed\n");
        return EXIT_FAILURE;
    }
    tv_rec_buffer_free(&rec_buf);
    if (rec_buf.data != nullptr || rec_buf.len != 0) {
        std::fprintf(stderr, "FAIL: tv_rec_buffer_free did not reset buffer\n");
        return EXIT_FAILURE;
    }

    tv_route_buffer_t route_buf{};
    if (tv_route_buffer_alloc(32, &route_buf) != TV_ROUTE_OK || route_buf.data == nullptr || route_buf.len != 32) {
        std::fprintf(stderr, "FAIL: tv_route_buffer_alloc failed\n");
        return EXIT_FAILURE;
    }
    tv_route_buffer_free(&route_buf);

    tv_fog_buffer_t fog_buf{};
    if (tv_fog_buffer_alloc(64, &fog_buf) != TV_FOG_OK || fog_buf.data == nullptr || fog_buf.len != 64) {
        std::fprintf(stderr, "FAIL: tv_fog_buffer_alloc failed\n");
        return EXIT_FAILURE;
    }
    tv_fog_buffer_free(&fog_buf);

    static_assert(sizeof(tv_rec_log_record_t) == 128u, "rec log record size");
    static_assert(sizeof(tv_route_log_record_t) == 128u, "route log record size");
    static_assert(sizeof(tv_fog_log_record_t) == 128u, "fog log record size");
    static_assert(sizeof(tv_rec_fog_cell_resolved_t) == sizeof(tv_fog_union_cell_t),
                  "Batch H3 resolved cell layout must match fog union cell input size");
    if (tv_rec_log_dict_version() != TV_REC_LOG_DICT_VERSION ||
        tv_route_log_dict_version() != TV_ROUTE_LOG_DICT_VERSION ||
        tv_fog_log_dict_version() != TV_FOG_LOG_DICT_VERSION) {
        std::fprintf(stderr, "FAIL: L0 log dict_version mismatch\n");
        return EXIT_FAILURE;
    }
    if (tv_rec_log_event_name(TV_REC_EV_WAL_OPEN) == nullptr ||
        tv_route_log_event_name(TV_ROUTE_EV_ACTOR_OPEN) == nullptr ||
        tv_fog_log_event_name(TV_FOG_EV_PREP_CREATE) == nullptr) {
        std::fprintf(stderr, "FAIL: L0 static log decoder returned NULL\n");
        return EXIT_FAILURE;
    }

    // Verify v2.2.0 unified exports: tv_rec_cells_to_fog_inputs_batch -> tv_fog_union_* + tv_fog_dem_*.
    uint64_t sample_cells[2]{};
    if (tv_rec_lat_lng_to_cell(55.7539, 37.6208, 10, &sample_cells[0]) != TV_REC_OK ||
        tv_rec_lat_lng_to_cell(55.7549, 37.6228, 10, &sample_cells[1]) != TV_REC_OK) {
        std::fprintf(stderr, "FAIL: tv_rec_lat_lng_to_cell failed\n");
        return EXIT_FAILURE;
    }
    tv_rec_fog_cell_resolved_t resolved[2]{};
    if (tv_rec_cells_to_fog_inputs_batch(sample_cells, 2u, resolved) != TV_REC_OK ||
        resolved[0].res7_parent == 0u || resolved[0].res8_parent == 0u) {
        std::fprintf(stderr, "FAIL: tv_rec_cells_to_fog_inputs_batch failed\n");
        return EXIT_FAILURE;
    }

    tv_fog_union_cell_t fog_cells[2]{};
    for (size_t i = 0u; i < 2u; ++i) {
        fog_cells[i].cell_id = resolved[i].cell_id;
        fog_cells[i].res7_parent = resolved[i].res7_parent;
        fog_cells[i].res8_parent = resolved[i].res8_parent;
        fog_cells[i].lat_deg = resolved[i].center_lat;
        fog_cells[i].lon_deg = resolved[i].center_lon;
    }
    tv_fog_union_t* union_handle = nullptr;
    if (tv_fog_union_create(&union_handle) != TV_FOG_OK || union_handle == nullptr) {
        std::fprintf(stderr, "FAIL: tv_fog_union_create failed\n");
        return EXIT_FAILURE;
    }
    tv_fog_privacy_circle_t far_privacy{50.0, 30.0, 500.0};
    if (tv_fog_union_set_cells(union_handle, fog_cells, 2u) != TV_FOG_OK ||
        tv_fog_union_set_privacy_circles(union_handle, &far_privacy, 1u) != TV_FOG_OK) {
        tv_fog_union_destroy(union_handle);
        std::fprintf(stderr, "FAIL: tv_fog_union_set_* failed\n");
        return EXIT_FAILURE;
    }
    tv_fog_union_query_t query{55.74, 55.77, 37.60, 37.64, 13.0, TV_FOG_UNION_LOD_AUTO, 1u};
    tv_fog_union_view_t view{};
    if (tv_fog_union_build(union_handle, &query, &view) != TV_FOG_OK ||
        view.ring_count == 0u || view.mask_geojson_utf8 == nullptr || view.frontier_geojson_utf8 == nullptr) {
        tv_fog_union_destroy(union_handle);
        std::fprintf(stderr, "FAIL: tv_fog_union_build failed\n");
        return EXIT_FAILURE;
    }
    if (tv_fog_union_set_style(union_handle, TV_FOG_UNION_STYLE_SHARP_HEX) != TV_FOG_OK ||
        tv_fog_union_set_max_facets(union_handle, 512u) != TV_FOG_OK ||
        tv_fog_union_build(union_handle, &query, &view) != TV_FOG_OK ||
        view.ring_count == 0u) {
        tv_fog_union_destroy(union_handle);
        std::fprintf(stderr, "FAIL: tv_fog_union sharp-hex build failed\n");
        return EXIT_FAILURE;
    }
    tv_fog_union_facets_view_t facets{};
    if (tv_fog_union_get_facets(union_handle, &facets) != TV_FOG_OK ||
        facets.facets_geojson_utf8 == nullptr) {
        tv_fog_union_destroy(union_handle);
        std::fprintf(stderr, "FAIL: tv_fog_union_get_facets failed\n");
        return EXIT_FAILURE;
    }
    tv_fog_union_destroy(union_handle);

    tv_fog_dem_sample_t dem_samples[4] = {
        {55.74, 37.60, 140, 0},
        {55.74, 37.64, 140, 0},
        {55.77, 37.60, 140, 0},
        {55.77, 37.64, 140, 0},
    };
    tv_fog_dem_bbox_t dem_bbox{55.73, 55.78, 37.59, 37.65, 64u, 10u, 20u};
    tv_fog_dem_output_t dem_out{};
    if (tv_fog_dem_build_relief(dem_samples, 4u, &dem_bbox, &dem_out) != TV_FOG_OK ||
        dem_out.rgba_pixels == nullptr || dem_out.contours_geojson_utf8 == nullptr ||
        dem_out.width == 0u || dem_out.height == 0u) {
        tv_fog_dem_output_free(&dem_out);
        std::fprintf(stderr, "FAIL: tv_fog_dem_build_relief failed\n");
        return EXIT_FAILURE;
    }
    tv_fog_dem_output_free(&dem_out);

    tv_fog_dem_v2_options_t dem_v2_opts{dem_bbox, TV_FOG_DEM_PALETTE_ALABASTER, 6u, 128u, 1.6f, 8.0f};
    tv_fog_dem_output_v2_t dem_v2_out{};
    if (tv_fog_dem_build_relief_v2(dem_samples, 4u, &dem_v2_opts, &dem_v2_out) != TV_FOG_OK ||
        dem_v2_out.rgba_pixels == nullptr || dem_v2_out.terraces_geojson_utf8 == nullptr) {
        tv_fog_dem_output_v2_free(&dem_v2_out);
        std::fprintf(stderr, "FAIL: tv_fog_dem_build_relief_v2 failed\n");
        return EXIT_FAILURE;
    }
    tv_fog_dem_output_v2_free(&dem_v2_out);

    uint8_t tile_buf[64u * 64u * 4u]{};
    if (tv_fog_build_cloud_tile_rgba(64u, 42u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, tile_buf, sizeof(tile_buf)) != TV_FOG_OK ||
        tv_fog_build_stipple_tile_rgba(64u, 42u, TV_FOG_THEME_ALPINE, tile_buf, sizeof(tile_buf)) != TV_FOG_OK) {
        std::fprintf(stderr, "FAIL: tv_fog_build_*_tile_rgba failed\n");
        return EXIT_FAILURE;
    }

    std::printf("Unified TraVerseNativeCore smoke test: PASS (ABI rec=%u route=%u fog=%u, H3=%u)\n",
                tv_rec_abi_version(), tv_route_abi_version(), tv_fog_abi_version(), tv_rec_h3_pin_major());
    return EXIT_SUCCESS;
}
