package com.traverse.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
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
import com.traverse.app.ui.navigation.RootTab
import com.traverse.designsystem.components.TvOverlayBadge
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.domain.quest.BikeValhallaProfile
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
    val isSunlight = theme.isOpaqueSurfaceRequired
    val mapTokens = theme.mapFog

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(mapTokens.ground)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val hairlinePx = theme.hairlineBorder.toPx()
                val strongPx = theme.strongBorder.toPx()
                val spacingSmPx = theme.metrics.spacingSm.toPx()
                val spacingXsPx = theme.metrics.spacingXs.toPx()

                val groundColor = mapTokens.ground
                val parkColor = mapTokens.park
                val waterColor = mapTokens.water
                val waterStrokeColor = mapTokens.waterStroke
                val roadFillColor = mapTokens.roadFill
                val roadCasingColor = mapTokens.roadCasing
                val cyclewayColor = mapTokens.cycleway
                val contourColor = mapTokens.contour
                val fogOverlayColor = mapTokens.fog
                val frontierStrokeColor = mapTokens.frontierStroke
                val frontierHaloColor = mapTokens.frontierHalo
                val trackColor = mapTokens.track
                val plannedRouteColor = mapTokens.plannedRoute
                val dangerColor = theme.colors.accentTimerRed
                val privacyFill = mapTokens.privacyZone
                val privacyStrokeColor = theme.colors.borderFocus
                val inversePill = theme.colors.surfaceInversePill
                val inverseInk = theme.colors.inkInverse

                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(spacingSmPx * 1.4f, spacingSmPx), 0f)
                val cycleDash = PathEffect.dashPathEffect(floatArrayOf(spacingSmPx * 0.9f, spacingSmPx * 0.6f), 0f)

                val parkPatchA = Path().apply {
                    moveTo(w * 0.04f, h * 0.14f)
                    lineTo(w * 0.36f, h * 0.10f)
                    lineTo(w * 0.42f, h * 0.38f)
                    lineTo(w * 0.10f, h * 0.44f)
                    close()
                }
                val parkPatchB = Path().apply {
                    moveTo(w * 0.62f, h * 0.48f)
                    lineTo(w * 0.96f, h * 0.44f)
                    lineTo(w * 0.94f, h * 0.80f)
                    lineTo(w * 0.68f, h * 0.78f)
                    close()
                }
                val riverPath = Path().apply {
                    moveTo(-w * 0.05f, h * 0.74f)
                    cubicTo(w * 0.25f, h * 0.66f, w * 0.56f, h * 0.52f, w * 1.06f, h * 0.30f)
                }
                val cyclewayPath = Path().apply {
                    moveTo(w * 0.14f, h * 0.88f)
                    cubicTo(w * 0.36f, h * 0.72f, w * 0.48f, h * 0.54f, w * 0.76f, h * 0.22f)
                }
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

                // Single merged outer frontier contour (C2 rule: 0% interior H3 grid edges)
                val leftFrontier = Path().apply {
                    moveTo(w * 0.27f, 0f)
                    lineTo(w * 0.31f, h * 0.20f)
                    lineTo(w * 0.24f, h * 0.42f)
                    lineTo(w * 0.30f, h * 0.66f)
                    lineTo(w * 0.25f, h)
                }
                val rightFrontier = Path().apply {
                    moveTo(w * 0.75f, 0f)
                    lineTo(w * 0.70f, h * 0.24f)
                    lineTo(w * 0.77f, h * 0.48f)
                    lineTo(w * 0.71f, h * 0.74f)
                    lineTo(w * 0.76f, h)
                }
                val leftFogPoly = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(w * 0.27f, 0f)
                    lineTo(w * 0.31f, h * 0.20f)
                    lineTo(w * 0.24f, h * 0.42f)
                    lineTo(w * 0.30f, h * 0.66f)
                    lineTo(w * 0.25f, h)
                    lineTo(0f, h)
                    close()
                }
                val rightFogPoly = Path().apply {
                    moveTo(w, 0f)
                    lineTo(w * 0.75f, 0f)
                    lineTo(w * 0.70f, h * 0.24f)
                    lineTo(w * 0.77f, h * 0.48f)
                    lineTo(w * 0.71f, h * 0.74f)
                    lineTo(w * 0.76f, h)
                    lineTo(w, h)
                    close()
                }

                onDrawBehind {
                    // C1 Swiss Topo Paper / Night Indigo base
                    drawRect(color = groundColor)
                    drawPath(parkPatchA, color = parkColor)
                    drawPath(parkPatchB, color = parkColor)

                    // River fill + crisp shoreline casing
                    drawPath(
                        path = riverPath,
                        color = waterStrokeColor,
                        style = Stroke(width = spacingSmPx * 3.1f, cap = StrokeCap.Round),
                    )
                    drawPath(
                        path = riverPath,
                        color = waterColor,
                        style = Stroke(width = spacingSmPx * 2.5f, cap = StrokeCap.Round),
                    )

                    // Topographic elevation contours
                    val contourStroke = Stroke(
                        width = if (style == AtlasBackdropStyle.RELIEF_HILLSHADE) strongPx else hairlinePx,
                        cap = StrokeCap.Round,
                    )
                    for (ring in 1..5) {
                        val fraction = ring / 5f
                        val contour = Path().apply {
                            moveTo(0f, h * (0.14f + fraction * 0.72f))
                            cubicTo(
                                w * 0.30f,
                                h * (0.04f + fraction * 0.64f),
                                w * 0.66f,
                                h * (0.28f + fraction * 0.58f),
                                w,
                                h * (0.10f + fraction * 0.68f),
                            )
                        }
                        drawPath(path = contour, color = contourColor, style = contourStroke)
                    }

                    // Sun-readable road grid (casing + fill)
                    val roadCasingStroke = Stroke(width = strongPx * 2.4f, cap = StrokeCap.Round)
                    val roadFillStroke = Stroke(width = strongPx * 1.4f, cap = StrokeCap.Round)
                    val roads = listOf(
                        Offset(w * 0.08f, h * 0.26f) to Offset(w * 0.92f, h * 0.34f),
                        Offset(w * 0.06f, h * 0.56f) to Offset(w * 0.94f, h * 0.60f),
                        Offset(w * 0.44f, h * 0.04f) to Offset(w * 0.52f, h * 0.96f),
                    )
                    for ((a, b) in roads) {
                        drawLine(roadCasingColor, a, b, strokeWidth = roadCasingStroke.width, cap = StrokeCap.Round)
                        drawLine(roadFillColor, a, b, strokeWidth = roadFillStroke.width, cap = StrokeCap.Round)
                    }

                    // Dashed cycleway corridor
                    drawPath(
                        path = cyclewayPath,
                        color = cyclewayColor,
                        style = Stroke(width = strongPx * 1.3f, cap = StrokeCap.Round, pathEffect = cycleDash),
                    )

                    // Fog of War overlay + C2 frontier-only amber boundary (0% interior H3 edges)
                    when (style) {
                        AtlasBackdropStyle.COLD_START_FOG -> {
                            drawRect(color = fogOverlayColor)
                            val sparkCenter = Offset(w * 0.50f, h * 0.52f)
                            val outerR = w * 0.16f
                            drawCircle(color = frontierHaloColor, radius = outerR + spacingSmPx, center = sparkCenter)
                            drawCircle(
                                color = frontierStrokeColor,
                                radius = outerR,
                                center = sparkCenter,
                                style = Stroke(width = strongPx * 1.3f, pathEffect = dashEffect),
                            )
                            drawCircle(color = inversePill, radius = spacingSmPx * 2.2f, center = sparkCenter)
                            drawCircle(color = theme.colors.hudManeuverBg, radius = spacingSmPx * 1.1f, center = sparkCenter)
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
                            val jitterDot = Offset(center.x - circleR * 0.24f, center.y + circleR * 0.18f)
                            drawCircle(color = inverseInk, radius = spacingSmPx * 1.6f, center = jitterDot)
                            drawCircle(color = inversePill, radius = spacingSmPx * 1.1f, center = jitterDot)
                        }

                        AtlasBackdropStyle.QUARANTINE_TAIL -> {
                            drawRect(color = fogOverlayColor.copy(alpha = fogOverlayColor.alpha * 0.30f))
                            drawPath(
                                path = quarantineCleanPath,
                                color = roadFillColor,
                                style = Stroke(width = strongPx * 4.0f, cap = StrokeCap.Round),
                            )
                            drawPath(
                                path = quarantineCleanPath,
                                color = trackColor,
                                style = Stroke(width = strongPx * 2.4f, cap = StrokeCap.Round),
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
                                color = trackColor,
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
                                color = trackColor,
                                style = Stroke(width = strongPx * 2.2f, cap = StrokeCap.Round),
                            )
                            val endPin = Offset(w * 0.78f, h * 0.22f)
                            drawCircle(color = inverseInk, radius = spacingSmPx * 1.3f, center = endPin)
                            drawCircle(color = frontierStrokeColor, radius = spacingSmPx * 0.9f, center = endPin)
                        }

                        AtlasBackdropStyle.STANDARD_QUEST,
                        AtlasBackdropStyle.RELIEF_HILLSHADE,
                        AtlasBackdropStyle.SUNLIGHT_NAVIGATION,
                        -> {
                            // Unexplored fog flanks + C2 frontier-only halo & amber stroke (0% interior H3 grid)
                            drawPath(leftFogPoly, color = fogOverlayColor)
                            drawPath(rightFogPoly, color = fogOverlayColor)
                            val haloStroke = Stroke(width = spacingSmPx * 0.85f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            val frontierStroke = Stroke(width = strongPx * 1.3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            drawPath(leftFrontier, color = frontierHaloColor, style = haloStroke)
                            drawPath(rightFrontier, color = frontierHaloColor, style = haloStroke)
                            drawPath(leftFrontier, color = frontierStrokeColor, style = frontierStroke)
                            drawPath(rightFrontier, color = frontierStrokeColor, style = frontierStroke)

                            // Recorded track (4.5px stroke + casing) & dashed planned route into fog
                            drawPath(
                                path = exploredPath,
                                color = roadFillColor,
                                style = Stroke(width = strongPx * 3.8f, cap = StrokeCap.Round),
                            )
                            drawPath(
                                path = exploredPath,
                                color = trackColor,
                                style = Stroke(width = strongPx * 2.2f, cap = StrokeCap.Round),
                            )
                            drawPath(
                                path = questPath,
                                color = roadFillColor,
                                style = Stroke(width = strongPx * 3.2f, cap = StrokeCap.Round),
                            )
                            drawPath(
                                path = questPath,
                                color = plannedRouteColor,
                                style = Stroke(width = strongPx * 1.9f, cap = StrokeCap.Round, pathEffect = dashEffect),
                            )

                            // Rider arrow puck
                            val puck = Offset(w * 0.50f, h * 0.68f)
                            drawCircle(color = inverseInk, radius = spacingSmPx * 2.2f, center = puck)
                            drawCircle(
                                color = if (isSunlight) theme.colors.hudManeuverBg else inversePill,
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
                            drawPath(arrow, if (isSunlight) theme.colors.hudManeuverInk else inverseInk)

                            if (style != AtlasBackdropStyle.SUNLIGHT_NAVIGATION) {
                                val pin = Offset(w * 0.65f, h * 0.39f)
                                drawCircle(color = inversePill, radius = spacingSmPx * 1.9f, center = pin)
                                drawCircle(color = inverseInk, radius = spacingSmPx * 1.5f, center = pin)
                                drawCircle(color = frontierStrokeColor, radius = spacingSmPx * 0.7f, center = pin)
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
fun BikeShowcaseSlot3DReady(
    bikeName: String,
    profile: BikeValhallaProfile,
    odometerText: String,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val slotHeight = theme.metrics.touchHudPrimary * 2 + theme.metrics.spacingSm

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(slotHeight),
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.surfaceAtlasCard,
        border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val w = size.width
                        val h = size.height
                        val hairlinePx = theme.hairlineBorder.toPx()
                        val strongPx = theme.strongBorder.toPx()
                        val gridColor = theme.colors.borderAtlasSubtle
                        val frameColor = theme.colors.inkPrimary
                        val wheelColor = theme.colors.inkSecondary
                        val accentColor = theme.colors.hudMetricAccent

                        val wheelR = (h * 0.22f).coerceAtMost(w * 0.11f)
                        val wheelY = h * 0.56f
                        val rearWheel = Offset(w * 0.35f, wheelY)
                        val frontWheel = Offset(w * 0.65f, wheelY)
                        val bb = Offset(w * 0.48f, wheelY)
                        val seatTop = Offset(w * 0.43f, wheelY - wheelR * 1.44f)
                        val headTop = Offset(w * 0.60f, wheelY - wheelR * 1.38f)

                        val framePath = Path().apply {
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

                        onDrawBehind {
                            // Clean architectural plinth line + subtle blueprint ticks
                            val groundY = wheelY + wheelR + hairlinePx
                            drawLine(
                                color = gridColor,
                                start = Offset(w * 0.10f, groundY),
                                end = Offset(w * 0.90f, groundY),
                                strokeWidth = hairlinePx,
                            )
                            val tireStroke = Stroke(width = strongPx * 1.6f)
                            val rimStroke = Stroke(width = hairlinePx)
                            drawCircle(color = wheelColor, radius = wheelR, center = rearWheel, style = tireStroke)
                            drawCircle(color = gridColor, radius = wheelR * 0.72f, center = rearWheel, style = rimStroke)
                            drawCircle(color = wheelColor, radius = wheelR, center = frontWheel, style = tireStroke)
                            drawCircle(color = gridColor, radius = wheelR * 0.72f, center = frontWheel, style = rimStroke)

                            drawCircle(color = accentColor, radius = strongPx * 2.1f, center = rearWheel)
                            drawCircle(color = accentColor, radius = strongPx * 2.1f, center = frontWheel)
                            drawCircle(color = frameColor, radius = strongPx * 2.2f, center = bb)

                            drawPath(
                                path = framePath,
                                color = frameColor,
                                style = Stroke(width = strongPx * 1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                            // Saddle + profile-aware handlebar accent
                            drawLine(
                                color = accentColor,
                                start = Offset(seatTop.x - wheelR * 0.28f, seatTop.y - strongPx * 1.8f),
                                end = Offset(seatTop.x + wheelR * 0.26f, seatTop.y - strongPx * 1.8f),
                                strokeWidth = strongPx * 1.8f,
                                cap = StrokeCap.Round,
                            )
                            val barTip = when (profile) {
                                BikeValhallaProfile.ROAD,
                                BikeValhallaProfile.LIGHT_GRAVEL,
                                -> Offset(headTop.x + wheelR * 0.34f, headTop.y + wheelR * 0.22f)
                                BikeValhallaProfile.CITY,
                                BikeValhallaProfile.MTB,
                                -> Offset(headTop.x + wheelR * 0.26f, headTop.y - strongPx * 2.2f)
                            }
                            drawLine(
                                color = frameColor,
                                start = headTop,
                                end = Offset(headTop.x + wheelR * 0.24f, headTop.y - strongPx * 1.4f),
                                strokeWidth = strongPx * 1.5f,
                                cap = StrokeCap.Round,
                            )
                            drawLine(
                                color = frameColor,
                                start = Offset(headTop.x + wheelR * 0.24f, headTop.y - strongPx * 1.4f),
                                end = barTip,
                                strokeWidth = strongPx * 1.5f,
                                cap = StrokeCap.Round,
                            )
                        }
                    },
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${profile.upperTagRu} · 3D-SLOT READY",
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.inkMuted,
                    maxLines = 1,
                )
                Text(
                    text = odometerText,
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.hudMetricAccent,
                    maxLines = 1,
                )
            }
            Text(
                text = bikeName,
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkSecondary,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingXs),
            )
        }
    }
}

@Composable
fun TraVerseSecondaryTopBar(
    parentLabel: String,
    screenTitle: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(theme.colors.surfaceAtlasDock)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            Surface(
                modifier = Modifier
                    .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusPill),
                color = theme.colors.surfaceAtlasCard,
                border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
            ) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
                        .clickable(onClick = onBack)
                        .padding(horizontal = theme.metrics.spacingMd),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "← $parentLabel",
                        style = theme.typography.monoCapsule.textStyle,
                        color = theme.colors.inkPrimary,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = screenTitle,
                style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                color = theme.colors.inkPrimary,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
        }
        HorizontalDivider(
            thickness = theme.hairlineBorder,
            color = theme.colors.borderAtlasSubtle,
        )
    }
}

@Composable
fun TraVerseBottomNavigationBar(
    activeTab: RootTab,
    onSelectTab: (RootTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val navBarHeight = theme.metrics.spacingXl * 4
    val iconSize = theme.metrics.spacing2xl

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(theme.colors.surfaceAtlasDock),
    ) {
        HorizontalDivider(
            thickness = theme.hairlineBorder,
            color = theme.colors.borderAtlasSubtle,
        )
        NavigationBar(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(min = navBarHeight),
            containerColor = theme.colors.surfaceAtlasDock,
            contentColor = theme.colors.inkPrimary,
            tonalElevation = 0.dp,
        ) {
            RootTab.entries.forEach { tab ->
                val selected = tab == activeTab
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelectTab(tab) },
                    icon = {
                        RootTabVectorIcon(
                            tab = tab,
                            modifier = Modifier.size(iconSize),
                        )
                    },
                    label = {
                        Text(
                            text = tab.labelRu,
                            style = theme.typography.monoCapsule.textStyle,
                            maxLines = 1,
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = theme.colors.hudMetricAccent,
                        selectedTextColor = theme.colors.inkPrimary,
                        indicatorColor = theme.colors.accentAmberTint,
                        unselectedIconColor = theme.colors.inkSecondary,
                        unselectedTextColor = theme.colors.inkSecondary,
                    ),
                )
            }
        }
    }
}

@Composable
private fun RootTabVectorIcon(
    tab: RootTab,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val tint = LocalContentColor.current
    val strokeDp = theme.strongBorder

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = strokeDp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (tab) {
            RootTab.ATLAS -> {
                val hex = Path().apply {
                    for (k in 0 until 6) {
                        val angle = (k * 60.0 - 90.0) * PI / 180.0
                        val px = (w * 0.5 + w * 0.38 * cos(angle)).toFloat()
                        val py = (h * 0.5 + h * 0.38 * sin(angle)).toFloat()
                        if (k == 0) moveTo(px, py) else lineTo(px, py)
                    }
                    close()
                }
                drawPath(hex, color = tint, style = stroke)
                drawCircle(color = tint, radius = w * 0.10f, center = Offset(w * 0.5f, h * 0.5f))
            }

            RootTab.GARAGE -> {
                val r = w * 0.18f
                val left = Offset(w * 0.25f, h * 0.68f)
                val right = Offset(w * 0.75f, h * 0.68f)
                drawCircle(color = tint, radius = r, center = left, style = stroke)
                drawCircle(color = tint, radius = r, center = right, style = stroke)
                val frame = Path().apply {
                    moveTo(left.x, left.y)
                    lineTo(w * 0.45f, h * 0.38f)
                    lineTo(w * 0.66f, h * 0.38f)
                    lineTo(right.x, right.y)
                    moveTo(w * 0.45f, h * 0.38f)
                    lineTo(w * 0.50f, h * 0.68f)
                    lineTo(left.x, left.y)
                }
                drawPath(frame, color = tint, style = stroke)
            }

            RootTab.DATA -> {
                // Local archive / import tray icon
                val tray = Path().apply {
                    moveTo(w * 0.16f, h * 0.62f)
                    lineTo(w * 0.16f, h * 0.82f)
                    lineTo(w * 0.84f, h * 0.82f)
                    lineTo(w * 0.84f, h * 0.62f)
                }
                drawPath(tray, color = tint, style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.18f), Offset(w * 0.50f, h * 0.62f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                val arrow = Path().apply {
                    moveTo(w * 0.32f, h * 0.44f)
                    lineTo(w * 0.50f, h * 0.64f)
                    lineTo(w * 0.68f, h * 0.44f)
                }
                drawPath(arrow, color = tint, style = stroke)
            }

            RootTab.SETTINGS -> {
                // Clean 3-slider settings icon
                val rows = listOf(0.28f to 0.36f, 0.50f to 0.66f, 0.72f to 0.42f)
                for ((yf, knobX) in rows) {
                    val y = h * yf
                    drawLine(tint, Offset(w * 0.16f, y), Offset(w * 0.84f, y), strokeWidth = stroke.width, cap = StrokeCap.Round)
                    drawCircle(color = tint, radius = w * 0.09f, center = Offset(w * knobX, y))
                }
            }
        }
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
