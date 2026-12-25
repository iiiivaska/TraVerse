// DO NOT EDIT — GENERATED FROM tokens/
// Source: Figma qUk9Mi2T6aDBg2O11pd6We (rev-009), 264 variables.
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
    val mapBuilding: Color get() = Color(packed[73].toULong())
    val mapBuildingOutline: Color get() = Color(packed[74].toULong())
    val mapContour: Color get() = Color(packed[75].toULong())
    val mapCorridorStroke: Color get() = Color(packed[76].toULong())
    val mapCycleway: Color get() = Color(packed[77].toULong())
    val mapFog: Color get() = Color(packed[78].toULong())
    val mapFogFill: Color get() = Color(packed[79].toULong())
    val mapFogFrontier: Color get() = Color(packed[80].toULong())
    val mapForest: Color get() = Color(packed[81].toULong())
    val mapFrontierHalo: Color get() = Color(packed[82].toULong())
    val mapFrontierStroke: Color get() = Color(packed[83].toULong())
    val mapGrass: Color get() = Color(packed[84].toULong())
    val mapGround: Color get() = Color(packed[85].toULong())
    val mapLabelHalo: Color get() = Color(packed[86].toULong())
    val mapLabelPark: Color get() = Color(packed[87].toULong())
    val mapLabelPrimary: Color get() = Color(packed[88].toULong())
    val mapLabelSecondary: Color get() = Color(packed[89].toULong())
    val mapLabelTransit: Color get() = Color(packed[90].toULong())
    val mapLabelWater: Color get() = Color(packed[91].toULong())
    val mapLand: Color get() = Color(packed[92].toULong())
    val mapLanduseIndustrial: Color get() = Color(packed[93].toULong())
    val mapLanduseResidential: Color get() = Color(packed[94].toULong())
    val mapPark: Color get() = Color(packed[95].toULong())
    val mapPath: Color get() = Color(packed[96].toULong())
    val mapPinBorder: Color get() = Color(packed[97].toULong())
    val mapPinFill: Color get() = Color(packed[98].toULong())
    val mapPinInk: Color get() = Color(packed[99].toULong())
    val mapPlannedRoute: Color get() = Color(packed[100].toULong())
    val mapPrivacyZone: Color get() = Color(packed[101].toULong())
    val mapRail: Color get() = Color(packed[102].toULong())
    val mapReliefContour: Color get() = Color(packed[103].toULong())
    val mapReliefHighlight: Color get() = Color(packed[104].toULong())
    val mapReliefShadow: Color get() = Color(packed[105].toULong())
    val mapReliefTintHigh: Color get() = Color(packed[106].toULong())
    val mapRoadCasing: Color get() = Color(packed[107].toULong())
    val mapRoadFill: Color get() = Color(packed[108].toULong())
    val mapRoadMajor: Color get() = Color(packed[109].toULong())
    val mapRoadMinor: Color get() = Color(packed[110].toULong())
    val mapRoadMinorCasing: Color get() = Color(packed[111].toULong())
    val mapRoadMotorway: Color get() = Color(packed[112].toULong())
    val mapRoadMotorwayCasing: Color get() = Color(packed[113].toULong())
    val mapRoadPrimary: Color get() = Color(packed[114].toULong())
    val mapRoadPrimaryCasing: Color get() = Color(packed[115].toULong())
    val mapRoadService: Color get() = Color(packed[116].toULong())
    val mapRouteCasing: Color get() = Color(packed[117].toULong())
    val mapRouteHighlight: Color get() = Color(packed[118].toULong())
    val mapRouteStroke: Color get() = Color(packed[119].toULong())
    val mapSand: Color get() = Color(packed[120].toULong())
    val mapTrack: Color get() = Color(packed[121].toULong())
    val mapTrackActive: Color get() = Color(packed[122].toULong())
    val mapWater: Color get() = Color(packed[123].toULong())
    val mapWaterStroke: Color get() = Color(packed[124].toULong())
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
data class TvMapFogTokens(
    val fog: Color,
    val fogHex: String,
    val fogHexRgb: String,
    val fogAlpha: Float,
    val privacyZone: Color,
    val privacyZoneHex: String,
    val privacyZoneAlpha: Float,
    val routeHighlight: Color,
    val corridorStroke: Color,
    val ground: Color,
    val groundHex: String,
    val landuseResidential: Color,
    val landuseResidentialHex: String,
    val landuseIndustrial: Color,
    val landuseIndustrialHex: String,
    val forest: Color,
    val forestHex: String,
    val park: Color,
    val parkHex: String,
    val grass: Color,
    val grassHex: String,
    val sand: Color,
    val sandHex: String,
    val water: Color,
    val waterHex: String,
    val waterStroke: Color,
    val waterStrokeHex: String,
    val building: Color,
    val buildingHex: String,
    val buildingOutline: Color,
    val buildingOutlineHex: String,
    val buildingOutlineAlpha: Float,
    val roadMotorway: Color,
    val roadMotorwayHex: String,
    val roadMotorwayCasing: Color,
    val roadMotorwayCasingHex: String,
    val roadPrimary: Color,
    val roadPrimaryHex: String,
    val roadPrimaryCasing: Color,
    val roadPrimaryCasingHex: String,
    val roadFill: Color,
    val roadFillHex: String,
    val roadCasing: Color,
    val roadCasingHex: String,
    val roadMinor: Color,
    val roadMinorHex: String,
    val roadMinorCasing: Color,
    val roadMinorCasingHex: String,
    val roadService: Color,
    val roadServiceHex: String,
    val roadServiceAlpha: Float,
    val path: Color,
    val pathHex: String,
    val cycleway: Color,
    val cyclewayHex: String,
    val cyclewayAlpha: Float,
    val rail: Color,
    val railHex: String,
    val bridgeCasing: Color,
    val bridgeCasingHex: String,
    val contour: Color,
    val contourHexRgb: String,
    val contourAlpha: Float,
    val labelPrimary: Color,
    val labelPrimaryHex: String,
    val labelSecondary: Color,
    val labelSecondaryHex: String,
    val labelHalo: Color,
    val labelHaloHex: String,
    val labelHaloAlpha: Float,
    val labelWater: Color,
    val labelWaterHex: String,
    val labelPark: Color,
    val labelParkHex: String,
    val labelTransit: Color,
    val labelTransitHex: String,
    val frontierStroke: Color,
    val frontierStrokeHex: String,
    val frontierStrokeAlpha: Float,
    val frontierHalo: Color,
    val frontierHaloHex: String,
    val frontierHaloAlpha: Float,
    val reliefShadow: Color,
    val reliefShadowHex: String,
    val reliefShadowAlpha: Float,
    val reliefHighlight: Color,
    val reliefHighlightHex: String,
    val reliefHighlightAlpha: Float,
    val reliefTintHigh: Color,
    val reliefTintHighHex: String,
    val reliefTintHighAlpha: Float,
    val track: Color,
    val trackHex: String,
    val plannedRoute: Color,
    val plannedRouteHex: String,
    val routeCasing: Color,
    val routeCasingHex: String,
    val routeCasingAlpha: Float,
    val routeAlt: Color,
    val routeAltHex: String,
    val routeAltAlpha: Float,
    val pinFill: Color,
    val pinFillHex: String,
    val pinInk: Color,
    val pinInkHex: String,
    val pinBorder: Color,
    val pinBorderHex: String,
    val hexInteriorOpacity: Float,
    val routeWidth: Float = 5.5f,
    val routeCasingWidth: Float = 10.0f,
    val routeSolid: Boolean = true,
) {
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
        const val TOTAL_VARIABLE_COUNT: Int = 264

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
                    Color(0xEBD9531EL).value.toLong(), // accentFogFrontier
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
                    Color(0xFFE3E8EFL).value.toLong(), // mapBuilding
                    Color(0xFFCDD5E0L).value.toLong(), // mapBuildingOutline
                    Color(0x7A8D99AEL).value.toLong(), // mapContour
                    Color(0xFF0052E6L).value.toLong(), // mapCorridorStroke
                    Color(0xD90E7A55L).value.toLong(), // mapCycleway
                    Color(0xA3CFD8E4L).value.toLong(), // mapFog
                    Color(0xA3CFD8E4L).value.toLong(), // mapFogFill
                    Color(0xEBD9531EL).value.toLong(), // mapFogFrontier
                    Color(0xFFCBE2D1L).value.toLong(), // mapForest
                    Color(0x33E05A22L).value.toLong(), // mapFrontierHalo
                    Color(0xEBD9531EL).value.toLong(), // mapFrontierStroke
                    Color(0xFFE3F0E5L).value.toLong(), // mapGrass
                    Color(0xFFF2F4F7L).value.toLong(), // mapGround
                    Color(0xEBF5F7FAL).value.toLong(), // mapLabelHalo
                    Color(0xFF0E6647L).value.toLong(), // mapLabelPark
                    Color(0xFF161E29L).value.toLong(), // mapLabelPrimary
                    Color(0xFF4B586BL).value.toLong(), // mapLabelSecondary
                    Color(0xFF3E4C60L).value.toLong(), // mapLabelTransit
                    Color(0xFF164E7AL).value.toLong(), // mapLabelWater
                    Color(0xFFF2F4F7L).value.toLong(), // mapLand
                    Color(0xFFE5E9F0L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFEAEEF3L).value.toLong(), // mapLanduseResidential
                    Color(0xFFDCECE0L).value.toLong(), // mapPark
                    Color(0xFF9CA8B8L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF0052E6L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF0052E6L).value.toLong(), // mapPlannedRoute
                    Color(0x290E7A55L).value.toLong(), // mapPrivacyZone
                    Color(0xFFA8B3C2L).value.toLong(), // mapRail
                    Color(0x7A8D99AEL).value.toLong(), // mapReliefContour
                    Color(0x42FFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x1F5B6678L).value.toLong(), // mapReliefShadow
                    Color(0x1FCBD5E1L).value.toLong(), // mapReliefTintHigh
                    Color(0xFFD8E0EAL).value.toLong(), // mapRoadCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMajor
                    Color(0xFFFAFBFDL).value.toLong(), // mapRoadMinor
                    Color(0xFFE2E7EEL).value.toLong(), // mapRoadMinorCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMotorway
                    Color(0xFFCBD5E1L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadPrimary
                    Color(0xFFD3DCE6L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xBFF5F7FAL).value.toLong(), // mapRoadService
                    Color(0xF2FFFFFFL).value.toLong(), // mapRouteCasing
                    Color(0xFF0052E6L).value.toLong(), // mapRouteHighlight
                    Color(0xFF0052E6L).value.toLong(), // mapRouteStroke
                    Color(0xFFEFECE3L).value.toLong(), // mapSand
                    Color(0xFF0D1117L).value.toLong(), // mapTrack
                    Color(0xFF0D1117L).value.toLong(), // mapTrackActive
                    Color(0xFFC9DFF2L).value.toLong(), // mapWater
                    Color(0xFF8DB4D8L).value.toLong(), // mapWaterStroke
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
                fog = Color(0xA3CFD8E4L),
                fogHex = "#CFD8E4A3",
                fogHexRgb = "#CFD8E4",
                fogAlpha = 0.639216f,
                privacyZone = Color(0x290E7A55L),
                privacyZoneHex = "#0E7A5529",
                privacyZoneAlpha = 0.160784f,
                routeHighlight = Color(0xFF0052E6L),
                corridorStroke = Color(0xFF0052E6L),
                ground = Color(0xFFF2F4F7L),
                groundHex = "#F2F4F7",
                landuseResidential = Color(0xFFEAEEF3L),
                landuseResidentialHex = "#EAEEF3",
                landuseIndustrial = Color(0xFFE5E9F0L),
                landuseIndustrialHex = "#E5E9F0",
                forest = Color(0xFFCBE2D1L),
                forestHex = "#CBE2D1",
                park = Color(0xFFDCECE0L),
                parkHex = "#DCECE0",
                grass = Color(0xFFE3F0E5L),
                grassHex = "#E3F0E5",
                sand = Color(0xFFEFECE3L),
                sandHex = "#EFECE3",
                water = Color(0xFFC9DFF2L),
                waterHex = "#C9DFF2",
                waterStroke = Color(0xFF8DB4D8L),
                waterStrokeHex = "#8DB4D8",
                building = Color(0xFFE3E8EFL),
                buildingHex = "#E3E8EF",
                buildingOutline = Color(0xFFCDD5E0L),
                buildingOutlineHex = "#CDD5E0",
                buildingOutlineAlpha = 1.000000f,
                roadMotorway = Color(0xFFFFFFFFL),
                roadMotorwayHex = "#FFFFFF",
                roadMotorwayCasing = Color(0xFFCBD5E1L),
                roadMotorwayCasingHex = "#CBD5E1",
                roadPrimary = Color(0xFFFFFFFFL),
                roadPrimaryHex = "#FFFFFF",
                roadPrimaryCasing = Color(0xFFD3DCE6L),
                roadPrimaryCasingHex = "#D3DCE6",
                roadFill = Color(0xFFFFFFFFL),
                roadFillHex = "#FFFFFF",
                roadCasing = Color(0xFFD8E0EAL),
                roadCasingHex = "#D8E0EA",
                roadMinor = Color(0xFFFAFBFDL),
                roadMinorHex = "#FAFBFD",
                roadMinorCasing = Color(0xFFE2E7EEL),
                roadMinorCasingHex = "#E2E7EE",
                roadService = Color(0xBFF5F7FAL),
                roadServiceHex = "#F5F7FA",
                roadServiceAlpha = 0.749020f,
                path = Color(0xFF9CA8B8L),
                pathHex = "#9CA8B8",
                cycleway = Color(0xD90E7A55L),
                cyclewayHex = "#0E7A55",
                cyclewayAlpha = 0.850980f,
                rail = Color(0xFFA8B3C2L),
                railHex = "#A8B3C2",
                bridgeCasing = Color(0xFFB4BFCEL),
                bridgeCasingHex = "#B4BFCE",
                contour = Color(0x7A8D99AEL),
                contourHexRgb = "#8D99AE",
                contourAlpha = 0.478431f,
                labelPrimary = Color(0xFF161E29L),
                labelPrimaryHex = "#161E29",
                labelSecondary = Color(0xFF4B586BL),
                labelSecondaryHex = "#4B586B",
                labelHalo = Color(0xEBF5F7FAL),
                labelHaloHex = "#F5F7FA",
                labelHaloAlpha = 0.921569f,
                labelWater = Color(0xFF164E7AL),
                labelWaterHex = "#164E7A",
                labelPark = Color(0xFF0E6647L),
                labelParkHex = "#0E6647",
                labelTransit = Color(0xFF3E4C60L),
                labelTransitHex = "#3E4C60",
                frontierStroke = Color(0xEBD9531EL),
                frontierStrokeHex = "#D9531E",
                frontierStrokeAlpha = 0.921569f,
                frontierHalo = Color(0x33E05A22L),
                frontierHaloHex = "#E05A2233",
                frontierHaloAlpha = 0.200000f,
                reliefShadow = Color(0x1F5B6678L),
                reliefShadowHex = "#5B6678",
                reliefShadowAlpha = 0.121569f,
                reliefHighlight = Color(0x42FFFFFFL),
                reliefHighlightHex = "#FFFFFF",
                reliefHighlightAlpha = 0.258824f,
                reliefTintHigh = Color(0x1FCBD5E1L),
                reliefTintHighHex = "#CBD5E1",
                reliefTintHighAlpha = 0.121569f,
                track = Color(0xFF0D1117L),
                trackHex = "#0D1117",
                plannedRoute = Color(0xFF0052E6L),
                plannedRouteHex = "#0052E6",
                routeCasing = Color(0xF2FFFFFFL),
                routeCasingHex = "#FFFFFF",
                routeCasingAlpha = 0.949020f,
                routeAlt = Color(0xB864748BL),
                routeAltHex = "#64748B",
                routeAltAlpha = 0.721569f,
                pinFill = Color(0xFF0052E6L),
                pinFillHex = "#0052E6",
                pinInk = Color(0xFFFFFFFFL),
                pinInkHex = "#FFFFFF",
                pinBorder = Color(0xFFFFFFFFL),
                pinBorderHex = "#FFFFFF",
                hexInteriorOpacity = 0.0f,
                routeWidth = 5.5f,
                routeCasingWidth = 10.0f,
                routeSolid = true,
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
                    Color(0xE62DD4BFL).value.toLong(), // accentFogFrontier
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
                    Color(0xFF161C27L).value.toLong(), // mapBuilding
                    Color(0xA6263042L).value.toLong(), // mapBuildingOutline
                    Color(0x8C334563L).value.toLong(), // mapContour
                    Color(0xFF4F95FFL).value.toLong(), // mapCorridorStroke
                    Color(0xB32DD4BFL).value.toLong(), // mapCycleway
                    Color(0xC204060AL).value.toLong(), // mapFog
                    Color(0xC204060AL).value.toLong(), // mapFogFill
                    Color(0xE62DD4BFL).value.toLong(), // mapFogFrontier
                    Color(0xFF0F1C18L).value.toLong(), // mapForest
                    Color(0x3D2DD4BFL).value.toLong(), // mapFrontierHalo
                    Color(0xE62DD4BFL).value.toLong(), // mapFrontierStroke
                    Color(0xFF13241FL).value.toLong(), // mapGrass
                    Color(0xFF0E121AL).value.toLong(), // mapGround
                    Color(0xEB090B10L).value.toLong(), // mapLabelHalo
                    Color(0xFF5ED4A8L).value.toLong(), // mapLabelPark
                    Color(0xFFE6ECF5L).value.toLong(), // mapLabelPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // mapLabelSecondary
                    Color(0xFFA6B4C9L).value.toLong(), // mapLabelTransit
                    Color(0xFF76BCEFL).value.toLong(), // mapLabelWater
                    Color(0xFF0E121AL).value.toLong(), // mapLand
                    Color(0xFF10141DL).value.toLong(), // mapLanduseIndustrial
                    Color(0xFF111620L).value.toLong(), // mapLanduseResidential
                    Color(0xFF12211DL).value.toLong(), // mapPark
                    Color(0xFF2C3A48L).value.toLong(), // mapPath
                    Color(0xFF090B10L).value.toLong(), // mapPinBorder
                    Color(0xFF4F95FFL).value.toLong(), // mapPinFill
                    Color(0xFF061021L).value.toLong(), // mapPinInk
                    Color(0xFF5CA0FFL).value.toLong(), // mapPlannedRoute
                    Color(0x2E2DD4BFL).value.toLong(), // mapPrivacyZone
                    Color(0xFF2B3548L).value.toLong(), // mapRail
                    Color(0x8C334563L).value.toLong(), // mapReliefContour
                    Color(0x24475D85L).value.toLong(), // mapReliefHighlight
                    Color(0x52020408L).value.toLong(), // mapReliefShadow
                    Color(0x2423324DL).value.toLong(), // mapReliefTintHigh
                    Color(0xFF090B10L).value.toLong(), // mapRoadCasing
                    Color(0xFF252D3DL).value.toLong(), // mapRoadFill
                    Color(0xFF252D3DL).value.toLong(), // mapRoadMajor
                    Color(0xFF1A202DL).value.toLong(), // mapRoadMinor
                    Color(0xFF0C1018L).value.toLong(), // mapRoadMinorCasing
                    Color(0xFF2E384DL).value.toLong(), // mapRoadMotorway
                    Color(0xFF0B0F17L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFF2A3447L).value.toLong(), // mapRoadPrimary
                    Color(0xFF090B10L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xB0151A26L).value.toLong(), // mapRoadService
                    Color(0xF2090B10L).value.toLong(), // mapRouteCasing
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteHighlight
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteStroke
                    Color(0xFF1A1E26L).value.toLong(), // mapSand
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrack
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrackActive
                    Color(0xFF0D1C2EL).value.toLong(), // mapWater
                    Color(0xFF1B3654L).value.toLong(), // mapWaterStroke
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
                fog = Color(0xC204060AL),
                fogHex = "#04060AC2",
                fogHexRgb = "#04060A",
                fogAlpha = 0.760784f,
                privacyZone = Color(0x2E2DD4BFL),
                privacyZoneHex = "#2DD4BF2E",
                privacyZoneAlpha = 0.180392f,
                routeHighlight = Color(0xFF5CA0FFL),
                corridorStroke = Color(0xFF4F95FFL),
                ground = Color(0xFF0E121AL),
                groundHex = "#0E121A",
                landuseResidential = Color(0xFF111620L),
                landuseResidentialHex = "#111620",
                landuseIndustrial = Color(0xFF10141DL),
                landuseIndustrialHex = "#10141D",
                forest = Color(0xFF0F1C18L),
                forestHex = "#0F1C18",
                park = Color(0xFF12211DL),
                parkHex = "#12211D",
                grass = Color(0xFF13241FL),
                grassHex = "#13241F",
                sand = Color(0xFF1A1E26L),
                sandHex = "#1A1E26",
                water = Color(0xFF0D1C2EL),
                waterHex = "#0D1C2E",
                waterStroke = Color(0xFF1B3654L),
                waterStrokeHex = "#1B3654",
                building = Color(0xFF161C27L),
                buildingHex = "#161C27",
                buildingOutline = Color(0xA6263042L),
                buildingOutlineHex = "#263042",
                buildingOutlineAlpha = 0.650980f,
                roadMotorway = Color(0xFF2E384DL),
                roadMotorwayHex = "#2E384D",
                roadMotorwayCasing = Color(0xFF0B0F17L),
                roadMotorwayCasingHex = "#0B0F17",
                roadPrimary = Color(0xFF2A3447L),
                roadPrimaryHex = "#2A3447",
                roadPrimaryCasing = Color(0xFF090B10L),
                roadPrimaryCasingHex = "#090B10",
                roadFill = Color(0xFF252D3DL),
                roadFillHex = "#252D3D",
                roadCasing = Color(0xFF090B10L),
                roadCasingHex = "#090B10",
                roadMinor = Color(0xFF1A202DL),
                roadMinorHex = "#1A202D",
                roadMinorCasing = Color(0xFF0C1018L),
                roadMinorCasingHex = "#0C1018",
                roadService = Color(0xB0151A26L),
                roadServiceHex = "#151A26",
                roadServiceAlpha = 0.690196f,
                path = Color(0xFF2C3A48L),
                pathHex = "#2C3A48",
                cycleway = Color(0xB32DD4BFL),
                cyclewayHex = "#2DD4BF",
                cyclewayAlpha = 0.701961f,
                rail = Color(0xFF2B3548L),
                railHex = "#2B3548",
                bridgeCasing = Color(0xFF06080EL),
                bridgeCasingHex = "#06080E",
                contour = Color(0x8C334563L),
                contourHexRgb = "#334563",
                contourAlpha = 0.549020f,
                labelPrimary = Color(0xFFE6ECF5L),
                labelPrimaryHex = "#E6ECF5",
                labelSecondary = Color(0xFF9AA5B8L),
                labelSecondaryHex = "#9AA5B8",
                labelHalo = Color(0xEB090B10L),
                labelHaloHex = "#090B10",
                labelHaloAlpha = 0.921569f,
                labelWater = Color(0xFF76BCEFL),
                labelWaterHex = "#76BCEF",
                labelPark = Color(0xFF5ED4A8L),
                labelParkHex = "#5ED4A8",
                labelTransit = Color(0xFFA6B4C9L),
                labelTransitHex = "#A6B4C9",
                frontierStroke = Color(0xE62DD4BFL),
                frontierStrokeHex = "#2DD4BF",
                frontierStrokeAlpha = 0.901961f,
                frontierHalo = Color(0x3D2DD4BFL),
                frontierHaloHex = "#2DD4BF3D",
                frontierHaloAlpha = 0.239216f,
                reliefShadow = Color(0x52020408L),
                reliefShadowHex = "#020408",
                reliefShadowAlpha = 0.321569f,
                reliefHighlight = Color(0x24475D85L),
                reliefHighlightHex = "#475D85",
                reliefHighlightAlpha = 0.141176f,
                reliefTintHigh = Color(0x2423324DL),
                reliefTintHighHex = "#23324D",
                reliefTintHighAlpha = 0.141176f,
                track = Color(0xFFF3F6FAL),
                trackHex = "#F3F6FA",
                plannedRoute = Color(0xFF5CA0FFL),
                plannedRouteHex = "#5CA0FF",
                routeCasing = Color(0xF2090B10L),
                routeCasingHex = "#090B10",
                routeCasingAlpha = 0.949020f,
                routeAlt = Color(0xBF647896L),
                routeAltHex = "#647896",
                routeAltAlpha = 0.749020f,
                pinFill = Color(0xFF4F95FFL),
                pinFillHex = "#4F95FF",
                pinInk = Color(0xFF061021L),
                pinInkHex = "#061021",
                pinBorder = Color(0xFF090B10L),
                pinBorderHex = "#090B10",
                hexInteriorOpacity = 0.0f,
                routeWidth = 5.5f,
                routeCasingWidth = 10.0f,
                routeSolid = true,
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
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuilding
                    Color(0xFFAEB9C7L).value.toLong(), // mapBuildingOutline
                    Color(0x8C6B7280L).value.toLong(), // mapContour
                    Color(0xFF002A80L).value.toLong(), // mapCorridorStroke
                    Color(0xFF004D33L).value.toLong(), // mapCycleway
                    Color(0x94D5DCE6L).value.toLong(), // mapFog
                    Color(0x94D5DCE6L).value.toLong(), // mapFogFill
                    Color(0xFF002A80L).value.toLong(), // mapFogFrontier
                    Color(0xFFC8DFC9L).value.toLong(), // mapForest
                    Color(0x2E002A80L).value.toLong(), // mapFrontierHalo
                    Color(0xFF002A80L).value.toLong(), // mapFrontierStroke
                    Color(0xFFE2F0E2L).value.toLong(), // mapGrass
                    Color(0xFFF7F8FAL).value.toLong(), // mapGround
                    Color(0xF5FFFFFFL).value.toLong(), // mapLabelHalo
                    Color(0xFF004D33L).value.toLong(), // mapLabelPark
                    Color(0xFF000000L).value.toLong(), // mapLabelPrimary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelSecondary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelTransit
                    Color(0xFF003D73L).value.toLong(), // mapLabelWater
                    Color(0xFFF7F8FAL).value.toLong(), // mapLand
                    Color(0xFFE8ECF2L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFEFF2F6L).value.toLong(), // mapLanduseResidential
                    Color(0xFFDCEBDCL).value.toLong(), // mapPark
                    Color(0xFF6B7280L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF002A80L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF002A80L).value.toLong(), // mapPlannedRoute
                    Color(0x290E7A55L).value.toLong(), // mapPrivacyZone
                    Color(0xFF7B8594L).value.toLong(), // mapRail
                    Color(0x8C6B7280L).value.toLong(), // mapReliefContour
                    Color(0x4DFFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x24374151L).value.toLong(), // mapReliefShadow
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
                    Color(0xFF000000L).value.toLong(), // mapTrack
                    Color(0xFF000000L).value.toLong(), // mapTrackActive
                    Color(0xFFB3D4F0L).value.toLong(), // mapWater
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
                fog = Color(0x94D5DCE6L),
                fogHex = "#D5DCE694",
                fogHexRgb = "#D5DCE6",
                fogAlpha = 0.580392f,
                privacyZone = Color(0x290E7A55L),
                privacyZoneHex = "#0E7A5529",
                privacyZoneAlpha = 0.160784f,
                routeHighlight = Color(0xFF002A80L),
                corridorStroke = Color(0xFF002A80L),
                ground = Color(0xFFF7F8FAL),
                groundHex = "#F7F8FA",
                landuseResidential = Color(0xFFEFF2F6L),
                landuseResidentialHex = "#EFF2F6",
                landuseIndustrial = Color(0xFFE8ECF2L),
                landuseIndustrialHex = "#E8ECF2",
                forest = Color(0xFFC8DFC9L),
                forestHex = "#C8DFC9",
                park = Color(0xFFDCEBDCL),
                parkHex = "#DCEBDC",
                grass = Color(0xFFE2F0E2L),
                grassHex = "#E2F0E2",
                sand = Color(0xFFF0EFE7L),
                sandHex = "#F0EFE7",
                water = Color(0xFFB3D4F0L),
                waterHex = "#B3D4F0",
                waterStroke = Color(0xFF79B4E2L),
                waterStrokeHex = "#79B4E2",
                building = Color(0xFFD8DFE8L),
                buildingHex = "#D8DFE8",
                buildingOutline = Color(0xFFAEB9C7L),
                buildingOutlineHex = "#AEB9C7",
                buildingOutlineAlpha = 1.000000f,
                roadMotorway = Color(0xFFFFFFFFL),
                roadMotorwayHex = "#FFFFFF",
                roadMotorwayCasing = Color(0xFF94A3B8L),
                roadMotorwayCasingHex = "#94A3B8",
                roadPrimary = Color(0xFFFFFFFFL),
                roadPrimaryHex = "#FFFFFF",
                roadPrimaryCasing = Color(0xFFA3B1C2L),
                roadPrimaryCasingHex = "#A3B1C2",
                roadFill = Color(0xFFFFFFFFL),
                roadFillHex = "#FFFFFF",
                roadCasing = Color(0xFFB4BFCDL),
                roadCasingHex = "#B4BFCD",
                roadMinor = Color(0xFFE5E9F0L),
                roadMinorHex = "#E5E9F0",
                roadMinorCasing = Color(0xFFC2CBD6L),
                roadMinorCasingHex = "#C2CBD6",
                roadService = Color(0xBFEEF1F6L),
                roadServiceHex = "#EEF1F6",
                roadServiceAlpha = 0.749020f,
                path = Color(0xFF6B7280L),
                pathHex = "#6B7280",
                cycleway = Color(0xFF004D33L),
                cyclewayHex = "#004D33",
                cyclewayAlpha = 1.000000f,
                rail = Color(0xFF7B8594L),
                railHex = "#7B8594",
                bridgeCasing = Color(0xFF64748BL),
                bridgeCasingHex = "#64748B",
                contour = Color(0x8C6B7280L),
                contourHexRgb = "#6B7280",
                contourAlpha = 0.549020f,
                labelPrimary = Color(0xFF000000L),
                labelPrimaryHex = "#000000",
                labelSecondary = Color(0xFF1E242EL),
                labelSecondaryHex = "#1E242E",
                labelHalo = Color(0xF5FFFFFFL),
                labelHaloHex = "#FFFFFF",
                labelHaloAlpha = 0.960784f,
                labelWater = Color(0xFF003D73L),
                labelWaterHex = "#003D73",
                labelPark = Color(0xFF004D33L),
                labelParkHex = "#004D33",
                labelTransit = Color(0xFF1E242EL),
                labelTransitHex = "#1E242E",
                frontierStroke = Color(0xFF002A80L),
                frontierStrokeHex = "#002A80",
                frontierStrokeAlpha = 1.000000f,
                frontierHalo = Color(0x2E002A80L),
                frontierHaloHex = "#002A802E",
                frontierHaloAlpha = 0.180392f,
                reliefShadow = Color(0x24374151L),
                reliefShadowHex = "#374151",
                reliefShadowAlpha = 0.141176f,
                reliefHighlight = Color(0x4DFFFFFFL),
                reliefHighlightHex = "#FFFFFF",
                reliefHighlightAlpha = 0.301961f,
                reliefTintHigh = Color(0x1ACBD5E1L),
                reliefTintHighHex = "#CBD5E1",
                reliefTintHighAlpha = 0.101961f,
                track = Color(0xFF000000L),
                trackHex = "#000000",
                plannedRoute = Color(0xFF002A80L),
                plannedRouteHex = "#002A80",
                routeCasing = Color(0xFFFFFFFFL),
                routeCasingHex = "#FFFFFF",
                routeCasingAlpha = 1.000000f,
                routeAlt = Color(0xE6374151L),
                routeAltHex = "#374151",
                routeAltAlpha = 0.901961f,
                pinFill = Color(0xFF002A80L),
                pinFillHex = "#002A80",
                pinInk = Color(0xFFFFFFFFL),
                pinInkHex = "#FFFFFF",
                pinBorder = Color(0xFFFFFFFFL),
                pinBorderHex = "#FFFFFF",
                hexInteriorOpacity = 0.0f,
                routeWidth = 5.5f,
                routeCasingWidth = 10.0f,
                routeSolid = true,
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
                    Color(0xEBD9531EL).value.toLong(), // accentFogFrontier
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
                    Color(0xFFE3E8EFL).value.toLong(), // mapBuilding
                    Color(0xFFCDD5E0L).value.toLong(), // mapBuildingOutline
                    Color(0x7A8D99AEL).value.toLong(), // mapContour
                    Color(0xFF0052E6L).value.toLong(), // mapCorridorStroke
                    Color(0xD90E7A55L).value.toLong(), // mapCycleway
                    Color(0xA3CFD8E4L).value.toLong(), // mapFog
                    Color(0xA3CFD8E4L).value.toLong(), // mapFogFill
                    Color(0xEBD9531EL).value.toLong(), // mapFogFrontier
                    Color(0xFFCBE2D1L).value.toLong(), // mapForest
                    Color(0x33E05A22L).value.toLong(), // mapFrontierHalo
                    Color(0xEBD9531EL).value.toLong(), // mapFrontierStroke
                    Color(0xFFE3F0E5L).value.toLong(), // mapGrass
                    Color(0xFFF2F4F7L).value.toLong(), // mapGround
                    Color(0xEBF5F7FAL).value.toLong(), // mapLabelHalo
                    Color(0xFF0E6647L).value.toLong(), // mapLabelPark
                    Color(0xFF161E29L).value.toLong(), // mapLabelPrimary
                    Color(0xFF4B586BL).value.toLong(), // mapLabelSecondary
                    Color(0xFF3E4C60L).value.toLong(), // mapLabelTransit
                    Color(0xFF164E7AL).value.toLong(), // mapLabelWater
                    Color(0xFFF2F4F7L).value.toLong(), // mapLand
                    Color(0xFFE5E9F0L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFEAEEF3L).value.toLong(), // mapLanduseResidential
                    Color(0xFFDCECE0L).value.toLong(), // mapPark
                    Color(0xFF9CA8B8L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF0052E6L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF0052E6L).value.toLong(), // mapPlannedRoute
                    Color(0x290E7A55L).value.toLong(), // mapPrivacyZone
                    Color(0xFFA8B3C2L).value.toLong(), // mapRail
                    Color(0x7A8D99AEL).value.toLong(), // mapReliefContour
                    Color(0x42FFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x1F5B6678L).value.toLong(), // mapReliefShadow
                    Color(0x1FCBD5E1L).value.toLong(), // mapReliefTintHigh
                    Color(0xFFD8E0EAL).value.toLong(), // mapRoadCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMajor
                    Color(0xFFFAFBFDL).value.toLong(), // mapRoadMinor
                    Color(0xFFE2E7EEL).value.toLong(), // mapRoadMinorCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMotorway
                    Color(0xFFCBD5E1L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadPrimary
                    Color(0xFFD3DCE6L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xBFF5F7FAL).value.toLong(), // mapRoadService
                    Color(0xF2FFFFFFL).value.toLong(), // mapRouteCasing
                    Color(0xFF0052E6L).value.toLong(), // mapRouteHighlight
                    Color(0xFF0052E6L).value.toLong(), // mapRouteStroke
                    Color(0xFFEFECE3L).value.toLong(), // mapSand
                    Color(0xFF0D1117L).value.toLong(), // mapTrack
                    Color(0xFF0D1117L).value.toLong(), // mapTrackActive
                    Color(0xFFC9DFF2L).value.toLong(), // mapWater
                    Color(0xFF8DB4D8L).value.toLong(), // mapWaterStroke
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
                fog = Color(0xA3CFD8E4L),
                fogHex = "#CFD8E4A3",
                fogHexRgb = "#CFD8E4",
                fogAlpha = 0.639216f,
                privacyZone = Color(0x290E7A55L),
                privacyZoneHex = "#0E7A5529",
                privacyZoneAlpha = 0.160784f,
                routeHighlight = Color(0xFF0052E6L),
                corridorStroke = Color(0xFF0052E6L),
                ground = Color(0xFFF2F4F7L),
                groundHex = "#F2F4F7",
                landuseResidential = Color(0xFFEAEEF3L),
                landuseResidentialHex = "#EAEEF3",
                landuseIndustrial = Color(0xFFE5E9F0L),
                landuseIndustrialHex = "#E5E9F0",
                forest = Color(0xFFCBE2D1L),
                forestHex = "#CBE2D1",
                park = Color(0xFFDCECE0L),
                parkHex = "#DCECE0",
                grass = Color(0xFFE3F0E5L),
                grassHex = "#E3F0E5",
                sand = Color(0xFFEFECE3L),
                sandHex = "#EFECE3",
                water = Color(0xFFC9DFF2L),
                waterHex = "#C9DFF2",
                waterStroke = Color(0xFF8DB4D8L),
                waterStrokeHex = "#8DB4D8",
                building = Color(0xFFE3E8EFL),
                buildingHex = "#E3E8EF",
                buildingOutline = Color(0xFFCDD5E0L),
                buildingOutlineHex = "#CDD5E0",
                buildingOutlineAlpha = 1.000000f,
                roadMotorway = Color(0xFFFFFFFFL),
                roadMotorwayHex = "#FFFFFF",
                roadMotorwayCasing = Color(0xFFCBD5E1L),
                roadMotorwayCasingHex = "#CBD5E1",
                roadPrimary = Color(0xFFFFFFFFL),
                roadPrimaryHex = "#FFFFFF",
                roadPrimaryCasing = Color(0xFFD3DCE6L),
                roadPrimaryCasingHex = "#D3DCE6",
                roadFill = Color(0xFFFFFFFFL),
                roadFillHex = "#FFFFFF",
                roadCasing = Color(0xFFD8E0EAL),
                roadCasingHex = "#D8E0EA",
                roadMinor = Color(0xFFFAFBFDL),
                roadMinorHex = "#FAFBFD",
                roadMinorCasing = Color(0xFFE2E7EEL),
                roadMinorCasingHex = "#E2E7EE",
                roadService = Color(0xBFF5F7FAL),
                roadServiceHex = "#F5F7FA",
                roadServiceAlpha = 0.749020f,
                path = Color(0xFF9CA8B8L),
                pathHex = "#9CA8B8",
                cycleway = Color(0xD90E7A55L),
                cyclewayHex = "#0E7A55",
                cyclewayAlpha = 0.850980f,
                rail = Color(0xFFA8B3C2L),
                railHex = "#A8B3C2",
                bridgeCasing = Color(0xFFB4BFCEL),
                bridgeCasingHex = "#B4BFCE",
                contour = Color(0x7A8D99AEL),
                contourHexRgb = "#8D99AE",
                contourAlpha = 0.478431f,
                labelPrimary = Color(0xFF161E29L),
                labelPrimaryHex = "#161E29",
                labelSecondary = Color(0xFF4B586BL),
                labelSecondaryHex = "#4B586B",
                labelHalo = Color(0xEBF5F7FAL),
                labelHaloHex = "#F5F7FA",
                labelHaloAlpha = 0.921569f,
                labelWater = Color(0xFF164E7AL),
                labelWaterHex = "#164E7A",
                labelPark = Color(0xFF0E6647L),
                labelParkHex = "#0E6647",
                labelTransit = Color(0xFF3E4C60L),
                labelTransitHex = "#3E4C60",
                frontierStroke = Color(0xEBD9531EL),
                frontierStrokeHex = "#D9531E",
                frontierStrokeAlpha = 0.921569f,
                frontierHalo = Color(0x33E05A22L),
                frontierHaloHex = "#E05A2233",
                frontierHaloAlpha = 0.200000f,
                reliefShadow = Color(0x1F5B6678L),
                reliefShadowHex = "#5B6678",
                reliefShadowAlpha = 0.121569f,
                reliefHighlight = Color(0x42FFFFFFL),
                reliefHighlightHex = "#FFFFFF",
                reliefHighlightAlpha = 0.258824f,
                reliefTintHigh = Color(0x1FCBD5E1L),
                reliefTintHighHex = "#CBD5E1",
                reliefTintHighAlpha = 0.121569f,
                track = Color(0xFF0D1117L),
                trackHex = "#0D1117",
                plannedRoute = Color(0xFF0052E6L),
                plannedRouteHex = "#0052E6",
                routeCasing = Color(0xF2FFFFFFL),
                routeCasingHex = "#FFFFFF",
                routeCasingAlpha = 0.949020f,
                routeAlt = Color(0xB864748BL),
                routeAltHex = "#64748B",
                routeAltAlpha = 0.721569f,
                pinFill = Color(0xFF0052E6L),
                pinFillHex = "#0052E6",
                pinInk = Color(0xFFFFFFFFL),
                pinInkHex = "#FFFFFF",
                pinBorder = Color(0xFFFFFFFFL),
                pinBorderHex = "#FFFFFF",
                hexInteriorOpacity = 0.0f,
                routeWidth = 5.5f,
                routeCasingWidth = 10.0f,
                routeSolid = true,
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
                    Color(0xE62DD4BFL).value.toLong(), // accentFogFrontier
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
                    Color(0xFF161C27L).value.toLong(), // mapBuilding
                    Color(0xA6263042L).value.toLong(), // mapBuildingOutline
                    Color(0x8C334563L).value.toLong(), // mapContour
                    Color(0xFF4F95FFL).value.toLong(), // mapCorridorStroke
                    Color(0xB32DD4BFL).value.toLong(), // mapCycleway
                    Color(0xC204060AL).value.toLong(), // mapFog
                    Color(0xC204060AL).value.toLong(), // mapFogFill
                    Color(0xE62DD4BFL).value.toLong(), // mapFogFrontier
                    Color(0xFF0F1C18L).value.toLong(), // mapForest
                    Color(0x3D2DD4BFL).value.toLong(), // mapFrontierHalo
                    Color(0xE62DD4BFL).value.toLong(), // mapFrontierStroke
                    Color(0xFF13241FL).value.toLong(), // mapGrass
                    Color(0xFF0E121AL).value.toLong(), // mapGround
                    Color(0xEB090B10L).value.toLong(), // mapLabelHalo
                    Color(0xFF5ED4A8L).value.toLong(), // mapLabelPark
                    Color(0xFFE6ECF5L).value.toLong(), // mapLabelPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // mapLabelSecondary
                    Color(0xFFA6B4C9L).value.toLong(), // mapLabelTransit
                    Color(0xFF76BCEFL).value.toLong(), // mapLabelWater
                    Color(0xFF0E121AL).value.toLong(), // mapLand
                    Color(0xFF10141DL).value.toLong(), // mapLanduseIndustrial
                    Color(0xFF111620L).value.toLong(), // mapLanduseResidential
                    Color(0xFF12211DL).value.toLong(), // mapPark
                    Color(0xFF2C3A48L).value.toLong(), // mapPath
                    Color(0xFF090B10L).value.toLong(), // mapPinBorder
                    Color(0xFF4F95FFL).value.toLong(), // mapPinFill
                    Color(0xFF061021L).value.toLong(), // mapPinInk
                    Color(0xFF5CA0FFL).value.toLong(), // mapPlannedRoute
                    Color(0x2E2DD4BFL).value.toLong(), // mapPrivacyZone
                    Color(0xFF2B3548L).value.toLong(), // mapRail
                    Color(0x8C334563L).value.toLong(), // mapReliefContour
                    Color(0x24475D85L).value.toLong(), // mapReliefHighlight
                    Color(0x52020408L).value.toLong(), // mapReliefShadow
                    Color(0x2423324DL).value.toLong(), // mapReliefTintHigh
                    Color(0xFF090B10L).value.toLong(), // mapRoadCasing
                    Color(0xFF252D3DL).value.toLong(), // mapRoadFill
                    Color(0xFF252D3DL).value.toLong(), // mapRoadMajor
                    Color(0xFF1A202DL).value.toLong(), // mapRoadMinor
                    Color(0xFF0C1018L).value.toLong(), // mapRoadMinorCasing
                    Color(0xFF2E384DL).value.toLong(), // mapRoadMotorway
                    Color(0xFF0B0F17L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFF2A3447L).value.toLong(), // mapRoadPrimary
                    Color(0xFF090B10L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xB0151A26L).value.toLong(), // mapRoadService
                    Color(0xF2090B10L).value.toLong(), // mapRouteCasing
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteHighlight
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteStroke
                    Color(0xFF1A1E26L).value.toLong(), // mapSand
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrack
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrackActive
                    Color(0xFF0D1C2EL).value.toLong(), // mapWater
                    Color(0xFF1B3654L).value.toLong(), // mapWaterStroke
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
                fog = Color(0xC204060AL),
                fogHex = "#04060AC2",
                fogHexRgb = "#04060A",
                fogAlpha = 0.760784f,
                privacyZone = Color(0x2E2DD4BFL),
                privacyZoneHex = "#2DD4BF2E",
                privacyZoneAlpha = 0.180392f,
                routeHighlight = Color(0xFF5CA0FFL),
                corridorStroke = Color(0xFF4F95FFL),
                ground = Color(0xFF0E121AL),
                groundHex = "#0E121A",
                landuseResidential = Color(0xFF111620L),
                landuseResidentialHex = "#111620",
                landuseIndustrial = Color(0xFF10141DL),
                landuseIndustrialHex = "#10141D",
                forest = Color(0xFF0F1C18L),
                forestHex = "#0F1C18",
                park = Color(0xFF12211DL),
                parkHex = "#12211D",
                grass = Color(0xFF13241FL),
                grassHex = "#13241F",
                sand = Color(0xFF1A1E26L),
                sandHex = "#1A1E26",
                water = Color(0xFF0D1C2EL),
                waterHex = "#0D1C2E",
                waterStroke = Color(0xFF1B3654L),
                waterStrokeHex = "#1B3654",
                building = Color(0xFF161C27L),
                buildingHex = "#161C27",
                buildingOutline = Color(0xA6263042L),
                buildingOutlineHex = "#263042",
                buildingOutlineAlpha = 0.650980f,
                roadMotorway = Color(0xFF2E384DL),
                roadMotorwayHex = "#2E384D",
                roadMotorwayCasing = Color(0xFF0B0F17L),
                roadMotorwayCasingHex = "#0B0F17",
                roadPrimary = Color(0xFF2A3447L),
                roadPrimaryHex = "#2A3447",
                roadPrimaryCasing = Color(0xFF090B10L),
                roadPrimaryCasingHex = "#090B10",
                roadFill = Color(0xFF252D3DL),
                roadFillHex = "#252D3D",
                roadCasing = Color(0xFF090B10L),
                roadCasingHex = "#090B10",
                roadMinor = Color(0xFF1A202DL),
                roadMinorHex = "#1A202D",
                roadMinorCasing = Color(0xFF0C1018L),
                roadMinorCasingHex = "#0C1018",
                roadService = Color(0xB0151A26L),
                roadServiceHex = "#151A26",
                roadServiceAlpha = 0.690196f,
                path = Color(0xFF2C3A48L),
                pathHex = "#2C3A48",
                cycleway = Color(0xB32DD4BFL),
                cyclewayHex = "#2DD4BF",
                cyclewayAlpha = 0.701961f,
                rail = Color(0xFF2B3548L),
                railHex = "#2B3548",
                bridgeCasing = Color(0xFF06080EL),
                bridgeCasingHex = "#06080E",
                contour = Color(0x8C334563L),
                contourHexRgb = "#334563",
                contourAlpha = 0.549020f,
                labelPrimary = Color(0xFFE6ECF5L),
                labelPrimaryHex = "#E6ECF5",
                labelSecondary = Color(0xFF9AA5B8L),
                labelSecondaryHex = "#9AA5B8",
                labelHalo = Color(0xEB090B10L),
                labelHaloHex = "#090B10",
                labelHaloAlpha = 0.921569f,
                labelWater = Color(0xFF76BCEFL),
                labelWaterHex = "#76BCEF",
                labelPark = Color(0xFF5ED4A8L),
                labelParkHex = "#5ED4A8",
                labelTransit = Color(0xFFA6B4C9L),
                labelTransitHex = "#A6B4C9",
                frontierStroke = Color(0xE62DD4BFL),
                frontierStrokeHex = "#2DD4BF",
                frontierStrokeAlpha = 0.901961f,
                frontierHalo = Color(0x3D2DD4BFL),
                frontierHaloHex = "#2DD4BF3D",
                frontierHaloAlpha = 0.239216f,
                reliefShadow = Color(0x52020408L),
                reliefShadowHex = "#020408",
                reliefShadowAlpha = 0.321569f,
                reliefHighlight = Color(0x24475D85L),
                reliefHighlightHex = "#475D85",
                reliefHighlightAlpha = 0.141176f,
                reliefTintHigh = Color(0x2423324DL),
                reliefTintHighHex = "#23324D",
                reliefTintHighAlpha = 0.141176f,
                track = Color(0xFFF3F6FAL),
                trackHex = "#F3F6FA",
                plannedRoute = Color(0xFF5CA0FFL),
                plannedRouteHex = "#5CA0FF",
                routeCasing = Color(0xF2090B10L),
                routeCasingHex = "#090B10",
                routeCasingAlpha = 0.949020f,
                routeAlt = Color(0xBF647896L),
                routeAltHex = "#647896",
                routeAltAlpha = 0.749020f,
                pinFill = Color(0xFF4F95FFL),
                pinFillHex = "#4F95FF",
                pinInk = Color(0xFF061021L),
                pinInkHex = "#061021",
                pinBorder = Color(0xFF090B10L),
                pinBorderHex = "#090B10",
                hexInteriorOpacity = 0.0f,
                routeWidth = 5.5f,
                routeCasingWidth = 10.0f,
                routeSolid = true,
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
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuilding
                    Color(0xFFAEB9C7L).value.toLong(), // mapBuildingOutline
                    Color(0x8C6B7280L).value.toLong(), // mapContour
                    Color(0xFF002A80L).value.toLong(), // mapCorridorStroke
                    Color(0xFF004D33L).value.toLong(), // mapCycleway
                    Color(0x94D5DCE6L).value.toLong(), // mapFog
                    Color(0x94D5DCE6L).value.toLong(), // mapFogFill
                    Color(0xFF002A80L).value.toLong(), // mapFogFrontier
                    Color(0xFFC8DFC9L).value.toLong(), // mapForest
                    Color(0x2E002A80L).value.toLong(), // mapFrontierHalo
                    Color(0xFF002A80L).value.toLong(), // mapFrontierStroke
                    Color(0xFFE2F0E2L).value.toLong(), // mapGrass
                    Color(0xFFF7F8FAL).value.toLong(), // mapGround
                    Color(0xF5FFFFFFL).value.toLong(), // mapLabelHalo
                    Color(0xFF004D33L).value.toLong(), // mapLabelPark
                    Color(0xFF000000L).value.toLong(), // mapLabelPrimary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelSecondary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelTransit
                    Color(0xFF003D73L).value.toLong(), // mapLabelWater
                    Color(0xFFF7F8FAL).value.toLong(), // mapLand
                    Color(0xFFE8ECF2L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFEFF2F6L).value.toLong(), // mapLanduseResidential
                    Color(0xFFDCEBDCL).value.toLong(), // mapPark
                    Color(0xFF6B7280L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF002A80L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF002A80L).value.toLong(), // mapPlannedRoute
                    Color(0x29004D33L).value.toLong(), // mapPrivacyZone
                    Color(0xFF7B8594L).value.toLong(), // mapRail
                    Color(0x8C6B7280L).value.toLong(), // mapReliefContour
                    Color(0x4DFFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x24374151L).value.toLong(), // mapReliefShadow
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
                    Color(0xFF000000L).value.toLong(), // mapTrack
                    Color(0xFF000000L).value.toLong(), // mapTrackActive
                    Color(0xFFB3D4F0L).value.toLong(), // mapWater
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
                fog = Color(0x94D5DCE6L),
                fogHex = "#D5DCE694",
                fogHexRgb = "#D5DCE6",
                fogAlpha = 0.580392f,
                privacyZone = Color(0x29004D33L),
                privacyZoneHex = "#004D3329",
                privacyZoneAlpha = 0.160784f,
                routeHighlight = Color(0xFF002A80L),
                corridorStroke = Color(0xFF002A80L),
                ground = Color(0xFFF7F8FAL),
                groundHex = "#F7F8FA",
                landuseResidential = Color(0xFFEFF2F6L),
                landuseResidentialHex = "#EFF2F6",
                landuseIndustrial = Color(0xFFE8ECF2L),
                landuseIndustrialHex = "#E8ECF2",
                forest = Color(0xFFC8DFC9L),
                forestHex = "#C8DFC9",
                park = Color(0xFFDCEBDCL),
                parkHex = "#DCEBDC",
                grass = Color(0xFFE2F0E2L),
                grassHex = "#E2F0E2",
                sand = Color(0xFFF0EFE7L),
                sandHex = "#F0EFE7",
                water = Color(0xFFB3D4F0L),
                waterHex = "#B3D4F0",
                waterStroke = Color(0xFF79B4E2L),
                waterStrokeHex = "#79B4E2",
                building = Color(0xFFD8DFE8L),
                buildingHex = "#D8DFE8",
                buildingOutline = Color(0xFFAEB9C7L),
                buildingOutlineHex = "#AEB9C7",
                buildingOutlineAlpha = 1.000000f,
                roadMotorway = Color(0xFFFFFFFFL),
                roadMotorwayHex = "#FFFFFF",
                roadMotorwayCasing = Color(0xFF94A3B8L),
                roadMotorwayCasingHex = "#94A3B8",
                roadPrimary = Color(0xFFFFFFFFL),
                roadPrimaryHex = "#FFFFFF",
                roadPrimaryCasing = Color(0xFFA3B1C2L),
                roadPrimaryCasingHex = "#A3B1C2",
                roadFill = Color(0xFFFFFFFFL),
                roadFillHex = "#FFFFFF",
                roadCasing = Color(0xFFB4BFCDL),
                roadCasingHex = "#B4BFCD",
                roadMinor = Color(0xFFE5E9F0L),
                roadMinorHex = "#E5E9F0",
                roadMinorCasing = Color(0xFFC2CBD6L),
                roadMinorCasingHex = "#C2CBD6",
                roadService = Color(0xBFEEF1F6L),
                roadServiceHex = "#EEF1F6",
                roadServiceAlpha = 0.749020f,
                path = Color(0xFF6B7280L),
                pathHex = "#6B7280",
                cycleway = Color(0xFF004D33L),
                cyclewayHex = "#004D33",
                cyclewayAlpha = 1.000000f,
                rail = Color(0xFF7B8594L),
                railHex = "#7B8594",
                bridgeCasing = Color(0xFF64748BL),
                bridgeCasingHex = "#64748B",
                contour = Color(0x8C6B7280L),
                contourHexRgb = "#6B7280",
                contourAlpha = 0.549020f,
                labelPrimary = Color(0xFF000000L),
                labelPrimaryHex = "#000000",
                labelSecondary = Color(0xFF1E242EL),
                labelSecondaryHex = "#1E242E",
                labelHalo = Color(0xF5FFFFFFL),
                labelHaloHex = "#FFFFFF",
                labelHaloAlpha = 0.960784f,
                labelWater = Color(0xFF003D73L),
                labelWaterHex = "#003D73",
                labelPark = Color(0xFF004D33L),
                labelParkHex = "#004D33",
                labelTransit = Color(0xFF1E242EL),
                labelTransitHex = "#1E242E",
                frontierStroke = Color(0xFF002A80L),
                frontierStrokeHex = "#002A80",
                frontierStrokeAlpha = 1.000000f,
                frontierHalo = Color(0x2E002A80L),
                frontierHaloHex = "#002A802E",
                frontierHaloAlpha = 0.180392f,
                reliefShadow = Color(0x24374151L),
                reliefShadowHex = "#374151",
                reliefShadowAlpha = 0.141176f,
                reliefHighlight = Color(0x4DFFFFFFL),
                reliefHighlightHex = "#FFFFFF",
                reliefHighlightAlpha = 0.301961f,
                reliefTintHigh = Color(0x1ACBD5E1L),
                reliefTintHighHex = "#CBD5E1",
                reliefTintHighAlpha = 0.101961f,
                track = Color(0xFF000000L),
                trackHex = "#000000",
                plannedRoute = Color(0xFF002A80L),
                plannedRouteHex = "#002A80",
                routeCasing = Color(0xFFFFFFFFL),
                routeCasingHex = "#FFFFFF",
                routeCasingAlpha = 1.000000f,
                routeAlt = Color(0xE6374151L),
                routeAltHex = "#374151",
                routeAltAlpha = 0.901961f,
                pinFill = Color(0xFF002A80L),
                pinFillHex = "#002A80",
                pinInk = Color(0xFFFFFFFFL),
                pinInkHex = "#FFFFFF",
                pinBorder = Color(0xFFFFFFFFL),
                pinBorderHex = "#FFFFFF",
                hexInteriorOpacity = 0.0f,
                routeWidth = 5.5f,
                routeCasingWidth = 10.0f,
                routeSolid = true,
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
                    Color(0xEBC85A17L).value.toLong(), // accentFogFrontier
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
                    Color(0xFFDEE4DCL).value.toLong(), // mapBuilding
                    Color(0xFFC5CFC2L).value.toLong(), // mapBuildingOutline
                    Color(0x947B8E82L).value.toLong(), // mapContour
                    Color(0xFF0B7553L).value.toLong(), // mapCorridorStroke
                    Color(0xE60B7553L).value.toLong(), // mapCycleway
                    Color(0xA8C5D0C9L).value.toLong(), // mapFog
                    Color(0xA8C5D0C9L).value.toLong(), // mapFogFill
                    Color(0xEBC85A17L).value.toLong(), // mapFogFrontier
                    Color(0xFFC2D9C4L).value.toLong(), // mapForest
                    Color(0x38D46522L).value.toLong(), // mapFrontierHalo
                    Color(0xEBC85A17L).value.toLong(), // mapFrontierStroke
                    Color(0xFFDDECD9L).value.toLong(), // mapGrass
                    Color(0xFFEFF2EDL).value.toLong(), // mapGround
                    Color(0xEBEFF2EDL).value.toLong(), // mapLabelHalo
                    Color(0xFF0B6244L).value.toLong(), // mapLabelPark
                    Color(0xFF101C17L).value.toLong(), // mapLabelPrimary
                    Color(0xFF3F534AL).value.toLong(), // mapLabelSecondary
                    Color(0xFF384C43L).value.toLong(), // mapLabelTransit
                    Color(0xFF124D6EL).value.toLong(), // mapLabelWater
                    Color(0xFFEFF2EDL).value.toLong(), // mapLand
                    Color(0xFFE1E7DFL).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFE7ECE5L).value.toLong(), // mapLanduseResidential
                    Color(0xFFD6E6D7L).value.toLong(), // mapPark
                    Color(0xFF7F9486L).value.toLong(), // mapPath
                    Color(0xFFFAFBF9L).value.toLong(), // mapPinBorder
                    Color(0xFF0B7553L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF0B7553L).value.toLong(), // mapPlannedRoute
                    Color(0x290B7553L).value.toLong(), // mapPrivacyZone
                    Color(0xFF96A59BL).value.toLong(), // mapRail
                    Color(0x947B8E82L).value.toLong(), // mapReliefContour
                    Color(0x47FAFCF8L).value.toLong(), // mapReliefHighlight
                    Color(0x2B45584CL).value.toLong(), // mapReliefShadow
                    Color(0x24B8C7BCL).value.toLong(), // mapReliefTintHigh
                    Color(0xFFD2DCD4L).value.toLong(), // mapRoadCasing
                    Color(0xFFFAFBFAL).value.toLong(), // mapRoadFill
                    Color(0xFFFAFBFAL).value.toLong(), // mapRoadMajor
                    Color(0xFFF4F6F3L).value.toLong(), // mapRoadMinor
                    Color(0xFFDCE3DBL).value.toLong(), // mapRoadMinorCasing
                    Color(0xFFFAFBFAL).value.toLong(), // mapRoadMotorway
                    Color(0xFFC4D0C7L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFFFAFBFAL).value.toLong(), // mapRoadPrimary
                    Color(0xFFCBD6CDL).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xBFEFF2EDL).value.toLong(), // mapRoadService
                    Color(0xF2FAFBF9L).value.toLong(), // mapRouteCasing
                    Color(0xFF0B7553L).value.toLong(), // mapRouteHighlight
                    Color(0xFF0B7553L).value.toLong(), // mapRouteStroke
                    Color(0xFFEBE8DCL).value.toLong(), // mapSand
                    Color(0xFF101C17L).value.toLong(), // mapTrack
                    Color(0xFF101C17L).value.toLong(), // mapTrackActive
                    Color(0xFFBDD7E6L).value.toLong(), // mapWater
                    Color(0xFF7BA8C4L).value.toLong(), // mapWaterStroke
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
                fog = Color(0xA8C5D0C9L),
                fogHex = "#C5D0C9A8",
                fogHexRgb = "#C5D0C9",
                fogAlpha = 0.658824f,
                privacyZone = Color(0x290B7553L),
                privacyZoneHex = "#0B755329",
                privacyZoneAlpha = 0.160784f,
                routeHighlight = Color(0xFF0B7553L),
                corridorStroke = Color(0xFF0B7553L),
                ground = Color(0xFFEFF2EDL),
                groundHex = "#EFF2ED",
                landuseResidential = Color(0xFFE7ECE5L),
                landuseResidentialHex = "#E7ECE5",
                landuseIndustrial = Color(0xFFE1E7DFL),
                landuseIndustrialHex = "#E1E7DF",
                forest = Color(0xFFC2D9C4L),
                forestHex = "#C2D9C4",
                park = Color(0xFFD6E6D7L),
                parkHex = "#D6E6D7",
                grass = Color(0xFFDDECD9L),
                grassHex = "#DDECD9",
                sand = Color(0xFFEBE8DCL),
                sandHex = "#EBE8DC",
                water = Color(0xFFBDD7E6L),
                waterHex = "#BDD7E6",
                waterStroke = Color(0xFF7BA8C4L),
                waterStrokeHex = "#7BA8C4",
                building = Color(0xFFDEE4DCL),
                buildingHex = "#DEE4DC",
                buildingOutline = Color(0xFFC5CFC2L),
                buildingOutlineHex = "#C5CFC2",
                buildingOutlineAlpha = 1.000000f,
                roadMotorway = Color(0xFFFAFBFAL),
                roadMotorwayHex = "#FAFBFA",
                roadMotorwayCasing = Color(0xFFC4D0C7L),
                roadMotorwayCasingHex = "#C4D0C7",
                roadPrimary = Color(0xFFFAFBFAL),
                roadPrimaryHex = "#FAFBFA",
                roadPrimaryCasing = Color(0xFFCBD6CDL),
                roadPrimaryCasingHex = "#CBD6CD",
                roadFill = Color(0xFFFAFBFAL),
                roadFillHex = "#FAFBFA",
                roadCasing = Color(0xFFD2DCD4L),
                roadCasingHex = "#D2DCD4",
                roadMinor = Color(0xFFF4F6F3L),
                roadMinorHex = "#F4F6F3",
                roadMinorCasing = Color(0xFFDCE3DBL),
                roadMinorCasingHex = "#DCE3DB",
                roadService = Color(0xBFEFF2EDL),
                roadServiceHex = "#EFF2ED",
                roadServiceAlpha = 0.749020f,
                path = Color(0xFF7F9486L),
                pathHex = "#7F9486",
                cycleway = Color(0xE60B7553L),
                cyclewayHex = "#0B7553",
                cyclewayAlpha = 0.901961f,
                rail = Color(0xFF96A59BL),
                railHex = "#96A59B",
                bridgeCasing = Color(0xFFA8B7ACL),
                bridgeCasingHex = "#A8B7AC",
                contour = Color(0x947B8E82L),
                contourHexRgb = "#7B8E82",
                contourAlpha = 0.580392f,
                labelPrimary = Color(0xFF101C17L),
                labelPrimaryHex = "#101C17",
                labelSecondary = Color(0xFF3F534AL),
                labelSecondaryHex = "#3F534A",
                labelHalo = Color(0xEBEFF2EDL),
                labelHaloHex = "#EFF2ED",
                labelHaloAlpha = 0.921569f,
                labelWater = Color(0xFF124D6EL),
                labelWaterHex = "#124D6E",
                labelPark = Color(0xFF0B6244L),
                labelParkHex = "#0B6244",
                labelTransit = Color(0xFF384C43L),
                labelTransitHex = "#384C43",
                frontierStroke = Color(0xEBC85A17L),
                frontierStrokeHex = "#C85A17",
                frontierStrokeAlpha = 0.921569f,
                frontierHalo = Color(0x38D46522L),
                frontierHaloHex = "#D4652238",
                frontierHaloAlpha = 0.219608f,
                reliefShadow = Color(0x2B45584CL),
                reliefShadowHex = "#45584C",
                reliefShadowAlpha = 0.168627f,
                reliefHighlight = Color(0x47FAFCF8L),
                reliefHighlightHex = "#FAFCF8",
                reliefHighlightAlpha = 0.278431f,
                reliefTintHigh = Color(0x24B8C7BCL),
                reliefTintHighHex = "#B8C7BC",
                reliefTintHighAlpha = 0.141176f,
                track = Color(0xFF101C17L),
                trackHex = "#101C17",
                plannedRoute = Color(0xFF0B7553L),
                plannedRouteHex = "#0B7553",
                routeCasing = Color(0xF2FAFBF9L),
                routeCasingHex = "#FAFBF9",
                routeCasingAlpha = 0.949020f,
                routeAlt = Color(0xBF5C7369L),
                routeAltHex = "#5C7369",
                routeAltAlpha = 0.749020f,
                pinFill = Color(0xFF0B7553L),
                pinFillHex = "#0B7553",
                pinInk = Color(0xFFFFFFFFL),
                pinInkHex = "#FFFFFF",
                pinBorder = Color(0xFFFAFBF9L),
                pinBorderHex = "#FAFBF9",
                hexInteriorOpacity = 0.0f,
                routeWidth = 5.5f,
                routeCasingWidth = 10.0f,
                routeSolid = true,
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
                    Color(0xE62DD4BFL).value.toLong(), // accentFogFrontier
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
                    Color(0xFF161C27L).value.toLong(), // mapBuilding
                    Color(0xA6263042L).value.toLong(), // mapBuildingOutline
                    Color(0x8C334563L).value.toLong(), // mapContour
                    Color(0xFF4F95FFL).value.toLong(), // mapCorridorStroke
                    Color(0xB32DD4BFL).value.toLong(), // mapCycleway
                    Color(0xC204060AL).value.toLong(), // mapFog
                    Color(0xC204060AL).value.toLong(), // mapFogFill
                    Color(0xE62DD4BFL).value.toLong(), // mapFogFrontier
                    Color(0xFF0F1C18L).value.toLong(), // mapForest
                    Color(0x3D2DD4BFL).value.toLong(), // mapFrontierHalo
                    Color(0xE62DD4BFL).value.toLong(), // mapFrontierStroke
                    Color(0xFF13241FL).value.toLong(), // mapGrass
                    Color(0xFF0E121AL).value.toLong(), // mapGround
                    Color(0xEB090B10L).value.toLong(), // mapLabelHalo
                    Color(0xFF5ED4A8L).value.toLong(), // mapLabelPark
                    Color(0xFFE6ECF5L).value.toLong(), // mapLabelPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // mapLabelSecondary
                    Color(0xFFA6B4C9L).value.toLong(), // mapLabelTransit
                    Color(0xFF76BCEFL).value.toLong(), // mapLabelWater
                    Color(0xFF0E121AL).value.toLong(), // mapLand
                    Color(0xFF10141DL).value.toLong(), // mapLanduseIndustrial
                    Color(0xFF111620L).value.toLong(), // mapLanduseResidential
                    Color(0xFF12211DL).value.toLong(), // mapPark
                    Color(0xFF2C3A48L).value.toLong(), // mapPath
                    Color(0xFF090B10L).value.toLong(), // mapPinBorder
                    Color(0xFF4F95FFL).value.toLong(), // mapPinFill
                    Color(0xFF061021L).value.toLong(), // mapPinInk
                    Color(0xFF5CA0FFL).value.toLong(), // mapPlannedRoute
                    Color(0x2E2DD4BFL).value.toLong(), // mapPrivacyZone
                    Color(0xFF2B3548L).value.toLong(), // mapRail
                    Color(0x8C334563L).value.toLong(), // mapReliefContour
                    Color(0x24475D85L).value.toLong(), // mapReliefHighlight
                    Color(0x52020408L).value.toLong(), // mapReliefShadow
                    Color(0x2423324DL).value.toLong(), // mapReliefTintHigh
                    Color(0xFF090B10L).value.toLong(), // mapRoadCasing
                    Color(0xFF252D3DL).value.toLong(), // mapRoadFill
                    Color(0xFF252D3DL).value.toLong(), // mapRoadMajor
                    Color(0xFF1A202DL).value.toLong(), // mapRoadMinor
                    Color(0xFF0C1018L).value.toLong(), // mapRoadMinorCasing
                    Color(0xFF2E384DL).value.toLong(), // mapRoadMotorway
                    Color(0xFF0B0F17L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFF2A3447L).value.toLong(), // mapRoadPrimary
                    Color(0xFF090B10L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xB0151A26L).value.toLong(), // mapRoadService
                    Color(0xF2090B10L).value.toLong(), // mapRouteCasing
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteHighlight
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteStroke
                    Color(0xFF1A1E26L).value.toLong(), // mapSand
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrack
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrackActive
                    Color(0xFF0D1C2EL).value.toLong(), // mapWater
                    Color(0xFF1B3654L).value.toLong(), // mapWaterStroke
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
                fog = Color(0xC204060AL),
                fogHex = "#04060AC2",
                fogHexRgb = "#04060A",
                fogAlpha = 0.760784f,
                privacyZone = Color(0x2E2DD4BFL),
                privacyZoneHex = "#2DD4BF2E",
                privacyZoneAlpha = 0.180392f,
                routeHighlight = Color(0xFF5CA0FFL),
                corridorStroke = Color(0xFF4F95FFL),
                ground = Color(0xFF0E121AL),
                groundHex = "#0E121A",
                landuseResidential = Color(0xFF111620L),
                landuseResidentialHex = "#111620",
                landuseIndustrial = Color(0xFF10141DL),
                landuseIndustrialHex = "#10141D",
                forest = Color(0xFF0F1C18L),
                forestHex = "#0F1C18",
                park = Color(0xFF12211DL),
                parkHex = "#12211D",
                grass = Color(0xFF13241FL),
                grassHex = "#13241F",
                sand = Color(0xFF1A1E26L),
                sandHex = "#1A1E26",
                water = Color(0xFF0D1C2EL),
                waterHex = "#0D1C2E",
                waterStroke = Color(0xFF1B3654L),
                waterStrokeHex = "#1B3654",
                building = Color(0xFF161C27L),
                buildingHex = "#161C27",
                buildingOutline = Color(0xA6263042L),
                buildingOutlineHex = "#263042",
                buildingOutlineAlpha = 0.650980f,
                roadMotorway = Color(0xFF2E384DL),
                roadMotorwayHex = "#2E384D",
                roadMotorwayCasing = Color(0xFF0B0F17L),
                roadMotorwayCasingHex = "#0B0F17",
                roadPrimary = Color(0xFF2A3447L),
                roadPrimaryHex = "#2A3447",
                roadPrimaryCasing = Color(0xFF090B10L),
                roadPrimaryCasingHex = "#090B10",
                roadFill = Color(0xFF252D3DL),
                roadFillHex = "#252D3D",
                roadCasing = Color(0xFF090B10L),
                roadCasingHex = "#090B10",
                roadMinor = Color(0xFF1A202DL),
                roadMinorHex = "#1A202D",
                roadMinorCasing = Color(0xFF0C1018L),
                roadMinorCasingHex = "#0C1018",
                roadService = Color(0xB0151A26L),
                roadServiceHex = "#151A26",
                roadServiceAlpha = 0.690196f,
                path = Color(0xFF2C3A48L),
                pathHex = "#2C3A48",
                cycleway = Color(0xB32DD4BFL),
                cyclewayHex = "#2DD4BF",
                cyclewayAlpha = 0.701961f,
                rail = Color(0xFF2B3548L),
                railHex = "#2B3548",
                bridgeCasing = Color(0xFF06080EL),
                bridgeCasingHex = "#06080E",
                contour = Color(0x8C334563L),
                contourHexRgb = "#334563",
                contourAlpha = 0.549020f,
                labelPrimary = Color(0xFFE6ECF5L),
                labelPrimaryHex = "#E6ECF5",
                labelSecondary = Color(0xFF9AA5B8L),
                labelSecondaryHex = "#9AA5B8",
                labelHalo = Color(0xEB090B10L),
                labelHaloHex = "#090B10",
                labelHaloAlpha = 0.921569f,
                labelWater = Color(0xFF76BCEFL),
                labelWaterHex = "#76BCEF",
                labelPark = Color(0xFF5ED4A8L),
                labelParkHex = "#5ED4A8",
                labelTransit = Color(0xFFA6B4C9L),
                labelTransitHex = "#A6B4C9",
                frontierStroke = Color(0xE62DD4BFL),
                frontierStrokeHex = "#2DD4BF",
                frontierStrokeAlpha = 0.901961f,
                frontierHalo = Color(0x3D2DD4BFL),
                frontierHaloHex = "#2DD4BF3D",
                frontierHaloAlpha = 0.239216f,
                reliefShadow = Color(0x52020408L),
                reliefShadowHex = "#020408",
                reliefShadowAlpha = 0.321569f,
                reliefHighlight = Color(0x24475D85L),
                reliefHighlightHex = "#475D85",
                reliefHighlightAlpha = 0.141176f,
                reliefTintHigh = Color(0x2423324DL),
                reliefTintHighHex = "#23324D",
                reliefTintHighAlpha = 0.141176f,
                track = Color(0xFFF3F6FAL),
                trackHex = "#F3F6FA",
                plannedRoute = Color(0xFF5CA0FFL),
                plannedRouteHex = "#5CA0FF",
                routeCasing = Color(0xF2090B10L),
                routeCasingHex = "#090B10",
                routeCasingAlpha = 0.949020f,
                routeAlt = Color(0xBF647896L),
                routeAltHex = "#647896",
                routeAltAlpha = 0.749020f,
                pinFill = Color(0xFF4F95FFL),
                pinFillHex = "#4F95FF",
                pinInk = Color(0xFF061021L),
                pinInkHex = "#061021",
                pinBorder = Color(0xFF090B10L),
                pinBorderHex = "#090B10",
                hexInteriorOpacity = 0.0f,
                routeWidth = 5.5f,
                routeCasingWidth = 10.0f,
                routeSolid = true,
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
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuilding
                    Color(0xFFAEB9C7L).value.toLong(), // mapBuildingOutline
                    Color(0x8C6B7280L).value.toLong(), // mapContour
                    Color(0xFF002A80L).value.toLong(), // mapCorridorStroke
                    Color(0xFF004D33L).value.toLong(), // mapCycleway
                    Color(0x94D5DCE6L).value.toLong(), // mapFog
                    Color(0x94D5DCE6L).value.toLong(), // mapFogFill
                    Color(0xFF002A80L).value.toLong(), // mapFogFrontier
                    Color(0xFFC8DFC9L).value.toLong(), // mapForest
                    Color(0x2E002A80L).value.toLong(), // mapFrontierHalo
                    Color(0xFF002A80L).value.toLong(), // mapFrontierStroke
                    Color(0xFFE2F0E2L).value.toLong(), // mapGrass
                    Color(0xFFF7F8FAL).value.toLong(), // mapGround
                    Color(0xF5FFFFFFL).value.toLong(), // mapLabelHalo
                    Color(0xFF004D33L).value.toLong(), // mapLabelPark
                    Color(0xFF000000L).value.toLong(), // mapLabelPrimary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelSecondary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelTransit
                    Color(0xFF003D73L).value.toLong(), // mapLabelWater
                    Color(0xFFF7F8FAL).value.toLong(), // mapLand
                    Color(0xFFE8ECF2L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFEFF2F6L).value.toLong(), // mapLanduseResidential
                    Color(0xFFDCEBDCL).value.toLong(), // mapPark
                    Color(0xFF6B7280L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF002A80L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF002A80L).value.toLong(), // mapPlannedRoute
                    Color(0x29004D33L).value.toLong(), // mapPrivacyZone
                    Color(0xFF7B8594L).value.toLong(), // mapRail
                    Color(0x8C6B7280L).value.toLong(), // mapReliefContour
                    Color(0x4DFFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x24374151L).value.toLong(), // mapReliefShadow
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
                    Color(0xFF000000L).value.toLong(), // mapTrack
                    Color(0xFF000000L).value.toLong(), // mapTrackActive
                    Color(0xFFB3D4F0L).value.toLong(), // mapWater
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
                fog = Color(0x94D5DCE6L),
                fogHex = "#D5DCE694",
                fogHexRgb = "#D5DCE6",
                fogAlpha = 0.580392f,
                privacyZone = Color(0x29004D33L),
                privacyZoneHex = "#004D3329",
                privacyZoneAlpha = 0.160784f,
                routeHighlight = Color(0xFF002A80L),
                corridorStroke = Color(0xFF002A80L),
                ground = Color(0xFFF7F8FAL),
                groundHex = "#F7F8FA",
                landuseResidential = Color(0xFFEFF2F6L),
                landuseResidentialHex = "#EFF2F6",
                landuseIndustrial = Color(0xFFE8ECF2L),
                landuseIndustrialHex = "#E8ECF2",
                forest = Color(0xFFC8DFC9L),
                forestHex = "#C8DFC9",
                park = Color(0xFFDCEBDCL),
                parkHex = "#DCEBDC",
                grass = Color(0xFFE2F0E2L),
                grassHex = "#E2F0E2",
                sand = Color(0xFFF0EFE7L),
                sandHex = "#F0EFE7",
                water = Color(0xFFB3D4F0L),
                waterHex = "#B3D4F0",
                waterStroke = Color(0xFF79B4E2L),
                waterStrokeHex = "#79B4E2",
                building = Color(0xFFD8DFE8L),
                buildingHex = "#D8DFE8",
                buildingOutline = Color(0xFFAEB9C7L),
                buildingOutlineHex = "#AEB9C7",
                buildingOutlineAlpha = 1.000000f,
                roadMotorway = Color(0xFFFFFFFFL),
                roadMotorwayHex = "#FFFFFF",
                roadMotorwayCasing = Color(0xFF94A3B8L),
                roadMotorwayCasingHex = "#94A3B8",
                roadPrimary = Color(0xFFFFFFFFL),
                roadPrimaryHex = "#FFFFFF",
                roadPrimaryCasing = Color(0xFFA3B1C2L),
                roadPrimaryCasingHex = "#A3B1C2",
                roadFill = Color(0xFFFFFFFFL),
                roadFillHex = "#FFFFFF",
                roadCasing = Color(0xFFB4BFCDL),
                roadCasingHex = "#B4BFCD",
                roadMinor = Color(0xFFE5E9F0L),
                roadMinorHex = "#E5E9F0",
                roadMinorCasing = Color(0xFFC2CBD6L),
                roadMinorCasingHex = "#C2CBD6",
                roadService = Color(0xBFEEF1F6L),
                roadServiceHex = "#EEF1F6",
                roadServiceAlpha = 0.749020f,
                path = Color(0xFF6B7280L),
                pathHex = "#6B7280",
                cycleway = Color(0xFF004D33L),
                cyclewayHex = "#004D33",
                cyclewayAlpha = 1.000000f,
                rail = Color(0xFF7B8594L),
                railHex = "#7B8594",
                bridgeCasing = Color(0xFF64748BL),
                bridgeCasingHex = "#64748B",
                contour = Color(0x8C6B7280L),
                contourHexRgb = "#6B7280",
                contourAlpha = 0.549020f,
                labelPrimary = Color(0xFF000000L),
                labelPrimaryHex = "#000000",
                labelSecondary = Color(0xFF1E242EL),
                labelSecondaryHex = "#1E242E",
                labelHalo = Color(0xF5FFFFFFL),
                labelHaloHex = "#FFFFFF",
                labelHaloAlpha = 0.960784f,
                labelWater = Color(0xFF003D73L),
                labelWaterHex = "#003D73",
                labelPark = Color(0xFF004D33L),
                labelParkHex = "#004D33",
                labelTransit = Color(0xFF1E242EL),
                labelTransitHex = "#1E242E",
                frontierStroke = Color(0xFF002A80L),
                frontierStrokeHex = "#002A80",
                frontierStrokeAlpha = 1.000000f,
                frontierHalo = Color(0x2E002A80L),
                frontierHaloHex = "#002A802E",
                frontierHaloAlpha = 0.180392f,
                reliefShadow = Color(0x24374151L),
                reliefShadowHex = "#374151",
                reliefShadowAlpha = 0.141176f,
                reliefHighlight = Color(0x4DFFFFFFL),
                reliefHighlightHex = "#FFFFFF",
                reliefHighlightAlpha = 0.301961f,
                reliefTintHigh = Color(0x1ACBD5E1L),
                reliefTintHighHex = "#CBD5E1",
                reliefTintHighAlpha = 0.101961f,
                track = Color(0xFF000000L),
                trackHex = "#000000",
                plannedRoute = Color(0xFF002A80L),
                plannedRouteHex = "#002A80",
                routeCasing = Color(0xFFFFFFFFL),
                routeCasingHex = "#FFFFFF",
                routeCasingAlpha = 1.000000f,
                routeAlt = Color(0xE6374151L),
                routeAltHex = "#374151",
                routeAltAlpha = 0.901961f,
                pinFill = Color(0xFF002A80L),
                pinFillHex = "#002A80",
                pinInk = Color(0xFFFFFFFFL),
                pinInkHex = "#FFFFFF",
                pinBorder = Color(0xFFFFFFFFL),
                pinBorderHex = "#FFFFFF",
                hexInteriorOpacity = 0.0f,
                routeWidth = 5.5f,
                routeCasingWidth = 10.0f,
                routeSolid = true,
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
                    Color(0xEBD9531EL).value.toLong(), // accentFogFrontier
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
                    Color(0xFFE3E8EFL).value.toLong(), // mapBuilding
                    Color(0xFFCDD5E0L).value.toLong(), // mapBuildingOutline
                    Color(0x7A8D99AEL).value.toLong(), // mapContour
                    Color(0xFF0052E6L).value.toLong(), // mapCorridorStroke
                    Color(0xD90E7A55L).value.toLong(), // mapCycleway
                    Color(0xA3CFD8E4L).value.toLong(), // mapFog
                    Color(0xA3CFD8E4L).value.toLong(), // mapFogFill
                    Color(0xEBD9531EL).value.toLong(), // mapFogFrontier
                    Color(0xFFCBE2D1L).value.toLong(), // mapForest
                    Color(0x33E05A22L).value.toLong(), // mapFrontierHalo
                    Color(0xEBD9531EL).value.toLong(), // mapFrontierStroke
                    Color(0xFFE3F0E5L).value.toLong(), // mapGrass
                    Color(0xFFF2F4F7L).value.toLong(), // mapGround
                    Color(0xEBF5F7FAL).value.toLong(), // mapLabelHalo
                    Color(0xFF0E6647L).value.toLong(), // mapLabelPark
                    Color(0xFF161E29L).value.toLong(), // mapLabelPrimary
                    Color(0xFF4B586BL).value.toLong(), // mapLabelSecondary
                    Color(0xFF3E4C60L).value.toLong(), // mapLabelTransit
                    Color(0xFF164E7AL).value.toLong(), // mapLabelWater
                    Color(0xFFF2F4F7L).value.toLong(), // mapLand
                    Color(0xFFE5E9F0L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFEAEEF3L).value.toLong(), // mapLanduseResidential
                    Color(0xFFDCECE0L).value.toLong(), // mapPark
                    Color(0xFF9CA8B8L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF0052E6L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF0052E6L).value.toLong(), // mapPlannedRoute
                    Color(0x290E7A55L).value.toLong(), // mapPrivacyZone
                    Color(0xFFA8B3C2L).value.toLong(), // mapRail
                    Color(0x7A8D99AEL).value.toLong(), // mapReliefContour
                    Color(0x42FFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x1F5B6678L).value.toLong(), // mapReliefShadow
                    Color(0x1FCBD5E1L).value.toLong(), // mapReliefTintHigh
                    Color(0xFFD8E0EAL).value.toLong(), // mapRoadCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMajor
                    Color(0xFFFAFBFDL).value.toLong(), // mapRoadMinor
                    Color(0xFFE2E7EEL).value.toLong(), // mapRoadMinorCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadMotorway
                    Color(0xFFCBD5E1L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFFFFFFFFL).value.toLong(), // mapRoadPrimary
                    Color(0xFFD3DCE6L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xBFF5F7FAL).value.toLong(), // mapRoadService
                    Color(0xF2FFFFFFL).value.toLong(), // mapRouteCasing
                    Color(0xFF0052E6L).value.toLong(), // mapRouteHighlight
                    Color(0xFF0052E6L).value.toLong(), // mapRouteStroke
                    Color(0xFFEFECE3L).value.toLong(), // mapSand
                    Color(0xFF0D1117L).value.toLong(), // mapTrack
                    Color(0xFF0D1117L).value.toLong(), // mapTrackActive
                    Color(0xFFC9DFF2L).value.toLong(), // mapWater
                    Color(0xFF8DB4D8L).value.toLong(), // mapWaterStroke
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
                fog = Color(0xA3CFD8E4L),
                fogHex = "#CFD8E4A3",
                fogHexRgb = "#CFD8E4",
                fogAlpha = 0.639216f,
                privacyZone = Color(0x290E7A55L),
                privacyZoneHex = "#0E7A5529",
                privacyZoneAlpha = 0.160784f,
                routeHighlight = Color(0xFF0052E6L),
                corridorStroke = Color(0xFF0052E6L),
                ground = Color(0xFFF2F4F7L),
                groundHex = "#F2F4F7",
                landuseResidential = Color(0xFFEAEEF3L),
                landuseResidentialHex = "#EAEEF3",
                landuseIndustrial = Color(0xFFE5E9F0L),
                landuseIndustrialHex = "#E5E9F0",
                forest = Color(0xFFCBE2D1L),
                forestHex = "#CBE2D1",
                park = Color(0xFFDCECE0L),
                parkHex = "#DCECE0",
                grass = Color(0xFFE3F0E5L),
                grassHex = "#E3F0E5",
                sand = Color(0xFFEFECE3L),
                sandHex = "#EFECE3",
                water = Color(0xFFC9DFF2L),
                waterHex = "#C9DFF2",
                waterStroke = Color(0xFF8DB4D8L),
                waterStrokeHex = "#8DB4D8",
                building = Color(0xFFE3E8EFL),
                buildingHex = "#E3E8EF",
                buildingOutline = Color(0xFFCDD5E0L),
                buildingOutlineHex = "#CDD5E0",
                buildingOutlineAlpha = 1.000000f,
                roadMotorway = Color(0xFFFFFFFFL),
                roadMotorwayHex = "#FFFFFF",
                roadMotorwayCasing = Color(0xFFCBD5E1L),
                roadMotorwayCasingHex = "#CBD5E1",
                roadPrimary = Color(0xFFFFFFFFL),
                roadPrimaryHex = "#FFFFFF",
                roadPrimaryCasing = Color(0xFFD3DCE6L),
                roadPrimaryCasingHex = "#D3DCE6",
                roadFill = Color(0xFFFFFFFFL),
                roadFillHex = "#FFFFFF",
                roadCasing = Color(0xFFD8E0EAL),
                roadCasingHex = "#D8E0EA",
                roadMinor = Color(0xFFFAFBFDL),
                roadMinorHex = "#FAFBFD",
                roadMinorCasing = Color(0xFFE2E7EEL),
                roadMinorCasingHex = "#E2E7EE",
                roadService = Color(0xBFF5F7FAL),
                roadServiceHex = "#F5F7FA",
                roadServiceAlpha = 0.749020f,
                path = Color(0xFF9CA8B8L),
                pathHex = "#9CA8B8",
                cycleway = Color(0xD90E7A55L),
                cyclewayHex = "#0E7A55",
                cyclewayAlpha = 0.850980f,
                rail = Color(0xFFA8B3C2L),
                railHex = "#A8B3C2",
                bridgeCasing = Color(0xFFB4BFCEL),
                bridgeCasingHex = "#B4BFCE",
                contour = Color(0x7A8D99AEL),
                contourHexRgb = "#8D99AE",
                contourAlpha = 0.478431f,
                labelPrimary = Color(0xFF161E29L),
                labelPrimaryHex = "#161E29",
                labelSecondary = Color(0xFF4B586BL),
                labelSecondaryHex = "#4B586B",
                labelHalo = Color(0xEBF5F7FAL),
                labelHaloHex = "#F5F7FA",
                labelHaloAlpha = 0.921569f,
                labelWater = Color(0xFF164E7AL),
                labelWaterHex = "#164E7A",
                labelPark = Color(0xFF0E6647L),
                labelParkHex = "#0E6647",
                labelTransit = Color(0xFF3E4C60L),
                labelTransitHex = "#3E4C60",
                frontierStroke = Color(0xEBD9531EL),
                frontierStrokeHex = "#D9531E",
                frontierStrokeAlpha = 0.921569f,
                frontierHalo = Color(0x33E05A22L),
                frontierHaloHex = "#E05A2233",
                frontierHaloAlpha = 0.200000f,
                reliefShadow = Color(0x1F5B6678L),
                reliefShadowHex = "#5B6678",
                reliefShadowAlpha = 0.121569f,
                reliefHighlight = Color(0x42FFFFFFL),
                reliefHighlightHex = "#FFFFFF",
                reliefHighlightAlpha = 0.258824f,
                reliefTintHigh = Color(0x1FCBD5E1L),
                reliefTintHighHex = "#CBD5E1",
                reliefTintHighAlpha = 0.121569f,
                track = Color(0xFF0D1117L),
                trackHex = "#0D1117",
                plannedRoute = Color(0xFF0052E6L),
                plannedRouteHex = "#0052E6",
                routeCasing = Color(0xF2FFFFFFL),
                routeCasingHex = "#FFFFFF",
                routeCasingAlpha = 0.949020f,
                routeAlt = Color(0xB864748BL),
                routeAltHex = "#64748B",
                routeAltAlpha = 0.721569f,
                pinFill = Color(0xFF0052E6L),
                pinFillHex = "#0052E6",
                pinInk = Color(0xFFFFFFFFL),
                pinInkHex = "#FFFFFF",
                pinBorder = Color(0xFFFFFFFFL),
                pinBorderHex = "#FFFFFF",
                hexInteriorOpacity = 0.0f,
                routeWidth = 5.5f,
                routeCasingWidth = 10.0f,
                routeSolid = true,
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
                    Color(0xE62DD4BFL).value.toLong(), // accentFogFrontier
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
                    Color(0xFF161C27L).value.toLong(), // mapBuilding
                    Color(0xA6263042L).value.toLong(), // mapBuildingOutline
                    Color(0x8C334563L).value.toLong(), // mapContour
                    Color(0xFF4F95FFL).value.toLong(), // mapCorridorStroke
                    Color(0xB32DD4BFL).value.toLong(), // mapCycleway
                    Color(0xC204060AL).value.toLong(), // mapFog
                    Color(0xC204060AL).value.toLong(), // mapFogFill
                    Color(0xE62DD4BFL).value.toLong(), // mapFogFrontier
                    Color(0xFF0F1C18L).value.toLong(), // mapForest
                    Color(0x3D2DD4BFL).value.toLong(), // mapFrontierHalo
                    Color(0xE62DD4BFL).value.toLong(), // mapFrontierStroke
                    Color(0xFF13241FL).value.toLong(), // mapGrass
                    Color(0xFF0E121AL).value.toLong(), // mapGround
                    Color(0xEB090B10L).value.toLong(), // mapLabelHalo
                    Color(0xFF5ED4A8L).value.toLong(), // mapLabelPark
                    Color(0xFFE6ECF5L).value.toLong(), // mapLabelPrimary
                    Color(0xFF9AA5B8L).value.toLong(), // mapLabelSecondary
                    Color(0xFFA6B4C9L).value.toLong(), // mapLabelTransit
                    Color(0xFF76BCEFL).value.toLong(), // mapLabelWater
                    Color(0xFF0E121AL).value.toLong(), // mapLand
                    Color(0xFF10141DL).value.toLong(), // mapLanduseIndustrial
                    Color(0xFF111620L).value.toLong(), // mapLanduseResidential
                    Color(0xFF12211DL).value.toLong(), // mapPark
                    Color(0xFF2C3A48L).value.toLong(), // mapPath
                    Color(0xFF090B10L).value.toLong(), // mapPinBorder
                    Color(0xFF4F95FFL).value.toLong(), // mapPinFill
                    Color(0xFF061021L).value.toLong(), // mapPinInk
                    Color(0xFF5CA0FFL).value.toLong(), // mapPlannedRoute
                    Color(0x2E2DD4BFL).value.toLong(), // mapPrivacyZone
                    Color(0xFF2B3548L).value.toLong(), // mapRail
                    Color(0x8C334563L).value.toLong(), // mapReliefContour
                    Color(0x24475D85L).value.toLong(), // mapReliefHighlight
                    Color(0x52020408L).value.toLong(), // mapReliefShadow
                    Color(0x2423324DL).value.toLong(), // mapReliefTintHigh
                    Color(0xFF090B10L).value.toLong(), // mapRoadCasing
                    Color(0xFF252D3DL).value.toLong(), // mapRoadFill
                    Color(0xFF252D3DL).value.toLong(), // mapRoadMajor
                    Color(0xFF1A202DL).value.toLong(), // mapRoadMinor
                    Color(0xFF0C1018L).value.toLong(), // mapRoadMinorCasing
                    Color(0xFF2E384DL).value.toLong(), // mapRoadMotorway
                    Color(0xFF0B0F17L).value.toLong(), // mapRoadMotorwayCasing
                    Color(0xFF2A3447L).value.toLong(), // mapRoadPrimary
                    Color(0xFF090B10L).value.toLong(), // mapRoadPrimaryCasing
                    Color(0xB0151A26L).value.toLong(), // mapRoadService
                    Color(0xF2090B10L).value.toLong(), // mapRouteCasing
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteHighlight
                    Color(0xFF5CA0FFL).value.toLong(), // mapRouteStroke
                    Color(0xFF1A1E26L).value.toLong(), // mapSand
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrack
                    Color(0xFFF3F6FAL).value.toLong(), // mapTrackActive
                    Color(0xFF0D1C2EL).value.toLong(), // mapWater
                    Color(0xFF1B3654L).value.toLong(), // mapWaterStroke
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
                fog = Color(0xC204060AL),
                fogHex = "#04060AC2",
                fogHexRgb = "#04060A",
                fogAlpha = 0.760784f,
                privacyZone = Color(0x2E2DD4BFL),
                privacyZoneHex = "#2DD4BF2E",
                privacyZoneAlpha = 0.180392f,
                routeHighlight = Color(0xFF5CA0FFL),
                corridorStroke = Color(0xFF4F95FFL),
                ground = Color(0xFF0E121AL),
                groundHex = "#0E121A",
                landuseResidential = Color(0xFF111620L),
                landuseResidentialHex = "#111620",
                landuseIndustrial = Color(0xFF10141DL),
                landuseIndustrialHex = "#10141D",
                forest = Color(0xFF0F1C18L),
                forestHex = "#0F1C18",
                park = Color(0xFF12211DL),
                parkHex = "#12211D",
                grass = Color(0xFF13241FL),
                grassHex = "#13241F",
                sand = Color(0xFF1A1E26L),
                sandHex = "#1A1E26",
                water = Color(0xFF0D1C2EL),
                waterHex = "#0D1C2E",
                waterStroke = Color(0xFF1B3654L),
                waterStrokeHex = "#1B3654",
                building = Color(0xFF161C27L),
                buildingHex = "#161C27",
                buildingOutline = Color(0xA6263042L),
                buildingOutlineHex = "#263042",
                buildingOutlineAlpha = 0.650980f,
                roadMotorway = Color(0xFF2E384DL),
                roadMotorwayHex = "#2E384D",
                roadMotorwayCasing = Color(0xFF0B0F17L),
                roadMotorwayCasingHex = "#0B0F17",
                roadPrimary = Color(0xFF2A3447L),
                roadPrimaryHex = "#2A3447",
                roadPrimaryCasing = Color(0xFF090B10L),
                roadPrimaryCasingHex = "#090B10",
                roadFill = Color(0xFF252D3DL),
                roadFillHex = "#252D3D",
                roadCasing = Color(0xFF090B10L),
                roadCasingHex = "#090B10",
                roadMinor = Color(0xFF1A202DL),
                roadMinorHex = "#1A202D",
                roadMinorCasing = Color(0xFF0C1018L),
                roadMinorCasingHex = "#0C1018",
                roadService = Color(0xB0151A26L),
                roadServiceHex = "#151A26",
                roadServiceAlpha = 0.690196f,
                path = Color(0xFF2C3A48L),
                pathHex = "#2C3A48",
                cycleway = Color(0xB32DD4BFL),
                cyclewayHex = "#2DD4BF",
                cyclewayAlpha = 0.701961f,
                rail = Color(0xFF2B3548L),
                railHex = "#2B3548",
                bridgeCasing = Color(0xFF06080EL),
                bridgeCasingHex = "#06080E",
                contour = Color(0x8C334563L),
                contourHexRgb = "#334563",
                contourAlpha = 0.549020f,
                labelPrimary = Color(0xFFE6ECF5L),
                labelPrimaryHex = "#E6ECF5",
                labelSecondary = Color(0xFF9AA5B8L),
                labelSecondaryHex = "#9AA5B8",
                labelHalo = Color(0xEB090B10L),
                labelHaloHex = "#090B10",
                labelHaloAlpha = 0.921569f,
                labelWater = Color(0xFF76BCEFL),
                labelWaterHex = "#76BCEF",
                labelPark = Color(0xFF5ED4A8L),
                labelParkHex = "#5ED4A8",
                labelTransit = Color(0xFFA6B4C9L),
                labelTransitHex = "#A6B4C9",
                frontierStroke = Color(0xE62DD4BFL),
                frontierStrokeHex = "#2DD4BF",
                frontierStrokeAlpha = 0.901961f,
                frontierHalo = Color(0x3D2DD4BFL),
                frontierHaloHex = "#2DD4BF3D",
                frontierHaloAlpha = 0.239216f,
                reliefShadow = Color(0x52020408L),
                reliefShadowHex = "#020408",
                reliefShadowAlpha = 0.321569f,
                reliefHighlight = Color(0x24475D85L),
                reliefHighlightHex = "#475D85",
                reliefHighlightAlpha = 0.141176f,
                reliefTintHigh = Color(0x2423324DL),
                reliefTintHighHex = "#23324D",
                reliefTintHighAlpha = 0.141176f,
                track = Color(0xFFF3F6FAL),
                trackHex = "#F3F6FA",
                plannedRoute = Color(0xFF5CA0FFL),
                plannedRouteHex = "#5CA0FF",
                routeCasing = Color(0xF2090B10L),
                routeCasingHex = "#090B10",
                routeCasingAlpha = 0.949020f,
                routeAlt = Color(0xBF647896L),
                routeAltHex = "#647896",
                routeAltAlpha = 0.749020f,
                pinFill = Color(0xFF4F95FFL),
                pinFillHex = "#4F95FF",
                pinInk = Color(0xFF061021L),
                pinInkHex = "#061021",
                pinBorder = Color(0xFF090B10L),
                pinBorderHex = "#090B10",
                hexInteriorOpacity = 0.0f,
                routeWidth = 5.5f,
                routeCasingWidth = 10.0f,
                routeSolid = true,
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
                    Color(0xFFD8DFE8L).value.toLong(), // mapBuilding
                    Color(0xFFAEB9C7L).value.toLong(), // mapBuildingOutline
                    Color(0x8C6B7280L).value.toLong(), // mapContour
                    Color(0xFF002A80L).value.toLong(), // mapCorridorStroke
                    Color(0xFF004D33L).value.toLong(), // mapCycleway
                    Color(0x94D5DCE6L).value.toLong(), // mapFog
                    Color(0x94D5DCE6L).value.toLong(), // mapFogFill
                    Color(0xFF002A80L).value.toLong(), // mapFogFrontier
                    Color(0xFFC8DFC9L).value.toLong(), // mapForest
                    Color(0x2E002A80L).value.toLong(), // mapFrontierHalo
                    Color(0xFF002A80L).value.toLong(), // mapFrontierStroke
                    Color(0xFFE2F0E2L).value.toLong(), // mapGrass
                    Color(0xFFF7F8FAL).value.toLong(), // mapGround
                    Color(0xF5FFFFFFL).value.toLong(), // mapLabelHalo
                    Color(0xFF004D33L).value.toLong(), // mapLabelPark
                    Color(0xFF000000L).value.toLong(), // mapLabelPrimary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelSecondary
                    Color(0xFF1E242EL).value.toLong(), // mapLabelTransit
                    Color(0xFF003D73L).value.toLong(), // mapLabelWater
                    Color(0xFFF7F8FAL).value.toLong(), // mapLand
                    Color(0xFFE8ECF2L).value.toLong(), // mapLanduseIndustrial
                    Color(0xFFEFF2F6L).value.toLong(), // mapLanduseResidential
                    Color(0xFFDCEBDCL).value.toLong(), // mapPark
                    Color(0xFF6B7280L).value.toLong(), // mapPath
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinBorder
                    Color(0xFF002A80L).value.toLong(), // mapPinFill
                    Color(0xFFFFFFFFL).value.toLong(), // mapPinInk
                    Color(0xFF002A80L).value.toLong(), // mapPlannedRoute
                    Color(0x29004D33L).value.toLong(), // mapPrivacyZone
                    Color(0xFF7B8594L).value.toLong(), // mapRail
                    Color(0x8C6B7280L).value.toLong(), // mapReliefContour
                    Color(0x4DFFFFFFL).value.toLong(), // mapReliefHighlight
                    Color(0x24374151L).value.toLong(), // mapReliefShadow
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
                    Color(0xFF000000L).value.toLong(), // mapTrack
                    Color(0xFF000000L).value.toLong(), // mapTrackActive
                    Color(0xFFB3D4F0L).value.toLong(), // mapWater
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
                fog = Color(0x94D5DCE6L),
                fogHex = "#D5DCE694",
                fogHexRgb = "#D5DCE6",
                fogAlpha = 0.580392f,
                privacyZone = Color(0x29004D33L),
                privacyZoneHex = "#004D3329",
                privacyZoneAlpha = 0.160784f,
                routeHighlight = Color(0xFF002A80L),
                corridorStroke = Color(0xFF002A80L),
                ground = Color(0xFFF7F8FAL),
                groundHex = "#F7F8FA",
                landuseResidential = Color(0xFFEFF2F6L),
                landuseResidentialHex = "#EFF2F6",
                landuseIndustrial = Color(0xFFE8ECF2L),
                landuseIndustrialHex = "#E8ECF2",
                forest = Color(0xFFC8DFC9L),
                forestHex = "#C8DFC9",
                park = Color(0xFFDCEBDCL),
                parkHex = "#DCEBDC",
                grass = Color(0xFFE2F0E2L),
                grassHex = "#E2F0E2",
                sand = Color(0xFFF0EFE7L),
                sandHex = "#F0EFE7",
                water = Color(0xFFB3D4F0L),
                waterHex = "#B3D4F0",
                waterStroke = Color(0xFF79B4E2L),
                waterStrokeHex = "#79B4E2",
                building = Color(0xFFD8DFE8L),
                buildingHex = "#D8DFE8",
                buildingOutline = Color(0xFFAEB9C7L),
                buildingOutlineHex = "#AEB9C7",
                buildingOutlineAlpha = 1.000000f,
                roadMotorway = Color(0xFFFFFFFFL),
                roadMotorwayHex = "#FFFFFF",
                roadMotorwayCasing = Color(0xFF94A3B8L),
                roadMotorwayCasingHex = "#94A3B8",
                roadPrimary = Color(0xFFFFFFFFL),
                roadPrimaryHex = "#FFFFFF",
                roadPrimaryCasing = Color(0xFFA3B1C2L),
                roadPrimaryCasingHex = "#A3B1C2",
                roadFill = Color(0xFFFFFFFFL),
                roadFillHex = "#FFFFFF",
                roadCasing = Color(0xFFB4BFCDL),
                roadCasingHex = "#B4BFCD",
                roadMinor = Color(0xFFE5E9F0L),
                roadMinorHex = "#E5E9F0",
                roadMinorCasing = Color(0xFFC2CBD6L),
                roadMinorCasingHex = "#C2CBD6",
                roadService = Color(0xBFEEF1F6L),
                roadServiceHex = "#EEF1F6",
                roadServiceAlpha = 0.749020f,
                path = Color(0xFF6B7280L),
                pathHex = "#6B7280",
                cycleway = Color(0xFF004D33L),
                cyclewayHex = "#004D33",
                cyclewayAlpha = 1.000000f,
                rail = Color(0xFF7B8594L),
                railHex = "#7B8594",
                bridgeCasing = Color(0xFF64748BL),
                bridgeCasingHex = "#64748B",
                contour = Color(0x8C6B7280L),
                contourHexRgb = "#6B7280",
                contourAlpha = 0.549020f,
                labelPrimary = Color(0xFF000000L),
                labelPrimaryHex = "#000000",
                labelSecondary = Color(0xFF1E242EL),
                labelSecondaryHex = "#1E242E",
                labelHalo = Color(0xF5FFFFFFL),
                labelHaloHex = "#FFFFFF",
                labelHaloAlpha = 0.960784f,
                labelWater = Color(0xFF003D73L),
                labelWaterHex = "#003D73",
                labelPark = Color(0xFF004D33L),
                labelParkHex = "#004D33",
                labelTransit = Color(0xFF1E242EL),
                labelTransitHex = "#1E242E",
                frontierStroke = Color(0xFF002A80L),
                frontierStrokeHex = "#002A80",
                frontierStrokeAlpha = 1.000000f,
                frontierHalo = Color(0x2E002A80L),
                frontierHaloHex = "#002A802E",
                frontierHaloAlpha = 0.180392f,
                reliefShadow = Color(0x24374151L),
                reliefShadowHex = "#374151",
                reliefShadowAlpha = 0.141176f,
                reliefHighlight = Color(0x4DFFFFFFL),
                reliefHighlightHex = "#FFFFFF",
                reliefHighlightAlpha = 0.301961f,
                reliefTintHigh = Color(0x1ACBD5E1L),
                reliefTintHighHex = "#CBD5E1",
                reliefTintHighAlpha = 0.101961f,
                track = Color(0xFF000000L),
                trackHex = "#000000",
                plannedRoute = Color(0xFF002A80L),
                plannedRouteHex = "#002A80",
                routeCasing = Color(0xFFFFFFFFL),
                routeCasingHex = "#FFFFFF",
                routeCasingAlpha = 1.000000f,
                routeAlt = Color(0xE6374151L),
                routeAltHex = "#374151",
                routeAltAlpha = 0.901961f,
                pinFill = Color(0xFF002A80L),
                pinFillHex = "#002A80",
                pinInk = Color(0xFFFFFFFFL),
                pinInkHex = "#FFFFFF",
                pinBorder = Color(0xFFFFFFFFL),
                pinBorderHex = "#FFFFFF",
                hexInteriorOpacity = 0.0f,
                routeWidth = 5.5f,
                routeCasingWidth = 10.0f,
                routeSolid = true,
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
