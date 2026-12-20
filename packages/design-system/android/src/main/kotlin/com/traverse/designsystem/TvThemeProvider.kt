package com.traverse.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvFontFamilies
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.designsystem.generated.TvVisualPreset

enum class TvSurfaceMode(val displayName: String) {
    Glass("Translucent Surface"),
    Material("Tonal Material"),
    OpaqueFallback("Reduce Transparency"),
}

@Immutable
data class TvGlassSurfaceRecipe(
    val resolvedMode: TvSurfaceMode,
    val surfaceAlpha: Float,
    val requiresOpaqueBacking: Boolean,
) {
    companion object {
        private const val TRANSLUCENT_ALPHA = 0.88f
        private const val MATERIAL_ALPHA = 0.94f
        private const val OPAQUE_ALPHA = 1.0f

        fun resolve(
            themeMode: TvThemeMode,
            preferredMode: TvSurfaceMode,
            reduceTransparency: Boolean,
        ): TvGlassSurfaceRecipe {
            if (themeMode.requiresOpaqueSurfaces || reduceTransparency || preferredMode == TvSurfaceMode.OpaqueFallback) {
                return TvGlassSurfaceRecipe(
                    resolvedMode = TvSurfaceMode.OpaqueFallback,
                    surfaceAlpha = OPAQUE_ALPHA,
                    requiresOpaqueBacking = true,
                )
            }
            return when (preferredMode) {
                TvSurfaceMode.Glass -> TvGlassSurfaceRecipe(
                    resolvedMode = TvSurfaceMode.Glass,
                    surfaceAlpha = TRANSLUCENT_ALPHA,
                    requiresOpaqueBacking = false,
                )
                TvSurfaceMode.Material -> TvGlassSurfaceRecipe(
                    resolvedMode = TvSurfaceMode.Material,
                    surfaceAlpha = MATERIAL_ALPHA,
                    requiresOpaqueBacking = false,
                )
                TvSurfaceMode.OpaqueFallback -> TvGlassSurfaceRecipe(
                    resolvedMode = TvSurfaceMode.OpaqueFallback,
                    surfaceAlpha = OPAQUE_ALPHA,
                    requiresOpaqueBacking = true,
                )
            }
        }
    }
}

private fun TvTheme.toMaterialColorScheme(): ColorScheme = if (isDarkAppearance) {
    darkColorScheme(
        primary = colors.accentPrimary,
        onPrimary = colors.inkOnAccent,
        secondary = colors.accentSecondary,
        onSecondary = colors.accentAmberInk,
        background = colors.surfaceBase,
        onBackground = colors.inkPrimary,
        surface = colors.surfaceDock,
        onSurface = colors.inkPrimary,
        surfaceVariant = colors.surfaceCard,
        onSurfaceVariant = colors.inkSecondary,
        outline = colors.borderSubtle,
        error = colors.accentTimerRed,
        onError = colors.inkOnAccent,
    )
} else {
    lightColorScheme(
        primary = colors.accentPrimary,
        onPrimary = colors.inkOnAccent,
        secondary = colors.accentSecondary,
        onSecondary = colors.accentAmberInk,
        background = colors.surfaceBase,
        onBackground = colors.inkPrimary,
        surface = colors.surfaceDock,
        onSurface = colors.inkPrimary,
        surfaceVariant = colors.surfaceCard,
        onSurfaceVariant = colors.inkSecondary,
        outline = colors.borderSubtle,
        error = colors.accentTimerRed,
        onError = colors.inkOnAccent,
    )
}

@Composable
fun TvThemeProvider(
    mode: TvThemeMode = TvThemeMode.AtlasLight,
    fontFamilies: TvFontFamilies = TvFontFamilies.DeviceDefaults,
    content: @Composable () -> Unit,
) {
    val theme = remember(mode, fontFamilies) { TvTheme.resolve(mode, fontFamilies) }
    CompositionLocalProvider(LocalTvTheme provides theme) {
        MaterialTheme(
            colorScheme = theme.toMaterialColorScheme(),
            content = content,
        )
    }
}

@Composable
fun TvThemeProvider(
    preset: TvVisualPreset,
    mode: TvThemeMode = preset.defaultMode,
    fontFamilies: TvFontFamilies = TvFontFamilies.DeviceDefaults,
    content: @Composable () -> Unit,
) {
    val theme = remember(preset, mode, fontFamilies) { TvTheme.resolve(preset, mode, fontFamilies) }
    CompositionLocalProvider(LocalTvTheme provides theme) {
        MaterialTheme(
            colorScheme = theme.toMaterialColorScheme(),
            content = content,
        )
    }
}

@Composable
fun TvSurfaceContainer(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = LocalTvTheme.current.metrics.radiusXl,
    preferredMode: TvSurfaceMode = TvSurfaceMode.Glass,
    reduceTransparency: Boolean = false,
    content: @Composable () -> Unit,
) {
    val theme = LocalTvTheme.current
    val recipe = TvGlassSurfaceRecipe.resolve(
        themeMode = theme.mode,
        preferredMode = preferredMode,
        reduceTransparency = reduceTransparency,
    )
    val borderWidth = if (theme.isOpaqueSurfaceRequired) {
        theme.elevation.dock.sunlightBorderWidth
    } else {
        theme.elevation.cardSubtle.sunlightBorderWidth
    }
    val borderColor = if (theme.isOpaqueSurfaceRequired) {
        theme.colors.borderStrong
    } else {
        theme.colors.borderSubtle
    }
    val shadowElevation = if (theme.isOpaqueSurfaceRequired) {
        0.dp
    } else {
        theme.elevation.dock.elevation
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius),
        color = theme.colors.surfaceDock.copy(alpha = recipe.surfaceAlpha),
        border = BorderStroke(width = borderWidth, color = borderColor),
        shadowElevation = shadowElevation,
        content = content,
    )
}
