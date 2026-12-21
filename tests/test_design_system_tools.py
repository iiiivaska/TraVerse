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
        self.assertEqual(vt.variable_count, 235)
        self.assertEqual(len(vt.primitives), 64)
        self.assertEqual(len(vt.themes), 3)
        for theme in vt.themes.values():
            self.assertEqual(len(theme.tokens), 46)
            self.assertEqual(theme.scalars.get("map.hex-interior-opacity"), 0.0)
        self.assertEqual(len(vt.metrics), 18)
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

    def test_v2_three_presets_wcag_opaque_hud_and_solid_route_invariants(self) -> None:
        vt = token_gen.validate_tokens(DS_ROOT)
        cube_day = vt.presets[("cube", "atlas-light")]
        self.assertEqual(cube_day.tokens["surface.base"].hex_canonical, "#F5F4EF")
        self.assertEqual(cube_day.tokens["ink.primary"].hex_canonical, "#141619")
        self.assertEqual(cube_day.tokens["map.ground"].hex_canonical, "#F4F3EE")
        self.assertEqual(cube_day.tokens["map.forest"].hex_canonical, "#C2DCBA")
        self.assertEqual(cube_day.tokens["map.water"].hex_canonical, "#B8D7EE")
        self.assertEqual(cube_day.tokens["map.road-motorway"].hex_canonical, "#F6D48A")
        self.assertEqual(cube_day.tokens["map.label-primary"].hex_canonical, "#252A32")
        self.assertEqual(cube_day.tokens["map.label-halo"].hex_canonical, "#F6F5F0EB")
        self.assertEqual(cube_day.tokens["map.planned-route"].hex_canonical, "#D92D20")
        self.assertEqual(cube_day.tokens["map.route-casing"].hex_canonical, "#FFFFFF")
        self.assertEqual(cube_day.tokens["map.fog-fill"].hex_canonical, "#181D2638")
        self.assertAlmostEqual(cube_day.tokens["map.fog-fill"].alpha, 0.22, places=2)
        self.assertEqual(cube_day.tokens["map.frontier-halo"].hex_canonical, "#C27D1424")
        self.assertGreaterEqual(cube_day.tokens["map.frontier-halo"].alpha, 0.13)
        self.assertLessEqual(cube_day.tokens["map.frontier-halo"].alpha, 0.16)
        self.assertTrue(cube_day.route_solid)

        horizon_day = vt.presets[("horizon", "atlas-light")]
        self.assertEqual(horizon_day.tokens["surface.base"].hex_canonical, "#F7F5EE")
        self.assertEqual(horizon_day.tokens["ink.primary"].hex_canonical, "#16201C")
        self.assertEqual(horizon_day.tokens["map.ground"].hex_canonical, "#F4EFE1")
        self.assertEqual(horizon_day.tokens["map.forest"].hex_canonical, "#A8D09E")
        self.assertEqual(horizon_day.tokens["map.water"].hex_canonical, "#8AC7E5")
        self.assertEqual(horizon_day.tokens["map.road-motorway"].hex_canonical, "#F2C572")
        self.assertEqual(horizon_day.tokens["map.path"].hex_canonical, "#B68957")
        self.assertEqual(horizon_day.tokens["map.planned-route"].hex_canonical, "#0F62FE")
        self.assertEqual(horizon_day.tokens["map.frontier-stroke"].hex_canonical, "#D95D39")
        self.assertEqual(horizon_day.tokens["map.fog-fill"].hex_canonical, "#16241C36")
        self.assertGreaterEqual(horizon_day.tokens["map.fog-fill"].alpha, 0.20)
        self.assertLessEqual(horizon_day.tokens["map.fog-fill"].alpha, 0.23)
        self.assertEqual(horizon_day.tokens["map.frontier-halo"].hex_canonical, "#D95D3924")
        self.assertGreaterEqual(horizon_day.tokens["map.frontier-halo"].alpha, 0.13)
        self.assertLessEqual(horizon_day.tokens["map.frontier-halo"].alpha, 0.16)

        vice_dark = vt.presets[("vice", "atlas-dark")]
        self.assertEqual(vice_dark.tokens["surface.base"].hex_canonical, "#0D111A")
        self.assertEqual(vice_dark.tokens["accent.primary"].hex_canonical, "#D91B68")
        self.assertEqual(vice_dark.tokens["accent.primary-pressed"].hex_canonical, "#B51455")
        self.assertEqual(vice_dark.tokens["ink.on-accent"].hex_canonical, "#FFFFFF")
        self.assertEqual(vice_dark.tokens["map.ground"].hex_canonical, "#0F1522")
        self.assertEqual(vice_dark.tokens["map.road-motorway"].hex_canonical, "#455676")
        self.assertEqual(vice_dark.tokens["map.road-primary"].hex_canonical, "#374766")
        self.assertEqual(vice_dark.tokens["map.road-fill"].hex_canonical, "#242F45")
        self.assertEqual(vice_dark.tokens["map.water"].hex_canonical, "#0D2A4A")
        self.assertEqual(vice_dark.tokens["map.label-primary"].hex_canonical, "#DCE4F2")
        self.assertEqual(vice_dark.tokens["map.label-water"].hex_canonical, "#7AC2F5")
        self.assertGreaterEqual(
            token_gen.wcag_contrast_ratio(
                vice_dark.tokens["map.label-water"], vice_dark.tokens["map.water"]
            ),
            4.5,
        )
        self.assertEqual(vice_dark.tokens["map.fog-fill"].hex_canonical, "#05081068")
        self.assertAlmostEqual(vice_dark.tokens["map.fog-fill"].alpha, 0.41, places=2)
        self.assertEqual(vice_dark.tokens["map.frontier-halo"].hex_canonical, "#F5A6232E")
        self.assertEqual(vice_dark.tokens["map.planned-route"].hex_canonical, "#FF3B8B")
        self.assertEqual(vice_dark.tokens["map.route-casing"].hex_canonical, "#0A0D14")

        vice_sunlight = vt.presets[("vice", "sunlight-hud")]
        self.assertEqual(vice_sunlight.tokens["accent.primary"].hex_canonical, "#D91B68")
        self.assertEqual(vice_sunlight.tokens["accent.primary-pressed"].hex_canonical, "#B51455")
        self.assertEqual(vice_sunlight.tokens["ink.on-accent"].hex_canonical, "#FFFFFF")
        self.assertEqual(vice_sunlight.tokens["map.fog-fill"].hex_canonical, "#05081068")
        self.assertEqual(vice_sunlight.tokens["map.road-motorway"].hex_canonical, "#455676")
        self.assertEqual(vice_sunlight.tokens["map.road-primary"].hex_canonical, "#374766")
        self.assertEqual(vice_sunlight.tokens["map.label-water"].hex_canonical, "#7AC2F5")
        self.assertGreaterEqual(
            token_gen.wcag_contrast_ratio(
                vice_sunlight.tokens["map.label-water"], vice_sunlight.tokens["map.water"]
            ),
            4.5,
        )

        # Strict WCAG thresholds & crisp white ink.on-accent across all 9 preset x mode themes
        for (preset_id, mode_slug), rp in vt.presets.items():
            self.assertEqual(
                rp.tokens["ink.on-accent"].hex_canonical,
                "#FFFFFF",
                f"{preset_id}/{mode_slug} must use crisp white #FFFFFF ink.on-accent",
            )
            self.assertGreaterEqual(
                rp.contrast_report["ink.on-accent_on_accent.primary"],
                4.8,
                f"{preset_id}/{mode_slug} ink.on-accent contrast below 4.8:1",
            )
            min_secondary = 12.0 if mode_slug == "sunlight-hud" else 7.0
            self.assertGreaterEqual(
                rp.contrast_report["ink.secondary_on_surface.base"],
                min_secondary,
                f"{preset_id}/{mode_slug} ink.secondary on surface.base below {min_secondary}:1",
            )
            self.assertGreaterEqual(
                rp.contrast_report["ink.secondary_on_surface.card"],
                min_secondary,
                f"{preset_id}/{mode_slug} ink.secondary on surface.card below {min_secondary}:1",
            )
            self.assertGreaterEqual(
                rp.contrast_report["ink.primary_on_accent.primary-tint"],
                10.0,
                f"{preset_id}/{mode_slug} resting hold button contrast below 10.0:1",
            )
            self.assertGreaterEqual(
                rp.contrast_report["map.label-primary_on_map.label-halo"],
                7.0,
                f"{preset_id}/{mode_slug} map.label-primary contrast vs halo below 7.0:1",
            )
            for lbl_key in ("map.label-secondary", "map.label-water", "map.label-park", "map.label-transit"):
                self.assertGreaterEqual(
                    rp.contrast_report[f"{lbl_key}_on_map.label-halo"],
                    4.5,
                    f"{preset_id}/{mode_slug} {lbl_key} contrast vs halo below 4.5:1",
                )

        # Reject low-contrast map.label-primary (< 7.0:1 vs map.label-halo)
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            cube_path = copy_root / "tokens/themes/cube.json"
            cube_data = json.loads(cube_path.read_text(encoding="utf-8"))
            cube_data["map"]["label-primary"]["$value"] = "#7B828E"
            cube_path.write_text(json.dumps(cube_data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("map.label-primary", str(ctx.exception))

        # Reject low-contrast map.label-secondary (< 4.5:1 vs map.label-halo)
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            vice_path = copy_root / "tokens/themes/vice.json"
            vice_data = json.loads(vice_path.read_text(encoding="utf-8"))
            vice_data["map"]["label-secondary"]["$value"] = "#3D4759"
            vice_path.write_text(json.dumps(vice_data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("map.label-secondary", str(ctx.exception))

        # Reject low-contrast white ink.on-accent (#FFFFFF on bright neon #FF3B8B = 3.36:1 < 4.8:1) in Vice dark
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            vice_path = copy_root / "tokens/themes/vice.json"
            vice_data = json.loads(vice_path.read_text(encoding="utf-8"))
            vice_data["accent"]["primary"]["$value"] = "#FF3B8B"
            vice_path.write_text(json.dumps(vice_data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("ink.on-accent", str(ctx.exception))

        # Reject sub-AAA (< 7.0:1) day ink.secondary in Cube atlas-light
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            cube_path = copy_root / "tokens/themes/cube.json"
            cube_data = json.loads(cube_path.read_text(encoding="utf-8"))
            cube_data["ink"]["secondary"]["$value"] = "#636973"
            cube_path.write_text(json.dumps(cube_data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("ink.secondary", str(ctx.exception))

        # Reject translucent SunlightHUD in Cube preset
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            cube_path = copy_root / "tokens/themes/cube.json"
            cube_data = json.loads(cube_path.read_text(encoding="utf-8"))
            cube_data["$extensions"]["com.traverse.theme"]["modeOverrides"]["sunlight-hud"]["surface"]["glass"] = "#F5F4EFCC"
            cube_path.write_text(json.dumps(cube_data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("SunlightHUD opacity violation", str(ctx.exception))

        # Reject dashed route (route-solid = false) in Vice preset
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            vice_path = copy_root / "tokens/themes/vice.json"
            vice_data = json.loads(vice_path.read_text(encoding="utf-8"))
            vice_data["map"]["route-solid"]["$value"] = False
            vice_path.write_text(json.dumps(vice_data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("map.route-solid", str(ctx.exception))

        # Reject key parity break between Cube and Horizon
        with tempfile.TemporaryDirectory() as tmp:
            copy_root = _copy_design_system(Path(tmp))
            horizon_path = copy_root / "tokens/themes/horizon.json"
            horizon_data = json.loads(horizon_path.read_text(encoding="utf-8"))
            del horizon_data["wear"]["overdue"]
            horizon_path.write_text(json.dumps(horizon_data, indent=2) + "\n", encoding="utf-8")
            with self.assertRaises(token_gen.TokenValidationError) as ctx:
                token_gen.validate_tokens(copy_root)
            self.assertIn("Preset key parity error", str(ctx.exception))
            self.assertIn("wear.overdue", str(ctx.exception))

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
            prim_data["color"]["primitives"]["porcelain"]["50"]["$value"] = "#F5F7FB"
            prim_path.write_text(json.dumps(prim_data, indent=2) + "\n", encoding="utf-8")

            manifest_data = json.loads(manifest_path.read_text(encoding="utf-8"))
            for item in manifest_data["variables"]:
                if item["tokenPath"] == "color.primitives.porcelain.50":
                    item["value"] = "#F5F7FB"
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

            self.assertIn("#F5F7FB", swift_out)
            self.assertIn("0xFFF5F7FBL", kotlin_out)
            self.assertIn("#F5F7FB", bundle_out)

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

            # Lower slate.700 (SunlightHUD ink/secondary) to light gray #B8C0CC (< 2:1 on #FFFFFF)
            prim_data = json.loads(prim_path.read_text(encoding="utf-8"))
            prim_data["color"]["primitives"]["slate"]["700"]["$value"] = "#B8C0CC"
            prim_path.write_text(json.dumps(prim_data, indent=2) + "\n", encoding="utf-8")

            manifest_data = json.loads(manifest_path.read_text(encoding="utf-8"))
            for item in manifest_data["variables"]:
                if item["tokenPath"] == "color.primitives.slate.700":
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
