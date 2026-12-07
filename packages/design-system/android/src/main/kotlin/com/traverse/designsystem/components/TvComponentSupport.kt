package com.traverse.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvElevationTokens
import com.traverse.designsystem.generated.TvMetricTokens
import com.traverse.designsystem.generated.TvTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class TvIcon {
    ArrowRight,
    Pause,
    Play,
    Lock,
    Voice,
    Plus,
    Hexagon,
    Layers,
    Recenter,
    TurnRight,
    TurnLeft,
    Straight,
    Shield,
    Warning,
    SignalLost,
    Check,
    Info,
    Refresh,
}

@Immutable
internal data class TvComponentSizing(
    val metrics: TvMetricTokens,
    val elevation: TvElevationTokens,
) {
    constructor(theme: TvTheme) : this(theme.metrics, theme.elevation)

    val hairline: Dp get() = elevation.cardSubtle.sunlightBorderWidth
    val borderMedium: Dp get() = (elevation.cardSubtle.sunlightBorderWidth + elevation.dock.sunlightBorderWidth) / 2f
    val borderStrong: Dp get() = elevation.dock.sunlightBorderWidth

    val buttonPrimaryHeight: Dp get() = metrics.touchHudSecondary + borderStrong
    val buttonSecondaryHeight: Dp get() = metrics.touchMin + metrics.spacingXs
    val floatingButtonSize: Dp get() = metrics.touchMin + metrics.spacingXs
    val actionBadgeSize: Dp get() = metrics.spacing3xl + metrics.spacingXs
    val actionBadgeRadius: Dp get() = metrics.radiusSm + borderStrong
    val cardMediumRadius: Dp get() = metrics.radiusMd + borderStrong
    val cardLargeRadius: Dp get() = metrics.radiusLg + borderStrong
    val maneuverRadius: Dp get() = metrics.radiusLg + metrics.spacingXs

    val spacingCompact: Dp get() = metrics.spacingXs + borderStrong
    val spacingMediumPlus: Dp get() = metrics.spacingMd + borderStrong
    val spacingTight: Dp get() = borderStrong

    val iconSm: Dp get() = metrics.spacingMd + borderStrong
    val iconMd: Dp get() = metrics.spacingLg + borderStrong
    val iconLg: Dp get() = metrics.spacingXl
    val iconXl: Dp get() = metrics.spacing2xl
    val iconHud: Dp get() = metrics.spacing2xl + metrics.spacingXs

    val maneuverIconBox: Dp get() = metrics.touchHudSecondary + metrics.spacingXs
    val alertIconBox: Dp get() = metrics.spacing3xl + metrics.spacingSm
    val mediaSlotSize: Dp get() = metrics.touchHudPrimary + metrics.spacingXs + borderStrong
    val progressHeight: Dp get() = metrics.spacingXs + borderStrong
    val grabHandleWidth: Dp get() = metrics.spacing3xl + metrics.spacingSm
    val grabHandleHeight: Dp get() = metrics.spacingXs
    val statusDotSize: Dp get() = metrics.spacingSm + hairline
    val radioSize: Dp get() = metrics.spacingLg + borderStrong
    val radioInnerDot: Dp get() = metrics.spacingXs + borderStrong
    val inversePillHeight: Dp get() = metrics.safeAreaBottom
    val scrubberThumbSize: Dp get() = metrics.spacingLg + borderStrong
    val scrubberTickSize: Dp get() = borderStrong + hairline / 2f
    val skeletonRadius: Dp get() = metrics.spacingXs + borderStrong
    val skeletonLineSm: Dp get() = metrics.spacingSm + borderStrong
    val skeletonLineMd: Dp get() = metrics.spacingMd
    val skeletonLineLg: Dp get() = metrics.spacingXl
}

internal const val TV_ACCESSIBILITY_FONT_SCALE_THRESHOLD: Float = 1.6f

@Composable
fun TvIconView(
    icon: TvIcon,
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val strokeDp = TvComponentSizing(theme).borderStrong

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(
            width = strokeDp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )

        when (icon) {
            TvIcon.ArrowRight -> {
                drawLine(tint, Offset(w * 0.22f, h * 0.50f), Offset(w * 0.78f, h * 0.50f), stroke.width, StrokeCap.Round)
                val head = Path().apply {
                    moveTo(w * 0.54f, h * 0.26f)
                    lineTo(w * 0.78f, h * 0.50f)
                    lineTo(w * 0.54f, h * 0.74f)
                }
                drawPath(head, tint, style = stroke)
            }

            TvIcon.Pause -> {
                val barW = w * 0.16f
                val barH = h * 0.58f
                val topY = h * 0.21f
                val r = CornerRadius(barW * 0.4f, barW * 0.4f)
                drawRoundRect(tint, Offset(w * 0.26f, topY), Size(barW, barH), r)
                drawRoundRect(tint, Offset(w * 0.58f, topY), Size(barW, barH), r)
            }

            TvIcon.Play -> {
                val tri = Path().apply {
                    moveTo(w * 0.30f, h * 0.20f)
                    lineTo(w * 0.78f, h * 0.50f)
                    lineTo(w * 0.30f, h * 0.80f)
                    close()
                }
                drawPath(tri, tint)
            }

            TvIcon.Lock -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.24f, h * 0.46f),
                    size = Size(w * 0.52f, h * 0.38f),
                    cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                    style = stroke,
                )
                drawArc(
                    color = tint,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.34f, h * 0.18f),
                    size = Size(w * 0.32f, h * 0.32f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.34f, h * 0.34f), Offset(w * 0.34f, h * 0.46f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.66f, h * 0.34f), Offset(w * 0.66f, h * 0.46f), stroke.width, StrokeCap.Round)
            }

            TvIcon.Voice -> {
                val speaker = Path().apply {
                    moveTo(w * 0.18f, h * 0.40f)
                    lineTo(w * 0.34f, h * 0.40f)
                    lineTo(w * 0.52f, h * 0.24f)
                    lineTo(w * 0.52f, h * 0.76f)
                    lineTo(w * 0.34f, h * 0.60f)
                    lineTo(w * 0.18f, h * 0.60f)
                    close()
                }
                drawPath(speaker, tint, style = stroke)
                drawArc(
                    color = tint,
                    startAngle = -45f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.38f, h * 0.34f),
                    size = Size(w * 0.32f, h * 0.32f),
                    style = stroke,
                )
                drawArc(
                    color = tint,
                    startAngle = -45f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.26f, h * 0.22f),
                    size = Size(w * 0.56f, h * 0.56f),
                    style = stroke,
                )
            }

            TvIcon.Plus -> {
                drawLine(tint, Offset(w * 0.50f, h * 0.22f), Offset(w * 0.50f, h * 0.78f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.22f, h * 0.50f), Offset(w * 0.78f, h * 0.50f), stroke.width, StrokeCap.Round)
            }

            TvIcon.Hexagon -> {
                val hex = Path().apply {
                    for (idx in 0 until 6) {
                        val angle = (idx * 60.0 - 90.0) * PI / 180.0
                        val px = (w * 0.50 + w * 0.38 * cos(angle)).toFloat()
                        val py = (h * 0.50 + h * 0.38 * sin(angle)).toFloat()
                        if (idx == 0) moveTo(px, py) else lineTo(px, py)
                    }
                    close()
                }
                drawPath(hex, tint, style = stroke)
            }

            TvIcon.Layers -> {
                val top = Path().apply {
                    moveTo(w * 0.50f, h * 0.18f)
                    lineTo(w * 0.84f, h * 0.36f)
                    lineTo(w * 0.50f, h * 0.54f)
                    lineTo(w * 0.16f, h * 0.36f)
                    close()
                }
                val mid = Path().apply {
                    moveTo(w * 0.16f, h * 0.54f)
                    lineTo(w * 0.50f, h * 0.72f)
                    lineTo(w * 0.84f, h * 0.54f)
                }
                val bot = Path().apply {
                    moveTo(w * 0.16f, h * 0.70f)
                    lineTo(w * 0.50f, h * 0.86f)
                    lineTo(w * 0.84f, h * 0.70f)
                }
                drawPath(top, tint, style = stroke)
                drawPath(mid, tint, style = stroke)
                drawPath(bot, tint, style = stroke)
            }

            TvIcon.Recenter, TvIcon.SignalLost -> {
                drawCircle(tint, radius = w * 0.24f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.12f), Offset(w * 0.50f, h * 0.26f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.74f), Offset(w * 0.50f, h * 0.88f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.12f, h * 0.50f), Offset(w * 0.26f, h * 0.50f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.74f, h * 0.50f), Offset(w * 0.88f, h * 0.50f), stroke.width, StrokeCap.Round)
                if (icon == TvIcon.SignalLost) {
                    drawLine(tint, Offset(w * 0.20f, h * 0.20f), Offset(w * 0.80f, h * 0.80f), stroke.width, StrokeCap.Round)
                } else {
                    drawCircle(tint, radius = w * 0.06f, center = Offset(w * 0.50f, h * 0.50f))
                }
            }

            TvIcon.TurnRight -> {
                val path = Path().apply {
                    moveTo(w * 0.30f, h * 0.80f)
                    lineTo(w * 0.30f, h * 0.42f)
                    quadraticTo(w * 0.30f, h * 0.28f, w * 0.44f, h * 0.28f)
                    lineTo(w * 0.76f, h * 0.28f)
                }
                val head = Path().apply {
                    moveTo(w * 0.58f, h * 0.14f)
                    lineTo(w * 0.76f, h * 0.28f)
                    lineTo(w * 0.58f, h * 0.42f)
                }
                drawPath(path, tint, style = stroke)
                drawPath(head, tint, style = stroke)
            }

            TvIcon.TurnLeft -> {
                val path = Path().apply {
                    moveTo(w * 0.70f, h * 0.80f)
                    lineTo(w * 0.70f, h * 0.42f)
                    quadraticTo(w * 0.70f, h * 0.28f, w * 0.56f, h * 0.28f)
                    lineTo(w * 0.24f, h * 0.28f)
                }
                val head = Path().apply {
                    moveTo(w * 0.42f, h * 0.14f)
                    lineTo(w * 0.24f, h * 0.28f)
                    lineTo(w * 0.42f, h * 0.42f)
                }
                drawPath(path, tint, style = stroke)
                drawPath(head, tint, style = stroke)
            }

            TvIcon.Straight -> {
                drawLine(tint, Offset(w * 0.50f, h * 0.82f), Offset(w * 0.50f, h * 0.20f), stroke.width, StrokeCap.Round)
                val head = Path().apply {
                    moveTo(w * 0.30f, h * 0.38f)
                    lineTo(w * 0.50f, h * 0.20f)
                    lineTo(w * 0.70f, h * 0.38f)
                }
                drawPath(head, tint, style = stroke)
            }

            TvIcon.Shield -> {
                val shield = Path().apply {
                    moveTo(w * 0.50f, h * 0.14f)
                    lineTo(w * 0.80f, h * 0.26f)
                    lineTo(w * 0.80f, h * 0.52f)
                    quadraticTo(w * 0.78f, h * 0.76f, w * 0.50f, h * 0.86f)
                    quadraticTo(w * 0.22f, h * 0.76f, w * 0.20f, h * 0.52f)
                    lineTo(w * 0.20f, h * 0.26f)
                    close()
                }
                drawPath(shield, tint, style = stroke)
            }

            TvIcon.Warning -> {
                val tri = Path().apply {
                    moveTo(w * 0.50f, h * 0.16f)
                    lineTo(w * 0.86f, h * 0.82f)
                    lineTo(w * 0.14f, h * 0.82f)
                    close()
                }
                drawPath(tri, tint, style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.40f), Offset(w * 0.50f, h * 0.58f), stroke.width, StrokeCap.Round)
                drawCircle(tint, radius = w * 0.05f, center = Offset(w * 0.50f, h * 0.72f))
            }

            TvIcon.Check -> {
                val path = Path().apply {
                    moveTo(w * 0.20f, h * 0.52f)
                    lineTo(w * 0.42f, h * 0.74f)
                    lineTo(w * 0.80f, h * 0.28f)
                }
                drawPath(path, tint, style = stroke)
            }

            TvIcon.Info -> {
                drawCircle(tint, radius = w * 0.34f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.46f), Offset(w * 0.50f, h * 0.68f), stroke.width, StrokeCap.Round)
                drawCircle(tint, radius = w * 0.05f, center = Offset(w * 0.50f, h * 0.35f))
            }

            TvIcon.Refresh -> {
                drawArc(
                    color = tint,
                    startAngle = -60f,
                    sweepAngle = 300f,
                    useCenter = false,
                    topLeft = Offset(w * 0.20f, h * 0.20f),
                    size = Size(w * 0.60f, h * 0.60f),
                    style = stroke,
                )
                val head = Path().apply {
                    moveTo(w * 0.66f, h * 0.16f)
                    lineTo(w * 0.78f, h * 0.30f)
                    lineTo(w * 0.60f, h * 0.34f)
                }
                drawPath(head, tint, style = stroke)
            }
        }
    }
}

@Composable
internal fun TvActionPairLayout(
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val isLargeFont = LocalDensity.current.fontScale >= TV_ACCESSIBILITY_FONT_SCALE_THRESHOLD

    if (isLargeFont) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            first(Modifier.fillMaxWidth())
            second(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            Box(modifier = Modifier.weight(1f)) { first(Modifier.fillMaxWidth()) }
            Box(modifier = Modifier.weight(1f)) { second(Modifier.fillMaxWidth()) }
        }
    }
}
