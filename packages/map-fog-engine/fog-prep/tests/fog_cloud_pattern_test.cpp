#include "tv_fog_core.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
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

#define CHECK(expr)                                                               \
    do {                                                                          \
        if (!(expr)) {                                                            \
            std::fprintf(stderr, "CHECK FAILED (%s:%d): %s\n", __FILE__, __LINE__, #expr); \
            std::abort();                                                         \
        }                                                                         \
    } while (false)

namespace {

void test_size_and_argument_validation() {
    std::vector<uint8_t> buf(static_cast<size_t>(1024u) * 1024u * 4u, 0xAAu);

    // Null output buffer
    CHECK(tv_fog_build_cloud_tile_rgba(64u, 1u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, nullptr, buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_build_stipple_tile_rgba(64u, 1u, TV_FOG_THEME_ALABASTER, nullptr, buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);

    // Invalid cloud sizes (non-POT and not 64-px multiple in [192..1024])
    const uint32_t bad_cloud_sizes[] = {0u, 1u, 8u, 15u, 17u, 24u, 48u, 100u, 127u, 255u, 300u, 513u, 1088u, 2048u};
    for (uint32_t s : bad_cloud_sizes) {
        CHECK(tv_fog_build_cloud_tile_rgba(s, 7u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, buf.data(), buf.size()) ==
              TV_FOG_ERR_INVALID_ARG);
    }

    // Stipple remains strictly POT in [16..512]
    const uint32_t bad_stipple_sizes[] = {0u, 1u, 8u, 15u, 17u, 100u, 192u, 384u, 448u, 704u, 1024u, 2048u};
    for (uint32_t s : bad_stipple_sizes) {
        CHECK(tv_fog_build_stipple_tile_rgba(s, 7u, TV_FOG_THEME_ALPINE, buf.data(), buf.size()) ==
              TV_FOG_ERR_INVALID_ARG);
    }

    // Buffer length too small by 1 byte (including 704x704)
    CHECK(tv_fog_build_cloud_tile_rgba(64u, 7u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, buf.data(),
                                       static_cast<size_t>(64u) * 64u * 4u - 1u) ==
          TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_build_cloud_tile_rgba(704u, 7u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, buf.data(),
                                       static_cast<size_t>(704u) * 704u * 4u - 1u) ==
          TV_FOG_ERR_INVALID_ARG);

    // Invalid enum values (12 is within C++ [0..15] bit-range for 0..11 enum, UB-free under -fsanitize=enum)
    CHECK(tv_fog_build_cloud_tile_rgba(
              64u, 7u, static_cast<tv_fog_cloud_preset_t>(12), buf.data(), buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_build_stipple_tile_rgba(64u, 7u, 99u, buf.data(), buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);

    // Valid cloud sizes: POT [16..1024] + 64-px multiples [192..1024]
    const uint32_t good_cloud_sizes[] = {16u, 32u, 64u, 128u, 192u, 256u, 448u, 512u, 704u, 1024u};
    for (uint32_t s : good_cloud_sizes) {
        CHECK(tv_fog_build_cloud_tile_rgba(s, 123u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, buf.data(),
                                           static_cast<size_t>(s) * static_cast<size_t>(s) * 4u) == TV_FOG_OK);
    }

    // Valid stipple sizes: strictly POT [16..512]
    const uint32_t good_stipple_sizes[] = {16u, 32u, 64u, 128u, 256u, 512u};
    for (uint32_t s : good_stipple_sizes) {
        CHECK(tv_fog_build_stipple_tile_rgba(s, 123u, TV_FOG_THEME_ALPINE, buf.data(),
                                             static_cast<size_t>(s) * static_cast<size_t>(s) * 4u) == TV_FOG_OK);
    }
}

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

void test_sunlight_zero_guard() {
    const tv_fog_cloud_preset_t sunlight_presets[] = {
        TV_FOG_CLOUD_PRESET_MACRO_SUNLIGHT,
        TV_FOG_CLOUD_PRESET_MICRO_SUNLIGHT,
        TV_FOG_CLOUD_PRESET_STIPPLE_SUNLIGHT,
    };
    std::vector<uint8_t> buf(static_cast<size_t>(448u) * 448u * 4u, 0xFFu);
    for (auto p : sunlight_presets) {
        std::fill(buf.begin(), buf.end(), 0xFFu);
        CHECK(tv_fog_build_cloud_tile_rgba(448u, 99u, p, buf.data(), buf.size()) == TV_FOG_OK);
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
    double trough_ratio;         // airy translucent misty troughs (alpha <= 105)
    double luminous_crown_ratio; // bright billowing cloud crowns (alpha >= 175)
    size_t dark_pinhole_count;   // hard dark pinhole outliers inside cloud body (alpha >= 140 && luma < 10)
    uint8_t min_a;
    uint8_t max_a;
    double min_cloud_luma;       // min luminance among dense cloud pixels (alpha >= 140)
    double max_cloud_luma;       // max luminance among dense cloud pixels (alpha >= 140)
};

VolumetricMetrics analyze_macro_tile(const std::vector<uint8_t>& rgba, double min_safe_luma) {
    const size_t n = rgba.size() / 4u;
    size_t troughs = 0u;
    size_t crowns = 0u;
    size_t dark_pinholes = 0u;
    uint8_t mn = 255u;
    uint8_t mx = 0u;
    double min_luma = 255.0;
    double max_luma = 0.0;

    for (size_t i = 0u; i < n; ++i) {
        const double r = static_cast<double>(rgba[i * 4u + 0u]);
        const double g = static_cast<double>(rgba[i * 4u + 1u]);
        const double b = static_cast<double>(rgba[i * 4u + 2u]);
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

void test_volumetric_morphology_contrast_seams_and_perf() {
    constexpr uint32_t kMacroSize = 704u;
    constexpr uint32_t kMicroSize = 448u;
    constexpr uint32_t kLegacyMacroSize = 512u;
    constexpr uint32_t kLegacyMicroSize = 256u;
    constexpr uint32_t kStippleSize = 64u;

    std::vector<uint8_t> macro_ala(static_cast<size_t>(kMacroSize) * kMacroSize * 4u, 0u);
    std::vector<uint8_t> macro_alp(static_cast<size_t>(kMacroSize) * kMacroSize * 4u, 0u);
    std::vector<uint8_t> macro_obs(static_cast<size_t>(kMacroSize) * kMacroSize * 4u, 0u);
    std::vector<uint8_t> micro_ala(static_cast<size_t>(kMicroSize) * kMicroSize * 4u, 0u);
    std::vector<uint8_t> micro_obs(static_cast<size_t>(kMicroSize) * kMicroSize * 4u, 0u);
    std::vector<uint8_t> macro_512(static_cast<size_t>(kLegacyMacroSize) * kLegacyMacroSize * 4u, 0u);
    std::vector<uint8_t> micro_256(static_cast<size_t>(kLegacyMicroSize) * kLegacyMicroSize * 4u, 0u);
    std::vector<uint8_t> stipple_alp(static_cast<size_t>(kStippleSize) * kStippleSize * 4u, 0u);

    // Warm-up
    CHECK(tv_fog_build_cloud_tile_rgba(kMacroSize, 2026u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER,
                                       macro_ala.data(), macro_ala.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba(kMicroSize, 2026u, TV_FOG_CLOUD_PRESET_MICRO_ALABASTER,
                                       micro_ala.data(), micro_ala.size()) == TV_FOG_OK);

    // 5-run median benchmark for coprime 704x704 macro + 448x448 micro
    constexpr size_t kBenchRuns = 5u;
    std::array<double, kBenchRuns> run_ms{};
    for (size_t i = 0u; i < kBenchRuns; ++i) {
        const auto t0 = std::chrono::steady_clock::now();
        CHECK(tv_fog_build_cloud_tile_rgba(kMacroSize, 2026u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER,
                                           macro_ala.data(), macro_ala.size()) == TV_FOG_OK);
        CHECK(tv_fog_build_cloud_tile_rgba(kMicroSize, 2026u, TV_FOG_CLOUD_PRESET_MICRO_ALABASTER,
                                           micro_ala.data(), micro_ala.size()) == TV_FOG_OK);
        const auto t1 = std::chrono::steady_clock::now();
        run_ms[i] = std::chrono::duration<double, std::milli>(t1 - t0).count();
    }
    std::sort(run_ms.begin(), run_ms.end());
    const double min_ms = run_ms[0u];
    const double median_ms = run_ms[kBenchRuns / 2u];
    std::printf("fog_cloud_pattern_test (704x704 macro + 448x448 micro, 5 runs): median=%.3f ms, min=%.3f ms\n",
                median_ms, min_ms);

    // Determinism check
    std::vector<uint8_t> macro_repeat(macro_ala.size(), 0u);
    CHECK(tv_fog_build_cloud_tile_rgba(kMacroSize, 2026u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER,
                                       macro_repeat.data(), macro_repeat.size()) == TV_FOG_OK);
    CHECK(std::memcmp(macro_ala.data(), macro_repeat.data(), macro_ala.size()) == 0);

    // Generate Alpine, Obsidian, and legacy POT sizes
    CHECK(tv_fog_build_cloud_tile_rgba(kMacroSize, 2026u, TV_FOG_CLOUD_PRESET_MACRO_ALPINE,
                                       macro_alp.data(), macro_alp.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba(kMacroSize, 2026u, TV_FOG_CLOUD_PRESET_MACRO_OBSIDIAN,
                                       macro_obs.data(), macro_obs.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba(kMicroSize, 2026u, TV_FOG_CLOUD_PRESET_MICRO_OBSIDIAN,
                                       micro_obs.data(), micro_obs.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba(kLegacyMacroSize, 2026u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER,
                                       macro_512.data(), macro_512.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba(kLegacyMicroSize, 2026u, TV_FOG_CLOUD_PRESET_MICRO_ALABASTER,
                                       micro_256.data(), micro_256.size()) == TV_FOG_OK);

    // Volumetric sea-of-clouds morphology & crease-free low-pass 3D shading contrast assertions
    const VolumetricMetrics m_ala = analyze_macro_tile(macro_ala, 175.0);
    const VolumetricMetrics m_alp = analyze_macro_tile(macro_alp, 165.0);
    const VolumetricMetrics m_obs = analyze_macro_tile(macro_obs, 10.0);

    std::printf(
        "alabaster 704: trough(<=105)=%.1f%% crowns(>=175)=%.1f%% darkPin=%zu alpha=[%u..%u] cloudLuma=[%.1f..%.1f]\n",
        m_ala.trough_ratio * 100.0, m_ala.luminous_crown_ratio * 100.0, m_ala.dark_pinhole_count,
        m_ala.min_a, m_ala.max_a, m_ala.min_cloud_luma, m_ala.max_cloud_luma);
    std::printf(
        "alpine    704: trough(<=105)=%.1f%% crowns(>=175)=%.1f%% darkPin=%zu alpha=[%u..%u] cloudLuma=[%.1f..%.1f]\n",
        m_alp.trough_ratio * 100.0, m_alp.luminous_crown_ratio * 100.0, m_alp.dark_pinhole_count,
        m_alp.min_a, m_alp.max_a, m_alp.min_cloud_luma, m_alp.max_cloud_luma);
    std::printf(
        "obsidian  704: trough(<=105)=%.1f%% crowns(>=175)=%.1f%% darkPin=%zu alpha=[%u..%u] cloudLuma=[%.1f..%.1f]\n",
        m_obs.trough_ratio * 100.0, m_obs.luminous_crown_ratio * 100.0, m_obs.dark_pinhole_count,
        m_obs.min_a, m_obs.max_a, m_obs.min_cloud_luma, m_obs.max_cloud_luma);

    // Airy translucent misty troughs (>= 18% with alpha <= 105), bright billowing crowns (>= 22% with alpha >= 175),
    // 0 dark tie-dye creases or pinhole outliers, and rich sunlit/moonlit crest-vs-underbelly luminance dynamic range.
    CHECK(m_ala.trough_ratio >= 0.18 && m_ala.luminous_crown_ratio >= 0.22);
    CHECK(m_ala.dark_pinhole_count == 0u);
    CHECK(m_ala.min_a >= 28u && m_ala.min_a <= 55u && m_ala.max_a >= 220u && m_ala.max_a <= 245u);
    CHECK(m_ala.max_cloud_luma - m_ala.min_cloud_luma >= 35.0);

    CHECK(m_alp.trough_ratio >= 0.18 && m_alp.luminous_crown_ratio >= 0.22);
    CHECK(m_alp.dark_pinhole_count == 0u);
    CHECK(m_alp.min_a >= 28u && m_alp.min_a <= 55u && m_alp.max_a >= 218u && m_alp.max_a <= 242u);
    CHECK(m_alp.max_cloud_luma - m_alp.min_cloud_luma >= 40.0);

    // Calm moonlit Obsidian clouds: restrained alpha [24..195] & lunar crest luma <= 92 so explored city stays hero.
    CHECK(m_obs.trough_ratio >= 0.18 && m_obs.luminous_crown_ratio >= 0.22);
    CHECK(m_obs.dark_pinhole_count == 0u);
    CHECK(m_obs.min_a >= 24u && m_obs.min_a <= 52u && m_obs.max_a >= 165u && m_obs.max_a <= 198u);
    CHECK(m_obs.max_cloud_luma <= 92.0 && (m_obs.max_cloud_luma - m_obs.min_cloud_luma) >= 35.0);

    // Micro cloud alpha bounds & delicate scattered high-altitude wisp coverage (zero ground cast shadow)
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
    CHECK(micro_obs_min == 0u && micro_obs_max >= 48u && micro_obs_max <= 66u && micro_obs_cov >= 0.30);

    // Botanical stipple 64x64 unchanged: alpha 4..6% (~10..15 / 255)
    CHECK(tv_fog_build_stipple_tile_rgba(kStippleSize, 2026u, TV_FOG_THEME_ALPINE,
                                         stipple_alp.data(), stipple_alp.size()) == TV_FOG_OK);
    const auto [stip_min_a, stip_max_a, stip_cov] = alpha_stats(stipple_alp);
    std::printf("stipple 64x64 alpha: [%u..%u, cov=%.1f%%]\n", stip_min_a, stip_max_a, stip_cov * 100.0);
    CHECK(stip_min_a >= 10u && stip_max_a <= 16u && stip_max_a > stip_min_a);

    // Exact Torus T^2 seam continuity verification across 704, 448, 512, 256, 64
    verify_torus_seam_continuity(macro_ala, kMacroSize, "macro_alabaster_704");
    verify_torus_seam_continuity(macro_obs, kMacroSize, "macro_obsidian_704");
    verify_torus_seam_continuity(micro_ala, kMicroSize, "micro_alabaster_448");
    verify_torus_seam_continuity(macro_512, kLegacyMacroSize, "macro_alabaster_512");
    verify_torus_seam_continuity(micro_256, kLegacyMicroSize, "micro_alabaster_256");
    verify_torus_seam_continuity(stipple_alp, kStippleSize, "stipple_alpine_64");

#if defined(__OPTIMIZE__) && !TV_TEST_SANITIZER
    CHECK(median_ms < 12.0);
#endif
}

} // namespace

int main() {
    try {
        test_size_and_argument_validation();
        test_sunlight_zero_guard();
        test_volumetric_morphology_contrast_seams_and_perf();
        std::printf("fog_cloud_pattern_test: PASS\n");
        return EXIT_SUCCESS;
    } catch (...) {
        std::fprintf(stderr, "Unexpected exception in fog_cloud_pattern_test\n");
        return EXIT_FAILURE;
    }
}
