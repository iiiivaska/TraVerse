package com.traverse.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.traverse.designsystem.components.TvOverlayBadge
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal val TvTheme.hairlineBorder: Dp
    get() = elevation.cardSubtle.sunlightBorderWidth

internal val TvTheme.strongBorder: Dp
    get() = elevation.dock.sunlightBorderWidth

internal val TvTheme.accessibleButtonMinHeight: Dp
    get() = metrics.touchMin + metrics.spacingXs

enum class AtlasBackdropStyle {
    STANDARD_QUEST,
    COLD_START_FOG,
    RELIEF_HILLSHADE,
    SUNLIGHT_NAVIGATION,
    GPS_LOST_TUNNEL,
    QUARANTINE_TAIL,
    PRIVACY_ZONE_EDIT,
    SHARE_POSTCARD,
}

@Composable
fun AtlasMapBackdrop(
    style: AtlasBackdropStyle,
    modifier: Modifier = Modifier,
    privacyRadiusFraction: Float = 0.0f,
    privacyCenter: com.traverse.domain.model.GeoCoordinate? = null,
    privacyRadiusMeters: Double = 0.0,
    overlayLabel: String? = null,
) {
    val host = LocalMapHost.current
    val theme = LocalTvTheme.current
    val downloadState = host?.downloadState?.collectAsStateWithLifecycle()?.value
    val installedPackDir = remember(host, downloadState) {
        if (host != null && downloadState != null) {
            host.resolveInstalledPackDir(downloadState)
        } else {
            null
        }
    }
    val isLiveMapLibreActive = host != null &&
        style != AtlasBackdropStyle.SHARE_POSTCARD &&
        installedPackDir != null

    Box(modifier.fillMaxSize()) {
        if (isLiveMapLibreActive && installedPackDir != null) {
            TraVerseLiveMapLibreHost(
                host = host!!,
                installedPackDir = installedPackDir,
                backdrop = style,
                privacyCenter = privacyCenter,
                privacyRadiusMeters = privacyRadiusMeters,
            )
        } else {
            IllustratedMapBackdrop(style, privacyRadiusFraction)
        }
        if (overlayLabel != null) {
            TvOverlayBadge(
                leadingText = overlayLabel,
                trailingText = if (isLiveMapLibreActive) null else OSM_ATTRIBUTION,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            )
        } else if (!isLiveMapLibreActive && style != AtlasBackdropStyle.SHARE_POSTCARD) {
            Text(
                text = OSM_ATTRIBUTION,
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkPrimary,
                modifier = Modifier.align(Alignment.BottomEnd)
                    .background(theme.colors.surfaceCard)
                    .padding(horizontal = theme.metrics.spacingXs),
            )
        }
    }
}

internal const val OSM_ATTRIBUTION = "© OpenStreetMap contributors"

@Composable
private fun IllustratedMapBackdrop(style: AtlasBackdropStyle, privacyRadiusFraction: Float) {
    val theme = LocalTvTheme.current
    val isDark = theme.mode == TvThemeMode.AtlasDark
    val isSunlight = theme.isOpaqueSurfaceRequired

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.colors.surfaceElevated)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val hairlinePx = theme.hairlineBorder.toPx()
                val strongPx = theme.strongBorder.toPx()
                val spacingSmPx = theme.metrics.spacingSm.toPx()
                val spacingXsPx = theme.metrics.spacingXs.toPx()

                val baseTop = when (style) {
                    AtlasBackdropStyle.RELIEF_HILLSHADE -> theme.colors.accentRecordGreenTint
                    else -> if (isDark) theme.colors.surfaceBase else theme.colors.surfaceElevated
                }
                val baseBottom = when (style) {
                    AtlasBackdropStyle.RELIEF_HILLSHADE -> theme.colors.surfaceCard
                    else -> if (isDark) theme.colors.surfaceCard else theme.colors.surfaceBase
                }
                val bgBrush = Brush.verticalGradient(listOf(baseTop, baseBottom))

                val blockColor = if (isDark) theme.colors.surfaceElevated else theme.colors.surfaceDock
                val blockSideColor = if (isDark) theme.colors.surfaceDock else theme.colors.borderSubtle
                val gridLineColor = theme.colors.borderSubtle.copy(alpha = if (isDark) 0.45f else 0.72f)
                val fogOverlayColor = theme.mapFog.fog
                val corridorColor = theme.mapFog.corridorStroke
                val routeColor = theme.mapFog.routeHighlight
                val dangerColor = theme.colors.accentTimerRed
                val privacyFill = theme.mapFog.privacyZone
                val privacyStrokeColor = theme.colors.borderFocus
                val inversePill = theme.colors.surfaceInversePill
                val inverseInk = theme.colors.inkInverse

                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(spacingSmPx * 1.4f, spacingSmPx), 0f)
                val hexOutlineStroke = Stroke(width = hairlinePx, cap = StrokeCap.Round, join = StrokeJoin.Round)

                val exploredPath = Path().apply {
                    moveTo(w * 0.50f, h * 0.96f)
                    lineTo(w * 0.50f, h * 0.68f)
                }
                val questPath = Path().apply {
                    moveTo(w * 0.50f, h * 0.68f)
                    cubicTo(w * 0.50f, h * 0.54f, w * 0.62f, h * 0.50f, w * 0.65f, h * 0.39f)
                }
                val quarantineCleanPath = Path().apply {
                    moveTo(w * 0.18f, h * 0.80f)
                    cubicTo(w * 0.34f, h * 0.72f, w * 0.46f, h * 0.54f, w * 0.62f, h * 0.46f)
                }
                val quarantineTailPath = Path().apply {
                    moveTo(w * 0.62f, h * 0.46f)
                    lineTo(w * 0.84f, h * 0.28f)
                }
                val postcardTrackPath = Path().apply {
                    moveTo(w * 0.38f, h * 0.64f)
                    cubicTo(w * 0.52f, h * 0.48f, w * 0.64f, h * 0.36f, w * 0.78f, h * 0.22f)
                }

                onDrawBehind {
                    drawRect(brush = bgBrush)

                    // Subtle isometric city blocks / terrain contours for tactile cartographic depth
                    if (style == AtlasBackdropStyle.RELIEF_HILLSHADE) {
                        val contourStroke = Stroke(width = strongPx, cap = StrokeCap.Round)
                        for (ring in 1..6) {
                            val fraction = ring / 6f
                            val contour = Path().apply {
                                moveTo(0f, h * (0.20f + fraction * 0.70f))
                                cubicTo(
                                    w * 0.28f,
                                    h * (0.06f + fraction * 0.62f),
                                    w * 0.64f,
                                    h * (0.34f + fraction * 0.56f),
                                    w,
                                    h * (0.14f + fraction * 0.66f),
                                )
                            }
                            drawPath(
                                path = contour,
                                color = theme.colors.accentRecordGreen.copy(alpha = 0.14f + fraction * 0.08f),
                                style = contourStroke,
                            )
                        }
                    } else {
                        val cols = 6
                        val rows = 7
                        val cellW = w / cols
                        val cellH = h / rows
                        for (r in 0 until rows) {
                            for (c in 0 until cols) {
                                val skew = if (r % 2 == 0) cellW * 0.12f else -cellW * 0.08f
                                val left = c * cellW + spacingXsPx + skew
                                val top = r * cellH + spacingXsPx
                                val bw = (cellW - spacingSmPx * 1.4f).coerceAtLeast(spacingSmPx)
                                val bh = (cellH - spacingSmPx * 1.4f).coerceAtLeast(spacingSmPx)
                                drawRoundRect(
                                    color = blockSideColor.copy(alpha = if (isDark) 0.55f else 0.45f),
                                    topLeft = Offset(left + spacingXsPx, top + spacingXsPx),
                                    size = Size(bw, bh),
                                    cornerRadius = CornerRadius(spacingXsPx, spacingXsPx),
                                )
                                drawRoundRect(
                                    color = blockColor.copy(alpha = if (isDark) 0.82f else 0.90f),
                                    topLeft = Offset(left, top),
                                    size = Size(bw, bh),
                                    cornerRadius = CornerRadius(spacingXsPx, spacingXsPx),
                                )
                            }
                        }
                        for (i in 1 until cols) {
                            drawLine(gridLineColor, Offset(i * cellW, 0f), Offset(i * cellW, h), strokeWidth = hairlinePx)
                        }
                        for (j in 1 until rows) {
                            drawLine(gridLineColor, Offset(0f, j * cellH), Offset(w, j * cellH), strokeWidth = hairlinePx)
                        }
                    }

                    // H3 Res 10 Hex grid hints in explored corridor
                    val hexRadius = spacingSmPx * 2.2f
                    val hexCenters = listOf(
                        Offset(w * 0.50f, h * 0.74f),
                        Offset(w * 0.50f, h * 0.60f),
                        Offset(w * 0.58f, h * 0.46f),
                    )
                    if (style != AtlasBackdropStyle.COLD_START_FOG) {
                        for (center in hexCenters) {
                            val hex = Path().apply {
                                for (k in 0 until 6) {
                                    val angle = (k * 60.0 - 30.0) * PI / 180.0
                                    val px = (center.x + hexRadius * cos(angle)).toFloat()
                                    val py = (center.y + hexRadius * sin(angle)).toFloat()
                                    if (k == 0) moveTo(px, py) else lineTo(px, py)
                                }
                                close()
                            }
                            drawPath(hex, corridorColor.copy(alpha = 0.14f))
                            drawPath(hex, corridorColor.copy(alpha = 0.42f), style = hexOutlineStroke)
                        }
                    }

                    // Fog of War overlay (single GPU-equivalent veil matching ADR-002 alpha tokens)
                    when (style) {
                        AtlasBackdropStyle.COLD_START_FOG -> {
                            drawRect(color = fogOverlayColor)
                            val sparkCenter = Offset(w * 0.50f, h * 0.52f)
                            val outerR = w * 0.16f
                            drawCircle(color = corridorColor.copy(alpha = 0.18f), radius = outerR, center = sparkCenter)
                            drawCircle(
                                color = corridorColor,
                                radius = outerR,
                                center = sparkCenter,
                                style = Stroke(width = strongPx, pathEffect = dashEffect),
                            )
                            drawCircle(color = inversePill, radius = spacingSmPx * 2.2f, center = sparkCenter)
                            drawCircle(color = theme.colors.accentAmber, radius = spacingSmPx * 1.1f, center = sparkCenter)
                        }

                        AtlasBackdropStyle.PRIVACY_ZONE_EDIT -> {
                            drawRect(color = fogOverlayColor.copy(alpha = fogOverlayColor.alpha * 0.35f))
                            val center = Offset(w * 0.50f, h * 0.52f)
                            val minR = w * 0.19f
                            val maxR = w * 0.34f
                            val circleR = minR + (maxR - minR) * privacyRadiusFraction.coerceIn(0f, 1f)
                            drawCircle(color = privacyFill, radius = circleR, center = center)
                            drawCircle(
                                color = privacyStrokeColor,
                                radius = circleR,
                                center = center,
                                style = Stroke(width = strongPx, pathEffect = dashEffect),
                            )
                            // Persisted jitter offset indicator (never exact home center)
                            val jitterDot = Offset(center.x - circleR * 0.24f, center.y + circleR * 0.18f)
                            drawCircle(color = inverseInk, radius = spacingSmPx * 1.6f, center = jitterDot)
                            drawCircle(color = inversePill, radius = spacingSmPx * 1.1f, center = jitterDot)
                        }

                        AtlasBackdropStyle.QUARANTINE_TAIL -> {
                            drawRect(color = fogOverlayColor.copy(alpha = fogOverlayColor.alpha * 0.30f))
                            drawPath(
                                path = quarantineCleanPath,
                                color = inverseInk,
                                style = Stroke(width = strongPx * 4.2f, cap = StrokeCap.Round),
                            )
                            drawPath(
                                path = quarantineCleanPath,
                                color = corridorColor,
                                style = Stroke(width = strongPx * 2.6f, cap = StrokeCap.Round),
                            )
                            drawPath(
                                path = quarantineTailPath,
                                color = dangerColor,
                                style = Stroke(width = strongPx * 2.8f, cap = StrokeCap.Round, pathEffect = dashEffect),
                            )
                            val splitNode = Offset(w * 0.62f, h * 0.46f)
                            drawCircle(color = inverseInk, radius = spacingSmPx * 1.5f, center = splitNode)
                            drawCircle(color = dangerColor, radius = spacingSmPx * 1.0f, center = splitNode)
                        }

                        AtlasBackdropStyle.GPS_LOST_TUNNEL -> {
                            drawRect(color = fogOverlayColor.copy(alpha = fogOverlayColor.alpha * 0.40f))
                            drawLine(
                                color = inversePill,
                                start = Offset(w * 0.50f, h * 0.94f),
                                end = Offset(w * 0.50f, h * 0.58f),
                                strokeWidth = strongPx * 3.0f,
                                cap = StrokeCap.Round,
                            )
                            drawLine(
                                color = dangerColor,
                                start = Offset(w * 0.50f, h * 0.58f),
                                end = Offset(w * 0.50f, h * 0.28f),
                                strokeWidth = strongPx * 2.5f,
                                cap = StrokeCap.Round,
                                pathEffect = dashEffect,
                            )
                            val lostPin = Offset(w * 0.50f, h * 0.58f)
                            drawCircle(color = inverseInk, radius = spacingSmPx * 2.2f, center = lostPin)
                            drawCircle(color = dangerColor, radius = spacingSmPx * 1.5f, center = lostPin)
                        }

                        AtlasBackdropStyle.SHARE_POSTCARD -> {
                            drawRect(color = fogOverlayColor.copy(alpha = fogOverlayColor.alpha * 0.50f))
                            val pzCenter = Offset(w * 0.30f, h * 0.68f)
                            val pzRadius = w * 0.19f
                            drawCircle(color = privacyFill, radius = pzRadius, center = pzCenter)
                            drawCircle(
                                color = privacyStrokeColor,
                                radius = pzRadius,
                                center = pzCenter,
                                style = Stroke(width = strongPx, pathEffect = dashEffect),
                            )
                            drawPath(
                                path = postcardTrackPath,
                                color = inverseInk,
                                style = Stroke(width = strongPx * 3.6f, cap = StrokeCap.Round),
                            )
                            drawPath(
                                path = postcardTrackPath,
                                color = corridorColor,
                                style = Stroke(width = strongPx * 2.2f, cap = StrokeCap.Round),
                            )
                            val endPin = Offset(w * 0.78f, h * 0.22f)
                            drawCircle(color = inverseInk, radius = spacingSmPx * 1.3f, center = endPin)
                            drawCircle(color = theme.colors.accentAmber, radius = spacingSmPx * 0.9f, center = endPin)
                        }

                        AtlasBackdropStyle.STANDARD_QUEST,
                        AtlasBackdropStyle.RELIEF_HILLSHADE,
                        AtlasBackdropStyle.SUNLIGHT_NAVIGATION,
                        -> {
                            // Translucent Fog of War along outer flanks, cleared corridor along track
                            drawRect(
                                color = fogOverlayColor.copy(alpha = fogOverlayColor.alpha * 0.32f),
                                topLeft = Offset.Zero,
                                size = Size(w * 0.30f, h),
                            )
                            drawRect(
                                color = fogOverlayColor.copy(alpha = fogOverlayColor.alpha * 0.32f),
                                topLeft = Offset(w * 0.74f, 0f),
                                size = Size(w * 0.26f, h),
                            )
                            val activeTrackColor = if (isSunlight) inversePill else corridorColor
                            val activeRouteColor = if (isSunlight) inversePill else routeColor

                            drawPath(
                                path = exploredPath,
                                color = inverseInk,
                                style = Stroke(width = strongPx * 4.2f, cap = StrokeCap.Round),
                            )
                            drawPath(
                                path = exploredPath,
                                color = activeTrackColor,
                                style = Stroke(width = strongPx * 2.6f, cap = StrokeCap.Round),
                            )
                            drawPath(
                                path = questPath,
                                color = inverseInk,
                                style = Stroke(width = strongPx * 3.6f, cap = StrokeCap.Round),
                            )
                            drawPath(
                                path = questPath,
                                color = activeRouteColor,
                                style = Stroke(width = strongPx * 2.2f, cap = StrokeCap.Round, pathEffect = dashEffect),
                            )

                            // Rider arrow puck
                            val puck = Offset(w * 0.50f, h * 0.68f)
                            drawCircle(color = inverseInk, radius = spacingSmPx * 2.2f, center = puck)
                            drawCircle(
                                color = if (isSunlight) theme.colors.accentAmber else inversePill,
                                radius = spacingSmPx * 1.7f,
                                center = puck,
                            )
                            val arrow = Path().apply {
                                moveTo(puck.x, puck.y - spacingSmPx * 0.9f)
                                lineTo(puck.x + spacingSmPx * 0.7f, puck.y + spacingSmPx * 0.7f)
                                lineTo(puck.x, puck.y + spacingSmPx * 0.35f)
                                lineTo(puck.x - spacingSmPx * 0.7f, puck.y + spacingSmPx * 0.7f)
                                close()
                            }
                            drawPath(arrow, if (isSunlight) theme.colors.accentAmberInk else inverseInk)

                            if (style != AtlasBackdropStyle.SUNLIGHT_NAVIGATION) {
                                // Destination pin (P)
                                val pin = Offset(w * 0.65f, h * 0.39f)
                                drawCircle(color = inversePill, radius = spacingSmPx * 1.9f, center = pin)
                                drawCircle(color = inverseInk, radius = spacingSmPx * 1.5f, center = pin)
                                drawCircle(color = theme.colors.accentAmber, radius = spacingSmPx * 0.7f, center = pin)
                            }
                        }
                    }
                }
            },
    )
}

@Composable
fun TraVerseElevationChart(
    peakLabel: String,
    modifier: Modifier = Modifier,
    elevationProfileMeters: List<Double> = emptyList(),
) {
    val theme = LocalTvTheme.current
    val chartHeight = theme.metrics.touchHudPrimary + theme.metrics.touchMin
    val safeSamples = remember(elevationProfileMeters) {
        elevationProfileMeters.filter { it.isFinite() }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(chartHeight)
            .clip(RoundedCornerShape(theme.metrics.radiusMd))
            .background(theme.colors.surfaceCard)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val strongPx = theme.strongBorder.toPx()
                val hairlinePx = theme.hairlineBorder.toPx()
                val spacingSmPx = theme.metrics.spacingSm.toPx()

                val points: List<Offset>
                val peak: Offset?
                if (safeSamples.size >= 2) {
                    val minElev = safeSamples.min()
                    val maxElev = safeSamples.max()
                    val span = (maxElev - minElev).takeIf { it > 0.01 } ?: 1.0
                    var peakIdx = 0
                    var peakVal = safeSamples[0]
                    val built = ArrayList<Offset>(safeSamples.size)
                    val lastIdx = (safeSamples.size - 1).coerceAtLeast(1)
                    for (idx in safeSamples.indices) {
                        val elev = safeSamples[idx]
                        if (elev > peakVal) {
                            peakVal = elev
                            peakIdx = idx
                        }
                        val x = w * (idx.toFloat() / lastIdx.toFloat())
                        val normalized = if (maxElev - minElev <= 0.01) {
                            0.5f
                        } else {
                            ((elev - minElev) / span).toFloat().coerceIn(0f, 1f)
                        }
                        val y = h * (0.85f - normalized * 0.63f)
                        built.add(Offset(x, y))
                    }
                    points = built
                    peak = built[peakIdx]
                } else {
                    points = listOf(Offset(0f, h * 0.72f), Offset(w, h * 0.72f))
                    peak = null
                }

                val linePath = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (idx in 1 until points.size) {
                        lineTo(points[idx].x, points[idx].y)
                    }
                }
                val fillPath = Path().apply {
                    addPath(linePath)
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
                val fillBrush = Brush.verticalGradient(
                    colors = listOf(
                        theme.colors.inkPrimary.copy(alpha = 0.22f),
                        theme.colors.inkPrimary.copy(alpha = 0.04f),
                    ),
                )

                onDrawBehind {
                    drawLine(
                        color = theme.colors.borderSubtle,
                        start = Offset(0f, h * 0.50f),
                        end = Offset(w, h * 0.50f),
                        strokeWidth = hairlinePx,
                    )
                    drawPath(fillPath, brush = fillBrush)
                    drawPath(
                        path = linePath,
                        color = theme.colors.inkPrimary,
                        style = Stroke(width = strongPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    if (peak != null) {
                        drawCircle(color = theme.colors.surfaceDock, radius = spacingSmPx * 0.9f, center = peak)
                        drawCircle(color = theme.colors.accentAmber, radius = spacingSmPx * 0.6f, center = peak)
                    }
                }
            },
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = theme.metrics.spacingSm, end = theme.metrics.spacing3xl)
                .clip(RoundedCornerShape(theme.metrics.radiusPill))
                .background(theme.colors.surfaceInversePill)
                .padding(horizontal = theme.metrics.spacingSm, vertical = theme.metrics.spacingXs),
        ) {
            Text(
                text = peakLabel,
                style = theme.typography.monoCapsule.textStyle,
                color = theme.colors.inkInverse,
            )
        }
    }
}

@Composable
fun GarageDioramaBackdrop(
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val isDark = theme.mode == TvThemeMode.AtlasDark

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceElevated)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val strongPx = theme.strongBorder.toPx()
                val hairlinePx = theme.hairlineBorder.toPx()

                val wallBrush = Brush.verticalGradient(
                    listOf(theme.colors.surfaceElevated, theme.colors.surfaceCard),
                )
                val floorColor = if (isDark) theme.colors.surfaceDock else theme.colors.surfaceBase
                val frameBorder = theme.colors.borderStrong
                val frameFill = theme.colors.surfaceInversePill
                val bikeInk = theme.colors.inkPrimary
                val bikeAccent = theme.colors.accentAmber

                val wheelR = (w * 0.105f).coerceAtMost(h * 0.16f)
                val wheelY = h * 0.72f
                val rearWheel = Offset(w * 0.39f, wheelY)
                val frontWheel = Offset(w * 0.65f, wheelY)
                val bb = Offset(w * 0.50f, wheelY)
                val seatTop = Offset(w * 0.45f, wheelY - wheelR * 1.45f)
                val headTop = Offset(w * 0.61f, wheelY - wheelR * 1.38f)

                val wallRoute = Path().apply {
                    moveTo(w * 0.52f, h * 0.49f)
                    cubicTo(w * 0.58f, h * 0.41f, w * 0.66f, h * 0.44f, w * 0.74f, h * 0.34f)
                }

                onDrawBehind {
                    drawRect(brush = wallBrush)
                    // Architectural studio plinth floor
                    drawRect(
                        color = floorColor,
                        topLeft = Offset(0f, h * 0.78f),
                        size = Size(w, h * 0.22f),
                    )
                    drawLine(
                        color = theme.colors.borderSubtle,
                        start = Offset(0f, h * 0.78f),
                        end = Offset(w, h * 0.78f),
                        strokeWidth = hairlinePx,
                    )

                    // Wall-mounted last Ride route art frame positioned cleanly below top bar
                    drawRoundRect(
                        color = frameFill,
                        topLeft = Offset(w * 0.46f, h * 0.28f),
                        size = Size(w * 0.36f, h * 0.28f),
                        cornerRadius = CornerRadius(strongPx * 4f, strongPx * 4f),
                    )
                    drawPath(
                        path = wallRoute,
                        color = theme.colors.accentCorridor,
                        style = Stroke(width = strongPx * 1.4f, cap = StrokeCap.Round),
                    )

                    // Minimalist precision gravel bike silhouette
                    val wheelStroke = Stroke(width = strongPx * 1.6f)
                    val frameStroke = Stroke(width = strongPx * 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    drawCircle(color = bikeInk, radius = wheelR, center = rearWheel, style = wheelStroke)
                    drawCircle(color = bikeInk, radius = wheelR, center = frontWheel, style = wheelStroke)
                    drawCircle(color = bikeAccent, radius = strongPx * 2.2f, center = rearWheel)
                    drawCircle(color = bikeAccent, radius = strongPx * 2.2f, center = frontWheel)

                    val frame = Path().apply {
                        moveTo(rearWheel.x, rearWheel.y)
                        lineTo(bb.x, bb.y)
                        lineTo(headTop.x, headTop.y)
                        lineTo(seatTop.x, seatTop.y)
                        close()
                        moveTo(bb.x, bb.y)
                        lineTo(seatTop.x, seatTop.y)
                        moveTo(headTop.x, headTop.y)
                        lineTo(frontWheel.x, frontWheel.y)
                    }
                    drawPath(frame, color = frameBorder, style = frameStroke)
                    // Saddle & drop bar accents
                    drawLine(
                        color = bikeAccent,
                        start = Offset(seatTop.x - wheelR * 0.26f, seatTop.y - strongPx * 2f),
                        end = Offset(seatTop.x + wheelR * 0.26f, seatTop.y - strongPx * 2f),
                        strokeWidth = strongPx * 2f,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = bikeInk,
                        start = headTop,
                        end = Offset(headTop.x + wheelR * 0.32f, headTop.y - strongPx * 2f),
                        strokeWidth = strongPx * 1.6f,
                        cap = StrokeCap.Round,
                    )
                }
            },
    )
}

@Composable
fun TraVerseCompactChipButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    inverted: Boolean = false,
) {
    val theme = LocalTvTheme.current
    val isSunlight = theme.isOpaqueSurfaceRequired
    val bgColor = if (inverted) theme.colors.surfaceInversePill else theme.colors.surfaceDock
    val textColor = if (inverted) theme.colors.inkInverse else theme.colors.inkPrimary
    val borderColor = if (inverted || isSunlight) theme.colors.borderStrong else theme.colors.borderSubtle
    val borderWidth = if (isSunlight) theme.strongBorder else theme.hairlineBorder

    Surface(
        modifier = modifier
            .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = bgColor,
        border = BorderStroke(borderWidth, borderColor),
        shadowElevation = if (isSunlight) 0.dp else theme.elevation.cardSubtle.elevation,
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
                .clickable(onClick = onClick)
                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = theme.typography.monoCapsule.textStyle,
                color = textColor,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun TraVerseDockActionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val isSunlight = theme.isOpaqueSurfaceRequired

    Surface(
        modifier = modifier
            .heightIn(min = theme.accessibleButtonMinHeight)
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusMd),
        color = theme.colors.surfaceCard,
        border = BorderStroke(
            width = if (isSunlight) theme.strongBorder else theme.hairlineBorder,
            color = if (isSunlight) theme.colors.borderStrong else theme.colors.borderSubtle,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.accessibleButtonMinHeight)
                .clickable(onClick = onClick)
                .padding(horizontal = theme.metrics.spacingSm, vertical = theme.metrics.spacingSm),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = theme.typography.monoCapsule.textStyle,
                color = theme.colors.inkPrimary,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun TraVerseTintedInfoCard(
    eyebrow: String,
    body: String,
    modifier: Modifier = Modifier,
    isBlueInfo: Boolean = true,
) {
    val theme = LocalTvTheme.current
    val bgColor = if (isBlueInfo) theme.colors.accentCobaltTint else theme.colors.surfaceCard
    val borderColor = if (isBlueInfo) theme.colors.accentCorridor else theme.colors.borderSubtle
    val eyebrowColor = if (isBlueInfo) theme.colors.accentCorridor else theme.colors.inkPrimary

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(theme.metrics.radiusMd),
        color = bgColor,
        border = BorderStroke(theme.hairlineBorder, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(theme.metrics.spacingLg),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            Text(
                text = eyebrow,
                style = theme.typography.monoCapsule.textStyle,
                color = eyebrowColor,
            )
            Text(
                text = body,
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkSecondary,
            )
        }
    }
}

@Composable
fun TraVerseTopSafeSpacer() {
    Spacer(modifier = Modifier.height(LocalTvTheme.current.metrics.spacingMd))
}

@Composable
fun TraVerseBottomSafeSpacer() {
    Spacer(modifier = Modifier.height(LocalTvTheme.current.metrics.spacingLg))
}

@Composable
fun TraVerseGarageThumbSlot() {
    val theme = LocalTvTheme.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.colors.surfaceElevated),
        contentAlignment = Alignment.Center,
    ) {
        GarageDioramaBackdrop(modifier = Modifier.fillMaxSize())
    }
}

@Composable
fun TraVerseHeaderBadgeRow(
    leftText: String,
    rightButtonLabel: String,
    onRightButtonClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = leftText,
            style = theme.typography.monoCapsule.textStyle,
            color = theme.colors.inkMuted,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.size(theme.metrics.spacingSm))
        TraVerseCompactChipButton(
            label = rightButtonLabel,
            onClick = onRightButtonClick,
        )
    }
}
