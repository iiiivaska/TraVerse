package com.traverse.designsystem

import com.traverse.designsystem.components.TV_METRIC_MIN_SCALE
import com.traverse.designsystem.components.TvComponentSizing
import com.traverse.designsystem.components.TvDownloadRowState
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHoldActionMath
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvMapDetentMetrics
import com.traverse.designsystem.components.TvMediaSummaryStatus
import com.traverse.designsystem.components.TvMetricAccent
import com.traverse.designsystem.components.TvMotion
import com.traverse.designsystem.components.TvTimingSpec
import com.traverse.designsystem.components.TvPillSelection
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvProfileMetricItem
import com.traverse.designsystem.components.TvProfileMetricTone
import com.traverse.designsystem.components.TvRoundHudButtonRole
import com.traverse.designsystem.components.TvSecondaryButtonState
import com.traverse.designsystem.components.TvSheetDetent
import com.traverse.designsystem.components.TvStatusBannerTone
import com.traverse.designsystem.components.TvStatusChipState
import com.traverse.designsystem.components.TvTierBadgeTone
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.components.clampScrubberValue
import com.traverse.designsystem.components.nextMetricScaleFactor
import com.traverse.designsystem.components.resolveLeaderRowValueColor
import com.traverse.designsystem.components.resolveMediaSummaryEyebrowColor
import com.traverse.designsystem.components.resolveProfileMetricTextColor
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.designsystem.generated.TvVisualPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class DesignSystemComponentsUnitTest {

    @Test
    fun componentSizingDerivesExactFigmaMetrics() {
        val sizing = TvComponentSizing(TvTheme.AtlasLight)
        assertEquals(1.5f, sizing.borderMedium.value, 0.01f)
        assertEquals(54f, sizing.buttonPrimaryHeight.value, 0.01f)
        assertEquals(48f, sizing.buttonSecondaryHeight.value, 0.01f)
        assertEquals(48f, sizing.floatingButtonSize.value, 0.01f)
        assertEquals(56f, sizing.maneuverIconBox.value, 0.01f)
        assertEquals(40f, sizing.alertIconBox.value, 0.01f)
        assertEquals(70f, sizing.mediaSlotSize.value, 0.01f)
        assertEquals(40f, sizing.grabHandleWidth.value, 0.01f)
        assertEquals(4f, sizing.grabHandleHeight.value, 0.01f)
        assertEquals(34f, sizing.inversePillHeight.value, 0.01f)
        assertEquals(6f, sizing.progressHeight.value, 0.01f)
        assertEquals(44f, sizing.metrics.touchMin.value, 0.01f)
        assertEquals(52f, sizing.metrics.touchHudSecondary.value, 0.01f)
        assertEquals(64f, sizing.metrics.touchHudPrimary.value, 0.01f)
    }

    @Test
    fun sunlightHudAndReduceTransparencyEnforceOpaqueSurfaces() {
        val sunlight = TvGlassSurfaceRecipe.resolve(
            themeMode = TvThemeMode.SunlightHud,
            preferredMode = TvSurfaceMode.Glass,
            reduceTransparency = false,
        )
        assertEquals(TvSurfaceMode.OpaqueFallback, sunlight.resolvedMode)
        assertEquals(1.0f, sunlight.surfaceAlpha, 0.0001f)
        assertTrue(sunlight.requiresOpaqueBacking)

        val reduced = TvGlassSurfaceRecipe.resolve(
            themeMode = TvThemeMode.AtlasDark,
            preferredMode = TvSurfaceMode.Glass,
            reduceTransparency = true,
        )
        assertEquals(TvSurfaceMode.OpaqueFallback, reduced.resolvedMode)
        assertEquals(1.0f, reduced.surfaceAlpha, 0.0001f)
        assertTrue(reduced.requiresOpaqueBacking)

        val standardGlass = TvGlassSurfaceRecipe.resolve(
            themeMode = TvThemeMode.AtlasLight,
            preferredMode = TvSurfaceMode.Glass,
            reduceTransparency = false,
        )
        assertEquals(TvSurfaceMode.Glass, standardGlass.resolvedMode)
        assertFalse(standardGlass.requiresOpaqueBacking)
    }

    @Test
    fun amberMetricAndLeaderRowTextMeetsHighContrastAcrossAllThemes() {
        fun linearize(c: Float): Double =
            if (c <= 0.03928f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

        fun luminance(r: Float, g: Float, b: Float): Double =
            0.2126 * linearize(r) + 0.7152 * linearize(g) + 0.0722 * linearize(b)

        fun contrast(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color): Double {
            val l1 = maxOf(luminance(a.red, a.green, a.blue), luminance(b.red, b.green, b.blue))
            val l2 = minOf(luminance(a.red, a.green, a.blue), luminance(b.red, b.green, b.blue))
            return (l1 + 0.05) / (l2 + 0.05)
        }

        TvThemeMode.entries.forEach { mode ->
            val theme = TvTheme.resolve(mode)
            val metricText = resolveProfileMetricTextColor(TvProfileMetricTone.Amber, theme)
            val leaderText = resolveLeaderRowValueColor(TvLeaderRowAccent.Amber, theme)
            val mediaEyebrow = resolveMediaSummaryEyebrowColor(TvMediaSummaryStatus.Downloading, theme)
            val backing = if (mode == TvThemeMode.AtlasDark) theme.colors.surfaceDock else theme.colors.accentAmberTint
            val mediaBacking = if (mode == TvThemeMode.AtlasDark) theme.colors.surfaceCard else theme.colors.accentAmberTint
            assertTrue("Amber profile metric text contrast < 7:1 in $mode", contrast(metricText, backing) >= 7.0)
            assertTrue("Amber leader row value contrast < 7:1 in $mode", contrast(leaderText, backing) >= 7.0)
            assertTrue("Amber downloading eyebrow contrast < 7:1 in $mode", contrast(mediaEyebrow, mediaBacking) >= 7.0)
        }

        // Verify actual TraVerse 3.0 component foreground/background pairs across all 9 preset x mode themes
        TvVisualPreset.entries.forEach { preset ->
            TvThemeMode.entries.forEach { mode ->
                val theme = TvTheme.resolve(preset, mode)
                val minAccent = if (mode == TvThemeMode.SunlightHud) 12.0 else 4.8
                val minPressed = if (mode == TvThemeMode.SunlightHud) 12.0 else 4.5
                assertTrue(
                    "TvPrimaryButton/TvRoundHudButton/TvTierBadge inkOnAccent on accentPrimary < $minAccent in $preset/$mode",
                    contrast(theme.colors.inkOnAccent, theme.colors.accentPrimary) >= minAccent,
                )
                assertTrue(
                    "TvPrimaryButton pressed inkOnAccent on accentPrimaryPressed < $minPressed in $preset/$mode",
                    contrast(theme.colors.inkOnAccent, theme.colors.accentPrimaryPressed) >= minPressed,
                )
                assertTrue(
                    "TvManeuverBanner hudManeuverInk on hudManeuverBg < $minAccent in $preset/$mode",
                    contrast(theme.colors.hudManeuverInk, theme.colors.hudManeuverBg) >= minAccent,
                )
                assertTrue(
                    "TvManeuverBanner hudManeuverArrow on hudManeuverBg < $minAccent in $preset/$mode",
                    contrast(theme.colors.hudManeuverArrow, theme.colors.hudManeuverBg) >= minAccent,
                )
                if (mode == TvThemeMode.AtlasDark) {
                    assertTrue(
                        "Dark accentAmber on surfacePrimary < 7:1 in $preset/$mode",
                        contrast(theme.colors.accentAmber, theme.colors.surfacePrimary) >= 7.0,
                    )
                } else {
                    assertTrue(
                        "accentAmberInk on accentAmberTint < 12:1 in $preset/$mode",
                        contrast(theme.colors.accentAmberInk, theme.colors.accentAmberTint) >= 12.0,
                    )
                }
            }
        }

        // Base themes border.subtle / border.strong match TraVerse 3.0 translucent border tokens
        assertEquals(TvTheme.AlabasterLight.colors.borderSubtle, TvTheme.AtlasLight.colors.borderSubtle)
        assertEquals(TvTheme.AlabasterLight.colors.borderStrong, TvTheme.AtlasLight.colors.borderStrong)
        assertEquals(TvTheme.ObsidianDark.colors.borderSubtle, TvTheme.AtlasDark.colors.borderSubtle)
        assertEquals(TvTheme.ObsidianDark.colors.borderStrong, TvTheme.AtlasDark.colors.borderStrong)
        assertEquals(TvTheme.AlabasterSunlightHud.colors.borderSubtle, TvTheme.SunlightHud.colors.borderSubtle)
        assertEquals(TvTheme.AlabasterSunlightHud.colors.borderStrong, TvTheme.SunlightHud.colors.borderStrong)
    }

    @Test
    fun hudTypographyClampsAt200PercentFontScale() {
        val typo = TvTheme.SunlightHud.typography
        val scaledSpeed = typo.displayHudSpeed.resolvedForFontScale(2.0f)
        assertEquals(58f * (1.25f / 2.0f), scaledSpeed.fontSize.value, 0.05f)
        assertEquals(0.0f, TvTheme.AtlasLight.mapFog.hexInteriorOpacity, 0.0001f)
        assertEquals("#F5F3EE", TvTheme.AtlasLight.mapFog.landHex)
        assertEquals("#0D121D", TvTheme.AtlasDark.mapFog.landHex)
        assertEquals("#D9531E", TvTheme.AtlasLight.mapFog.frontierStrokeHex)
        assertEquals("#2DD4BF", TvTheme.AtlasDark.mapFog.frontierStrokeHex)

        val scaledManeuver = typo.displayHudManeuver.resolvedForFontScale(2.0f)
        assertEquals(36f * (1.30f / 2.0f), scaledManeuver.fontSize.value, 0.05f)

        val scaledMetric = typo.monoMetricXl.resolvedForFontScale(2.0f)
        assertEquals(30f * (1.35f / 2.0f), scaledMetric.fontSize.value, 0.05f)

        val unscaledBody = typo.bodyRegular.resolvedForFontScale(2.0f)
        assertEquals(14f, unscaledBody.fontSize.value, 0.01f)

        var factor = 1.0f
        assertEquals(1.0f, nextMetricScaleFactor(factor, hasOverflow = false), 0.001f)
        repeat(10) {
            factor = nextMetricScaleFactor(factor, hasOverflow = true)
        }
        assertEquals(TV_METRIC_MIN_SCALE, factor, 0.001f)
    }

    @Test
    fun componentEnumsAndModelsCoverAllCatalogStates() {
        assertEquals(4, TvPrimaryButtonState.entries.size)
        assertEquals(2, TvSecondaryButtonState.entries.size)
        assertEquals(2, TvRoundHudButtonRole.entries.size)
        assertEquals(2, TvPillSelection.entries.size)
        assertEquals(4, TvLeaderRowAccent.entries.size)
        assertEquals(2, TvMediaSummaryStatus.entries.size)
        assertEquals(5, TvProfileMetricTone.entries.size)
        assertEquals(4, TvDownloadRowState.entries.size)
        assertEquals(3, TvTierBadgeTone.entries.size)
        assertEquals(3, TvMetricAccent.entries.size)
        assertEquals(3, TvStatusChipState.entries.size)
        assertEquals(3, TvStatusBannerTone.entries.size)
        assertEquals(3, TvToastTone.entries.size)
        assertEquals(46, TvIcon.entries.size)
        TvIcon.entries.forEach { icon ->
            assertTrue("Missing materialSymbolName for $icon", icon.materialSymbolName.isNotEmpty())
            assertTrue("Missing sfSymbolName for $icon", icon.sfSymbolName.isNotEmpty())
            assertTrue("Missing drawableRes for $icon", icon.drawableRes != 0)
        }

        val item = TvProfileMetricItem(
            id = "wear-1",
            label = "CHAIN",
            value = "80%",
            progress = 0.8f,
            tone = TvProfileMetricTone.Amber,
        )
        assertEquals("wear-1", item.id)
        assertEquals(0.8f, item.progress)
    }

    @Test
    fun scrubberValueClampsFiniteAndNonFiniteInputs() {
        assertEquals(0f, clampScrubberValue(-0.5f), 0.0001f)
        assertEquals(0.45f, clampScrubberValue(0.45f), 0.0001f)
        assertEquals(1f, clampScrubberValue(1.8f), 0.0001f)
        assertEquals(0f, clampScrubberValue(Float.NaN), 0.0001f)
        assertEquals(0f, clampScrubberValue(Float.POSITIVE_INFINITY), 0.0001f)
    }

    @Test
    fun visualPresetsResolveAllNineCombinationsWithSolidCasedRoutesAndOpaqueHud() {
        assertEquals(
            listOf(TvVisualPreset.ALABASTER, TvVisualPreset.ALPINE, TvVisualPreset.OBSIDIAN),
            TvVisualPreset.entries,
        )
        assertEquals(TvVisualPreset.ALABASTER, TvVisualPreset.CUBE)
        assertEquals(TvVisualPreset.ALPINE, TvVisualPreset.HORIZON)
        assertEquals(TvVisualPreset.OBSIDIAN, TvVisualPreset.VICE)
        assertEquals(TvVisualPreset.ALABASTER, TvVisualPreset.fromStorageCode("CUBE"))
        assertEquals(TvVisualPreset.ALPINE, TvVisualPreset.fromStorageCode("HORIZON"))
        assertEquals(TvVisualPreset.OBSIDIAN, TvVisualPreset.fromStorageCode("VICE"))

        val alabaster = TvTheme.resolve(TvVisualPreset.ALABASTER, TvThemeMode.AtlasLight)
        assertEquals(TvVisualPreset.ALABASTER, alabaster.preset)
        assertFalse(alabaster.isDarkAppearance)
        assertEquals("#F5F3EE", alabaster.mapFog.landHex)
        assertEquals("#B8D8BD", alabaster.mapFog.forestHex)
        assertEquals("#B2D5F0", alabaster.mapFog.waterHex)
        assertEquals("#F9E5B7", alabaster.mapFog.roadMotorwayHex)
        assertEquals("#D6BC85", alabaster.mapFog.roadMotorwayCasingHex)
        assertEquals("#161E29", alabaster.mapFog.labelPrimaryHex)
        assertEquals("#F5F7FA", alabaster.mapFog.labelHaloHex)
        assertEquals("#0052E6", alabaster.mapFog.plannedRouteHex)
        assertEquals("#FFFFFF", alabaster.mapFog.routeCasingHex)
        assertEquals("#D8E4F438", alabaster.mapFog.fogHex)
        assertEquals(0.960784f, alabaster.mapFog.fogCloudMacroAlpha, 0.002f)
        assertEquals(0.721569f, alabaster.mapFog.fogCloudWispAlpha, 0.002f)
        assertEquals(0.341176f, alabaster.mapFog.fogCloudRimAlpha, 0.002f)
        assertEquals("#D9531E", alabaster.mapFog.frontierStrokeHex)
        assertEquals(0.858824f, alabaster.mapFog.frontierStrokeAlpha, 0.002f)
        assertEquals("#E05A2233", alabaster.mapFog.frontierHaloHex)
        assertEquals("#EAE5DA", alabaster.mapFog.buildingLowHex)
        assertEquals("#E2DDD3", alabaster.mapFog.buildingMidHex)
        assertEquals("#F1EEE8", alabaster.mapFog.buildingHighHex)
        assertEquals("#FFF9EE", alabaster.mapFog.lightSunHex)
        assertEquals("#E6E1D5", alabaster.mapFog.reliefTerraceHex)
        assertEquals("#EAF0F8", alabaster.mapFog.skyHorizonTopHex)
        assertEquals(0.70f, alabaster.mapFog.frontierWidthZ10, 0.001f)
        assertEquals(1.40f, alabaster.mapFog.frontierWidthZ17, 0.001f)
        assertEquals(0.075f, alabaster.mapFog.hexFacetOpacity, 0.0001f)
        assertTrue(alabaster.mapFog.routeSolid)
        assertEquals(0f, alabaster.mapFog.hexInteriorOpacity, 0.0001f)

        val alpine = TvTheme.resolve(TvVisualPreset.ALPINE, TvThemeMode.AtlasLight)
        assertEquals("#F2EFE5", alpine.mapFog.landHex)
        assertEquals("#A6CBA3", alpine.mapFog.forestHex)
        assertEquals("#98C9DF", alpine.mapFog.waterHex)
        assertEquals("#CEAF6B", alpine.mapFog.roadMotorwayCasingHex)
        assertEquals("#0B7553", alpine.mapFog.plannedRouteHex)
        assertEquals("#FAFBF9", alpine.mapFog.routeCasingHex)
        assertEquals("#C85A17", alpine.mapFog.frontierStrokeHex)
        assertEquals(0.878431f, alpine.mapFog.frontierStrokeAlpha, 0.002f)
        assertEquals("#D6E2D936", alpine.mapFog.fogHex)
        assertEquals(0.949020f, alpine.mapFog.fogCloudMacroAlpha, 0.002f)
        assertEquals(0.701961f, alpine.mapFog.fogCloudWispAlpha, 0.002f)
        assertEquals(0.321569f, alpine.mapFog.fogCloudRimAlpha, 0.002f)
        assertEquals("#D4652238", alpine.mapFog.frontierHaloHex)
        assertEquals("#FFF9EE", alpine.mapFog.lightSunHex)

        val obsidian = TvTheme.resolve(TvVisualPreset.OBSIDIAN, TvThemeMode.AtlasDark)
        assertTrue(obsidian.isDarkAppearance)
        assertEquals("#0D121D", obsidian.mapFog.landHex)
        assertEquals("#0D1F1A", obsidian.mapFog.forestHex)
        assertEquals("#33415C", obsidian.mapFog.roadMotorwayHex)
        assertEquals("#28344B", obsidian.mapFog.roadPrimaryHex)
        assertEquals("#5CA0FF", obsidian.mapFog.plannedRouteHex)
        assertEquals("#090B10", obsidian.mapFog.routeCasingHex)
        assertEquals("#2DD4BF", obsidian.mapFog.frontierStrokeHex)
        assertEquals(0.878431f, obsidian.mapFog.frontierStrokeAlpha, 0.002f)
        assertEquals("#212C40", obsidian.mapFog.roadMajorHex)
        assertEquals("#0C2038", obsidian.mapFog.waterHex)
        assertEquals("#245180", obsidian.mapFog.waterStrokeHex)
        assertEquals("#E6ECF5", obsidian.mapFog.labelPrimaryHex)
        assertEquals("#76BCEF", obsidian.mapFog.labelWaterHex)
        assertEquals("#0509145C", obsidian.mapFog.fogHex)
        assertEquals(0.929412f, obsidian.mapFog.fogCloudMacroAlpha, 0.002f)
        assertEquals(0.678431f, obsidian.mapFog.fogCloudWispAlpha, 0.002f)
        assertEquals(0.321569f, obsidian.mapFog.fogCloudRimAlpha, 0.002f)
        assertEquals("#2DD4BF3D", obsidian.mapFog.frontierHaloHex)
        assertEquals("#8AB4F8", obsidian.mapFog.lightSunHex)

        val sunlight = TvTheme.resolve(TvVisualPreset.OBSIDIAN, TvThemeMode.SunlightHud)
        assertFalse(sunlight.isDarkAppearance)
        assertEquals("#FFFFFF", sunlight.mapFog.landHex)
        assertEquals("#002A80", sunlight.mapFog.plannedRouteHex)
        assertEquals("#002A80", sunlight.mapFog.frontierStrokeHex)
        assertEquals(1.0f, sunlight.mapFog.frontierStrokeAlpha, 0.0001f)
        assertEquals("#D5DCE694", sunlight.mapFog.fogHex)
        assertEquals(0f, sunlight.mapFog.fogCloudMacroAlpha, 0.0001f)
        assertEquals(0f, sunlight.mapFog.fogCloudSunlitCrestAlpha, 0.0001f)
        assertEquals(0f, sunlight.mapFog.fogCloudMidtoneBodyAlpha, 0.0001f)
        assertEquals(0f, sunlight.mapFog.fogCloudShadedUnderbellyAlpha, 0.0001f)
        assertEquals("#FFFFFF", alabaster.mapFog.fogCloudSunlitCrestHex)
        assertEquals("#EEF4FC", alabaster.mapFog.fogCloudMidtoneBodyHex)
        assertEquals("#C2D3E8", alabaster.mapFog.fogCloudShadedUnderbellyHex)
        assertEquals("#FFFDF7", alpine.mapFog.fogCloudSunlitCrestHex)
        assertEquals("#EEF3EC", alpine.mapFog.fogCloudMidtoneBodyHex)
        assertEquals("#B8CBC1", alpine.mapFog.fogCloudShadedUnderbellyHex)
        assertEquals("#35496E", obsidian.mapFog.fogCloudSunlitCrestHex)
        assertEquals("#17233B", obsidian.mapFog.fogCloudMidtoneBodyHex)
        assertEquals("#0D1528", obsidian.mapFog.fogCloudShadedUnderbellyHex)
        assertEquals(0f, sunlight.mapFog.buildingShadowAlpha, 0.0001f)
        assertEquals(0f, sunlight.mapFog.skyHorizonTopAlpha, 0.0001f)
        assertEquals(0f, sunlight.mapFog.reliefTerraceAlpha, 0.0001f)
        assertEquals(1.35f, sunlight.mapFog.frontierWidthZ10, 0.001f)
        assertEquals(1.75f, sunlight.mapFog.frontierWidthZ17, 0.001f)
        assertEquals(0f, sunlight.mapFog.hexFacetOpacity, 0.0001f)
        assertEquals(0, sunlight.mapFog.cloudParallaxLayers)
        assertEquals(0f, sunlight.mapFog.cloudShadowOpacityScale, 0.0001f)
        assertEquals(0f, sunlight.mapFog.cloudDeckBaseHeightM, 0.0001f)
        assertEquals(0f, sunlight.mapFog.cloudDeckThicknessM, 0.0001f)
        assertEquals(54.0f, sunlight.mapFog.buildingMaxHeightM, 0.0001f)
        assertEquals(0f, sunlight.mapFog.cloudAmphitheaterInsetMacroM, 0.0001f)
        assertEquals(0f, sunlight.mapFog.cloudAmphitheaterInsetUpperM, 0.0001f)
        assertEquals(0f, sunlight.mapFog.cloudCollar3dOpacityRatio, 0.0001f)
        assertEquals(0f, sunlight.mapFog.cloudCrownOpacity, 0.0001f)
        assertEquals(1.0f, sunlight.mapFog.routeXrayOpacity, 0.0001f)
        assertEquals("#FFFFFF", sunlight.mapFog.lightSunHex)

        // Cartography 3.5++ developer cloud tuning & translucent route X-ray tokens
        assertEquals(298, TvTheme.TOTAL_VARIABLE_COUNT)
        listOf(alabaster, alpine, obsidian).forEach { theme ->
            assertEquals(3, theme.mapFog.cloudParallaxLayers)
            assertEquals(0.34f, theme.mapFog.cloudClearingThreshold, 0.0001f)
            assertEquals(0.30f, theme.mapFog.cloudClearingSoftness, 0.0001f)
            assertEquals(0.022f, theme.mapFog.cloudCoverageBias, 0.0001f)
            assertEquals(0.22f, theme.mapFog.cloudTroughAlphaFloor, 0.0001f)
            assertEquals(1.03f, theme.mapFog.cloudPuffRadiusScale, 0.0001f)
            assertEquals(0.78f, theme.mapFog.cloudCanopySaturationH, 0.0001f)
            assertEquals(1.08f, theme.mapFog.cloudPuffContrast, 0.0001f)
            assertEquals(1.12f, theme.mapFog.cloudUnderbellyStrength, 0.0001f)
            assertEquals(1.12f, theme.mapFog.cloudLightingGain, 0.0001f)
            assertEquals(1.35f, theme.mapFog.cloudShadowOpacityScale, 0.0001f)
            assertEquals(3.5f, theme.mapFog.cloudShadowOffsetCells, 0.0001f)
            assertEquals(0.74f, theme.mapFog.cloudCrownHeightThreshold, 0.0001f)
            assertEquals(58.0f, theme.mapFog.cloudDeckBaseHeightM, 0.0001f)
            assertEquals(24.0f, theme.mapFog.cloudDeckThicknessM, 0.0001f)
            assertEquals(54.0f, theme.mapFog.buildingMaxHeightM, 0.0001f)
            assertTrue(theme.mapFog.cloudDeckBaseHeightM >= theme.mapFog.buildingMaxHeightM + 4.0f)
            assertEquals(68.0f, theme.mapFog.cloudAmphitheaterInsetMacroM, 0.0001f)
            assertEquals(96.0f, theme.mapFog.cloudAmphitheaterInsetUpperM, 0.0001f)
            assertEquals(0.25f, theme.mapFog.cloudCollar3dOpacityRatio, 0.0001f)
            assertEquals(0.90f, theme.mapFog.cloudCrownOpacity, 0.0001f)
            assertEquals(0.38f, theme.mapFog.routeXrayOpacity, 0.0001f)
        }

        TvVisualPreset.entries.forEach { preset ->
            TvThemeMode.entries.forEach { mode ->
                val theme = TvTheme.resolve(preset, mode)
                assertEquals(preset, theme.preset)
                assertEquals(mode, theme.mode)
                assertTrue(theme.mapFog.routeSolid)
                assertTrue(theme.mapFog.landuseResidentialHex.startsWith("#"))
                assertTrue(theme.mapFog.landuseIndustrialHex.startsWith("#"))
                assertTrue(theme.mapFog.buildingOutlineHex.startsWith("#"))
                assertTrue(theme.mapFog.roadPrimaryHex.startsWith("#"))
                assertTrue(theme.mapFog.roadMinorHex.startsWith("#"))
                assertTrue(theme.mapFog.roadServiceHex.startsWith("#"))
                assertTrue(theme.mapFog.railHex.startsWith("#"))
                assertTrue(theme.mapFog.bridgeCasingHex.startsWith("#"))
                assertTrue(theme.mapFog.labelSecondaryHex.startsWith("#"))
                assertTrue(theme.mapFog.labelWaterHex.startsWith("#"))
                assertTrue(theme.mapFog.labelParkHex.startsWith("#"))
                assertTrue(theme.mapFog.labelTransitHex.startsWith("#"))
                assertEquals(1f, theme.colors.surfaceHudBase.alpha, 0.0001f)
                assertEquals(1f, theme.colors.surfaceHudCard.alpha, 0.0001f)
                if (mode == TvThemeMode.SunlightHud) {
                    assertTrue(theme.isOpaqueSurfaceRequired)
                    assertTrue(theme.colors.surfaceGlass.alpha >= 0.98f)
                    assertEquals(1f, theme.colors.surfacePrimary.alpha, 0.0001f)
                    assertEquals(0, theme.mapFog.cloudParallaxLayers)
                    assertEquals(0f, theme.mapFog.cloudCrownOpacity, 0.0001f)
                    assertEquals(0f, theme.mapFog.cloudShadowOpacityScale, 0.0001f)
                    assertEquals(0f, theme.mapFog.cloudDeckBaseHeightM, 0.0001f)
                    assertEquals(0f, theme.mapFog.cloudDeckThicknessM, 0.0001f)
                    assertEquals(54.0f, theme.mapFog.buildingMaxHeightM, 0.0001f)
                    assertEquals(0f, theme.mapFog.cloudAmphitheaterInsetMacroM, 0.0001f)
                    assertEquals(0f, theme.mapFog.cloudAmphitheaterInsetUpperM, 0.0001f)
                    assertEquals(0f, theme.mapFog.cloudCollar3dOpacityRatio, 0.0001f)
                    assertEquals(1f, theme.mapFog.routeXrayOpacity, 0.0001f)
                    assertEquals("#FFFFFF", theme.mapFog.lightSunHex)
                }
            }
        }
    }

    @Test
    fun typographyV2SentenceCaseMotionHoldAndSheetDetents() {
        val typo = TvTheme.Cube.typography
        assertEquals(16f, typo.buttonLabel.textStyle.fontSize.value, 0.01f)
        assertFalse(typo.buttonLabel.uppercase)
        assertEquals(17f, typo.sectionTitle.textStyle.fontSize.value, 0.01f)
        assertFalse(typo.sectionTitle.uppercase)
        assertEquals(12f, typo.captionMetric.textStyle.fontSize.value, 0.01f)
        assertEquals(64f, typo.hudSpeedHero.textStyle.fontSize.value, 0.01f)
        assertEquals(30f, typo.hudManeuverDistance.textStyle.fontSize.value, 0.01f)

        assertEquals(7, TvMotion.allSpringSpecs.size)
        assertEquals(1500, TvMotion.holdConfirm.durationMillis)
        assertEquals(150, TvMotion.reduceMotionCrossfade.durationMillis)
        assertEquals(360, TvMotion.fogReveal.durationMillis)
        assertEquals(0, TvMotion.elevationScrub.durationMillis)
        assertEquals(160, TvMotion.tabSwitch.durationMillis)
        assertEquals(240, TvMotion.themeCrossfade.durationMillis)

        // Reduce Motion caps via min(spec.duration, 150ms) so 0ms elevationScrub stays 0ms
        assertEquals(0, TvMotion.resolvedDurationMillis(TvMotion.elevationScrub, reduceMotion = false))
        assertEquals(0, TvMotion.resolvedDurationMillis(TvMotion.elevationScrub, reduceMotion = true))
        assertEquals(0, TvMotion.resolvedTimingSpec(TvMotion.elevationScrub, reduceMotion = true).durationMillis)
        assertEquals(360, TvMotion.resolvedDurationMillis(TvMotion.fogReveal, reduceMotion = false))
        assertEquals(150, TvMotion.resolvedDurationMillis(TvMotion.fogReveal, reduceMotion = true))
        assertEquals(150, TvMotion.resolvedTimingSpec(TvMotion.fogReveal, reduceMotion = true).durationMillis)
        assertEquals(80, TvMotion.resolvedDurationMillis(TvTimingSpec(80), reduceMotion = true))
        assertEquals(0, TvMotion.resolvedDurationMillis(TvTimingSpec(-50), reduceMotion = true))

        val obsidianDark = TvTheme.resolve(TvVisualPreset.OBSIDIAN, TvThemeMode.AtlasDark)
        val sunlightHud = TvTheme.resolve(TvVisualPreset.OBSIDIAN, TvThemeMode.SunlightHud)
        assertEquals(0xFF4F95FFL.toInt(), obsidianDark.colors.accentPrimary.value.shr(32).toInt())
        assertEquals(0xFF3A80EBL.toInt(), obsidianDark.colors.accentPrimaryPressed.value.shr(32).toInt())
        assertEquals(0xFF061021L.toInt(), obsidianDark.colors.inkOnAccent.value.shr(32).toInt())
        assertEquals(0xFF002A80L.toInt(), sunlightHud.colors.accentPrimary.value.shr(32).toInt())
        assertEquals(0xFFFFFFFFL.toInt(), sunlightHud.colors.inkOnAccent.value.shr(32).toInt())

        TvVisualPreset.entries.forEach { preset ->
            TvThemeMode.entries.forEach { mode ->
                val resolved = TvTheme.resolve(preset, mode)
                val expectedInk = if (mode == TvThemeMode.AtlasDark) 0xFF061021L.toInt() else 0xFFFFFFFFL.toInt()
                assertEquals(
                    "inkOnAccent must match TraVerse 3.0 spec ($preset/$mode)",
                    expectedInk,
                    resolved.colors.inkOnAccent.value.shr(32).toInt(),
                )
            }
        }

        assertEquals(0.45f, TvHoldActionMath.borderAlpha(isHolding = false), 0.001f)
        assertEquals(1.0f, TvHoldActionMath.borderAlpha(isHolding = true), 0.001f)
        var labelScale = 1.0f
        assertEquals(1.0f, TvHoldActionMath.nextLabelScaleFactor(labelScale, hasOverflow = false), 0.001f)
        repeat(10) {
            labelScale = TvHoldActionMath.nextLabelScaleFactor(labelScale, hasOverflow = true)
        }
        assertEquals(TvHoldActionMath.MIN_LABEL_SCALE, labelScale, 0.001f)

        assertEquals(0f, TvHoldActionMath.progress(-100L, 1500L), 0.001f)
        assertEquals(0.5f, TvHoldActionMath.progress(750L, 1500L), 0.001f)
        assertEquals(1f, TvHoldActionMath.progress(2000L, 1500L), 0.001f)
        assertEquals(TvHapticCue.LightImpact, TvHoldActionMath.hapticMilestone(0.30f, 0.34f))
        assertEquals(TvHapticCue.MediumImpact, TvHoldActionMath.hapticMilestone(0.65f, 0.68f))
        assertEquals(TvHapticCue.Success, TvHoldActionMath.hapticMilestone(0.98f, 1.0f))
        assertEquals(null, TvHoldActionMath.hapticMilestone(0.40f, 0.50f))
        assertEquals(0f, TvHoldActionMath.discreteProgress(0.2f), 0.001f)
        assertEquals(1f / 3f, TvHoldActionMath.discreteProgress(0.5f), 0.001f)

        val container = 844f
        val peekMin = 116f
        val peekH = TvMapDetentMetrics.heightDp(TvSheetDetent.Peek, container, peekMin)
        val halfH = TvMapDetentMetrics.heightDp(TvSheetDetent.Half, container, peekMin)
        val fullH = TvMapDetentMetrics.heightDp(TvSheetDetent.Full, container, peekMin)
        assertTrue(peekH >= peekMin)
        assertTrue(peekH < halfH)
        assertTrue(halfH < fullH)
        assertEquals(halfH, TvMapDetentMetrics.bottomMapPaddingDp(TvSheetDetent.Full, container, peekMin), 0.01f)
        assertEquals(
            TvSheetDetent.Half,
            TvMapDetentMetrics.resolveNextDetent(TvSheetDetent.Peek, -20f, -600f, container, peekMin),
        )
        assertEquals(
            TvSheetDetent.Half,
            TvMapDetentMetrics.resolveNextDetent(TvSheetDetent.Full, 20f, 600f, container, peekMin),
        )
    }
}
