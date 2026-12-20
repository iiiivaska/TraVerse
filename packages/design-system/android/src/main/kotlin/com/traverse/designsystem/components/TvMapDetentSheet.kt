package com.traverse.designsystem.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.traverse.designsystem.TvGlassSurfaceRecipe
import com.traverse.designsystem.TvSurfaceMode
import com.traverse.designsystem.generated.LocalTvTheme
import kotlin.math.abs

enum class TvSheetDetent(val heightFraction: Float) {
    Peek(0.16f),
    Half(0.46f),
    Full(0.86f),
    ;

    val nextExpanded: TvSheetDetent
        get() = when (this) {
            Peek -> Half
            Half, Full -> Full
        }

    val nextCollapsed: TvSheetDetent
        get() = when (this) {
            Full -> Half
            Half, Peek -> Peek
        }
}

object TvMapDetentMetrics {
    const val FLING_VELOCITY_THRESHOLD_DP_PER_SEC: Float = 420f

    fun heightDp(
        detent: TvSheetDetent,
        containerHeightDp: Float,
        peekMinHeightDp: Float,
    ): Float {
        val safeContainer = maxOf(containerHeightDp, peekMinHeightDp)
        val fullHeight = maxOf(safeContainer * TvSheetDetent.Full.heightFraction, peekMinHeightDp)
        val halfHeight = (safeContainer * TvSheetDetent.Half.heightFraction).coerceIn(peekMinHeightDp, fullHeight)
        val peekHeight = (safeContainer * TvSheetDetent.Peek.heightFraction).coerceIn(peekMinHeightDp, halfHeight)
        return when (detent) {
            TvSheetDetent.Peek -> peekHeight
            TvSheetDetent.Half -> halfHeight
            TvSheetDetent.Full -> fullHeight
        }
    }

    fun bottomMapPaddingDp(
        detent: TvSheetDetent,
        containerHeightDp: Float,
        peekMinHeightDp: Float,
    ): Float {
        val effective = if (detent == TvSheetDetent.Full) TvSheetDetent.Half else detent
        return heightDp(effective, containerHeightDp, peekMinHeightDp)
    }

    fun resolveNextDetent(
        current: TvSheetDetent,
        dragTranslationDp: Float,
        velocityDpPerSec: Float,
        containerHeightDp: Float,
        peekMinHeightDp: Float,
    ): TvSheetDetent {
        if (velocityDpPerSec <= -FLING_VELOCITY_THRESHOLD_DP_PER_SEC) {
            return current.nextExpanded
        }
        if (velocityDpPerSec >= FLING_VELOCITY_THRESHOLD_DP_PER_SEC) {
            return current.nextCollapsed
        }
        val currentHeight = heightDp(current, containerHeightDp, peekMinHeightDp)
        val projected = currentHeight - dragTranslationDp
        return TvSheetDetent.entries.minByOrNull { candidate ->
            abs(heightDp(candidate, containerHeightDp, peekMinHeightDp) - projected)
        } ?: current
    }
}

@Composable
fun TvMapDetentSheet(
    detent: TvSheetDetent,
    onDetentChange: (TvSheetDetent) -> Unit,
    containerHeight: Dp,
    modifier: Modifier = Modifier,
    preferredMode: TvSurfaceMode = TvSurfaceMode.Glass,
    reduceMotion: Boolean = false,
    reduceTransparency: Boolean = false,
    onMapBottomPaddingChange: ((Dp) -> Unit)? = null,
    content: @Composable ColumnScope.(TvSheetDetent) -> Unit,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val density = LocalDensity.current
    val view = LocalView.current
    val latestDetent by rememberUpdatedState(detent)
    val latestOnDetentChange by rememberUpdatedState(onDetentChange)

    val recipe = TvGlassSurfaceRecipe.resolve(
        themeMode = theme.mode,
        preferredMode = preferredMode,
        reduceTransparency = reduceTransparency,
    )
    val isOpaque = recipe.requiresOpaqueBacking

    val peekMinDp = sizing.sheetPeekMinHeight.value
    val containerDp = maxOf(containerHeight.value, peekMinDp)
    val minHeightDp = TvMapDetentMetrics.heightDp(TvSheetDetent.Peek, containerDp, peekMinDp)
    val maxHeightDp = TvMapDetentMetrics.heightDp(TvSheetDetent.Full, containerDp, peekMinDp)
    val targetHeightDp = TvMapDetentMetrics.heightDp(detent, containerDp, peekMinDp)

    var dragTranslationDp by remember { mutableFloatStateOf(0f) }
    var lastDragDeltaDp by remember { mutableFloatStateOf(0f) }

    val animatedHeight by animateDpAsState(
        targetValue = (targetHeightDp - dragTranslationDp).coerceIn(minHeightDp, maxHeightDp).dp,
        animationSpec = TvMotion.resolvedDpSpec(TvMotion.sheetDetent, reduceMotion),
        label = "tvMapDetentSheetHeight",
    )

    LaunchedEffect(detent, containerDp, peekMinDp) {
        val paddingDp = TvMapDetentMetrics.bottomMapPaddingDp(detent, containerDp, peekMinDp)
        onMapBottomPaddingChange?.invoke(paddingDp.dp)
    }

    val shape = RoundedCornerShape(
        topStart = sizing.sheetCornerRadius,
        topEnd = sizing.sheetCornerRadius,
        bottomStart = 0.dp,
        bottomEnd = 0.dp,
    )
    val bgColor = if (isOpaque) theme.colors.surfaceHudBase else theme.colors.surfaceGlass
    val borderColor = if (isOpaque) theme.colors.borderStrong else theme.colors.surfaceGlassStroke
    val borderWidth = if (isOpaque) theme.elevation.dock.sunlightBorderWidth else sizing.hairline

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(animatedHeight)
            .pointerInput(containerDp, peekMinDp) {
                detectVerticalDragGestures(
                    onDragStart = {
                        dragTranslationDp = 0f
                        lastDragDeltaDp = 0f
                    },
                    onVerticalDrag = { change, dragAmountPx ->
                        change.consume()
                        val deltaDp = with(density) { dragAmountPx.toDp().value }
                        dragTranslationDp += deltaDp
                        lastDragDeltaDp = deltaDp
                    },
                    onDragEnd = {
                        val approxVelocityDp = lastDragDeltaDp * 60f
                        val next = TvMapDetentMetrics.resolveNextDetent(
                            current = latestDetent,
                            dragTranslationDp = dragTranslationDp,
                            velocityDpPerSec = approxVelocityDp,
                            containerHeightDp = containerDp,
                            peekMinHeightDp = peekMinDp,
                        )
                        if (next != latestDetent) {
                            TvHaptics.perform(view, TvHapticCue.LightImpact)
                            latestOnDetentChange(next)
                        }
                        dragTranslationDp = 0f
                        lastDragDeltaDp = 0f
                    },
                    onDragCancel = {
                        dragTranslationDp = 0f
                        lastDragDeltaDp = 0f
                    },
                )
            },
        shape = shape,
        color = bgColor,
        border = BorderStroke(width = borderWidth, color = borderColor),
        shadowElevation = if (isOpaque) 0.dp else theme.elevation.dock.elevation,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = theme.metrics.spacingLg,
                    end = theme.metrics.spacingLg,
                    top = theme.metrics.spacingSm,
                    bottom = theme.metrics.spacingLg,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Box(
                modifier = Modifier
                    .size(width = sizing.grabHandleWidth, height = sizing.grabHandleHeight)
                    .clip(RoundedCornerShape(theme.metrics.radiusPill))
                    .background(theme.colors.inkPrimary.copy(alpha = 0.20f)),
            )
            content(detent)
        }
    }
}
