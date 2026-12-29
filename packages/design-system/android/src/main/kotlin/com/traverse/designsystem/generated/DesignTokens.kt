// DO NOT EDIT — GENERATED FROM tokens/
// Source: Figma qUk9Mi2T6aDBg2O11pd6We (rev-009), 298 variables.
@file:Suppress("MagicNumber", "LongParameterList")

package com.traverse.designsystem.generated

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class TvThemeMode(val id: String, val displayName: String, val requiresOpaqueSurfaces: Boolean) {
    AtlasLight("atlas-light", "Atlas Light", false),
    AtlasDark("atlas-dark", "Atlas Dark", false),
    SunlightHud("sunlight-hud", "Sunlight HUD", true),
}

enum class TvVisualPreset(
    val id: String,
    val displayName: String,
    val defaultMode: TvThemeMode,
) {
    ALABASTER("alabaster", "Alabaster", TvThemeMode.AtlasLight),
    ALPINE("alpine", "Alpine", TvThemeMode.AtlasLight),
    OBSIDIAN("obsidian", "Obsidian", TvThemeMode.AtlasDark),
    ;

    companion object {
        // Backward-compatible TraVerse 2.0 aliases (Cube -> Alabaster, Horizon -> Alpine, Vice -> Obsidian)
        val CUBE: TvVisualPreset get() = ALABASTER
        val HORIZON: TvVisualPreset get() = ALPINE
        val VICE: TvVisualPreset get() = OBSIDIAN

        fun fromStorageCode(raw: String?): TvVisualPreset? = when (raw?.trim()?.lowercase()) {
            "alabaster", "cube" -> ALABASTER
            "alpine", "horizon" -> ALPINE
            "obsidian", "vice" -> OBSIDIAN
            else -> null
        }
    }
}

@Immutable
data class TvFontFamilies(
    val display: FontFamily,
    val mono: FontFamily,
    val ui: FontFamily,
) {
    companion object {
        /**
         * Default device-named font families resolved by exact Token SSOT family names.
         * Host apps bundling TTF/OTF resources should pass their `R.font.*`-backed
         * [TvFontFamilies] into `TvThemeProvider` / `TvTheme.resolve`.
         */
        val DeviceDefaults = TvFontFamilies(
            display = FontFamily(
                Font(DeviceFontFamilyName("Oswald"), FontWeight.Bold),
            ),
            mono = FontFamily(
                Font(DeviceFontFamilyName("JetBrains Mono"), FontWeight.Medium),
                Font(DeviceFontFamilyName("JetBrains Mono"), FontWeight.Bold),
            ),
            ui = FontFamily(
                Font(DeviceFontFamilyName("Inter"), FontWeight.Normal),
                Font(DeviceFontFamilyName("Inter"), FontWeight.Medium),
                Font(DeviceFontFamilyName("Inter"), FontWeight.SemiBold),
                Font(DeviceFontFamilyName("Inter"), FontWeight.Bold),
            ),
        )
    }
}

@Immutable
class TvColorTokens internal constructor(
    private val packed: LongArray,
) {
    val surfaceAtlasCard: Color get() = Color(packed[0].toULong())
    val surfaceAtlasDock: Color get() = Color(packed[1].toULong())
    val surfaceBase: Color get() = Color(packed[2].toULong())
    val surfaceCanvas: Color get() = Color(packed[3].toULong())
    val surfaceCard: Color get() = Color(packed[4].toULong())
    val surfaceDock: Color get() = Color(packed[5].toULong())
    val surfaceElevated: Color get() = Color(packed[6].toULong())
    val surfaceGlass: Color get() = Color(packed[7].toULong())
    val surfaceGlassBorder: Color get() = Color(packed[8].toULong())
    val surfaceGlassSpecular: Color get() = Color(packed[9].toULong())
    val surfaceGlassStroke: Color get() = Color(packed[10].toULong())
    val surfaceHudBase: Color get() = Color(packed[11].toULong())
    val surfaceHudCard: Color get() = Color(packed[12].toULong())
    val surfaceInversePill: Color get() = Color(packed[13].toULong())
    val surfacePrimary: Color get() = Color(packed[14].toULong())
    val surfaceScrim: Color get() = Color(packed[15].toULong())
    val surfaceSunken: Color get() = Color(packed[16].toULong())
    val borderAtlasSubtle: Color get() = Color(packed[17].toULong())
    val borderControl: Color get() = Color(packed[18].toULong())
    val borderFocus: Color get() = Color(packed[19].toULong())
    val borderSeparator: Color get() = Color(packed[20].toULong())
    val borderStrong: Color get() = Color(packed[21].toULong())
    val borderSubtle: Color get() = Color(packed[22].toULong())
    val inkDisabled: Color get() = Color(packed[23].toULong())
    val inkInverse: Color get() = Color(packed[24].toULong())
    val inkMuted: Color get() = Color(packed[25].toULong())
    val inkOnAccent: Color get() = Color(packed[26].toULong())
    val inkPrimary: Color get() = Color(packed[27].toULong())
    val inkSecondary: Color get() = Color(packed[28].toULong())
    val inkTertiary: Color get() = Color(packed[29].toULong())
    val accentAmber: Color get() = Color(packed[30].toULong())
    val accentAmberBorder: Color get() = Color(packed[31].toULong())
    val accentAmberInk: Color get() = Color(packed[32].toULong())
    val accentAmberTint: Color get() = Color(packed[33].toULong())
    val accentCobaltTint: Color get() = Color(packed[34].toULong())
    val accentCorridor: Color get() = Color(packed[35].toULong())
    val accentFogFrontier: Color get() = Color(packed[36].toULong())
    val accentFogGlow: Color get() = Color(packed[37].toULong())
    val accentPrimary: Color get() = Color(packed[38].toULong())
    val accentPrimaryPressed: Color get() = Color(packed[39].toULong())
    val accentPrimarySoft: Color get() = Color(packed[40].toULong())
    val accentPrimaryTint: Color get() = Color(packed[41].toULong())
    val accentRecordGreen: Color get() = Color(packed[42].toULong())
    val accentRecordGreenTint: Color get() = Color(packed[43].toULong())
    val accentRouteAlt: Color get() = Color(packed[44].toULong())
    val accentRouteCasing: Color get() = Color(packed[45].toULong())
    val accentRoutePrimary: Color get() = Color(packed[46].toULong())
    val accentSecondary: Color get() = Color(packed[47].toULong())
    val accentSecondarySoft: Color get() = Color(packed[48].toULong())
    val accentTimerRed: Color get() = Color(packed[49].toULong())
    val accentTimerRedTint: Color get() = Color(packed[50].toULong())
    val statusDanger: Color get() = Color(packed[51].toULong())
    val statusDangerSoft: Color get() = Color(packed[52].toULong())
    val statusOk: Color get() = Color(packed[53].toULong())
    val statusOkSoft: Color get() = Color(packed[54].toULong())
    val statusWarn: Color get() = Color(packed[55].toULong())
    val statusWarnSoft: Color get() = Color(packed[56].toULong())
    val hudClimbHigh: Color get() = Color(packed[57].toULong())
    val hudClimbLow: Color get() = Color(packed[58].toULong())
    val hudClimbMed: Color get() = Color(packed[59].toULong())
    val hudManeuverArrow: Color get() = Color(packed[60].toULong())
    val hudManeuverBg: Color get() = Color(packed[61].toULong())
    val hudManeuverInk: Color get() = Color(packed[62].toULong())
    val hudMetricAccent: Color get() = Color(packed[63].toULong())
    val hudTimerAccent: Color get() = Color(packed[64].toULong())
    val hudTimerRed: Color get() = Color(packed[65].toULong())
    val wearOk: Color get() = Color(packed[66].toULong())
    val wearOkTint: Color get() = Color(packed[67].toULong())
    val wearOverdue: Color get() = Color(packed[68].toULong())
    val wearOverdueTint: Color get() = Color(packed[69].toULong())
    val wearSoon: Color get() = Color(packed[70].toULong())
    val wearSoonTint: Color get() = Color(packed[71].toULong())
    val mapBridgeCasing: Color get() = Color(packed[72].toULong())
    val mapBridgeShadow: Color get() = Color(packed[73].toULong())
    val mapBuilding: Color get() = Color(packed[74].toULong())
    val mapBuildingHigh: Color get() = Color(packed[75].toULong())
    val mapBuildingLow: Color get() = Color(packed[76].toULong())
    val mapBuildingMid: Color get() = Color(packed[77].toULong())
    val mapBuildingOutline: Color get() = Color(packed[78].toULong())
    val mapBuildingShadow: Color get() = Color(packed[79].toULong())
    val mapContour: Color get() = Color(packed[80].toULong())
    val mapCorridorStroke: Color get() = Color(packed[81].toULong())
    val mapCycleway: Color get() = Color(packed[82].toULong())
    val mapFog: Color get() = Color(packed[83].toULong())
    val mapFogCloudMacro: Color get() = Color(packed[84].toULong())
    val mapFogCloudMidtoneBody: Color get() = Color(packed[85].toULong())
    val mapFogCloudRim: Color get() = Color(packed[86].toULong())
    val mapFogCloudShadedUnderbelly: Color get() = Color(packed[87].toULong())
    val mapFogCloudSunlitCrest: Color get() = Color(packed[88].toULong())
    val mapFogCloudWisp: Color get() = Color(packed[89].toULong())
    val mapFogFill: Color get() = Color(packed[90].toULong())
    val mapFogFrontier: Color get() = Color(packed[91].toULong())
    val mapFogFrontierBloom: Color get() = Color(packed[92].toULong())
    val mapForest: Color get() = Color(packed[93].toULong())
    val mapForestOutline: Color get() = Color(packed[94].toULong())
    val mapFrontierHalo: Color get() = Color(packed[95].toULong())
    val mapFrontierStroke: Color get() = Color(packed[96].toULong())
    val mapGrass: Color get() = Color(packed[97].toULong())
    val mapGround: Color get() = Color(packed[98].toULong())
    val mapLabelHalo: Color get() = Color(packed[99].toULong())
    val mapLabelPark: Color get() = Color(packed[100].toULong())
    val mapLabelPrimary: Color get() = Color(packed[101].toULong())
    val mapLabelSecondary: Color get() = Color(packed[102].toULong())
    val mapLabelTransit: Color get() = Color(packed[103].toULong())
    val mapLabelWater: Color get() = Color(packed[104].toULong())
    val mapLand: Color get() = Color(packed[105].toULong())
    val mapLanduseIndustrial: Color get() = Color(packed[106].toULong())
    val mapLanduseResidential: Color get() = Color(packed[107].toULong())
    val mapLightSun: Color get() = Color(packed[108].toULong())
    val mapPark: Color get() = Color(packed[109].toULong())
    val mapPath: Color get() = Color(packed[110].toULong())
    val mapPinBorder: Color get() = Color(packed[111].toULong())
    val mapPinFill: Color get() = Color(packed[112].toULong())
    val mapPinInk: Color get() = Color(packed[113].toULong())
    val mapPlannedRoute: Color get() = Color(packed[114].toULong())
    val mapPrivacyZone: Color get() = Color(packed[115].toULong())
    val mapRail: Color get() = Color(packed[116].toULong())
    val mapReliefContour: Color get() = Color(packed[117].toULong())
    val mapReliefHighlight: Color get() = Color(packed[118].toULong())
    val mapReliefShadow: Color get() = Color(packed[119].toULong())
    val mapReliefTerrace: Color get() = Color(packed[120].toULong())
    val mapReliefTintHigh: Color get() = Color(packed[121].toULong())
    val mapRoadCasing: Color get() = Color(packed[122].toULong())
    val mapRoadFill: Color get() = Color(packed[123].toULong())
    val mapRoadMajor: Color get() = Color(packed[124].toULong())
    val mapRoadMinor: Color get() = Color(packed[125].toULong())
    val mapRoadMinorCasing: Color get() = Color(packed[126].toULong())
    val mapRoadMotorway: Color get() = Color(packed[127].toULong())
    val mapRoadMotorwayCasing: Color get() = Color(packed[128].toULong())
    val mapRoadPrimary: Color get() = Color(packed[129].toULong())
    val mapRoadPrimaryCasing: Color get() = Color(packed[130].toULong())
    val mapRoadService: Color get() = Color(packed[131].toULong())
    val mapRouteCasing: Color get() = Color(packed[132].toULong())
    val mapRouteHighlight: Color get() = Color(packed[133].toULong())
    val mapRouteStroke: Color get() = Color(packed[134].toULong())
    val mapSand: Color get() = Color(packed[135].toULong())
    val mapSkyHorizonTop: Color get() = Color(packed[136].toULong())
    val mapTrack: Color get() = Color(packed[137].toULong())
    val mapTrackActive: Color get() = Color(packed[138].toULong())
    val mapWater: Color get() = Color(packed[139].toULong())
    val mapWaterDepthShadow: Color get() = Color(packed[140].toULong())
    val mapWaterShallowRim: Color get() = Color(packed[141].toULong())
    val mapWaterStroke: Color get() = Color(packed[142].toULong())
    val canvas: Color get() = surfaceCanvas

    fun copy(
        surfaceGlass: Color = this.surfaceGlass,
        surfaceGlassStroke: Color = this.surfaceGlassStroke,
        surfaceGlassBorder: Color = this.surfaceGlassBorder,
        surfaceCard: Color = this.surfaceCard,
        surfacePrimary: Color = this.surfacePrimary,
        surfaceElevated: Color = this.surfaceElevated,
        surfaceCanvas: Color = this.surfaceCanvas,
        surfaceBase: Color = this.surfaceBase,
        borderSeparator: Color = this.borderSeparator,
        borderSubtle: Color = this.borderSubtle,
    ): TvColorTokens {
        val next = packed.copyOf()
        next[7] = surfaceGlass.value.toLong()
        next[10] = surfaceGlassStroke.value.toLong()
        next[8] = surfaceGlassBorder.value.toLong()
        next[4] = surfaceCard.value.toLong()
        next[14] = surfacePrimary.value.toLong()
        next[6] = surfaceElevated.value.toLong()
        next[3] = surfaceCanvas.value.toLong()
        next[2] = surfaceBase.value.toLong()
        next[20] = borderSeparator.value.toLong()
        next[22] = borderSubtle.value.toLong()
        return TvColorTokens(next)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is TvColorTokens && packed.contentEquals(other.packed))

    override fun hashCode(): Int = packed.contentHashCode()
}

@Immutable
data class TvMetricTokens(
    val cartographyBuildingMaxHeightM: Float,
    val cartographyCloudAmphitheaterInsetMacroM: Float,
    val cartographyCloudAmphitheaterInsetUpperM: Float,
    val cartographyCloudCanopySaturationH: Float,
    val cartographyCloudClearingSoftness: Float,
    val cartographyCloudClearingThreshold: Float,
    val cartographyCloudCollar3dOpacityRatio: Float,
    val cartographyCloudCoverageBias: Float,
    val cartographyCloudCrownHeightThreshold: Float,
    val cartographyCloudCrownOpacity: Float,
    val cartographyCloudDeckBaseHeightM: Float,
    val cartographyCloudDeckThicknessM: Float,
    val cartographyCloudLightingGain: Float,
    val cartographyCloudParallaxLayers: Int,
    val cartographyCloudPuffContrast: Float,
    val cartographyCloudPuffRadiusScale: Float,
    val cartographyCloudShadowOffsetCells: Float,
    val cartographyCloudShadowOpacityScale: Float,
    val cartographyCloudTroughAlphaFloor: Float,
    val cartographyCloudUnderbellyStrength: Float,
    val cartographyFrontierMiterLimit: Float,
    val cartographyFrontierWidthSunlightZ10: Dp,
    val cartographyFrontierWidthSunlightZ17: Dp,
    val cartographyFrontierWidthZ10: Dp,
    val cartographyFrontierWidthZ12: Dp,
    val cartographyFrontierWidthZ14: Dp,
    val cartographyFrontierWidthZ15: Dp,
    val cartographyFrontierWidthZ17: Dp,
    val cartographyHexFacetMinZoom: Float,
    val cartographyHexFacetOpacity: Float,
    val cartographyHexFacetWidthMax: Dp,
    val cartographyHexFacetWidthMin: Dp,
    val cartographyRouteXrayOpacity: Float,
    val radiusBadgeSm: Dp,
    val radiusButtonLg: Dp,
    val radiusButtonMd: Dp,
    val radiusCard: Dp,
    val radiusChip: Dp,
    val radiusDock: Dp,
    val radiusDockPill: Dp,
    val radiusInnerCard: Dp,
    val radiusLg: Dp,
    val radiusMd: Dp,
    val radiusPill: Dp,
    val radiusSheet: Dp,
    val radiusSm: Dp,
    val radiusXl: Dp,
    val safeAreaBottom: Dp,
    val safeAreaSide: Dp,
    val safeAreaTop: Dp,
    val space1: Dp,
    val space2: Dp,
    val space3: Dp,
    val space4: Dp,
    val space5: Dp,
    val space6: Dp,
    val space8: Dp,
    val spacing2xl: Dp,
    val spacing3xl: Dp,
    val spacingLg: Dp,
    val spacingMd: Dp,
    val spacingSm: Dp,
    val spacingXl: Dp,
    val spacingXs: Dp,
    val touchHudPrimary: Dp,
    val touchHudSecondary: Dp,
    val touchMin: Dp,
) {
    companion object {
        val Standard = TvMetricTokens(
            cartographyBuildingMaxHeightM = 54.0f,
            cartographyCloudAmphitheaterInsetMacroM = 68.0f,
            cartographyCloudAmphitheaterInsetUpperM = 96.0f,
            cartographyCloudCanopySaturationH = 0.78f,
            cartographyCloudClearingSoftness = 0.3f,
            cartographyCloudClearingThreshold = 0.34f,
            cartographyCloudCollar3dOpacityRatio = 0.25f,
            cartographyCloudCoverageBias = 0.022f,
            cartographyCloudCrownHeightThreshold = 0.74f,
            cartographyCloudCrownOpacity = 0.9f,
            cartographyCloudDeckBaseHeightM = 58.0f,
            cartographyCloudDeckThicknessM = 24.0f,
            cartographyCloudLightingGain = 1.12f,
            cartographyCloudParallaxLayers = 3,
            cartographyCloudPuffContrast = 1.08f,
            cartographyCloudPuffRadiusScale = 1.03f,
            cartographyCloudShadowOffsetCells = 3.5f,
            cartographyCloudShadowOpacityScale = 1.35f,
            cartographyCloudTroughAlphaFloor = 0.22f,
            cartographyCloudUnderbellyStrength = 1.12f,
            cartographyFrontierMiterLimit = 2.05f,
            cartographyFrontierWidthSunlightZ10 = 1.35.dp,
            cartographyFrontierWidthSunlightZ17 = 1.75.dp,
            cartographyFrontierWidthZ10 = 0.7.dp,
            cartographyFrontierWidthZ12 = 0.9.dp,
            cartographyFrontierWidthZ14 = 1.1.dp,
            cartographyFrontierWidthZ15 = 1.25.dp,
            cartographyFrontierWidthZ17 = 1.4.dp,
            cartographyHexFacetMinZoom = 13.5f,
            cartographyHexFacetOpacity = 0.075f,
            cartographyHexFacetWidthMax = 0.5.dp,
            cartographyHexFacetWidthMin = 0.38.dp,
            cartographyRouteXrayOpacity = 0.38f,
            radiusBadgeSm = 8.0.dp,
            radiusButtonLg = 16.0.dp,
            radiusButtonMd = 12.0.dp,
            radiusCard = 22.0.dp,
            radiusChip = 12.0.dp,
            radiusDock = 28.0.dp,
            radiusDockPill = 24.0.dp,
            radiusInnerCard = 16.0.dp,
            radiusLg = 16.0.dp,
            radiusMd = 12.0.dp,
            radiusPill = 999.0.dp,
            radiusSheet = 32.0.dp,
            radiusSm = 8.0.dp,
            radiusXl = 24.0.dp,
            safeAreaBottom = 34.0.dp,
            safeAreaSide = 20.0.dp,
            safeAreaTop = 59.0.dp,
            space1 = 4.0.dp,
            space2 = 8.0.dp,
            space3 = 12.0.dp,
            space4 = 16.0.dp,
            space5 = 20.0.dp,
            space6 = 24.0.dp,
            space8 = 32.0.dp,
            spacing2xl = 24.0.dp,
            spacing3xl = 32.0.dp,
            spacingLg = 16.0.dp,
            spacingMd = 12.0.dp,
            spacingSm = 8.0.dp,
            spacingXl = 20.0.dp,
            spacingXs = 4.0.dp,
            touchHudPrimary = 64.0.dp,
            touchHudSecondary = 52.0.dp,
            touchMin = 44.0.dp,
        )
    }
}

@Immutable
data class TvTextStyleSpec(
    val figmaStyle: String,
    val fontFamilyName: String,
    val textStyle: TextStyle,
    val uppercase: Boolean,
    val hudDynamicTypeMaxScale: Float?,
) {
    /**
     * Returns a [TextStyle] enforcing [hudDynamicTypeMaxScale] when system `fontScale`
     * exceeds the token cap, preventing handlebar HUD numerals from clipping.
     */
    fun resolvedForFontScale(currentFontScale: Float): TextStyle {
        val maxScale = hudDynamicTypeMaxScale ?: return textStyle
        if (currentFontScale <= maxScale || currentFontScale <= 0f) return textStyle
        val compensation = maxScale / currentFontScale
        return textStyle.copy(
            fontSize = textStyle.fontSize * compensation,
            lineHeight = textStyle.lineHeight * compensation,
        )
    }
}

private val TvDefaultPlatformTextStyle = PlatformTextStyle(includeFontPadding = false)
private val TvDefaultLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

@Immutable
data class TvTypographyTokens(
    val fontFamilyDisplay: String,
    val fontFamilyMono: String,
    val fontFamilyUi: String,
    val fontSizeBody: Float,
    val fontSizeCapsule: Float,
    val fontSizeH1: Float,
    val fontSizeH2: Float,
    val fontSizeHero: Float,
    val fontSizeHudManeuver: Float,
    val fontSizeHudSpeed: Float,
    val fontSizeMetricMd: Float,
    val fontSizeMetricXl: Float,
    val displayHero: TvTextStyleSpec,
    val displayHudManeuver: TvTextStyleSpec,
    val monoMetricXl: TvTextStyleSpec,
    val monoMetricMd: TvTextStyleSpec,
    val monoLabel: TvTextStyleSpec,
    val monoCapsule: TvTextStyleSpec,
    val headingH1: TvTextStyleSpec,
    val headingH2: TvTextStyleSpec,
    val bodyMedium: TvTextStyleSpec,
    val bodyRegular: TvTextStyleSpec,
    val bodyCaption: TvTextStyleSpec,
    val displayHudSpeed: TvTextStyleSpec,
    val hudSpeedHero: TvTextStyleSpec,
    val hudManeuverDistance: TvTextStyleSpec,
    val titleLarge: TvTextStyleSpec,
    val titleScreen: TvTextStyleSpec,
    val sectionTitle: TvTextStyleSpec,
    val bodyPrimary: TvTextStyleSpec,
    val buttonLabel: TvTextStyleSpec,
    val bodySecondary: TvTextStyleSpec,
    val metricLarge: TvTextStyleSpec,
    val metricInline: TvTextStyleSpec,
    val captionMetric: TvTextStyleSpec,
) {
    companion object {
        fun create(fontFamilies: TvFontFamilies = TvFontFamilies.DeviceDefaults): TvTypographyTokens =
            TvTypographyTokens(
                fontFamilyDisplay = "Oswald",
                fontFamilyMono = "JetBrains Mono",
                fontFamilyUi = "Inter",
                fontSizeBody = 14.0f,
                fontSizeCapsule = 11.0f,
                fontSizeH1 = 22.0f,
                fontSizeH2 = 17.0f,
                fontSizeHero = 42.0f,
                fontSizeHudManeuver = 36.0f,
                fontSizeHudSpeed = 58.0f,
                fontSizeMetricMd = 20.0f,
                fontSizeMetricXl = 30.0f,
                displayHero = TvTextStyleSpec(
                    figmaStyle = "Display/Hero",
                    fontFamilyName = "Oswald",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.display,
                        fontWeight = FontWeight.Bold,
                        fontSize = 42.0.sp,
                        lineHeight = 44.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = "tnum",
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = true,
                    hudDynamicTypeMaxScale = 1.35f,
                ),
                displayHudManeuver = TvTextStyleSpec(
                    figmaStyle = "Display/HUDManeuver",
                    fontFamilyName = "Oswald",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.display,
                        fontWeight = FontWeight.Bold,
                        fontSize = 36.0.sp,
                        lineHeight = 38.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = "tnum",
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = true,
                    hudDynamicTypeMaxScale = 1.30f,
                ),
                monoMetricXl = TvTextStyleSpec(
                    figmaStyle = "Mono/MetricXL",
                    fontFamilyName = "JetBrains Mono",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.mono,
                        fontWeight = FontWeight.Bold,
                        fontSize = 30.0.sp,
                        lineHeight = 34.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = "tnum, zero",
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = 1.35f,
                ),
                monoMetricMd = TvTextStyleSpec(
                    figmaStyle = "Mono/MetricMD",
                    fontFamilyName = "JetBrains Mono",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.mono,
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.0.sp,
                        lineHeight = 24.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = "tnum, zero",
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = 1.40f,
                ),
                monoLabel = TvTextStyleSpec(
                    figmaStyle = "Mono/Label",
                    fontFamilyName = "JetBrains Mono",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.mono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.0.sp,
                        lineHeight = 16.0.sp,
                        letterSpacing = 0.6.sp,
                        fontFeatureSettings = "tnum, zero",
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = true,
                    hudDynamicTypeMaxScale = null,
                ),
                monoCapsule = TvTextStyleSpec(
                    figmaStyle = "Mono/Capsule",
                    fontFamilyName = "JetBrains Mono",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.mono,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.0.sp,
                        lineHeight = 14.0.sp,
                        letterSpacing = 1.1.sp,
                        fontFeatureSettings = "tnum, zero",
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = true,
                    hudDynamicTypeMaxScale = null,
                ),
                headingH1 = TvTextStyleSpec(
                    figmaStyle = "Heading/H1",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.0.sp,
                        lineHeight = 28.0.sp,
                        letterSpacing = -0.2.sp,
                        fontFeatureSettings = null,
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
                headingH2 = TvTextStyleSpec(
                    figmaStyle = "Heading/H2",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.0.sp,
                        lineHeight = 22.0.sp,
                        letterSpacing = -0.1.sp,
                        fontFeatureSettings = null,
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
                bodyMedium = TvTextStyleSpec(
                    figmaStyle = "Body/Medium",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.0.sp,
                        lineHeight = 20.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = null,
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
                bodyRegular = TvTextStyleSpec(
                    figmaStyle = "Body/Regular",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.Normal,
                        fontSize = 14.0.sp,
                        lineHeight = 20.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = null,
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
                bodyCaption = TvTextStyleSpec(
                    figmaStyle = "Body/Caption",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.Normal,
                        fontSize = 12.0.sp,
                        lineHeight = 16.0.sp,
                        letterSpacing = 0.1.sp,
                        fontFeatureSettings = null,
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
                displayHudSpeed = TvTextStyleSpec(
                    figmaStyle = "Display/HUDSpeed",
                    fontFamilyName = "Oswald",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.display,
                        fontWeight = FontWeight.Bold,
                        fontSize = 58.0.sp,
                        lineHeight = 60.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = "tnum",
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = true,
                    hudDynamicTypeMaxScale = 1.25f,
                ),
                hudSpeedHero = TvTextStyleSpec(
                    figmaStyle = "HUD/SpeedHero",
                    fontFamilyName = "Oswald",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.display,
                        fontWeight = FontWeight.Bold,
                        fontSize = 64.0.sp,
                        lineHeight = 68.0.sp,
                        letterSpacing = -0.5.sp,
                        fontFeatureSettings = "tnum",
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = 1.25f,
                ),
                hudManeuverDistance = TvTextStyleSpec(
                    figmaStyle = "HUD/ManeuverDistance",
                    fontFamilyName = "Oswald",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.display,
                        fontWeight = FontWeight.Bold,
                        fontSize = 30.0.sp,
                        lineHeight = 34.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = "tnum",
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = 1.30f,
                ),
                titleLarge = TvTextStyleSpec(
                    figmaStyle = "Title/Large",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.Bold,
                        fontSize = 32.0.sp,
                        lineHeight = 38.0.sp,
                        letterSpacing = -0.4.sp,
                        fontFeatureSettings = null,
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
                titleScreen = TvTextStyleSpec(
                    figmaStyle = "Title/Screen",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.0.sp,
                        lineHeight = 28.0.sp,
                        letterSpacing = -0.2.sp,
                        fontFeatureSettings = null,
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
                sectionTitle = TvTextStyleSpec(
                    figmaStyle = "Title/Section",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.0.sp,
                        lineHeight = 22.0.sp,
                        letterSpacing = -0.1.sp,
                        fontFeatureSettings = null,
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
                bodyPrimary = TvTextStyleSpec(
                    figmaStyle = "Body/Primary",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.Normal,
                        fontSize = 16.0.sp,
                        lineHeight = 22.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = null,
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
                buttonLabel = TvTextStyleSpec(
                    figmaStyle = "Body/Button",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.0.sp,
                        lineHeight = 20.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = null,
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
                bodySecondary = TvTextStyleSpec(
                    figmaStyle = "Body/Secondary",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.Normal,
                        fontSize = 14.0.sp,
                        lineHeight = 20.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = null,
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
                metricLarge = TvTextStyleSpec(
                    figmaStyle = "Metric/Large",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.Bold,
                        fontSize = 28.0.sp,
                        lineHeight = 32.0.sp,
                        letterSpacing = -0.3.sp,
                        fontFeatureSettings = "tnum",
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = 1.35f,
                ),
                metricInline = TvTextStyleSpec(
                    figmaStyle = "Metric/Inline",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.0.sp,
                        lineHeight = 20.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = "tnum",
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
                captionMetric = TvTextStyleSpec(
                    figmaStyle = "Caption/Metric",
                    fontFamilyName = "Inter",
                    textStyle = TextStyle(
                        fontFamily = fontFamilies.ui,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.0.sp,
                        lineHeight = 16.0.sp,
                        letterSpacing = 0.0.sp,
                        fontFeatureSettings = "tnum",
                        platformStyle = TvDefaultPlatformTextStyle,
                        lineHeightStyle = TvDefaultLineHeightStyle,
                    ),
                    uppercase = false,
                    hudDynamicTypeMaxScale = null,
                ),
            )

        val Standard: TvTypographyTokens = create(TvFontFamilies.DeviceDefaults)
    }
}

@Immutable
data class TvElevationSpec(
    val figmaStyle: String,
    val elevation: Dp,
    val shadowOpacity: Float,
    val sunlightBorderWidth: Dp,
)

@Immutable
data class TvElevationTokens(
    val dock: TvElevationSpec,
    val floatingControl: TvElevationSpec,
    val cardSubtle: TvElevationSpec,
)

@Immutable
class TvMapFogTokens internal constructor(
    private val packedColors: LongArray,
    private val hexStrings: Array<String>,
    private val alphas: FloatArray,
    private val scalars: FloatArray,
    val routeSolid: Boolean = true,
    val cloudParallaxLayers: Int = 3,
) {
    val fog: Color get() = Color(packedColors[0].toULong())
    val fogHex: String get() = hexStrings[0]
    val fogHexRgb: String get() = hexStrings[1]
    val fogAlpha: Float get() = alphas[0]
    val fogCloudMacro: Color get() = Color(packedColors[1].toULong())
    val fogCloudMacroHex: String get() = hexStrings[2]
    val fogCloudMacroAlpha: Float get() = alphas[1]
    val fogCloudWisp: Color get() = Color(packedColors[2].toULong())
    val fogCloudWispHex: String get() = hexStrings[3]
    val fogCloudWispAlpha: Float get() = alphas[2]
    val fogCloudRim: Color get() = Color(packedColors[3].toULong())
    val fogCloudRimHex: String get() = hexStrings[4]
    val fogCloudRimAlpha: Float get() = alphas[3]
    val fogCloudSunlitCrest: Color get() = Color(packedColors[4].toULong())
    val fogCloudSunlitCrestHex: String get() = hexStrings[5]
    val fogCloudSunlitCrestAlpha: Float get() = alphas[4]
    val fogCloudMidtoneBody: Color get() = Color(packedColors[5].toULong())
    val fogCloudMidtoneBodyHex: String get() = hexStrings[6]
    val fogCloudMidtoneBodyAlpha: Float get() = alphas[5]
    val fogCloudShadedUnderbelly: Color get() = Color(packedColors[6].toULong())
    val fogCloudShadedUnderbellyHex: String get() = hexStrings[7]
    val fogCloudShadedUnderbellyAlpha: Float get() = alphas[6]
    val fogFrontierBloom: Color get() = Color(packedColors[7].toULong())
    val fogFrontierBloomHex: String get() = hexStrings[8]
    val fogFrontierBloomAlpha: Float get() = alphas[7]
    val privacyZone: Color get() = Color(packedColors[8].toULong())
    val privacyZoneHex: String get() = hexStrings[9]
    val privacyZoneAlpha: Float get() = alphas[8]
    val routeHighlight: Color get() = Color(packedColors[9].toULong())
    val corridorStroke: Color get() = Color(packedColors[10].toULong())
    val ground: Color get() = Color(packedColors[11].toULong())
    val groundHex: String get() = hexStrings[10]
    val landuseResidential: Color get() = Color(packedColors[12].toULong())
    val landuseResidentialHex: String get() = hexStrings[11]
    val landuseIndustrial: Color get() = Color(packedColors[13].toULong())
    val landuseIndustrialHex: String get() = hexStrings[12]
    val forest: Color get() = Color(packedColors[14].toULong())
    val forestHex: String get() = hexStrings[13]
    val forestOutline: Color get() = Color(packedColors[15].toULong())
    val forestOutlineHex: String get() = hexStrings[14]
    val forestOutlineAlpha: Float get() = alphas[9]
    val park: Color get() = Color(packedColors[16].toULong())
    val parkHex: String get() = hexStrings[15]
    val grass: Color get() = Color(packedColors[17].toULong())
    val grassHex: String get() = hexStrings[16]
    val sand: Color get() = Color(packedColors[18].toULong())
    val sandHex: String get() = hexStrings[17]
    val water: Color get() = Color(packedColors[19].toULong())
    val waterHex: String get() = hexStrings[18]
    val waterStroke: Color get() = Color(packedColors[20].toULong())
    val waterStrokeHex: String get() = hexStrings[19]
    val waterShallowRim: Color get() = Color(packedColors[21].toULong())
    val waterShallowRimHex: String get() = hexStrings[20]
    val waterShallowRimAlpha: Float get() = alphas[10]
    val waterDepthShadow: Color get() = Color(packedColors[22].toULong())
    val waterDepthShadowHex: String get() = hexStrings[21]
    val waterDepthShadowAlpha: Float get() = alphas[11]
    val building: Color get() = Color(packedColors[23].toULong())
    val buildingHex: String get() = hexStrings[22]
    val buildingLow: Color get() = Color(packedColors[24].toULong())
    val buildingLowHex: String get() = hexStrings[23]
    val buildingMid: Color get() = Color(packedColors[25].toULong())
    val buildingMidHex: String get() = hexStrings[24]
    val buildingHigh: Color get() = Color(packedColors[26].toULong())
    val buildingHighHex: String get() = hexStrings[25]
    val buildingShadow: Color get() = Color(packedColors[27].toULong())
    val buildingShadowHex: String get() = hexStrings[26]
    val buildingShadowAlpha: Float get() = alphas[12]
    val buildingOutline: Color get() = Color(packedColors[28].toULong())
    val buildingOutlineHex: String get() = hexStrings[27]
    val buildingOutlineAlpha: Float get() = alphas[13]
    val roadMotorway: Color get() = Color(packedColors[29].toULong())
    val roadMotorwayHex: String get() = hexStrings[28]
    val roadMotorwayCasing: Color get() = Color(packedColors[30].toULong())
    val roadMotorwayCasingHex: String get() = hexStrings[29]
    val roadPrimary: Color get() = Color(packedColors[31].toULong())
    val roadPrimaryHex: String get() = hexStrings[30]
    val roadPrimaryCasing: Color get() = Color(packedColors[32].toULong())
    val roadPrimaryCasingHex: String get() = hexStrings[31]
    val roadFill: Color get() = Color(packedColors[33].toULong())
    val roadFillHex: String get() = hexStrings[32]
    val roadCasing: Color get() = Color(packedColors[34].toULong())
    val roadCasingHex: String get() = hexStrings[33]
    val roadMinor: Color get() = Color(packedColors[35].toULong())
    val roadMinorHex: String get() = hexStrings[34]
    val roadMinorCasing: Color get() = Color(packedColors[36].toULong())
    val roadMinorCasingHex: String get() = hexStrings[35]
    val roadService: Color get() = Color(packedColors[37].toULong())
    val roadServiceHex: String get() = hexStrings[36]
    val roadServiceAlpha: Float get() = alphas[14]
    val path: Color get() = Color(packedColors[38].toULong())
    val pathHex: String get() = hexStrings[37]
    val cycleway: Color get() = Color(packedColors[39].toULong())
    val cyclewayHex: String get() = hexStrings[38]
    val cyclewayAlpha: Float get() = alphas[15]
    val rail: Color get() = Color(packedColors[40].toULong())
    val railHex: String get() = hexStrings[39]
    val bridgeCasing: Color get() = Color(packedColors[41].toULong())
    val bridgeCasingHex: String get() = hexStrings[40]
    val bridgeShadow: Color get() = Color(packedColors[42].toULong())
    val bridgeShadowHex: String get() = hexStrings[41]
    val bridgeShadowAlpha: Float get() = alphas[16]
    val lightSun: Color get() = Color(packedColors[43].toULong())
    val lightSunHex: String get() = hexStrings[42]
    val reliefTerrace: Color get() = Color(packedColors[44].toULong())
    val reliefTerraceHex: String get() = hexStrings[43]
    val reliefTerraceAlpha: Float get() = alphas[17]
    val skyHorizonTop: Color get() = Color(packedColors[45].toULong())
    val skyHorizonTopHex: String get() = hexStrings[44]
    val skyHorizonTopAlpha: Float get() = alphas[18]
    val contour: Color get() = Color(packedColors[46].toULong())
    val contourHexRgb: String get() = hexStrings[45]
    val contourAlpha: Float get() = alphas[19]
    val labelPrimary: Color get() = Color(packedColors[47].toULong())
    val labelPrimaryHex: String get() = hexStrings[46]
    val labelSecondary: Color get() = Color(packedColors[48].toULong())
    val labelSecondaryHex: String get() = hexStrings[47]
    val labelHalo: Color get() = Color(packedColors[49].toULong())
    val labelHaloHex: String get() = hexStrings[48]
    val labelHaloAlpha: Float get() = alphas[20]
    val labelWater: Color get() = Color(packedColors[50].toULong())
    val labelWaterHex: String get() = hexStrings[49]
    val labelPark: Color get() = Color(packedColors[51].toULong())
    val labelParkHex: String get() = hexStrings[50]
    val labelTransit: Color get() = Color(packedColors[52].toULong())
    val labelTransitHex: String get() = hexStrings[51]
    val frontierStroke: Color get() = Color(packedColors[53].toULong())
    val frontierStrokeHex: String get() = hexStrings[52]
    val frontierStrokeAlpha: Float get() = alphas[21]
    val frontierHalo: Color get() = Color(packedColors[54].toULong())
    val frontierHaloHex: String get() = hexStrings[53]
    val frontierHaloAlpha: Float get() = alphas[22]
    val reliefShadow: Color get() = Color(packedColors[55].toULong())
    val reliefShadowHex: String get() = hexStrings[54]
    val reliefShadowAlpha: Float get() = alphas[23]
    val reliefHighlight: Color get() = Color(packedColors[56].toULong())
    val reliefHighlightHex: String get() = hexStrings[55]
    val reliefHighlightAlpha: Float get() = alphas[24]
    val reliefTintHigh: Color get() = Color(packedColors[57].toULong())
    val reliefTintHighHex: String get() = hexStrings[56]
    val reliefTintHighAlpha: Float get() = alphas[25]
    val track: Color get() = Color(packedColors[58].toULong())
    val trackHex: String get() = hexStrings[57]
    val plannedRoute: Color get() = Color(packedColors[59].toULong())
    val plannedRouteHex: String get() = hexStrings[58]
    val routeCasing: Color get() = Color(packedColors[60].toULong())
    val routeCasingHex: String get() = hexStrings[59]
    val routeCasingAlpha: Float get() = alphas[26]
    val routeAlt: Color get() = Color(packedColors[61].toULong())
    val routeAltHex: String get() = hexStrings[60]
    val routeAltAlpha: Float get() = alphas[27]
    val pinFill: Color get() = Color(packedColors[62].toULong())
    val pinFillHex: String get() = hexStrings[61]
    val pinInk: Color get() = Color(packedColors[63].toULong())
    val pinInkHex: String get() = hexStrings[62]
    val pinBorder: Color get() = Color(packedColors[64].toULong())
    val pinBorderHex: String get() = hexStrings[63]
    val hexInteriorOpacity: Float get() = scalars[0]
    val routeWidth: Float get() = scalars[1]
    val routeCasingWidth: Float get() = scalars[2]
    val frontierWidthZ10: Float get() = scalars[3]
    val frontierWidthZ12: Float get() = scalars[4]
    val frontierWidthZ14: Float get() = scalars[5]
    val frontierWidthZ15: Float get() = scalars[6]
    val frontierWidthZ17: Float get() = scalars[7]
    val hexFacetWidthMin: Float get() = scalars[8]
    val hexFacetWidthMax: Float get() = scalars[9]
    val hexFacetMinZoom: Float get() = scalars[10]
    val hexFacetOpacity: Float get() = scalars[11]
    val frontierMiterLimit: Float get() = scalars[12]
    val cloudClearingThreshold: Float get() = scalars[13]
    val cloudClearingSoftness: Float get() = scalars[14]
    val cloudCoverageBias: Float get() = scalars[15]
    val cloudTroughAlphaFloor: Float get() = scalars[16]
    val cloudPuffRadiusScale: Float get() = scalars[17]
    val cloudCanopySaturationH: Float get() = scalars[18]
    val cloudPuffContrast: Float get() = scalars[19]
    val cloudUnderbellyStrength: Float get() = scalars[20]
    val cloudLightingGain: Float get() = scalars[21]
    val cloudShadowOpacityScale: Float get() = scalars[22]
    val cloudShadowOffsetCells: Float get() = scalars[23]
    val cloudCrownHeightThreshold: Float get() = scalars[24]
    val cloudDeckBaseHeightM: Float get() = scalars[25]
    val cloudDeckThicknessM: Float get() = scalars[26]
    val buildingMaxHeightM: Float get() = scalars[27]
    val cloudAmphitheaterInsetMacroM: Float get() = scalars[28]
    val cloudAmphitheaterInsetUpperM: Float get() = scalars[29]
    val cloudCollar3dOpacityRatio: Float get() = scalars[30]
    val cloudCrownOpacity: Float get() = scalars[31]
    val routeXrayOpacity: Float get() = scalars[32]

    // TraVerse 3.0 canonical Cartography 3.0 aliases
    val land: Color get() = ground
    val landHex: String get() = groundHex
    val roadMajor: Color get() = roadFill
    val roadMajorHex: String get() = roadFillHex
    val fogFill: Color get() = fog
    val fogFrontier: Color get() = frontierStroke
    val fogGlow: Color get() = frontierHalo
    val reliefContour: Color get() = contour
    val routePrimary: Color get() = plannedRoute

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is TvMapFogTokens &&
                packedColors.contentEquals(other.packedColors) &&
                hexStrings.contentEquals(other.hexStrings) &&
                alphas.contentEquals(other.alphas) &&
                scalars.contentEquals(other.scalars) &&
                routeSolid == other.routeSolid &&
                cloudParallaxLayers == other.cloudParallaxLayers
        )

    override fun hashCode(): Int {
        var result = packedColors.contentHashCode()
        result = 31 * result + hexStrings.contentHashCode()
        result = 31 * result + alphas.contentHashCode()
        result = 31 * result + scalars.contentHashCode()
        result = 31 * result + routeSolid.hashCode()
        result = 31 * result + cloudParallaxLayers
        return result
    }
}

@Immutable
data class TvTheme(
    val mode: TvThemeMode,
    val colors: TvColorTokens,
    val metrics: TvMetricTokens,
    val typography: TvTypographyTokens,
    val elevation: TvElevationTokens,
    val mapFog: TvMapFogTokens,
    val preset: TvVisualPreset = if (mode == TvThemeMode.AtlasDark) TvVisualPreset.OBSIDIAN else TvVisualPreset.ALABASTER,
    val isDarkAppearance: Boolean = mode == TvThemeMode.AtlasDark,
) {
    val isOpaqueSurfaceRequired: Boolean get() = mode.requiresOpaqueSurfaces

    companion object {
        const val FIGMA_FILE_ID: String = "qUk9Mi2T6aDBg2O11pd6We"
        const val FIGMA_CHANGELOG_REV: String = "rev-009"
        const val TOTAL_VARIABLE_COUNT: Int = 298

        val AtlasLight = TvTheme(
            mode = TvThemeMode.AtlasLight,
            colors = TvColorTokens(
                longArrayOf(
                    Color(0xFFEBF0F5L).value.toLong(), // surfaceAtlasCard
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceAtlasDock
                    Color(0xFFF5F7FAL).value.toLong(), // surfaceBase
                    Color(0xFFF5F7FAL).value.toLong(), // surfaceCanvas
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceCard
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceDock
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceElevated
                    Color(0xC7FFFFFFL).value.toLong(), // surfaceGlass
                    Color(0x170D1117L).value.toLong(), // surfaceGlassBorder
                    Color(0xEBFFFFFFL).value.toLong(), // surfaceGlassSpecular
                    Color(0x170D1117L).value.toLong(), // surfaceGlassStroke
                    Color(0xFFF5F7FAL).value.toLong(), // surfaceHudBase
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceHudCard
                    Color(0xFF0D1117L).value.toLong(), // surfaceInversePill
                    Color(0xFFFFFFFFL).value.toLong(), // surfacePrimary
                    Color(0x5C0D1117L).value.toLong(), // surfaceScrim
                    Color(0xFFEBF0F5L).value.toLong(), // surfaceSunken
                    Color(0x120D1117L).value.toLong(), // borderAtlasSubtle
                    Color(0x290D1117L).value.toLong(), // borderControl
                    Color(0xFF0052E6L).value.toLong(), // borderFocus
                    Color(0x120D1117L).value.toLong(), // borderSeparator
                    Color(0x290D1117L).value.toLong(), // borderStrong
                    Color(0x120D1117L).value.toLong(), // borderSubtle
                    Color(0xFF98A2B3L).value.toLong(), // inkDisabled
                    Color(0xFFFFFFFFL).value.toLong(), // inkInverse
                    Color(0xFF636D7EL).value.toLong(), // inkMuted
                    Color(0xFFFFFFFFL).value.toLong(), // inkOnAccent
                    Color(0xFF0D1117L).value.toLong(), // inkPrimary
                    Color(0xFF475467L).value.toLong(), // inkSecondary
                    Color(0xFF636D7EL).value.toLong(), // inkTertiary
                    Color(0xFFB25E09L).value.toLong(), // accentAmber
                    Color(0xFFB25E09L).value.toLong(), // accentAmberBorder
                    Color(0xFF0D1117L).value.toLong(), // accentAmberInk
                    Color(0xFFFCEEE7L).value.toLong(), // accentAmberTint
                    Color(0xFFE6EFFCL).value.toLong(), // accentCobaltTint
                    Color(0xFF0052E6L).value.toLong(), // accentCorridor
                    Color(0xDBD9531EL).value.toLong(), // accentFogFrontier
                    Color(0x33E05A22L).value.toLong(), // accentFogGlow
                    Color(0xFF0052E6L).value.toLong(), // accentPrimary
                    Color(0xFF003DB8L).value.toLong(), // accentPrimaryPressed
                    Color(0x1C0052E6L).value.toLong(), // accentPrimarySoft
                    Color(0x1C0052E6L).value.toLong(), // accentPrimaryTint
                    Color(0xFF0E7A55L).value.toLong(), // accentRecordGreen
                    Color(0xFFE5F3EEL).value.toLong(), // accentRecordGreenTint
                    Color(0xB864748BL).value.toLong(), // accentRouteAlt
                    Color(0xF2FFFFFFL).value.toLong(), // accentRouteCasing
                    Color(0xFF0052E6L).value.toLong(), // accentRoutePrimary
                    Color(0xFFC94612L).value.toLong(), // accentSecondary
                    Color(0x1FC94612L).value.toLong(), // accentSecondarySoft
                    Color(0xFFC81E32L).value.toLong(), // accentTimerRed
                    Color(0xFFFBE8EBL).value.toLong(), // accentTimerRedTint
                    Color(0xFFC81E32L).value.toLong(), // statusDanger
                    Color(0x1FC81E32L).value.toLong(), // statusDangerSoft
                    Color(0xFF0E7A55L).value.toLong(), // statusOk
                    Color(0x1F0E7A55L).value.toLong(), // statusOkSoft
                    Color(0xFFB25E09L).value.toLong(), // statusWarn
                    Color(0x21B25E09L).value.toLong(), // statusWarnSoft
                    Color(0xFFC81E32L).value.toLong(), // hudClimbHigh
                    Color(0xFF0E7A55L).value.toLong(), // hudClimbLow
                    Color(0xFFB25E09L).value.toLong(), // hudClimbMed
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverArrow
                    Color(0xFF0052E6L).value.toLong(), // hudManeuverBg
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverInk
                    Color(0xFFC94612L).value.toLong(), // hudMetricAccent
                    Color(0xFFC81E32L).value.toLong(), // hudTimerAccent
                    Color(0xFFC81E32L).value.toLong(), // hudTimerRed
                    Color(0xFF0E7A55L).value.toLong(), // wearOk
                    Color(0x1F0E7A55L).value.toLong(), // wearOkTint
                    Color(0xFFC81E32L).value.toLong(), // wearOverdue
                    Color(0x1FC81E32L).value.toLong(), // wearOverdueTint
                    Color(0xFFB25E09L).value.toLong(), // wearSoon
                    Color(0x21B25E09L).value.toLong(), // wearSoonTint
                    Color(0xFFB4BFCEL).value.toLong(), // mapBridgeCasing
                    Color(0x24000000L).value.toLong(), // mapBridgeShadow
                    Color(0xFFE2DDD3L).value.toLong(), // mapBuilding
                    Color(0xFFF1EEE8L).value.toLong(), // mapBuildingHigh
                    Color(0xFFEAE5DAL).value.toLong(), // mapBuildingLow
                    Color(0xFFE2DDD3L).value.toLong(), // mapBuildingMid
                    Color(0xFFCFC9BCL).value.toLong(), // mapBuildingOutline
                    Color(0x171A2230L).value.toLong(), // mapBuildingShadow
                    Color(0xFF7C5A3CL).value.toLong(), // mapContour
                    Color(0xFF0052E6L).value.toLong(), // mapCorridorStroke
                    Color(0xE60E7A55L).value.toLong(), // mapCycleway
                    Color(0x38D8E4F4L).value.toLong(), // mapFog
                    Color(0xF5FFFFFFL).value.toLong(), // mapFogCloudMacro
                    Color(0xFFEEF4FCL).value.toLong(), // mapFogCloudMidtoneBody
                    Color(0x57FFFFFFL).value.toLong(), // mapFogCloudRim
                    Color(0xFFC2D3E8L).value.toLong(), // mapFogCloudShadedUnderbelly
                    Color(0xFFFFFFFFL).value.toLong(), // mapFogCloudSunlitCrest
                    Color(0xB8F4F8FDL).value.toLong(), // mapFogCloudWisp
                    Color(0x38D8E4F4L).value.toLong(), // mapFogFill
                    Color(0xDBD9531EL).value.toLong(), // mapFogFrontier
                    Color(0x24E05A22L).value.toLong(), // mapFogFrontierBloom
                    Color(0xFFB8D8BDL).value.toLong(), // mapForest
                    Color(0x389EC4A6L).value.toLong(), // mapForestOutline
                    Color(0x33E05A22L).value.toLong(), // mapFrontierHalo
                    Color(0xDBD9531EL).value.toLong(), // mapFrontierStroke
                    Color(0xFFE2F0DCL).value.toLong(), // mapGrass
                    Color(0xFFF5F3EEL).value.toLong(), // mapGround
                    Color(0xEBF5F7FAL).value.toLong(), // mapLabelHalo
                    Color(0xFF0E6647L).value.toLong(), // mapLabelPark
                    Color(0xFF161E29L).value.toLong(), // mapLabelPrimary
                    Color(0xFF4B586BL).value.toLong(), // mapLabelSecondary
                    Color(0xFF3E4C60L).value.toLong(), // mapLabelTransit
                    Color(0xFF164E7AL).value.toLong(), // mapLabelWater
                    Color(0xFFF5F3EEL).value.toLong(), // mapLand
                    Color(0xFFE7E5DFL).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFEEEBE4L).value.toLong(), // mapLanduseResidential
                    Color(0xFFFFF9EEL).value.toLong(), // mapLightSun
                    Color(0xFFD1E8D3L).value.toLong(), // mapPark
                    Color(0xFFB8AEA0L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF0052E6L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF0052E6L).value.toLong(), // mapPlannedRoute
                    Color(0x290E7A55L).value.toLong(), // mapPrivacyZone
                    Color(0xFFA8B3C2L).value.toLong(), // mapRail
                    Color(0xFF7C5A3CL).value.toLong(), // mapReliefContour
                    Color(0x42FFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x1F5B6678L).value.toLong(), // mapReliefShadow
                    Color(0xFFE6E1D5L).value.toLong(), // mapReliefTerrace
                    Color(0x1FCBD5E1L).value.toLong(), // mapReliefTintHigh
                    Color(0xFFD5D2C9L).value.toLong(), // mapRoadCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMajor
                    Color(0xFFFAF9F6L).value.toLong(), // mapRoadMinor
                    Color(0xFFE2E7EEL).value.toLong(), // mapRoadMinorCasing
                    Color(0xFFF9E5B7L).value.toLong(), // mapRoadMotorway
                    Color(0xFFD6BC85L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFFFDF6E3L).value.toLong(), // mapRoadPrimary
                    Color(0xFFDDD3BCL).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xBFF3F1ECL).value.toLong(), // mapRoadService
                    Color(0xF2FFFFFFL).value.toLong(), // mapRouteCasing
                    Color(0xFF0052E6L).value.toLong(), // mapRouteHighlight
                    Color(0xFF0052E6L).value.toLong(), // mapRouteStroke
                    Color(0xFFEFECE3L).value.toLong(), // mapSand
                    Color(0xD9EAF0F8L).value.toLong(), // mapSkyHorizonTop
                    Color(0xFF0D1117L).value.toLong(), // mapTrack
                    Color(0xFF0D1117L).value.toLong(), // mapTrackActive
                    Color(0xFFB2D5F0L).value.toLong(), // mapWater
                    Color(0x3D6D9AC2L).value.toLong(), // mapWaterDepthShadow
                    Color(0x7AD4EAFBL).value.toLong(), // mapWaterShallowRim
                    Color(0xFF7BA8CEL).value.toLong(), // mapWaterStroke
                ),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.11f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.09f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.05f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                packedColors = longArrayOf(
                    Color(0x38D8E4F4L).value.toLong(), // fog
                    Color(0xF5FFFFFFL).value.toLong(), // fogCloudMacro
                    Color(0xB8F4F8FDL).value.toLong(), // fogCloudWisp
                    Color(0x57FFFFFFL).value.toLong(), // fogCloudRim
                    Color(0xFFFFFFFFL).value.toLong(), // fogCloudSunlitCrest
                    Color(0xFFEEF4FCL).value.toLong(), // fogCloudMidtoneBody
                    Color(0xFFC2D3E8L).value.toLong(), // fogCloudShadedUnderbelly
                    Color(0x24E05A22L).value.toLong(), // fogFrontierBloom
                    Color(0x290E7A55L).value.toLong(), // privacyZone
                    Color(0xFF0052E6L).value.toLong(), // routeHighlight
                    Color(0xFF0052E6L).value.toLong(), // corridorStroke
                    Color(0xFFF5F3EEL).value.toLong(), // ground
                    Color(0xFFEEEBE4L).value.toLong(), // landuseResidential
                    Color(0xFFE7E5DFL).value.toLong(), // landuseIndustrial
                    Color(0xFFB8D8BDL).value.toLong(), // forest
                    Color(0x389EC4A6L).value.toLong(), // forestOutline
                    Color(0xFFD1E8D3L).value.toLong(), // park
                    Color(0xFFE2F0DCL).value.toLong(), // grass
                    Color(0xFFEFECE3L).value.toLong(), // sand
                    Color(0xFFB2D5F0L).value.toLong(), // water
                    Color(0xFF7BA8CEL).value.toLong(), // waterStroke
                    Color(0x7AD4EAFBL).value.toLong(), // waterShallowRim
                    Color(0x3D6D9AC2L).value.toLong(), // waterDepthShadow
                    Color(0xFFE2DDD3L).value.toLong(), // building
                    Color(0xFFEAE5DAL).value.toLong(), // buildingLow
                    Color(0xFFE2DDD3L).value.toLong(), // buildingMid
                    Color(0xFFF1EEE8L).value.toLong(), // buildingHigh
                    Color(0x171A2230L).value.toLong(), // buildingShadow
                    Color(0xFFCFC9BCL).value.toLong(), // buildingOutline
                    Color(0xFFF9E5B7L).value.toLong(), // roadMotorway
                    Color(0xFFD6BC85L).value.toLong(), // roadMotorwayCasing
                    Color(0xFFFDF6E3L).value.toLong(), // roadPrimary
                    Color(0xFFDDD3BCL).value.toLong(), // roadPrimaryCasing
                    Color(0xFFFFFFFFL).value.toLong(), // roadFill
                    Color(0xFFD5D2C9L).value.toLong(), // roadCasing
                    Color(0xFFFAF9F6L).value.toLong(), // roadMinor
                    Color(0xFFE2E7EEL).value.toLong(), // roadMinorCasing
                    Color(0xBFF3F1ECL).value.toLong(), // roadService
                    Color(0xFFB8AEA0L).value.toLong(), // path
                    Color(0xE60E7A55L).value.toLong(), // cycleway
                    Color(0xFFA8B3C2L).value.toLong(), // rail
                    Color(0xFFB4BFCEL).value.toLong(), // bridgeCasing
                    Color(0x24000000L).value.toLong(), // bridgeShadow
                    Color(0xFFFFF9EEL).value.toLong(), // lightSun
                    Color(0xFFE6E1D5L).value.toLong(), // reliefTerrace
                    Color(0xD9EAF0F8L).value.toLong(), // skyHorizonTop
                    Color(0xFF7C5A3CL).value.toLong(), // contour
                    Color(0xFF161E29L).value.toLong(), // labelPrimary
                    Color(0xFF4B586BL).value.toLong(), // labelSecondary
                    Color(0xEBF5F7FAL).value.toLong(), // labelHalo
                    Color(0xFF164E7AL).value.toLong(), // labelWater
                    Color(0xFF0E6647L).value.toLong(), // labelPark
                    Color(0xFF3E4C60L).value.toLong(), // labelTransit
                    Color(0xDBD9531EL).value.toLong(), // frontierStroke
                    Color(0x33E05A22L).value.toLong(), // frontierHalo
                    Color(0x1F5B6678L).value.toLong(), // reliefShadow
                    Color(0x42FFFFFFL).value.toLong(), // reliefHighlight
                    Color(0x1FCBD5E1L).value.toLong(), // reliefTintHigh
                    Color(0xFF0D1117L).value.toLong(), // track
                    Color(0xFF0052E6L).value.toLong(), // plannedRoute
                    Color(0xF2FFFFFFL).value.toLong(), // routeCasing
                    Color(0xB864748BL).value.toLong(), // routeAlt
                    Color(0xFF0052E6L).value.toLong(), // pinFill
                    Color(0xFFFFFFFFL).value.toLong(), // pinInk
                    Color(0xFFFFFFFFL).value.toLong(), // pinBorder
                ),
                hexStrings = arrayOf(
                    "#D8E4F438", // fogHex
                    "#D8E4F4", // fogHexRgb
                    "#FFFFFF", // fogCloudMacro
                    "#F4F8FD", // fogCloudWisp
                    "#FFFFFF", // fogCloudRim
                    "#FFFFFF", // fogCloudSunlitCrest
                    "#EEF4FC", // fogCloudMidtoneBody
                    "#C2D3E8", // fogCloudShadedUnderbelly
                    "#E05A22", // fogFrontierBloom
                    "#0E7A5529", // privacyZoneHex
                    "#F5F3EE", // ground
                    "#EEEBE4", // landuseResidential
                    "#E7E5DF", // landuseIndustrial
                    "#B8D8BD", // forest
                    "#9EC4A6", // forestOutline
                    "#D1E8D3", // park
                    "#E2F0DC", // grass
                    "#EFECE3", // sand
                    "#B2D5F0", // water
                    "#7BA8CE", // waterStroke
                    "#D4EAFB", // waterShallowRim
                    "#6D9AC2", // waterDepthShadow
                    "#E2DDD3", // building
                    "#EAE5DA", // buildingLow
                    "#E2DDD3", // buildingMid
                    "#F1EEE8", // buildingHigh
                    "#1A2230", // buildingShadow
                    "#CFC9BC", // buildingOutline
                    "#F9E5B7", // roadMotorway
                    "#D6BC85", // roadMotorwayCasing
                    "#FDF6E3", // roadPrimary
                    "#DDD3BC", // roadPrimaryCasing
                    "#FFFFFF", // roadFill
                    "#D5D2C9", // roadCasing
                    "#FAF9F6", // roadMinor
                    "#E2E7EE", // roadMinorCasing
                    "#F3F1EC", // roadService
                    "#B8AEA0", // path
                    "#0E7A55", // cycleway
                    "#A8B3C2", // rail
                    "#B4BFCE", // bridgeCasing
                    "#000000", // bridgeShadow
                    "#FFF9EE", // lightSun
                    "#E6E1D5", // reliefTerrace
                    "#EAF0F8", // skyHorizonTop
                    "#7C5A3C", // contour
                    "#161E29", // labelPrimary
                    "#4B586B", // labelSecondary
                    "#F5F7FA", // labelHalo
                    "#164E7A", // labelWater
                    "#0E6647", // labelPark
                    "#3E4C60", // labelTransit
                    "#D9531E", // frontierStroke
                    "#E05A2233", // frontierHaloHex
                    "#5B6678", // reliefShadow
                    "#FFFFFF", // reliefHighlight
                    "#CBD5E1", // reliefTintHigh
                    "#0D1117", // track
                    "#0052E6", // plannedRoute
                    "#FFFFFF", // routeCasing
                    "#64748B", // routeAlt
                    "#0052E6", // pinFill
                    "#FFFFFF", // pinInk
                    "#FFFFFF", // pinBorder
                ),
                alphas = floatArrayOf(
                    0.219608f, // fogAlpha
                    0.960784f, // fogCloudMacroAlpha
                    0.721569f, // fogCloudWispAlpha
                    0.341176f, // fogCloudRimAlpha
                    1.000000f, // fogCloudSunlitCrestAlpha
                    1.000000f, // fogCloudMidtoneBodyAlpha
                    1.000000f, // fogCloudShadedUnderbellyAlpha
                    0.141176f, // fogFrontierBloomAlpha
                    0.160784f, // privacyZoneAlpha
                    0.219608f, // forestOutlineAlpha
                    0.478431f, // waterShallowRimAlpha
                    0.239216f, // waterDepthShadowAlpha
                    0.090196f, // buildingShadowAlpha
                    1.000000f, // buildingOutlineAlpha
                    0.749020f, // roadServiceAlpha
                    0.901961f, // cyclewayAlpha
                    0.141176f, // bridgeShadowAlpha
                    1.000000f, // reliefTerraceAlpha
                    0.850980f, // skyHorizonTopAlpha
                    1.000000f, // contourAlpha
                    0.921569f, // labelHaloAlpha
                    0.858824f, // frontierStrokeAlpha
                    0.200000f, // frontierHaloAlpha
                    0.121569f, // reliefShadowAlpha
                    0.258824f, // reliefHighlightAlpha
                    0.121569f, // reliefTintHighAlpha
                    0.949020f, // routeCasingAlpha
                    0.721569f, // routeAltAlpha
                ),
                scalars = floatArrayOf(
                    0.0f, // hexInteriorOpacity
                    5.5f, // routeWidth
                    10.0f, // routeCasingWidth
                    0.7f, // frontierWidthZ10
                    0.9f, // frontierWidthZ12
                    1.1f, // frontierWidthZ14
                    1.25f, // frontierWidthZ15
                    1.4f, // frontierWidthZ17
                    0.38f, // hexFacetWidthMin
                    0.5f, // hexFacetWidthMax
                    13.5f, // hexFacetMinZoom
                    0.075f, // hexFacetOpacity
                    2.05f, // frontierMiterLimit
                    0.34f, // cloudClearingThreshold
                    0.3f, // cloudClearingSoftness
                    0.022f, // cloudCoverageBias
                    0.22f, // cloudTroughAlphaFloor
                    1.03f, // cloudPuffRadiusScale
                    0.78f, // cloudCanopySaturationH
                    1.08f, // cloudPuffContrast
                    1.12f, // cloudUnderbellyStrength
                    1.12f, // cloudLightingGain
                    1.35f, // cloudShadowOpacityScale
                    3.5f, // cloudShadowOffsetCells
                    0.74f, // cloudCrownHeightThreshold
                    58.0f, // cloudDeckBaseHeightM
                    24.0f, // cloudDeckThicknessM
                    54.0f, // buildingMaxHeightM
                    68.0f, // cloudAmphitheaterInsetMacroM
                    96.0f, // cloudAmphitheaterInsetUpperM
                    0.25f, // cloudCollar3dOpacityRatio
                    0.9f, // cloudCrownOpacity
                    0.38f, // routeXrayOpacity
                ),
                routeSolid = true,
                cloudParallaxLayers = 3,
            ),
            preset = TvVisualPreset.ALABASTER,
            isDarkAppearance = false,
        )

        val AtlasDark = TvTheme(
            mode = TvThemeMode.AtlasDark,
            colors = TvColorTokens(
                longArrayOf(
                    Color(0xFF181E2AL).value.toLong(), // surfaceAtlasCard
                    Color(0xFF11151EL).value.toLong(), // surfaceAtlasDock
                    Color(0xFF090B10L).value.toLong(), // surfaceBase
                    Color(0xFF090B10L).value.toLong(), // surfaceCanvas
                    Color(0xFF11151EL).value.toLong(), // surfaceCard
                    Color(0xFF11151EL).value.toLong(), // surfaceDock
                    Color(0xFF181E2AL).value.toLong(), // surfaceElevated
                    Color(0xC711151EL).value.toLong(), // surfaceGlass
                    Color(0x1CFFFFFFL).value.toLong(), // surfaceGlassBorder
                    Color(0x2EFFFFFFL).value.toLong(), // surfaceGlassSpecular
                    Color(0x1CFFFFFFL).value.toLong(), // surfaceGlassStroke
                    Color(0xFF090B10L).value.toLong(), // surfaceHudBase
                    Color(0xFF11151EL).value.toLong(), // surfaceHudCard
                    Color(0xFFF5F7FAL).value.toLong(), // surfaceInversePill
                    Color(0xFF11151EL).value.toLong(), // surfacePrimary
                    Color(0xA3020408L).value.toLong(), // surfaceScrim
                    Color(0xFF0D1017L).value.toLong(), // surfaceSunken
                    Color(0x12FFFFFFL).value.toLong(), // borderAtlasSubtle
                    Color(0x29FFFFFFL).value.toLong(), // borderControl
                    Color(0xFF4F95FFL).value.toLong(), // borderFocus
                    Color(0x12FFFFFFL).value.toLong(), // borderSeparator
                    Color(0x29FFFFFFL).value.toLong(), // borderStrong
                    Color(0x12FFFFFFL).value.toLong(), // borderSubtle
                    Color(0xFF4E586BL).value.toLong(), // inkDisabled
                    Color(0xFF090B10L).value.toLong(), // inkInverse
                    Color(0xFF8591A6L).value.toLong(), // inkMuted
                    Color(0xFF061021L).value.toLong(), // inkOnAccent
                    Color(0xFFF3F6FAL).value.toLong(), // inkPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // inkSecondary
                    Color(0xFF8591A6L).value.toLong(), // inkTertiary
                    Color(0xFFFBBF24L).value.toLong(), // accentAmber
                    Color(0xFFFBBF24L).value.toLong(), // accentAmberBorder
                    Color(0xFF090B10L).value.toLong(), // accentAmberInk
                    Color(0xFF2D220DL).value.toLong(), // accentAmberTint
                    Color(0xFF101E38L).value.toLong(), // accentCobaltTint
                    Color(0xFF4F95FFL).value.toLong(), // accentCorridor
                    Color(0xE02DD4BFL).value.toLong(), // accentFogFrontier
                    Color(0x3D2DD4BFL).value.toLong(), // accentFogGlow
                    Color(0xFF4F95FFL).value.toLong(), // accentPrimary
                    Color(0xFF3A80EBL).value.toLong(), // accentPrimaryPressed
                    Color(0x264F95FFL).value.toLong(), // accentPrimarySoft
                    Color(0x264F95FFL).value.toLong(), // accentPrimaryTint
                    Color(0xFF34D399L).value.toLong(), // accentRecordGreen
                    Color(0xFF0F2921L).value.toLong(), // accentRecordGreenTint
                    Color(0xBF647896L).value.toLong(), // accentRouteAlt
                    Color(0xF2090B10L).value.toLong(), // accentRouteCasing
                    Color(0xFF5CA0FFL).value.toLong(), // accentRoutePrimary
                    Color(0xFF2DD4BFL).value.toLong(), // accentSecondary
                    Color(0x242DD4BFL).value.toLong(), // accentSecondarySoft
                    Color(0xFFFB7185L).value.toLong(), // accentTimerRed
                    Color(0xFF32151CL).value.toLong(), // accentTimerRedTint
                    Color(0xFFFB7185L).value.toLong(), // statusDanger
                    Color(0x26FB7185L).value.toLong(), // statusDangerSoft
                    Color(0xFF34D399L).value.toLong(), // statusOk
                    Color(0x2434D399L).value.toLong(), // statusOkSoft
                    Color(0xFFFBBF24L).value.toLong(), // statusWarn
                    Color(0x26FBBF24L).value.toLong(), // statusWarnSoft
                    Color(0xFFFB7185L).value.toLong(), // hudClimbHigh
                    Color(0xFF4F95FFL).value.toLong(), // hudClimbLow
                    Color(0xFFFBBF24L).value.toLong(), // hudClimbMed
                    Color(0xFF061021L).value.toLong(), // hudManeuverArrow
                    Color(0xFF4F95FFL).value.toLong(), // hudManeuverBg
                    Color(0xFF061021L).value.toLong(), // hudManeuverInk
                    Color(0xFF2DD4BFL).value.toLong(), // hudMetricAccent
                    Color(0xFFFB7185L).value.toLong(), // hudTimerAccent
                    Color(0xFFFB7185L).value.toLong(), // hudTimerRed
                    Color(0xFF34D399L).value.toLong(), // wearOk
                    Color(0x2434D399L).value.toLong(), // wearOkTint
                    Color(0xFFFB7185L).value.toLong(), // wearOverdue
                    Color(0x26FB7185L).value.toLong(), // wearOverdueTint
                    Color(0xFFFBBF24L).value.toLong(), // wearSoon
                    Color(0x26FBBF24L).value.toLong(), // wearSoonTint
                    Color(0xFF06080EL).value.toLong(), // mapBridgeCasing
                    Color(0x52000000L).value.toLong(), // mapBridgeShadow
                    Color(0xFF1C263AL).value.toLong(), // mapBuilding
                    Color(0xFF25324BL).value.toLong(), // mapBuildingHigh
                    Color(0xFF161E2EL).value.toLong(), // mapBuildingLow
                    Color(0xFF1C263AL).value.toLong(), // mapBuildingMid
                    Color(0xA62E3D59L).value.toLong(), // mapBuildingOutline
                    Color(0x61020409L).value.toLong(), // mapBuildingShadow
                    Color(0xFF8AB4E8L).value.toLong(), // mapContour
                    Color(0xFF4F95FFL).value.toLong(), // mapCorridorStroke
                    Color(0xC72DD4BFL).value.toLong(), // mapCycleway
                    Color(0x5C050914L).value.toLong(), // mapFog
                    Color(0xED7492C4L).value.toLong(), // mapFogCloudMacro
                    Color(0xFF17233BL).value.toLong(), // mapFogCloudMidtoneBody
                    Color(0x5246618FL).value.toLong(), // mapFogCloudRim
                    Color(0xFF0D1528L).value.toLong(), // mapFogCloudShadedUnderbelly
                    Color(0xFF35496EL).value.toLong(), // mapFogCloudSunlitCrest
                    Color(0xAD5272A8L).value.toLong(), // mapFogCloudWisp
                    Color(0x5C050914L).value.toLong(), // mapFogFill
                    Color(0xE02DD4BFL).value.toLong(), // mapFogFrontier
                    Color(0x332DD4BFL).value.toLong(), // mapFogFrontierBloom
                    Color(0xFF0D1F1AL).value.toLong(), // mapForest
                    Color(0x471D3B32L).value.toLong(), // mapForestOutline
                    Color(0x3D2DD4BFL).value.toLong(), // mapFrontierHalo
                    Color(0xE02DD4BFL).value.toLong(), // mapFrontierStroke
                    Color(0xFF142922L).value.toLong(), // mapGrass
                    Color(0xFF0D121DL).value.toLong(), // mapGround
                    Color(0xEB090B10L).value.toLong(), // mapLabelHalo
                    Color(0xFF5ED4A8L).value.toLong(), // mapLabelPark
                    Color(0xFFE6ECF5L).value.toLong(), // mapLabelPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // mapLabelSecondary
                    Color(0xFFA6B4C9L).value.toLong(), // mapLabelTransit
                    Color(0xFF76BCEFL).value.toLong(), // mapLabelWater
                    Color(0xFF0D121DL).value.toLong(), // mapLand
                    Color(0xFF0F1420L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFF111726L).value.toLong(), // mapLanduseResidential
                    Color(0xFF8AB4F8L).value.toLong(), // mapLightSun
                    Color(0xFF122721L).value.toLong(), // mapPark
                    Color(0xFF2E4152L).value.toLong(), // mapPath
                    Color(0xFF090B10L).value.toLong(), // mapPinBorder
                    Color(0xFF4F95FFL).value.toLong(), // mapPinFill
                    Color(0xFF061021L).value.toLong(), // mapPinInk
                    Color(0xFF5CA0FFL).value.toLong(), // mapPlannedRoute
                    Color(0x2E2DD4BFL).value.toLong(), // mapPrivacyZone
                    Color(0xFF2B3548L).value.toLong(), // mapRail
                    Color(0xFF8AB4E8L).value.toLong(), // mapReliefContour
                    Color(0x24475D85L).value.toLong(), // mapReliefHighlight
                    Color(0x52020408L).value.toLong(), // mapReliefShadow
                    Color(0xFF182336L).value.toLong(), // mapReliefTerrace
                    Color(0x2423324DL).value.toLong(), // mapReliefTintHigh
                    Color(0xFF0C111CL).value.toLong(), // mapRoadCasing
                    Color(0xFF212C40L).value.toLong(), // mapRoadFill
                    Color(0xFF212C40L).value.toLong(), // mapRoadMajor
                    Color(0xFF182030L).value.toLong(), // mapRoadMinor
                    Color(0xFF0C1018L).value.toLong(), // mapRoadMinorCasing
                    Color(0xFF33415CL).value.toLong(), // mapRoadMotorway
                    Color(0xFF080C15L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFF28344BL).value.toLong(), // mapRoadPrimary
                    Color(0xFF0A0E18L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xB0131A28L).value.toLong(), // mapRoadService
                    Color(0xF2090B10L).value.toLong(), // mapRouteCasing
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteHighlight
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteStroke
                    Color(0xFF1A1E26L).value.toLong(), // mapSand
                    Color(0xEB0B1324L).value.toLong(), // mapSkyHorizonTop
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrack
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrackActive
                    Color(0xFF0C2038L).value.toLong(), // mapWater
                    Color(0x52061326L).value.toLong(), // mapWaterDepthShadow
                    Color(0x7A183B63L).value.toLong(), // mapWaterShallowRim
                    Color(0xFF245180L).value.toLong(), // mapWaterStroke
                ),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.48f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.42f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                packedColors = longArrayOf(
                    Color(0x5C050914L).value.toLong(), // fog
                    Color(0xED7492C4L).value.toLong(), // fogCloudMacro
                    Color(0xAD5272A8L).value.toLong(), // fogCloudWisp
                    Color(0x5246618FL).value.toLong(), // fogCloudRim
                    Color(0xFF35496EL).value.toLong(), // fogCloudSunlitCrest
                    Color(0xFF17233BL).value.toLong(), // fogCloudMidtoneBody
                    Color(0xFF0D1528L).value.toLong(), // fogCloudShadedUnderbelly
                    Color(0x332DD4BFL).value.toLong(), // fogFrontierBloom
                    Color(0x2E2DD4BFL).value.toLong(), // privacyZone
                    Color(0xFF5CA0FFL).value.toLong(), // routeHighlight
                    Color(0xFF4F95FFL).value.toLong(), // corridorStroke
                    Color(0xFF0D121DL).value.toLong(), // ground
                    Color(0xFF111726L).value.toLong(), // landuseResidential
                    Color(0xFF0F1420L).value.toLong(), // landuseIndustrial
                    Color(0xFF0D1F1AL).value.toLong(), // forest
                    Color(0x471D3B32L).value.toLong(), // forestOutline
                    Color(0xFF122721L).value.toLong(), // park
                    Color(0xFF142922L).value.toLong(), // grass
                    Color(0xFF1A1E26L).value.toLong(), // sand
                    Color(0xFF0C2038L).value.toLong(), // water
                    Color(0xFF245180L).value.toLong(), // waterStroke
                    Color(0x7A183B63L).value.toLong(), // waterShallowRim
                    Color(0x52061326L).value.toLong(), // waterDepthShadow
                    Color(0xFF1C263AL).value.toLong(), // building
                    Color(0xFF161E2EL).value.toLong(), // buildingLow
                    Color(0xFF1C263AL).value.toLong(), // buildingMid
                    Color(0xFF25324BL).value.toLong(), // buildingHigh
                    Color(0x61020409L).value.toLong(), // buildingShadow
                    Color(0xA62E3D59L).value.toLong(), // buildingOutline
                    Color(0xFF33415CL).value.toLong(), // roadMotorway
                    Color(0xFF080C15L).value.toLong(), // roadMotorwayCasing
                    Color(0xFF28344BL).value.toLong(), // roadPrimary
                    Color(0xFF0A0E18L).value.toLong(), // roadPrimaryCasing
                    Color(0xFF212C40L).value.toLong(), // roadFill
                    Color(0xFF0C111CL).value.toLong(), // roadCasing
                    Color(0xFF182030L).value.toLong(), // roadMinor
                    Color(0xFF0C1018L).value.toLong(), // roadMinorCasing
                    Color(0xB0131A28L).value.toLong(), // roadService
                    Color(0xFF2E4152L).value.toLong(), // path
                    Color(0xC72DD4BFL).value.toLong(), // cycleway
                    Color(0xFF2B3548L).value.toLong(), // rail
                    Color(0xFF06080EL).value.toLong(), // bridgeCasing
                    Color(0x52000000L).value.toLong(), // bridgeShadow
                    Color(0xFF8AB4F8L).value.toLong(), // lightSun
                    Color(0xFF182336L).value.toLong(), // reliefTerrace
                    Color(0xEB0B1324L).value.toLong(), // skyHorizonTop
                    Color(0xFF8AB4E8L).value.toLong(), // contour
                    Color(0xFFE6ECF5L).value.toLong(), // labelPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // labelSecondary
                    Color(0xEB090B10L).value.toLong(), // labelHalo
                    Color(0xFF76BCEFL).value.toLong(), // labelWater
                    Color(0xFF5ED4A8L).value.toLong(), // labelPark
                    Color(0xFFA6B4C9L).value.toLong(), // labelTransit
                    Color(0xE02DD4BFL).value.toLong(), // frontierStroke
                    Color(0x3D2DD4BFL).value.toLong(), // frontierHalo
                    Color(0x52020408L).value.toLong(), // reliefShadow
                    Color(0x24475D85L).value.toLong(), // reliefHighlight
                    Color(0x2423324DL).value.toLong(), // reliefTintHigh
                    Color(0xFFF3F6FAL).value.toLong(), // track
                    Color(0xFF5CA0FFL).value.toLong(), // plannedRoute
                    Color(0xF2090B10L).value.toLong(), // routeCasing
                    Color(0xBF647896L).value.toLong(), // routeAlt
                    Color(0xFF4F95FFL).value.toLong(), // pinFill
                    Color(0xFF061021L).value.toLong(), // pinInk
                    Color(0xFF090B10L).value.toLong(), // pinBorder
                ),
                hexStrings = arrayOf(
                    "#0509145C", // fogHex
                    "#050914", // fogHexRgb
                    "#7492C4", // fogCloudMacro
                    "#5272A8", // fogCloudWisp
                    "#46618F", // fogCloudRim
                    "#35496E", // fogCloudSunlitCrest
                    "#17233B", // fogCloudMidtoneBody
                    "#0D1528", // fogCloudShadedUnderbelly
                    "#2DD4BF", // fogFrontierBloom
                    "#2DD4BF2E", // privacyZoneHex
                    "#0D121D", // ground
                    "#111726", // landuseResidential
                    "#0F1420", // landuseIndustrial
                    "#0D1F1A", // forest
                    "#1D3B32", // forestOutline
                    "#122721", // park
                    "#142922", // grass
                    "#1A1E26", // sand
                    "#0C2038", // water
                    "#245180", // waterStroke
                    "#183B63", // waterShallowRim
                    "#061326", // waterDepthShadow
                    "#1C263A", // building
                    "#161E2E", // buildingLow
                    "#1C263A", // buildingMid
                    "#25324B", // buildingHigh
                    "#020409", // buildingShadow
                    "#2E3D59", // buildingOutline
                    "#33415C", // roadMotorway
                    "#080C15", // roadMotorwayCasing
                    "#28344B", // roadPrimary
                    "#0A0E18", // roadPrimaryCasing
                    "#212C40", // roadFill
                    "#0C111C", // roadCasing
                    "#182030", // roadMinor
                    "#0C1018", // roadMinorCasing
                    "#131A28", // roadService
                    "#2E4152", // path
                    "#2DD4BF", // cycleway
                    "#2B3548", // rail
                    "#06080E", // bridgeCasing
                    "#000000", // bridgeShadow
                    "#8AB4F8", // lightSun
                    "#182336", // reliefTerrace
                    "#0B1324", // skyHorizonTop
                    "#8AB4E8", // contour
                    "#E6ECF5", // labelPrimary
                    "#9AA5B8", // labelSecondary
                    "#090B10", // labelHalo
                    "#76BCEF", // labelWater
                    "#5ED4A8", // labelPark
                    "#A6B4C9", // labelTransit
                    "#2DD4BF", // frontierStroke
                    "#2DD4BF3D", // frontierHaloHex
                    "#020408", // reliefShadow
                    "#475D85", // reliefHighlight
                    "#23324D", // reliefTintHigh
                    "#F3F6FA", // track
                    "#5CA0FF", // plannedRoute
                    "#090B10", // routeCasing
                    "#647896", // routeAlt
                    "#4F95FF", // pinFill
                    "#061021", // pinInk
                    "#090B10", // pinBorder
                ),
                alphas = floatArrayOf(
                    0.360784f, // fogAlpha
                    0.929412f, // fogCloudMacroAlpha
                    0.678431f, // fogCloudWispAlpha
                    0.321569f, // fogCloudRimAlpha
                    1.000000f, // fogCloudSunlitCrestAlpha
                    1.000000f, // fogCloudMidtoneBodyAlpha
                    1.000000f, // fogCloudShadedUnderbellyAlpha
                    0.200000f, // fogFrontierBloomAlpha
                    0.180392f, // privacyZoneAlpha
                    0.278431f, // forestOutlineAlpha
                    0.478431f, // waterShallowRimAlpha
                    0.321569f, // waterDepthShadowAlpha
                    0.380392f, // buildingShadowAlpha
                    0.650980f, // buildingOutlineAlpha
                    0.690196f, // roadServiceAlpha
                    0.780392f, // cyclewayAlpha
                    0.321569f, // bridgeShadowAlpha
                    1.000000f, // reliefTerraceAlpha
                    0.921569f, // skyHorizonTopAlpha
                    1.000000f, // contourAlpha
                    0.921569f, // labelHaloAlpha
                    0.878431f, // frontierStrokeAlpha
                    0.239216f, // frontierHaloAlpha
                    0.321569f, // reliefShadowAlpha
                    0.141176f, // reliefHighlightAlpha
                    0.141176f, // reliefTintHighAlpha
                    0.949020f, // routeCasingAlpha
                    0.749020f, // routeAltAlpha
                ),
                scalars = floatArrayOf(
                    0.0f, // hexInteriorOpacity
                    5.5f, // routeWidth
                    10.0f, // routeCasingWidth
                    0.7f, // frontierWidthZ10
                    0.9f, // frontierWidthZ12
                    1.1f, // frontierWidthZ14
                    1.25f, // frontierWidthZ15
                    1.4f, // frontierWidthZ17
                    0.38f, // hexFacetWidthMin
                    0.5f, // hexFacetWidthMax
                    13.5f, // hexFacetMinZoom
                    0.075f, // hexFacetOpacity
                    2.05f, // frontierMiterLimit
                    0.34f, // cloudClearingThreshold
                    0.3f, // cloudClearingSoftness
                    0.022f, // cloudCoverageBias
                    0.22f, // cloudTroughAlphaFloor
                    1.03f, // cloudPuffRadiusScale
                    0.78f, // cloudCanopySaturationH
                    1.08f, // cloudPuffContrast
                    1.12f, // cloudUnderbellyStrength
                    1.12f, // cloudLightingGain
                    1.35f, // cloudShadowOpacityScale
                    3.5f, // cloudShadowOffsetCells
                    0.74f, // cloudCrownHeightThreshold
                    58.0f, // cloudDeckBaseHeightM
                    24.0f, // cloudDeckThicknessM
                    54.0f, // buildingMaxHeightM
                    68.0f, // cloudAmphitheaterInsetMacroM
                    96.0f, // cloudAmphitheaterInsetUpperM
                    0.25f, // cloudCollar3dOpacityRatio
                    0.9f, // cloudCrownOpacity
                    0.38f, // routeXrayOpacity
                ),
                routeSolid = true,
                cloudParallaxLayers = 3,
            ),
            preset = TvVisualPreset.OBSIDIAN,
            isDarkAppearance = true,
        )

        val SunlightHud = TvTheme(
            mode = TvThemeMode.SunlightHud,
            colors = TvColorTokens(
                longArrayOf(
                    Color(0xFFF2F4F8L).value.toLong(), // surfaceAtlasCard
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceAtlasDock
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceBase
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceCanvas
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceCard
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceDock
                    Color(0xFFF2F4F8L).value.toLong(), // surfaceElevated
                    Color(0xFAFFFFFFL).value.toLong(), // surfaceGlass
                    Color(0x3D000000L).value.toLong(), // surfaceGlassBorder
                    Color(0x00FFFFFFL).value.toLong(), // surfaceGlassSpecular
                    Color(0x3D000000L).value.toLong(), // surfaceGlassStroke
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceHudBase
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceHudCard
                    Color(0xFF000000L).value.toLong(), // surfaceInversePill
                    Color(0xFFFFFFFFL).value.toLong(), // surfacePrimary
                    Color(0x8C000000L).value.toLong(), // surfaceScrim
                    Color(0xFFEEF1F6L).value.toLong(), // surfaceSunken
                    Color(0x2E000000L).value.toLong(), // borderAtlasSubtle
                    Color(0xFF000000L).value.toLong(), // borderControl
                    Color(0xFF002A80L).value.toLong(), // borderFocus
                    Color(0x2E000000L).value.toLong(), // borderSeparator
                    Color(0xFF000000L).value.toLong(), // borderStrong
                    Color(0x2E000000L).value.toLong(), // borderSubtle
                    Color(0xFF6B7280L).value.toLong(), // inkDisabled
                    Color(0xFFFFFFFFL).value.toLong(), // inkInverse
                    Color(0xFF2D3542L).value.toLong(), // inkMuted
                    Color(0xFFFFFFFFL).value.toLong(), // inkOnAccent
                    Color(0xFF000000L).value.toLong(), // inkPrimary
                    Color(0xFF1E242EL).value.toLong(), // inkSecondary
                    Color(0xFF2D3542L).value.toLong(), // inkTertiary
                    Color(0xFF7C3F00L).value.toLong(), // accentAmber
                    Color(0xFF000000L).value.toLong(), // accentAmberBorder
                    Color(0xFF000000L).value.toLong(), // accentAmberInk
                    Color(0xFFFCEEE7L).value.toLong(), // accentAmberTint
                    Color(0xFFE6EFFCL).value.toLong(), // accentCobaltTint
                    Color(0xFF002A80L).value.toLong(), // accentCorridor
                    Color(0xFF002A80L).value.toLong(), // accentFogFrontier
                    Color(0x2E002A80L).value.toLong(), // accentFogGlow
                    Color(0xFF002A80L).value.toLong(), // accentPrimary
                    Color(0xFF001C59L).value.toLong(), // accentPrimaryPressed
                    Color(0x24002A80L).value.toLong(), // accentPrimarySoft
                    Color(0x24002A80L).value.toLong(), // accentPrimaryTint
                    Color(0xFF004D33L).value.toLong(), // accentRecordGreen
                    Color(0xFFE5F3EEL).value.toLong(), // accentRecordGreenTint
                    Color(0xE6374151L).value.toLong(), // accentRouteAlt
                    Color(0xFFFFFFFFL).value.toLong(), // accentRouteCasing
                    Color(0xFF002A80L).value.toLong(), // accentRoutePrimary
                    Color(0xFF9A3400L).value.toLong(), // accentSecondary
                    Color(0x249A3400L).value.toLong(), // accentSecondarySoft
                    Color(0xFF7A0012L).value.toLong(), // accentTimerRed
                    Color(0xFFFBE8EBL).value.toLong(), // accentTimerRedTint
                    Color(0xFF7A0012L).value.toLong(), // statusDanger
                    Color(0x247A0012L).value.toLong(), // statusDangerSoft
                    Color(0xFF004D33L).value.toLong(), // statusOk
                    Color(0x24004D33L).value.toLong(), // statusOkSoft
                    Color(0xFF7C3F00L).value.toLong(), // statusWarn
                    Color(0x267C3F00L).value.toLong(), // statusWarnSoft
                    Color(0xFF7A0012L).value.toLong(), // hudClimbHigh
                    Color(0xFF002A80L).value.toLong(), // hudClimbLow
                    Color(0xFF7C3F00L).value.toLong(), // hudClimbMed
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverArrow
                    Color(0xFF002A80L).value.toLong(), // hudManeuverBg
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverInk
                    Color(0xFF9A3400L).value.toLong(), // hudMetricAccent
                    Color(0xFF7A0012L).value.toLong(), // hudTimerAccent
                    Color(0xFF7A0012L).value.toLong(), // hudTimerRed
                    Color(0xFF004D33L).value.toLong(), // wearOk
                    Color(0x24004D33L).value.toLong(), // wearOkTint
                    Color(0xFF7A0012L).value.toLong(), // wearOverdue
                    Color(0x247A0012L).value.toLong(), // wearOverdueTint
                    Color(0xFF7C3F00L).value.toLong(), // wearSoon
                    Color(0x267C3F00L).value.toLong(), // wearSoonTint
                    Color(0xFF64748BL).value.toLong(), // mapBridgeCasing
                    Color(0x00000000L).value.toLong(), // mapBridgeShadow
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuilding
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuildingHigh
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuildingLow
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuildingMid
                    Color(0xFFAEB9C7L).value.toLong(), // mapBuildingOutline
                    Color(0x00000000L).value.toLong(), // mapBuildingShadow
                    Color(0x8C6B7280L).value.toLong(), // mapContour
                    Color(0xFF002A80L).value.toLong(), // mapCorridorStroke
                    Color(0xFF0B6B46L).value.toLong(), // mapCycleway
                    Color(0x94D5DCE6L).value.toLong(), // mapFog
                    Color(0x00000000L).value.toLong(), // mapFogCloudMacro
                    Color(0x00000000L).value.toLong(), // mapFogCloudMidtoneBody
                    Color(0x00000000L).value.toLong(), // mapFogCloudRim
                    Color(0x00000000L).value.toLong(), // mapFogCloudShadedUnderbelly
                    Color(0x00000000L).value.toLong(), // mapFogCloudSunlitCrest
                    Color(0x00000000L).value.toLong(), // mapFogCloudWisp
                    Color(0x94D5DCE6L).value.toLong(), // mapFogFill
                    Color(0xFF002A80L).value.toLong(), // mapFogFrontier
                    Color(0x00000000L).value.toLong(), // mapFogFrontierBloom
                    Color(0xFFCBE0CCL).value.toLong(), // mapForest
                    Color(0x00000000L).value.toLong(), // mapForestOutline
                    Color(0x2E002A80L).value.toLong(), // mapFrontierHalo
                    Color(0xFF002A80L).value.toLong(), // mapFrontierStroke
                    Color(0xFFE5F1E5L).value.toLong(), // mapGrass
                    Color(0xFFFFFFFFL).value.toLong(), // mapGround
                    Color(0xF5FFFFFFL).value.toLong(), // mapLabelHalo
                    Color(0xFF004D33L).value.toLong(), // mapLabelPark
                    Color(0xFF000000L).value.toLong(), // mapLabelPrimary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelSecondary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelTransit
                    Color(0xFF003D73L).value.toLong(), // mapLabelWater
                    Color(0xFFFFFFFFL).value.toLong(), // mapLand
                    Color(0xFFEDF0F5L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFF4F6F9L).value.toLong(), // mapLanduseResidential
                    Color(0xFFFFFFFFL).value.toLong(), // mapLightSun
                    Color(0xFFDCEBDCL).value.toLong(), // mapPark
                    Color(0xFF7C8798L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF002A80L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF002A80L).value.toLong(), // mapPlannedRoute
                    Color(0x290E7A55L).value.toLong(), // mapPrivacyZone
                    Color(0xFF7B8594L).value.toLong(), // mapRail
                    Color(0x8C6B7280L).value.toLong(), // mapReliefContour
                    Color(0x4DFFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x24374151L).value.toLong(), // mapReliefShadow
                    Color(0x00000000L).value.toLong(), // mapReliefTerrace
                    Color(0x1ACBD5E1L).value.toLong(), // mapReliefTintHigh
                    Color(0xFFB4BFCDL).value.toLong(), // mapRoadCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMajor
                    Color(0xFFE5E9F0L).value.toLong(), // mapRoadMinor
                    Color(0xFFC2CBD6L).value.toLong(), // mapRoadMinorCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMotorway
                    Color(0xFF94A3B8L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadPrimary
                    Color(0xFFA3B1C2L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xBFEEF1F6L).value.toLong(), // mapRoadService
                    Color(0xFFFFFFFFL).value.toLong(), // mapRouteCasing
                    Color(0xFF002A80L).value.toLong(), // mapRouteHighlight
                    Color(0xFF002A80L).value.toLong(), // mapRouteStroke
                    Color(0xFFF0EFE7L).value.toLong(), // mapSand
                    Color(0x00000000L).value.toLong(), // mapSkyHorizonTop
                    Color(0xFF000000L).value.toLong(), // mapTrack
                    Color(0xFF000000L).value.toLong(), // mapTrackActive
                    Color(0xFFB3D4F0L).value.toLong(), // mapWater
                    Color(0x00000000L).value.toLong(), // mapWaterDepthShadow
                    Color(0x00000000L).value.toLong(), // mapWaterShallowRim
                    Color(0xFF79B4E2L).value.toLong(), // mapWaterStroke
                ),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                packedColors = longArrayOf(
                    Color(0x94D5DCE6L).value.toLong(), // fog
                    Color(0x00000000L).value.toLong(), // fogCloudMacro
                    Color(0x00000000L).value.toLong(), // fogCloudWisp
                    Color(0x00000000L).value.toLong(), // fogCloudRim
                    Color(0x00000000L).value.toLong(), // fogCloudSunlitCrest
                    Color(0x00000000L).value.toLong(), // fogCloudMidtoneBody
                    Color(0x00000000L).value.toLong(), // fogCloudShadedUnderbelly
                    Color(0x00000000L).value.toLong(), // fogFrontierBloom
                    Color(0x290E7A55L).value.toLong(), // privacyZone
                    Color(0xFF002A80L).value.toLong(), // routeHighlight
                    Color(0xFF002A80L).value.toLong(), // corridorStroke
                    Color(0xFFFFFFFFL).value.toLong(), // ground
                    Color(0xFFF4F6F9L).value.toLong(), // landuseResidential
                    Color(0xFFEDF0F5L).value.toLong(), // landuseIndustrial
                    Color(0xFFCBE0CCL).value.toLong(), // forest
                    Color(0x00000000L).value.toLong(), // forestOutline
                    Color(0xFFDCEBDCL).value.toLong(), // park
                    Color(0xFFE5F1E5L).value.toLong(), // grass
                    Color(0xFFF0EFE7L).value.toLong(), // sand
                    Color(0xFFB3D4F0L).value.toLong(), // water
                    Color(0xFF79B4E2L).value.toLong(), // waterStroke
                    Color(0x00000000L).value.toLong(), // waterShallowRim
                    Color(0x00000000L).value.toLong(), // waterDepthShadow
                    Color(0xFFD8DFE8L).value.toLong(), // building
                    Color(0xFFD8DFE8L).value.toLong(), // buildingLow
                    Color(0xFFD8DFE8L).value.toLong(), // buildingMid
                    Color(0xFFD8DFE8L).value.toLong(), // buildingHigh
                    Color(0x00000000L).value.toLong(), // buildingShadow
                    Color(0xFFAEB9C7L).value.toLong(), // buildingOutline
                    Color(0xFFFFFFFFL).value.toLong(), // roadMotorway
                    Color(0xFF94A3B8L).value.toLong(), // roadMotorwayCasing
                    Color(0xFFFFFFFFL).value.toLong(), // roadPrimary
                    Color(0xFFA3B1C2L).value.toLong(), // roadPrimaryCasing
                    Color(0xFFFFFFFFL).value.toLong(), // roadFill
                    Color(0xFFB4BFCDL).value.toLong(), // roadCasing
                    Color(0xFFE5E9F0L).value.toLong(), // roadMinor
                    Color(0xFFC2CBD6L).value.toLong(), // roadMinorCasing
                    Color(0xBFEEF1F6L).value.toLong(), // roadService
                    Color(0xFF7C8798L).value.toLong(), // path
                    Color(0xFF0B6B46L).value.toLong(), // cycleway
                    Color(0xFF7B8594L).value.toLong(), // rail
                    Color(0xFF64748BL).value.toLong(), // bridgeCasing
                    Color(0x00000000L).value.toLong(), // bridgeShadow
                    Color(0xFFFFFFFFL).value.toLong(), // lightSun
                    Color(0x00000000L).value.toLong(), // reliefTerrace
                    Color(0x00000000L).value.toLong(), // skyHorizonTop
                    Color(0x8C6B7280L).value.toLong(), // contour
                    Color(0xFF000000L).value.toLong(), // labelPrimary
                    Color(0xFF1E242EL).value.toLong(), // labelSecondary
                    Color(0xF5FFFFFFL).value.toLong(), // labelHalo
                    Color(0xFF003D73L).value.toLong(), // labelWater
                    Color(0xFF004D33L).value.toLong(), // labelPark
                    Color(0xFF1E242EL).value.toLong(), // labelTransit
                    Color(0xFF002A80L).value.toLong(), // frontierStroke
                    Color(0x2E002A80L).value.toLong(), // frontierHalo
                    Color(0x24374151L).value.toLong(), // reliefShadow
                    Color(0x4DFFFFFFL).value.toLong(), // reliefHighlight
                    Color(0x1ACBD5E1L).value.toLong(), // reliefTintHigh
                    Color(0xFF000000L).value.toLong(), // track
                    Color(0xFF002A80L).value.toLong(), // plannedRoute
                    Color(0xFFFFFFFFL).value.toLong(), // routeCasing
                    Color(0xE6374151L).value.toLong(), // routeAlt
                    Color(0xFF002A80L).value.toLong(), // pinFill
                    Color(0xFFFFFFFFL).value.toLong(), // pinInk
                    Color(0xFFFFFFFFL).value.toLong(), // pinBorder
                ),
                hexStrings = arrayOf(
                    "#D5DCE694", // fogHex
                    "#D5DCE6", // fogHexRgb
                    "#000000", // fogCloudMacro
                    "#000000", // fogCloudWisp
                    "#000000", // fogCloudRim
                    "#000000", // fogCloudSunlitCrest
                    "#000000", // fogCloudMidtoneBody
                    "#000000", // fogCloudShadedUnderbelly
                    "#000000", // fogFrontierBloom
                    "#0E7A5529", // privacyZoneHex
                    "#FFFFFF", // ground
                    "#F4F6F9", // landuseResidential
                    "#EDF0F5", // landuseIndustrial
                    "#CBE0CC", // forest
                    "#000000", // forestOutline
                    "#DCEBDC", // park
                    "#E5F1E5", // grass
                    "#F0EFE7", // sand
                    "#B3D4F0", // water
                    "#79B4E2", // waterStroke
                    "#000000", // waterShallowRim
                    "#000000", // waterDepthShadow
                    "#D8DFE8", // building
                    "#D8DFE8", // buildingLow
                    "#D8DFE8", // buildingMid
                    "#D8DFE8", // buildingHigh
                    "#000000", // buildingShadow
                    "#AEB9C7", // buildingOutline
                    "#FFFFFF", // roadMotorway
                    "#94A3B8", // roadMotorwayCasing
                    "#FFFFFF", // roadPrimary
                    "#A3B1C2", // roadPrimaryCasing
                    "#FFFFFF", // roadFill
                    "#B4BFCD", // roadCasing
                    "#E5E9F0", // roadMinor
                    "#C2CBD6", // roadMinorCasing
                    "#EEF1F6", // roadService
                    "#7C8798", // path
                    "#0B6B46", // cycleway
                    "#7B8594", // rail
                    "#64748B", // bridgeCasing
                    "#000000", // bridgeShadow
                    "#FFFFFF", // lightSun
                    "#000000", // reliefTerrace
                    "#000000", // skyHorizonTop
                    "#6B7280", // contour
                    "#000000", // labelPrimary
                    "#1E242E", // labelSecondary
                    "#FFFFFF", // labelHalo
                    "#003D73", // labelWater
                    "#004D33", // labelPark
                    "#1E242E", // labelTransit
                    "#002A80", // frontierStroke
                    "#002A802E", // frontierHaloHex
                    "#374151", // reliefShadow
                    "#FFFFFF", // reliefHighlight
                    "#CBD5E1", // reliefTintHigh
                    "#000000", // track
                    "#002A80", // plannedRoute
                    "#FFFFFF", // routeCasing
                    "#374151", // routeAlt
                    "#002A80", // pinFill
                    "#FFFFFF", // pinInk
                    "#FFFFFF", // pinBorder
                ),
                alphas = floatArrayOf(
                    0.580392f, // fogAlpha
                    0.000000f, // fogCloudMacroAlpha
                    0.000000f, // fogCloudWispAlpha
                    0.000000f, // fogCloudRimAlpha
                    0.000000f, // fogCloudSunlitCrestAlpha
                    0.000000f, // fogCloudMidtoneBodyAlpha
                    0.000000f, // fogCloudShadedUnderbellyAlpha
                    0.000000f, // fogFrontierBloomAlpha
                    0.160784f, // privacyZoneAlpha
                    0.000000f, // forestOutlineAlpha
                    0.000000f, // waterShallowRimAlpha
                    0.000000f, // waterDepthShadowAlpha
                    0.000000f, // buildingShadowAlpha
                    1.000000f, // buildingOutlineAlpha
                    0.749020f, // roadServiceAlpha
                    1.000000f, // cyclewayAlpha
                    0.000000f, // bridgeShadowAlpha
                    0.000000f, // reliefTerraceAlpha
                    0.000000f, // skyHorizonTopAlpha
                    0.549020f, // contourAlpha
                    0.960784f, // labelHaloAlpha
                    1.000000f, // frontierStrokeAlpha
                    0.180392f, // frontierHaloAlpha
                    0.141176f, // reliefShadowAlpha
                    0.301961f, // reliefHighlightAlpha
                    0.101961f, // reliefTintHighAlpha
                    1.000000f, // routeCasingAlpha
                    0.901961f, // routeAltAlpha
                ),
                scalars = floatArrayOf(
                    0.0f, // hexInteriorOpacity
                    5.5f, // routeWidth
                    10.0f, // routeCasingWidth
                    1.35f, // frontierWidthZ10
                    1.45f, // frontierWidthZ12
                    1.55f, // frontierWidthZ14
                    1.65f, // frontierWidthZ15
                    1.75f, // frontierWidthZ17
                    0.38f, // hexFacetWidthMin
                    0.5f, // hexFacetWidthMax
                    13.5f, // hexFacetMinZoom
                    0.0f, // hexFacetOpacity
                    2.05f, // frontierMiterLimit
                    0.34f, // cloudClearingThreshold
                    0.3f, // cloudClearingSoftness
                    0.022f, // cloudCoverageBias
                    0.22f, // cloudTroughAlphaFloor
                    1.03f, // cloudPuffRadiusScale
                    0.78f, // cloudCanopySaturationH
                    1.08f, // cloudPuffContrast
                    1.12f, // cloudUnderbellyStrength
                    1.12f, // cloudLightingGain
                    0.0f, // cloudShadowOpacityScale
                    3.5f, // cloudShadowOffsetCells
                    0.74f, // cloudCrownHeightThreshold
                    0.0f, // cloudDeckBaseHeightM
                    0.0f, // cloudDeckThicknessM
                    54.0f, // buildingMaxHeightM
                    0.0f, // cloudAmphitheaterInsetMacroM
                    0.0f, // cloudAmphitheaterInsetUpperM
                    0.0f, // cloudCollar3dOpacityRatio
                    0.0f, // cloudCrownOpacity
                    1.0f, // routeXrayOpacity
                ),
                routeSolid = true,
                cloudParallaxLayers = 0,
            ),
            preset = TvVisualPreset.ALABASTER,
            isDarkAppearance = false,
        )

        val AlabasterLight = TvTheme(
            mode = TvThemeMode.AtlasLight,
            colors = TvColorTokens(
                longArrayOf(
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceAtlasCard
                    Color(0xFFF5F7FAL).value.toLong(), // surfaceAtlasDock
                    Color(0xFFF5F7FAL).value.toLong(), // surfaceBase
                    Color(0xFFF5F7FAL).value.toLong(), // surfaceCanvas
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceCard
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceDock
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceElevated
                    Color(0xC7FFFFFFL).value.toLong(), // surfaceGlass
                    Color(0x170D1117L).value.toLong(), // surfaceGlassBorder
                    Color(0xEBFFFFFFL).value.toLong(), // surfaceGlassSpecular
                    Color(0x170D1117L).value.toLong(), // surfaceGlassStroke
                    Color(0xFFF5F7FAL).value.toLong(), // surfaceHudBase
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceHudCard
                    Color(0xFF0D1117L).value.toLong(), // surfaceInversePill
                    Color(0xFFFFFFFFL).value.toLong(), // surfacePrimary
                    Color(0x5C0D1117L).value.toLong(), // surfaceScrim
                    Color(0xFFEBF0F5L).value.toLong(), // surfaceSunken
                    Color(0x120D1117L).value.toLong(), // borderAtlasSubtle
                    Color(0x290D1117L).value.toLong(), // borderControl
                    Color(0xFF0052E6L).value.toLong(), // borderFocus
                    Color(0x120D1117L).value.toLong(), // borderSeparator
                    Color(0x290D1117L).value.toLong(), // borderStrong
                    Color(0x120D1117L).value.toLong(), // borderSubtle
                    Color(0xFF98A2B3L).value.toLong(), // inkDisabled
                    Color(0xFFFFFFFFL).value.toLong(), // inkInverse
                    Color(0xFF636D7EL).value.toLong(), // inkMuted
                    Color(0xFFFFFFFFL).value.toLong(), // inkOnAccent
                    Color(0xFF0D1117L).value.toLong(), // inkPrimary
                    Color(0xFF475467L).value.toLong(), // inkSecondary
                    Color(0xFF636D7EL).value.toLong(), // inkTertiary
                    Color(0xFFB25E09L).value.toLong(), // accentAmber
                    Color(0xFFB25E09L).value.toLong(), // accentAmberBorder
                    Color(0xFF0D1117L).value.toLong(), // accentAmberInk
                    Color(0xFFFCEEE7L).value.toLong(), // accentAmberTint
                    Color(0xFFE6EFFCL).value.toLong(), // accentCobaltTint
                    Color(0xFF0052E6L).value.toLong(), // accentCorridor
                    Color(0xDBD9531EL).value.toLong(), // accentFogFrontier
                    Color(0x33E05A22L).value.toLong(), // accentFogGlow
                    Color(0xFF0052E6L).value.toLong(), // accentPrimary
                    Color(0xFF003DB8L).value.toLong(), // accentPrimaryPressed
                    Color(0x1C0052E6L).value.toLong(), // accentPrimarySoft
                    Color(0x1C0052E6L).value.toLong(), // accentPrimaryTint
                    Color(0xFF0E7A55L).value.toLong(), // accentRecordGreen
                    Color(0xFFE5F3EEL).value.toLong(), // accentRecordGreenTint
                    Color(0xB864748BL).value.toLong(), // accentRouteAlt
                    Color(0xF2FFFFFFL).value.toLong(), // accentRouteCasing
                    Color(0xFF0052E6L).value.toLong(), // accentRoutePrimary
                    Color(0xFFC94612L).value.toLong(), // accentSecondary
                    Color(0x1FC94612L).value.toLong(), // accentSecondarySoft
                    Color(0xFFC81E32L).value.toLong(), // accentTimerRed
                    Color(0xFFFBE8EBL).value.toLong(), // accentTimerRedTint
                    Color(0xFFC81E32L).value.toLong(), // statusDanger
                    Color(0x1FC81E32L).value.toLong(), // statusDangerSoft
                    Color(0xFF0E7A55L).value.toLong(), // statusOk
                    Color(0x1F0E7A55L).value.toLong(), // statusOkSoft
                    Color(0xFFB25E09L).value.toLong(), // statusWarn
                    Color(0x21B25E09L).value.toLong(), // statusWarnSoft
                    Color(0xFFC81E32L).value.toLong(), // hudClimbHigh
                    Color(0xFF0E7A55L).value.toLong(), // hudClimbLow
                    Color(0xFFB25E09L).value.toLong(), // hudClimbMed
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverArrow
                    Color(0xFF0052E6L).value.toLong(), // hudManeuverBg
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverInk
                    Color(0xFFC94612L).value.toLong(), // hudMetricAccent
                    Color(0xFFC81E32L).value.toLong(), // hudTimerAccent
                    Color(0xFFC81E32L).value.toLong(), // hudTimerRed
                    Color(0xFF0E7A55L).value.toLong(), // wearOk
                    Color(0x1F0E7A55L).value.toLong(), // wearOkTint
                    Color(0xFFC81E32L).value.toLong(), // wearOverdue
                    Color(0x1FC81E32L).value.toLong(), // wearOverdueTint
                    Color(0xFFB25E09L).value.toLong(), // wearSoon
                    Color(0x21B25E09L).value.toLong(), // wearSoonTint
                    Color(0xFFB4BFCEL).value.toLong(), // mapBridgeCasing
                    Color(0x24000000L).value.toLong(), // mapBridgeShadow
                    Color(0xFFE2DDD3L).value.toLong(), // mapBuilding
                    Color(0xFFF1EEE8L).value.toLong(), // mapBuildingHigh
                    Color(0xFFEAE5DAL).value.toLong(), // mapBuildingLow
                    Color(0xFFE2DDD3L).value.toLong(), // mapBuildingMid
                    Color(0xFFCFC9BCL).value.toLong(), // mapBuildingOutline
                    Color(0x171A2230L).value.toLong(), // mapBuildingShadow
                    Color(0xFF7C5A3CL).value.toLong(), // mapContour
                    Color(0xFF0052E6L).value.toLong(), // mapCorridorStroke
                    Color(0xE60E7A55L).value.toLong(), // mapCycleway
                    Color(0x38D8E4F4L).value.toLong(), // mapFog
                    Color(0xF5FFFFFFL).value.toLong(), // mapFogCloudMacro
                    Color(0xFFEEF4FCL).value.toLong(), // mapFogCloudMidtoneBody
                    Color(0x57FFFFFFL).value.toLong(), // mapFogCloudRim
                    Color(0xFFC2D3E8L).value.toLong(), // mapFogCloudShadedUnderbelly
                    Color(0xFFFFFFFFL).value.toLong(), // mapFogCloudSunlitCrest
                    Color(0xB8F4F8FDL).value.toLong(), // mapFogCloudWisp
                    Color(0x38D8E4F4L).value.toLong(), // mapFogFill
                    Color(0xDBD9531EL).value.toLong(), // mapFogFrontier
                    Color(0x24E05A22L).value.toLong(), // mapFogFrontierBloom
                    Color(0xFFB8D8BDL).value.toLong(), // mapForest
                    Color(0x389EC4A6L).value.toLong(), // mapForestOutline
                    Color(0x33E05A22L).value.toLong(), // mapFrontierHalo
                    Color(0xDBD9531EL).value.toLong(), // mapFrontierStroke
                    Color(0xFFE2F0DCL).value.toLong(), // mapGrass
                    Color(0xFFF5F3EEL).value.toLong(), // mapGround
                    Color(0xEBF5F7FAL).value.toLong(), // mapLabelHalo
                    Color(0xFF0E6647L).value.toLong(), // mapLabelPark
                    Color(0xFF161E29L).value.toLong(), // mapLabelPrimary
                    Color(0xFF4B586BL).value.toLong(), // mapLabelSecondary
                    Color(0xFF3E4C60L).value.toLong(), // mapLabelTransit
                    Color(0xFF164E7AL).value.toLong(), // mapLabelWater
                    Color(0xFFF5F3EEL).value.toLong(), // mapLand
                    Color(0xFFE7E5DFL).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFEEEBE4L).value.toLong(), // mapLanduseResidential
                    Color(0xFFFFF9EEL).value.toLong(), // mapLightSun
                    Color(0xFFD1E8D3L).value.toLong(), // mapPark
                    Color(0xFFB8AEA0L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF0052E6L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF0052E6L).value.toLong(), // mapPlannedRoute
                    Color(0x290E7A55L).value.toLong(), // mapPrivacyZone
                    Color(0xFFA8B3C2L).value.toLong(), // mapRail
                    Color(0xFF7C5A3CL).value.toLong(), // mapReliefContour
                    Color(0x42FFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x1F5B6678L).value.toLong(), // mapReliefShadow
                    Color(0xFFE6E1D5L).value.toLong(), // mapReliefTerrace
                    Color(0x1FCBD5E1L).value.toLong(), // mapReliefTintHigh
                    Color(0xFFD5D2C9L).value.toLong(), // mapRoadCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMajor
                    Color(0xFFFAF9F6L).value.toLong(), // mapRoadMinor
                    Color(0xFFE2E7EEL).value.toLong(), // mapRoadMinorCasing
                    Color(0xFFF9E5B7L).value.toLong(), // mapRoadMotorway
                    Color(0xFFD6BC85L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFFFDF6E3L).value.toLong(), // mapRoadPrimary
                    Color(0xFFDDD3BCL).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xBFF3F1ECL).value.toLong(), // mapRoadService
                    Color(0xF2FFFFFFL).value.toLong(), // mapRouteCasing
                    Color(0xFF0052E6L).value.toLong(), // mapRouteHighlight
                    Color(0xFF0052E6L).value.toLong(), // mapRouteStroke
                    Color(0xFFEFECE3L).value.toLong(), // mapSand
                    Color(0xD9EAF0F8L).value.toLong(), // mapSkyHorizonTop
                    Color(0xFF0D1117L).value.toLong(), // mapTrack
                    Color(0xFF0D1117L).value.toLong(), // mapTrackActive
                    Color(0xFFB2D5F0L).value.toLong(), // mapWater
                    Color(0x3D6D9AC2L).value.toLong(), // mapWaterDepthShadow
                    Color(0x7AD4EAFBL).value.toLong(), // mapWaterShallowRim
                    Color(0xFF7BA8CEL).value.toLong(), // mapWaterStroke
                ),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.11f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.09f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.05f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                packedColors = longArrayOf(
                    Color(0x38D8E4F4L).value.toLong(), // fog
                    Color(0xF5FFFFFFL).value.toLong(), // fogCloudMacro
                    Color(0xB8F4F8FDL).value.toLong(), // fogCloudWisp
                    Color(0x57FFFFFFL).value.toLong(), // fogCloudRim
                    Color(0xFFFFFFFFL).value.toLong(), // fogCloudSunlitCrest
                    Color(0xFFEEF4FCL).value.toLong(), // fogCloudMidtoneBody
                    Color(0xFFC2D3E8L).value.toLong(), // fogCloudShadedUnderbelly
                    Color(0x24E05A22L).value.toLong(), // fogFrontierBloom
                    Color(0x290E7A55L).value.toLong(), // privacyZone
                    Color(0xFF0052E6L).value.toLong(), // routeHighlight
                    Color(0xFF0052E6L).value.toLong(), // corridorStroke
                    Color(0xFFF5F3EEL).value.toLong(), // ground
                    Color(0xFFEEEBE4L).value.toLong(), // landuseResidential
                    Color(0xFFE7E5DFL).value.toLong(), // landuseIndustrial
                    Color(0xFFB8D8BDL).value.toLong(), // forest
                    Color(0x389EC4A6L).value.toLong(), // forestOutline
                    Color(0xFFD1E8D3L).value.toLong(), // park
                    Color(0xFFE2F0DCL).value.toLong(), // grass
                    Color(0xFFEFECE3L).value.toLong(), // sand
                    Color(0xFFB2D5F0L).value.toLong(), // water
                    Color(0xFF7BA8CEL).value.toLong(), // waterStroke
                    Color(0x7AD4EAFBL).value.toLong(), // waterShallowRim
                    Color(0x3D6D9AC2L).value.toLong(), // waterDepthShadow
                    Color(0xFFE2DDD3L).value.toLong(), // building
                    Color(0xFFEAE5DAL).value.toLong(), // buildingLow
                    Color(0xFFE2DDD3L).value.toLong(), // buildingMid
                    Color(0xFFF1EEE8L).value.toLong(), // buildingHigh
                    Color(0x171A2230L).value.toLong(), // buildingShadow
                    Color(0xFFCFC9BCL).value.toLong(), // buildingOutline
                    Color(0xFFF9E5B7L).value.toLong(), // roadMotorway
                    Color(0xFFD6BC85L).value.toLong(), // roadMotorwayCasing
                    Color(0xFFFDF6E3L).value.toLong(), // roadPrimary
                    Color(0xFFDDD3BCL).value.toLong(), // roadPrimaryCasing
                    Color(0xFFFFFFFFL).value.toLong(), // roadFill
                    Color(0xFFD5D2C9L).value.toLong(), // roadCasing
                    Color(0xFFFAF9F6L).value.toLong(), // roadMinor
                    Color(0xFFE2E7EEL).value.toLong(), // roadMinorCasing
                    Color(0xBFF3F1ECL).value.toLong(), // roadService
                    Color(0xFFB8AEA0L).value.toLong(), // path
                    Color(0xE60E7A55L).value.toLong(), // cycleway
                    Color(0xFFA8B3C2L).value.toLong(), // rail
                    Color(0xFFB4BFCEL).value.toLong(), // bridgeCasing
                    Color(0x24000000L).value.toLong(), // bridgeShadow
                    Color(0xFFFFF9EEL).value.toLong(), // lightSun
                    Color(0xFFE6E1D5L).value.toLong(), // reliefTerrace
                    Color(0xD9EAF0F8L).value.toLong(), // skyHorizonTop
                    Color(0xFF7C5A3CL).value.toLong(), // contour
                    Color(0xFF161E29L).value.toLong(), // labelPrimary
                    Color(0xFF4B586BL).value.toLong(), // labelSecondary
                    Color(0xEBF5F7FAL).value.toLong(), // labelHalo
                    Color(0xFF164E7AL).value.toLong(), // labelWater
                    Color(0xFF0E6647L).value.toLong(), // labelPark
                    Color(0xFF3E4C60L).value.toLong(), // labelTransit
                    Color(0xDBD9531EL).value.toLong(), // frontierStroke
                    Color(0x33E05A22L).value.toLong(), // frontierHalo
                    Color(0x1F5B6678L).value.toLong(), // reliefShadow
                    Color(0x42FFFFFFL).value.toLong(), // reliefHighlight
                    Color(0x1FCBD5E1L).value.toLong(), // reliefTintHigh
                    Color(0xFF0D1117L).value.toLong(), // track
                    Color(0xFF0052E6L).value.toLong(), // plannedRoute
                    Color(0xF2FFFFFFL).value.toLong(), // routeCasing
                    Color(0xB864748BL).value.toLong(), // routeAlt
                    Color(0xFF0052E6L).value.toLong(), // pinFill
                    Color(0xFFFFFFFFL).value.toLong(), // pinInk
                    Color(0xFFFFFFFFL).value.toLong(), // pinBorder
                ),
                hexStrings = arrayOf(
                    "#D8E4F438", // fogHex
                    "#D8E4F4", // fogHexRgb
                    "#FFFFFF", // fogCloudMacro
                    "#F4F8FD", // fogCloudWisp
                    "#FFFFFF", // fogCloudRim
                    "#FFFFFF", // fogCloudSunlitCrest
                    "#EEF4FC", // fogCloudMidtoneBody
                    "#C2D3E8", // fogCloudShadedUnderbelly
                    "#E05A22", // fogFrontierBloom
                    "#0E7A5529", // privacyZoneHex
                    "#F5F3EE", // ground
                    "#EEEBE4", // landuseResidential
                    "#E7E5DF", // landuseIndustrial
                    "#B8D8BD", // forest
                    "#9EC4A6", // forestOutline
                    "#D1E8D3", // park
                    "#E2F0DC", // grass
                    "#EFECE3", // sand
                    "#B2D5F0", // water
                    "#7BA8CE", // waterStroke
                    "#D4EAFB", // waterShallowRim
                    "#6D9AC2", // waterDepthShadow
                    "#E2DDD3", // building
                    "#EAE5DA", // buildingLow
                    "#E2DDD3", // buildingMid
                    "#F1EEE8", // buildingHigh
                    "#1A2230", // buildingShadow
                    "#CFC9BC", // buildingOutline
                    "#F9E5B7", // roadMotorway
                    "#D6BC85", // roadMotorwayCasing
                    "#FDF6E3", // roadPrimary
                    "#DDD3BC", // roadPrimaryCasing
                    "#FFFFFF", // roadFill
                    "#D5D2C9", // roadCasing
                    "#FAF9F6", // roadMinor
                    "#E2E7EE", // roadMinorCasing
                    "#F3F1EC", // roadService
                    "#B8AEA0", // path
                    "#0E7A55", // cycleway
                    "#A8B3C2", // rail
                    "#B4BFCE", // bridgeCasing
                    "#000000", // bridgeShadow
                    "#FFF9EE", // lightSun
                    "#E6E1D5", // reliefTerrace
                    "#EAF0F8", // skyHorizonTop
                    "#7C5A3C", // contour
                    "#161E29", // labelPrimary
                    "#4B586B", // labelSecondary
                    "#F5F7FA", // labelHalo
                    "#164E7A", // labelWater
                    "#0E6647", // labelPark
                    "#3E4C60", // labelTransit
                    "#D9531E", // frontierStroke
                    "#E05A2233", // frontierHaloHex
                    "#5B6678", // reliefShadow
                    "#FFFFFF", // reliefHighlight
                    "#CBD5E1", // reliefTintHigh
                    "#0D1117", // track
                    "#0052E6", // plannedRoute
                    "#FFFFFF", // routeCasing
                    "#64748B", // routeAlt
                    "#0052E6", // pinFill
                    "#FFFFFF", // pinInk
                    "#FFFFFF", // pinBorder
                ),
                alphas = floatArrayOf(
                    0.219608f, // fogAlpha
                    0.960784f, // fogCloudMacroAlpha
                    0.721569f, // fogCloudWispAlpha
                    0.341176f, // fogCloudRimAlpha
                    1.000000f, // fogCloudSunlitCrestAlpha
                    1.000000f, // fogCloudMidtoneBodyAlpha
                    1.000000f, // fogCloudShadedUnderbellyAlpha
                    0.141176f, // fogFrontierBloomAlpha
                    0.160784f, // privacyZoneAlpha
                    0.219608f, // forestOutlineAlpha
                    0.478431f, // waterShallowRimAlpha
                    0.239216f, // waterDepthShadowAlpha
                    0.090196f, // buildingShadowAlpha
                    1.000000f, // buildingOutlineAlpha
                    0.749020f, // roadServiceAlpha
                    0.901961f, // cyclewayAlpha
                    0.141176f, // bridgeShadowAlpha
                    1.000000f, // reliefTerraceAlpha
                    0.850980f, // skyHorizonTopAlpha
                    1.000000f, // contourAlpha
                    0.921569f, // labelHaloAlpha
                    0.858824f, // frontierStrokeAlpha
                    0.200000f, // frontierHaloAlpha
                    0.121569f, // reliefShadowAlpha
                    0.258824f, // reliefHighlightAlpha
                    0.121569f, // reliefTintHighAlpha
                    0.949020f, // routeCasingAlpha
                    0.721569f, // routeAltAlpha
                ),
                scalars = floatArrayOf(
                    0.0f, // hexInteriorOpacity
                    5.5f, // routeWidth
                    10.0f, // routeCasingWidth
                    0.7f, // frontierWidthZ10
                    0.9f, // frontierWidthZ12
                    1.1f, // frontierWidthZ14
                    1.25f, // frontierWidthZ15
                    1.4f, // frontierWidthZ17
                    0.38f, // hexFacetWidthMin
                    0.5f, // hexFacetWidthMax
                    13.5f, // hexFacetMinZoom
                    0.075f, // hexFacetOpacity
                    2.05f, // frontierMiterLimit
                    0.34f, // cloudClearingThreshold
                    0.3f, // cloudClearingSoftness
                    0.022f, // cloudCoverageBias
                    0.22f, // cloudTroughAlphaFloor
                    1.03f, // cloudPuffRadiusScale
                    0.78f, // cloudCanopySaturationH
                    1.08f, // cloudPuffContrast
                    1.12f, // cloudUnderbellyStrength
                    1.12f, // cloudLightingGain
                    1.35f, // cloudShadowOpacityScale
                    3.5f, // cloudShadowOffsetCells
                    0.74f, // cloudCrownHeightThreshold
                    58.0f, // cloudDeckBaseHeightM
                    24.0f, // cloudDeckThicknessM
                    54.0f, // buildingMaxHeightM
                    68.0f, // cloudAmphitheaterInsetMacroM
                    96.0f, // cloudAmphitheaterInsetUpperM
                    0.25f, // cloudCollar3dOpacityRatio
                    0.9f, // cloudCrownOpacity
                    0.38f, // routeXrayOpacity
                ),
                routeSolid = true,
                cloudParallaxLayers = 3,
            ),
            preset = TvVisualPreset.ALABASTER,
            isDarkAppearance = false,
        )

        val AlabasterDark = TvTheme(
            mode = TvThemeMode.AtlasDark,
            colors = TvColorTokens(
                longArrayOf(
                    Color(0xFF11151EL).value.toLong(), // surfaceAtlasCard
                    Color(0xFF090B10L).value.toLong(), // surfaceAtlasDock
                    Color(0xFF090B10L).value.toLong(), // surfaceBase
                    Color(0xFF090B10L).value.toLong(), // surfaceCanvas
                    Color(0xFF11151EL).value.toLong(), // surfaceCard
                    Color(0xFF11151EL).value.toLong(), // surfaceDock
                    Color(0xFF181E2AL).value.toLong(), // surfaceElevated
                    Color(0xC711151EL).value.toLong(), // surfaceGlass
                    Color(0x1CFFFFFFL).value.toLong(), // surfaceGlassBorder
                    Color(0x2EFFFFFFL).value.toLong(), // surfaceGlassSpecular
                    Color(0x1CFFFFFFL).value.toLong(), // surfaceGlassStroke
                    Color(0xFF090B10L).value.toLong(), // surfaceHudBase
                    Color(0xFF11151EL).value.toLong(), // surfaceHudCard
                    Color(0xFFF3F6FAL).value.toLong(), // surfaceInversePill
                    Color(0xFF11151EL).value.toLong(), // surfacePrimary
                    Color(0xA3020408L).value.toLong(), // surfaceScrim
                    Color(0xFF0D1017L).value.toLong(), // surfaceSunken
                    Color(0x12FFFFFFL).value.toLong(), // borderAtlasSubtle
                    Color(0x29FFFFFFL).value.toLong(), // borderControl
                    Color(0xFF4F95FFL).value.toLong(), // borderFocus
                    Color(0x12FFFFFFL).value.toLong(), // borderSeparator
                    Color(0x29FFFFFFL).value.toLong(), // borderStrong
                    Color(0x12FFFFFFL).value.toLong(), // borderSubtle
                    Color(0xFF4E586BL).value.toLong(), // inkDisabled
                    Color(0xFF090B10L).value.toLong(), // inkInverse
                    Color(0xFF8591A6L).value.toLong(), // inkMuted
                    Color(0xFF061021L).value.toLong(), // inkOnAccent
                    Color(0xFFF3F6FAL).value.toLong(), // inkPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // inkSecondary
                    Color(0xFF8591A6L).value.toLong(), // inkTertiary
                    Color(0xFFFBBF24L).value.toLong(), // accentAmber
                    Color(0xFFFBBF24L).value.toLong(), // accentAmberBorder
                    Color(0xFF090B10L).value.toLong(), // accentAmberInk
                    Color(0xFF2D220DL).value.toLong(), // accentAmberTint
                    Color(0xFF101E38L).value.toLong(), // accentCobaltTint
                    Color(0xFF4F95FFL).value.toLong(), // accentCorridor
                    Color(0xE02DD4BFL).value.toLong(), // accentFogFrontier
                    Color(0x3D2DD4BFL).value.toLong(), // accentFogGlow
                    Color(0xFF4F95FFL).value.toLong(), // accentPrimary
                    Color(0xFF3A80EBL).value.toLong(), // accentPrimaryPressed
                    Color(0x264F95FFL).value.toLong(), // accentPrimarySoft
                    Color(0x264F95FFL).value.toLong(), // accentPrimaryTint
                    Color(0xFF34D399L).value.toLong(), // accentRecordGreen
                    Color(0xFF0F2921L).value.toLong(), // accentRecordGreenTint
                    Color(0xBF647896L).value.toLong(), // accentRouteAlt
                    Color(0xF2090B10L).value.toLong(), // accentRouteCasing
                    Color(0xFF5CA0FFL).value.toLong(), // accentRoutePrimary
                    Color(0xFF2DD4BFL).value.toLong(), // accentSecondary
                    Color(0x242DD4BFL).value.toLong(), // accentSecondarySoft
                    Color(0xFFFB7185L).value.toLong(), // accentTimerRed
                    Color(0xFF32151CL).value.toLong(), // accentTimerRedTint
                    Color(0xFFFB7185L).value.toLong(), // statusDanger
                    Color(0x26FB7185L).value.toLong(), // statusDangerSoft
                    Color(0xFF34D399L).value.toLong(), // statusOk
                    Color(0x2434D399L).value.toLong(), // statusOkSoft
                    Color(0xFFFBBF24L).value.toLong(), // statusWarn
                    Color(0x26FBBF24L).value.toLong(), // statusWarnSoft
                    Color(0xFFFB7185L).value.toLong(), // hudClimbHigh
                    Color(0xFF4F95FFL).value.toLong(), // hudClimbLow
                    Color(0xFFFBBF24L).value.toLong(), // hudClimbMed
                    Color(0xFF061021L).value.toLong(), // hudManeuverArrow
                    Color(0xFF4F95FFL).value.toLong(), // hudManeuverBg
                    Color(0xFF061021L).value.toLong(), // hudManeuverInk
                    Color(0xFF2DD4BFL).value.toLong(), // hudMetricAccent
                    Color(0xFFFB7185L).value.toLong(), // hudTimerAccent
                    Color(0xFFFB7185L).value.toLong(), // hudTimerRed
                    Color(0xFF34D399L).value.toLong(), // wearOk
                    Color(0x2434D399L).value.toLong(), // wearOkTint
                    Color(0xFFFB7185L).value.toLong(), // wearOverdue
                    Color(0x26FB7185L).value.toLong(), // wearOverdueTint
                    Color(0xFFFBBF24L).value.toLong(), // wearSoon
                    Color(0x26FBBF24L).value.toLong(), // wearSoonTint
                    Color(0xFF06080EL).value.toLong(), // mapBridgeCasing
                    Color(0x52000000L).value.toLong(), // mapBridgeShadow
                    Color(0xFF1C263AL).value.toLong(), // mapBuilding
                    Color(0xFF25324BL).value.toLong(), // mapBuildingHigh
                    Color(0xFF161E2EL).value.toLong(), // mapBuildingLow
                    Color(0xFF1C263AL).value.toLong(), // mapBuildingMid
                    Color(0xA62E3D59L).value.toLong(), // mapBuildingOutline
                    Color(0x61020409L).value.toLong(), // mapBuildingShadow
                    Color(0xFF8AB4E8L).value.toLong(), // mapContour
                    Color(0xFF4F95FFL).value.toLong(), // mapCorridorStroke
                    Color(0xC72DD4BFL).value.toLong(), // mapCycleway
                    Color(0x5C050914L).value.toLong(), // mapFog
                    Color(0xED7492C4L).value.toLong(), // mapFogCloudMacro
                    Color(0xFF17233BL).value.toLong(), // mapFogCloudMidtoneBody
                    Color(0x5246618FL).value.toLong(), // mapFogCloudRim
                    Color(0xFF0D1528L).value.toLong(), // mapFogCloudShadedUnderbelly
                    Color(0xFF35496EL).value.toLong(), // mapFogCloudSunlitCrest
                    Color(0xAD5272A8L).value.toLong(), // mapFogCloudWisp
                    Color(0x5C050914L).value.toLong(), // mapFogFill
                    Color(0xE02DD4BFL).value.toLong(), // mapFogFrontier
                    Color(0x332DD4BFL).value.toLong(), // mapFogFrontierBloom
                    Color(0xFF0D1F1AL).value.toLong(), // mapForest
                    Color(0x471D3B32L).value.toLong(), // mapForestOutline
                    Color(0x3D2DD4BFL).value.toLong(), // mapFrontierHalo
                    Color(0xE02DD4BFL).value.toLong(), // mapFrontierStroke
                    Color(0xFF142922L).value.toLong(), // mapGrass
                    Color(0xFF0D121DL).value.toLong(), // mapGround
                    Color(0xEB090B10L).value.toLong(), // mapLabelHalo
                    Color(0xFF5ED4A8L).value.toLong(), // mapLabelPark
                    Color(0xFFE6ECF5L).value.toLong(), // mapLabelPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // mapLabelSecondary
                    Color(0xFFA6B4C9L).value.toLong(), // mapLabelTransit
                    Color(0xFF76BCEFL).value.toLong(), // mapLabelWater
                    Color(0xFF0D121DL).value.toLong(), // mapLand
                    Color(0xFF0F1420L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFF111726L).value.toLong(), // mapLanduseResidential
                    Color(0xFF8AB4F8L).value.toLong(), // mapLightSun
                    Color(0xFF122721L).value.toLong(), // mapPark
                    Color(0xFF2E4152L).value.toLong(), // mapPath
                    Color(0xFF090B10L).value.toLong(), // mapPinBorder
                    Color(0xFF4F95FFL).value.toLong(), // mapPinFill
                    Color(0xFF061021L).value.toLong(), // mapPinInk
                    Color(0xFF5CA0FFL).value.toLong(), // mapPlannedRoute
                    Color(0x2E2DD4BFL).value.toLong(), // mapPrivacyZone
                    Color(0xFF2B3548L).value.toLong(), // mapRail
                    Color(0xFF8AB4E8L).value.toLong(), // mapReliefContour
                    Color(0x24475D85L).value.toLong(), // mapReliefHighlight
                    Color(0x52020408L).value.toLong(), // mapReliefShadow
                    Color(0xFF182336L).value.toLong(), // mapReliefTerrace
                    Color(0x2423324DL).value.toLong(), // mapReliefTintHigh
                    Color(0xFF0C111CL).value.toLong(), // mapRoadCasing
                    Color(0xFF212C40L).value.toLong(), // mapRoadFill
                    Color(0xFF212C40L).value.toLong(), // mapRoadMajor
                    Color(0xFF182030L).value.toLong(), // mapRoadMinor
                    Color(0xFF0C1018L).value.toLong(), // mapRoadMinorCasing
                    Color(0xFF33415CL).value.toLong(), // mapRoadMotorway
                    Color(0xFF080C15L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFF28344BL).value.toLong(), // mapRoadPrimary
                    Color(0xFF0A0E18L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xB0131A28L).value.toLong(), // mapRoadService
                    Color(0xF2090B10L).value.toLong(), // mapRouteCasing
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteHighlight
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteStroke
                    Color(0xFF1A1E26L).value.toLong(), // mapSand
                    Color(0xEB0B1324L).value.toLong(), // mapSkyHorizonTop
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrack
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrackActive
                    Color(0xFF0C2038L).value.toLong(), // mapWater
                    Color(0x52061326L).value.toLong(), // mapWaterDepthShadow
                    Color(0x7A183B63L).value.toLong(), // mapWaterShallowRim
                    Color(0xFF245180L).value.toLong(), // mapWaterStroke
                ),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.48f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.42f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                packedColors = longArrayOf(
                    Color(0x5C050914L).value.toLong(), // fog
                    Color(0xED7492C4L).value.toLong(), // fogCloudMacro
                    Color(0xAD5272A8L).value.toLong(), // fogCloudWisp
                    Color(0x5246618FL).value.toLong(), // fogCloudRim
                    Color(0xFF35496EL).value.toLong(), // fogCloudSunlitCrest
                    Color(0xFF17233BL).value.toLong(), // fogCloudMidtoneBody
                    Color(0xFF0D1528L).value.toLong(), // fogCloudShadedUnderbelly
                    Color(0x332DD4BFL).value.toLong(), // fogFrontierBloom
                    Color(0x2E2DD4BFL).value.toLong(), // privacyZone
                    Color(0xFF5CA0FFL).value.toLong(), // routeHighlight
                    Color(0xFF4F95FFL).value.toLong(), // corridorStroke
                    Color(0xFF0D121DL).value.toLong(), // ground
                    Color(0xFF111726L).value.toLong(), // landuseResidential
                    Color(0xFF0F1420L).value.toLong(), // landuseIndustrial
                    Color(0xFF0D1F1AL).value.toLong(), // forest
                    Color(0x471D3B32L).value.toLong(), // forestOutline
                    Color(0xFF122721L).value.toLong(), // park
                    Color(0xFF142922L).value.toLong(), // grass
                    Color(0xFF1A1E26L).value.toLong(), // sand
                    Color(0xFF0C2038L).value.toLong(), // water
                    Color(0xFF245180L).value.toLong(), // waterStroke
                    Color(0x7A183B63L).value.toLong(), // waterShallowRim
                    Color(0x52061326L).value.toLong(), // waterDepthShadow
                    Color(0xFF1C263AL).value.toLong(), // building
                    Color(0xFF161E2EL).value.toLong(), // buildingLow
                    Color(0xFF1C263AL).value.toLong(), // buildingMid
                    Color(0xFF25324BL).value.toLong(), // buildingHigh
                    Color(0x61020409L).value.toLong(), // buildingShadow
                    Color(0xA62E3D59L).value.toLong(), // buildingOutline
                    Color(0xFF33415CL).value.toLong(), // roadMotorway
                    Color(0xFF080C15L).value.toLong(), // roadMotorwayCasing
                    Color(0xFF28344BL).value.toLong(), // roadPrimary
                    Color(0xFF0A0E18L).value.toLong(), // roadPrimaryCasing
                    Color(0xFF212C40L).value.toLong(), // roadFill
                    Color(0xFF0C111CL).value.toLong(), // roadCasing
                    Color(0xFF182030L).value.toLong(), // roadMinor
                    Color(0xFF0C1018L).value.toLong(), // roadMinorCasing
                    Color(0xB0131A28L).value.toLong(), // roadService
                    Color(0xFF2E4152L).value.toLong(), // path
                    Color(0xC72DD4BFL).value.toLong(), // cycleway
                    Color(0xFF2B3548L).value.toLong(), // rail
                    Color(0xFF06080EL).value.toLong(), // bridgeCasing
                    Color(0x52000000L).value.toLong(), // bridgeShadow
                    Color(0xFF8AB4F8L).value.toLong(), // lightSun
                    Color(0xFF182336L).value.toLong(), // reliefTerrace
                    Color(0xEB0B1324L).value.toLong(), // skyHorizonTop
                    Color(0xFF8AB4E8L).value.toLong(), // contour
                    Color(0xFFE6ECF5L).value.toLong(), // labelPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // labelSecondary
                    Color(0xEB090B10L).value.toLong(), // labelHalo
                    Color(0xFF76BCEFL).value.toLong(), // labelWater
                    Color(0xFF5ED4A8L).value.toLong(), // labelPark
                    Color(0xFFA6B4C9L).value.toLong(), // labelTransit
                    Color(0xE02DD4BFL).value.toLong(), // frontierStroke
                    Color(0x3D2DD4BFL).value.toLong(), // frontierHalo
                    Color(0x52020408L).value.toLong(), // reliefShadow
                    Color(0x24475D85L).value.toLong(), // reliefHighlight
                    Color(0x2423324DL).value.toLong(), // reliefTintHigh
                    Color(0xFFF3F6FAL).value.toLong(), // track
                    Color(0xFF5CA0FFL).value.toLong(), // plannedRoute
                    Color(0xF2090B10L).value.toLong(), // routeCasing
                    Color(0xBF647896L).value.toLong(), // routeAlt
                    Color(0xFF4F95FFL).value.toLong(), // pinFill
                    Color(0xFF061021L).value.toLong(), // pinInk
                    Color(0xFF090B10L).value.toLong(), // pinBorder
                ),
                hexStrings = arrayOf(
                    "#0509145C", // fogHex
                    "#050914", // fogHexRgb
                    "#7492C4", // fogCloudMacro
                    "#5272A8", // fogCloudWisp
                    "#46618F", // fogCloudRim
                    "#35496E", // fogCloudSunlitCrest
                    "#17233B", // fogCloudMidtoneBody
                    "#0D1528", // fogCloudShadedUnderbelly
                    "#2DD4BF", // fogFrontierBloom
                    "#2DD4BF2E", // privacyZoneHex
                    "#0D121D", // ground
                    "#111726", // landuseResidential
                    "#0F1420", // landuseIndustrial
                    "#0D1F1A", // forest
                    "#1D3B32", // forestOutline
                    "#122721", // park
                    "#142922", // grass
                    "#1A1E26", // sand
                    "#0C2038", // water
                    "#245180", // waterStroke
                    "#183B63", // waterShallowRim
                    "#061326", // waterDepthShadow
                    "#1C263A", // building
                    "#161E2E", // buildingLow
                    "#1C263A", // buildingMid
                    "#25324B", // buildingHigh
                    "#020409", // buildingShadow
                    "#2E3D59", // buildingOutline
                    "#33415C", // roadMotorway
                    "#080C15", // roadMotorwayCasing
                    "#28344B", // roadPrimary
                    "#0A0E18", // roadPrimaryCasing
                    "#212C40", // roadFill
                    "#0C111C", // roadCasing
                    "#182030", // roadMinor
                    "#0C1018", // roadMinorCasing
                    "#131A28", // roadService
                    "#2E4152", // path
                    "#2DD4BF", // cycleway
                    "#2B3548", // rail
                    "#06080E", // bridgeCasing
                    "#000000", // bridgeShadow
                    "#8AB4F8", // lightSun
                    "#182336", // reliefTerrace
                    "#0B1324", // skyHorizonTop
                    "#8AB4E8", // contour
                    "#E6ECF5", // labelPrimary
                    "#9AA5B8", // labelSecondary
                    "#090B10", // labelHalo
                    "#76BCEF", // labelWater
                    "#5ED4A8", // labelPark
                    "#A6B4C9", // labelTransit
                    "#2DD4BF", // frontierStroke
                    "#2DD4BF3D", // frontierHaloHex
                    "#020408", // reliefShadow
                    "#475D85", // reliefHighlight
                    "#23324D", // reliefTintHigh
                    "#F3F6FA", // track
                    "#5CA0FF", // plannedRoute
                    "#090B10", // routeCasing
                    "#647896", // routeAlt
                    "#4F95FF", // pinFill
                    "#061021", // pinInk
                    "#090B10", // pinBorder
                ),
                alphas = floatArrayOf(
                    0.360784f, // fogAlpha
                    0.929412f, // fogCloudMacroAlpha
                    0.678431f, // fogCloudWispAlpha
                    0.321569f, // fogCloudRimAlpha
                    1.000000f, // fogCloudSunlitCrestAlpha
                    1.000000f, // fogCloudMidtoneBodyAlpha
                    1.000000f, // fogCloudShadedUnderbellyAlpha
                    0.200000f, // fogFrontierBloomAlpha
                    0.180392f, // privacyZoneAlpha
                    0.278431f, // forestOutlineAlpha
                    0.478431f, // waterShallowRimAlpha
                    0.321569f, // waterDepthShadowAlpha
                    0.380392f, // buildingShadowAlpha
                    0.650980f, // buildingOutlineAlpha
                    0.690196f, // roadServiceAlpha
                    0.780392f, // cyclewayAlpha
                    0.321569f, // bridgeShadowAlpha
                    1.000000f, // reliefTerraceAlpha
                    0.921569f, // skyHorizonTopAlpha
                    1.000000f, // contourAlpha
                    0.921569f, // labelHaloAlpha
                    0.878431f, // frontierStrokeAlpha
                    0.239216f, // frontierHaloAlpha
                    0.321569f, // reliefShadowAlpha
                    0.141176f, // reliefHighlightAlpha
                    0.141176f, // reliefTintHighAlpha
                    0.949020f, // routeCasingAlpha
                    0.749020f, // routeAltAlpha
                ),
                scalars = floatArrayOf(
                    0.0f, // hexInteriorOpacity
                    5.5f, // routeWidth
                    10.0f, // routeCasingWidth
                    0.7f, // frontierWidthZ10
                    0.9f, // frontierWidthZ12
                    1.1f, // frontierWidthZ14
                    1.25f, // frontierWidthZ15
                    1.4f, // frontierWidthZ17
                    0.38f, // hexFacetWidthMin
                    0.5f, // hexFacetWidthMax
                    13.5f, // hexFacetMinZoom
                    0.075f, // hexFacetOpacity
                    2.05f, // frontierMiterLimit
                    0.34f, // cloudClearingThreshold
                    0.3f, // cloudClearingSoftness
                    0.022f, // cloudCoverageBias
                    0.22f, // cloudTroughAlphaFloor
                    1.03f, // cloudPuffRadiusScale
                    0.78f, // cloudCanopySaturationH
                    1.08f, // cloudPuffContrast
                    1.12f, // cloudUnderbellyStrength
                    1.12f, // cloudLightingGain
                    1.35f, // cloudShadowOpacityScale
                    3.5f, // cloudShadowOffsetCells
                    0.74f, // cloudCrownHeightThreshold
                    58.0f, // cloudDeckBaseHeightM
                    24.0f, // cloudDeckThicknessM
                    54.0f, // buildingMaxHeightM
                    68.0f, // cloudAmphitheaterInsetMacroM
                    96.0f, // cloudAmphitheaterInsetUpperM
                    0.25f, // cloudCollar3dOpacityRatio
                    0.9f, // cloudCrownOpacity
                    0.38f, // routeXrayOpacity
                ),
                routeSolid = true,
                cloudParallaxLayers = 3,
            ),
            preset = TvVisualPreset.ALABASTER,
            isDarkAppearance = true,
        )

        val AlabasterSunlightHud = TvTheme(
            mode = TvThemeMode.SunlightHud,
            colors = TvColorTokens(
                longArrayOf(
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceAtlasCard
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceAtlasDock
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceBase
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceCanvas
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceCard
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceDock
                    Color(0xFFF2F4F8L).value.toLong(), // surfaceElevated
                    Color(0xFAFFFFFFL).value.toLong(), // surfaceGlass
                    Color(0x3D000000L).value.toLong(), // surfaceGlassBorder
                    Color(0x00FFFFFFL).value.toLong(), // surfaceGlassSpecular
                    Color(0x3D000000L).value.toLong(), // surfaceGlassStroke
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceHudBase
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceHudCard
                    Color(0xFF000000L).value.toLong(), // surfaceInversePill
                    Color(0xFFFFFFFFL).value.toLong(), // surfacePrimary
                    Color(0x8C000000L).value.toLong(), // surfaceScrim
                    Color(0xFFEEF1F6L).value.toLong(), // surfaceSunken
                    Color(0x2E000000L).value.toLong(), // borderAtlasSubtle
                    Color(0xFF000000L).value.toLong(), // borderControl
                    Color(0xFF002A80L).value.toLong(), // borderFocus
                    Color(0x2E000000L).value.toLong(), // borderSeparator
                    Color(0xFF000000L).value.toLong(), // borderStrong
                    Color(0x2E000000L).value.toLong(), // borderSubtle
                    Color(0xFF6B7280L).value.toLong(), // inkDisabled
                    Color(0xFFFFFFFFL).value.toLong(), // inkInverse
                    Color(0xFF2D3542L).value.toLong(), // inkMuted
                    Color(0xFFFFFFFFL).value.toLong(), // inkOnAccent
                    Color(0xFF000000L).value.toLong(), // inkPrimary
                    Color(0xFF1E242EL).value.toLong(), // inkSecondary
                    Color(0xFF2D3542L).value.toLong(), // inkTertiary
                    Color(0xFF7C3F00L).value.toLong(), // accentAmber
                    Color(0xFF000000L).value.toLong(), // accentAmberBorder
                    Color(0xFF000000L).value.toLong(), // accentAmberInk
                    Color(0xFFFCEEE7L).value.toLong(), // accentAmberTint
                    Color(0xFFE6EFFCL).value.toLong(), // accentCobaltTint
                    Color(0xFF002A80L).value.toLong(), // accentCorridor
                    Color(0xFF002A80L).value.toLong(), // accentFogFrontier
                    Color(0x2E002A80L).value.toLong(), // accentFogGlow
                    Color(0xFF002A80L).value.toLong(), // accentPrimary
                    Color(0xFF001C59L).value.toLong(), // accentPrimaryPressed
                    Color(0x24002A80L).value.toLong(), // accentPrimarySoft
                    Color(0x24002A80L).value.toLong(), // accentPrimaryTint
                    Color(0xFF004D33L).value.toLong(), // accentRecordGreen
                    Color(0xFFE5F3EEL).value.toLong(), // accentRecordGreenTint
                    Color(0xE6374151L).value.toLong(), // accentRouteAlt
                    Color(0xFFFFFFFFL).value.toLong(), // accentRouteCasing
                    Color(0xFF002A80L).value.toLong(), // accentRoutePrimary
                    Color(0xFF9A3400L).value.toLong(), // accentSecondary
                    Color(0x249A3400L).value.toLong(), // accentSecondarySoft
                    Color(0xFF7A0012L).value.toLong(), // accentTimerRed
                    Color(0xFFFBE8EBL).value.toLong(), // accentTimerRedTint
                    Color(0xFF7A0012L).value.toLong(), // statusDanger
                    Color(0x247A0012L).value.toLong(), // statusDangerSoft
                    Color(0xFF004D33L).value.toLong(), // statusOk
                    Color(0x24004D33L).value.toLong(), // statusOkSoft
                    Color(0xFF7C3F00L).value.toLong(), // statusWarn
                    Color(0x267C3F00L).value.toLong(), // statusWarnSoft
                    Color(0xFF7A0012L).value.toLong(), // hudClimbHigh
                    Color(0xFF002A80L).value.toLong(), // hudClimbLow
                    Color(0xFF7C3F00L).value.toLong(), // hudClimbMed
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverArrow
                    Color(0xFF002A80L).value.toLong(), // hudManeuverBg
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverInk
                    Color(0xFF9A3400L).value.toLong(), // hudMetricAccent
                    Color(0xFF7A0012L).value.toLong(), // hudTimerAccent
                    Color(0xFF7A0012L).value.toLong(), // hudTimerRed
                    Color(0xFF004D33L).value.toLong(), // wearOk
                    Color(0x24004D33L).value.toLong(), // wearOkTint
                    Color(0xFF7A0012L).value.toLong(), // wearOverdue
                    Color(0x247A0012L).value.toLong(), // wearOverdueTint
                    Color(0xFF7C3F00L).value.toLong(), // wearSoon
                    Color(0x267C3F00L).value.toLong(), // wearSoonTint
                    Color(0xFF64748BL).value.toLong(), // mapBridgeCasing
                    Color(0x00000000L).value.toLong(), // mapBridgeShadow
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuilding
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuildingHigh
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuildingLow
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuildingMid
                    Color(0xFFAEB9C7L).value.toLong(), // mapBuildingOutline
                    Color(0x00000000L).value.toLong(), // mapBuildingShadow
                    Color(0x8C6B7280L).value.toLong(), // mapContour
                    Color(0xFF002A80L).value.toLong(), // mapCorridorStroke
                    Color(0xFF0B6B46L).value.toLong(), // mapCycleway
                    Color(0x94D5DCE6L).value.toLong(), // mapFog
                    Color(0x00000000L).value.toLong(), // mapFogCloudMacro
                    Color(0x00000000L).value.toLong(), // mapFogCloudMidtoneBody
                    Color(0x00000000L).value.toLong(), // mapFogCloudRim
                    Color(0x00000000L).value.toLong(), // mapFogCloudShadedUnderbelly
                    Color(0x00000000L).value.toLong(), // mapFogCloudSunlitCrest
                    Color(0x00000000L).value.toLong(), // mapFogCloudWisp
                    Color(0x94D5DCE6L).value.toLong(), // mapFogFill
                    Color(0xFF002A80L).value.toLong(), // mapFogFrontier
                    Color(0x00000000L).value.toLong(), // mapFogFrontierBloom
                    Color(0xFFCBE0CCL).value.toLong(), // mapForest
                    Color(0x00000000L).value.toLong(), // mapForestOutline
                    Color(0x2E002A80L).value.toLong(), // mapFrontierHalo
                    Color(0xFF002A80L).value.toLong(), // mapFrontierStroke
                    Color(0xFFE5F1E5L).value.toLong(), // mapGrass
                    Color(0xFFFFFFFFL).value.toLong(), // mapGround
                    Color(0xF5FFFFFFL).value.toLong(), // mapLabelHalo
                    Color(0xFF004D33L).value.toLong(), // mapLabelPark
                    Color(0xFF000000L).value.toLong(), // mapLabelPrimary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelSecondary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelTransit
                    Color(0xFF003D73L).value.toLong(), // mapLabelWater
                    Color(0xFFFFFFFFL).value.toLong(), // mapLand
                    Color(0xFFEDF0F5L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFF4F6F9L).value.toLong(), // mapLanduseResidential
                    Color(0xFFFFFFFFL).value.toLong(), // mapLightSun
                    Color(0xFFDCEBDCL).value.toLong(), // mapPark
                    Color(0xFF7C8798L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF002A80L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF002A80L).value.toLong(), // mapPlannedRoute
                    Color(0x29004D33L).value.toLong(), // mapPrivacyZone
                    Color(0xFF7B8594L).value.toLong(), // mapRail
                    Color(0x8C6B7280L).value.toLong(), // mapReliefContour
                    Color(0x4DFFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x24374151L).value.toLong(), // mapReliefShadow
                    Color(0x00000000L).value.toLong(), // mapReliefTerrace
                    Color(0x1ACBD5E1L).value.toLong(), // mapReliefTintHigh
                    Color(0xFFB4BFCDL).value.toLong(), // mapRoadCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMajor
                    Color(0xFFE5E9F0L).value.toLong(), // mapRoadMinor
                    Color(0xFFC2CBD6L).value.toLong(), // mapRoadMinorCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMotorway
                    Color(0xFF94A3B8L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadPrimary
                    Color(0xFFA3B1C2L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xBFEEF1F6L).value.toLong(), // mapRoadService
                    Color(0xFFFFFFFFL).value.toLong(), // mapRouteCasing
                    Color(0xFF002A80L).value.toLong(), // mapRouteHighlight
                    Color(0xFF002A80L).value.toLong(), // mapRouteStroke
                    Color(0xFFF0EFE7L).value.toLong(), // mapSand
                    Color(0x00000000L).value.toLong(), // mapSkyHorizonTop
                    Color(0xFF000000L).value.toLong(), // mapTrack
                    Color(0xFF000000L).value.toLong(), // mapTrackActive
                    Color(0xFFB3D4F0L).value.toLong(), // mapWater
                    Color(0x00000000L).value.toLong(), // mapWaterDepthShadow
                    Color(0x00000000L).value.toLong(), // mapWaterShallowRim
                    Color(0xFF79B4E2L).value.toLong(), // mapWaterStroke
                ),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                packedColors = longArrayOf(
                    Color(0x94D5DCE6L).value.toLong(), // fog
                    Color(0x00000000L).value.toLong(), // fogCloudMacro
                    Color(0x00000000L).value.toLong(), // fogCloudWisp
                    Color(0x00000000L).value.toLong(), // fogCloudRim
                    Color(0x00000000L).value.toLong(), // fogCloudSunlitCrest
                    Color(0x00000000L).value.toLong(), // fogCloudMidtoneBody
                    Color(0x00000000L).value.toLong(), // fogCloudShadedUnderbelly
                    Color(0x00000000L).value.toLong(), // fogFrontierBloom
                    Color(0x29004D33L).value.toLong(), // privacyZone
                    Color(0xFF002A80L).value.toLong(), // routeHighlight
                    Color(0xFF002A80L).value.toLong(), // corridorStroke
                    Color(0xFFFFFFFFL).value.toLong(), // ground
                    Color(0xFFF4F6F9L).value.toLong(), // landuseResidential
                    Color(0xFFEDF0F5L).value.toLong(), // landuseIndustrial
                    Color(0xFFCBE0CCL).value.toLong(), // forest
                    Color(0x00000000L).value.toLong(), // forestOutline
                    Color(0xFFDCEBDCL).value.toLong(), // park
                    Color(0xFFE5F1E5L).value.toLong(), // grass
                    Color(0xFFF0EFE7L).value.toLong(), // sand
                    Color(0xFFB3D4F0L).value.toLong(), // water
                    Color(0xFF79B4E2L).value.toLong(), // waterStroke
                    Color(0x00000000L).value.toLong(), // waterShallowRim
                    Color(0x00000000L).value.toLong(), // waterDepthShadow
                    Color(0xFFD8DFE8L).value.toLong(), // building
                    Color(0xFFD8DFE8L).value.toLong(), // buildingLow
                    Color(0xFFD8DFE8L).value.toLong(), // buildingMid
                    Color(0xFFD8DFE8L).value.toLong(), // buildingHigh
                    Color(0x00000000L).value.toLong(), // buildingShadow
                    Color(0xFFAEB9C7L).value.toLong(), // buildingOutline
                    Color(0xFFFFFFFFL).value.toLong(), // roadMotorway
                    Color(0xFF94A3B8L).value.toLong(), // roadMotorwayCasing
                    Color(0xFFFFFFFFL).value.toLong(), // roadPrimary
                    Color(0xFFA3B1C2L).value.toLong(), // roadPrimaryCasing
                    Color(0xFFFFFFFFL).value.toLong(), // roadFill
                    Color(0xFFB4BFCDL).value.toLong(), // roadCasing
                    Color(0xFFE5E9F0L).value.toLong(), // roadMinor
                    Color(0xFFC2CBD6L).value.toLong(), // roadMinorCasing
                    Color(0xBFEEF1F6L).value.toLong(), // roadService
                    Color(0xFF7C8798L).value.toLong(), // path
                    Color(0xFF0B6B46L).value.toLong(), // cycleway
                    Color(0xFF7B8594L).value.toLong(), // rail
                    Color(0xFF64748BL).value.toLong(), // bridgeCasing
                    Color(0x00000000L).value.toLong(), // bridgeShadow
                    Color(0xFFFFFFFFL).value.toLong(), // lightSun
                    Color(0x00000000L).value.toLong(), // reliefTerrace
                    Color(0x00000000L).value.toLong(), // skyHorizonTop
                    Color(0x8C6B7280L).value.toLong(), // contour
                    Color(0xFF000000L).value.toLong(), // labelPrimary
                    Color(0xFF1E242EL).value.toLong(), // labelSecondary
                    Color(0xF5FFFFFFL).value.toLong(), // labelHalo
                    Color(0xFF003D73L).value.toLong(), // labelWater
                    Color(0xFF004D33L).value.toLong(), // labelPark
                    Color(0xFF1E242EL).value.toLong(), // labelTransit
                    Color(0xFF002A80L).value.toLong(), // frontierStroke
                    Color(0x2E002A80L).value.toLong(), // frontierHalo
                    Color(0x24374151L).value.toLong(), // reliefShadow
                    Color(0x4DFFFFFFL).value.toLong(), // reliefHighlight
                    Color(0x1ACBD5E1L).value.toLong(), // reliefTintHigh
                    Color(0xFF000000L).value.toLong(), // track
                    Color(0xFF002A80L).value.toLong(), // plannedRoute
                    Color(0xFFFFFFFFL).value.toLong(), // routeCasing
                    Color(0xE6374151L).value.toLong(), // routeAlt
                    Color(0xFF002A80L).value.toLong(), // pinFill
                    Color(0xFFFFFFFFL).value.toLong(), // pinInk
                    Color(0xFFFFFFFFL).value.toLong(), // pinBorder
                ),
                hexStrings = arrayOf(
                    "#D5DCE694", // fogHex
                    "#D5DCE6", // fogHexRgb
                    "#000000", // fogCloudMacro
                    "#000000", // fogCloudWisp
                    "#000000", // fogCloudRim
                    "#000000", // fogCloudSunlitCrest
                    "#000000", // fogCloudMidtoneBody
                    "#000000", // fogCloudShadedUnderbelly
                    "#000000", // fogFrontierBloom
                    "#004D3329", // privacyZoneHex
                    "#FFFFFF", // ground
                    "#F4F6F9", // landuseResidential
                    "#EDF0F5", // landuseIndustrial
                    "#CBE0CC", // forest
                    "#000000", // forestOutline
                    "#DCEBDC", // park
                    "#E5F1E5", // grass
                    "#F0EFE7", // sand
                    "#B3D4F0", // water
                    "#79B4E2", // waterStroke
                    "#000000", // waterShallowRim
                    "#000000", // waterDepthShadow
                    "#D8DFE8", // building
                    "#D8DFE8", // buildingLow
                    "#D8DFE8", // buildingMid
                    "#D8DFE8", // buildingHigh
                    "#000000", // buildingShadow
                    "#AEB9C7", // buildingOutline
                    "#FFFFFF", // roadMotorway
                    "#94A3B8", // roadMotorwayCasing
                    "#FFFFFF", // roadPrimary
                    "#A3B1C2", // roadPrimaryCasing
                    "#FFFFFF", // roadFill
                    "#B4BFCD", // roadCasing
                    "#E5E9F0", // roadMinor
                    "#C2CBD6", // roadMinorCasing
                    "#EEF1F6", // roadService
                    "#7C8798", // path
                    "#0B6B46", // cycleway
                    "#7B8594", // rail
                    "#64748B", // bridgeCasing
                    "#000000", // bridgeShadow
                    "#FFFFFF", // lightSun
                    "#000000", // reliefTerrace
                    "#000000", // skyHorizonTop
                    "#6B7280", // contour
                    "#000000", // labelPrimary
                    "#1E242E", // labelSecondary
                    "#FFFFFF", // labelHalo
                    "#003D73", // labelWater
                    "#004D33", // labelPark
                    "#1E242E", // labelTransit
                    "#002A80", // frontierStroke
                    "#002A802E", // frontierHaloHex
                    "#374151", // reliefShadow
                    "#FFFFFF", // reliefHighlight
                    "#CBD5E1", // reliefTintHigh
                    "#000000", // track
                    "#002A80", // plannedRoute
                    "#FFFFFF", // routeCasing
                    "#374151", // routeAlt
                    "#002A80", // pinFill
                    "#FFFFFF", // pinInk
                    "#FFFFFF", // pinBorder
                ),
                alphas = floatArrayOf(
                    0.580392f, // fogAlpha
                    0.000000f, // fogCloudMacroAlpha
                    0.000000f, // fogCloudWispAlpha
                    0.000000f, // fogCloudRimAlpha
                    0.000000f, // fogCloudSunlitCrestAlpha
                    0.000000f, // fogCloudMidtoneBodyAlpha
                    0.000000f, // fogCloudShadedUnderbellyAlpha
                    0.000000f, // fogFrontierBloomAlpha
                    0.160784f, // privacyZoneAlpha
                    0.000000f, // forestOutlineAlpha
                    0.000000f, // waterShallowRimAlpha
                    0.000000f, // waterDepthShadowAlpha
                    0.000000f, // buildingShadowAlpha
                    1.000000f, // buildingOutlineAlpha
                    0.749020f, // roadServiceAlpha
                    1.000000f, // cyclewayAlpha
                    0.000000f, // bridgeShadowAlpha
                    0.000000f, // reliefTerraceAlpha
                    0.000000f, // skyHorizonTopAlpha
                    0.549020f, // contourAlpha
                    0.960784f, // labelHaloAlpha
                    1.000000f, // frontierStrokeAlpha
                    0.180392f, // frontierHaloAlpha
                    0.141176f, // reliefShadowAlpha
                    0.301961f, // reliefHighlightAlpha
                    0.101961f, // reliefTintHighAlpha
                    1.000000f, // routeCasingAlpha
                    0.901961f, // routeAltAlpha
                ),
                scalars = floatArrayOf(
                    0.0f, // hexInteriorOpacity
                    5.5f, // routeWidth
                    10.0f, // routeCasingWidth
                    1.35f, // frontierWidthZ10
                    1.45f, // frontierWidthZ12
                    1.55f, // frontierWidthZ14
                    1.65f, // frontierWidthZ15
                    1.75f, // frontierWidthZ17
                    0.38f, // hexFacetWidthMin
                    0.5f, // hexFacetWidthMax
                    13.5f, // hexFacetMinZoom
                    0.0f, // hexFacetOpacity
                    2.05f, // frontierMiterLimit
                    0.34f, // cloudClearingThreshold
                    0.3f, // cloudClearingSoftness
                    0.022f, // cloudCoverageBias
                    0.22f, // cloudTroughAlphaFloor
                    1.03f, // cloudPuffRadiusScale
                    0.78f, // cloudCanopySaturationH
                    1.08f, // cloudPuffContrast
                    1.12f, // cloudUnderbellyStrength
                    1.12f, // cloudLightingGain
                    0.0f, // cloudShadowOpacityScale
                    3.5f, // cloudShadowOffsetCells
                    0.74f, // cloudCrownHeightThreshold
                    0.0f, // cloudDeckBaseHeightM
                    0.0f, // cloudDeckThicknessM
                    54.0f, // buildingMaxHeightM
                    0.0f, // cloudAmphitheaterInsetMacroM
                    0.0f, // cloudAmphitheaterInsetUpperM
                    0.0f, // cloudCollar3dOpacityRatio
                    0.0f, // cloudCrownOpacity
                    1.0f, // routeXrayOpacity
                ),
                routeSolid = true,
                cloudParallaxLayers = 0,
            ),
            preset = TvVisualPreset.ALABASTER,
            isDarkAppearance = false,
        )

        val AlpineLight = TvTheme(
            mode = TvThemeMode.AtlasLight,
            colors = TvColorTokens(
                longArrayOf(
                    Color(0xFFFAFBF9L).value.toLong(), // surfaceAtlasCard
                    Color(0xFFEEF2EEL).value.toLong(), // surfaceAtlasDock
                    Color(0xFFEEF2EEL).value.toLong(), // surfaceBase
                    Color(0xFFEEF2EEL).value.toLong(), // surfaceCanvas
                    Color(0xFFFAFBF9L).value.toLong(), // surfaceCard
                    Color(0xFFFAFBF9L).value.toLong(), // surfaceDock
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceElevated
                    Color(0xCCF8FAF7L).value.toLong(), // surfaceGlass
                    Color(0x1A101C17L).value.toLong(), // surfaceGlassBorder
                    Color(0xE0FFFFFFL).value.toLong(), // surfaceGlassSpecular
                    Color(0x1A101C17L).value.toLong(), // surfaceGlassStroke
                    Color(0xFFEEF2EEL).value.toLong(), // surfaceHudBase
                    Color(0xFFFAFBF9L).value.toLong(), // surfaceHudCard
                    Color(0xFF101C17L).value.toLong(), // surfaceInversePill
                    Color(0xFFFAFBF9L).value.toLong(), // surfacePrimary
                    Color(0x660B1410L).value.toLong(), // surfaceScrim
                    Color(0xFFE2E8E2L).value.toLong(), // surfaceSunken
                    Color(0x14101C17L).value.toLong(), // borderAtlasSubtle
                    Color(0x2E101C17L).value.toLong(), // borderControl
                    Color(0xFF0B7553L).value.toLong(), // borderFocus
                    Color(0x14101C17L).value.toLong(), // borderSeparator
                    Color(0x2E101C17L).value.toLong(), // borderStrong
                    Color(0x14101C17L).value.toLong(), // borderSubtle
                    Color(0xFF8D9E95L).value.toLong(), // inkDisabled
                    Color(0xFFFAFBF9L).value.toLong(), // inkInverse
                    Color(0xFF53655DL).value.toLong(), // inkMuted
                    Color(0xFFFFFFFFL).value.toLong(), // inkOnAccent
                    Color(0xFF101C17L).value.toLong(), // inkPrimary
                    Color(0xFF3F534AL).value.toLong(), // inkSecondary
                    Color(0xFF53655DL).value.toLong(), // inkTertiary
                    Color(0xFFA8590AL).value.toLong(), // accentAmber
                    Color(0xFFA8590AL).value.toLong(), // accentAmberBorder
                    Color(0xFF101C17L).value.toLong(), // accentAmberInk
                    Color(0xFFFCEEE7L).value.toLong(), // accentAmberTint
                    Color(0xFFE6EFFCL).value.toLong(), // accentCobaltTint
                    Color(0xFF0B7553L).value.toLong(), // accentCorridor
                    Color(0xE0C85A17L).value.toLong(), // accentFogFrontier
                    Color(0x38D46522L).value.toLong(), // accentFogGlow
                    Color(0xFF0B7553L).value.toLong(), // accentPrimary
                    Color(0xFF085C41L).value.toLong(), // accentPrimaryPressed
                    Color(0x1F0B7553L).value.toLong(), // accentPrimarySoft
                    Color(0x1F0B7553L).value.toLong(), // accentPrimaryTint
                    Color(0xFF0B7553L).value.toLong(), // accentRecordGreen
                    Color(0xFFE5F3EEL).value.toLong(), // accentRecordGreenTint
                    Color(0xBF5C7369L).value.toLong(), // accentRouteAlt
                    Color(0xF2FAFBF9L).value.toLong(), // accentRouteCasing
                    Color(0xFF0B7553L).value.toLong(), // accentRoutePrimary
                    Color(0xFFB84E14L).value.toLong(), // accentSecondary
                    Color(0x21B84E14L).value.toLong(), // accentSecondarySoft
                    Color(0xFFBE2532L).value.toLong(), // accentTimerRed
                    Color(0xFFFBE8EBL).value.toLong(), // accentTimerRedTint
                    Color(0xFFBE2532L).value.toLong(), // statusDanger
                    Color(0x1FBE2532L).value.toLong(), // statusDangerSoft
                    Color(0xFF0B7553L).value.toLong(), // statusOk
                    Color(0x1F0B7553L).value.toLong(), // statusOkSoft
                    Color(0xFFA8590AL).value.toLong(), // statusWarn
                    Color(0x21A8590AL).value.toLong(), // statusWarnSoft
                    Color(0xFFBE2532L).value.toLong(), // hudClimbHigh
                    Color(0xFF0B7553L).value.toLong(), // hudClimbLow
                    Color(0xFFA8590AL).value.toLong(), // hudClimbMed
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverArrow
                    Color(0xFF0B7553L).value.toLong(), // hudManeuverBg
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverInk
                    Color(0xFFB84E14L).value.toLong(), // hudMetricAccent
                    Color(0xFFBE2532L).value.toLong(), // hudTimerAccent
                    Color(0xFFBE2532L).value.toLong(), // hudTimerRed
                    Color(0xFF0B7553L).value.toLong(), // wearOk
                    Color(0x1F0B7553L).value.toLong(), // wearOkTint
                    Color(0xFFBE2532L).value.toLong(), // wearOverdue
                    Color(0x1FBE2532L).value.toLong(), // wearOverdueTint
                    Color(0xFFA8590AL).value.toLong(), // wearSoon
                    Color(0x21A8590AL).value.toLong(), // wearSoonTint
                    Color(0xFFA8B7ACL).value.toLong(), // mapBridgeCasing
                    Color(0x24000000L).value.toLong(), // mapBridgeShadow
                    Color(0xFFDED7C6L).value.toLong(), // mapBuilding
                    Color(0xFFECE7DBL).value.toLong(), // mapBuildingHigh
                    Color(0xFFE8E1D0L).value.toLong(), // mapBuildingLow
                    Color(0xFFDED7C6L).value.toLong(), // mapBuildingMid
                    Color(0xFFC7BFA9L).value.toLong(), // mapBuildingOutline
                    Color(0x1C1B291FL).value.toLong(), // mapBuildingShadow
                    Color(0xFF6E5034L).value.toLong(), // mapContour
                    Color(0xFF0B7553L).value.toLong(), // mapCorridorStroke
                    Color(0xF20B7553L).value.toLong(), // mapCycleway
                    Color(0x36D6E2D9L).value.toLong(), // mapFog
                    Color(0xF2FFFDF7L).value.toLong(), // mapFogCloudMacro
                    Color(0xFFEEF3ECL).value.toLong(), // mapFogCloudMidtoneBody
                    Color(0x52F7FAF5L).value.toLong(), // mapFogCloudRim
                    Color(0xFFB8CBC1L).value.toLong(), // mapFogCloudShadedUnderbelly
                    Color(0xFFFFFDF7L).value.toLong(), // mapFogCloudSunlitCrest
                    Color(0xB3F0F5EEL).value.toLong(), // mapFogCloudWisp
                    Color(0x36D6E2D9L).value.toLong(), // mapFogFill
                    Color(0xE0C85A17L).value.toLong(), // mapFogFrontier
                    Color(0x29D46522L).value.toLong(), // mapFogFrontierBloom
                    Color(0xFFA6CBA3L).value.toLong(), // mapForest
                    Color(0x4788B385L).value.toLong(), // mapForestOutline
                    Color(0x38D46522L).value.toLong(), // mapFrontierHalo
                    Color(0xE0C85A17L).value.toLong(), // mapFrontierStroke
                    Color(0xFFD9ECCEL).value.toLong(), // mapGrass
                    Color(0xFFF2EFE5L).value.toLong(), // mapGround
                    Color(0xEBEFF2EDL).value.toLong(), // mapLabelHalo
                    Color(0xFF0B6244L).value.toLong(), // mapLabelPark
                    Color(0xFF101C17L).value.toLong(), // mapLabelPrimary
                    Color(0xFF3F534AL).value.toLong(), // mapLabelSecondary
                    Color(0xFF384C43L).value.toLong(), // mapLabelTransit
                    Color(0xFF124D6EL).value.toLong(), // mapLabelWater
                    Color(0xFFF2EFE5L).value.toLong(), // mapLand
                    Color(0xFFE2DDD0L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFEAE5D8L).value.toLong(), // mapLanduseResidential
                    Color(0xFFFFF9EEL).value.toLong(), // mapLightSun
                    Color(0xFFC3DFBCL).value.toLong(), // mapPark
                    Color(0xFFA8845AL).value.toLong(), // mapPath
                    Color(0xFFFAFBF9L).value.toLong(), // mapPinBorder
                    Color(0xFF0B7553L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF0B7553L).value.toLong(), // mapPlannedRoute
                    Color(0x290B7553L).value.toLong(), // mapPrivacyZone
                    Color(0xFF96A59BL).value.toLong(), // mapRail
                    Color(0xFF6E5034L).value.toLong(), // mapReliefContour
                    Color(0x47FAFCF8L).value.toLong(), // mapReliefHighlight
                    Color(0x2B45584CL).value.toLong(), // mapReliefShadow
                    Color(0xFFDED8C5L).value.toLong(), // mapReliefTerrace
                    Color(0x24B8C7BCL).value.toLong(), // mapReliefTintHigh
                    Color(0xFFCEC7B6L).value.toLong(), // mapRoadCasing
                    Color(0xFFFFFDF7L).value.toLong(), // mapRoadFill
                    Color(0xFFFFFDF7L).value.toLong(), // mapRoadMajor
                    Color(0xFFF7F4ECL).value.toLong(), // mapRoadMinor
                    Color(0xFFDCE3DBL).value.toLong(), // mapRoadMinorCasing
                    Color(0xFFF4D99AL).value.toLong(), // mapRoadMotorway
                    Color(0xFFCEAF6BL).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFFFAF0CFL).value.toLong(), // mapRoadPrimary
                    Color(0xFFD4C79EL).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xB8EFEAE0L).value.toLong(), // mapRoadService
                    Color(0xF2FAFBF9L).value.toLong(), // mapRouteCasing
                    Color(0xFF0B7553L).value.toLong(), // mapRouteHighlight
                    Color(0xFF0B7553L).value.toLong(), // mapRouteStroke
                    Color(0xFFEBE8DCL).value.toLong(), // mapSand
                    Color(0xE0E6EFE8L).value.toLong(), // mapSkyHorizonTop
                    Color(0xFF101C17L).value.toLong(), // mapTrack
                    Color(0xFF101C17L).value.toLong(), // mapTrackActive
                    Color(0xFF98C9DFL).value.toLong(), // mapWater
                    Color(0x3D5089A8L).value.toLong(), // mapWaterDepthShadow
                    Color(0x7AC0E2F0L).value.toLong(), // mapWaterShallowRim
                    Color(0xFF6098B5L).value.toLong(), // mapWaterStroke
                ),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.11f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.09f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.05f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                packedColors = longArrayOf(
                    Color(0x36D6E2D9L).value.toLong(), // fog
                    Color(0xF2FFFDF7L).value.toLong(), // fogCloudMacro
                    Color(0xB3F0F5EEL).value.toLong(), // fogCloudWisp
                    Color(0x52F7FAF5L).value.toLong(), // fogCloudRim
                    Color(0xFFFFFDF7L).value.toLong(), // fogCloudSunlitCrest
                    Color(0xFFEEF3ECL).value.toLong(), // fogCloudMidtoneBody
                    Color(0xFFB8CBC1L).value.toLong(), // fogCloudShadedUnderbelly
                    Color(0x29D46522L).value.toLong(), // fogFrontierBloom
                    Color(0x290B7553L).value.toLong(), // privacyZone
                    Color(0xFF0B7553L).value.toLong(), // routeHighlight
                    Color(0xFF0B7553L).value.toLong(), // corridorStroke
                    Color(0xFFF2EFE5L).value.toLong(), // ground
                    Color(0xFFEAE5D8L).value.toLong(), // landuseResidential
                    Color(0xFFE2DDD0L).value.toLong(), // landuseIndustrial
                    Color(0xFFA6CBA3L).value.toLong(), // forest
                    Color(0x4788B385L).value.toLong(), // forestOutline
                    Color(0xFFC3DFBCL).value.toLong(), // park
                    Color(0xFFD9ECCEL).value.toLong(), // grass
                    Color(0xFFEBE8DCL).value.toLong(), // sand
                    Color(0xFF98C9DFL).value.toLong(), // water
                    Color(0xFF6098B5L).value.toLong(), // waterStroke
                    Color(0x7AC0E2F0L).value.toLong(), // waterShallowRim
                    Color(0x3D5089A8L).value.toLong(), // waterDepthShadow
                    Color(0xFFDED7C6L).value.toLong(), // building
                    Color(0xFFE8E1D0L).value.toLong(), // buildingLow
                    Color(0xFFDED7C6L).value.toLong(), // buildingMid
                    Color(0xFFECE7DBL).value.toLong(), // buildingHigh
                    Color(0x1C1B291FL).value.toLong(), // buildingShadow
                    Color(0xFFC7BFA9L).value.toLong(), // buildingOutline
                    Color(0xFFF4D99AL).value.toLong(), // roadMotorway
                    Color(0xFFCEAF6BL).value.toLong(), // roadMotorwayCasing
                    Color(0xFFFAF0CFL).value.toLong(), // roadPrimary
                    Color(0xFFD4C79EL).value.toLong(), // roadPrimaryCasing
                    Color(0xFFFFFDF7L).value.toLong(), // roadFill
                    Color(0xFFCEC7B6L).value.toLong(), // roadCasing
                    Color(0xFFF7F4ECL).value.toLong(), // roadMinor
                    Color(0xFFDCE3DBL).value.toLong(), // roadMinorCasing
                    Color(0xB8EFEAE0L).value.toLong(), // roadService
                    Color(0xFFA8845AL).value.toLong(), // path
                    Color(0xF20B7553L).value.toLong(), // cycleway
                    Color(0xFF96A59BL).value.toLong(), // rail
                    Color(0xFFA8B7ACL).value.toLong(), // bridgeCasing
                    Color(0x24000000L).value.toLong(), // bridgeShadow
                    Color(0xFFFFF9EEL).value.toLong(), // lightSun
                    Color(0xFFDED8C5L).value.toLong(), // reliefTerrace
                    Color(0xE0E6EFE8L).value.toLong(), // skyHorizonTop
                    Color(0xFF6E5034L).value.toLong(), // contour
                    Color(0xFF101C17L).value.toLong(), // labelPrimary
                    Color(0xFF3F534AL).value.toLong(), // labelSecondary
                    Color(0xEBEFF2EDL).value.toLong(), // labelHalo
                    Color(0xFF124D6EL).value.toLong(), // labelWater
                    Color(0xFF0B6244L).value.toLong(), // labelPark
                    Color(0xFF384C43L).value.toLong(), // labelTransit
                    Color(0xE0C85A17L).value.toLong(), // frontierStroke
                    Color(0x38D46522L).value.toLong(), // frontierHalo
                    Color(0x2B45584CL).value.toLong(), // reliefShadow
                    Color(0x47FAFCF8L).value.toLong(), // reliefHighlight
                    Color(0x24B8C7BCL).value.toLong(), // reliefTintHigh
                    Color(0xFF101C17L).value.toLong(), // track
                    Color(0xFF0B7553L).value.toLong(), // plannedRoute
                    Color(0xF2FAFBF9L).value.toLong(), // routeCasing
                    Color(0xBF5C7369L).value.toLong(), // routeAlt
                    Color(0xFF0B7553L).value.toLong(), // pinFill
                    Color(0xFFFFFFFFL).value.toLong(), // pinInk
                    Color(0xFFFAFBF9L).value.toLong(), // pinBorder
                ),
                hexStrings = arrayOf(
                    "#D6E2D936", // fogHex
                    "#D6E2D9", // fogHexRgb
                    "#FFFDF7", // fogCloudMacro
                    "#F0F5EE", // fogCloudWisp
                    "#F7FAF5", // fogCloudRim
                    "#FFFDF7", // fogCloudSunlitCrest
                    "#EEF3EC", // fogCloudMidtoneBody
                    "#B8CBC1", // fogCloudShadedUnderbelly
                    "#D46522", // fogFrontierBloom
                    "#0B755329", // privacyZoneHex
                    "#F2EFE5", // ground
                    "#EAE5D8", // landuseResidential
                    "#E2DDD0", // landuseIndustrial
                    "#A6CBA3", // forest
                    "#88B385", // forestOutline
                    "#C3DFBC", // park
                    "#D9ECCE", // grass
                    "#EBE8DC", // sand
                    "#98C9DF", // water
                    "#6098B5", // waterStroke
                    "#C0E2F0", // waterShallowRim
                    "#5089A8", // waterDepthShadow
                    "#DED7C6", // building
                    "#E8E1D0", // buildingLow
                    "#DED7C6", // buildingMid
                    "#ECE7DB", // buildingHigh
                    "#1B291F", // buildingShadow
                    "#C7BFA9", // buildingOutline
                    "#F4D99A", // roadMotorway
                    "#CEAF6B", // roadMotorwayCasing
                    "#FAF0CF", // roadPrimary
                    "#D4C79E", // roadPrimaryCasing
                    "#FFFDF7", // roadFill
                    "#CEC7B6", // roadCasing
                    "#F7F4EC", // roadMinor
                    "#DCE3DB", // roadMinorCasing
                    "#EFEAE0", // roadService
                    "#A8845A", // path
                    "#0B7553", // cycleway
                    "#96A59B", // rail
                    "#A8B7AC", // bridgeCasing
                    "#000000", // bridgeShadow
                    "#FFF9EE", // lightSun
                    "#DED8C5", // reliefTerrace
                    "#E6EFE8", // skyHorizonTop
                    "#6E5034", // contour
                    "#101C17", // labelPrimary
                    "#3F534A", // labelSecondary
                    "#EFF2ED", // labelHalo
                    "#124D6E", // labelWater
                    "#0B6244", // labelPark
                    "#384C43", // labelTransit
                    "#C85A17", // frontierStroke
                    "#D4652238", // frontierHaloHex
                    "#45584C", // reliefShadow
                    "#FAFCF8", // reliefHighlight
                    "#B8C7BC", // reliefTintHigh
                    "#101C17", // track
                    "#0B7553", // plannedRoute
                    "#FAFBF9", // routeCasing
                    "#5C7369", // routeAlt
                    "#0B7553", // pinFill
                    "#FFFFFF", // pinInk
                    "#FAFBF9", // pinBorder
                ),
                alphas = floatArrayOf(
                    0.211765f, // fogAlpha
                    0.949020f, // fogCloudMacroAlpha
                    0.701961f, // fogCloudWispAlpha
                    0.321569f, // fogCloudRimAlpha
                    1.000000f, // fogCloudSunlitCrestAlpha
                    1.000000f, // fogCloudMidtoneBodyAlpha
                    1.000000f, // fogCloudShadedUnderbellyAlpha
                    0.160784f, // fogFrontierBloomAlpha
                    0.160784f, // privacyZoneAlpha
                    0.278431f, // forestOutlineAlpha
                    0.478431f, // waterShallowRimAlpha
                    0.239216f, // waterDepthShadowAlpha
                    0.109804f, // buildingShadowAlpha
                    1.000000f, // buildingOutlineAlpha
                    0.721569f, // roadServiceAlpha
                    0.949020f, // cyclewayAlpha
                    0.141176f, // bridgeShadowAlpha
                    1.000000f, // reliefTerraceAlpha
                    0.878431f, // skyHorizonTopAlpha
                    1.000000f, // contourAlpha
                    0.921569f, // labelHaloAlpha
                    0.878431f, // frontierStrokeAlpha
                    0.219608f, // frontierHaloAlpha
                    0.168627f, // reliefShadowAlpha
                    0.278431f, // reliefHighlightAlpha
                    0.141176f, // reliefTintHighAlpha
                    0.949020f, // routeCasingAlpha
                    0.749020f, // routeAltAlpha
                ),
                scalars = floatArrayOf(
                    0.0f, // hexInteriorOpacity
                    5.5f, // routeWidth
                    10.0f, // routeCasingWidth
                    0.7f, // frontierWidthZ10
                    0.9f, // frontierWidthZ12
                    1.1f, // frontierWidthZ14
                    1.25f, // frontierWidthZ15
                    1.4f, // frontierWidthZ17
                    0.38f, // hexFacetWidthMin
                    0.5f, // hexFacetWidthMax
                    13.5f, // hexFacetMinZoom
                    0.075f, // hexFacetOpacity
                    2.05f, // frontierMiterLimit
                    0.34f, // cloudClearingThreshold
                    0.3f, // cloudClearingSoftness
                    0.022f, // cloudCoverageBias
                    0.22f, // cloudTroughAlphaFloor
                    1.03f, // cloudPuffRadiusScale
                    0.78f, // cloudCanopySaturationH
                    1.08f, // cloudPuffContrast
                    1.12f, // cloudUnderbellyStrength
                    1.12f, // cloudLightingGain
                    1.35f, // cloudShadowOpacityScale
                    3.5f, // cloudShadowOffsetCells
                    0.74f, // cloudCrownHeightThreshold
                    58.0f, // cloudDeckBaseHeightM
                    24.0f, // cloudDeckThicknessM
                    54.0f, // buildingMaxHeightM
                    68.0f, // cloudAmphitheaterInsetMacroM
                    96.0f, // cloudAmphitheaterInsetUpperM
                    0.25f, // cloudCollar3dOpacityRatio
                    0.9f, // cloudCrownOpacity
                    0.38f, // routeXrayOpacity
                ),
                routeSolid = true,
                cloudParallaxLayers = 3,
            ),
            preset = TvVisualPreset.ALPINE,
            isDarkAppearance = false,
        )

        val AlpineDark = TvTheme(
            mode = TvThemeMode.AtlasDark,
            colors = TvColorTokens(
                longArrayOf(
                    Color(0xFF11151EL).value.toLong(), // surfaceAtlasCard
                    Color(0xFF090B10L).value.toLong(), // surfaceAtlasDock
                    Color(0xFF090B10L).value.toLong(), // surfaceBase
                    Color(0xFF090B10L).value.toLong(), // surfaceCanvas
                    Color(0xFF11151EL).value.toLong(), // surfaceCard
                    Color(0xFF11151EL).value.toLong(), // surfaceDock
                    Color(0xFF181E2AL).value.toLong(), // surfaceElevated
                    Color(0xC711151EL).value.toLong(), // surfaceGlass
                    Color(0x1CFFFFFFL).value.toLong(), // surfaceGlassBorder
                    Color(0x2EFFFFFFL).value.toLong(), // surfaceGlassSpecular
                    Color(0x1CFFFFFFL).value.toLong(), // surfaceGlassStroke
                    Color(0xFF090B10L).value.toLong(), // surfaceHudBase
                    Color(0xFF11151EL).value.toLong(), // surfaceHudCard
                    Color(0xFFF3F6FAL).value.toLong(), // surfaceInversePill
                    Color(0xFF11151EL).value.toLong(), // surfacePrimary
                    Color(0xA3020408L).value.toLong(), // surfaceScrim
                    Color(0xFF0D1017L).value.toLong(), // surfaceSunken
                    Color(0x12FFFFFFL).value.toLong(), // borderAtlasSubtle
                    Color(0x29FFFFFFL).value.toLong(), // borderControl
                    Color(0xFF4F95FFL).value.toLong(), // borderFocus
                    Color(0x12FFFFFFL).value.toLong(), // borderSeparator
                    Color(0x29FFFFFFL).value.toLong(), // borderStrong
                    Color(0x12FFFFFFL).value.toLong(), // borderSubtle
                    Color(0xFF4E586BL).value.toLong(), // inkDisabled
                    Color(0xFF090B10L).value.toLong(), // inkInverse
                    Color(0xFF8591A6L).value.toLong(), // inkMuted
                    Color(0xFF061021L).value.toLong(), // inkOnAccent
                    Color(0xFFF3F6FAL).value.toLong(), // inkPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // inkSecondary
                    Color(0xFF8591A6L).value.toLong(), // inkTertiary
                    Color(0xFFFBBF24L).value.toLong(), // accentAmber
                    Color(0xFFFBBF24L).value.toLong(), // accentAmberBorder
                    Color(0xFF090B10L).value.toLong(), // accentAmberInk
                    Color(0xFF2D220DL).value.toLong(), // accentAmberTint
                    Color(0xFF101E38L).value.toLong(), // accentCobaltTint
                    Color(0xFF4F95FFL).value.toLong(), // accentCorridor
                    Color(0xE02DD4BFL).value.toLong(), // accentFogFrontier
                    Color(0x3D2DD4BFL).value.toLong(), // accentFogGlow
                    Color(0xFF4F95FFL).value.toLong(), // accentPrimary
                    Color(0xFF3A80EBL).value.toLong(), // accentPrimaryPressed
                    Color(0x264F95FFL).value.toLong(), // accentPrimarySoft
                    Color(0x264F95FFL).value.toLong(), // accentPrimaryTint
                    Color(0xFF34D399L).value.toLong(), // accentRecordGreen
                    Color(0xFF0F2921L).value.toLong(), // accentRecordGreenTint
                    Color(0xBF647896L).value.toLong(), // accentRouteAlt
                    Color(0xF2090B10L).value.toLong(), // accentRouteCasing
                    Color(0xFF5CA0FFL).value.toLong(), // accentRoutePrimary
                    Color(0xFF2DD4BFL).value.toLong(), // accentSecondary
                    Color(0x242DD4BFL).value.toLong(), // accentSecondarySoft
                    Color(0xFFFB7185L).value.toLong(), // accentTimerRed
                    Color(0xFF32151CL).value.toLong(), // accentTimerRedTint
                    Color(0xFFFB7185L).value.toLong(), // statusDanger
                    Color(0x26FB7185L).value.toLong(), // statusDangerSoft
                    Color(0xFF34D399L).value.toLong(), // statusOk
                    Color(0x2434D399L).value.toLong(), // statusOkSoft
                    Color(0xFFFBBF24L).value.toLong(), // statusWarn
                    Color(0x26FBBF24L).value.toLong(), // statusWarnSoft
                    Color(0xFFFB7185L).value.toLong(), // hudClimbHigh
                    Color(0xFF4F95FFL).value.toLong(), // hudClimbLow
                    Color(0xFFFBBF24L).value.toLong(), // hudClimbMed
                    Color(0xFF061021L).value.toLong(), // hudManeuverArrow
                    Color(0xFF4F95FFL).value.toLong(), // hudManeuverBg
                    Color(0xFF061021L).value.toLong(), // hudManeuverInk
                    Color(0xFF2DD4BFL).value.toLong(), // hudMetricAccent
                    Color(0xFFFB7185L).value.toLong(), // hudTimerAccent
                    Color(0xFFFB7185L).value.toLong(), // hudTimerRed
                    Color(0xFF34D399L).value.toLong(), // wearOk
                    Color(0x2434D399L).value.toLong(), // wearOkTint
                    Color(0xFFFB7185L).value.toLong(), // wearOverdue
                    Color(0x26FB7185L).value.toLong(), // wearOverdueTint
                    Color(0xFFFBBF24L).value.toLong(), // wearSoon
                    Color(0x26FBBF24L).value.toLong(), // wearSoonTint
                    Color(0xFF06080EL).value.toLong(), // mapBridgeCasing
                    Color(0x52000000L).value.toLong(), // mapBridgeShadow
                    Color(0xFF1C263AL).value.toLong(), // mapBuilding
                    Color(0xFF25324BL).value.toLong(), // mapBuildingHigh
                    Color(0xFF161E2EL).value.toLong(), // mapBuildingLow
                    Color(0xFF1C263AL).value.toLong(), // mapBuildingMid
                    Color(0xA62E3D59L).value.toLong(), // mapBuildingOutline
                    Color(0x61020409L).value.toLong(), // mapBuildingShadow
                    Color(0xFF8AB4E8L).value.toLong(), // mapContour
                    Color(0xFF4F95FFL).value.toLong(), // mapCorridorStroke
                    Color(0xC72DD4BFL).value.toLong(), // mapCycleway
                    Color(0x5C050914L).value.toLong(), // mapFog
                    Color(0xED7492C4L).value.toLong(), // mapFogCloudMacro
                    Color(0xFF17233BL).value.toLong(), // mapFogCloudMidtoneBody
                    Color(0x5246618FL).value.toLong(), // mapFogCloudRim
                    Color(0xFF0D1528L).value.toLong(), // mapFogCloudShadedUnderbelly
                    Color(0xFF35496EL).value.toLong(), // mapFogCloudSunlitCrest
                    Color(0xAD5272A8L).value.toLong(), // mapFogCloudWisp
                    Color(0x5C050914L).value.toLong(), // mapFogFill
                    Color(0xE02DD4BFL).value.toLong(), // mapFogFrontier
                    Color(0x332DD4BFL).value.toLong(), // mapFogFrontierBloom
                    Color(0xFF0D1F1AL).value.toLong(), // mapForest
                    Color(0x471D3B32L).value.toLong(), // mapForestOutline
                    Color(0x3D2DD4BFL).value.toLong(), // mapFrontierHalo
                    Color(0xE02DD4BFL).value.toLong(), // mapFrontierStroke
                    Color(0xFF142922L).value.toLong(), // mapGrass
                    Color(0xFF0D121DL).value.toLong(), // mapGround
                    Color(0xEB090B10L).value.toLong(), // mapLabelHalo
                    Color(0xFF5ED4A8L).value.toLong(), // mapLabelPark
                    Color(0xFFE6ECF5L).value.toLong(), // mapLabelPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // mapLabelSecondary
                    Color(0xFFA6B4C9L).value.toLong(), // mapLabelTransit
                    Color(0xFF76BCEFL).value.toLong(), // mapLabelWater
                    Color(0xFF0D121DL).value.toLong(), // mapLand
                    Color(0xFF0F1420L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFF111726L).value.toLong(), // mapLanduseResidential
                    Color(0xFF8AB4F8L).value.toLong(), // mapLightSun
                    Color(0xFF122721L).value.toLong(), // mapPark
                    Color(0xFF2E4152L).value.toLong(), // mapPath
                    Color(0xFF090B10L).value.toLong(), // mapPinBorder
                    Color(0xFF4F95FFL).value.toLong(), // mapPinFill
                    Color(0xFF061021L).value.toLong(), // mapPinInk
                    Color(0xFF5CA0FFL).value.toLong(), // mapPlannedRoute
                    Color(0x2E2DD4BFL).value.toLong(), // mapPrivacyZone
                    Color(0xFF2B3548L).value.toLong(), // mapRail
                    Color(0xFF8AB4E8L).value.toLong(), // mapReliefContour
                    Color(0x24475D85L).value.toLong(), // mapReliefHighlight
                    Color(0x52020408L).value.toLong(), // mapReliefShadow
                    Color(0xFF182336L).value.toLong(), // mapReliefTerrace
                    Color(0x2423324DL).value.toLong(), // mapReliefTintHigh
                    Color(0xFF0C111CL).value.toLong(), // mapRoadCasing
                    Color(0xFF212C40L).value.toLong(), // mapRoadFill
                    Color(0xFF212C40L).value.toLong(), // mapRoadMajor
                    Color(0xFF182030L).value.toLong(), // mapRoadMinor
                    Color(0xFF0C1018L).value.toLong(), // mapRoadMinorCasing
                    Color(0xFF33415CL).value.toLong(), // mapRoadMotorway
                    Color(0xFF080C15L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFF28344BL).value.toLong(), // mapRoadPrimary
                    Color(0xFF0A0E18L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xB0131A28L).value.toLong(), // mapRoadService
                    Color(0xF2090B10L).value.toLong(), // mapRouteCasing
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteHighlight
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteStroke
                    Color(0xFF1A1E26L).value.toLong(), // mapSand
                    Color(0xEB0B1324L).value.toLong(), // mapSkyHorizonTop
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrack
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrackActive
                    Color(0xFF0C2038L).value.toLong(), // mapWater
                    Color(0x52061326L).value.toLong(), // mapWaterDepthShadow
                    Color(0x7A183B63L).value.toLong(), // mapWaterShallowRim
                    Color(0xFF245180L).value.toLong(), // mapWaterStroke
                ),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.48f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.42f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                packedColors = longArrayOf(
                    Color(0x5C050914L).value.toLong(), // fog
                    Color(0xED7492C4L).value.toLong(), // fogCloudMacro
                    Color(0xAD5272A8L).value.toLong(), // fogCloudWisp
                    Color(0x5246618FL).value.toLong(), // fogCloudRim
                    Color(0xFF35496EL).value.toLong(), // fogCloudSunlitCrest
                    Color(0xFF17233BL).value.toLong(), // fogCloudMidtoneBody
                    Color(0xFF0D1528L).value.toLong(), // fogCloudShadedUnderbelly
                    Color(0x332DD4BFL).value.toLong(), // fogFrontierBloom
                    Color(0x2E2DD4BFL).value.toLong(), // privacyZone
                    Color(0xFF5CA0FFL).value.toLong(), // routeHighlight
                    Color(0xFF4F95FFL).value.toLong(), // corridorStroke
                    Color(0xFF0D121DL).value.toLong(), // ground
                    Color(0xFF111726L).value.toLong(), // landuseResidential
                    Color(0xFF0F1420L).value.toLong(), // landuseIndustrial
                    Color(0xFF0D1F1AL).value.toLong(), // forest
                    Color(0x471D3B32L).value.toLong(), // forestOutline
                    Color(0xFF122721L).value.toLong(), // park
                    Color(0xFF142922L).value.toLong(), // grass
                    Color(0xFF1A1E26L).value.toLong(), // sand
                    Color(0xFF0C2038L).value.toLong(), // water
                    Color(0xFF245180L).value.toLong(), // waterStroke
                    Color(0x7A183B63L).value.toLong(), // waterShallowRim
                    Color(0x52061326L).value.toLong(), // waterDepthShadow
                    Color(0xFF1C263AL).value.toLong(), // building
                    Color(0xFF161E2EL).value.toLong(), // buildingLow
                    Color(0xFF1C263AL).value.toLong(), // buildingMid
                    Color(0xFF25324BL).value.toLong(), // buildingHigh
                    Color(0x61020409L).value.toLong(), // buildingShadow
                    Color(0xA62E3D59L).value.toLong(), // buildingOutline
                    Color(0xFF33415CL).value.toLong(), // roadMotorway
                    Color(0xFF080C15L).value.toLong(), // roadMotorwayCasing
                    Color(0xFF28344BL).value.toLong(), // roadPrimary
                    Color(0xFF0A0E18L).value.toLong(), // roadPrimaryCasing
                    Color(0xFF212C40L).value.toLong(), // roadFill
                    Color(0xFF0C111CL).value.toLong(), // roadCasing
                    Color(0xFF182030L).value.toLong(), // roadMinor
                    Color(0xFF0C1018L).value.toLong(), // roadMinorCasing
                    Color(0xB0131A28L).value.toLong(), // roadService
                    Color(0xFF2E4152L).value.toLong(), // path
                    Color(0xC72DD4BFL).value.toLong(), // cycleway
                    Color(0xFF2B3548L).value.toLong(), // rail
                    Color(0xFF06080EL).value.toLong(), // bridgeCasing
                    Color(0x52000000L).value.toLong(), // bridgeShadow
                    Color(0xFF8AB4F8L).value.toLong(), // lightSun
                    Color(0xFF182336L).value.toLong(), // reliefTerrace
                    Color(0xEB0B1324L).value.toLong(), // skyHorizonTop
                    Color(0xFF8AB4E8L).value.toLong(), // contour
                    Color(0xFFE6ECF5L).value.toLong(), // labelPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // labelSecondary
                    Color(0xEB090B10L).value.toLong(), // labelHalo
                    Color(0xFF76BCEFL).value.toLong(), // labelWater
                    Color(0xFF5ED4A8L).value.toLong(), // labelPark
                    Color(0xFFA6B4C9L).value.toLong(), // labelTransit
                    Color(0xE02DD4BFL).value.toLong(), // frontierStroke
                    Color(0x3D2DD4BFL).value.toLong(), // frontierHalo
                    Color(0x52020408L).value.toLong(), // reliefShadow
                    Color(0x24475D85L).value.toLong(), // reliefHighlight
                    Color(0x2423324DL).value.toLong(), // reliefTintHigh
                    Color(0xFFF3F6FAL).value.toLong(), // track
                    Color(0xFF5CA0FFL).value.toLong(), // plannedRoute
                    Color(0xF2090B10L).value.toLong(), // routeCasing
                    Color(0xBF647896L).value.toLong(), // routeAlt
                    Color(0xFF4F95FFL).value.toLong(), // pinFill
                    Color(0xFF061021L).value.toLong(), // pinInk
                    Color(0xFF090B10L).value.toLong(), // pinBorder
                ),
                hexStrings = arrayOf(
                    "#0509145C", // fogHex
                    "#050914", // fogHexRgb
                    "#7492C4", // fogCloudMacro
                    "#5272A8", // fogCloudWisp
                    "#46618F", // fogCloudRim
                    "#35496E", // fogCloudSunlitCrest
                    "#17233B", // fogCloudMidtoneBody
                    "#0D1528", // fogCloudShadedUnderbelly
                    "#2DD4BF", // fogFrontierBloom
                    "#2DD4BF2E", // privacyZoneHex
                    "#0D121D", // ground
                    "#111726", // landuseResidential
                    "#0F1420", // landuseIndustrial
                    "#0D1F1A", // forest
                    "#1D3B32", // forestOutline
                    "#122721", // park
                    "#142922", // grass
                    "#1A1E26", // sand
                    "#0C2038", // water
                    "#245180", // waterStroke
                    "#183B63", // waterShallowRim
                    "#061326", // waterDepthShadow
                    "#1C263A", // building
                    "#161E2E", // buildingLow
                    "#1C263A", // buildingMid
                    "#25324B", // buildingHigh
                    "#020409", // buildingShadow
                    "#2E3D59", // buildingOutline
                    "#33415C", // roadMotorway
                    "#080C15", // roadMotorwayCasing
                    "#28344B", // roadPrimary
                    "#0A0E18", // roadPrimaryCasing
                    "#212C40", // roadFill
                    "#0C111C", // roadCasing
                    "#182030", // roadMinor
                    "#0C1018", // roadMinorCasing
                    "#131A28", // roadService
                    "#2E4152", // path
                    "#2DD4BF", // cycleway
                    "#2B3548", // rail
                    "#06080E", // bridgeCasing
                    "#000000", // bridgeShadow
                    "#8AB4F8", // lightSun
                    "#182336", // reliefTerrace
                    "#0B1324", // skyHorizonTop
                    "#8AB4E8", // contour
                    "#E6ECF5", // labelPrimary
                    "#9AA5B8", // labelSecondary
                    "#090B10", // labelHalo
                    "#76BCEF", // labelWater
                    "#5ED4A8", // labelPark
                    "#A6B4C9", // labelTransit
                    "#2DD4BF", // frontierStroke
                    "#2DD4BF3D", // frontierHaloHex
                    "#020408", // reliefShadow
                    "#475D85", // reliefHighlight
                    "#23324D", // reliefTintHigh
                    "#F3F6FA", // track
                    "#5CA0FF", // plannedRoute
                    "#090B10", // routeCasing
                    "#647896", // routeAlt
                    "#4F95FF", // pinFill
                    "#061021", // pinInk
                    "#090B10", // pinBorder
                ),
                alphas = floatArrayOf(
                    0.360784f, // fogAlpha
                    0.929412f, // fogCloudMacroAlpha
                    0.678431f, // fogCloudWispAlpha
                    0.321569f, // fogCloudRimAlpha
                    1.000000f, // fogCloudSunlitCrestAlpha
                    1.000000f, // fogCloudMidtoneBodyAlpha
                    1.000000f, // fogCloudShadedUnderbellyAlpha
                    0.200000f, // fogFrontierBloomAlpha
                    0.180392f, // privacyZoneAlpha
                    0.278431f, // forestOutlineAlpha
                    0.478431f, // waterShallowRimAlpha
                    0.321569f, // waterDepthShadowAlpha
                    0.380392f, // buildingShadowAlpha
                    0.650980f, // buildingOutlineAlpha
                    0.690196f, // roadServiceAlpha
                    0.780392f, // cyclewayAlpha
                    0.321569f, // bridgeShadowAlpha
                    1.000000f, // reliefTerraceAlpha
                    0.921569f, // skyHorizonTopAlpha
                    1.000000f, // contourAlpha
                    0.921569f, // labelHaloAlpha
                    0.878431f, // frontierStrokeAlpha
                    0.239216f, // frontierHaloAlpha
                    0.321569f, // reliefShadowAlpha
                    0.141176f, // reliefHighlightAlpha
                    0.141176f, // reliefTintHighAlpha
                    0.949020f, // routeCasingAlpha
                    0.749020f, // routeAltAlpha
                ),
                scalars = floatArrayOf(
                    0.0f, // hexInteriorOpacity
                    5.5f, // routeWidth
                    10.0f, // routeCasingWidth
                    0.7f, // frontierWidthZ10
                    0.9f, // frontierWidthZ12
                    1.1f, // frontierWidthZ14
                    1.25f, // frontierWidthZ15
                    1.4f, // frontierWidthZ17
                    0.38f, // hexFacetWidthMin
                    0.5f, // hexFacetWidthMax
                    13.5f, // hexFacetMinZoom
                    0.075f, // hexFacetOpacity
                    2.05f, // frontierMiterLimit
                    0.34f, // cloudClearingThreshold
                    0.3f, // cloudClearingSoftness
                    0.022f, // cloudCoverageBias
                    0.22f, // cloudTroughAlphaFloor
                    1.03f, // cloudPuffRadiusScale
                    0.78f, // cloudCanopySaturationH
                    1.08f, // cloudPuffContrast
                    1.12f, // cloudUnderbellyStrength
                    1.12f, // cloudLightingGain
                    1.35f, // cloudShadowOpacityScale
                    3.5f, // cloudShadowOffsetCells
                    0.74f, // cloudCrownHeightThreshold
                    58.0f, // cloudDeckBaseHeightM
                    24.0f, // cloudDeckThicknessM
                    54.0f, // buildingMaxHeightM
                    68.0f, // cloudAmphitheaterInsetMacroM
                    96.0f, // cloudAmphitheaterInsetUpperM
                    0.25f, // cloudCollar3dOpacityRatio
                    0.9f, // cloudCrownOpacity
                    0.38f, // routeXrayOpacity
                ),
                routeSolid = true,
                cloudParallaxLayers = 3,
            ),
            preset = TvVisualPreset.ALPINE,
            isDarkAppearance = true,
        )

        val AlpineSunlightHud = TvTheme(
            mode = TvThemeMode.SunlightHud,
            colors = TvColorTokens(
                longArrayOf(
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceAtlasCard
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceAtlasDock
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceBase
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceCanvas
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceCard
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceDock
                    Color(0xFFF2F4F8L).value.toLong(), // surfaceElevated
                    Color(0xFAFFFFFFL).value.toLong(), // surfaceGlass
                    Color(0x3D000000L).value.toLong(), // surfaceGlassBorder
                    Color(0x00FFFFFFL).value.toLong(), // surfaceGlassSpecular
                    Color(0x3D000000L).value.toLong(), // surfaceGlassStroke
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceHudBase
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceHudCard
                    Color(0xFF000000L).value.toLong(), // surfaceInversePill
                    Color(0xFFFFFFFFL).value.toLong(), // surfacePrimary
                    Color(0x8C000000L).value.toLong(), // surfaceScrim
                    Color(0xFFEEF1F6L).value.toLong(), // surfaceSunken
                    Color(0x2E000000L).value.toLong(), // borderAtlasSubtle
                    Color(0xFF000000L).value.toLong(), // borderControl
                    Color(0xFF002A80L).value.toLong(), // borderFocus
                    Color(0x2E000000L).value.toLong(), // borderSeparator
                    Color(0xFF000000L).value.toLong(), // borderStrong
                    Color(0x2E000000L).value.toLong(), // borderSubtle
                    Color(0xFF6B7280L).value.toLong(), // inkDisabled
                    Color(0xFFFFFFFFL).value.toLong(), // inkInverse
                    Color(0xFF2D3542L).value.toLong(), // inkMuted
                    Color(0xFFFFFFFFL).value.toLong(), // inkOnAccent
                    Color(0xFF000000L).value.toLong(), // inkPrimary
                    Color(0xFF1E242EL).value.toLong(), // inkSecondary
                    Color(0xFF2D3542L).value.toLong(), // inkTertiary
                    Color(0xFF7C3F00L).value.toLong(), // accentAmber
                    Color(0xFF000000L).value.toLong(), // accentAmberBorder
                    Color(0xFF000000L).value.toLong(), // accentAmberInk
                    Color(0xFFFCEEE7L).value.toLong(), // accentAmberTint
                    Color(0xFFE6EFFCL).value.toLong(), // accentCobaltTint
                    Color(0xFF002A80L).value.toLong(), // accentCorridor
                    Color(0xFF002A80L).value.toLong(), // accentFogFrontier
                    Color(0x2E002A80L).value.toLong(), // accentFogGlow
                    Color(0xFF002A80L).value.toLong(), // accentPrimary
                    Color(0xFF001C59L).value.toLong(), // accentPrimaryPressed
                    Color(0x24002A80L).value.toLong(), // accentPrimarySoft
                    Color(0x24002A80L).value.toLong(), // accentPrimaryTint
                    Color(0xFF004D33L).value.toLong(), // accentRecordGreen
                    Color(0xFFE5F3EEL).value.toLong(), // accentRecordGreenTint
                    Color(0xE6374151L).value.toLong(), // accentRouteAlt
                    Color(0xFFFFFFFFL).value.toLong(), // accentRouteCasing
                    Color(0xFF002A80L).value.toLong(), // accentRoutePrimary
                    Color(0xFF9A3400L).value.toLong(), // accentSecondary
                    Color(0x249A3400L).value.toLong(), // accentSecondarySoft
                    Color(0xFF7A0012L).value.toLong(), // accentTimerRed
                    Color(0xFFFBE8EBL).value.toLong(), // accentTimerRedTint
                    Color(0xFF7A0012L).value.toLong(), // statusDanger
                    Color(0x247A0012L).value.toLong(), // statusDangerSoft
                    Color(0xFF004D33L).value.toLong(), // statusOk
                    Color(0x24004D33L).value.toLong(), // statusOkSoft
                    Color(0xFF7C3F00L).value.toLong(), // statusWarn
                    Color(0x267C3F00L).value.toLong(), // statusWarnSoft
                    Color(0xFF7A0012L).value.toLong(), // hudClimbHigh
                    Color(0xFF002A80L).value.toLong(), // hudClimbLow
                    Color(0xFF7C3F00L).value.toLong(), // hudClimbMed
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverArrow
                    Color(0xFF002A80L).value.toLong(), // hudManeuverBg
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverInk
                    Color(0xFF9A3400L).value.toLong(), // hudMetricAccent
                    Color(0xFF7A0012L).value.toLong(), // hudTimerAccent
                    Color(0xFF7A0012L).value.toLong(), // hudTimerRed
                    Color(0xFF004D33L).value.toLong(), // wearOk
                    Color(0x24004D33L).value.toLong(), // wearOkTint
                    Color(0xFF7A0012L).value.toLong(), // wearOverdue
                    Color(0x247A0012L).value.toLong(), // wearOverdueTint
                    Color(0xFF7C3F00L).value.toLong(), // wearSoon
                    Color(0x267C3F00L).value.toLong(), // wearSoonTint
                    Color(0xFF64748BL).value.toLong(), // mapBridgeCasing
                    Color(0x00000000L).value.toLong(), // mapBridgeShadow
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuilding
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuildingHigh
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuildingLow
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuildingMid
                    Color(0xFFAEB9C7L).value.toLong(), // mapBuildingOutline
                    Color(0x00000000L).value.toLong(), // mapBuildingShadow
                    Color(0x8C6B7280L).value.toLong(), // mapContour
                    Color(0xFF002A80L).value.toLong(), // mapCorridorStroke
                    Color(0xFF0B6B46L).value.toLong(), // mapCycleway
                    Color(0x94D5DCE6L).value.toLong(), // mapFog
                    Color(0x00000000L).value.toLong(), // mapFogCloudMacro
                    Color(0x00000000L).value.toLong(), // mapFogCloudMidtoneBody
                    Color(0x00000000L).value.toLong(), // mapFogCloudRim
                    Color(0x00000000L).value.toLong(), // mapFogCloudShadedUnderbelly
                    Color(0x00000000L).value.toLong(), // mapFogCloudSunlitCrest
                    Color(0x00000000L).value.toLong(), // mapFogCloudWisp
                    Color(0x94D5DCE6L).value.toLong(), // mapFogFill
                    Color(0xFF002A80L).value.toLong(), // mapFogFrontier
                    Color(0x00000000L).value.toLong(), // mapFogFrontierBloom
                    Color(0xFFCBE0CCL).value.toLong(), // mapForest
                    Color(0x00000000L).value.toLong(), // mapForestOutline
                    Color(0x2E002A80L).value.toLong(), // mapFrontierHalo
                    Color(0xFF002A80L).value.toLong(), // mapFrontierStroke
                    Color(0xFFE5F1E5L).value.toLong(), // mapGrass
                    Color(0xFFFFFFFFL).value.toLong(), // mapGround
                    Color(0xF5FFFFFFL).value.toLong(), // mapLabelHalo
                    Color(0xFF004D33L).value.toLong(), // mapLabelPark
                    Color(0xFF000000L).value.toLong(), // mapLabelPrimary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelSecondary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelTransit
                    Color(0xFF003D73L).value.toLong(), // mapLabelWater
                    Color(0xFFFFFFFFL).value.toLong(), // mapLand
                    Color(0xFFEDF0F5L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFF4F6F9L).value.toLong(), // mapLanduseResidential
                    Color(0xFFFFFFFFL).value.toLong(), // mapLightSun
                    Color(0xFFDCEBDCL).value.toLong(), // mapPark
                    Color(0xFF7C8798L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF002A80L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF002A80L).value.toLong(), // mapPlannedRoute
                    Color(0x29004D33L).value.toLong(), // mapPrivacyZone
                    Color(0xFF7B8594L).value.toLong(), // mapRail
                    Color(0x8C6B7280L).value.toLong(), // mapReliefContour
                    Color(0x4DFFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x24374151L).value.toLong(), // mapReliefShadow
                    Color(0x00000000L).value.toLong(), // mapReliefTerrace
                    Color(0x1ACBD5E1L).value.toLong(), // mapReliefTintHigh
                    Color(0xFFB4BFCDL).value.toLong(), // mapRoadCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMajor
                    Color(0xFFE5E9F0L).value.toLong(), // mapRoadMinor
                    Color(0xFFC2CBD6L).value.toLong(), // mapRoadMinorCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMotorway
                    Color(0xFF94A3B8L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadPrimary
                    Color(0xFFA3B1C2L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xBFEEF1F6L).value.toLong(), // mapRoadService
                    Color(0xFFFFFFFFL).value.toLong(), // mapRouteCasing
                    Color(0xFF002A80L).value.toLong(), // mapRouteHighlight
                    Color(0xFF002A80L).value.toLong(), // mapRouteStroke
                    Color(0xFFF0EFE7L).value.toLong(), // mapSand
                    Color(0x00000000L).value.toLong(), // mapSkyHorizonTop
                    Color(0xFF000000L).value.toLong(), // mapTrack
                    Color(0xFF000000L).value.toLong(), // mapTrackActive
                    Color(0xFFB3D4F0L).value.toLong(), // mapWater
                    Color(0x00000000L).value.toLong(), // mapWaterDepthShadow
                    Color(0x00000000L).value.toLong(), // mapWaterShallowRim
                    Color(0xFF79B4E2L).value.toLong(), // mapWaterStroke
                ),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                packedColors = longArrayOf(
                    Color(0x94D5DCE6L).value.toLong(), // fog
                    Color(0x00000000L).value.toLong(), // fogCloudMacro
                    Color(0x00000000L).value.toLong(), // fogCloudWisp
                    Color(0x00000000L).value.toLong(), // fogCloudRim
                    Color(0x00000000L).value.toLong(), // fogCloudSunlitCrest
                    Color(0x00000000L).value.toLong(), // fogCloudMidtoneBody
                    Color(0x00000000L).value.toLong(), // fogCloudShadedUnderbelly
                    Color(0x00000000L).value.toLong(), // fogFrontierBloom
                    Color(0x29004D33L).value.toLong(), // privacyZone
                    Color(0xFF002A80L).value.toLong(), // routeHighlight
                    Color(0xFF002A80L).value.toLong(), // corridorStroke
                    Color(0xFFFFFFFFL).value.toLong(), // ground
                    Color(0xFFF4F6F9L).value.toLong(), // landuseResidential
                    Color(0xFFEDF0F5L).value.toLong(), // landuseIndustrial
                    Color(0xFFCBE0CCL).value.toLong(), // forest
                    Color(0x00000000L).value.toLong(), // forestOutline
                    Color(0xFFDCEBDCL).value.toLong(), // park
                    Color(0xFFE5F1E5L).value.toLong(), // grass
                    Color(0xFFF0EFE7L).value.toLong(), // sand
                    Color(0xFFB3D4F0L).value.toLong(), // water
                    Color(0xFF79B4E2L).value.toLong(), // waterStroke
                    Color(0x00000000L).value.toLong(), // waterShallowRim
                    Color(0x00000000L).value.toLong(), // waterDepthShadow
                    Color(0xFFD8DFE8L).value.toLong(), // building
                    Color(0xFFD8DFE8L).value.toLong(), // buildingLow
                    Color(0xFFD8DFE8L).value.toLong(), // buildingMid
                    Color(0xFFD8DFE8L).value.toLong(), // buildingHigh
                    Color(0x00000000L).value.toLong(), // buildingShadow
                    Color(0xFFAEB9C7L).value.toLong(), // buildingOutline
                    Color(0xFFFFFFFFL).value.toLong(), // roadMotorway
                    Color(0xFF94A3B8L).value.toLong(), // roadMotorwayCasing
                    Color(0xFFFFFFFFL).value.toLong(), // roadPrimary
                    Color(0xFFA3B1C2L).value.toLong(), // roadPrimaryCasing
                    Color(0xFFFFFFFFL).value.toLong(), // roadFill
                    Color(0xFFB4BFCDL).value.toLong(), // roadCasing
                    Color(0xFFE5E9F0L).value.toLong(), // roadMinor
                    Color(0xFFC2CBD6L).value.toLong(), // roadMinorCasing
                    Color(0xBFEEF1F6L).value.toLong(), // roadService
                    Color(0xFF7C8798L).value.toLong(), // path
                    Color(0xFF0B6B46L).value.toLong(), // cycleway
                    Color(0xFF7B8594L).value.toLong(), // rail
                    Color(0xFF64748BL).value.toLong(), // bridgeCasing
                    Color(0x00000000L).value.toLong(), // bridgeShadow
                    Color(0xFFFFFFFFL).value.toLong(), // lightSun
                    Color(0x00000000L).value.toLong(), // reliefTerrace
                    Color(0x00000000L).value.toLong(), // skyHorizonTop
                    Color(0x8C6B7280L).value.toLong(), // contour
                    Color(0xFF000000L).value.toLong(), // labelPrimary
                    Color(0xFF1E242EL).value.toLong(), // labelSecondary
                    Color(0xF5FFFFFFL).value.toLong(), // labelHalo
                    Color(0xFF003D73L).value.toLong(), // labelWater
                    Color(0xFF004D33L).value.toLong(), // labelPark
                    Color(0xFF1E242EL).value.toLong(), // labelTransit
                    Color(0xFF002A80L).value.toLong(), // frontierStroke
                    Color(0x2E002A80L).value.toLong(), // frontierHalo
                    Color(0x24374151L).value.toLong(), // reliefShadow
                    Color(0x4DFFFFFFL).value.toLong(), // reliefHighlight
                    Color(0x1ACBD5E1L).value.toLong(), // reliefTintHigh
                    Color(0xFF000000L).value.toLong(), // track
                    Color(0xFF002A80L).value.toLong(), // plannedRoute
                    Color(0xFFFFFFFFL).value.toLong(), // routeCasing
                    Color(0xE6374151L).value.toLong(), // routeAlt
                    Color(0xFF002A80L).value.toLong(), // pinFill
                    Color(0xFFFFFFFFL).value.toLong(), // pinInk
                    Color(0xFFFFFFFFL).value.toLong(), // pinBorder
                ),
                hexStrings = arrayOf(
                    "#D5DCE694", // fogHex
                    "#D5DCE6", // fogHexRgb
                    "#000000", // fogCloudMacro
                    "#000000", // fogCloudWisp
                    "#000000", // fogCloudRim
                    "#000000", // fogCloudSunlitCrest
                    "#000000", // fogCloudMidtoneBody
                    "#000000", // fogCloudShadedUnderbelly
                    "#000000", // fogFrontierBloom
                    "#004D3329", // privacyZoneHex
                    "#FFFFFF", // ground
                    "#F4F6F9", // landuseResidential
                    "#EDF0F5", // landuseIndustrial
                    "#CBE0CC", // forest
                    "#000000", // forestOutline
                    "#DCEBDC", // park
                    "#E5F1E5", // grass
                    "#F0EFE7", // sand
                    "#B3D4F0", // water
                    "#79B4E2", // waterStroke
                    "#000000", // waterShallowRim
                    "#000000", // waterDepthShadow
                    "#D8DFE8", // building
                    "#D8DFE8", // buildingLow
                    "#D8DFE8", // buildingMid
                    "#D8DFE8", // buildingHigh
                    "#000000", // buildingShadow
                    "#AEB9C7", // buildingOutline
                    "#FFFFFF", // roadMotorway
                    "#94A3B8", // roadMotorwayCasing
                    "#FFFFFF", // roadPrimary
                    "#A3B1C2", // roadPrimaryCasing
                    "#FFFFFF", // roadFill
                    "#B4BFCD", // roadCasing
                    "#E5E9F0", // roadMinor
                    "#C2CBD6", // roadMinorCasing
                    "#EEF1F6", // roadService
                    "#7C8798", // path
                    "#0B6B46", // cycleway
                    "#7B8594", // rail
                    "#64748B", // bridgeCasing
                    "#000000", // bridgeShadow
                    "#FFFFFF", // lightSun
                    "#000000", // reliefTerrace
                    "#000000", // skyHorizonTop
                    "#6B7280", // contour
                    "#000000", // labelPrimary
                    "#1E242E", // labelSecondary
                    "#FFFFFF", // labelHalo
                    "#003D73", // labelWater
                    "#004D33", // labelPark
                    "#1E242E", // labelTransit
                    "#002A80", // frontierStroke
                    "#002A802E", // frontierHaloHex
                    "#374151", // reliefShadow
                    "#FFFFFF", // reliefHighlight
                    "#CBD5E1", // reliefTintHigh
                    "#000000", // track
                    "#002A80", // plannedRoute
                    "#FFFFFF", // routeCasing
                    "#374151", // routeAlt
                    "#002A80", // pinFill
                    "#FFFFFF", // pinInk
                    "#FFFFFF", // pinBorder
                ),
                alphas = floatArrayOf(
                    0.580392f, // fogAlpha
                    0.000000f, // fogCloudMacroAlpha
                    0.000000f, // fogCloudWispAlpha
                    0.000000f, // fogCloudRimAlpha
                    0.000000f, // fogCloudSunlitCrestAlpha
                    0.000000f, // fogCloudMidtoneBodyAlpha
                    0.000000f, // fogCloudShadedUnderbellyAlpha
                    0.000000f, // fogFrontierBloomAlpha
                    0.160784f, // privacyZoneAlpha
                    0.000000f, // forestOutlineAlpha
                    0.000000f, // waterShallowRimAlpha
                    0.000000f, // waterDepthShadowAlpha
                    0.000000f, // buildingShadowAlpha
                    1.000000f, // buildingOutlineAlpha
                    0.749020f, // roadServiceAlpha
                    1.000000f, // cyclewayAlpha
                    0.000000f, // bridgeShadowAlpha
                    0.000000f, // reliefTerraceAlpha
                    0.000000f, // skyHorizonTopAlpha
                    0.549020f, // contourAlpha
                    0.960784f, // labelHaloAlpha
                    1.000000f, // frontierStrokeAlpha
                    0.180392f, // frontierHaloAlpha
                    0.141176f, // reliefShadowAlpha
                    0.301961f, // reliefHighlightAlpha
                    0.101961f, // reliefTintHighAlpha
                    1.000000f, // routeCasingAlpha
                    0.901961f, // routeAltAlpha
                ),
                scalars = floatArrayOf(
                    0.0f, // hexInteriorOpacity
                    5.5f, // routeWidth
                    10.0f, // routeCasingWidth
                    1.35f, // frontierWidthZ10
                    1.45f, // frontierWidthZ12
                    1.55f, // frontierWidthZ14
                    1.65f, // frontierWidthZ15
                    1.75f, // frontierWidthZ17
                    0.38f, // hexFacetWidthMin
                    0.5f, // hexFacetWidthMax
                    13.5f, // hexFacetMinZoom
                    0.0f, // hexFacetOpacity
                    2.05f, // frontierMiterLimit
                    0.34f, // cloudClearingThreshold
                    0.3f, // cloudClearingSoftness
                    0.022f, // cloudCoverageBias
                    0.22f, // cloudTroughAlphaFloor
                    1.03f, // cloudPuffRadiusScale
                    0.78f, // cloudCanopySaturationH
                    1.08f, // cloudPuffContrast
                    1.12f, // cloudUnderbellyStrength
                    1.12f, // cloudLightingGain
                    0.0f, // cloudShadowOpacityScale
                    3.5f, // cloudShadowOffsetCells
                    0.74f, // cloudCrownHeightThreshold
                    0.0f, // cloudDeckBaseHeightM
                    0.0f, // cloudDeckThicknessM
                    54.0f, // buildingMaxHeightM
                    0.0f, // cloudAmphitheaterInsetMacroM
                    0.0f, // cloudAmphitheaterInsetUpperM
                    0.0f, // cloudCollar3dOpacityRatio
                    0.0f, // cloudCrownOpacity
                    1.0f, // routeXrayOpacity
                ),
                routeSolid = true,
                cloudParallaxLayers = 0,
            ),
            preset = TvVisualPreset.ALPINE,
            isDarkAppearance = false,
        )

        val ObsidianLight = TvTheme(
            mode = TvThemeMode.AtlasLight,
            colors = TvColorTokens(
                longArrayOf(
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceAtlasCard
                    Color(0xFFF5F7FAL).value.toLong(), // surfaceAtlasDock
                    Color(0xFFF5F7FAL).value.toLong(), // surfaceBase
                    Color(0xFFF5F7FAL).value.toLong(), // surfaceCanvas
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceCard
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceDock
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceElevated
                    Color(0xC7FFFFFFL).value.toLong(), // surfaceGlass
                    Color(0x170D1117L).value.toLong(), // surfaceGlassBorder
                    Color(0xEBFFFFFFL).value.toLong(), // surfaceGlassSpecular
                    Color(0x170D1117L).value.toLong(), // surfaceGlassStroke
                    Color(0xFFF5F7FAL).value.toLong(), // surfaceHudBase
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceHudCard
                    Color(0xFF0D1117L).value.toLong(), // surfaceInversePill
                    Color(0xFFFFFFFFL).value.toLong(), // surfacePrimary
                    Color(0x5C0D1117L).value.toLong(), // surfaceScrim
                    Color(0xFFEBF0F5L).value.toLong(), // surfaceSunken
                    Color(0x120D1117L).value.toLong(), // borderAtlasSubtle
                    Color(0x290D1117L).value.toLong(), // borderControl
                    Color(0xFF0052E6L).value.toLong(), // borderFocus
                    Color(0x120D1117L).value.toLong(), // borderSeparator
                    Color(0x290D1117L).value.toLong(), // borderStrong
                    Color(0x120D1117L).value.toLong(), // borderSubtle
                    Color(0xFF98A2B3L).value.toLong(), // inkDisabled
                    Color(0xFFFFFFFFL).value.toLong(), // inkInverse
                    Color(0xFF636D7EL).value.toLong(), // inkMuted
                    Color(0xFFFFFFFFL).value.toLong(), // inkOnAccent
                    Color(0xFF0D1117L).value.toLong(), // inkPrimary
                    Color(0xFF475467L).value.toLong(), // inkSecondary
                    Color(0xFF636D7EL).value.toLong(), // inkTertiary
                    Color(0xFFB25E09L).value.toLong(), // accentAmber
                    Color(0xFFB25E09L).value.toLong(), // accentAmberBorder
                    Color(0xFF0D1117L).value.toLong(), // accentAmberInk
                    Color(0xFFFCEEE7L).value.toLong(), // accentAmberTint
                    Color(0xFFE6EFFCL).value.toLong(), // accentCobaltTint
                    Color(0xFF0052E6L).value.toLong(), // accentCorridor
                    Color(0xDBD9531EL).value.toLong(), // accentFogFrontier
                    Color(0x33E05A22L).value.toLong(), // accentFogGlow
                    Color(0xFF0052E6L).value.toLong(), // accentPrimary
                    Color(0xFF003DB8L).value.toLong(), // accentPrimaryPressed
                    Color(0x1C0052E6L).value.toLong(), // accentPrimarySoft
                    Color(0x1C0052E6L).value.toLong(), // accentPrimaryTint
                    Color(0xFF0E7A55L).value.toLong(), // accentRecordGreen
                    Color(0xFFE5F3EEL).value.toLong(), // accentRecordGreenTint
                    Color(0xB864748BL).value.toLong(), // accentRouteAlt
                    Color(0xF2FFFFFFL).value.toLong(), // accentRouteCasing
                    Color(0xFF0052E6L).value.toLong(), // accentRoutePrimary
                    Color(0xFFC94612L).value.toLong(), // accentSecondary
                    Color(0x1FC94612L).value.toLong(), // accentSecondarySoft
                    Color(0xFFC81E32L).value.toLong(), // accentTimerRed
                    Color(0xFFFBE8EBL).value.toLong(), // accentTimerRedTint
                    Color(0xFFC81E32L).value.toLong(), // statusDanger
                    Color(0x1FC81E32L).value.toLong(), // statusDangerSoft
                    Color(0xFF0E7A55L).value.toLong(), // statusOk
                    Color(0x1F0E7A55L).value.toLong(), // statusOkSoft
                    Color(0xFFB25E09L).value.toLong(), // statusWarn
                    Color(0x21B25E09L).value.toLong(), // statusWarnSoft
                    Color(0xFFC81E32L).value.toLong(), // hudClimbHigh
                    Color(0xFF0E7A55L).value.toLong(), // hudClimbLow
                    Color(0xFFB25E09L).value.toLong(), // hudClimbMed
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverArrow
                    Color(0xFF0052E6L).value.toLong(), // hudManeuverBg
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverInk
                    Color(0xFFC94612L).value.toLong(), // hudMetricAccent
                    Color(0xFFC81E32L).value.toLong(), // hudTimerAccent
                    Color(0xFFC81E32L).value.toLong(), // hudTimerRed
                    Color(0xFF0E7A55L).value.toLong(), // wearOk
                    Color(0x1F0E7A55L).value.toLong(), // wearOkTint
                    Color(0xFFC81E32L).value.toLong(), // wearOverdue
                    Color(0x1FC81E32L).value.toLong(), // wearOverdueTint
                    Color(0xFFB25E09L).value.toLong(), // wearSoon
                    Color(0x21B25E09L).value.toLong(), // wearSoonTint
                    Color(0xFFB4BFCEL).value.toLong(), // mapBridgeCasing
                    Color(0x24000000L).value.toLong(), // mapBridgeShadow
                    Color(0xFFE2DDD3L).value.toLong(), // mapBuilding
                    Color(0xFFF1EEE8L).value.toLong(), // mapBuildingHigh
                    Color(0xFFEAE5DAL).value.toLong(), // mapBuildingLow
                    Color(0xFFE2DDD3L).value.toLong(), // mapBuildingMid
                    Color(0xFFCFC9BCL).value.toLong(), // mapBuildingOutline
                    Color(0x171A2230L).value.toLong(), // mapBuildingShadow
                    Color(0xFF7C5A3CL).value.toLong(), // mapContour
                    Color(0xFF0052E6L).value.toLong(), // mapCorridorStroke
                    Color(0xE60E7A55L).value.toLong(), // mapCycleway
                    Color(0x38D8E4F4L).value.toLong(), // mapFog
                    Color(0xF5FFFFFFL).value.toLong(), // mapFogCloudMacro
                    Color(0xFFEEF4FCL).value.toLong(), // mapFogCloudMidtoneBody
                    Color(0x57FFFFFFL).value.toLong(), // mapFogCloudRim
                    Color(0xFFC2D3E8L).value.toLong(), // mapFogCloudShadedUnderbelly
                    Color(0xFFFFFFFFL).value.toLong(), // mapFogCloudSunlitCrest
                    Color(0xB8F4F8FDL).value.toLong(), // mapFogCloudWisp
                    Color(0x38D8E4F4L).value.toLong(), // mapFogFill
                    Color(0xDBD9531EL).value.toLong(), // mapFogFrontier
                    Color(0x24E05A22L).value.toLong(), // mapFogFrontierBloom
                    Color(0xFFB8D8BDL).value.toLong(), // mapForest
                    Color(0x389EC4A6L).value.toLong(), // mapForestOutline
                    Color(0x33E05A22L).value.toLong(), // mapFrontierHalo
                    Color(0xDBD9531EL).value.toLong(), // mapFrontierStroke
                    Color(0xFFE2F0DCL).value.toLong(), // mapGrass
                    Color(0xFFF5F3EEL).value.toLong(), // mapGround
                    Color(0xEBF5F7FAL).value.toLong(), // mapLabelHalo
                    Color(0xFF0E6647L).value.toLong(), // mapLabelPark
                    Color(0xFF161E29L).value.toLong(), // mapLabelPrimary
                    Color(0xFF4B586BL).value.toLong(), // mapLabelSecondary
                    Color(0xFF3E4C60L).value.toLong(), // mapLabelTransit
                    Color(0xFF164E7AL).value.toLong(), // mapLabelWater
                    Color(0xFFF5F3EEL).value.toLong(), // mapLand
                    Color(0xFFE7E5DFL).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFEEEBE4L).value.toLong(), // mapLanduseResidential
                    Color(0xFFFFF9EEL).value.toLong(), // mapLightSun
                    Color(0xFFD1E8D3L).value.toLong(), // mapPark
                    Color(0xFFB8AEA0L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF0052E6L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF0052E6L).value.toLong(), // mapPlannedRoute
                    Color(0x290E7A55L).value.toLong(), // mapPrivacyZone
                    Color(0xFFA8B3C2L).value.toLong(), // mapRail
                    Color(0xFF7C5A3CL).value.toLong(), // mapReliefContour
                    Color(0x42FFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x1F5B6678L).value.toLong(), // mapReliefShadow
                    Color(0xFFE6E1D5L).value.toLong(), // mapReliefTerrace
                    Color(0x1FCBD5E1L).value.toLong(), // mapReliefTintHigh
                    Color(0xFFD5D2C9L).value.toLong(), // mapRoadCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMajor
                    Color(0xFFFAF9F6L).value.toLong(), // mapRoadMinor
                    Color(0xFFE2E7EEL).value.toLong(), // mapRoadMinorCasing
                    Color(0xFFF9E5B7L).value.toLong(), // mapRoadMotorway
                    Color(0xFFD6BC85L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFFFDF6E3L).value.toLong(), // mapRoadPrimary
                    Color(0xFFDDD3BCL).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xBFF3F1ECL).value.toLong(), // mapRoadService
                    Color(0xF2FFFFFFL).value.toLong(), // mapRouteCasing
                    Color(0xFF0052E6L).value.toLong(), // mapRouteHighlight
                    Color(0xFF0052E6L).value.toLong(), // mapRouteStroke
                    Color(0xFFEFECE3L).value.toLong(), // mapSand
                    Color(0xD9EAF0F8L).value.toLong(), // mapSkyHorizonTop
                    Color(0xFF0D1117L).value.toLong(), // mapTrack
                    Color(0xFF0D1117L).value.toLong(), // mapTrackActive
                    Color(0xFFB2D5F0L).value.toLong(), // mapWater
                    Color(0x3D6D9AC2L).value.toLong(), // mapWaterDepthShadow
                    Color(0x7AD4EAFBL).value.toLong(), // mapWaterShallowRim
                    Color(0xFF7BA8CEL).value.toLong(), // mapWaterStroke
                ),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.11f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.09f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.05f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                packedColors = longArrayOf(
                    Color(0x38D8E4F4L).value.toLong(), // fog
                    Color(0xF5FFFFFFL).value.toLong(), // fogCloudMacro
                    Color(0xB8F4F8FDL).value.toLong(), // fogCloudWisp
                    Color(0x57FFFFFFL).value.toLong(), // fogCloudRim
                    Color(0xFFFFFFFFL).value.toLong(), // fogCloudSunlitCrest
                    Color(0xFFEEF4FCL).value.toLong(), // fogCloudMidtoneBody
                    Color(0xFFC2D3E8L).value.toLong(), // fogCloudShadedUnderbelly
                    Color(0x24E05A22L).value.toLong(), // fogFrontierBloom
                    Color(0x290E7A55L).value.toLong(), // privacyZone
                    Color(0xFF0052E6L).value.toLong(), // routeHighlight
                    Color(0xFF0052E6L).value.toLong(), // corridorStroke
                    Color(0xFFF5F3EEL).value.toLong(), // ground
                    Color(0xFFEEEBE4L).value.toLong(), // landuseResidential
                    Color(0xFFE7E5DFL).value.toLong(), // landuseIndustrial
                    Color(0xFFB8D8BDL).value.toLong(), // forest
                    Color(0x389EC4A6L).value.toLong(), // forestOutline
                    Color(0xFFD1E8D3L).value.toLong(), // park
                    Color(0xFFE2F0DCL).value.toLong(), // grass
                    Color(0xFFEFECE3L).value.toLong(), // sand
                    Color(0xFFB2D5F0L).value.toLong(), // water
                    Color(0xFF7BA8CEL).value.toLong(), // waterStroke
                    Color(0x7AD4EAFBL).value.toLong(), // waterShallowRim
                    Color(0x3D6D9AC2L).value.toLong(), // waterDepthShadow
                    Color(0xFFE2DDD3L).value.toLong(), // building
                    Color(0xFFEAE5DAL).value.toLong(), // buildingLow
                    Color(0xFFE2DDD3L).value.toLong(), // buildingMid
                    Color(0xFFF1EEE8L).value.toLong(), // buildingHigh
                    Color(0x171A2230L).value.toLong(), // buildingShadow
                    Color(0xFFCFC9BCL).value.toLong(), // buildingOutline
                    Color(0xFFF9E5B7L).value.toLong(), // roadMotorway
                    Color(0xFFD6BC85L).value.toLong(), // roadMotorwayCasing
                    Color(0xFFFDF6E3L).value.toLong(), // roadPrimary
                    Color(0xFFDDD3BCL).value.toLong(), // roadPrimaryCasing
                    Color(0xFFFFFFFFL).value.toLong(), // roadFill
                    Color(0xFFD5D2C9L).value.toLong(), // roadCasing
                    Color(0xFFFAF9F6L).value.toLong(), // roadMinor
                    Color(0xFFE2E7EEL).value.toLong(), // roadMinorCasing
                    Color(0xBFF3F1ECL).value.toLong(), // roadService
                    Color(0xFFB8AEA0L).value.toLong(), // path
                    Color(0xE60E7A55L).value.toLong(), // cycleway
                    Color(0xFFA8B3C2L).value.toLong(), // rail
                    Color(0xFFB4BFCEL).value.toLong(), // bridgeCasing
                    Color(0x24000000L).value.toLong(), // bridgeShadow
                    Color(0xFFFFF9EEL).value.toLong(), // lightSun
                    Color(0xFFE6E1D5L).value.toLong(), // reliefTerrace
                    Color(0xD9EAF0F8L).value.toLong(), // skyHorizonTop
                    Color(0xFF7C5A3CL).value.toLong(), // contour
                    Color(0xFF161E29L).value.toLong(), // labelPrimary
                    Color(0xFF4B586BL).value.toLong(), // labelSecondary
                    Color(0xEBF5F7FAL).value.toLong(), // labelHalo
                    Color(0xFF164E7AL).value.toLong(), // labelWater
                    Color(0xFF0E6647L).value.toLong(), // labelPark
                    Color(0xFF3E4C60L).value.toLong(), // labelTransit
                    Color(0xDBD9531EL).value.toLong(), // frontierStroke
                    Color(0x33E05A22L).value.toLong(), // frontierHalo
                    Color(0x1F5B6678L).value.toLong(), // reliefShadow
                    Color(0x42FFFFFFL).value.toLong(), // reliefHighlight
                    Color(0x1FCBD5E1L).value.toLong(), // reliefTintHigh
                    Color(0xFF0D1117L).value.toLong(), // track
                    Color(0xFF0052E6L).value.toLong(), // plannedRoute
                    Color(0xF2FFFFFFL).value.toLong(), // routeCasing
                    Color(0xB864748BL).value.toLong(), // routeAlt
                    Color(0xFF0052E6L).value.toLong(), // pinFill
                    Color(0xFFFFFFFFL).value.toLong(), // pinInk
                    Color(0xFFFFFFFFL).value.toLong(), // pinBorder
                ),
                hexStrings = arrayOf(
                    "#D8E4F438", // fogHex
                    "#D8E4F4", // fogHexRgb
                    "#FFFFFF", // fogCloudMacro
                    "#F4F8FD", // fogCloudWisp
                    "#FFFFFF", // fogCloudRim
                    "#FFFFFF", // fogCloudSunlitCrest
                    "#EEF4FC", // fogCloudMidtoneBody
                    "#C2D3E8", // fogCloudShadedUnderbelly
                    "#E05A22", // fogFrontierBloom
                    "#0E7A5529", // privacyZoneHex
                    "#F5F3EE", // ground
                    "#EEEBE4", // landuseResidential
                    "#E7E5DF", // landuseIndustrial
                    "#B8D8BD", // forest
                    "#9EC4A6", // forestOutline
                    "#D1E8D3", // park
                    "#E2F0DC", // grass
                    "#EFECE3", // sand
                    "#B2D5F0", // water
                    "#7BA8CE", // waterStroke
                    "#D4EAFB", // waterShallowRim
                    "#6D9AC2", // waterDepthShadow
                    "#E2DDD3", // building
                    "#EAE5DA", // buildingLow
                    "#E2DDD3", // buildingMid
                    "#F1EEE8", // buildingHigh
                    "#1A2230", // buildingShadow
                    "#CFC9BC", // buildingOutline
                    "#F9E5B7", // roadMotorway
                    "#D6BC85", // roadMotorwayCasing
                    "#FDF6E3", // roadPrimary
                    "#DDD3BC", // roadPrimaryCasing
                    "#FFFFFF", // roadFill
                    "#D5D2C9", // roadCasing
                    "#FAF9F6", // roadMinor
                    "#E2E7EE", // roadMinorCasing
                    "#F3F1EC", // roadService
                    "#B8AEA0", // path
                    "#0E7A55", // cycleway
                    "#A8B3C2", // rail
                    "#B4BFCE", // bridgeCasing
                    "#000000", // bridgeShadow
                    "#FFF9EE", // lightSun
                    "#E6E1D5", // reliefTerrace
                    "#EAF0F8", // skyHorizonTop
                    "#7C5A3C", // contour
                    "#161E29", // labelPrimary
                    "#4B586B", // labelSecondary
                    "#F5F7FA", // labelHalo
                    "#164E7A", // labelWater
                    "#0E6647", // labelPark
                    "#3E4C60", // labelTransit
                    "#D9531E", // frontierStroke
                    "#E05A2233", // frontierHaloHex
                    "#5B6678", // reliefShadow
                    "#FFFFFF", // reliefHighlight
                    "#CBD5E1", // reliefTintHigh
                    "#0D1117", // track
                    "#0052E6", // plannedRoute
                    "#FFFFFF", // routeCasing
                    "#64748B", // routeAlt
                    "#0052E6", // pinFill
                    "#FFFFFF", // pinInk
                    "#FFFFFF", // pinBorder
                ),
                alphas = floatArrayOf(
                    0.219608f, // fogAlpha
                    0.960784f, // fogCloudMacroAlpha
                    0.721569f, // fogCloudWispAlpha
                    0.341176f, // fogCloudRimAlpha
                    1.000000f, // fogCloudSunlitCrestAlpha
                    1.000000f, // fogCloudMidtoneBodyAlpha
                    1.000000f, // fogCloudShadedUnderbellyAlpha
                    0.141176f, // fogFrontierBloomAlpha
                    0.160784f, // privacyZoneAlpha
                    0.219608f, // forestOutlineAlpha
                    0.478431f, // waterShallowRimAlpha
                    0.239216f, // waterDepthShadowAlpha
                    0.090196f, // buildingShadowAlpha
                    1.000000f, // buildingOutlineAlpha
                    0.749020f, // roadServiceAlpha
                    0.901961f, // cyclewayAlpha
                    0.141176f, // bridgeShadowAlpha
                    1.000000f, // reliefTerraceAlpha
                    0.850980f, // skyHorizonTopAlpha
                    1.000000f, // contourAlpha
                    0.921569f, // labelHaloAlpha
                    0.858824f, // frontierStrokeAlpha
                    0.200000f, // frontierHaloAlpha
                    0.121569f, // reliefShadowAlpha
                    0.258824f, // reliefHighlightAlpha
                    0.121569f, // reliefTintHighAlpha
                    0.949020f, // routeCasingAlpha
                    0.721569f, // routeAltAlpha
                ),
                scalars = floatArrayOf(
                    0.0f, // hexInteriorOpacity
                    5.5f, // routeWidth
                    10.0f, // routeCasingWidth
                    0.7f, // frontierWidthZ10
                    0.9f, // frontierWidthZ12
                    1.1f, // frontierWidthZ14
                    1.25f, // frontierWidthZ15
                    1.4f, // frontierWidthZ17
                    0.38f, // hexFacetWidthMin
                    0.5f, // hexFacetWidthMax
                    13.5f, // hexFacetMinZoom
                    0.075f, // hexFacetOpacity
                    2.05f, // frontierMiterLimit
                    0.34f, // cloudClearingThreshold
                    0.3f, // cloudClearingSoftness
                    0.022f, // cloudCoverageBias
                    0.22f, // cloudTroughAlphaFloor
                    1.03f, // cloudPuffRadiusScale
                    0.78f, // cloudCanopySaturationH
                    1.08f, // cloudPuffContrast
                    1.12f, // cloudUnderbellyStrength
                    1.12f, // cloudLightingGain
                    1.35f, // cloudShadowOpacityScale
                    3.5f, // cloudShadowOffsetCells
                    0.74f, // cloudCrownHeightThreshold
                    58.0f, // cloudDeckBaseHeightM
                    24.0f, // cloudDeckThicknessM
                    54.0f, // buildingMaxHeightM
                    68.0f, // cloudAmphitheaterInsetMacroM
                    96.0f, // cloudAmphitheaterInsetUpperM
                    0.25f, // cloudCollar3dOpacityRatio
                    0.9f, // cloudCrownOpacity
                    0.38f, // routeXrayOpacity
                ),
                routeSolid = true,
                cloudParallaxLayers = 3,
            ),
            preset = TvVisualPreset.OBSIDIAN,
            isDarkAppearance = false,
        )

        val ObsidianDark = TvTheme(
            mode = TvThemeMode.AtlasDark,
            colors = TvColorTokens(
                longArrayOf(
                    Color(0xFF11151EL).value.toLong(), // surfaceAtlasCard
                    Color(0xFF090B10L).value.toLong(), // surfaceAtlasDock
                    Color(0xFF090B10L).value.toLong(), // surfaceBase
                    Color(0xFF090B10L).value.toLong(), // surfaceCanvas
                    Color(0xFF11151EL).value.toLong(), // surfaceCard
                    Color(0xFF11151EL).value.toLong(), // surfaceDock
                    Color(0xFF181E2AL).value.toLong(), // surfaceElevated
                    Color(0xC711151EL).value.toLong(), // surfaceGlass
                    Color(0x1CFFFFFFL).value.toLong(), // surfaceGlassBorder
                    Color(0x2EFFFFFFL).value.toLong(), // surfaceGlassSpecular
                    Color(0x1CFFFFFFL).value.toLong(), // surfaceGlassStroke
                    Color(0xFF090B10L).value.toLong(), // surfaceHudBase
                    Color(0xFF11151EL).value.toLong(), // surfaceHudCard
                    Color(0xFFF3F6FAL).value.toLong(), // surfaceInversePill
                    Color(0xFF11151EL).value.toLong(), // surfacePrimary
                    Color(0xA3020408L).value.toLong(), // surfaceScrim
                    Color(0xFF0D1017L).value.toLong(), // surfaceSunken
                    Color(0x12FFFFFFL).value.toLong(), // borderAtlasSubtle
                    Color(0x29FFFFFFL).value.toLong(), // borderControl
                    Color(0xFF4F95FFL).value.toLong(), // borderFocus
                    Color(0x12FFFFFFL).value.toLong(), // borderSeparator
                    Color(0x29FFFFFFL).value.toLong(), // borderStrong
                    Color(0x12FFFFFFL).value.toLong(), // borderSubtle
                    Color(0xFF4E586BL).value.toLong(), // inkDisabled
                    Color(0xFF090B10L).value.toLong(), // inkInverse
                    Color(0xFF8591A6L).value.toLong(), // inkMuted
                    Color(0xFF061021L).value.toLong(), // inkOnAccent
                    Color(0xFFF3F6FAL).value.toLong(), // inkPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // inkSecondary
                    Color(0xFF8591A6L).value.toLong(), // inkTertiary
                    Color(0xFFFBBF24L).value.toLong(), // accentAmber
                    Color(0xFFFBBF24L).value.toLong(), // accentAmberBorder
                    Color(0xFF090B10L).value.toLong(), // accentAmberInk
                    Color(0xFF2D220DL).value.toLong(), // accentAmberTint
                    Color(0xFF101E38L).value.toLong(), // accentCobaltTint
                    Color(0xFF4F95FFL).value.toLong(), // accentCorridor
                    Color(0xE02DD4BFL).value.toLong(), // accentFogFrontier
                    Color(0x3D2DD4BFL).value.toLong(), // accentFogGlow
                    Color(0xFF4F95FFL).value.toLong(), // accentPrimary
                    Color(0xFF3A80EBL).value.toLong(), // accentPrimaryPressed
                    Color(0x264F95FFL).value.toLong(), // accentPrimarySoft
                    Color(0x264F95FFL).value.toLong(), // accentPrimaryTint
                    Color(0xFF34D399L).value.toLong(), // accentRecordGreen
                    Color(0xFF0F2921L).value.toLong(), // accentRecordGreenTint
                    Color(0xBF647896L).value.toLong(), // accentRouteAlt
                    Color(0xF2090B10L).value.toLong(), // accentRouteCasing
                    Color(0xFF5CA0FFL).value.toLong(), // accentRoutePrimary
                    Color(0xFF2DD4BFL).value.toLong(), // accentSecondary
                    Color(0x242DD4BFL).value.toLong(), // accentSecondarySoft
                    Color(0xFFFB7185L).value.toLong(), // accentTimerRed
                    Color(0xFF32151CL).value.toLong(), // accentTimerRedTint
                    Color(0xFFFB7185L).value.toLong(), // statusDanger
                    Color(0x26FB7185L).value.toLong(), // statusDangerSoft
                    Color(0xFF34D399L).value.toLong(), // statusOk
                    Color(0x2434D399L).value.toLong(), // statusOkSoft
                    Color(0xFFFBBF24L).value.toLong(), // statusWarn
                    Color(0x26FBBF24L).value.toLong(), // statusWarnSoft
                    Color(0xFFFB7185L).value.toLong(), // hudClimbHigh
                    Color(0xFF4F95FFL).value.toLong(), // hudClimbLow
                    Color(0xFFFBBF24L).value.toLong(), // hudClimbMed
                    Color(0xFF061021L).value.toLong(), // hudManeuverArrow
                    Color(0xFF4F95FFL).value.toLong(), // hudManeuverBg
                    Color(0xFF061021L).value.toLong(), // hudManeuverInk
                    Color(0xFF2DD4BFL).value.toLong(), // hudMetricAccent
                    Color(0xFFFB7185L).value.toLong(), // hudTimerAccent
                    Color(0xFFFB7185L).value.toLong(), // hudTimerRed
                    Color(0xFF34D399L).value.toLong(), // wearOk
                    Color(0x2434D399L).value.toLong(), // wearOkTint
                    Color(0xFFFB7185L).value.toLong(), // wearOverdue
                    Color(0x26FB7185L).value.toLong(), // wearOverdueTint
                    Color(0xFFFBBF24L).value.toLong(), // wearSoon
                    Color(0x26FBBF24L).value.toLong(), // wearSoonTint
                    Color(0xFF06080EL).value.toLong(), // mapBridgeCasing
                    Color(0x52000000L).value.toLong(), // mapBridgeShadow
                    Color(0xFF1C263AL).value.toLong(), // mapBuilding
                    Color(0xFF25324BL).value.toLong(), // mapBuildingHigh
                    Color(0xFF161E2EL).value.toLong(), // mapBuildingLow
                    Color(0xFF1C263AL).value.toLong(), // mapBuildingMid
                    Color(0xA62E3D59L).value.toLong(), // mapBuildingOutline
                    Color(0x61020409L).value.toLong(), // mapBuildingShadow
                    Color(0xFF8AB4E8L).value.toLong(), // mapContour
                    Color(0xFF4F95FFL).value.toLong(), // mapCorridorStroke
                    Color(0xC72DD4BFL).value.toLong(), // mapCycleway
                    Color(0x5C050914L).value.toLong(), // mapFog
                    Color(0xED7492C4L).value.toLong(), // mapFogCloudMacro
                    Color(0xFF17233BL).value.toLong(), // mapFogCloudMidtoneBody
                    Color(0x5246618FL).value.toLong(), // mapFogCloudRim
                    Color(0xFF0D1528L).value.toLong(), // mapFogCloudShadedUnderbelly
                    Color(0xFF35496EL).value.toLong(), // mapFogCloudSunlitCrest
                    Color(0xAD5272A8L).value.toLong(), // mapFogCloudWisp
                    Color(0x5C050914L).value.toLong(), // mapFogFill
                    Color(0xE02DD4BFL).value.toLong(), // mapFogFrontier
                    Color(0x332DD4BFL).value.toLong(), // mapFogFrontierBloom
                    Color(0xFF0D1F1AL).value.toLong(), // mapForest
                    Color(0x471D3B32L).value.toLong(), // mapForestOutline
                    Color(0x3D2DD4BFL).value.toLong(), // mapFrontierHalo
                    Color(0xE02DD4BFL).value.toLong(), // mapFrontierStroke
                    Color(0xFF142922L).value.toLong(), // mapGrass
                    Color(0xFF0D121DL).value.toLong(), // mapGround
                    Color(0xEB090B10L).value.toLong(), // mapLabelHalo
                    Color(0xFF5ED4A8L).value.toLong(), // mapLabelPark
                    Color(0xFFE6ECF5L).value.toLong(), // mapLabelPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // mapLabelSecondary
                    Color(0xFFA6B4C9L).value.toLong(), // mapLabelTransit
                    Color(0xFF76BCEFL).value.toLong(), // mapLabelWater
                    Color(0xFF0D121DL).value.toLong(), // mapLand
                    Color(0xFF0F1420L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFF111726L).value.toLong(), // mapLanduseResidential
                    Color(0xFF8AB4F8L).value.toLong(), // mapLightSun
                    Color(0xFF122721L).value.toLong(), // mapPark
                    Color(0xFF2E4152L).value.toLong(), // mapPath
                    Color(0xFF090B10L).value.toLong(), // mapPinBorder
                    Color(0xFF4F95FFL).value.toLong(), // mapPinFill
                    Color(0xFF061021L).value.toLong(), // mapPinInk
                    Color(0xFF5CA0FFL).value.toLong(), // mapPlannedRoute
                    Color(0x2E2DD4BFL).value.toLong(), // mapPrivacyZone
                    Color(0xFF2B3548L).value.toLong(), // mapRail
                    Color(0xFF8AB4E8L).value.toLong(), // mapReliefContour
                    Color(0x24475D85L).value.toLong(), // mapReliefHighlight
                    Color(0x52020408L).value.toLong(), // mapReliefShadow
                    Color(0xFF182336L).value.toLong(), // mapReliefTerrace
                    Color(0x2423324DL).value.toLong(), // mapReliefTintHigh
                    Color(0xFF0C111CL).value.toLong(), // mapRoadCasing
                    Color(0xFF212C40L).value.toLong(), // mapRoadFill
                    Color(0xFF212C40L).value.toLong(), // mapRoadMajor
                    Color(0xFF182030L).value.toLong(), // mapRoadMinor
                    Color(0xFF0C1018L).value.toLong(), // mapRoadMinorCasing
                    Color(0xFF33415CL).value.toLong(), // mapRoadMotorway
                    Color(0xFF080C15L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFF28344BL).value.toLong(), // mapRoadPrimary
                    Color(0xFF0A0E18L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xB0131A28L).value.toLong(), // mapRoadService
                    Color(0xF2090B10L).value.toLong(), // mapRouteCasing
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteHighlight
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteStroke
                    Color(0xFF1A1E26L).value.toLong(), // mapSand
                    Color(0xEB0B1324L).value.toLong(), // mapSkyHorizonTop
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrack
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrackActive
                    Color(0xFF0C2038L).value.toLong(), // mapWater
                    Color(0x52061326L).value.toLong(), // mapWaterDepthShadow
                    Color(0x7A183B63L).value.toLong(), // mapWaterShallowRim
                    Color(0xFF245180L).value.toLong(), // mapWaterStroke
                ),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.48f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.42f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                packedColors = longArrayOf(
                    Color(0x5C050914L).value.toLong(), // fog
                    Color(0xED7492C4L).value.toLong(), // fogCloudMacro
                    Color(0xAD5272A8L).value.toLong(), // fogCloudWisp
                    Color(0x5246618FL).value.toLong(), // fogCloudRim
                    Color(0xFF35496EL).value.toLong(), // fogCloudSunlitCrest
                    Color(0xFF17233BL).value.toLong(), // fogCloudMidtoneBody
                    Color(0xFF0D1528L).value.toLong(), // fogCloudShadedUnderbelly
                    Color(0x332DD4BFL).value.toLong(), // fogFrontierBloom
                    Color(0x2E2DD4BFL).value.toLong(), // privacyZone
                    Color(0xFF5CA0FFL).value.toLong(), // routeHighlight
                    Color(0xFF4F95FFL).value.toLong(), // corridorStroke
                    Color(0xFF0D121DL).value.toLong(), // ground
                    Color(0xFF111726L).value.toLong(), // landuseResidential
                    Color(0xFF0F1420L).value.toLong(), // landuseIndustrial
                    Color(0xFF0D1F1AL).value.toLong(), // forest
                    Color(0x471D3B32L).value.toLong(), // forestOutline
                    Color(0xFF122721L).value.toLong(), // park
                    Color(0xFF142922L).value.toLong(), // grass
                    Color(0xFF1A1E26L).value.toLong(), // sand
                    Color(0xFF0C2038L).value.toLong(), // water
                    Color(0xFF245180L).value.toLong(), // waterStroke
                    Color(0x7A183B63L).value.toLong(), // waterShallowRim
                    Color(0x52061326L).value.toLong(), // waterDepthShadow
                    Color(0xFF1C263AL).value.toLong(), // building
                    Color(0xFF161E2EL).value.toLong(), // buildingLow
                    Color(0xFF1C263AL).value.toLong(), // buildingMid
                    Color(0xFF25324BL).value.toLong(), // buildingHigh
                    Color(0x61020409L).value.toLong(), // buildingShadow
                    Color(0xA62E3D59L).value.toLong(), // buildingOutline
                    Color(0xFF33415CL).value.toLong(), // roadMotorway
                    Color(0xFF080C15L).value.toLong(), // roadMotorwayCasing
                    Color(0xFF28344BL).value.toLong(), // roadPrimary
                    Color(0xFF0A0E18L).value.toLong(), // roadPrimaryCasing
                    Color(0xFF212C40L).value.toLong(), // roadFill
                    Color(0xFF0C111CL).value.toLong(), // roadCasing
                    Color(0xFF182030L).value.toLong(), // roadMinor
                    Color(0xFF0C1018L).value.toLong(), // roadMinorCasing
                    Color(0xB0131A28L).value.toLong(), // roadService
                    Color(0xFF2E4152L).value.toLong(), // path
                    Color(0xC72DD4BFL).value.toLong(), // cycleway
                    Color(0xFF2B3548L).value.toLong(), // rail
                    Color(0xFF06080EL).value.toLong(), // bridgeCasing
                    Color(0x52000000L).value.toLong(), // bridgeShadow
                    Color(0xFF8AB4F8L).value.toLong(), // lightSun
                    Color(0xFF182336L).value.toLong(), // reliefTerrace
                    Color(0xEB0B1324L).value.toLong(), // skyHorizonTop
                    Color(0xFF8AB4E8L).value.toLong(), // contour
                    Color(0xFFE6ECF5L).value.toLong(), // labelPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // labelSecondary
                    Color(0xEB090B10L).value.toLong(), // labelHalo
                    Color(0xFF76BCEFL).value.toLong(), // labelWater
                    Color(0xFF5ED4A8L).value.toLong(), // labelPark
                    Color(0xFFA6B4C9L).value.toLong(), // labelTransit
                    Color(0xE02DD4BFL).value.toLong(), // frontierStroke
                    Color(0x3D2DD4BFL).value.toLong(), // frontierHalo
                    Color(0x52020408L).value.toLong(), // reliefShadow
                    Color(0x24475D85L).value.toLong(), // reliefHighlight
                    Color(0x2423324DL).value.toLong(), // reliefTintHigh
                    Color(0xFFF3F6FAL).value.toLong(), // track
                    Color(0xFF5CA0FFL).value.toLong(), // plannedRoute
                    Color(0xF2090B10L).value.toLong(), // routeCasing
                    Color(0xBF647896L).value.toLong(), // routeAlt
                    Color(0xFF4F95FFL).value.toLong(), // pinFill
                    Color(0xFF061021L).value.toLong(), // pinInk
                    Color(0xFF090B10L).value.toLong(), // pinBorder
                ),
                hexStrings = arrayOf(
                    "#0509145C", // fogHex
                    "#050914", // fogHexRgb
                    "#7492C4", // fogCloudMacro
                    "#5272A8", // fogCloudWisp
                    "#46618F", // fogCloudRim
                    "#35496E", // fogCloudSunlitCrest
                    "#17233B", // fogCloudMidtoneBody
                    "#0D1528", // fogCloudShadedUnderbelly
                    "#2DD4BF", // fogFrontierBloom
                    "#2DD4BF2E", // privacyZoneHex
                    "#0D121D", // ground
                    "#111726", // landuseResidential
                    "#0F1420", // landuseIndustrial
                    "#0D1F1A", // forest
                    "#1D3B32", // forestOutline
                    "#122721", // park
                    "#142922", // grass
                    "#1A1E26", // sand
                    "#0C2038", // water
                    "#245180", // waterStroke
                    "#183B63", // waterShallowRim
                    "#061326", // waterDepthShadow
                    "#1C263A", // building
                    "#161E2E", // buildingLow
                    "#1C263A", // buildingMid
                    "#25324B", // buildingHigh
                    "#020409", // buildingShadow
                    "#2E3D59", // buildingOutline
                    "#33415C", // roadMotorway
                    "#080C15", // roadMotorwayCasing
                    "#28344B", // roadPrimary
                    "#0A0E18", // roadPrimaryCasing
                    "#212C40", // roadFill
                    "#0C111C", // roadCasing
                    "#182030", // roadMinor
                    "#0C1018", // roadMinorCasing
                    "#131A28", // roadService
                    "#2E4152", // path
                    "#2DD4BF", // cycleway
                    "#2B3548", // rail
                    "#06080E", // bridgeCasing
                    "#000000", // bridgeShadow
                    "#8AB4F8", // lightSun
                    "#182336", // reliefTerrace
                    "#0B1324", // skyHorizonTop
                    "#8AB4E8", // contour
                    "#E6ECF5", // labelPrimary
                    "#9AA5B8", // labelSecondary
                    "#090B10", // labelHalo
                    "#76BCEF", // labelWater
                    "#5ED4A8", // labelPark
                    "#A6B4C9", // labelTransit
                    "#2DD4BF", // frontierStroke
                    "#2DD4BF3D", // frontierHaloHex
                    "#020408", // reliefShadow
                    "#475D85", // reliefHighlight
                    "#23324D", // reliefTintHigh
                    "#F3F6FA", // track
                    "#5CA0FF", // plannedRoute
                    "#090B10", // routeCasing
                    "#647896", // routeAlt
                    "#4F95FF", // pinFill
                    "#061021", // pinInk
                    "#090B10", // pinBorder
                ),
                alphas = floatArrayOf(
                    0.360784f, // fogAlpha
                    0.929412f, // fogCloudMacroAlpha
                    0.678431f, // fogCloudWispAlpha
                    0.321569f, // fogCloudRimAlpha
                    1.000000f, // fogCloudSunlitCrestAlpha
                    1.000000f, // fogCloudMidtoneBodyAlpha
                    1.000000f, // fogCloudShadedUnderbellyAlpha
                    0.200000f, // fogFrontierBloomAlpha
                    0.180392f, // privacyZoneAlpha
                    0.278431f, // forestOutlineAlpha
                    0.478431f, // waterShallowRimAlpha
                    0.321569f, // waterDepthShadowAlpha
                    0.380392f, // buildingShadowAlpha
                    0.650980f, // buildingOutlineAlpha
                    0.690196f, // roadServiceAlpha
                    0.780392f, // cyclewayAlpha
                    0.321569f, // bridgeShadowAlpha
                    1.000000f, // reliefTerraceAlpha
                    0.921569f, // skyHorizonTopAlpha
                    1.000000f, // contourAlpha
                    0.921569f, // labelHaloAlpha
                    0.878431f, // frontierStrokeAlpha
                    0.239216f, // frontierHaloAlpha
                    0.321569f, // reliefShadowAlpha
                    0.141176f, // reliefHighlightAlpha
                    0.141176f, // reliefTintHighAlpha
                    0.949020f, // routeCasingAlpha
                    0.749020f, // routeAltAlpha
                ),
                scalars = floatArrayOf(
                    0.0f, // hexInteriorOpacity
                    5.5f, // routeWidth
                    10.0f, // routeCasingWidth
                    0.7f, // frontierWidthZ10
                    0.9f, // frontierWidthZ12
                    1.1f, // frontierWidthZ14
                    1.25f, // frontierWidthZ15
                    1.4f, // frontierWidthZ17
                    0.38f, // hexFacetWidthMin
                    0.5f, // hexFacetWidthMax
                    13.5f, // hexFacetMinZoom
                    0.075f, // hexFacetOpacity
                    2.05f, // frontierMiterLimit
                    0.34f, // cloudClearingThreshold
                    0.3f, // cloudClearingSoftness
                    0.022f, // cloudCoverageBias
                    0.22f, // cloudTroughAlphaFloor
                    1.03f, // cloudPuffRadiusScale
                    0.78f, // cloudCanopySaturationH
                    1.08f, // cloudPuffContrast
                    1.12f, // cloudUnderbellyStrength
                    1.12f, // cloudLightingGain
                    1.35f, // cloudShadowOpacityScale
                    3.5f, // cloudShadowOffsetCells
                    0.74f, // cloudCrownHeightThreshold
                    58.0f, // cloudDeckBaseHeightM
                    24.0f, // cloudDeckThicknessM
                    54.0f, // buildingMaxHeightM
                    68.0f, // cloudAmphitheaterInsetMacroM
                    96.0f, // cloudAmphitheaterInsetUpperM
                    0.25f, // cloudCollar3dOpacityRatio
                    0.9f, // cloudCrownOpacity
                    0.38f, // routeXrayOpacity
                ),
                routeSolid = true,
                cloudParallaxLayers = 3,
            ),
            preset = TvVisualPreset.OBSIDIAN,
            isDarkAppearance = true,
        )

        val ObsidianSunlightHud = TvTheme(
            mode = TvThemeMode.SunlightHud,
            colors = TvColorTokens(
                longArrayOf(
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceAtlasCard
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceAtlasDock
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceBase
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceCanvas
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceCard
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceDock
                    Color(0xFFF2F4F8L).value.toLong(), // surfaceElevated
                    Color(0xFAFFFFFFL).value.toLong(), // surfaceGlass
                    Color(0x3D000000L).value.toLong(), // surfaceGlassBorder
                    Color(0x00FFFFFFL).value.toLong(), // surfaceGlassSpecular
                    Color(0x3D000000L).value.toLong(), // surfaceGlassStroke
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceHudBase
                    Color(0xFFFFFFFFL).value.toLong(), // surfaceHudCard
                    Color(0xFF000000L).value.toLong(), // surfaceInversePill
                    Color(0xFFFFFFFFL).value.toLong(), // surfacePrimary
                    Color(0x8C000000L).value.toLong(), // surfaceScrim
                    Color(0xFFEEF1F6L).value.toLong(), // surfaceSunken
                    Color(0x2E000000L).value.toLong(), // borderAtlasSubtle
                    Color(0xFF000000L).value.toLong(), // borderControl
                    Color(0xFF002A80L).value.toLong(), // borderFocus
                    Color(0x2E000000L).value.toLong(), // borderSeparator
                    Color(0xFF000000L).value.toLong(), // borderStrong
                    Color(0x2E000000L).value.toLong(), // borderSubtle
                    Color(0xFF6B7280L).value.toLong(), // inkDisabled
                    Color(0xFFFFFFFFL).value.toLong(), // inkInverse
                    Color(0xFF2D3542L).value.toLong(), // inkMuted
                    Color(0xFFFFFFFFL).value.toLong(), // inkOnAccent
                    Color(0xFF000000L).value.toLong(), // inkPrimary
                    Color(0xFF1E242EL).value.toLong(), // inkSecondary
                    Color(0xFF2D3542L).value.toLong(), // inkTertiary
                    Color(0xFF7C3F00L).value.toLong(), // accentAmber
                    Color(0xFF000000L).value.toLong(), // accentAmberBorder
                    Color(0xFF000000L).value.toLong(), // accentAmberInk
                    Color(0xFFFCEEE7L).value.toLong(), // accentAmberTint
                    Color(0xFFE6EFFCL).value.toLong(), // accentCobaltTint
                    Color(0xFF002A80L).value.toLong(), // accentCorridor
                    Color(0xFF002A80L).value.toLong(), // accentFogFrontier
                    Color(0x2E002A80L).value.toLong(), // accentFogGlow
                    Color(0xFF002A80L).value.toLong(), // accentPrimary
                    Color(0xFF001C59L).value.toLong(), // accentPrimaryPressed
                    Color(0x24002A80L).value.toLong(), // accentPrimarySoft
                    Color(0x24002A80L).value.toLong(), // accentPrimaryTint
                    Color(0xFF004D33L).value.toLong(), // accentRecordGreen
                    Color(0xFFE5F3EEL).value.toLong(), // accentRecordGreenTint
                    Color(0xE6374151L).value.toLong(), // accentRouteAlt
                    Color(0xFFFFFFFFL).value.toLong(), // accentRouteCasing
                    Color(0xFF002A80L).value.toLong(), // accentRoutePrimary
                    Color(0xFF9A3400L).value.toLong(), // accentSecondary
                    Color(0x249A3400L).value.toLong(), // accentSecondarySoft
                    Color(0xFF7A0012L).value.toLong(), // accentTimerRed
                    Color(0xFFFBE8EBL).value.toLong(), // accentTimerRedTint
                    Color(0xFF7A0012L).value.toLong(), // statusDanger
                    Color(0x247A0012L).value.toLong(), // statusDangerSoft
                    Color(0xFF004D33L).value.toLong(), // statusOk
                    Color(0x24004D33L).value.toLong(), // statusOkSoft
                    Color(0xFF7C3F00L).value.toLong(), // statusWarn
                    Color(0x267C3F00L).value.toLong(), // statusWarnSoft
                    Color(0xFF7A0012L).value.toLong(), // hudClimbHigh
                    Color(0xFF002A80L).value.toLong(), // hudClimbLow
                    Color(0xFF7C3F00L).value.toLong(), // hudClimbMed
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverArrow
                    Color(0xFF002A80L).value.toLong(), // hudManeuverBg
                    Color(0xFFFFFFFFL).value.toLong(), // hudManeuverInk
                    Color(0xFF9A3400L).value.toLong(), // hudMetricAccent
                    Color(0xFF7A0012L).value.toLong(), // hudTimerAccent
                    Color(0xFF7A0012L).value.toLong(), // hudTimerRed
                    Color(0xFF004D33L).value.toLong(), // wearOk
                    Color(0x24004D33L).value.toLong(), // wearOkTint
                    Color(0xFF7A0012L).value.toLong(), // wearOverdue
                    Color(0x247A0012L).value.toLong(), // wearOverdueTint
                    Color(0xFF7C3F00L).value.toLong(), // wearSoon
                    Color(0x267C3F00L).value.toLong(), // wearSoonTint
                    Color(0xFF64748BL).value.toLong(), // mapBridgeCasing
                    Color(0x00000000L).value.toLong(), // mapBridgeShadow
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuilding
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuildingHigh
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuildingLow
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuildingMid
                    Color(0xFFAEB9C7L).value.toLong(), // mapBuildingOutline
                    Color(0x00000000L).value.toLong(), // mapBuildingShadow
                    Color(0x8C6B7280L).value.toLong(), // mapContour
                    Color(0xFF002A80L).value.toLong(), // mapCorridorStroke
                    Color(0xFF0B6B46L).value.toLong(), // mapCycleway
                    Color(0x94D5DCE6L).value.toLong(), // mapFog
                    Color(0x00000000L).value.toLong(), // mapFogCloudMacro
                    Color(0x00000000L).value.toLong(), // mapFogCloudMidtoneBody
                    Color(0x00000000L).value.toLong(), // mapFogCloudRim
                    Color(0x00000000L).value.toLong(), // mapFogCloudShadedUnderbelly
                    Color(0x00000000L).value.toLong(), // mapFogCloudSunlitCrest
                    Color(0x00000000L).value.toLong(), // mapFogCloudWisp
                    Color(0x94D5DCE6L).value.toLong(), // mapFogFill
                    Color(0xFF002A80L).value.toLong(), // mapFogFrontier
                    Color(0x00000000L).value.toLong(), // mapFogFrontierBloom
                    Color(0xFFCBE0CCL).value.toLong(), // mapForest
                    Color(0x00000000L).value.toLong(), // mapForestOutline
                    Color(0x2E002A80L).value.toLong(), // mapFrontierHalo
                    Color(0xFF002A80L).value.toLong(), // mapFrontierStroke
                    Color(0xFFE5F1E5L).value.toLong(), // mapGrass
                    Color(0xFFFFFFFFL).value.toLong(), // mapGround
                    Color(0xF5FFFFFFL).value.toLong(), // mapLabelHalo
                    Color(0xFF004D33L).value.toLong(), // mapLabelPark
                    Color(0xFF000000L).value.toLong(), // mapLabelPrimary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelSecondary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelTransit
                    Color(0xFF003D73L).value.toLong(), // mapLabelWater
                    Color(0xFFFFFFFFL).value.toLong(), // mapLand
                    Color(0xFFEDF0F5L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFF4F6F9L).value.toLong(), // mapLanduseResidential
                    Color(0xFFFFFFFFL).value.toLong(), // mapLightSun
                    Color(0xFFDCEBDCL).value.toLong(), // mapPark
                    Color(0xFF7C8798L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF002A80L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF002A80L).value.toLong(), // mapPlannedRoute
                    Color(0x29004D33L).value.toLong(), // mapPrivacyZone
                    Color(0xFF7B8594L).value.toLong(), // mapRail
                    Color(0x8C6B7280L).value.toLong(), // mapReliefContour
                    Color(0x4DFFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x24374151L).value.toLong(), // mapReliefShadow
                    Color(0x00000000L).value.toLong(), // mapReliefTerrace
                    Color(0x1ACBD5E1L).value.toLong(), // mapReliefTintHigh
                    Color(0xFFB4BFCDL).value.toLong(), // mapRoadCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMajor
                    Color(0xFFE5E9F0L).value.toLong(), // mapRoadMinor
                    Color(0xFFC2CBD6L).value.toLong(), // mapRoadMinorCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMotorway
                    Color(0xFF94A3B8L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadPrimary
                    Color(0xFFA3B1C2L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xBFEEF1F6L).value.toLong(), // mapRoadService
                    Color(0xFFFFFFFFL).value.toLong(), // mapRouteCasing
                    Color(0xFF002A80L).value.toLong(), // mapRouteHighlight
                    Color(0xFF002A80L).value.toLong(), // mapRouteStroke
                    Color(0xFFF0EFE7L).value.toLong(), // mapSand
                    Color(0x00000000L).value.toLong(), // mapSkyHorizonTop
                    Color(0xFF000000L).value.toLong(), // mapTrack
                    Color(0xFF000000L).value.toLong(), // mapTrackActive
                    Color(0xFFB3D4F0L).value.toLong(), // mapWater
                    Color(0x00000000L).value.toLong(), // mapWaterDepthShadow
                    Color(0x00000000L).value.toLong(), // mapWaterShallowRim
                    Color(0xFF79B4E2L).value.toLong(), // mapWaterStroke
                ),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.00f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                packedColors = longArrayOf(
                    Color(0x94D5DCE6L).value.toLong(), // fog
                    Color(0x00000000L).value.toLong(), // fogCloudMacro
                    Color(0x00000000L).value.toLong(), // fogCloudWisp
                    Color(0x00000000L).value.toLong(), // fogCloudRim
                    Color(0x00000000L).value.toLong(), // fogCloudSunlitCrest
                    Color(0x00000000L).value.toLong(), // fogCloudMidtoneBody
                    Color(0x00000000L).value.toLong(), // fogCloudShadedUnderbelly
                    Color(0x00000000L).value.toLong(), // fogFrontierBloom
                    Color(0x29004D33L).value.toLong(), // privacyZone
                    Color(0xFF002A80L).value.toLong(), // routeHighlight
                    Color(0xFF002A80L).value.toLong(), // corridorStroke
                    Color(0xFFFFFFFFL).value.toLong(), // ground
                    Color(0xFFF4F6F9L).value.toLong(), // landuseResidential
                    Color(0xFFEDF0F5L).value.toLong(), // landuseIndustrial
                    Color(0xFFCBE0CCL).value.toLong(), // forest
                    Color(0x00000000L).value.toLong(), // forestOutline
                    Color(0xFFDCEBDCL).value.toLong(), // park
                    Color(0xFFE5F1E5L).value.toLong(), // grass
                    Color(0xFFF0EFE7L).value.toLong(), // sand
                    Color(0xFFB3D4F0L).value.toLong(), // water
                    Color(0xFF79B4E2L).value.toLong(), // waterStroke
                    Color(0x00000000L).value.toLong(), // waterShallowRim
                    Color(0x00000000L).value.toLong(), // waterDepthShadow
                    Color(0xFFD8DFE8L).value.toLong(), // building
                    Color(0xFFD8DFE8L).value.toLong(), // buildingLow
                    Color(0xFFD8DFE8L).value.toLong(), // buildingMid
                    Color(0xFFD8DFE8L).value.toLong(), // buildingHigh
                    Color(0x00000000L).value.toLong(), // buildingShadow
                    Color(0xFFAEB9C7L).value.toLong(), // buildingOutline
                    Color(0xFFFFFFFFL).value.toLong(), // roadMotorway
                    Color(0xFF94A3B8L).value.toLong(), // roadMotorwayCasing
                    Color(0xFFFFFFFFL).value.toLong(), // roadPrimary
                    Color(0xFFA3B1C2L).value.toLong(), // roadPrimaryCasing
                    Color(0xFFFFFFFFL).value.toLong(), // roadFill
                    Color(0xFFB4BFCDL).value.toLong(), // roadCasing
                    Color(0xFFE5E9F0L).value.toLong(), // roadMinor
                    Color(0xFFC2CBD6L).value.toLong(), // roadMinorCasing
                    Color(0xBFEEF1F6L).value.toLong(), // roadService
                    Color(0xFF7C8798L).value.toLong(), // path
                    Color(0xFF0B6B46L).value.toLong(), // cycleway
                    Color(0xFF7B8594L).value.toLong(), // rail
                    Color(0xFF64748BL).value.toLong(), // bridgeCasing
                    Color(0x00000000L).value.toLong(), // bridgeShadow
                    Color(0xFFFFFFFFL).value.toLong(), // lightSun
                    Color(0x00000000L).value.toLong(), // reliefTerrace
                    Color(0x00000000L).value.toLong(), // skyHorizonTop
                    Color(0x8C6B7280L).value.toLong(), // contour
                    Color(0xFF000000L).value.toLong(), // labelPrimary
                    Color(0xFF1E242EL).value.toLong(), // labelSecondary
                    Color(0xF5FFFFFFL).value.toLong(), // labelHalo
                    Color(0xFF003D73L).value.toLong(), // labelWater
                    Color(0xFF004D33L).value.toLong(), // labelPark
                    Color(0xFF1E242EL).value.toLong(), // labelTransit
                    Color(0xFF002A80L).value.toLong(), // frontierStroke
                    Color(0x2E002A80L).value.toLong(), // frontierHalo
                    Color(0x24374151L).value.toLong(), // reliefShadow
                    Color(0x4DFFFFFFL).value.toLong(), // reliefHighlight
                    Color(0x1ACBD5E1L).value.toLong(), // reliefTintHigh
                    Color(0xFF000000L).value.toLong(), // track
                    Color(0xFF002A80L).value.toLong(), // plannedRoute
                    Color(0xFFFFFFFFL).value.toLong(), // routeCasing
                    Color(0xE6374151L).value.toLong(), // routeAlt
                    Color(0xFF002A80L).value.toLong(), // pinFill
                    Color(0xFFFFFFFFL).value.toLong(), // pinInk
                    Color(0xFFFFFFFFL).value.toLong(), // pinBorder
                ),
                hexStrings = arrayOf(
                    "#D5DCE694", // fogHex
                    "#D5DCE6", // fogHexRgb
                    "#000000", // fogCloudMacro
                    "#000000", // fogCloudWisp
                    "#000000", // fogCloudRim
                    "#000000", // fogCloudSunlitCrest
                    "#000000", // fogCloudMidtoneBody
                    "#000000", // fogCloudShadedUnderbelly
                    "#000000", // fogFrontierBloom
                    "#004D3329", // privacyZoneHex
                    "#FFFFFF", // ground
                    "#F4F6F9", // landuseResidential
                    "#EDF0F5", // landuseIndustrial
                    "#CBE0CC", // forest
                    "#000000", // forestOutline
                    "#DCEBDC", // park
                    "#E5F1E5", // grass
                    "#F0EFE7", // sand
                    "#B3D4F0", // water
                    "#79B4E2", // waterStroke
                    "#000000", // waterShallowRim
                    "#000000", // waterDepthShadow
                    "#D8DFE8", // building
                    "#D8DFE8", // buildingLow
                    "#D8DFE8", // buildingMid
                    "#D8DFE8", // buildingHigh
                    "#000000", // buildingShadow
                    "#AEB9C7", // buildingOutline
                    "#FFFFFF", // roadMotorway
                    "#94A3B8", // roadMotorwayCasing
                    "#FFFFFF", // roadPrimary
                    "#A3B1C2", // roadPrimaryCasing
                    "#FFFFFF", // roadFill
                    "#B4BFCD", // roadCasing
                    "#E5E9F0", // roadMinor
                    "#C2CBD6", // roadMinorCasing
                    "#EEF1F6", // roadService
                    "#7C8798", // path
                    "#0B6B46", // cycleway
                    "#7B8594", // rail
                    "#64748B", // bridgeCasing
                    "#000000", // bridgeShadow
                    "#FFFFFF", // lightSun
                    "#000000", // reliefTerrace
                    "#000000", // skyHorizonTop
                    "#6B7280", // contour
                    "#000000", // labelPrimary
                    "#1E242E", // labelSecondary
                    "#FFFFFF", // labelHalo
                    "#003D73", // labelWater
                    "#004D33", // labelPark
                    "#1E242E", // labelTransit
                    "#002A80", // frontierStroke
                    "#002A802E", // frontierHaloHex
                    "#374151", // reliefShadow
                    "#FFFFFF", // reliefHighlight
                    "#CBD5E1", // reliefTintHigh
                    "#000000", // track
                    "#002A80", // plannedRoute
                    "#FFFFFF", // routeCasing
                    "#374151", // routeAlt
                    "#002A80", // pinFill
                    "#FFFFFF", // pinInk
                    "#FFFFFF", // pinBorder
                ),
                alphas = floatArrayOf(
                    0.580392f, // fogAlpha
                    0.000000f, // fogCloudMacroAlpha
                    0.000000f, // fogCloudWispAlpha
                    0.000000f, // fogCloudRimAlpha
                    0.000000f, // fogCloudSunlitCrestAlpha
                    0.000000f, // fogCloudMidtoneBodyAlpha
                    0.000000f, // fogCloudShadedUnderbellyAlpha
                    0.000000f, // fogFrontierBloomAlpha
                    0.160784f, // privacyZoneAlpha
                    0.000000f, // forestOutlineAlpha
                    0.000000f, // waterShallowRimAlpha
                    0.000000f, // waterDepthShadowAlpha
                    0.000000f, // buildingShadowAlpha
                    1.000000f, // buildingOutlineAlpha
                    0.749020f, // roadServiceAlpha
                    1.000000f, // cyclewayAlpha
                    0.000000f, // bridgeShadowAlpha
                    0.000000f, // reliefTerraceAlpha
                    0.000000f, // skyHorizonTopAlpha
                    0.549020f, // contourAlpha
                    0.960784f, // labelHaloAlpha
                    1.000000f, // frontierStrokeAlpha
                    0.180392f, // frontierHaloAlpha
                    0.141176f, // reliefShadowAlpha
                    0.301961f, // reliefHighlightAlpha
                    0.101961f, // reliefTintHighAlpha
                    1.000000f, // routeCasingAlpha
                    0.901961f, // routeAltAlpha
                ),
                scalars = floatArrayOf(
                    0.0f, // hexInteriorOpacity
                    5.5f, // routeWidth
                    10.0f, // routeCasingWidth
                    1.35f, // frontierWidthZ10
                    1.45f, // frontierWidthZ12
                    1.55f, // frontierWidthZ14
                    1.65f, // frontierWidthZ15
                    1.75f, // frontierWidthZ17
                    0.38f, // hexFacetWidthMin
                    0.5f, // hexFacetWidthMax
                    13.5f, // hexFacetMinZoom
                    0.0f, // hexFacetOpacity
                    2.05f, // frontierMiterLimit
                    0.34f, // cloudClearingThreshold
                    0.3f, // cloudClearingSoftness
                    0.022f, // cloudCoverageBias
                    0.22f, // cloudTroughAlphaFloor
                    1.03f, // cloudPuffRadiusScale
                    0.78f, // cloudCanopySaturationH
                    1.08f, // cloudPuffContrast
                    1.12f, // cloudUnderbellyStrength
                    1.12f, // cloudLightingGain
                    0.0f, // cloudShadowOpacityScale
                    3.5f, // cloudShadowOffsetCells
                    0.74f, // cloudCrownHeightThreshold
                    0.0f, // cloudDeckBaseHeightM
                    0.0f, // cloudDeckThicknessM
                    54.0f, // buildingMaxHeightM
                    0.0f, // cloudAmphitheaterInsetMacroM
                    0.0f, // cloudAmphitheaterInsetUpperM
                    0.0f, // cloudCollar3dOpacityRatio
                    0.0f, // cloudCrownOpacity
                    1.0f, // routeXrayOpacity
                ),
                routeSolid = true,
                cloudParallaxLayers = 0,
            ),
            preset = TvVisualPreset.OBSIDIAN,
            isDarkAppearance = false,
        )

        val Alabaster: TvTheme get() = AlabasterLight
        val Alpine: TvTheme get() = AlpineLight
        val Obsidian: TvTheme get() = ObsidianDark

        // Backward-compatible TraVerse 2.0 preset aliases (Cube -> Alabaster, Horizon -> Alpine, Vice -> Obsidian)
        val Cube: TvTheme get() = AlabasterLight
        val CubeLight: TvTheme get() = AlabasterLight
        val CubeDark: TvTheme get() = AlabasterDark
        val CubeSunlightHud: TvTheme get() = AlabasterSunlightHud
        val Horizon: TvTheme get() = AlpineLight
        val HorizonLight: TvTheme get() = AlpineLight
        val HorizonDark: TvTheme get() = AlpineDark
        val HorizonSunlightHud: TvTheme get() = AlpineSunlightHud
        val Vice: TvTheme get() = ObsidianDark
        val ViceLight: TvTheme get() = ObsidianLight
        val ViceDark: TvTheme get() = ObsidianDark
        val ViceSunlightHud: TvTheme get() = ObsidianSunlightHud

        fun resolve(
            mode: TvThemeMode,
            fontFamilies: TvFontFamilies = TvFontFamilies.DeviceDefaults,
        ): TvTheme {
            val base = when (mode) {
                TvThemeMode.AtlasLight -> AtlasLight
                TvThemeMode.AtlasDark -> AtlasDark
                TvThemeMode.SunlightHud -> SunlightHud
            }
            if (fontFamilies == TvFontFamilies.DeviceDefaults) return base
            return base.copy(typography = TvTypographyTokens.create(fontFamilies))
        }

        fun resolve(
            preset: TvVisualPreset,
            mode: TvThemeMode = preset.defaultMode,
            fontFamilies: TvFontFamilies = TvFontFamilies.DeviceDefaults,
        ): TvTheme {
            val base = when (preset) {
                TvVisualPreset.ALABASTER -> when (mode) {
                    TvThemeMode.AtlasLight -> AlabasterLight
                    TvThemeMode.AtlasDark -> AlabasterDark
                    TvThemeMode.SunlightHud -> AlabasterSunlightHud
                }
                TvVisualPreset.ALPINE -> when (mode) {
                    TvThemeMode.AtlasLight -> AlpineLight
                    TvThemeMode.AtlasDark -> AlpineDark
                    TvThemeMode.SunlightHud -> AlpineSunlightHud
                }
                TvVisualPreset.OBSIDIAN -> when (mode) {
                    TvThemeMode.AtlasLight -> ObsidianLight
                    TvThemeMode.AtlasDark -> ObsidianDark
                    TvThemeMode.SunlightHud -> ObsidianSunlightHud
                }
            }
            if (fontFamilies == TvFontFamilies.DeviceDefaults) return base
            return base.copy(typography = TvTypographyTokens.create(fontFamilies))
        }
    }
}

val LocalTvTheme = staticCompositionLocalOf { TvTheme.AlabasterLight }
