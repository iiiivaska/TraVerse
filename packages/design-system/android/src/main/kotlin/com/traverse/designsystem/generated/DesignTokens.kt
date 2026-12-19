// DO NOT EDIT — GENERATED FROM tokens/
// Source: Figma qUk9Mi2T6aDBg2O11pd6We (rev-008), 235 variables.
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
data class TvColorTokens(
    val surfaceAtlasCard: Color,
    val surfaceAtlasDock: Color,
    val surfaceBase: Color,
    val surfaceCard: Color,
    val surfaceDock: Color,
    val surfaceElevated: Color,
    val surfaceInversePill: Color,
    val borderAtlasSubtle: Color,
    val borderFocus: Color,
    val borderStrong: Color,
    val borderSubtle: Color,
    val inkInverse: Color,
    val inkMuted: Color,
    val inkOnAccent: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val accentAmber: Color,
    val accentAmberBorder: Color,
    val accentAmberInk: Color,
    val accentAmberTint: Color,
    val accentCobaltTint: Color,
    val accentCorridor: Color,
    val accentRecordGreen: Color,
    val accentRecordGreenTint: Color,
    val accentTimerRed: Color,
    val accentTimerRedTint: Color,
    val hudManeuverBg: Color,
    val hudManeuverInk: Color,
    val hudMetricAccent: Color,
    val hudTimerRed: Color,
    val mapContour: Color,
    val mapCorridorStroke: Color,
    val mapCycleway: Color,
    val mapFog: Color,
    val mapFrontierHalo: Color,
    val mapFrontierStroke: Color,
    val mapGround: Color,
    val mapPark: Color,
    val mapPlannedRoute: Color,
    val mapPrivacyZone: Color,
    val mapRoadCasing: Color,
    val mapRoadFill: Color,
    val mapRouteHighlight: Color,
    val mapTrack: Color,
    val mapWater: Color,
    val mapWaterStroke: Color,
)

@Immutable
data class TvMetricTokens(
    val radiusLg: Dp,
    val radiusMd: Dp,
    val radiusPill: Dp,
    val radiusSm: Dp,
    val radiusXl: Dp,
    val safeAreaBottom: Dp,
    val safeAreaSide: Dp,
    val safeAreaTop: Dp,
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
            radiusLg = 16.0.dp,
            radiusMd = 12.0.dp,
            radiusPill = 999.0.dp,
            radiusSm = 8.0.dp,
            radiusXl = 24.0.dp,
            safeAreaBottom = 34.0.dp,
            safeAreaSide = 20.0.dp,
            safeAreaTop = 59.0.dp,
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
    val park: Color,
    val parkHex: String,
    val water: Color,
    val waterHex: String,
    val waterStroke: Color,
    val waterStrokeHex: String,
    val roadFill: Color,
    val roadFillHex: String,
    val roadCasing: Color,
    val roadCasingHex: String,
    val cycleway: Color,
    val cyclewayHex: String,
    val contour: Color,
    val contourHexRgb: String,
    val contourAlpha: Float,
    val frontierStroke: Color,
    val frontierStrokeHex: String,
    val frontierHalo: Color,
    val frontierHaloHex: String,
    val frontierHaloAlpha: Float,
    val track: Color,
    val trackHex: String,
    val plannedRoute: Color,
    val plannedRouteHex: String,
    val hexInteriorOpacity: Float,
)

@Immutable
data class TvTheme(
    val mode: TvThemeMode,
    val colors: TvColorTokens,
    val metrics: TvMetricTokens,
    val typography: TvTypographyTokens,
    val elevation: TvElevationTokens,
    val mapFog: TvMapFogTokens,
) {
    val isOpaqueSurfaceRequired: Boolean get() = mode.requiresOpaqueSurfaces

    companion object {
        const val FIGMA_FILE_ID: String = "qUk9Mi2T6aDBg2O11pd6We"
        const val FIGMA_CHANGELOG_REV: String = "rev-008"
        const val TOTAL_VARIABLE_COUNT: Int = 235

        val AtlasLight = TvTheme(
            mode = TvThemeMode.AtlasLight,
            colors = TvColorTokens(
                surfaceAtlasCard = Color(0xFFF2EEE5L),
                surfaceAtlasDock = Color(0xFFFCFBF8L),
                surfaceBase = Color(0xFFF7F8FAL),
                surfaceCard = Color(0xFFF1F3F6L),
                surfaceDock = Color(0xFFFFFFFFL),
                surfaceElevated = Color(0xFFE6E9EFL),
                surfaceInversePill = Color(0xFF111317L),
                borderAtlasSubtle = Color(0xFFDDD5C5L),
                borderFocus = Color(0xFF1D4ED8L),
                borderStrong = Color(0xFF111317L),
                borderSubtle = Color(0xFFD5DAE3L),
                inkInverse = Color(0xFFFFFFFFL),
                inkMuted = Color(0xFF5D6675L),
                inkOnAccent = Color(0xFFFFFFFFL),
                inkPrimary = Color(0xFF111317L),
                inkSecondary = Color(0xFF434B59L),
                accentAmber = Color(0xFFF5A600L),
                accentAmberBorder = Color(0xFFF5A600L),
                accentAmberInk = Color(0xFF0A0C0FL),
                accentAmberTint = Color(0xFFFFF4D6L),
                accentCobaltTint = Color(0xFFE8F0FEL),
                accentCorridor = Color(0xFF1D4ED8L),
                accentRecordGreen = Color(0xFF15803DL),
                accentRecordGreenTint = Color(0xFFE6F7EDL),
                accentTimerRed = Color(0xFFD92D20L),
                accentTimerRedTint = Color(0xFFFEECEBL),
                hudManeuverBg = Color(0xFFFFB81CL),
                hudManeuverInk = Color(0xFF0A0C0FL),
                hudMetricAccent = Color(0xFFC87D00L),
                hudTimerRed = Color(0xFFD92D20L),
                mapContour = Color(0x8CB59B72L),
                mapCorridorStroke = Color(0xFF1D4ED8L),
                mapCycleway = Color(0xFF147D3FL),
                mapFog = Color(0xC7DFD9CCL),
                mapFrontierHalo = Color(0x2EF5A600L),
                mapFrontierStroke = Color(0xFFD98B00L),
                mapGround = Color(0xFFF3EFE6L),
                mapPark = Color(0xFFC6E2BEL),
                mapPlannedRoute = Color(0xFFD97706L),
                mapPrivacyZone = Color(0x387C3AEDL),
                mapRoadCasing = Color(0xFFC9C2B4L),
                mapRoadFill = Color(0xFFFFFFFFL),
                mapRouteHighlight = Color(0xFFC88200L),
                mapTrack = Color(0xFF111317L),
                mapWater = Color(0xFF8FC4EEL),
                mapWaterStroke = Color(0xFF5FA0D6L),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.08f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.12f,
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
                fog = Color(0xC7DFD9CCL),
                fogHex = "#DFD9CCC7",
                fogHexRgb = "#DFD9CC",
                fogAlpha = 0.780392f,
                privacyZone = Color(0x387C3AEDL),
                privacyZoneHex = "#7C3AED38",
                privacyZoneAlpha = 0.219608f,
                routeHighlight = Color(0xFFC88200L),
                corridorStroke = Color(0xFF1D4ED8L),
                ground = Color(0xFFF3EFE6L),
                groundHex = "#F3EFE6",
                park = Color(0xFFC6E2BEL),
                parkHex = "#C6E2BE",
                water = Color(0xFF8FC4EEL),
                waterHex = "#8FC4EE",
                waterStroke = Color(0xFF5FA0D6L),
                waterStrokeHex = "#5FA0D6",
                roadFill = Color(0xFFFFFFFFL),
                roadFillHex = "#FFFFFF",
                roadCasing = Color(0xFFC9C2B4L),
                roadCasingHex = "#C9C2B4",
                cycleway = Color(0xFF147D3FL),
                cyclewayHex = "#147D3F",
                contour = Color(0x8CB59B72L),
                contourHexRgb = "#B59B72",
                contourAlpha = 0.549020f,
                frontierStroke = Color(0xFFD98B00L),
                frontierStrokeHex = "#D98B00",
                frontierHalo = Color(0x2EF5A600L),
                frontierHaloHex = "#F5A6002E",
                frontierHaloAlpha = 0.180392f,
                track = Color(0xFF111317L),
                trackHex = "#111317",
                plannedRoute = Color(0xFFD97706L),
                plannedRouteHex = "#D97706",
                hexInteriorOpacity = 0.0f,
            ),
        )

        val AtlasDark = TvTheme(
            mode = TvThemeMode.AtlasDark,
            colors = TvColorTokens(
                surfaceAtlasCard = Color(0xFF1C2432L),
                surfaceAtlasDock = Color(0xFF141A24L),
                surfaceBase = Color(0xFF0A0C0FL),
                surfaceCard = Color(0xFF1E222AL),
                surfaceDock = Color(0xFF16191FL),
                surfaceElevated = Color(0xFF2A2F3AL),
                surfaceInversePill = Color(0xFFF7F8FAL),
                borderAtlasSubtle = Color(0xFF2A3548L),
                borderFocus = Color(0xFF528BFFL),
                borderStrong = Color(0xFFF7F8FAL),
                borderSubtle = Color(0xFF2A2F3AL),
                inkInverse = Color(0xFF0A0C0FL),
                inkMuted = Color(0xFF828C9DL),
                inkOnAccent = Color(0xFF0A0C0FL),
                inkPrimary = Color(0xFFF7F8FAL),
                inkSecondary = Color(0xFFA5AEBDL),
                accentAmber = Color(0xFFFFB81CL),
                accentAmberBorder = Color(0xFFFFB81CL),
                accentAmberInk = Color(0xFF0A0C0FL),
                accentAmberTint = Color(0xFF332507L),
                accentCobaltTint = Color(0xFF122347L),
                accentCorridor = Color(0xFF528BFFL),
                accentRecordGreen = Color(0xFF22C55EL),
                accentRecordGreenTint = Color(0xFF0F291AL),
                accentTimerRed = Color(0xFFFF5A4EL),
                accentTimerRedTint = Color(0xFF331412L),
                hudManeuverBg = Color(0xFFFFB81CL),
                hudManeuverInk = Color(0xFF0A0C0FL),
                hudMetricAccent = Color(0xFFFFB81CL),
                hudTimerRed = Color(0xFFFF5A4EL),
                mapContour = Color(0x8C475569L),
                mapCorridorStroke = Color(0xFF528BFFL),
                mapCycleway = Color(0xFF34D399L),
                mapFog = Color(0xD6090D14L),
                mapFrontierHalo = Color(0x3DFFB81CL),
                mapFrontierStroke = Color(0xFFFFB81CL),
                mapGround = Color(0xFF121821L),
                mapPark = Color(0xFF173328L),
                mapPlannedRoute = Color(0xFFFFB81CL),
                mapPrivacyZone = Color(0x47A78BFAL),
                mapRoadCasing = Color(0xFF090D12L),
                mapRoadFill = Color(0xFF293445L),
                mapRouteHighlight = Color(0xFFFFB81CL),
                mapTrack = Color(0xFFF8FAFCL),
                mapWater = Color(0xFF102C49L),
                mapWaterStroke = Color(0xFF1D4D7BL),
            ),
            metrics = TvMetricTokens.Standard,
            typography = TvTypographyTokens.Standard,
            elevation = TvElevationTokens(
                dock = TvElevationSpec(
                    figmaStyle = "Elevation/Dock",
                    elevation = 8.0.dp,
                    shadowOpacity = 0.36f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                floatingControl = TvElevationSpec(
                    figmaStyle = "Elevation/FloatingControl",
                    elevation = 6.0.dp,
                    shadowOpacity = 0.44f,
                    sunlightBorderWidth = 2.0.dp,
                ),
                cardSubtle = TvElevationSpec(
                    figmaStyle = "Elevation/CardSubtle",
                    elevation = 2.0.dp,
                    shadowOpacity = 0.24f,
                    sunlightBorderWidth = 1.0.dp,
                ),
            ),
            mapFog = TvMapFogTokens(
                fog = Color(0xD6090D14L),
                fogHex = "#090D14D6",
                fogHexRgb = "#090D14",
                fogAlpha = 0.839216f,
                privacyZone = Color(0x47A78BFAL),
                privacyZoneHex = "#A78BFA47",
                privacyZoneAlpha = 0.278431f,
                routeHighlight = Color(0xFFFFB81CL),
                corridorStroke = Color(0xFF528BFFL),
                ground = Color(0xFF121821L),
                groundHex = "#121821",
                park = Color(0xFF173328L),
                parkHex = "#173328",
                water = Color(0xFF102C49L),
                waterHex = "#102C49",
                waterStroke = Color(0xFF1D4D7BL),
                waterStrokeHex = "#1D4D7B",
                roadFill = Color(0xFF293445L),
                roadFillHex = "#293445",
                roadCasing = Color(0xFF090D12L),
                roadCasingHex = "#090D12",
                cycleway = Color(0xFF34D399L),
                cyclewayHex = "#34D399",
                contour = Color(0x8C475569L),
                contourHexRgb = "#475569",
                contourAlpha = 0.549020f,
                frontierStroke = Color(0xFFFFB81CL),
                frontierStrokeHex = "#FFB81C",
                frontierHalo = Color(0x3DFFB81CL),
                frontierHaloHex = "#FFB81C3D",
                frontierHaloAlpha = 0.239216f,
                track = Color(0xFFF8FAFCL),
                trackHex = "#F8FAFC",
                plannedRoute = Color(0xFFFFB81CL),
                plannedRouteHex = "#FFB81C",
                hexInteriorOpacity = 0.0f,
            ),
        )

        val SunlightHud = TvTheme(
            mode = TvThemeMode.SunlightHud,
            colors = TvColorTokens(
                surfaceAtlasCard = Color(0xFFF2EEE5L),
                surfaceAtlasDock = Color(0xFFFFFFFFL),
                surfaceBase = Color(0xFFFFFFFFL),
                surfaceCard = Color(0xFFF1F3F6L),
                surfaceDock = Color(0xFFFFFFFFL),
                surfaceElevated = Color(0xFFE6E9EFL),
                surfaceInversePill = Color(0xFF0A0C0FL),
                borderAtlasSubtle = Color(0xFF111317L),
                borderFocus = Color(0xFF1D4ED8L),
                borderStrong = Color(0xFF0A0C0FL),
                borderSubtle = Color(0xFFB9C1CEL),
                inkInverse = Color(0xFFFFFFFFL),
                inkMuted = Color(0xFF434B59L),
                inkOnAccent = Color(0xFFFFFFFFL),
                inkPrimary = Color(0xFF0A0C0FL),
                inkSecondary = Color(0xFF2A2F3AL),
                accentAmber = Color(0xFFF5A600L),
                accentAmberBorder = Color(0xFF0A0C0FL),
                accentAmberInk = Color(0xFF0A0C0FL),
                accentAmberTint = Color(0xFFFFF4D6L),
                accentCobaltTint = Color(0xFFE8F0FEL),
                accentCorridor = Color(0xFF1D4ED8L),
                accentRecordGreen = Color(0xFF15803DL),
                accentRecordGreenTint = Color(0xFFE6F7EDL),
                accentTimerRed = Color(0xFFD92D20L),
                accentTimerRedTint = Color(0xFFFEECEBL),
                hudManeuverBg = Color(0xFFFFB81CL),
                hudManeuverInk = Color(0xFF0A0C0FL),
                hudMetricAccent = Color(0xFFC87D00L),
                hudTimerRed = Color(0xFFD92D20L),
                mapContour = Color(0x8CB59B72L),
                mapCorridorStroke = Color(0xFF1D4ED8L),
                mapCycleway = Color(0xFF147D3FL),
                mapFog = Color(0xBDDFD9CCL),
                mapFrontierHalo = Color(0x2EF5A600L),
                mapFrontierStroke = Color(0xFFD98B00L),
                mapGround = Color(0xFFF3EFE6L),
                mapPark = Color(0xFFC6E2BEL),
                mapPlannedRoute = Color(0xFFD97706L),
                mapPrivacyZone = Color(0x387C3AEDL),
                mapRoadCasing = Color(0xFFC9C2B4L),
                mapRoadFill = Color(0xFFFFFFFFL),
                mapRouteHighlight = Color(0xFFF5A600L),
                mapTrack = Color(0xFF111317L),
                mapWater = Color(0xFF8FC4EEL),
                mapWaterStroke = Color(0xFF5FA0D6L),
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
                fog = Color(0xBDDFD9CCL),
                fogHex = "#DFD9CCBD",
                fogHexRgb = "#DFD9CC",
                fogAlpha = 0.741176f,
                privacyZone = Color(0x387C3AEDL),
                privacyZoneHex = "#7C3AED38",
                privacyZoneAlpha = 0.219608f,
                routeHighlight = Color(0xFFF5A600L),
                corridorStroke = Color(0xFF1D4ED8L),
                ground = Color(0xFFF3EFE6L),
                groundHex = "#F3EFE6",
                park = Color(0xFFC6E2BEL),
                parkHex = "#C6E2BE",
                water = Color(0xFF8FC4EEL),
                waterHex = "#8FC4EE",
                waterStroke = Color(0xFF5FA0D6L),
                waterStrokeHex = "#5FA0D6",
                roadFill = Color(0xFFFFFFFFL),
                roadFillHex = "#FFFFFF",
                roadCasing = Color(0xFFC9C2B4L),
                roadCasingHex = "#C9C2B4",
                cycleway = Color(0xFF147D3FL),
                cyclewayHex = "#147D3F",
                contour = Color(0x8CB59B72L),
                contourHexRgb = "#B59B72",
                contourAlpha = 0.549020f,
                frontierStroke = Color(0xFFD98B00L),
                frontierStrokeHex = "#D98B00",
                frontierHalo = Color(0x2EF5A600L),
                frontierHaloHex = "#F5A6002E",
                frontierHaloAlpha = 0.180392f,
                track = Color(0xFF111317L),
                trackHex = "#111317",
                plannedRoute = Color(0xFFD97706L),
                plannedRouteHex = "#D97706",
                hexInteriorOpacity = 0.0f,
            ),
        )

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
    }
}

val LocalTvTheme = staticCompositionLocalOf { TvTheme.AtlasLight }
