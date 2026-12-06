// DO NOT EDIT — GENERATED FROM tokens/
// Source: Figma qUk9Mi2T6aDBg2O11pd6We (rev-004), 147 variables.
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
    val surfaceBase: Color,
    val surfaceCard: Color,
    val surfaceDock: Color,
    val surfaceElevated: Color,
    val surfaceInversePill: Color,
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
    val mapCorridorStroke: Color,
    val mapFog: Color,
    val mapPrivacyZone: Color,
    val mapRouteHighlight: Color,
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
    val fogAlpha: Float,
    val privacyZone: Color,
    val privacyZoneHex: String,
    val privacyZoneAlpha: Float,
    val routeHighlight: Color,
    val corridorStroke: Color,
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
        const val FIGMA_CHANGELOG_REV: String = "rev-004"
        const val TOTAL_VARIABLE_COUNT: Int = 147

        val AtlasLight = TvTheme(
            mode = TvThemeMode.AtlasLight,
            colors = TvColorTokens(
                surfaceBase = Color(0xFFF7F8FAL),
                surfaceCard = Color(0xFFF1F3F6L),
                surfaceDock = Color(0xFFFFFFFFL),
                surfaceElevated = Color(0xFFE6E9EFL),
                surfaceInversePill = Color(0xFF111317L),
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
                mapCorridorStroke = Color(0xFF1D4ED8L),
                mapFog = Color(0xC7D6DCE6L),
                mapPrivacyZone = Color(0x387C3AEDL),
                mapRouteHighlight = Color(0xFFC88200L),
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
                fog = Color(0xC7D6DCE6L),
                fogHex = "#D6DCE6C7",
                fogAlpha = 0.780392f,
                privacyZone = Color(0x387C3AEDL),
                privacyZoneHex = "#7C3AED38",
                privacyZoneAlpha = 0.219608f,
                routeHighlight = Color(0xFFC88200L),
                corridorStroke = Color(0xFF1D4ED8L),
            ),
        )

        val AtlasDark = TvTheme(
            mode = TvThemeMode.AtlasDark,
            colors = TvColorTokens(
                surfaceBase = Color(0xFF0A0C0FL),
                surfaceCard = Color(0xFF1E222AL),
                surfaceDock = Color(0xFF16191FL),
                surfaceElevated = Color(0xFF2A2F3AL),
                surfaceInversePill = Color(0xFFF7F8FAL),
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
                mapCorridorStroke = Color(0xFF528BFFL),
                mapFog = Color(0xCC0B0E14L),
                mapPrivacyZone = Color(0x47A78BFAL),
                mapRouteHighlight = Color(0xFFFFB81CL),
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
                fog = Color(0xCC0B0E14L),
                fogHex = "#0B0E14CC",
                fogAlpha = 0.800000f,
                privacyZone = Color(0x47A78BFAL),
                privacyZoneHex = "#A78BFA47",
                privacyZoneAlpha = 0.278431f,
                routeHighlight = Color(0xFFFFB81CL),
                corridorStroke = Color(0xFF528BFFL),
            ),
        )

        val SunlightHud = TvTheme(
            mode = TvThemeMode.SunlightHud,
            colors = TvColorTokens(
                surfaceBase = Color(0xFFFFFFFFL),
                surfaceCard = Color(0xFFF1F3F6L),
                surfaceDock = Color(0xFFFFFFFFL),
                surfaceElevated = Color(0xFFE6E9EFL),
                surfaceInversePill = Color(0xFF0A0C0FL),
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
                mapCorridorStroke = Color(0xFF1D4ED8L),
                mapFog = Color(0xB8C8D0DCL),
                mapPrivacyZone = Color(0x387C3AEDL),
                mapRouteHighlight = Color(0xFFF5A600L),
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
                fog = Color(0xB8C8D0DCL),
                fogHex = "#C8D0DCB8",
                fogAlpha = 0.721569f,
                privacyZone = Color(0x387C3AEDL),
                privacyZoneHex = "#7C3AED38",
                privacyZoneAlpha = 0.219608f,
                routeHighlight = Color(0xFFF5A600L),
                corridorStroke = Color(0xFF1D4ED8L),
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
