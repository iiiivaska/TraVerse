#include "tv_fog_core.h"
#include "tv_fog_h3_adapter.h"
#include "tv_fog_volumetric_sdf.h"
#include "tv_rec_core.h"
#include "tv_route_core.h"
#include "tv_world_tile_router.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <vector>

int run_unified_smoke_tests() {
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
    if (tv_world_tile_router_abi_version() != TV_WORLD_TILE_ROUTER_ABI_VERSION) {
        std::fprintf(stderr, "FAIL: tv_world_tile_router_abi_version mismatch\n");
        return EXIT_FAILURE;
    }
    {
        tv_world_tile_router_t* wr = tv_world_tile_router_create(0u);
        if (wr == nullptr || tv_world_tile_router_max_open_files(wr) != TV_WORLD_TILE_ROUTER_DEFAULT_MAX_OPEN_FILES) {
            std::fprintf(stderr, "FAIL: tv_world_tile_router_create failed\n");
            tv_world_tile_router_destroy(wr);
            return EXIT_FAILURE;
        }
        tv_world_tile_router_destroy(wr);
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

    // Verify Live GPU 3D Volumetric Fog C11 exports (tv_fog_volumetric_sdf.h) in unified binary.
    {
        if (tv_fog_volumetric_sdf_abi_version() != TV_FOG_VOLUMETRIC_SDF_ABI_VERSION) {
            std::fprintf(stderr, "FAIL: tv_fog_volumetric_sdf_abi_version mismatch\n");
            return EXIT_FAILURE;
        }
        const double w156 = tv_fog_volumetric_dissolve_width_meters(15.6);
        if (w156 < 95.0 || w156 > 115.0) {
            std::fprintf(stderr, "FAIL: tv_fog_volumetric_dissolve_width_meters(15.6) out of range\n");
            return EXIT_FAILURE;
        }
        std::vector<uint8_t> lut16(size_t{16} * 16u * 16u * 4u, 0u);
        if (tv_fog_build_volumetric_noise_3d_rgba8(16u, 0u, lut16.data(), lut16.size()) != TV_FOG_SDF_OK) {
            std::fprintf(stderr, "FAIL: tv_fog_build_volumetric_noise_3d_rgba8 failed\n");
            return EXIT_FAILURE;
        }

        tv_fog_union_t* u_sdf = nullptr;
        tv_fog_sdf_session_t* sdf_sess = nullptr;
        if (tv_fog_union_create(&u_sdf) != TV_FOG_OK ||
            tv_fog_union_set_cells(u_sdf, fog_cells, 2u) != TV_FOG_OK ||
            tv_fog_sdf_session_create(&sdf_sess) != TV_FOG_SDF_OK) {
            tv_fog_sdf_session_destroy(sdf_sess);
            tv_fog_union_destroy(u_sdf);
            std::fprintf(stderr, "FAIL: create volumetric SDF session failed\n");
            return EXIT_FAILURE;
        }

        tv_fog_sdf_viewport_params_t vp{};
        vp.center_lat_deg = 55.7544;
        vp.center_lon_deg = 37.6218;
        vp.zoom = 15.6;
        vp.pitch_rad = 0.85;
        vp.bearing_rad = 0.0;
        vp.fov_rad = 0.6435011;
        vp.viewport_width_pt = 390.0;
        vp.viewport_height_pt = 844.0;
        vp.grid_size_px = 128u;

        tv_fog_sdf_view_t sdf_view{};
        tv_fog_sdf_paired_view_t pair{}, current{};
        uint64_t patch_id{};
        tv_fog_sdf_dirty_rect_t dirty{};
        if (tv_fog_sdf_build_viewport_r16f(sdf_sess, u_sdf, &vp, &sdf_view) != TV_FOG_SDF_ERR_INVALID_ARG ||
            sdf_view.r16f_texels || sdf_view.byte_len ||
            tv_fog_union_set_privacy_circles(u_sdf, &far_privacy, 1u) != TV_FOG_OK ||
            tv_fog_sdf_build_viewport_r16f(sdf_sess, u_sdf, &vp, &sdf_view) != TV_FOG_SDF_NEEDS_EXACT_M0 ||
            sdf_view.r16f_texels || sdf_view.byte_len || sdf_view.meta.generation_id ||
            tv_fog_core_set_h3_cells(u_sdf, sample_cells, 2u) != TV_FOG_OK ||
            tv_fog_sdf_build_paired_viewport_r16f(sdf_sess, u_sdf, &vp, &pair) != TV_FOG_SDF_OK ||
            tv_fog_sdf_current_paired_view(sdf_sess, &current) != TV_FOG_SDF_OK ||
            !current.exact_m0.ring_count || current.aux_sdf.r16f_texels != pair.aux_sdf.r16f_texels ||
            !current.generation_id || current.generation_id != pair.aux_sdf.meta.generation_id ||
            tv_rec_lat_lng_to_cell(55.7565, 37.6280, 10, &patch_id) != TV_REC_OK ||
            tv_fog_core_patch_paired_h3(sdf_sess, u_sdf, patch_id, &dirty, &pair) != TV_FOG_SDF_OK ||
            pair.generation_id != current.generation_id + 1 ||
            pair.exact_m0.ring_count != current.exact_m0.ring_count + 1 || dirty.width == 0u) {
            tv_fog_sdf_session_destroy(sdf_sess);
            tv_fog_union_destroy(u_sdf);
            std::fprintf(stderr, "FAIL: volumetric SDF build/current_view/patch smoke failed\n");
            return EXIT_FAILURE;
        }

        tv_fog_volumetric_theme_t theme{};
        tv_fog_volumetric_theme_init_default(TV_FOG_THEME_OBSIDIAN, &theme);
        tv_fog_camera_frame_t cam{};
        cam.center_lat_deg = vp.center_lat_deg;
        cam.center_lon_deg = vp.center_lon_deg;
        cam.zoom = vp.zoom;
        cam.pitch_rad = vp.pitch_rad;
        cam.bearing_rad = vp.bearing_rad;
        cam.fov_rad = vp.fov_rad;
        cam.viewport_width_pt = vp.viewport_width_pt;
        cam.viewport_height_pt = vp.viewport_height_pt;
        tv_fog_volumetric_uniforms_t ubo{};
        if (tv_fog_compute_volumetric_frame_uniforms(&pair.aux_sdf.meta, &cam, &theme, &ubo) != TV_FOG_SDF_OK ||
            ubo.art_tuning_and_flags[1] > 0.72f + 1e-5f) {
            tv_fog_sdf_session_destroy(sdf_sess);
            tv_fog_union_destroy(u_sdf);
            std::fprintf(stderr, "FAIL: tv_fog_compute_volumetric_frame_uniforms smoke failed\n");
            return EXIT_FAILURE;
        }

        tv_fog_sdf_session_destroy(sdf_sess);
        tv_fog_union_destroy(u_sdf);
    }

    // D-5 multi-latitude connectivity regression with real Uber H3 Res-10 cells:
    // verify ring_count == 1 (zero fog gaps) for real H3 gridDisk(1) and 2 km E-W / N-S / 45-deg
    // cycling tracks across 0, 55.75 (Moscow), 59.93 (SPb), 64.15 (Reykjavik), 68.97 (Murmansk), 70, 80 deg N.
    {
        constexpr double kPi = 3.14159265358979323846;
        constexpr double kMetersPerDegLat = 111320.0;
        const double test_lats[] = {0.0, 55.75, 59.93, 64.15, 68.97, 70.0, 80.0};
        const double test_lons[] = {20.0, 37.62, 30.33, -21.94, 33.08, 20.0, 20.0};

        tv_fog_union_t* h = nullptr;
        if (tv_fog_union_create(&h) != TV_FOG_OK || h == nullptr ||
            tv_fog_union_set_style(h, TV_FOG_UNION_STYLE_SHARP_HEX) != TV_FOG_OK) {
            tv_fog_union_destroy(h);
            std::fprintf(stderr, "FAIL: create SHARP_HEX union handle\n");
            return EXIT_FAILURE;
        }

        auto run_real_h3_connectivity = [&](const uint64_t* cell_ids, size_t n, double lat, double lon, const char* tag) -> bool {
            std::vector<tv_rec_fog_cell_resolved_t> res(n);
            if (tv_rec_cells_to_fog_inputs_batch(cell_ids, n, res.data()) != TV_REC_OK) {
                std::fprintf(stderr, "FAIL: batch resolve (%s @ lat=%.2f)\n", tag, lat);
                return false;
            }
            std::vector<tv_fog_union_cell_t> fc(n);
            for (size_t i = 0u; i < n; ++i) {
                fc[i] = tv_fog_union_cell_t{res[i].cell_id, res[i].res7_parent, res[i].res8_parent,
                                            res[i].center_lat, res[i].center_lon};
            }
            if (tv_fog_union_set_cells(h, fc.data(), fc.size()) != TV_FOG_OK) {
                std::fprintf(stderr, "FAIL: set_cells (%s @ lat=%.2f)\n", tag, lat);
                return false;
            }
            const double cos_l = std::max(0.05, std::cos(lat * kPi / 180.0));
            const double pad_lon = std::min(10.0, 0.08 / cos_l);
            tv_fog_union_query_t q{
                std::max(-85.0, lat - 0.08),
                std::min(85.0, lat + 0.08),
                std::max(-180.0, lon - pad_lon),
                std::min(180.0, lon + pad_lon),
                14.0,
                TV_FOG_UNION_LOD_RES10,
                1u
            };
            tv_fog_union_view_t vw{};
            if (tv_fog_union_build(h, &q, &vw) != TV_FOG_OK) {
                std::fprintf(stderr, "FAIL: build (%s @ lat=%.2f)\n", tag, lat);
                return false;
            }
            uint32_t hole_rings = 0u;
            for (uint32_t r = 0u; r < vw.ring_count; ++r) {
                if (vw.ring_kinds[r] == TV_FOG_RING_REVEALED_HOLE) {
                    ++hole_rings;
                }
            }
            if (hole_rings != 1u) {
                std::fprintf(stderr, "FAIL: %s @ lat=%.2f produced %u revealed rings (expected 1, total=%u)\n",
                             tag, lat, hole_rings, vw.ring_count);
                return false;
            }
            return true;
        };

        for (size_t li = 0u; li < sizeof(test_lats) / sizeof(test_lats[0]); ++li) {
            const double lat = test_lats[li];
            const double lon = test_lons[li];
            const double cos_l = std::max(0.05, std::cos(lat * kPi / 180.0));

            // 1. Real H3 Res-10 gridDisk(1) -> 7 adjacent cells -> MUST yield 1 connected ring.
            uint64_t origin = 0u;
            uint64_t disk[7]{};
            size_t disk_n = 0u;
            if (tv_rec_lat_lng_to_cell(lat, lon, 10, &origin) != TV_REC_OK ||
                tv_rec_grid_disk_k1(origin, disk, 7u, &disk_n) != TV_REC_OK || disk_n != 7u) {
                tv_fog_union_destroy(h);
                std::fprintf(stderr, "FAIL: real H3 gridDisk(1) @ lat=%.2f\n", lat);
                return EXIT_FAILURE;
            }
            if (!run_real_h3_connectivity(disk, disk_n, lat, lon, "gridDisk_k1")) {
                tv_fog_union_destroy(h);
                return EXIT_FAILURE;
            }

            // 2. Real H3 Res-10 2 km cycling tracks (E-W, N-S, 45-deg diagonal) -> MUST yield 1 connected ring.
            const double dirs[3][2] = {{1.0, 0.0}, {0.0, 1.0}, {0.70710678, 0.70710678}};
            const char* dir_names[3] = {"track_2km_EW", "track_2km_NS", "track_2km_45deg"};
            for (int d = 0; d < 3; ++d) {
                std::vector<tv_rec_gps_fix_t> fixes;
                fixes.reserve(81u);
                for (int step = 0; step <= 80; ++step) {
                    const double dist_m = static_cast<double>(step) * 25.0; // 2000 m total at 25 m intervals
                    const double f_lat = lat + (dist_m * dirs[d][1]) / kMetersPerDegLat;
                    const double f_lon = lon + (dist_m * dirs[d][0]) / (kMetersPerDegLat * cos_l);
                    tv_rec_gps_fix_t fx{};
                    fx.timestamp_ms = static_cast<int64_t>(step) * 4000;
                    fx.lat_deg = f_lat;
                    fx.lon_deg = f_lon;
                    fx.altitude_m = 150.0f;
                    fx.horizontal_accuracy_m = 4.0f;
                    fx.speed_mps = 6.25f;
                    fixes.push_back(fx);
                }
                uint64_t* track_cells = nullptr;
                size_t track_n = 0u;
                if (tv_rec_track_to_cells(fixes.data(), fixes.size(), 10, &track_cells, &track_n) != TV_REC_OK ||
                    track_n == 0u) {
                    tv_rec_cellset_free(track_cells);
                    tv_fog_union_destroy(h);
                    std::fprintf(stderr, "FAIL: tv_rec_track_to_cells (%s @ lat=%.2f)\n", dir_names[d], lat);
                    return EXIT_FAILURE;
                }
                const bool ok = run_real_h3_connectivity(track_cells, track_n, lat, lon, dir_names[d]);
                tv_rec_cellset_free(track_cells);
                if (!ok) {
                    tv_fog_union_destroy(h);
                    return EXIT_FAILURE;
                }
            }

            // 3. Exact polygon union (7-hex disk + 2 km E-W corridor) at every latitude 0..80 deg N.
            std::vector<double> p_lats, p_lons;
            std::vector<uint32_t> p_offs{0u};
            const double sqrt3 = std::sqrt(3.0);
            constexpr double kHexR = 76.0;
            const double ux = kHexR * sqrt3 * 0.5;
            const double uy = kHexR * 0.5;
            constexpr int dx[6] = {1, 0, -1, -1, 0, 1};
            constexpr int dy[6] = {1, 2, 1, -1, -2, -1};
            auto add_hex = [&](int q, int r) {
                const int cx = 2 * q + r;
                const int cy = 3 * r;
                for (int k = 0; k < 6; ++k) {
                    p_lats.push_back(lat + (static_cast<double>(cy + dy[k]) * uy) / kMetersPerDegLat);
                    p_lons.push_back(lon + (static_cast<double>(cx + dx[k]) * ux) / (kMetersPerDegLat * cos_l));
                }
                p_offs.push_back(static_cast<uint32_t>(p_lats.size()));
            };
            constexpr int d7q[7] = {0, 1, 0, -1, -1, 0, 1};
            constexpr int d7r[7] = {0, 0, 1, 1, 0, -1, -1};
            for (int k = 0; k < 7; ++k) {
                add_hex(d7q[k], d7r[k]);
            }
            for (int q_step = 2; q_step <= 16; ++q_step) {
                add_hex(q_step, 0);
            }
            tv_fog_union_view_t exact_vw{};
            tv_fog_union_facets_view_t exact_facets{};
            if (tv_fog_union_build_exact_polygons(
                    h, p_lats.data(), p_lons.data(), p_offs.data(),
                    static_cast<uint32_t>(p_offs.size() - 1u), nullptr, &exact_vw) != TV_FOG_OK ||
                exact_vw.ring_count != 1u ||
                tv_fog_union_get_facets(h, &exact_facets) != TV_FOG_OK ||
                exact_facets.facet_segment_count < 25u) {
                tv_fog_union_destroy(h);
                std::fprintf(stderr, "FAIL: tv_fog_union_build_exact_polygons @ lat=%.2f (rings=%u, facets=%u)\n",
                             lat, exact_vw.ring_count, exact_facets.facet_segment_count);
                return EXIT_FAILURE;
            }
        }

        tv_fog_union_destroy(h);
    }

    std::printf("Unified TraVerseNativeCore smoke test: PASS (ABI rec=%u route=%u fog=%u, H3=%u)\n",
                tv_rec_abi_version(), tv_route_abi_version(), tv_fog_abi_version(), tv_rec_h3_pin_major());
    return EXIT_SUCCESS;
}

int main() {
    try {
        return run_unified_smoke_tests();
    } catch (...) {
        std::fprintf(stderr, "FAIL: uncaught exception in unified_smoke_test\n");
        return EXIT_FAILURE;
    }
}
