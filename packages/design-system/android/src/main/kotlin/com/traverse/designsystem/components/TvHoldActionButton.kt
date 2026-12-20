package com.traverse.designsystem.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.traverse.designsystem.generated.LocalTvTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

object TvHoldActionMath {
    const val RESTING_BORDER_ALPHA: Float = 0.45f
    const val HOLDING_BORDER_ALPHA: Float = 1.0f
    const val MIN_LABEL_SCALE: Float = 0.85f
    private const val LABEL_SCALE_STEP: Float = 0.95f

    fun borderAlpha(isHolding: Boolean): Float =
        if (isHolding) HOLDING_BORDER_ALPHA else RESTING_BORDER_ALPHA

    fun nextLabelScaleFactor(current: Float, hasOverflow: Boolean): Float {
        if (!hasOverflow || current <= MIN_LABEL_SCALE) return current
        return (current * LABEL_SCALE_STEP).coerceAtLeast(MIN_LABEL_SCALE)
    }

    fun progress(elapsedMillis: Long, durationMillis: Long): Float {
        if (durationMillis <= 0L || elapsedMillis <= 0L) return 0f
        return (elapsedMillis.toFloat() / durationMillis.toFloat()).coerceIn(0f, 1f)
    }

    fun hapticMilestone(previousProgress: Float, currentProgress: Float): TvHapticCue? {
        if (currentProgress <= previousProgress) return null
        val thresholds = TvMotion.holdTickThresholds
        if (thresholds.size >= 3) {
            if (previousProgress < thresholds[2] && currentProgress >= thresholds[2]) {
                return TvHapticCue.Success
            }
            if (previousProgress < thresholds[1] && currentProgress >= thresholds[1]) {
                return TvHapticCue.MediumImpact
            }
            if (previousProgress < thresholds[0] && currentProgress >= thresholds[0]) {
                return TvHapticCue.LightImpact
            }
        }
        return null
    }

    fun discreteProgress(progress: Float): Float {
        val clamped = progress.coerceIn(0f, 1f)
        return when {
            clamped >= 1f -> 1f
            clamped >= (2f / 3f) -> 2f / 3f
            clamped >= (1f / 3f) -> 1f / 3f
            else -> 0f
        }
    }
}

@Composable
fun TvHoldActionButton(
    title: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    holdingTitle: String? = null,
    icon: TvIcon = TvIcon.FinishFlag,
    holdDurationMillis: Int = TvMotion.holdConfirm.durationMillis,
    enabled: Boolean = true,
    reduceMotion: Boolean = false,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val fontScale = LocalDensity.current.fontScale
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnConfirm by rememberUpdatedState(onConfirm)

    var isHolding by remember { mutableStateOf(false) }
    val rawProgress = remember { Animatable(0f) }
    val displayedProgress = if (reduceMotion) {
        TvHoldActionMath.discreteProgress(rawProgress.value)
    } else {
        rawProgress.value
    }

    val pressScale by animateFloatAsState(
        targetValue = if (isHolding && !reduceMotion) 0.98f else 1f,
        animationSpec = TvMotion.resolvedFloatSpec(TvMotion.hudPauseToggle, reduceMotion),
        label = "tvHoldButtonScale",
    )
    val borderAlpha by animateFloatAsState(
        targetValue = TvHoldActionMath.borderAlpha(isHolding),
        animationSpec = TvMotion.resolvedFloatSpec(TvMotion.hudPauseToggle, reduceMotion),
        label = "tvHoldButtonBorderAlpha",
    )

    val safeDurationMs = holdDurationMillis.coerceAtLeast(250)
    val shape = RoundedCornerShape(theme.metrics.radiusLg)
    val baseBg = if (enabled) theme.colors.accentPrimaryTint else theme.colors.surfaceElevated
    val baseInk = if (enabled) theme.colors.inkPrimary else theme.colors.inkMuted
    val borderColor = if (enabled) {
        theme.colors.accentPrimary.copy(alpha = borderAlpha)
    } else {
        theme.colors.borderSubtle
    }
    val borderWidth = sizing.borderMedium
    val labelText = if (isHolding) (holdingTitle ?: title) else title
    var labelScaleFactor by remember(labelText, fontScale) { mutableFloatStateOf(1f) }

    LaunchedEffect(enabled) {
        if (!enabled) {
            isHolding = false
            rawProgress.snapTo(0f)
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .alpha(if (enabled) 1f else 0.65f)
            .semantics {
                role = Role.Button
                contentDescription = title
                if (isHolding) {
                    stateDescription = "${(displayedProgress * 100f).toInt()}%"
                }
                if (enabled) {
                    onLongClick(label = title) {
                        TvHaptics.perform(view, TvHapticCue.Success)
                        latestOnConfirm()
                        true
                    }
                }
            },
        shape = shape,
        color = baseBg,
        border = BorderStroke(borderWidth, borderColor),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchHudPrimary)
                .clip(shape)
                .pointerInput(enabled, safeDurationMs) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(
                        onPress = {
                            isHolding = true
                            val holdJob = scope.launch {
                                var previous = 0f
                                rawProgress.snapTo(0f)
                                try {
                                    rawProgress.animateTo(
                                        targetValue = 1f,
                                        animationSpec = tween(
                                            durationMillis = safeDurationMs,
                                            easing = LinearEasing,
                                        ),
                                    ) {
                                        val cue = TvHoldActionMath.hapticMilestone(previous, value)
                                        if (cue != null) {
                                            TvHaptics.perform(view, cue)
                                        }
                                        previous = value
                                    }
                                    isHolding = false
                                    if (latestEnabled) {
                                        latestOnConfirm()
                                    }
                                    rawProgress.snapTo(0f)
                                } catch (_: CancellationException) {
                                    rawProgress.snapTo(0f)
                                }
                            }
                            try {
                                tryAwaitRelease()
                            } finally {
                                isHolding = false
                                if (holdJob.isActive) {
                                    holdJob.cancel()
                                    scope.launch { rawProgress.snapTo(0f) }
                                }
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithContent {
                        clipRect(right = size.width * displayedProgress) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    .background(theme.colors.accentPrimary),
            )

            HoldButtonLabelRow(
                icon = icon,
                labelText = labelText,
                tint = baseInk,
                scaleFactor = labelScaleFactor,
                onVisualOverflow = {
                    val next = TvHoldActionMath.nextLabelScaleFactor(labelScaleFactor, hasOverflow = true)
                    if (next < labelScaleFactor) {
                        labelScaleFactor = next
                    }
                },
            )

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithContent {
                        clipRect(right = size.width * displayedProgress) {
                            this@drawWithContent.drawContent()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                HoldButtonLabelRow(
                    icon = icon,
                    labelText = labelText,
                    tint = theme.colors.inkOnAccent,
                    scaleFactor = labelScaleFactor,
                )
            }
        }
    }
}

@Composable
private fun HoldButtonLabelRow(
    icon: TvIcon,
    labelText: String,
    tint: Color,
    scaleFactor: Float,
    onVisualOverflow: (() -> Unit)? = null,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val baseStyle = theme.typography.buttonLabel.textStyle
    val resolvedStyle = if (scaleFactor < 1f) {
        baseStyle.copy(
            fontSize = baseStyle.fontSize * scaleFactor,
            lineHeight = baseStyle.lineHeight * scaleFactor,
        )
    } else {
        baseStyle
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = theme.metrics.touchHudPrimary)
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvIconView(icon = icon, size = sizing.iconLg, tint = tint)
        Text(
            text = labelText,
            style = resolvedStyle,
            color = tint,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
            onTextLayout = { result ->
                if (result.hasVisualOverflow) {
                    onVisualOverflow?.invoke()
                }
            },
        )
    }
}
