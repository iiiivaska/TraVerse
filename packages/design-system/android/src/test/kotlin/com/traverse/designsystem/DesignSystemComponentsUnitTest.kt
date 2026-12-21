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
    }

    @Test
    fun hudTypographyClampsAt200PercentFontScale() {
        val typo = TvTheme.SunlightHud.typography
        val scaledSpeed = typo.displayHudSpeed.resolvedForFontScale(2.0f)
        assertEquals(58f * (1.25f / 2.0f), scaledSpeed.fontSize.value, 0.05f)
        assertEquals(0.0f, TvTheme.AtlasLight.mapFog.hexInteriorOpacity, 0.0001f)
        assertEquals("#F3EFE6", TvTheme.AtlasLight.mapFog.groundHex)
        assertEquals("#121821", TvTheme.AtlasDark.mapFog.groundHex)
        assertEquals("#D98B00", TvTheme.AtlasLight.mapFog.frontierStrokeHex)
        assertEquals("#FFB81C", TvTheme.AtlasDark.mapFog.frontierStrokeHex)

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
        assertEquals(listOf(TvVisualPreset.CUBE, TvVisualPreset.HORIZON, TvVisualPreset.VICE), TvVisualPreset.entries)

        val cubeDay = TvTheme.resolve(TvVisualPreset.CUBE, TvThemeMode.AtlasLight)
        assertEquals(TvVisualPreset.CUBE, cubeDay.preset)
        assertFalse(cubeDay.isDarkAppearance)
        assertEquals("#F4F3EE", cubeDay.mapFog.groundHex)
        assertEquals("#C2DCBA", cubeDay.mapFog.forestHex)
        assertEquals("#B8D7EE", cubeDay.mapFog.waterHex)
        assertEquals("#F6D48A", cubeDay.mapFog.roadMotorwayHex)
        assertEquals("#252A32", cubeDay.mapFog.labelPrimaryHex)
        assertEquals("#F6F5F0", cubeDay.mapFog.labelHaloHex)
        assertEquals("#D92D20", cubeDay.mapFog.plannedRouteHex)
        assertEquals("#FFFFFF", cubeDay.mapFog.routeCasingHex)
        assertEquals("#181D2638", cubeDay.mapFog.fogHex)
        assertEquals("#C27D1424", cubeDay.mapFog.frontierHaloHex)
        assertTrue(cubeDay.mapFog.routeSolid)
        assertEquals(0f, cubeDay.mapFog.hexInteriorOpacity, 0.0001f)

        val horizonDay = TvTheme.resolve(TvVisualPreset.HORIZON, TvThemeMode.AtlasLight)
        assertEquals("#F4EFE1", horizonDay.mapFog.groundHex)
        assertEquals("#A8D09E", horizonDay.mapFog.forestHex)
        assertEquals("#8AC7E5", horizonDay.mapFog.waterHex)
        assertEquals("#F2C572", horizonDay.mapFog.roadMotorwayHex)
        assertEquals("#B68957", horizonDay.mapFog.pathHex)
        assertEquals("#0F62FE", horizonDay.mapFog.plannedRouteHex)
        assertEquals("#FFFFFF", horizonDay.mapFog.routeCasingHex)
        assertEquals("#D95D39", horizonDay.mapFog.frontierStrokeHex)
        assertEquals("#16241C36", horizonDay.mapFog.fogHex)
        assertEquals("#D95D3924", horizonDay.mapFog.frontierHaloHex)

        val viceDark = TvTheme.resolve(TvVisualPreset.VICE, TvThemeMode.AtlasDark)
        assertTrue(viceDark.isDarkAppearance)
        assertEquals("#0F1522", viceDark.mapFog.groundHex)
        assertEquals("#112721", viceDark.mapFog.forestHex)
        assertEquals("#455676", viceDark.mapFog.roadMotorwayHex)
        assertEquals("#374766", viceDark.mapFog.roadPrimaryHex)
        assertEquals("#FF3B8B", viceDark.mapFog.plannedRouteHex)
        assertEquals("#0A0D14", viceDark.mapFog.routeCasingHex)
        assertEquals("#F5A623", viceDark.mapFog.frontierStrokeHex)
        assertEquals("#242F45", viceDark.mapFog.roadFillHex)
        assertEquals("#0D2A4A", viceDark.mapFog.waterHex)
        assertEquals("#DCE4F2", viceDark.mapFog.labelPrimaryHex)
        assertEquals("#7AC2F5", viceDark.mapFog.labelWaterHex)
        assertEquals("#05081068", viceDark.mapFog.fogHex)
        assertEquals("#F5A6232E", viceDark.mapFog.frontierHaloHex)

        val viceSunlight = TvTheme.resolve(TvVisualPreset.VICE, TvThemeMode.SunlightHud)
        assertEquals("#455676", viceSunlight.mapFog.roadMotorwayHex)
        assertEquals("#374766", viceSunlight.mapFog.roadPrimaryHex)
        assertEquals("#7AC2F5", viceSunlight.mapFog.labelWaterHex)
        assertEquals("#05081068", viceSunlight.mapFog.fogHex)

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
                    assertEquals(1f, theme.colors.surfaceGlass.alpha, 0.0001f)
                    assertEquals(1f, theme.colors.accentPrimaryTint.alpha, 0.0001f)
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

        val viceDark = TvTheme.resolve(TvVisualPreset.VICE, TvThemeMode.AtlasDark)
        val viceSunlight = TvTheme.resolve(TvVisualPreset.VICE, TvThemeMode.SunlightHud)
        assertEquals(0xFFD91B68L.toInt(), viceDark.colors.accentPrimary.value.shr(32).toInt())
        assertEquals(0xFFB51455L.toInt(), viceDark.colors.accentPrimaryPressed.value.shr(32).toInt())
        assertEquals(0xFFFFFFFFL.toInt(), viceDark.colors.inkOnAccent.value.shr(32).toInt())
        assertEquals(0xFFD91B68L.toInt(), viceSunlight.colors.accentPrimary.value.shr(32).toInt())
        assertEquals(0xFFFFFFFFL.toInt(), viceSunlight.colors.inkOnAccent.value.shr(32).toInt())

        TvVisualPreset.entries.forEach { preset ->
            TvThemeMode.entries.forEach { mode ->
                val resolved = TvTheme.resolve(preset, mode)
                assertEquals(
                    "inkOnAccent must be crisp white across all 9 themes ($preset/$mode)",
                    0xFFFFFFFFL.toInt(),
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
