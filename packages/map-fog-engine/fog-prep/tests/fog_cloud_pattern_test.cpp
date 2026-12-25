#include "tv_fog_core.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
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

void test_pot_and_argument_validation() {
    std::vector<uint8_t> buf(static_cast<size_t>(512u) * 512u * 4u, 0xAAu);

    // Null output buffer
    CHECK(tv_fog_build_cloud_tile_rgba(64u, 1u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, nullptr, buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_build_stipple_tile_rgba(64u, 1u, TV_FOG_THEME_ALABASTER, nullptr, buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);

    // Non-POT or out-of-range sizes
    const uint32_t bad_sizes[] = {0u, 1u, 8u, 15u, 17u, 24u, 48u, 100u, 255u, 384u, 513u, 1024u};
    for (uint32_t s : bad_sizes) {
        CHECK(tv_fog_build_cloud_tile_rgba(s, 7u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, buf.data(), buf.size()) ==
              TV_FOG_ERR_INVALID_ARG);
        CHECK(tv_fog_build_stipple_tile_rgba(s, 7u, TV_FOG_THEME_ALPINE, buf.data(), buf.size()) ==
              TV_FOG_ERR_INVALID_ARG);
    }

    // Buffer length too small by 1 byte
    CHECK(tv_fog_build_cloud_tile_rgba(64u, 7u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, buf.data(),
                                       static_cast<size_t>(64u) * 64u * 4u - 1u) ==
          TV_FOG_ERR_INVALID_ARG);

    // Invalid enum values (12 is within C++ [0..15] bit-range for 0..11 enum, UB-free under -fsanitize=enum)
    CHECK(tv_fog_build_cloud_tile_rgba(
              64u, 7u, static_cast<tv_fog_cloud_preset_t>(12), buf.data(), buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);
    CHECK(tv_fog_build_stipple_tile_rgba(64u, 7u, 99u, buf.data(), buf.size()) ==
          TV_FOG_ERR_INVALID_ARG);

    // Valid POT sizes in [16, 512]
    const uint32_t good_sizes[] = {16u, 32u, 64u, 128u, 256u, 512u};
    for (uint32_t s : good_sizes) {
        CHECK(tv_fog_build_cloud_tile_rgba(s, 123u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER, buf.data(),
                                           static_cast<size_t>(s) * static_cast<size_t>(s) * 4u) == TV_FOG_OK);
    }
}

void verify_torus_seam_continuity(
    const std::vector<uint8_t>& rgba,
    uint32_t size_pot,
    const char* label
) {
    // Compare edge wrap delta (col 0 <-> col size-1 and row 0 <-> row size-1) against
    // interior adjacent-pixel delta: on a strictly periodic T^2 surface, seam step deltas
    // must stay bounded on the same order as interior 1-pixel step deltas.
    auto px_diff = [&](uint32_t x0, uint32_t y0, uint32_t x1, uint32_t y1) -> int {
        const size_t i0 = (static_cast<size_t>(y0) * static_cast<size_t>(size_pot) + x0) * 4u;
        const size_t i1 = (static_cast<size_t>(y1) * static_cast<size_t>(size_pot) + x1) * 4u;
        int max_c = 0;
        for (size_t c = 0u; c < 4u; ++c) {
            max_c = std::max(max_c, std::abs(static_cast<int>(rgba[i0 + c]) - static_cast<int>(rgba[i1 + c])));
        }
        return max_c;
    };

    int max_interior_dx = 0;
    int max_interior_dy = 0;
    for (uint32_t y = 0u; y < size_pot; ++y) {
        for (uint32_t x = 0u; x + 1u < size_pot; ++x) {
            max_interior_dx = std::max(max_interior_dx, px_diff(x, y, x + 1u, y));
        }
    }
    for (uint32_t y = 0u; y + 1u < size_pot; ++y) {
        for (uint32_t x = 0u; x < size_pot; ++x) {
            max_interior_dy = std::max(max_interior_dy, px_diff(x, y, x, y + 1u));
        }
    }

    int max_lr_seam = 0;
    for (uint32_t y = 0u; y < size_pot; ++y) {
        max_lr_seam = std::max(max_lr_seam, px_diff(0u, y, size_pot - 1u, y));
    }
    int max_tb_seam = 0;
    for (uint32_t x = 0u; x < size_pot; ++x) {
        max_tb_seam = std::max(max_tb_seam, px_diff(x, 0u, x, size_pot - 1u));
    }

    std::printf("seam check [%s %ux%u]: lr=%d (int_dx=%d), tb=%d (int_dy=%d)\n",
                label, size_pot, size_pot, max_lr_seam, max_interior_dx, max_tb_seam, max_interior_dy);

    CHECK(max_lr_seam <= max_interior_dx + 2);
    CHECK(max_tb_seam <= max_interior_dy + 2);
}

void test_sunlight_zero_guard() {
    const tv_fog_cloud_preset_t sunlight_presets[] = {
        TV_FOG_CLOUD_PRESET_MACRO_SUNLIGHT,
        TV_FOG_CLOUD_PRESET_MICRO_SUNLIGHT,
        TV_FOG_CLOUD_PRESET_STIPPLE_SUNLIGHT,
    };
    std::vector<uint8_t> buf(static_cast<size_t>(256u) * 256u * 4u, 0xFFu);
    for (auto p : sunlight_presets) {
        std::fill(buf.begin(), buf.end(), 0xFFu);
        CHECK(tv_fog_build_cloud_tile_rgba(256u, 99u, p, buf.data(), buf.size()) == TV_FOG_OK);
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

void test_macro_micro_stipple_properties_and_perf() {
    constexpr uint32_t kMacroSize = 512u;
    constexpr uint32_t kMicroSize = 256u;
    constexpr uint32_t kStippleSize = 64u;

    std::vector<uint8_t> macro_ala(static_cast<size_t>(kMacroSize) * kMacroSize * 4u, 0u);
    std::vector<uint8_t> macro_obs(static_cast<size_t>(kMacroSize) * kMacroSize * 4u, 0u);
    std::vector<uint8_t> micro_ala(static_cast<size_t>(kMicroSize) * kMicroSize * 4u, 0u);
    std::vector<uint8_t> stipple_alp(static_cast<size_t>(kStippleSize) * kStippleSize * 4u, 0u);

    // Warm-up
    CHECK(tv_fog_build_cloud_tile_rgba(kMacroSize, 2026u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER,
                                       macro_ala.data(), macro_ala.size()) == TV_FOG_OK);
    CHECK(tv_fog_build_cloud_tile_rgba(kMicroSize, 2026u, TV_FOG_CLOUD_PRESET_MICRO_ALABASTER,
                                       micro_ala.data(), micro_ala.size()) == TV_FOG_OK);

    // Timed 512x512 + 256x256 combined generation across 5 warmed runs (median avoids CI runner jitter).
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
    std::printf("fog_cloud_pattern_test (512x512 macro + 256x256 micro, 5 runs): median=%.3f ms, min=%.3f ms\n",
                median_ms, min_ms);

    // Determinism check
    std::vector<uint8_t> macro_repeat(macro_ala.size(), 0u);
    CHECK(tv_fog_build_cloud_tile_rgba(kMacroSize, 2026u, TV_FOG_CLOUD_PRESET_MACRO_ALABASTER,
                                       macro_repeat.data(), macro_repeat.size()) == TV_FOG_OK);
    CHECK(std::memcmp(macro_ala.data(), macro_repeat.data(), macro_ala.size()) == 0);

    // Different theme palette check (Obsidian is dark indigo, Alabaster is bright airy white/blue)
    CHECK(tv_fog_build_cloud_tile_rgba(kMacroSize, 2026u, TV_FOG_CLOUD_PRESET_MACRO_OBSIDIAN,
                                       macro_obs.data(), macro_obs.size()) == TV_FOG_OK);
    CHECK(macro_ala[0] >= 240u && macro_obs[0] <= 50u && macro_obs[2] > macro_obs[0]);

    // Alpha range verification: Macro (5%..44% => ~13..112), Micro (0%..22% => ~0..56)
    auto alpha_stats = [](const std::vector<uint8_t>& buf) {
        uint8_t mn = 255u;
        uint8_t mx = 0u;
        double sum = 0.0;
        const size_t n = buf.size() / 4u;
        for (size_t i = 0u; i < n; ++i) {
            const uint8_t a = buf[i * 4u + 3u];
            mn = std::min(mn, a);
            mx = std::max(mx, a);
            sum += static_cast<double>(a);
        }
        return std::tuple<uint8_t, uint8_t, double>{mn, mx, sum / static_cast<double>(n)};
    };

    const auto [macro_min_a, macro_max_a, macro_avg_a] = alpha_stats(macro_ala);
    const auto [micro_min_a, micro_max_a, micro_avg_a] = alpha_stats(micro_ala);
    std::printf("alpha ranges: macro=[%u..%u, avg=%.1f], micro=[%u..%u, avg=%.1f]\n",
                macro_min_a, macro_max_a, macro_avg_a, micro_min_a, micro_max_a, micro_avg_a);
    CHECK(macro_min_a >= 12u && macro_min_a <= 16u);  // ~5%
    CHECK(macro_max_a >= 75u && macro_max_a <= 114u); // up to ~44%
    CHECK(micro_min_a <= 2u);                         // ~0%
    CHECK(micro_max_a >= 25u && micro_max_a <= 57u);  // up to ~22%
    CHECK(macro_max_a > micro_max_a);

    // Botanical stipple 64x64: alpha 4..6% (~10..15 / 255)
    CHECK(tv_fog_build_stipple_tile_rgba(kStippleSize, 2026u, TV_FOG_THEME_ALPINE,
                                         stipple_alp.data(), stipple_alp.size()) == TV_FOG_OK);
    const auto [stip_min_a, stip_max_a, stip_avg_a] = alpha_stats(stipple_alp);
    std::printf("stipple 64x64 alpha: [%u..%u, avg=%.1f]\n", stip_min_a, stip_max_a, stip_avg_a);
    CHECK(stip_min_a >= 10u && stip_max_a <= 16u && stip_max_a > stip_min_a);

    // Exact Torus T^2 seam continuity verification
    verify_torus_seam_continuity(macro_ala, kMacroSize, "macro_alabaster");
    verify_torus_seam_continuity(micro_ala, kMicroSize, "micro_alabaster");
    verify_torus_seam_continuity(stipple_alp, kStippleSize, "stipple_alpine");

#if defined(__OPTIMIZE__) && !TV_TEST_SANITIZER
    CHECK(median_ms < 25.0);
#endif
}

} // namespace

int main() {
    try {
        test_pot_and_argument_validation();
        test_sunlight_zero_guard();
        test_macro_micro_stipple_properties_and_perf();
        std::printf("fog_cloud_pattern_test: PASS\n");
        return EXIT_SUCCESS;
    } catch (...) {
        std::fprintf(stderr, "Unexpected exception in fog_cloud_pattern_test\n");
        return EXIT_FAILURE;
    }
}
