#include "tv_fog_core.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <tuple>
#include <vector>

#if defined(__has_feature)
#  define TV_TEST_HAS_ASAN __has_feature(address_sanitizer)
#  define TV_TEST_HAS_TSAN __has_feature(thread_sanitizer)
#else
#  define TV_TEST_HAS_ASAN 0
#  define TV_TEST_HAS_TSAN 0
#endif
#if defined(__SANITIZE_ADDRESS__) || TV_TEST_HAS_ASAN || defined(__SANITIZE_THREAD__) || TV_TEST_HAS_TSAN
#  define TV_TEST_SANITIZER 1
#else
#  define TV_TEST_SANITIZER 0
#endif

static_assert(sizeof(tv_fog_cloud_tuning_t) == 64u, "tv_fog_cloud_tuning_t must be exactly 64 bytes");

#define CHECK(expr)                                                                       \
    do {                                                                                  \
        if (!(expr)) {                                                                    \
            std::fprintf(stderr, "CHECK FAILED (%s:%d): %s\n", __FILE__, __LINE__, #expr); \
            std::abort();                                                                 \
        }                                                                                 \
    } while (false)

namespace {

void verify_torus_seam_continuity(
    const std::vector<uint8_t>& rgba,
    uint32_t size_px,
    const char* label
) {
    auto px_diff = [&](uint32_t x0, uint32_t y0, uint32_t x1, uint32_t y1) -> int {
        const size_t i0 = (static_cast<size_t>(y0) * static_cast<size_t>(size_px) + x0) * 4u;
        const size_t i1 = (static_cast<size_t>(y1) * static_cast<size_t>(size_px) + x1) * 4u;
        int max_c = 0;
        for (size_t c = 0u; c < 4u; ++c) {
            max_c = std::max(max_c, std::abs(static_cast<int>(rgba[i0 + c]) - static_cast<int>(rgba[i1 + c])));
        }
        return max_c;
    };

    int max_interior_dx = 0;
    int max_interior_dy = 0;
    for (uint32_t y = 0u; y < size_px; ++y) {
        for (uint32_t x = 0u; x + 1u < size_px; ++x) {
            max_interior_dx = std::max(max_interior_dx, px_diff(x, y, x + 1u, y));
        }
    }
    for (uint32_t y = 0u; y + 1u < size_px; ++y) {
        for (uint32_t x = 0u; x < size_px; ++x) {
            max_interior_dy = std::max(max_interior_dy, px_diff(x, y, x, y + 1u));
        }
    }

    int max_lr_seam = 0;
    for (uint32_t y = 0u; y < size_px; ++y) {
        max_lr_seam = std::max(max_lr_seam, px_diff(0u, y, size_px - 1u, y));
    }
    int max_tb_seam = 0;
    for (uint32_t x = 0u; x < size_px; ++x) {
        max_tb_seam = std::max(max_tb_seam, px_diff(x, 0u, x, size_px - 1u));
    }

    std::printf("seam check [%s %ux%u]: lr=%d (int_dx=%d), tb=%d (int_dy=%d)\n",
                label, size_px, size_px, max_lr_seam, max_interior_dx, max_tb_seam, max_interior_dy);

    CHECK(max_lr_seam <= max_interior_dx + 2);
    CHECK(max_tb_seam <= max_interior_dy + 2);
}

void test_size_and_argument_validation() {
    CHECK(sizeof(tv_fog_cloud_tuning_t) == 64u);

    // Null-safe init_default and exact default constants
    tv_fog_cloud_tuning_init_default(nullptr);
    tv_fog_cloud_tuning_t def{};
    tv_fog_cloud_tuning_init_default(&def);
    CHECK(def.struct_size == 64u);
    CHECK(def.parallax_layers == 3u);
    CHECK(std::fabs(def.clearing_threshold - 0.34f) < 1e-6f);
    CHECK(std::fabs(def.clearing_softness - 0.30f) < 1e-6f);
    CHECK(std::fabs(def.coverage_bias - 0.022f) < 1e-6f);
    CHECK(std::fabs(def.trough_alpha_floor - 0.22f) < 1e-6f);
    CHECK(std::fabs(def.puff_radius_scale - 1.03f) < 1e-6f);
    CHECK(std::fabs(def.canopy_saturation_h - 0.78f) < 1e-6f);
    CHECK(std::fabs(def.puff_contrast - 1.08f) < 1e-6f);
    CHECK(std::fabs(def.underbelly_strength - 1.12f) < 1e-6f);
    CHECK(std::fabs(def.lighting_gain - 1.12f) < 1e-6f);
    CHECK(std::fabs(def.shadow_opacity_scale - 1.35f) < 1e-6f);
    CHECK(std::fabs(def.shadow_offset_cells - 3.5f) < 1e-6f);
    CHECK(std::fabs(def.crown_height_threshold - 0.74f) < 1e-6f);
    CHECK(std::fabs(def.deck_base_height_m - 58.0f) < 1e-6f);
    CHECK(std::fabs(def.deck_thickness_m - 24.0f) < 1e-6f);

    std::vector<uint8_t> buf(static_cast<size_t>(1024u) * 1024u * 4u, 0xAAu);

    // Null output buffer
    CHECK(tv_fog_build_cloud_tile_rgba(64u, 1u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, nullptr, buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(64u, 1u, TV_FOG_CLOUD_PRESET_CROWN_ALABASTER, &def, nullptr, buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_build_stipple_tile_rgba(64u, 1u, TV_FOG_THEME_ALABASTER, nullptr, buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);

    // Invalid struct_size (non-zero != 64)
    tv_fog_cloud_tuning_t bad_size = def;
    for (uint32_t sz : {1u, 32u, 60u, 68u, 128u}) {
        bad_size.struct_size = sz;
        CHECK(tv_fog_build_cloud_tile_rgba_v2(64u, 7u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, &bad_size,
                                              buf.data(), buf.size()) == TV_FOG_ERR_INVALID_ARG);
    }

    // v1 delegates to v2(parallax_layers = 0) for 2D FillLayer compatibility (embedded SE shadow +
    // un-pre-compensated 2D Obsidian colors), while v2(nullptr) == v2(struct_size=0) == v2(parallax_layers=3).
    std::vector<uint8_t> tile_v1(static_cast<size_t>(64u) * 64u * 4u, 0u);
    std::vector<uint8_t> tile_v2_2d(tile_v1.size(), 0u);
    std::vector<uint8_t> tile_null(tile_v1.size(), 0u);
    std::vector<uint8_t> tile_zero_sz(tile_v1.size(), 0u);
    std::vector<uint8_t> tile_def(tile_v1.size(), 0u);
    tv_fog_cloud_tuning_t def_2d = def;
    def_2d.parallax_layers = 0u;
    tv_fog_cloud_tuning_t zero_sz{};
    zero_sz.struct_size = 0u;

    for (auto p : {TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, TV_FOG_CLOUD_PRESET_MACRO_OBSIDIAN,
                   TV_FOG_CLOUD_PRESET_MICRO_OBSIDIAN}) {
        CHECK(tv_fog_build_cloud_tile_rgba(64u, 42u, p, tile_v1.data(), tile_v1.size()) == TV_FOG_OK);
        CHECK(tv_fog_build_cloud_tile_rgba_v2(64u, 42u, p, &def_2d, tile_v2_2d.data(), tile_v2_2d.size()) == TV_FOG_OK);
        CHECK(tv_fog_build_cloud_tile_rgba_v2(64u, 42u, p, nullptr, tile_null.data(), tile_null.size()) == TV_FOG_OK);
        CHECK(tv_fog_build_cloud_tile_rgba_v2(64u, 42u, p, &zero_sz, tile_zero_sz.data(), tile_zero_sz.size()) ==
              TV_FOG_OK);
        CHECK(tv_fog_build_cloud_tile_rgba_v2(64u, 42u, p, &def, tile_def.data(), tile_def.size()) == TV_FOG_OK);
        CHECK(std::memcmp(tile_v1.data(), tile_v2_2d.data(), tile_v1.size()) == 0);
        CHECK(std::memcmp(tile_null.data(), tile_zero_sz.data(), tile_v1.size()) == 0);
        CHECK(std::memcmp(tile_null.data(), tile_def.data(), tile_v1.size()) == 0);
        CHECK(std::memcmp(tile_v1.data(), tile_def.data(), tile_v1.size()) != 0);
    }

    // Invalid cloud sizes (non-POT and not 64-px multiple in [192..1024])
    const uint32_t bad_cloud_sizes[] = {0u, 1u, 8u, 15u, 17u, 24u, 48u, 100u, 127u, 255u, 300u, 513u, 1088u, 2048u};
    for (uint32_t s : bad_cloud_sizes) {
        CHECK(tv_fog_build_cloud_tile_rgba(s, 7u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, buf.data(), buf.size()) ==
              TV_FOG_ERR_INVALID_ARG);
        CHECK(tv_fog_build_cloud_tile_rgba_v2(s, 7u, TV_FOG_CLOUD_PRESET_CROWN_ALABASTER, &def, buf.data(),
                                              buf.size()) == TV_FOG_ERR_INVALID_ARG);
    }

    // Stipple remains strictly POT in [16..512]
    const uint32_t bad_stipple_sizes[] = {0u, 1u, 8u, 15u, 17u, 100u, 192u, 384u, 448u, 704u, 1024u, 2048u};
    for (uint32_t s : bad_stipple_sizes) {
        CHECK(tv_fog_build_stipple_tile_rgba(s, 7u, TV_FOG_THEME_ALPINE, buf.data(), buf.size()) ==
              TV_FOG_ERR_INVALID_ARG);
    }

    // Buffer length too small by 1 byte
    CHECK(tv_fog_build_cloud_tile_rgba_v2(64u, 7u, TV_FOG_CLOUD_PRESET_GROUND_SHADOW_ALABASTER, &def, buf.data(),
                                          static_cast<size_t>(64u) * 64u * 4u - 1u) == TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(704u, 7u, TV_FOG_CLOUD_PRESET_CROWN_ALABASTER, &def, buf.data(),
                                          static_cast<size_t>(704u) * 704u * 4u - 1u) == TV_FOG_ERR_INVALID_ARG);

    // Invalid enum value (20 is within [0..31] bit-range for 0..19 enum, UB-free under -fsanitize=enum)
    CHECK(tv_fog_build_cloud_tile_rgba_v2(
              64u, 7u, static_cast<tv_fog_cloud_preset_t>(20), &def, buf.data(), buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_build_stipple_tile_rgba(64u, 7u, 99u, buf.data(), buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);

    // Valid cloud sizes: POT [16..1024] + 64-px multiples [192..1024]
    const uint32_t good_cloud_sizes[] = {16u, 32u, 64u, 128u, 192u, 256u, 448u, 512u, 704u, 1024u};
    for (uint32_t s : good_cloud_sizes) {
        CHECK(tv_fog_build_cloud_tile_rgba_v2(s, 123u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, &def, buf.data(),
                                              static_cast<size_t>(s) * static_cast<size_t>(s) * 4u) == TV_FOG_OK);
    }

    // Valid stipple sizes: strictly POT [16..512]
    const uint32_t good_stipple_sizes[] = {16u, 32u, 64u, 128u, 256u, 512u};
    for (uint32_t s : good_stipple_sizes) {
        CHECK(tv_fog_build_stipple_tile_rgba(s, 123u, TV_FOG_THEME_ALPINE, buf.data(),
                                             static_cast<size_t>(s) * static_cast<size_t>(s) * 4u) == TV_FOG_OK);
    }
}

void test_tuning_sanitization_and_clamping() {
    const float nan_v = std::numeric_limits<float>::quiet_NaN();
    const float pinf = std::numeric_limits<float>::infinity();
    const float ninf = -std::numeric_limits<float>::infinity();

    tv_fog_cloud_tuning_t def{};
    tv_fog_cloud_tuning_init_default(&def);

    // All-NaN floats must fall back identically to default tuning (except parallax_layers)
    tv_fog_cloud_tuning_t nan_t = def;
    nan_t.clearing_threshold = nan_v;
    nan_t.clearing_softness = nan_v;
    nan_t.coverage_bias = nan_v;
    nan_t.trough_alpha_floor = nan_v;
    nan_t.puff_radius_scale = nan_v;
    nan_t.canopy_saturation_h = nan_v;
    nan_t.puff_contrast = nan_v;
    nan_t.underbelly_strength = nan_v;
    nan_t.lighting_gain = nan_v;
    nan_t.shadow_opacity_scale = nan_v;
    nan_t.shadow_offset_cells = nan_v;
    nan_t.crown_height_threshold = nan_v;
    nan_t.deck_base_height_m = nan_v;
    nan_t.deck_thickness_m = nan_v;

    constexpr uint32_t kSz = 192u;
    std::vector<uint8_t> ref_buf(static_cast<size_t>(kSz) * kSz * 4u, 0u);
    std::vector<uint8_t> nan_buf(ref_buf.size(), 0u);
    for (auto p : {TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, TV_FOG_CLOUD_PRESET_CROWN_ALPINE,
                   TV_FOG_CLOUD_PRESET_GROUND_SHADOW_OBSIDIAN, TV_FOG_CLOUD_PRESET_MICRO_ALABASTER}) {
        CHECK(tv_fog_build_cloud_tile_rgba_v2(kSz, 2026u, p, &def, ref_buf.data(), ref_buf.size()) == TV_FOG_OK);
        CHECK(tv_fog_build_cloud_tile_rgba_v2(kSz, 2026u, p, &nan_t, nan_buf.data(), nan_buf.size()) == TV_FOG_OK);
        CHECK(std::memcmp(ref_buf.data(), nan_buf.data(), ref_buf.size()) == 0);
    }

    // Extreme +Inf / -Inf / huge positive & negative values must clamp cleanly & keep torus seam continuity
    tv_fog_cloud_tuning_t hi_t{};
    hi_t.struct_size = sizeof(tv_fog_cloud_tuning_t);
    hi_t.parallax_layers = 999u;
    hi_t.clearing_threshold = 99.0f;
    hi_t.clearing_softness = 99.0f;
    hi_t.coverage_bias = 50.0f;
    hi_t.trough_alpha_floor = 50.0f;
    hi_t.puff_radius_scale = 50.0f; // Must stay clamped so max_rad <= 1.12 preserving 3x3 torus wrap!
    hi_t.canopy_saturation_h = 50.0f;
    hi_t.puff_contrast = 50.0f;
    hi_t.underbelly_strength = 50.0f;
    hi_t.lighting_gain = 50.0f;
    hi_t.shadow_opacity_scale = 50.0f;
    hi_t.shadow_offset_cells = 50.0f;
    hi_t.crown_height_threshold = 50.0f;
    hi_t.deck_base_height_m = pinf;
    hi_t.deck_thickness_m = ninf;

    tv_fog_cloud_tuning_t lo_t{};
    lo_t.struct_size = sizeof(tv_fog_cloud_tuning_t);
    lo_t.parallax_layers = 0u;
    lo_t.clearing_threshold = -99.0f;
    lo_t.clearing_softness = -99.0f;
    lo_t.coverage_bias = -50.0f;
    lo_t.trough_alpha_floor = -50.0f;
    lo_t.puff_radius_scale = -50.0f;
    lo_t.canopy_saturation_h = -50.0f;
    lo_t.puff_contrast = -50.0f;
    lo_t.underbelly_strength = -50.0f;
    lo_t.lighting_gain = -50.0f;
    lo_t.shadow_opacity_scale = -50.0f;
    lo_t.shadow_offset_cells = -50.0f;
    lo_t.crown_height_threshold = -50.0f;
    lo_t.deck_base_height_m = -10.0f;
    lo_t.deck_thickness_m = -10.0f;

    std::vector<uint8_t> clamp_buf(static_cast<size_t>(kSz) * kSz * 4u, 0u);
    for (auto p : {TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, TV_FOG_CLOUD_PRESET_CROWN_ALABASTER,
                   TV_FOG_CLOUD_PRESET_GROUND_SHADOW_ALABASTER, TV_FOG_CLOUD_PRESET_MICRO_OBSIDIAN}) {
        CHECK(tv_fog_build_cloud_tile_rgba_v2(kSz, 777u, p, &hi_t, clamp_buf.data(), clamp_buf.size()) == TV_FOG_OK);
        verify_torus_seam_continuity(clamp_buf, kSz, "clamped_hi");
        CHECK(tv_fog_build_cloud_tile_rgba_v2(kSz, 777u, p, &lo_t, clamp_buf.data(), clamp_buf.size()) == TV_FOG_OK);
        verify_torus_seam_continuity(clamp_buf, kSz, "clamped_lo");
    }

    // Verify tuning parameters actually steer output deterministically:
    // 1. shadow_opacity_scale == 0 -> GROUND_SHADOW becomes uniform Rayleigh veil (min_a == max_a)
    tv_fog_cloud_tuning_t no_sh = def;
    no_sh.shadow_opacity_scale = 0.0f;
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kSz, 2026u, TV_FOG_CLOUD_PRESET_GROUND_SHADOW_ALABASTER, &no_sh,
                                          clamp_buf.data(), clamp_buf.size()) == TV_FOG_OK);
    uint8_t gs_min = 255u;
    uint8_t gs_max = 0u;
    for (size_t i = 0u; i < static_cast<size_t>(kSz) * kSz; ++i) {
        const uint8_t a = clamp_buf[i * 4u + 3u];
        gs_min = std::min(gs_min, a);
        gs_max = std::max(gs_max, a);
    }
    CHECK(gs_min == gs_max && gs_min >= 54u && gs_min <= 58u); // 0.22 * 255 = 56

    // 2. parallax_layers == 0 (legacy 2D) embeds shadow in MACRO, so output differs from parallax_layers == 3
    tv_fog_cloud_tuning_t flat2d = def;
    flat2d.parallax_layers = 0u;
    std::vector<uint8_t> macro_3d(clamp_buf.size(), 0u);
    std::vector<uint8_t> macro_2d(clamp_buf.size(), 0u);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kSz, 2026u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, &def,
                                          macro_3d.data(), macro_3d.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kSz, 2026u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, &flat2d,
                                          macro_2d.data(), macro_2d.size()) == TV_FOG_OK);
    CHECK(std::memcmp(macro_3d.data(), macro_2d.data(), macro_3d.size()) != 0);

    // 3. Raising crown_height_threshold shrinks CROWN active area monotonically
    tv_fog_cloud_tuning_t crown_low = def;
    crown_low.crown_height_threshold = 0.55f;
    tv_fog_cloud_tuning_t crown_high = def;
    crown_high.crown_height_threshold = 0.85f;
    std::vector<uint8_t> c_lo(clamp_buf.size(), 0u);
    std::vector<uint8_t> c_hi(clamp_buf.size(), 0u);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kSz, 2026u, TV_FOG_CLOUD_PRESET_CROWN_ALABASTER, &crown_low,
                                          c_lo.data(), c_lo.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kSz, 2026u, TV_FOG_CLOUD_PRESET_CROWN_ALABASTER, &crown_high,
                                          c_hi.data(), c_hi.size()) == TV_FOG_OK);
    size_t act_lo = 0u;
    size_t act_hi = 0u;
    for (size_t i = 0u; i < static_cast<size_t>(kSz) * kSz; ++i) {
        if (c_lo[i * 4u + 3u] >= 16u) {
            ++act_lo;
        }
        if (c_hi[i * 4u + 3u] >= 16u) {
            ++act_hi;
        }
    }
    CHECK(act_lo > act_hi && act_hi > 0u);
}

void test_sunlight_zero_guard() {
    const tv_fog_cloud_preset_t sunlight_presets[] = {
        TV_FOG_CLOUD_PRESET_MACRO_SUNLIGHT,
        TV_FOG_CLOUD_PRESET_MICRO_SUNLIGHT,
        TV_FOG_CLOUD_PRESET_STIPPLE_SUNLIGHT,
        TV_FOG_CLOUD_PRESET_CROWN_SUNLIGHT,
        TV_FOG_CLOUD_PRESET_GROUND_SHADOW_SUNLIGHT,
    };
    tv_fog_cloud_tuning_t def{};
    tv_fog_cloud_tuning_init_default(&def);
    std::vector<uint8_t> buf(static_cast<size_t>(448u) * 448u * 4u, 0xFFu);
    for (auto p : sunlight_presets) {
        std::fill(buf.begin(), buf.end(), 0xFFu);
        CHECK(tv_fog_build_cloud_tile_rgba_v2(448u, 99u, p, &def, buf.data(), buf.size()) == TV_FOG_OK);
        for (uint8_t b : buf) {
            CHECK(b == 0u);
        }
    }

    std::vector<uint8_t> stipple(static_cast<size_t>(64u) * 64u * 4u, 0xFFu);
    CHECK(tv_fog_build_stipple_tile_rgba(64u, 99u, TV_FOG_THEME_SUNLIGHT, stipple.data(), stipple.size()) == TV_FOG_OK);
    for (uint8_t b : stipple) {
        CHECK(b == 0u);
    }
}

struct VolumetricMetrics {
    double visual_gap_ratio;     // airy translucent misty troughs (alpha <= 105)
    double luminous_crown_ratio; // bright billowing cloud body (alpha >= 175)
    size_t dark_pinhole_count;   // hard dark pinhole outliers inside dense cloud body
    uint8_t min_a;
    uint8_t max_a;
    double min_cloud_luma;
    double max_cloud_luma;
};

VolumetricMetrics analyze_macro_tile(
    const std::vector<uint8_t>& rgba,
    double min_safe_luma,
    double light_r = 1.0,
    double light_g = 1.0,
    double light_b = 1.0
) {
    const size_t n = rgba.size() / 4u;
    size_t troughs = 0u;
    size_t crowns = 0u;
    size_t dark_pinholes = 0u;
    uint8_t mn = 255u;
    uint8_t mx = 0u;
    double min_luma = 255.0;
    double max_luma = 0.0;

    for (size_t i = 0u; i < n; ++i) {
        const double r = static_cast<double>(rgba[i * 4u + 0u]) * light_r;
        const double g = static_cast<double>(rgba[i * 4u + 1u]) * light_g;
        const double b = static_cast<double>(rgba[i * 4u + 2u]) * light_b;
        const uint8_t a = rgba[i * 4u + 3u];
        const double luma = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        mn = std::min(mn, a);
        mx = std::max(mx, a);
        if (a <= 105u) {
            ++troughs;
        }
        if (a >= 175u) {
            ++crowns;
        }
        if (a >= 130u) {
            min_luma = std::min(min_luma, luma);
            max_luma = std::max(max_luma, luma);
            if (luma < min_safe_luma) {
                ++dark_pinholes;
            }
        }
    }

    const auto nf = static_cast<double>(n);
    return VolumetricMetrics{
        static_cast<double>(troughs) / nf,
        static_cast<double>(crowns) / nf,
        dark_pinholes,
        mn,
        mx,
        min_luma,
        max_luma,
    };
}

void test_all_20_presets_morphology_seams_and_perf() {
    constexpr uint32_t kMacroSize = 704u;
    constexpr uint32_t kMicroSize = 448u;
    constexpr uint32_t kLegacyMacroSize = 512u;
    constexpr uint32_t kLegacyMicroSize = 256u;
    constexpr uint32_t kStippleSize = 64u;
    constexpr uint32_t kSeed = 0x54563335u;

    tv_fog_cloud_tuning_t def{};
    tv_fog_cloud_tuning_init_default(&def);

    std::vector<uint8_t> gs_ala(static_cast<size_t>(kMacroSize) * kMacroSize * 4u, 0u);
    std::vector<uint8_t> macro_ala(gs_ala.size(), 0u);
    std::vector<uint8_t> crown_ala(gs_ala.size(), 0u);
    std::vector<uint8_t> micro_ala(static_cast<size_t>(kMicroSize) * kMicroSize * 4u, 0u);

    std::vector<uint8_t> gs_alp(gs_ala.size(), 0u);
    std::vector<uint8_t> macro_alp(gs_ala.size(), 0u);
    std::vector<uint8_t> crown_alp(gs_ala.size(), 0u);

    std::vector<uint8_t> gs_obs(gs_ala.size(), 0u);
    std::vector<uint8_t> macro_obs(gs_ala.size(), 0u);
    std::vector<uint8_t> crown_obs(gs_ala.size(), 0u);
    std::vector<uint8_t> micro_obs(micro_ala.size(), 0u);

    // Warm-up
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_GROUND_SHADOW_ALABASTER, &def,
                                          gs_ala.data(), gs_ala.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, &def,
                                          macro_ala.data(), macro_ala.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_CROWN_ALABASTER, &def,
                                          crown_ala.data(), crown_ala.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kMicroSize, kSeed + 1u, TV_FOG_CLOUD_PRESET_MICRO_ALABASTER, &def,
                                          micro_ala.data(), micro_ala.size()) == TV_FOG_OK);

    // 5-run median benchmark for ALL 4 tiles (704 ground-shadow + 704 macro + 704 crown + 448 micro)
    constexpr size_t kBenchRuns = 5u;
    std::array<double, kBenchRuns> run_ms{};
    for (size_t i = 0u; i < kBenchRuns; ++i) {
        const auto t0 = std::chrono::steady_clock::now();
        CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_GROUND_SHADOW_ALABASTER, &def,
                                              gs_ala.data(), gs_ala.size()) == TV_FOG_OK);
        CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, &def,
                                              macro_ala.data(), macro_ala.size()) == TV_FOG_OK);
        CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_CROWN_ALABASTER, &def,
                                              crown_ala.data(), crown_ala.size()) == TV_FOG_OK);
        CHECK(tv_fog_build_cloud_tile_rgba_v2(kMicroSize, kSeed + 1u, TV_FOG_CLOUD_PRESET_MICRO_ALABASTER, &def,
                                              micro_ala.data(), micro_ala.size()) == TV_FOG_OK);
        const auto t1 = std::chrono::steady_clock::now();
        run_ms[i] = std::chrono::duration<double, std::milli>(t1 - t0).count();
    }
    std::sort(run_ms.begin(), run_ms.end());
    const double min_ms = run_ms[0u];
    const double median_ms = run_ms[kBenchRuns / 2u];
    std::printf(
        "fog_cloud_pattern_test (ALL 4 tiles 704+704+704+448, 5 runs): median=%.3f ms, min=%.3f ms\n",
        median_ms, min_ms);

    // Determinism check
    std::vector<uint8_t> crown_repeat(crown_ala.size(), 0u);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_CROWN_ALABASTER, &def,
                                          crown_repeat.data(), crown_repeat.size()) == TV_FOG_OK);
    CHECK(std::memcmp(crown_ala.data(), crown_repeat.data(), crown_ala.size()) == 0);

    // Generate Alpine and Obsidian stacks
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_GROUND_SHADOW_ALPINE, &def,
                                          gs_alp.data(), gs_alp.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_MACRO_ALPINE, &def,
                                          macro_alp.data(), macro_alp.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_CROWN_ALPINE, &def,
                                          crown_alp.data(), crown_alp.size()) == TV_FOG_OK);

    CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_GROUND_SHADOW_OBSIDIAN, &def,
                                          gs_obs.data(), gs_obs.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_MACRO_OBSIDIAN, &def,
                                          macro_obs.data(), macro_obs.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kMacroSize, kSeed, TV_FOG_CLOUD_PRESET_CROWN_OBSIDIAN, &def,
                                          crown_obs.data(), crown_obs.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba_v2(kMicroSize, kSeed + 1u, TV_FOG_CLOUD_PRESET_MICRO_OBSIDIAN, &def,
                                          micro_obs.data(), micro_obs.size()) == TV_FOG_OK);

    // Analyze dense airy cumulus defaults (visual_gaps in 10%..18%, target ~14.4%)
    const VolumetricMetrics m_ala = analyze_macro_tile(macro_ala, 175.0);
    const VolumetricMetrics m_alp = analyze_macro_tile(macro_alp, 165.0);
    // Obsidian elevated clouds are pre-compensated for MapLibre's #8AB4F8 lunar light (0.563, 0.734, 1.000)
    const VolumetricMetrics m_obs_lit = analyze_macro_tile(macro_obs, 10.0, 0.563, 0.734, 1.000);

    std::printf(
        "alabaster 704: visual_gaps(<=105)=%.2f%% crowns(>=175)=%.1f%% darkPin=%zu alpha=[%u..%u] cloudLuma=[%.1f..%.1f]\n",
        m_ala.visual_gap_ratio * 100.0, m_ala.luminous_crown_ratio * 100.0, m_ala.dark_pinhole_count,
        m_ala.min_a, m_ala.max_a, m_ala.min_cloud_luma, m_ala.max_cloud_luma);
    std::printf(
        "alpine    704: visual_gaps(<=105)=%.2f%% crowns(>=175)=%.1f%% darkPin=%zu alpha=[%u..%u] cloudLuma=[%.1f..%.1f]\n",
        m_alp.visual_gap_ratio * 100.0, m_alp.luminous_crown_ratio * 100.0, m_alp.dark_pinhole_count,
        m_alp.min_a, m_alp.max_a, m_alp.min_cloud_luma, m_alp.max_cloud_luma);
    std::printf(
        "obsidian  704 (post-#8AB4F8): visual_gaps(<=105)=%.2f%% crowns(>=175)=%.1f%% darkPin=%zu alpha=[%u..%u] renderedLuma=[%.1f..%.1f]\n",
        m_obs_lit.visual_gap_ratio * 100.0, m_obs_lit.luminous_crown_ratio * 100.0, m_obs_lit.dark_pinhole_count,
        m_obs_lit.min_a, m_obs_lit.max_a, m_obs_lit.min_cloud_luma, m_obs_lit.max_cloud_luma);

    // Dense lush cloud sea: visual_gaps strictly in [10%..18%] on day themes
    CHECK(m_ala.visual_gap_ratio >= 0.10 && m_ala.visual_gap_ratio <= 0.18);
    CHECK(m_ala.luminous_crown_ratio >= 0.55);
    CHECK(m_ala.dark_pinhole_count == 0u);
    CHECK(m_ala.min_a >= 50u && m_ala.min_a <= 64u && m_ala.max_a >= 228u && m_ala.max_a <= 242u);
    CHECK(m_ala.max_cloud_luma - m_ala.min_cloud_luma >= 30.0);

    CHECK(m_alp.visual_gap_ratio >= 0.10 && m_alp.visual_gap_ratio <= 0.18);
    CHECK(m_alp.luminous_crown_ratio >= 0.55);
    CHECK(m_alp.dark_pinhole_count == 0u);
    CHECK(m_alp.min_a >= 50u && m_alp.min_a <= 64u && m_alp.max_a >= 225u && m_alp.max_a <= 240u);
    CHECK(m_alp.max_cloud_luma - m_alp.min_cloud_luma >= 35.0);

    // Calm moonlit Obsidian clouds after #8AB4F8 lunar light multiplication (peak alpha 0.64 -> 163)
    CHECK(m_obs_lit.dark_pinhole_count == 0u);
    CHECK(m_obs_lit.min_a >= 36u && m_obs_lit.min_a <= 50u && m_obs_lit.max_a >= 158u && m_obs_lit.max_a <= 170u);
    CHECK(m_obs_lit.max_cloud_luma <= 68.0 && (m_obs_lit.max_cloud_luma - m_obs_lit.min_cloud_luma) >= 25.0);

    // Verify CROWN concentricity & smooth dome coverage (zero donut holes / zero outside-macro specks)
    auto analyze_crown = [&](const std::vector<uint8_t>& crown, const std::vector<uint8_t>& macro, const char* name) {
        const size_t n = crown.size() / 4u;
        size_t active = 0u;
        size_t outside_macro_body = 0u;
        uint8_t mn = 255u;
        uint8_t mx = 0u;
        for (size_t i = 0u; i < n; ++i) {
            const uint8_t ca = crown[i * 4u + 3u];
            const uint8_t ma = macro[i * 4u + 3u];
            mn = std::min(mn, ca);
            mx = std::max(mx, ca);
            if (ca >= 16u) {
                ++active;
                if (ma < 100u) {
                    ++outside_macro_body;
                }
            }
        }
        const double cov = static_cast<double>(active) / static_cast<double>(n);
        std::printf("crown %s 704: cov(>=16)=%.1f%% alpha=[%u..%u] outsideMacro=%zu\n",
                    name, cov * 100.0, mn, mx, outside_macro_body);
        CHECK(mn == 0u);
        CHECK(cov >= 0.30 && cov <= 0.62);
        CHECK(outside_macro_body == 0u);
        return mx;
    };
    const uint8_t crown_ala_max = analyze_crown(crown_ala, macro_ala, "alabaster");
    const uint8_t crown_alp_max = analyze_crown(crown_alp, macro_alp, "alpine");
    const uint8_t crown_obs_max = analyze_crown(crown_obs, macro_obs, "obsidian");
    CHECK(crown_ala_max >= 210u && crown_ala_max <= 232u); // 0.88 * 255 = 224
    CHECK(crown_alp_max >= 210u && crown_alp_max <= 232u);
    CHECK(crown_obs_max >= 124u && crown_obs_max <= 140u); // 0.52 * 255 = 133

    // Verify Obsidian CROWN post-#8AB4F8 rendered crest hits calm lunar #35496E (luma ~70)
    const VolumetricMetrics m_obs_crown_lit = analyze_macro_tile(crown_obs, 10.0, 0.563, 0.734, 1.000);
    std::printf("crown obsidian 704 (post-#8AB4F8): renderedLuma=[%.1f..%.1f]\n",
                m_obs_crown_lit.min_cloud_luma, m_obs_crown_lit.max_cloud_luma);
    CHECK(m_obs_crown_lit.max_cloud_luma <= 78.0);

    // Verify GROUND_SHADOW alpha bounds (veil + cast shadow)
    auto check_ground_shadow = [&](const std::vector<uint8_t>& gs, uint8_t exp_veil_lo, uint8_t exp_veil_hi,
                                   uint8_t exp_peak_lo, uint8_t exp_peak_hi, const char* name) {
        const size_t n = gs.size() / 4u;
        uint8_t mn = 255u;
        uint8_t mx = 0u;
        for (size_t i = 0u; i < n; ++i) {
            const uint8_t a = gs[i * 4u + 3u];
            mn = std::min(mn, a);
            mx = std::max(mx, a);
        }
        std::printf("ground_shadow %s 704: alpha=[%u..%u]\n", name, mn, mx);
        CHECK(mn >= exp_veil_lo && mn <= exp_veil_hi);
        CHECK(mx >= exp_peak_lo && mx <= exp_peak_hi);
        CHECK(mx > mn + 15u);
    };
    check_ground_shadow(gs_ala, 54u, 64u, 76u, 102u, "alabaster");
    check_ground_shadow(gs_alp, 51u, 61u, 74u, 102u, "alpine");
    check_ground_shadow(gs_obs, 94u, 104u, 126u, 160u, "obsidian");

    // Micro cloud alpha bounds
    auto alpha_stats = [](const std::vector<uint8_t>& buf) {
        uint8_t mn = 255u;
        uint8_t mx = 0u;
        size_t active = 0u;
        const size_t n = buf.size() / 4u;
        for (size_t i = 0u; i < n; ++i) {
            const uint8_t a = buf[i * 4u + 3u];
            mn = std::min(mn, a);
            mx = std::max(mx, a);
            if (a >= 8u) {
                ++active;
            }
        }
        return std::tuple<uint8_t, uint8_t, double>{mn, mx, static_cast<double>(active) / static_cast<double>(n)};
    };
    const auto [micro_ala_min, micro_ala_max, micro_ala_cov] = alpha_stats(micro_ala);
    const auto [micro_obs_min, micro_obs_max, micro_obs_cov] = alpha_stats(micro_obs);
    std::printf("micro 448: alabaster=[%u..%u cov=%.1f%%], obsidian=[%u..%u cov=%.1f%%]\n",
                micro_ala_min, micro_ala_max, micro_ala_cov * 100.0,
                micro_obs_min, micro_obs_max, micro_obs_cov * 100.0);
    CHECK(micro_ala_min == 0u && micro_ala_max >= 70u && micro_ala_max <= 92u && micro_ala_cov >= 0.30);
    CHECK(micro_obs_min == 0u && micro_obs_max >= 44u && micro_obs_max <= 60u && micro_obs_cov >= 0.30);

    // Torus T^2 seam continuity on ALL 20 presets (0..19)!
    std::vector<uint8_t> preset_buf(static_cast<size_t>(kMacroSize) * kMacroSize * 4u, 0u);
    for (uint32_t p_u32 = 0u; p_u32 <= 19u; ++p_u32) {
        const auto p = static_cast<tv_fog_cloud_preset_t>(p_u32);
        const uint32_t kind = p_u32 / 4u;
        const uint32_t sz = (kind == 2u) ? kStippleSize : (kind == 1u ? kMicroSize : kMacroSize);
        preset_buf.resize(static_cast<size_t>(sz) * sz * 4u);
        CHECK(tv_fog_build_cloud_tile_rgba_v2(sz, kSeed, p, &def, preset_buf.data(), preset_buf.size()) == TV_FOG_OK);
        char lbl[48];
        std::snprintf(lbl, sizeof(lbl), "preset_%u", p_u32);
        verify_torus_seam_continuity(preset_buf, sz, lbl);
    }

    // Also verify legacy POT sizes (512 & 256)
    std::vector<uint8_t> legacy_512(static_cast<size_t>(kLegacyMacroSize) * kLegacyMacroSize * 4u, 0u);
    std::vector<uint8_t> legacy_256(static_cast<size_t>(kLegacyMicroSize) * kLegacyMicroSize * 4u, 0u);
    CHECK(tv_fog_build_cloud_tile_rgba(kLegacyMacroSize, kSeed, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER,
                                       legacy_512.data(), legacy_512.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba(kLegacyMicroSize, kSeed, TV_FOG_CLOUD_PRESET_MICRO_ALABASTER,
                                       legacy_256.data(), legacy_256.size()) == TV_FOG_OK);
    verify_torus_seam_continuity(legacy_512, kLegacyMacroSize, "legacy_macro_512");
    verify_torus_seam_continuity(legacy_256, kLegacyMicroSize, "legacy_micro_256");

#if defined(__OPTIMIZE__) && !TV_TEST_SANITIZER
    CHECK(median_ms < 16.0);
#endif
}

} // namespace

int main() {
    try {
        test_size_and_argument_validation();
        test_tuning_sanitization_and_clamping();
        test_sunlight_zero_guard();
        test_all_20_presets_morphology_seams_and_perf();
        std::printf("fog_cloud_pattern_test: PASS\n");
        return EXIT_SUCCESS;
    } catch (...) {
        std::fprintf(stderr, "Unexpected exception in fog_cloud_pattern_test\n");
        return EXIT_FAILURE;
    }
}
