#!/usr/bin/env python3
"""TDD tests for packages/design-system Token SSOT codegen and AST Zero-Hardcode Gate."""

from __future__ import annotations

import json
import re
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
DS_ROOT = REPO_ROOT / "packages/design-system"
TOOLS_DIR = DS_ROOT / "tools"

if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

import check_zero_hardcode as zero_hardcode  # noqa: E402
import generate_tokens as token_gen  # noqa: E402

FORBIDDEN_DOMAIN_TERMS_RE = re.compile(
    r"\b(?:quest|quests|bike|bikes|achievement|achievements|traversepro|rider|riders|friend|friends|group\s+ride|group\s+rides)\b",
    re.IGNORECASE,
)


def _copy_design_system(dst: Path) -> Path:
    def _ignore(_dir: str, names: list[str]) -> set[str]:
        return {n for n in names if n in {".build", "build", ".gradle", "__pycache__", ".swiftpm"}}

    target = dst / "design-system"
    shutil.copytree(DS_ROOT, target, ignore=_ignore)
    return target


class TestDesignSystemTokenSSOT(unittest.TestCase):
    def test_live_tokens_valid_and_zero_drift(self) -> None:
        vt = token_gen.validate_tokens(DS_ROOT)
        self.assertEqual(vt.variable_count, 298)
        self.assertEqual(len(vt.primitives), 78)
        self.assertEqual(len(vt.themes), 3)
        for theme in vt.themes.values():
            self.assertEqual(len(theme.tokens), 46)
            self.assertEqual(theme.scalars.get("map.hex-interior-opacity"), 0.0)
        self.assertEqual(len(vt.metrics), 67)
        self.assertEqual(vt.metrics["metrics.cartography.frontier-width-z10"], 0.7)
        self.assertEqual(vt.metrics["metrics.cartography.frontier-width-z12"], 0.9)
        self.assertEqual(vt.metrics["metrics.cartography.frontier-width-z14"], 1.1)
        self.assertEqual(vt.metrics["metrics.cartography.frontier-width-z15"], 1.25)
        self.assertEqual(vt.metrics["metrics.cartography.frontier-width-z17"], 1.4)
        self.assertEqual(vt.metrics["metrics.cartography.frontier-width-sunlight-z10"], 1.35)
        self.assertEqual(vt.metrics["metrics.cartography.frontier-width-sunlight-z17"], 1.75)
        self.assertEqual(vt.metrics["metrics.cartography.hex-facet-width-min"], 0.38)
        self.assertEqual(vt.metrics["metrics.cartography.hex-facet-width-max"], 0.5)
        self.assertEqual(vt.metrics["metrics.cartography.hex-facet-min-zoom"], 13.5)
        self.assertEqual(vt.metrics["metrics.cartography.hex-facet-opacity"], 0.075)
        self.assertEqual(vt.metrics["metrics.cartography.frontier-miter-limit"], 2.05)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-parallax-layers"], 3.0)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-clearing-threshold"], 0.34)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-clearing-softness"], 0.30)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-coverage-bias"], 0.022)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-trough-alpha-floor"], 0.22)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-puff-radius-scale"], 1.03)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-canopy-saturation-h"], 0.78)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-puff-contrast"], 1.08)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-underbelly-strength"], 1.12)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-lighting-gain"], 1.12)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-shadow-opacity-scale"], 1.35)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-shadow-offset-cells"], 3.5)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-crown-height-threshold"], 0.74)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-deck-base-height-m"], 58.0)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-deck-thickness-m"], 24.0)
        self.assertEqual(vt.metrics["metrics.cartography.building-max-height-m"], 54.0)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-amphitheater-inset-macro-m"], 68.0)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-amphitheater-inset-upper-m"], 96.0)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-collar-3d-opacity-ratio"], 0.25)
        self.assertEqual(vt.metrics["metrics.cartography.cloud-crown-opacity"], 0.90)
        self.assertEqual(vt.metrics["metrics.cartography.route-xray-opacity"], 0.38)
        self.assertEqual(vt.metrics["metrics.radius.sheet"], 32.0)
        self.assertEqual(vt.metrics["metrics.radius.dock"], 28.0)
        self.assertEqual(vt.metrics["metrics.radius.dock-pill"], 24.0)
        self.assertEqual(vt.metrics["metrics.radius.card"], 22.0)
        self.assertEqual(vt.metrics["metrics.radius.inner-card"], 16.0)
        self.assertEqual(vt.metrics["metrics.radius.button-lg"], 16.0)
        self.assertEqual(vt.metrics["metrics.radius.button-md"], 12.0)
        self.assertEqual(vt.metrics["metrics.radius.chip"], 12.0)
        self.assertEqual(vt.metrics["metrics.radius.badge-sm"], 8.0)
        self.assertEqual(vt.metrics["metrics.radius.pill"], 999.0)
        self.assertEqual(len(vt.font_families) + len(vt.font_sizes), 12)
        self.assertEqual(len(vt.text_styles), 12)
        self.assertEqual(len(vt.text_styles_v2), 11)
        self.assertEqual(len(vt.presets), 9)
        self.assertEqual(vt.font_sizes.get("typography.font-size.hud-speed"), 58.0)
        self.assertEqual(vt.text_styles_v2["hud-speed-hero"]["fontSize"], 64.0)
        self.assertEqual(vt.text_styles_v2["hud-maneuver-distance"]["fontSize"], 30.0)
        self.assertFalse(vt.text_styles_v2["button-label"]["uppercase"])
        self.assertEqual(vt.text_styles_v2["button-label"]["fontSize"], 16.0)
        self.assertEqual(len(vt.elevation), 3)
        self.assertEqual(token_gen.run_generator(DS_ROOT, check=True), 0)

    def test_v3_four_modes_wcag_sunlight_12_to_1_and_zero_legacy_leaks(self) -> None:
        vt = token_gen.validate_tokens(DS_ROOT)

        # Mode 1: Alabaster (Signature Daylight)
        alabaster = vt.presets[("alabaster", "atlas-light")]
        self.assertEqual(alabaster.tokens["surface.canvas"].hex_canonical, "#F5F7FA")
        self.assertEqual(alabaster.tokens["surface.primary"].hex_canonical, "#FFFFFF")
        self.assertEqual(alabaster.tokens["surface.glass"].hex_canonical, "#FFFFFFC7")
        self.assertEqual(alabaster.tokens["surface.glass-border"].hex_canonical, "#0D111717")
        self.assertEqual(alabaster.tokens["surface.glass-specular"].hex_canonical, "#FFFFFFEB")
        self.assertEqual(alabaster.tokens["surface.sunken"].hex_canonical, "#EBF0F5")
        self.assertEqual(alabaster.tokens["ink.primary"].hex_canonical, "#0D1117")
        self.assertEqual(alabaster.tokens["ink.secondary"].hex_canonical, "#475467")
        self.assertEqual(alabaster.tokens["ink.tertiary"].hex_canonical, "#636D7E")
        self.assertEqual(alabaster.tokens["ink.on-accent"].hex_canonical, "#FFFFFF")
        self.assertEqual(alabaster.tokens["accent.primary"].hex_canonical, "#0052E6")
        self.assertEqual(alabaster.tokens["accent.secondary"].hex_canonical, "#C94612")
        self.assertEqual(alabaster.tokens["accent.fog-frontier"].hex_canonical, "#D9531EDB")
        self.assertEqual(alabaster.tokens["accent.fog-glow"].hex_canonical, "#E05A2233")
        self.assertEqual(alabaster.tokens["accent.route-primary"].hex_canonical, "#0052E6")
        self.assertEqual(alabaster.tokens["accent.route-casing"].hex_canonical, "#FFFFFFF2")
        self.assertEqual(alabaster.tokens["status.ok"].hex_canonical, "#0E7A55")
        self.assertEqual(alabaster.tokens["status.warn"].hex_canonical, "#B25E09")
        self.assertEqual(alabaster.tokens["status.danger"].hex_canonical, "#C81E32")
        self.assertEqual(alabaster.tokens["map.land"].hex_canonical, "#F5F3EE")
        self.assertEqual(alabaster.tokens["map.park"].hex_canonical, "#D1E8D3")
        self.assertEqual(alabaster.tokens["map.forest"].hex_canonical, "#B8D8BD")
        self.assertEqual(alabaster.tokens["map.forest-outline"].hex_canonical, "#9EC4A638")
        self.assertEqual(alabaster.tokens["map.water"].hex_canonical, "#B2D5F0")
        self.assertEqual(alabaster.tokens["map.water-shallow-rim"].hex_canonical, "#D4EAFB7A")
        self.assertEqual(alabaster.tokens["map.water-depth-shadow"].hex_canonical, "#6D9AC23D")
        self.assertEqual(alabaster.tokens["map.building"].hex_canonical, "#E2DDD3")
        self.assertEqual(alabaster.tokens["map.building-low"].hex_canonical, "#EAE5DA")
        self.assertEqual(alabaster.tokens["map.building-mid"].hex_canonical, "#E2DDD3")
        self.assertEqual(alabaster.tokens["map.building-high"].hex_canonical, "#F1EEE8")
        self.assertEqual(alabaster.tokens["map.building-shadow"].hex_canonical, "#1A223017")
        self.assertEqual(alabaster.tokens["map.cycleway"].hex_canonical, "#0E7A55E6")
        self.assertEqual(alabaster.tokens["map.fog-fill"].hex_canonical, "#D8E4F438")
        self.assertEqual(alabaster.tokens["map.fog-frontier"].hex_canonical, "#D9531EDB")
        self.assertEqual(alabaster.tokens["map.fog-cloud-macro"].hex_canonical, "#FFFFFFF5")
        self.assertEqual(alabaster.tokens["map.fog-cloud-wisp"].hex_canonical, "#F4F8FDB8")
        self.assertEqual(alabaster.tokens["map.fog-cloud-rim"].hex_canonical, "#FFFFFF57")
        self.assertEqual(alabaster.tokens["map.fog-cloud-sunlit-crest"].hex_canonical, "#FFFFFF")
        self.assertEqual(alabaster.tokens["map.fog-cloud-midtone-body"].hex_canonical, "#EEF4FC")
        self.assertEqual(alabaster.tokens["map.fog-cloud-shaded-underbelly"].hex_canonical, "#C2D3E8")
        self.assertEqual(alabaster.tokens["map.fog-frontier-bloom"].hex_canonical, "#E05A2224")
        self.assertEqual(alabaster.tokens["map.bridge-shadow"].hex_canonical, "#00000024")
        self.assertEqual(alabaster.tokens["map.light-sun"].hex_canonical, "#FFF9EE")
        self.assertEqual(alabaster.tokens["map.relief-terrace"].hex_canonical, "#E6E1D5")
        self.assertEqual(alabaster.tokens["map.sky-horizon-top"].hex_canonical, "#EAF0F8D9")
        self.assertEqual(alabaster.tokens["map.relief-contour"].hex_canonical, "#7C5A3C")
        self.assertEqual(alabaster.tokens["map.relief-contour"].a, 255)
        self.assertTrue(alabaster.route_solid)

        # Mode 2: Alpine (Topographic Outdoor)
        alpine = vt.presets[("alpine", "atlas-light")]
        self.assertEqual(alpine.tokens["surface.canvas"].hex_canonical, "#EEF2EE")
        self.assertEqual(alpine.tokens["surface.primary"].hex_canonical, "#FAFBF9")
        self.assertEqual(alpine.tokens["ink.primary"].hex_canonical, "#101C17")
        self.assertEqual(alpine.tokens["accent.primary"].hex_canonical, "#0B7553")
        self.assertEqual(alpine.tokens["accent.secondary"].hex_canonical, "#B84E14")
        self.assertEqual(alpine.tokens["accent.fog-frontier"].hex_canonical, "#C85A17E0")
        self.assertEqual(alpine.tokens["accent.fog-glow"].hex_canonical, "#D4652238")
        self.assertEqual(alpine.tokens["map.land"].hex_canonical, "#F2EFE5")
        self.assertEqual(alpine.tokens["map.park"].hex_canonical, "#C3DFBC")
        self.assertEqual(alpine.tokens["map.forest"].hex_canonical, "#A6CBA3")
        self.assertEqual(alpine.tokens["map.water"].hex_canonical, "#98C9DF")
        self.assertEqual(alpine.tokens["map.cycleway"].hex_canonical, "#0B7553F2")
        self.assertEqual(alpine.tokens["map.fog-fill"].hex_canonical, "#D6E2D936")
        self.assertEqual(alpine.tokens["map.fog-frontier"].hex_canonical, "#C85A17E0")
        self.assertEqual(alpine.tokens["map.fog-cloud-macro"].hex_canonical, "#FFFDF7F2")
        self.assertEqual(alpine.tokens["map.fog-cloud-wisp"].hex_canonical, "#F0F5EEB3")
        self.assertEqual(alpine.tokens["map.fog-cloud-rim"].hex_canonical, "#F7FAF552")
        self.assertEqual(alpine.tokens["map.fog-cloud-sunlit-crest"].hex_canonical, "#FFFDF7")
        self.assertEqual(alpine.tokens["map.fog-cloud-midtone-body"].hex_canonical, "#EEF3EC")
        self.assertEqual(alpine.tokens["map.fog-cloud-shaded-underbelly"].hex_canonical, "#B8CBC1")
        self.assertEqual(alpine.tokens["map.light-sun"].hex_canonical, "#FFF9EE")
        self.assertEqual(alpine.tokens["map.relief-terrace"].hex_canonical, "#DED8C5")
        self.assertEqual(alpine.tokens["map.sky-horizon-top"].hex_canonical, "#E6EFE8E0")
        self.assertEqual(alpine.tokens["map.relief-contour"].hex_canonical, "#6E5034")
        self.assertEqual(alpine.tokens["map.relief-contour"].a, 255)

        # Mode 3: Obsidian (Carbon Night — ZERO neon pink!)
        obsidian = vt.presets[("obsidian", "atlas-dark")]
        self.assertEqual(obsidian.tokens["surface.canvas"].hex_canonical, "#090B10")
        self.assertEqual(obsidian.tokens["surface.primary"].hex_canonical, "#11151E")
        self.assertEqual(obsidian.tokens["surface.elevated"].hex_canonical, "#181E2A")
        self.assertEqual(obsidian.tokens["ink.primary"].hex_canonical, "#F3F6FA")
        self.assertEqual(obsidian.tokens["ink.on-accent"].hex_canonical, "#061021")
        self.assertEqual(obsidian.tokens["accent.primary"].hex_canonical, "#4F95FF")
        self.assertEqual(obsidian.tokens["accent.secondary"].hex_canonical, "#2DD4BF")
        self.assertEqual(obsidian.tokens["accent.route-primary"].hex_canonical, "#5CA0FF")
        self.assertEqual(obsidian.tokens["map.land"].hex_canonical, "#0D121D")
        self.assertEqual(obsidian.tokens["map.water"].hex_canonical, "#0C2038")
        self.assertEqual(obsidian.tokens["map.water-stroke"].hex_canonical, "#245180")
        self.assertEqual(obsidian.tokens["map.road-major"].hex_canonical, "#212C40")
        self.assertEqual(obsidian.tokens["map.fog-fill"].hex_canonical, "#0509145C")
        self.assertEqual(obsidian.tokens["map.fog-frontier"].hex_canonical, "#2DD4BFE0")
        self.assertEqual(obsidian.tokens["map.frontier-halo"].hex_canonical, "#2DD4BF3D")
        self.assertEqual(obsidian.tokens["map.fog-cloud-macro"].hex_canonical, "#7492C4ED")
        self.assertEqual(obsidian.tokens["map.fog-cloud-wisp"].hex_canonical, "#5272A8AD")
        self.assertEqual(obsidian.tokens["map.fog-cloud-rim"].hex_canonical, "#46618F52")
        self.assertEqual(obsidian.tokens["map.fog-cloud-sunlit-crest"].hex_canonical, "#35496E")
        self.assertEqual(obsidian.tokens["map.fog-cloud-midtone-body"].hex_canonical, "#17233B")
        self.assertEqual(obsidian.tokens["map.fog-cloud-shaded-underbelly"].hex_canonical, "#0D1528")
        self.assertEqual(obsidian.tokens["map.building-shadow"].hex_canonical, "#02040961")
        self.assertEqual(obsidian.tokens["map.light-sun"].hex_canonical, "#8AB4F8")
        self.assertEqual(vt.presets[("obsidian", "atlas-light")].tokens["map.light-sun"].hex_canonical, "#FFF9EE")
        self.assertEqual(obsidian.tokens["map.relief-terrace"].hex_canonical, "#182336")
        self.assertEqual(obsidian.tokens["map.sky-horizon-top"].hex_canonical, "#0B1324EB")
        self.assertEqual(obsidian.tokens["map.relief-contour"].hex_canonical, "#8AB4E8")
        self.assertEqual(obsidian.tokens["map.relief-contour"].a, 255)

        # Mode 4: Sunlight HUD (>= 12:1 Direct Sunlight Cockpit & zero atmospheric noise)
        sunlight = vt.presets[("alabaster", "sunlight-hud")]
        self.assertEqual(sunlight.tokens["surface.canvas"].hex_canonical, "#FFFFFF")
        self.assertEqual(sunlight.tokens["surface.glass"].hex_canonical, "#FFFFFFFA")
        self.assertEqual(sunlight.tokens["ink.primary"].hex_canonical, "#000000")
        self.assertEqual(sunlight.tokens["ink.secondary"].hex_canonical, "#1E242E")
        self.assertEqual(sunlight.tokens["ink.tertiary"].hex_canonical, "#2D3542")
        self.assertEqual(sunlight.tokens["accent.primary"].hex_canonical, "#002A80")
        self.assertEqual(sunlight.tokens["map.land"].hex_canonical, "#FFFFFF")
        self.assertEqual(sunlight.tokens["map.fog-fill"].hex_canonical, "#D5DCE694")
        self.assertEqual(sunlight.tokens["map.fog-frontier"].hex_canonical, "#002A80")
        for zero_key in token_gen.SUNLIGHT_ZERO_NOISE_KEYS:
            self.assertEqual(sunlight.tokens[zero_key].a, 0, f"SunlightHUD '{zero_key}' must have alpha == 0")
        self.assertEqual(sunlight.tokens["map.fog-cloud-sunlit-crest"].a, 0)
        self.assertEqual(sunlight.tokens["map.fog-cloud-midtone-body"].a, 0)
        self.assertEqual(sunlight.tokens["map.fog-cloud-shaded-underbelly"].a, 0)
        self.assertGreaterEqual(sunlight.contrast_report["ink.primary_on_surface.canvas"], 21.0)
        self.assertGreaterEqual(sunlight.contrast_report["ink.secondary_on_surface.primary"], 15.0)
        self.assertGreaterEqual(sunlight.contrast_report["ink.tertiary_on_surface.primary"], 12.0)
        self.assertGreaterEqual(sunlight.contrast_report["ink.on-accent_on_accent.primary"], 12.0)
        self.assertGreaterEqual(sunlight.contrast_report["ink.on-accent_on_accent.primary-pressed"], 12.0)
        self.assertGreaterEqual(sunlight.contrast_report["hud.maneuver-ink_on_hud.maneuver-bg"], 12.0)
        self.assertGreaterEqual(sunlight.contrast_report["hud.maneuver-arrow_on_hud.maneuver-bg"], 12.0)
        self.assertGreaterEqual(sunlight.contrast_report["accent.amber-ink_on_accent.amber-tint"], 12.0)

        # Base themes synchronize translucent border.subtle / border.strong with TraVerse 3.0 spec
        self.assertEqual(vt.themes["atlas-light"].tokens["border.subtle"].hex_canonical, "#0D111712")
        self.assertEqual(vt.themes["atlas-light"].tokens["border.strong"].hex_canonical, "#0D111729")
        self.assertEqual(vt.themes["atlas-dark"].tokens["border.subtle"].hex_canonical, "#FFFFFF12")
        self.assertEqual(vt.themes["atlas-dark"].tokens["border.strong"].hex_canonical, "#FFFFFF29")
        self.assertEqual(vt.themes["sunlight-hud"].tokens["border.subtle"].hex_canonical, "#0000002E")
        self.assertEqual(vt.themes["sunlight-hud"].tokens["border.strong"].hex_canonical, "#000000")

        # Strict WCAG thresholds across all 9 preset x mode themes
        for (preset_id, mode_slug), rp in vt.presets.items():
            min_on_accent = 12.0 if mode_slug == "sunlight-hud" else 4.8
            self.assertGreaterEqual(
                rp.contrast_report["ink.on-accent_on_accent.primary"],
                min_on_accent,
                f"{preset_id}/{mode_slug} ink.on-accent contrast below {min_on_accent}:1",
            )
            min_secondary = 12.0 if mode_slug == "sunlight-hud" else 7.0
            self.assertGreaterEqual(
                rp.contrast_report["ink.secondary_on_surface.canvas"],
                min_secondary,
                f"{preset_id}/{mode_slug} ink.secondary on surface.canvas below {min_secondary}:1",
            )
            self.assertGreaterEqual(
                rp.contrast_report["ink.primary_on_accent.primary-soft"],
                10.0,
                f"{preset_id}/{mode_slug} resting hold button contrast below 10.0:1",
            )
            self.assertGreaterEqual(
                rp.contrast_report["map.label-primary_on_map.label-halo"],
                7.0,
                f"{preset_id}/{mode_slug} map.label-primary contrast vs halo below 7.0:1",
            )
            self.assertGreaterEqual(
                rp.contrast_report["map.label-water_on_map.water"],
                4.5,
                f"{preset_id}/{mode_slug} map.label-water contrast vs map.water below 4.5:1",
            )

        # Reject legacy v2 palette hex leak (#D92D20)
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            alabaster_path = copy_root / "tokens/themes/alabaster.json"
            data = json.loads(alabaster_path.read_text(encoding="utf-8"))
            data["accent"]["primary"]["$value"] = "#D92D20"
            alabaster_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("legacy v2 palette", str(ctx.exception))

        # Reject low-contrast map.label-primary (< 7.0:1 vs map.label-halo)
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            alabaster_path = copy_root / "tokens/themes/alabaster.json"
            data = json.loads(alabaster_path.read_text(encoding="utf-8"))
            data["map"]["label-primary"]["$value"] = "#7B828E"
            alabaster_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("map.label-primary", str(ctx.exception))

        # Reject low-contrast map.label-secondary (< 4.5:1 vs map.label-halo)
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            obsidian_path = copy_root / "tokens/themes/obsidian.json"
            data = json.loads(obsidian_path.read_text(encoding="utf-8"))
            data["map"]["label-secondary"]["$value"] = "#3D4759"
            obsidian_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("map.label-secondary", str(ctx.exception))

        # Reject low-contrast SunlightHUD glass opacity (< 0.98)
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            alabaster_path = copy_root / "tokens/themes/alabaster.json"
            data = json.loads(alabaster_path.read_text(encoding="utf-8"))
            data["$extensions"]["com.traverse.theme"]["modeOverrides"]["sunlight-hud"]["surface"]["glass"] = "#FFFFFFCC"
            alabaster_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("SunlightHUD opacity violation", str(ctx.exception))

        # Reject non-zero cloud/shadow/sky/terrace alpha in SunlightHUD
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            alabaster_path = copy_root / "tokens/themes/alabaster.json"
            data = json.loads(alabaster_path.read_text(encoding="utf-8"))
            data["$extensions"]["com.traverse.theme"]["modeOverrides"]["sunlight-hud"]["map"]["fog-cloud-macro"] = "#FFFFFFF5"
            alabaster_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("SunlightHUD zero-noise violation", str(ctx.exception))
            self.assertIn("map.fog-cloud-macro", str(ctx.exception))

        # Reject dashed route (route-solid = false) in Obsidian preset
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            obsidian_path = copy_root / "tokens/themes/obsidian.json"
            data = json.loads(obsidian_path.read_text(encoding="utf-8"))
            data["map"]["route-solid"]["$value"] = False
            obsidian_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("map.route-solid", str(ctx.exception))

        # Reject key parity break between Alabaster and Alpine
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            alpine_path = copy_root / "tokens/themes/alpine.json"
            data = json.loads(alpine_path.read_text(encoding="utf-8"))
            del data["status"]["danger"]
            alpine_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("Preset key parity error", str(ctx.exception))
            self.assertIn("status.danger", str(ctx.exception))

    def test_android_kotlin_generates_real_font_families_and_host_injection(self) -> None:
        kotlin_out = (
            DS_ROOT / "android/src/main/kotlin/com/traverse/designsystem/generated/DesignTokens.kt"
        ).read_text(encoding="utf-8")
        # Must not unconditionally substitute Oswald/Inter/JetBrains Mono with generic system families
        self.assertNotIn("FontFamily.SansSerif", kotlin_out)
        self.assertNotIn("FontFamily.Monospace", kotlin_out)
        self.assertIn('DeviceFontFamilyName("Oswald")', kotlin_out)
        self.assertIn('DeviceFontFamilyName("JetBrains Mono")', kotlin_out)
        self.assertIn('DeviceFontFamilyName("Inter")', kotlin_out)
        self.assertIn("data class TvFontFamilies(", kotlin_out)
        self.assertIn("fun create(fontFamilies: TvFontFamilies = TvFontFamilies.DeviceDefaults)", kotlin_out)
        self.assertIn("fun resolvedForFontScale(currentFontScale: Float): TextStyle", kotlin_out)
        # Dimensionless "$type": "number" metrics must emit Float (no .dp!) in Kotlin TvMetricTokens
        self.assertIn("val cartographyHexFacetMinZoom: Float,", kotlin_out)
        self.assertIn("val cartographyHexFacetOpacity: Float,", kotlin_out)
        self.assertIn("val cartographyFrontierMiterLimit: Float,", kotlin_out)
        self.assertIn("cartographyHexFacetMinZoom = 13.5f,", kotlin_out)
        self.assertIn("cartographyHexFacetOpacity = 0.075f,", kotlin_out)
        self.assertIn("cartographyFrontierMiterLimit = 2.05f,", kotlin_out)
        self.assertNotIn("cartographyHexFacetMinZoom = 13.5.dp", kotlin_out)
        self.assertNotIn("cartographyHexFacetOpacity = 0.075.dp", kotlin_out)
        self.assertNotIn("cartographyFrontierMiterLimit = 2.05.dp", kotlin_out)
        # Cartography 3.5++ developer cloud tuning & route X-ray metrics emit Int/Float (never .dp)
        self.assertIn("val cartographyCloudParallaxLayers: Int,", kotlin_out)
        self.assertIn("cartographyCloudParallaxLayers = 3,", kotlin_out)
        self.assertIn("val cartographyCloudClearingThreshold: Float,", kotlin_out)
        self.assertIn("cartographyCloudClearingThreshold = 0.34f,", kotlin_out)
        self.assertIn("val cartographyCloudDeckBaseHeightM: Float,", kotlin_out)
        self.assertIn("cartographyCloudDeckBaseHeightM = 58.0f,", kotlin_out)
        self.assertIn("val cartographyCloudDeckThicknessM: Float,", kotlin_out)
        self.assertIn("cartographyCloudDeckThicknessM = 24.0f,", kotlin_out)
        self.assertIn("val cartographyBuildingMaxHeightM: Float,", kotlin_out)
        self.assertIn("cartographyBuildingMaxHeightM = 54.0f,", kotlin_out)
        self.assertIn("val cartographyCloudAmphitheaterInsetMacroM: Float,", kotlin_out)
        self.assertIn("cartographyCloudAmphitheaterInsetMacroM = 68.0f,", kotlin_out)
        self.assertIn("val cartographyCloudAmphitheaterInsetUpperM: Float,", kotlin_out)
        self.assertIn("cartographyCloudAmphitheaterInsetUpperM = 96.0f,", kotlin_out)
        self.assertIn("val cartographyCloudCollar3dOpacityRatio: Float,", kotlin_out)
        self.assertIn("cartographyCloudCollar3dOpacityRatio = 0.25f,", kotlin_out)
        self.assertIn("val cartographyCloudCrownOpacity: Float,", kotlin_out)
        self.assertIn("cartographyCloudCrownOpacity = 0.9f,", kotlin_out)
        self.assertIn("val cartographyRouteXrayOpacity: Float,", kotlin_out)
        self.assertIn("cartographyRouteXrayOpacity = 0.38f,", kotlin_out)
        self.assertNotIn("cartographyCloudParallaxLayers = 3.dp", kotlin_out)
        self.assertNotIn("cartographyRouteXrayOpacity = 0.38.dp", kotlin_out)
        # TvMapFogTokens must remain primitive-array backed with < 10 JVM constructor parameters
        ctor_match = re.search(
            r"class TvMapFogTokens internal constructor\((.*?)\)",
            kotlin_out,
            re.DOTALL,
        )
        self.assertIsNotNone(ctor_match)
        ctor_params = [line.strip() for line in ctor_match.group(1).splitlines() if line.strip()]
        self.assertEqual(len(ctor_params), 6)
        self.assertLess(len(ctor_params), 10)

    def test_cartography_35pp_cloud_tuning_map_tokens_sunlight_invariants_and_bounds(self) -> None:
        map_tokens = json.loads((DS_ROOT / "generated/map-tokens.json").read_text(encoding="utf-8"))

        for mode_slug in ("atlas-light", "atlas-dark"):
            theme_map = map_tokens["themes"][mode_slug]
            self.assertEqual(theme_map["cloudParallaxLayers"], 3)
            self.assertAlmostEqual(theme_map["cloudClearingThreshold"], 0.34)
            self.assertAlmostEqual(theme_map["cloudClearingSoftness"], 0.30)
            self.assertAlmostEqual(theme_map["cloudCoverageBias"], 0.022)
            self.assertAlmostEqual(theme_map["cloudTroughAlphaFloor"], 0.22)
            self.assertAlmostEqual(theme_map["cloudPuffRadiusScale"], 1.03)
            self.assertAlmostEqual(theme_map["cloudCanopySaturationH"], 0.78)
            self.assertAlmostEqual(theme_map["cloudPuffContrast"], 1.08)
            self.assertAlmostEqual(theme_map["cloudUnderbellyStrength"], 1.12)
            self.assertAlmostEqual(theme_map["cloudLightingGain"], 1.12)
            self.assertAlmostEqual(theme_map["cloudShadowOpacityScale"], 1.35)
            self.assertAlmostEqual(theme_map["cloudShadowOffsetCells"], 3.5)
            self.assertAlmostEqual(theme_map["cloudCrownHeightThreshold"], 0.74)
            self.assertAlmostEqual(theme_map["cloudDeckBaseHeightM"], 58.0)
            self.assertAlmostEqual(theme_map["cloudDeckThicknessM"], 24.0)
            self.assertAlmostEqual(theme_map["buildingMaxHeightM"], 54.0)
            self.assertAlmostEqual(theme_map["cloudAmphitheaterInsetMacroM"], 68.0)
            self.assertAlmostEqual(theme_map["cloudAmphitheaterInsetUpperM"], 96.0)
            self.assertAlmostEqual(theme_map["cloudCollar3dOpacityRatio"], 0.25)
            self.assertGreaterEqual(
                theme_map["cloudDeckBaseHeightM"],
                theme_map["buildingMaxHeightM"] + 4.0,
            )
            self.assertAlmostEqual(theme_map["cloudCrownOpacity"], 0.90)
            self.assertAlmostEqual(theme_map["routeXrayOpacity"], 0.38)

        self.assertEqual(map_tokens["themes"]["atlas-light"]["lightSun"]["hex"], "#FFF9EE")
        self.assertEqual(map_tokens["themes"]["atlas-dark"]["lightSun"]["hex"], "#8AB4F8")
        self.assertEqual(map_tokens["themes"]["sunlight-hud"]["lightSun"]["hex"], "#FFFFFF")
        self.assertEqual(map_tokens["presets"]["alabaster"]["atlas-light"]["lightSun"]["hex"], "#FFF9EE")
        self.assertEqual(map_tokens["presets"]["alpine"]["atlas-light"]["lightSun"]["hex"], "#FFF9EE")
        self.assertEqual(map_tokens["presets"]["obsidian"]["atlas-dark"]["lightSun"]["hex"], "#8AB4F8")

        # Sunlight HUD must zero out 3D cloud parallax/altitude/opacity and keep 100% opaque route
        sunlight_maps = [map_tokens["themes"]["sunlight-hud"]] + [
            map_tokens["presets"][p]["sunlight-hud"] for p in ("alabaster", "alpine", "obsidian")
        ]
        for sun in sunlight_maps:
            self.assertEqual(sun["cloudParallaxLayers"], 0)
            self.assertEqual(sun["cloudShadowOpacityScale"], 0.0)
            self.assertEqual(sun["cloudDeckBaseHeightM"], 0.0)
            self.assertEqual(sun["cloudDeckThicknessM"], 0.0)
            self.assertEqual(sun["buildingMaxHeightM"], 54.0)
            self.assertEqual(sun["cloudAmphitheaterInsetMacroM"], 0.0)
            self.assertEqual(sun["cloudAmphitheaterInsetUpperM"], 0.0)
            self.assertEqual(sun["cloudCollar3dOpacityRatio"], 0.0)
            self.assertEqual(sun["cloudCrownOpacity"], 0.0)
            self.assertEqual(sun["routeXrayOpacity"], 1.0)
            self.assertEqual(sun["lightSun"]["hex"], "#FFFFFF")

        # Bounds enforcement: out-of-range cloud-clearing-threshold rejected
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            metrics_path = copy_root / "tokens/metrics.json"
            mdata = json.loads(metrics_path.read_text(encoding="utf-8"))
            mdata["metrics"]["cartography"]["cloud-clearing-threshold"]["$value"] = 0.95
            metrics_path.write_text(json.dumps(mdata, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("cloud-clearing-threshold", str(ctx.exception))

        # Bounds enforcement: non-integer cloud-parallax-layers rejected
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            metrics_path = copy_root / "tokens/metrics.json"
            mdata = json.loads(metrics_path.read_text(encoding="utf-8"))
            mdata["metrics"]["cartography"]["cloud-parallax-layers"]["$value"] = 2.5
            metrics_path.write_text(json.dumps(mdata, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("cloud-parallax-layers", str(ctx.exception))

        # Manifest parity enforcement: metric drift between metrics.json and figma-sync-manifest.json rejected
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            metrics_path = copy_root / "tokens/metrics.json"
            mdata = json.loads(metrics_path.read_text(encoding="utf-8"))
            mdata["metrics"]["cartography"]["route-xray-opacity"]["$value"] = 0.42
            metrics_path.write_text(json.dumps(mdata, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("metric drift", str(ctx.exception))

    def test_zero_domain_leakage_and_zero_parent_path_escapes(self) -> None:
        excluded_dirs = {".build", "build", ".gradle", "__pycache__", ".swiftpm"}
        for path in sorted(DS_ROOT.rglob("*")):
            if not path.is_file():
                continue
            rel = path.relative_to(DS_ROOT)
            if any(part in excluded_dirs for part in rel.parts):
                continue
            # Skip token generator's own regex definition of forbidden terms
            if rel.as_posix() == "tools/generate_tokens.py":
                continue
            text = path.read_text(encoding="utf-8", errors="ignore")
            match = FORBIDDEN_DOMAIN_TERMS_RE.search(text)
            self.assertIsNone(
                match,
                f"Forbidden domain term '{match.group(0) if match else ''}' found in packages/design-system/{rel}",
            )

        for manifest_rel in (
            "Package.swift",
            "settings.gradle.kts",
            "build.gradle.kts",
            "publish-manifest.json",
            ".github/workflows/ci.yml",
        ):
            content = (DS_ROOT / manifest_rel).read_text(encoding="utf-8")
            self.assertNotIn("../", content, f"Parent path escape '../' found in {manifest_rel}")

    def test_single_primitive_edit_breaks_check_and_propagates_to_all_targets(self) -> None:
        """User flow 1: editing 1 primitive breaks --check until regenerated across Swift, Kotlin, and JSON."""
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            prim_path = copy_root / "tokens/primitives.json"
            manifest_path = copy_root / "tokens/figma-sync-manifest.json"

            prim_data = json.loads(prim_path.read_text(encoding="utf-8"))
            prim_data["color"]["primitives"]["alabaster"]["50"]["$value"] = "#F4F6FA"
            prim_path.write_text(json.dumps(prim_data, indent=2) + "\n", encoding="utf-8")

            manifest_data = json.loads(manifest_path.read_text(encoding="utf-8"))
            for item in manifest_data["variables"]:
                if item["tokenPath"] == "color.primitives.alabaster.50":
                    item["value"] = "#F4F6FA"
            manifest_path.write_text(json.dumps(manifest_data, indent=2) + "\n", encoding="utf-8")

            # Before regeneration, --check must fail with drift
            self.assertEqual(token_gen.run_generator(copy_root, check=True), 1)

            # Regenerate and verify propagation
            self.assertEqual(token_gen.run_generator(copy_root, check=False), 0)
            self.assertEqual(token_gen.run_generator(copy_root, check=True), 0)

            swift_out = (
                copy_root / "ios/Sources/TraVerseDesignSystem/Generated/DesignTokens.swift"
            ).read_text(encoding="utf-8")
            kotlin_out = (
                copy_root / "android/src/main/kotlin/com/traverse/designsystem/generated/DesignTokens.kt"
            ).read_text(encoding="utf-8")
            bundle_out = (copy_root / "tokens/tokens.json").read_text(encoding="utf-8")

            self.assertIn("#F4F6FA", swift_out)
            self.assertIn("0xFFF4F6FAL", kotlin_out)
            self.assertIn("#F4F6FA", bundle_out)

    def test_hypothesis_1a_translucent_sunlight_hud_surface_rejected(self) -> None:
        """Bug Hypothesis 1 (opacity): translucent surface on SunlightHUD must fail opacity validation."""
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            sunlight_path = copy_root / "tokens/themes/sunlight-hud.json"
            manifest_path = copy_root / "tokens/figma-sync-manifest.json"

            # Point SunlightHUD surface.elevated to translucent fog.sunlight (alpha = 0.72)
            sunlight_data = json.loads(sunlight_path.read_text(encoding="utf-8"))
            sunlight_data["surface"]["elevated"]["$value"] = "{color.primitives.fog.sunlight}"
            sunlight_path.write_text(json.dumps(sunlight_data, indent=2) + "\n", encoding="utf-8")

            manifest_data = json.loads(manifest_path.read_text(encoding="utf-8"))
            for item in manifest_data["variables"]:
                if item["tokenPath"] == "themes.sunlight-hud.surface.elevated":
                    item["aliasOf"] = "color.primitives.fog.sunlight"
            manifest_path.write_text(json.dumps(manifest_data, indent=2) + "\n", encoding="utf-8")

            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            msg = str(ctx.exception)
            self.assertIn("SunlightHUD opacity violation", msg)
            self.assertIn("surface.elevated", msg)

    def test_hypothesis_1b_low_contrast_sunlight_hud_rejected(self) -> None:
        """Bug Hypothesis 1 (WCAG): degraded contrast in SunlightHUD must fail WCAG validation."""
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            prim_path = copy_root / "tokens/primitives.json"
            manifest_path = copy_root / "tokens/figma-sync-manifest.json"

            # Lower titanium.750 (SunlightHUD ink/secondary) to light gray #B8C0CC (< 2:1 on #FFFFFF)
            prim_data = json.loads(prim_path.read_text(encoding="utf-8"))
            prim_data["color"]["primitives"]["titanium"]["750"]["$value"] = "#B8C0CC"
            prim_path.write_text(json.dumps(prim_data, indent=2) + "\n", encoding="utf-8")

            manifest_data = json.loads(manifest_path.read_text(encoding="utf-8"))
            for item in manifest_data["variables"]:
                if item["tokenPath"] == "color.primitives.titanium.750":
                    item["value"] = "#B8C0CC"
            manifest_path.write_text(json.dumps(manifest_data, indent=2) + "\n", encoding="utf-8")

            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("WCAG contrast failure", str(ctx.exception))
            self.assertIn("sunlight-hud", str(ctx.exception))

    def test_hypothesis_2_missing_theme_key_in_atlas_dark_rejected(self) -> None:
        """Bug Hypothesis 2: deleting 1 key from atlas-dark.json must fail naming the missing key."""
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            dark_path = copy_root / "tokens/themes/atlas-dark.json"
            dark_data = json.loads(dark_path.read_text(encoding="utf-8"))
            del dark_data["surface"]["elevated"]
            dark_path.write_text(json.dumps(dark_data, indent=2) + "\n", encoding="utf-8")

            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            msg = str(ctx.exception)
            self.assertIn("atlas-dark", msg)
            self.assertIn("surface.elevated", msg)


class TestZeroHardcodeAstGate(unittest.TestCase):
    def test_live_design_system_has_zero_violations(self) -> None:
        scanned, violations = zero_hardcode.scan_paths([DS_ROOT])
        self.assertGreaterEqual(scanned, 5)
        self.assertEqual(
            violations,
            [],
            "Unexpected violations in packages/design-system:\n"
            + "\n".join(v.format() for v in violations),
        )

    def test_hypothesis_3_swift_true_positives_including_multiline_and_indirection(self) -> None:
        swift_bad = """
import SwiftUI

struct BadView: View {
    let indirectHex = Color(hex: "#111317")
    let multilineRgb = Color(
        red: 0.1,
        green: 0.2,
        blue: 0.3
    )
    let rawUi = UIColor(red: 0.2, green: 0.2, blue: 0.2, alpha: 1.0)
    let literal = #colorLiteral(red: 1, green: 0, blue: 0, alpha: 1)

    var body: some View {
        VStack(spacing: 12) {
            Text("Hello")
                .font(.system(size: 14))
                .foregroundColor(.black)
                .padding(16)
                .cornerRadius(8)
            Text("Custom")
                .font(Font.custom("Inter", size: 16))
                .foregroundStyle(Color.white)
                .frame(width: 44)
            RoundedRectangle(cornerRadius: 12)
                .fill(.red)
        }
    }
}
"""
        with tempfile.TemporaryDirectory() as tmp:
            bad_file = Path(tmp) / "BadView.swift"
            bad_file.write_text(swift_bad, encoding="utf-8")
            violations = zero_hardcode.scan_file(bad_file)

        rules = [v.rule for v in violations]
        self.assertGreaterEqual(rules.count("swift-raw-color-init"), 4)
        self.assertGreaterEqual(rules.count("swift-raw-system-color"), 3)
        self.assertGreaterEqual(rules.count("swift-raw-font"), 2)
        self.assertGreaterEqual(rules.count("swift-raw-layout-literal"), 5)

    def test_hypothesis_3_swift_false_positive_immunity(self) -> None:
        swift_clean = '''
import SwiftUI

// Color(hex: "#111317") .padding(16) .font(.system(size: 14))
/* Outer comment
   /* Nested comment: Color(red: 0.1, green: 0.2, blue: 0.3) Color.black */
   Still comment: .padding(24)
*/
struct CleanView: View {
    let theme: TvTheme
    let docs = "Color(hex: \\"#111317\\") .padding(16)"
    let rawDocs = #"Color.white .font(.system(size: 18))"#

    var body: some View {
        VStack(spacing: theme.metrics.spacingMd) {
            Text("Tokenized")
                .font(theme.typography.bodyRegular.font)
                .foregroundStyle(theme.colors.inkPrimary)
                .padding(0)
                .padding(.horizontal, theme.metrics.spacingLg)
                .background(Color.clear)
                .overlay(Color.clear.opacity(0.75))
                .frame(minHeight: theme.metrics.touchMin)
        }
    }
}
'''
        with tempfile.TemporaryDirectory() as tmp:
            clean_file = Path(tmp) / "CleanView.swift"
            clean_file.write_text(swift_clean, encoding="utf-8")
            violations = zero_hardcode.scan_file(clean_file)
        self.assertEqual(violations, [], [v.format() for v in violations])

    def test_hypothesis_3_kotlin_true_positives_and_false_positive_immunity(self) -> None:
        kotlin_bad = """
package demo

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val accent = Color(0xFFF5A600)
val qualifiedAccent = androidx.compose.ui.graphics.Color(0xFFF5A600L)
val multilineColor = Color(
    0xFF111317
)
val badSys = Color.Black
val badStyle = TextStyle(fontSize = 14.sp)
val badPad = 16.dp
"""
        kotlin_clean = '''
package demo

// val accent = Color(0xFFF5A600) 16.dp
/* Outer comment
   /* Nested comment: Color.Black TextStyle(fontSize = 14.sp) */
   Still comment: 24.dp
*/
val docString = """Color(0xFFF5A600) 16.dp Color.White"""
val okTransparent = Color.Transparent
val okZero = 0.dp
val okZeroFloat = 0.0.dp
val okOpacity = 0.75f
'''
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            bad_kt = root / "Bad.kt"
            clean_kt = root / "Clean.kt"
            gen_kt = root / "generated/Ignored.kt"
            gen_kt.parent.mkdir(parents=True)

            bad_kt.write_text(kotlin_bad, encoding="utf-8")
            clean_kt.write_text(kotlin_clean, encoding="utf-8")
            gen_kt.write_text(kotlin_bad, encoding="utf-8")

            bad_violations = zero_hardcode.scan_file(bad_kt)
            bad_rules = [v.rule for v in bad_violations]
            self.assertGreaterEqual(bad_rules.count("kotlin-raw-color-init"), 3)
            self.assertIn("kotlin-raw-system-color", bad_rules)
            self.assertIn("kotlin-raw-font", bad_rules)
            self.assertGreaterEqual(bad_rules.count("kotlin-raw-dimension-literal"), 2)

            clean_violations = zero_hardcode.scan_file(clean_kt)
            self.assertEqual(clean_violations, [], [v.format() for v in clean_violations])

            # generated/ directory must be excluded automatically by scan_paths
            scanned, dir_violations = zero_hardcode.scan_paths([gen_kt.parent])
            self.assertEqual(scanned, 0)
            self.assertEqual(dir_violations, [])


class TestPhase2ComponentParity(unittest.TestCase):
    EXPECTED_23_COMPONENTS = (
        "TvPrimaryButton",
        "TvSecondaryButton",
        "TvRoundHudButton",
        "TvPillSwitcher",
        "TvTactileScrubber",
        "TvInverseHeaderPill",
        "TvLeaderRow",
        "TvTopFloatingBar",
        "TvTactileDock",
        "TvMediaSummaryCard",
        "TvProfileSummaryCard",
        "TvDownloadRowCard",
        "TvSelectableTierCard",
        "TvManeuverBanner",
        "TvMetricCell",
        "TvStatusChip",
        "TvOverlayBadge",
        "TvWarningActionCard",
        "TvStatusBanner",
        "TvAlertBanner",
        "TvEmptyStateCard",
        "TvToast",
        "TvLoadingSkeleton",
    )

    def test_all_23_components_exist_in_swiftui_and_compose(self) -> None:
        swift_dir = DS_ROOT / "ios/Sources/TraVerseDesignSystem/Components"
        kotlin_dir = DS_ROOT / "android/src/main/kotlin/com/traverse/designsystem/components"

        swift_sources = "\n".join(p.read_text(encoding="utf-8") for p in sorted(swift_dir.glob("*.swift")))
        kotlin_sources = "\n".join(p.read_text(encoding="utf-8") for p in sorted(kotlin_dir.glob("*.kt")))

        self.assertEqual(len(self.EXPECTED_23_COMPONENTS), 23)
        for name in self.EXPECTED_23_COMPONENTS:
            self.assertRegex(
                swift_sources,
                rf"\bpublic\s+struct\s+{name}\b",
                f"Missing SwiftUI component declaration for {name}",
            )
            self.assertRegex(
                kotlin_sources,
                rf"\bfun\s+{name}\s*\(",
                f"Missing Jetpack Compose component declaration for {name}",
            )

    def test_no_extended_domain_terms_in_phase2_components_or_catalog(self) -> None:
        extended_re = re.compile(
            r"\b(?:valhalla|healthkit|strava|privacyzone|regionpack)\b",
            re.IGNORECASE,
        )
        scan_roots = (
            DS_ROOT / "ios/Sources/TraVerseDesignSystem/Components",
            DS_ROOT / "android/src/main/kotlin/com/traverse/designsystem/components",
            DS_ROOT / "examples/catalog-app",
            DS_ROOT / "ios/Tests/TraVerseDesignSystemTests/DesignSystemComponentTests.swift",
            DS_ROOT / "android/src/test/kotlin/com/traverse/designsystem/DesignSystemComponentsUnitTest.kt",
        )
        for root in scan_roots:
            paths = [root] if root.is_file() else sorted(root.rglob("*"))
            for p in paths:
                if not p.is_file():
                    continue
                if p.suffix.lower() not in {".swift", ".kt", ".md"}:
                    continue
                text = p.read_text(encoding="utf-8")
                match = extended_re.search(text)
                self.assertIsNone(
                    match,
                    f"Forbidden domain term '{match.group(0) if match else ''}' in {p.relative_to(DS_ROOT)}",
                )


    def test_accessibility_and_touch_target_invariants_in_controls(self) -> None:
        swift_controls = (
            DS_ROOT / "ios/Sources/TraVerseDesignSystem/Components/TvControls.swift"
        ).read_text(encoding="utf-8")
        kotlin_controls = (
            DS_ROOT / "android/src/main/kotlin/com/traverse/designsystem/components/TvControls.kt"
        ).read_text(encoding="utf-8")

        swift_nav = (
            DS_ROOT / "ios/Sources/TraVerseDesignSystem/Components/TvNavigationAndCards.swift"
        ).read_text(encoding="utf-8")
        kotlin_nav = (
            DS_ROOT / "android/src/main/kotlin/com/traverse/designsystem/components/TvNavigationAndCards.kt"
        ).read_text(encoding="utf-8")

        kotlin_hud = (
            DS_ROOT / "android/src/main/kotlin/com/traverse/designsystem/components/TvHudAndOverlays.kt"
        ).read_text(encoding="utf-8")

        self.assertNotIn("touchMin - theme.metrics.spacingSm", swift_controls)
        self.assertNotIn("touchMin - theme.metrics.spacingSm", kotlin_controls)
        self.assertIn("accessibilityAdjustableAction", swift_controls)
        self.assertIn("setProgress {", kotlin_controls)
        self.assertIn("minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin", swift_nav)
        self.assertIn("defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)", kotlin_nav)
        self.assertIn("Modifier.weight(1f, fill = false)", kotlin_hud)
        self.assertIn("nextMetricScaleFactor", kotlin_hud)

    def test_v2_native_icons_zero_canvas_and_new_primitives_parity(self) -> None:
        swift_support = (
            DS_ROOT / "ios/Sources/TraVerseDesignSystem/Components/TvComponentSupport.swift"
        ).read_text(encoding="utf-8")
        kotlin_support = (
            DS_ROOT / "android/src/main/kotlin/com/traverse/designsystem/components/TvComponentSupport.kt"
        ).read_text(encoding="utf-8")

        self.assertNotIn("Canvas {", swift_support)
        self.assertIn("Image(systemName:", swift_support)
        self.assertNotIn("Canvas(", kotlin_support)
        self.assertIn("painterResource(id = icon.drawableRes)", kotlin_support)

        swift_dir = DS_ROOT / "ios/Sources/TraVerseDesignSystem/Components"
        kotlin_dir = DS_ROOT / "android/src/main/kotlin/com/traverse/designsystem/components"
        swift_sources = "\n".join(p.read_text(encoding="utf-8") for p in sorted(swift_dir.glob("*.swift")))
        kotlin_sources = "\n".join(p.read_text(encoding="utf-8") for p in sorted(kotlin_dir.glob("*.kt")))

        for sym in ("TvHoldActionButton", "TvMapDetentSheet"):
            self.assertRegex(swift_sources, rf"\bpublic\s+struct\s+{sym}\b")
            self.assertRegex(kotlin_sources, rf"\bfun\s+{sym}\s*\(")
        self.assertIn("public enum TvMotion", swift_sources)
        self.assertIn("object TvMotion", kotlin_sources)

        drawable_dir = DS_ROOT / "android/src/main/res/drawable"
        drawables = sorted(drawable_dir.glob("tv_ic_*.xml"))
        self.assertEqual(len(drawables), 46)

        swift_hold = (
            DS_ROOT / "ios/Sources/TraVerseDesignSystem/Components/TvHoldActionButton.swift"
        ).read_text(encoding="utf-8")
        kotlin_hold = (
            DS_ROOT / "android/src/main/kotlin/com/traverse/designsystem/components/TvHoldActionButton.kt"
        ).read_text(encoding="utf-8")
        self.assertIn("sizing.borderMedium", swift_hold)
        self.assertNotIn("borderStrong", swift_hold)
        self.assertIn(".lineLimit(1)", swift_hold)
        self.assertIn(".minimumScaleFactor(", swift_hold)
        self.assertIn("sizing.borderMedium", kotlin_hold)
        self.assertNotIn("borderStrong", kotlin_hold)
        self.assertIn("maxLines = 1", kotlin_hold)
        self.assertIn("MIN_LABEL_SCALE: Float = 0.85f", kotlin_hold)

    def test_offline_noto_sans_pbf_glyph_bundle_integrity(self) -> None:
        glyphs_root = REPO_ROOT / "assets/map-resources/glyphs"
        self.assertTrue(glyphs_root.is_dir(), "Missing assets/map-resources/glyphs directory")

        expected_stacks = ("Noto Sans Regular", "Noto Sans Medium", "Noto Sans Italic")
        expected_ranges = ("0-255", "256-511", "512-767", "1024-1279", "8192-8447", "8448-8703")

        all_files = sorted(p for p in (REPO_ROOT / "assets/map-resources").rglob("*") if p.is_file())
        self.assertEqual(len(all_files), 18, "assets/map-resources must contain strictly the 18 .pbf glyph files")
        for f in all_files:
            self.assertEqual(f.suffix, ".pbf", f"Non-PBF file found inside assets/map-resources: {f}")

        total_bytes = 0
        for stack in expected_stacks:
            for rng in expected_ranges:
                pbf = glyphs_root / stack / f"{rng}.pbf"
                self.assertTrue(pbf.is_file(), f"Missing PBF glyph file: {pbf}")
                raw = pbf.read_bytes()
                self.assertGreater(len(raw), 500, f"PBF file unexpectedly small: {pbf}")
                self.assertEqual(raw[0], 0x0A, f"Invalid protobuf Fontstack tag in {pbf}: 0x{raw[0]:02x}")
                self.assertNotIn(b"<html", raw[:256].lower(), f"HTML payload detected in {pbf}")
                total_bytes += len(raw)

        self.assertGreater(total_bytes, 100_000)
        self.assertTrue((REPO_ROOT / "assets/map-glyphs-NOTICE.md").is_file())
        self.assertTrue((REPO_ROOT / "THIRD_PARTY_NOTICES.md").is_file())


if __name__ == "__main__":
    unittest.main()
