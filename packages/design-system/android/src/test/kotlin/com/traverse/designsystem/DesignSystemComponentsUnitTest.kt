package com.traverse.designsystem

import com.traverse.designsystem.components.TV_METRIC_MIN_SCALE
import com.traverse.designsystem.components.TvComponentSizing
import com.traverse.designsystem.components.TvDownloadRowState
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvMediaSummaryStatus
import com.traverse.designsystem.components.TvMetricAccent
import com.traverse.designsystem.components.TvPillSelection
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvProfileMetricItem
import com.traverse.designsystem.components.TvProfileMetricTone
import com.traverse.designsystem.components.TvRoundHudButtonRole
import com.traverse.designsystem.components.TvSecondaryButtonState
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class DesignSystemComponentsUnitTest {

    @Test
    fun componentSizingDerivesExactFigmaMetrics() {
        val sizing = TvComponentSizing(TvTheme.AtlasLight)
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
        assertEquals(18, TvIcon.entries.size)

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
}
