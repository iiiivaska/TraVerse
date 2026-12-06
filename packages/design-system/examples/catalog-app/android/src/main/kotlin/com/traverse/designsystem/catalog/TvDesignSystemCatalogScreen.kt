package com.traverse.designsystem.catalog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import com.traverse.designsystem.TvGlassSurfaceRecipe
import com.traverse.designsystem.TvSurfaceContainer
import com.traverse.designsystem.TvSurfaceMode
import com.traverse.designsystem.TvThemeProvider
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvFontFamilies
import com.traverse.designsystem.generated.TvThemeMode

enum class TvCatalogFontScalePreset(val label: String, val scale: Float) {
    Standard("100%", 1.0f),
    Large("135%", 1.35f),
    Accessibility200("200%", 2.0f),
}

@Composable
fun TvDesignSystemCatalogScreen(
    initialMode: TvThemeMode = TvThemeMode.AtlasLight,
    initialSurfaceMode: TvSurfaceMode = TvSurfaceMode.Glass,
    initialReduceTransparency: Boolean = false,
    initialFontScale: TvCatalogFontScalePreset = TvCatalogFontScalePreset.Standard,
    fontFamilies: TvFontFamilies = TvFontFamilies.DeviceDefaults,
) {
    var selectedMode by remember { mutableStateOf(initialMode) }
    var surfaceMode by remember { mutableStateOf(initialSurfaceMode) }
    var reduceTransparency by remember { mutableStateOf(initialReduceTransparency) }
    var fontScalePreset by remember { mutableStateOf(initialFontScale) }

    val baseDensity = LocalDensity.current
    val scaledDensity = remember(baseDensity, fontScalePreset) {
        Density(density = baseDensity.density, fontScale = fontScalePreset.scale)
    }

    CompositionLocalProvider(LocalDensity provides scaledDensity) {
        TvThemeProvider(mode = selectedMode, fontFamilies = fontFamilies) {
            val theme = LocalTvTheme.current
            val resolvedRecipe = TvGlassSurfaceRecipe.resolve(
                themeMode = selectedMode,
                preferredMode = surfaceMode,
                reduceTransparency = reduceTransparency,
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(theme.colors.surfaceBase)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = theme.metrics.safeAreaSide)
                    .padding(top = theme.metrics.spacingLg, bottom = theme.metrics.safeAreaBottom),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacing2xl),
            ) {
                CatalogHeader()
                CatalogControls(
                    selectedMode = selectedMode,
                    onSelectMode = { selectedMode = it },
                    surfaceMode = surfaceMode,
                    onSelectSurfaceMode = { surfaceMode = it },
                    reduceTransparency = reduceTransparency,
                    onToggleReduceTransparency = { reduceTransparency = it },
                    fontScalePreset = fontScalePreset,
                    onSelectFontScale = { fontScalePreset = it },
                )
                CatalogColorSwatches()
                CatalogTypographySection()
                CatalogRuDeStressSection()
                CatalogMetricsSection()
                CatalogElevationSection(resolvedRecipe = resolvedRecipe)
            }
        }
    }
}

@Composable
private fun CatalogHeader() {
    val theme = LocalTvTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(theme.metrics.radiusPill))
                .background(theme.colors.surfaceInversePill)
                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingXs),
        ) {
            Text(
                text = "TOKEN SSOT · REV-004 · 147 VARIABLES",
                style = theme.typography.monoCapsule.textStyle,
                color = theme.colors.inkInverse,
            )
        }
        Text(
            text = "TraVerse Design System Catalog",
            style = theme.typography.headingH1.textStyle,
            color = theme.colors.inkPrimary,
        )
        Text(
            text = "Phase 1 token, theme, typography, RU/DE wrap, 200% font scale, and surface opacity harness.",
            style = theme.typography.bodyRegular.textStyle,
            color = theme.colors.inkSecondary,
        )
    }
}

@Composable
private fun CatalogControls(
    selectedMode: TvThemeMode,
    onSelectMode: (TvThemeMode) -> Unit,
    surfaceMode: TvSurfaceMode,
    onSelectSurfaceMode: (TvSurfaceMode) -> Unit,
    reduceTransparency: Boolean,
    onToggleReduceTransparency: (Boolean) -> Unit,
    fontScalePreset: TvCatalogFontScalePreset,
    onSelectFontScale: (TvCatalogFontScalePreset) -> Unit,
) {
    val theme = LocalTvTheme.current
    TvSurfaceContainer(
        modifier = Modifier.fillMaxWidth(),
        preferredMode = surfaceMode,
        reduceTransparency = reduceTransparency,
    ) {
        Column(
            modifier = Modifier.padding(theme.metrics.spacingLg),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Text(
                text = "THEME MODE",
                style = theme.typography.monoLabel.textStyle,
                color = theme.colors.inkMuted,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvThemeMode.entries.forEach { mode ->
                    val active = mode == selectedMode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = theme.metrics.touchMin)
                            .clip(RoundedCornerShape(theme.metrics.radiusMd))
                            .background(if (active) theme.colors.surfaceInversePill else theme.colors.surfaceCard)
                            .clickable { onSelectMode(mode) }
                            .padding(horizontal = theme.metrics.spacingSm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = mode.displayName,
                            style = theme.typography.monoCapsule.textStyle,
                            color = if (active) theme.colors.inkInverse else theme.colors.inkPrimary,
                        )
                    }
                }
            }

            Text(
                text = "SURFACE RECIPE & ACCESSIBILITY",
                style = theme.typography.monoLabel.textStyle,
                color = theme.colors.inkMuted,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvSurfaceMode.entries.forEach { mode ->
                    val active = mode == surfaceMode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = theme.metrics.touchMin)
                            .clip(RoundedCornerShape(theme.metrics.radiusMd))
                            .background(if (active) theme.colors.accentCorridor else theme.colors.surfaceCard)
                            .clickable { onSelectSurfaceMode(mode) }
                            .padding(horizontal = theme.metrics.spacingSm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = mode.displayName,
                            style = theme.typography.bodyCaption.textStyle,
                            color = if (active) theme.colors.inkOnAccent else theme.colors.inkPrimary,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Simulate Reduce Transparency",
                    style = theme.typography.bodyMedium.textStyle,
                    color = theme.colors.inkPrimary,
                )
                Switch(
                    checked = reduceTransparency,
                    onCheckedChange = onToggleReduceTransparency,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvCatalogFontScalePreset.entries.forEach { preset ->
                    val active = preset == fontScalePreset
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = theme.metrics.touchMin)
                            .clip(RoundedCornerShape(theme.metrics.radiusMd))
                            .background(if (active) theme.colors.surfaceInversePill else theme.colors.surfaceCard)
                            .clickable { onSelectFontScale(preset) }
                            .padding(horizontal = theme.metrics.spacingSm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Scale ${preset.label}",
                            style = theme.typography.monoCapsule.textStyle,
                            color = if (active) theme.colors.inkInverse else theme.colors.inkPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogColorSwatches() {
    val theme = LocalTvTheme.current
    val swatches: List<Pair<String, Color>> = listOf(
        "surface/base" to theme.colors.surfaceBase,
        "surface/dock" to theme.colors.surfaceDock,
        "surface/card" to theme.colors.surfaceCard,
        "surface/elevated" to theme.colors.surfaceElevated,
        "surface/inverse-pill" to theme.colors.surfaceInversePill,
        "ink/primary" to theme.colors.inkPrimary,
        "ink/secondary" to theme.colors.inkSecondary,
        "ink/muted" to theme.colors.inkMuted,
        "accent/amber" to theme.colors.accentAmber,
        "accent/corridor" to theme.colors.accentCorridor,
        "accent/record-green" to theme.colors.accentRecordGreen,
        "accent/timer-red" to theme.colors.accentTimerRed,
        "map/fog" to theme.mapFog.fog,
        "map/privacy-zone" to theme.mapFog.privacyZone,
        "map/route-highlight" to theme.mapFog.routeHighlight,
    )

    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd)) {
        Text(
            text = "SEMANTIC PALETTE & MAP TOKENS",
            style = theme.typography.monoLabel.textStyle,
            color = theme.colors.inkMuted,
        )
        Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
            swatches.forEach { (label, swatchColor) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(theme.metrics.radiusMd))
                        .background(theme.colors.surfaceCard)
                        .padding(theme.metrics.spacingMd),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(theme.metrics.spacing3xl)
                            .clip(RoundedCornerShape(theme.metrics.radiusSm))
                            .background(swatchColor)
                            .border(
                                width = theme.elevation.cardSubtle.sunlightBorderWidth,
                                color = theme.colors.borderSubtle,
                                shape = RoundedCornerShape(theme.metrics.radiusSm),
                            ),
                    )
                    Text(
                        text = label,
                        style = theme.typography.bodyMedium.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogTypographySection() {
    val theme = LocalTvTheme.current
    val currentFontScale = LocalDensity.current.fontScale
    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd)) {
        Text(
            text = "TYPOGRAPHY · CYRILLIC + TABULAR-NUMS + HUD CAP",
            style = theme.typography.monoLabel.textStyle,
            color = theme.colors.inkMuted,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(theme.metrics.radiusLg))
                .background(theme.colors.surfaceCard)
                .padding(theme.metrics.spacingLg),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Text(
                text = "150 M · +24 ГЕКСА",
                style = theme.typography.displayHero.resolvedForFontScale(currentFontScale),
                color = theme.colors.inkPrimary,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(theme.metrics.radiusLg))
                    .background(theme.colors.accentAmber)
                    .padding(theme.metrics.spacingMd),
            ) {
                Text(
                    text = "НАПРАВО · НАБЕРЕЖНАЯ",
                    style = theme.typography.displayHudManeuver.resolvedForFontScale(currentFontScale),
                    color = theme.colors.accentAmberInk,
                )
            }
            Text(
                text = "018 H3   14.20 KM   38:04",
                style = theme.typography.monoMetricXl.resolvedForFontScale(currentFontScale),
                color = theme.colors.inkPrimary,
            )
            Text(
                text = "Ботанический квартал и кромка тумана",
                style = theme.typography.headingH1.textStyle,
                color = theme.colors.inkPrimary,
            )
            Text(
                text = "Локальная запись WAL 1 Гц работает в полном авиарежиме без потери точек.",
                style = theme.typography.bodyRegular.textStyle,
                color = theme.colors.inkSecondary,
            )
        }
    }
}

@Composable
private fun CatalogRuDeStressSection() {
    val theme = LocalTvTheme.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.accentAmberTint,
        border = BorderStroke(
            width = theme.elevation.cardSubtle.sunlightBorderWidth,
            color = theme.colors.accentAmberBorder,
        ),
    ) {
        Column(
            modifier = Modifier.padding(theme.metrics.spacingLg),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            Text(
                text = "RU / DE LONG-STRING & 200% FONT SCALE STRESS",
                style = theme.typography.monoCapsule.textStyle,
                color = theme.colors.inkPrimary,
            )
            Text(
                text = "RU: «ОСТАВИТЬ ОБРЕЗКУ СЕГМЕНТА» · «ПРОДОЛЖИТЬ БЕСПЛАТНО» · «ВОССТАНОВИТЬ ПОКУПКИ»",
                style = theme.typography.bodyRegular.textStyle,
                color = theme.colors.inkPrimary,
            )
            Text(
                text = "DE: «AUFZEICHNUNG · OFFLINE» · «PRIVATSPHÄRE-ZONE SCHÜTZEN» · «KOSTENLOS FORTFAHREN»",
                style = theme.typography.bodyRegular.textStyle,
                color = theme.colors.inkPrimary,
            )
        }
    }
}

@Composable
private fun CatalogMetricsSection() {
    val theme = LocalTvTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd)) {
        Text(
            text = "TOUCH TARGETS (44 / 52 / 64 DP) & SAFE AREAS (59 / 34 / 20 DP)",
            style = theme.typography.monoLabel.textStyle,
            color = theme.colors.inkMuted,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(theme.metrics.radiusLg))
                .background(theme.colors.surfaceCard)
                .padding(theme.metrics.spacingLg),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TouchTargetPreview("44", theme.metrics.touchMin, theme.colors.surfaceDock, theme.colors.inkPrimary)
            TouchTargetPreview("52", theme.metrics.touchHudSecondary, theme.colors.surfaceElevated, theme.colors.inkPrimary)
            TouchTargetPreview("64", theme.metrics.touchHudPrimary, theme.colors.accentAmber, theme.colors.accentAmberInk)
        }
    }
}

@Composable
private fun TouchTargetPreview(
    label: String,
    diameter: Dp,
    fill: Color,
    ink: Color,
) {
    val theme = LocalTvTheme.current
    Box(
        modifier = Modifier
            .size(diameter)
            .clip(CircleShape)
            .background(fill)
            .border(
                width = theme.elevation.dock.sunlightBorderWidth,
                color = theme.colors.borderStrong,
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = theme.typography.monoLabel.textStyle,
            color = ink,
        )
    }
}

@Composable
private fun CatalogElevationSection(resolvedRecipe: TvGlassSurfaceRecipe) {
    val theme = LocalTvTheme.current
    TvSurfaceContainer(
        modifier = Modifier.fillMaxWidth(),
        preferredMode = resolvedRecipe.resolvedMode,
        reduceTransparency = resolvedRecipe.requiresOpaqueBacking,
    ) {
        Column(
            modifier = Modifier.padding(theme.metrics.spacingLg),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            Text(
                text = "SURFACE GLASS / MATERIAL / REDUCE TRANSPARENCY",
                style = theme.typography.monoLabel.textStyle,
                color = theme.colors.inkMuted,
            )
            Text(
                text = "Resolved mode: ${resolvedRecipe.resolvedMode.displayName}",
                style = theme.typography.headingH2.textStyle,
                color = theme.colors.inkPrimary,
            )
            Text(
                text = if (resolvedRecipe.requiresOpaqueBacking) {
                    "Opaque surface enforced (Sunlight HUD or Reduce Transparency active)."
                } else {
                    "Translucent surface active with tokenized alpha."
                },
                style = theme.typography.bodyRegular.textStyle,
                color = theme.colors.inkSecondary,
            )
        }
    }
}
