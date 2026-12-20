package com.traverse.app.ui.components

import android.animation.ValueAnimator
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.traverse.app.ui.navigation.RootTab
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.components.TvOverlayBadge
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvColorTokens
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.domain.garage.Bike3DCameraPreset
import com.traverse.domain.garage.Bike3DComponentRole
import com.traverse.domain.garage.BikeWearSeverity
import com.traverse.domain.garage.ProceduralBike3DModel
import com.traverse.domain.quest.BikeValhallaProfile
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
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
        style != AtlasBackdropStyle.SHARE_POSTCARD

    Box(modifier.fillMaxSize()) {
        if (isLiveMapLibreActive) {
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
                val routeCasingColor = mapTokens.routeCasing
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

                            // Recorded track & solid 2-layer planned route into fog (Anti-Slop Law #7: zero dashes on user routes)
                            drawPath(
                                path = exploredPath,
                                color = routeCasingColor,
                                style = Stroke(width = strongPx * 3.8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                            drawPath(
                                path = exploredPath,
                                color = trackColor,
                                style = Stroke(width = strongPx * 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                            drawPath(
                                path = questPath,
                                color = routeCasingColor,
                                style = Stroke(width = strongPx * 3.6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                            drawPath(
                                path = questPath,
                                color = plannedRouteColor,
                                style = Stroke(width = strongPx * 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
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
    scrubbedFraction: Float? = null,
    onScrubFractionChange: ((Float?) -> Unit)? = null,
) {
    val theme = LocalTvTheme.current
    val chartHeight = theme.metrics.touchHudPrimary + theme.metrics.touchMin
    val safeSamples = remember(elevationProfileMeters) {
        elevationProfileMeters.filter { it.isFinite() }
    }
    val latestOnScrub by rememberUpdatedState(onScrubFractionChange)

    val scrubModifier = if (onScrubFractionChange != null && safeSamples.size >= 2) {
        Modifier
            .pointerInput(safeSamples.size) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    latestOnScrub?.invoke(frac)
                }
            }
            .pointerInput(safeSamples.size) {
                detectHorizontalDragGestures(
                    onDragEnd = { latestOnScrub?.invoke(null) },
                    onDragCancel = { latestOnScrub?.invoke(null) },
                ) { change, _ ->
                    change.consume()
                    val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    latestOnScrub?.invoke(frac)
                }
            }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(chartHeight)
            .clip(RoundedCornerShape(theme.metrics.radiusMd))
            .background(theme.colors.surfaceCard)
            .then(scrubModifier)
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
                        theme.colors.accentPrimary.copy(alpha = 0.22f),
                        theme.colors.accentPrimary.copy(alpha = 0.03f),
                    ),
                )

                onDrawBehind {
                    drawLine(
                        color = theme.colors.borderSeparator,
                        start = Offset(0f, h * 0.50f),
                        end = Offset(w, h * 0.50f),
                        strokeWidth = hairlinePx,
                    )
                    drawPath(fillPath, brush = fillBrush)
                    drawPath(
                        path = linePath,
                        color = theme.colors.accentPrimary,
                        style = Stroke(width = strongPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    if (peak != null) {
                        drawCircle(color = theme.colors.surfaceCard, radius = spacingSmPx * 0.85f, center = peak)
                        drawCircle(color = theme.colors.accentSecondary, radius = spacingSmPx * 0.55f, center = peak)
                    }
                    val activeFrac = scrubbedFraction?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
                    if (activeFrac != null && points.size >= 2) {
                        val exactIndex = activeFrac * (points.size - 1)
                        val lo = exactIndex.toInt().coerceIn(0, points.lastIndex)
                        val hi = (lo + 1).coerceAtMost(points.lastIndex)
                        val t = exactIndex - lo
                        val marker = Offset(
                            x = points[lo].x + (points[hi].x - points[lo].x) * t,
                            y = points[lo].y + (points[hi].y - points[lo].y) * t,
                        )
                        drawLine(
                            color = theme.colors.inkPrimary.copy(alpha = 0.35f),
                            start = Offset(marker.x, 0f),
                            end = Offset(marker.x, h),
                            strokeWidth = hairlinePx,
                        )
                        drawCircle(color = theme.colors.surfaceCard, radius = spacingSmPx * 1.05f, center = marker)
                        drawCircle(color = theme.colors.accentPrimary, radius = spacingSmPx * 0.70f, center = marker)
                    }
                }
            },
    ) {
        if (peakLabel.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = theme.metrics.spacingSm, end = theme.metrics.spacingMd)
                    .clip(RoundedCornerShape(theme.metrics.radiusPill))
                    .background(theme.colors.surfaceElevated)
                    .padding(horizontal = theme.metrics.spacingSm, vertical = theme.metrics.spacingXs),
            ) {
                Text(
                    text = peakLabel,
                    style = theme.typography.captionMetric.textStyle,
                    color = theme.colors.inkPrimary,
                )
            }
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

internal data class Bike3DShowcaseState(
    val preset: Bike3DCameraPreset = Bike3DCameraPreset.THREE_QUARTER,
    val yawRadians: Float = Bike3DCameraPreset.THREE_QUARTER.yawRadians,
    val pitchRadians: Float = Bike3DCameraPreset.THREE_QUARTER.pitchRadians,
    val showPresetLabel: Boolean = false,
) {
    val pillLabel: String
        get() = if (showPresetLabel) "3D · ${preset.shortLabelRu}" else "3D · 360°"
}

internal val Bike3DCameraPreset.shortLabelRu: String
    get() = when (this) {
        Bike3DCameraPreset.THREE_QUARTER -> "3/4"
        Bike3DCameraPreset.SIDE -> "Бок"
        Bike3DCameraPreset.FRONT -> "Спереди"
        Bike3DCameraPreset.DRIVE_SIDE -> "Трансмиссия"
    }

internal fun nextBike3DCameraPreset(current: Bike3DCameraPreset): Bike3DCameraPreset = when (current) {
    Bike3DCameraPreset.THREE_QUARTER -> Bike3DCameraPreset.SIDE
    Bike3DCameraPreset.SIDE -> Bike3DCameraPreset.FRONT
    Bike3DCameraPreset.FRONT -> Bike3DCameraPreset.DRIVE_SIDE
    Bike3DCameraPreset.DRIVE_SIDE -> Bike3DCameraPreset.THREE_QUARTER
}

internal fun bike3DShowcaseCyclePreset(state: Bike3DShowcaseState): Bike3DShowcaseState {
    val next = nextBike3DCameraPreset(state.preset)
    return Bike3DShowcaseState(
        preset = next,
        yawRadians = next.yawRadians,
        pitchRadians = next.pitchRadians,
        showPresetLabel = true,
    )
}

internal fun bike3DShowcaseApplyHorizontalDrag(
    state: Bike3DShowcaseState,
    dragDeltaPx: Float,
    slotWidthPx: Float,
): Bike3DShowcaseState {
    val safeWidth = slotWidthPx.coerceAtLeast(1f)
    val deltaYaw = (dragDeltaPx / safeWidth) * ProceduralBike3DModel.TWO_PI
    return state.copy(
        yawRadians = ProceduralBike3DModel.normalizeYawRadians(state.yawRadians + deltaYaw),
        showPresetLabel = false,
    )
}

internal fun bike3DShortestAngularDelta(fromRadians: Float, toRadians: Float): Float {
    val twoPi = ProceduralBike3DModel.TWO_PI
    val raw = ((toRadians - fromRadians) % twoPi + twoPi) % twoPi
    return if (raw > PI.toFloat()) raw - twoPi else raw
}

internal fun bike3DShouldAnimateTransition(reduceMotion: Boolean): Boolean = !reduceMotion

internal fun bike3DResolveInertiaDeltaYaw(
    velocityRadPerSec: Float,
    reduceMotion: Boolean,
): Float {
    if (reduceMotion || !velocityRadPerSec.isFinite()) return 0f
    val clamped = velocityRadPerSec.coerceIn(-4.5f, 4.5f)
    return if (abs(clamped) < 0.25f) 0f else clamped * 0.22f
}

internal fun bikeWearSeverityColor(
    severity: BikeWearSeverity,
    colors: TvColorTokens,
): Color = when (severity) {
    BikeWearSeverity.OK -> colors.accentRecordGreen
    BikeWearSeverity.DUE_SOON -> colors.accentAmber
    BikeWearSeverity.OVERDUE -> colors.hudTimerRed
}

internal fun bikeWearColorForFraction(
    wearFraction: Float,
    colors: TvColorTokens,
): Color = bikeWearSeverityColor(ProceduralBike3DModel.wearSeverity(wearFraction), colors)

internal fun bikeWearStatusLabelRu(severity: BikeWearSeverity): String = when (severity) {
    BikeWearSeverity.OK -> "норма"
    BikeWearSeverity.DUE_SOON -> "скоро ТО"
    BikeWearSeverity.OVERDUE -> "требуется замена"
}

internal fun bike3DRoleBaseColor(
    role: Bike3DComponentRole,
    colors: TvColorTokens,
    chainWearFraction: Float,
    padsWearFraction: Float,
): Color = when (role) {
    Bike3DComponentRole.GROUND_SHADOW -> colors.borderAtlasSubtle
    Bike3DComponentRole.FRAME -> colors.inkPrimary
    Bike3DComponentRole.TIRE -> colors.inkPrimary
    Bike3DComponentRole.RIM -> colors.inkSecondary
    Bike3DComponentRole.SPOKE -> colors.inkMuted
    Bike3DComponentRole.CONTACT_POINTS -> colors.inkSecondary
    Bike3DComponentRole.CHAIN_DRIVETRAIN -> bikeWearColorForFraction(chainWearFraction, colors)
    Bike3DComponentRole.BRAKE_CALIPERS_ROTORS -> bikeWearColorForFraction(padsWearFraction, colors)
}

@Composable
private fun rememberAndroidReduceMotion(override: Boolean? = null): Boolean {
    if (override != null) return override
    val context = LocalContext.current
    return remember(context) {
        val animatorsEnabled = try {
            ValueAnimator.areAnimatorsEnabled()
        } catch (_: Throwable) {
            true
        }
        val durationScale = try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        } catch (_: Throwable) {
            1f
        }
        !animatorsEnabled || durationScale == 0f
    }
}

@Composable
fun BikeShowcaseSlot3DReady(
    bikeName: String,
    profile: BikeValhallaProfile,
    odometerText: String,
    modifier: Modifier = Modifier,
    chainWearFraction: Float = 0f,
    padsWearFraction: Float = 0f,
    initialPreset: Bike3DCameraPreset = Bike3DCameraPreset.THREE_QUARTER,
    reduceMotionOverride: Boolean? = null,
) {
    val theme = LocalTvTheme.current
    val slotHeight = theme.metrics.touchHudPrimary * 2 + theme.metrics.spacingSm
    val reduceMotion = rememberAndroidReduceMotion(reduceMotionOverride)
    val coroutineScope = rememberCoroutineScope()

    var showcaseState by remember(initialPreset) {
        mutableStateOf(
            Bike3DShowcaseState(
                preset = initialPreset,
                yawRadians = initialPreset.yawRadians,
                pitchRadians = initialPreset.pitchRadians,
                showPresetLabel = false,
            ),
        )
    }
    var fromProfile by remember { mutableStateOf(profile) }
    var targetProfile by remember { mutableStateOf(profile) }

    val yawAnimatable = remember(initialPreset) { Animatable(initialPreset.yawRadians) }
    val pitchAnimatable = remember(initialPreset) { Animatable(initialPreset.pitchRadians) }
    val morphAnimatable = remember { Animatable(1f) }

    LaunchedEffect(profile, reduceMotion) {
        if (profile != targetProfile) {
            fromProfile = targetProfile
            targetProfile = profile
            if (bike3DShouldAnimateTransition(reduceMotion)) {
                morphAnimatable.snapTo(0f)
                morphAnimatable.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
                )
            } else {
                fromProfile = profile
                morphAnimatable.snapTo(1f)
            }
        }
    }

    val chainSeverity = ProceduralBike3DModel.wearSeverity(chainWearFraction)
    val padsSeverity = ProceduralBike3DModel.wearSeverity(padsWearFraction)
    val chainWearColor = bikeWearSeverityColor(chainSeverity, theme.colors)
    val padsWearColor = bikeWearSeverityColor(padsSeverity, theme.colors)
    val highlightToken = if (theme.mode == TvThemeMode.AtlasDark) {
        theme.colors.surfaceInversePill
    } else {
        theme.colors.inkInverse
    }
    val dotSize = theme.metrics.spacingXs + theme.strongBorder
    val wearLegendDescription = "Износ цепи: ${bikeWearStatusLabelRu(chainSeverity)}; тормозные колодки: ${bikeWearStatusLabelRu(padsSeverity)}"

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(slotHeight),
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.surfaceAtlasCard,
        border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(reduceMotion) {
                    var smoothedVelocityRadPerSec = 0f
                    var lastEventTimeNanos = 0L
                    var activeDragYaw = yawAnimatable.value
                    detectHorizontalDragGestures(
                        onDragStart = {
                            smoothedVelocityRadPerSec = 0f
                            lastEventTimeNanos = 0L
                            activeDragYaw = yawAnimatable.value
                            if (showcaseState.showPresetLabel) {
                                showcaseState = showcaseState.copy(showPresetLabel = false)
                            }
                            coroutineScope.launch {
                                yawAnimatable.stop()
                                pitchAnimatable.stop()
                            }
                        },
                        onDragEnd = {
                            val inertiaDelta = bike3DResolveInertiaDeltaYaw(
                                velocityRadPerSec = smoothedVelocityRadPerSec,
                                reduceMotion = reduceMotion,
                            )
                            if (inertiaDelta != 0f) {
                                val targetYaw = activeDragYaw + inertiaDelta
                                coroutineScope.launch {
                                    yawAnimatable.animateTo(
                                        targetValue = targetYaw,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessLow,
                                        ),
                                    )
                                    showcaseState = showcaseState.copy(
                                        yawRadians = ProceduralBike3DModel.normalizeYawRadians(yawAnimatable.value),
                                        showPresetLabel = false,
                                    )
                                }
                            } else {
                                showcaseState = showcaseState.copy(
                                    yawRadians = ProceduralBike3DModel.normalizeYawRadians(activeDragYaw),
                                    showPresetLabel = false,
                                )
                            }
                        },
                        onDragCancel = {
                            smoothedVelocityRadPerSec = 0f
                            showcaseState = showcaseState.copy(
                                yawRadians = ProceduralBike3DModel.normalizeYawRadians(activeDragYaw),
                                showPresetLabel = false,
                            )
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        val slotWidthPx = size.width.toFloat().coerceAtLeast(1f)
                        val deltaYaw = (dragAmount / slotWidthPx) * ProceduralBike3DModel.TWO_PI
                        val nowNanos = change.uptimeMillis * 1_000_000L
                        if (lastEventTimeNanos > 0L && nowNanos > lastEventTimeNanos) {
                            val dtSec = ((nowNanos - lastEventTimeNanos) / 1_000_000_000f).coerceAtLeast(0.004f)
                            val instantVel = deltaYaw / dtSec
                            smoothedVelocityRadPerSec = smoothedVelocityRadPerSec * 0.65f + instantVel * 0.35f
                        }
                        lastEventTimeNanos = nowNanos
                        activeDragYaw += deltaYaw
                        val snapYaw = activeDragYaw
                        coroutineScope.launch {
                            yawAnimatable.snapTo(snapYaw)
                        }
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val w = size.width
                        val h = size.height
                        val colors = theme.colors
                        val drawW = w * 0.86f
                        val drawH = h * 0.68f
                        val scale = min(drawW / 1.92f, drawH / 1.18f)
                        val centerX = w * 0.50f
                        val centerY = h * 0.54f
                        val unitStrokePx = (scale * 0.0175f).coerceIn(1.3f, 3.4f)

                        onDrawBehind {
                            val currentYaw = yawAnimatable.value
                            val currentPitch = pitchAnimatable.value
                            val morphProgress = morphAnimatable.value
                            val segments = if (fromProfile == targetProfile || morphProgress >= 0.999f) {
                                ProceduralBike3DModel.projectRig(
                                    profile = targetProfile,
                                    yawRadians = currentYaw,
                                    pitchRadians = currentPitch,
                                )
                            } else {
                                ProceduralBike3DModel.projectMorphedRig(
                                    from = fromProfile,
                                    to = targetProfile,
                                    progress = morphProgress,
                                    yawRadians = currentYaw,
                                    pitchRadians = currentPitch,
                                )
                            }

                            var shadowMinX = Float.POSITIVE_INFINITY
                            var shadowMaxX = Float.NEGATIVE_INFINITY
                            var shadowMinY = Float.POSITIVE_INFINITY
                            var shadowMaxY = Float.NEGATIVE_INFINITY
                            for (seg in segments) {
                                if (seg.role != Bike3DComponentRole.GROUND_SHADOW) break
                                val sx = centerX + seg.startX * scale
                                val sy = centerY + seg.startY * scale
                                val ex = centerX + seg.endX * scale
                                val ey = centerY + seg.endY * scale
                                shadowMinX = min(shadowMinX, min(sx, ex))
                                shadowMaxX = maxOf(shadowMaxX, sx, ex)
                                shadowMinY = min(shadowMinY, min(sy, ey))
                                shadowMaxY = maxOf(shadowMaxY, sy, ey)
                            }
                            if (shadowMinX.isFinite() && shadowMaxX > shadowMinX) {
                                val padX = (shadowMaxX - shadowMinX) * 0.08f
                                val ovalW = (shadowMaxX - shadowMinX) + padX * 2f
                                val ovalH = ((shadowMaxY - shadowMinY) + unitStrokePx * 4.5f).coerceAtLeast(unitStrokePx * 5.5f)
                                val topLeft = Offset(
                                    x = shadowMinX - padX,
                                    y = (shadowMinY + shadowMaxY) * 0.5f - ovalH * 0.5f,
                                )
                                drawOval(
                                    color = colors.inkPrimary.copy(alpha = 0.08f),
                                    topLeft = topLeft,
                                    size = Size(ovalW, ovalH),
                                )
                                drawOval(
                                    color = colors.inkPrimary.copy(alpha = 0.06f),
                                    topLeft = Offset(topLeft.x + ovalW * 0.14f, topLeft.y + ovalH * 0.18f),
                                    size = Size(ovalW * 0.72f, ovalH * 0.64f),
                                )
                            }

                            for (seg in segments) {
                                val start = Offset(centerX + seg.startX * scale, centerY + seg.startY * scale)
                                val end = Offset(centerX + seg.endX * scale, centerY + seg.endY * scale)
                                val strokePx = (unitStrokePx * seg.thicknessFactor).coerceAtLeast(0.75f)
                                val light = seg.normalLightFactor
                                val baseColor = bike3DRoleBaseColor(
                                    role = seg.role,
                                    colors = colors,
                                    chainWearFraction = chainWearFraction,
                                    padsWearFraction = padsWearFraction,
                                )

                                when (seg.role) {
                                    Bike3DComponentRole.GROUND_SHADOW -> {
                                        drawLine(
                                            color = baseColor.copy(alpha = 0.42f),
                                            start = start,
                                            end = end,
                                            strokeWidth = (strokePx * 0.65f).coerceAtLeast(0.8f),
                                            cap = StrokeCap.Round,
                                        )
                                    }

                                    Bike3DComponentRole.SPOKE -> {
                                        drawLine(
                                            color = baseColor.copy(alpha = 0.34f + 0.30f * light),
                                            start = start,
                                            end = end,
                                            strokeWidth = strokePx,
                                            cap = StrokeCap.Round,
                                        )
                                    }

                                    Bike3DComponentRole.CHAIN_DRIVETRAIN,
                                    Bike3DComponentRole.BRAKE_CALIPERS_ROTORS,
                                    -> {
                                        drawLine(
                                            color = baseColor.copy(alpha = 0.26f),
                                            start = start,
                                            end = end,
                                            strokeWidth = strokePx * 2.05f,
                                            cap = StrokeCap.Round,
                                        )
                                        drawLine(
                                            color = baseColor.copy(alpha = 0.80f + 0.20f * light),
                                            start = start,
                                            end = end,
                                            strokeWidth = strokePx * 1.15f,
                                            cap = StrokeCap.Round,
                                        )
                                        val ridgeShift = strokePx * 0.16f
                                        drawLine(
                                            color = highlightToken.copy(alpha = 0.18f + 0.22f * light),
                                            start = Offset(start.x - ridgeShift, start.y - ridgeShift),
                                            end = Offset(end.x - ridgeShift, end.y - ridgeShift),
                                            strokeWidth = (strokePx * 0.34f).coerceAtLeast(0.6f),
                                            cap = StrokeCap.Round,
                                        )
                                    }

                                    Bike3DComponentRole.FRAME,
                                    Bike3DComponentRole.TIRE,
                                    Bike3DComponentRole.RIM,
                                    Bike3DComponentRole.CONTACT_POINTS,
                                    -> {
                                        drawLine(
                                            color = baseColor.copy(alpha = 0.64f + 0.36f * light),
                                            start = start,
                                            end = end,
                                            strokeWidth = strokePx,
                                            cap = StrokeCap.Round,
                                        )
                                        val ridgeShift = strokePx * 0.16f
                                        val ridgeAlpha = if (theme.mode == TvThemeMode.AtlasDark) {
                                            0.18f + 0.36f * light
                                        } else {
                                            0.12f + 0.26f * light
                                        }
                                        drawLine(
                                            color = highlightToken.copy(alpha = ridgeAlpha),
                                            start = Offset(start.x - ridgeShift, start.y - ridgeShift),
                                            end = Offset(end.x - ridgeShift, end.y - ridgeShift),
                                            strokeWidth = (strokePx * 0.34f).coerceAtLeast(0.6f),
                                            cap = StrokeCap.Round,
                                        )
                                    }
                                }
                            }
                        }
                    },
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = theme.metrics.spacingSm),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Ракурс 3D велосипеда: ${showcaseState.preset.shortLabelRu}. Нажмите для смены угла обзора"
                        }
                        .clickable {
                            val nextState = bike3DShowcaseCyclePreset(showcaseState)
                            showcaseState = nextState
                            coroutineScope.launch {
                                if (bike3DShouldAnimateTransition(reduceMotion)) {
                                    val delta = bike3DShortestAngularDelta(yawAnimatable.value, nextState.yawRadians)
                                    val targetYaw = yawAnimatable.value + delta
                                    launch {
                                        yawAnimatable.animateTo(
                                            targetValue = targetYaw,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMediumLow,
                                            ),
                                        )
                                    }
                                    launch {
                                        pitchAnimatable.animateTo(
                                            targetValue = nextState.pitchRadians,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMediumLow,
                                            ),
                                        )
                                    }
                                } else {
                                    yawAnimatable.snapTo(nextState.yawRadians)
                                    pitchAnimatable.snapTo(nextState.pitchRadians)
                                }
                            }
                        },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Surface(
                        shape = RoundedCornerShape(theme.metrics.radiusPill),
                        color = theme.colors.surfaceAtlasDock.copy(alpha = 0.90f),
                        border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
                    ) {
                        Text(
                            text = showcaseState.pillLabel,
                            style = theme.typography.monoCapsule.textStyle,
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                            modifier = Modifier.padding(
                                horizontal = theme.metrics.spacingSm,
                                vertical = theme.metrics.spacingXs,
                            ),
                        )
                    }
                }
                Text(
                    text = odometerText,
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.hudMetricAccent,
                    maxLines = 1,
                    modifier = Modifier.padding(end = theme.metrics.spacingXs),
                )
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingXs),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = bikeName,
                    style = theme.typography.bodyCaption.textStyle,
                    color = theme.colors.inkSecondary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    modifier = Modifier.semantics(mergeDescendants = true) {
                        contentDescription = wearLegendDescription
                    },
                    shape = RoundedCornerShape(theme.metrics.radiusPill),
                    color = theme.colors.surfaceAtlasDock.copy(alpha = 0.90f),
                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
                ) {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = theme.metrics.spacingSm,
                            vertical = theme.metrics.spacingXs,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(dotSize)
                                    .clip(CircleShape)
                                    .background(chainWearColor),
                            )
                            Text(
                                text = "Цепь",
                                style = theme.typography.monoCapsule.textStyle,
                                color = theme.colors.inkSecondary,
                                maxLines = 1,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(dotSize)
                                    .clip(CircleShape)
                                    .background(padsWearColor),
                            )
                            Text(
                                text = "Торм.",
                                style = theme.typography.monoCapsule.textStyle,
                                color = theme.colors.inkSecondary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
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
            .background(theme.colors.surfaceBase)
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
                color = theme.colors.surfaceElevated,
            ) {
                Row(
                    modifier = Modifier
                        .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
                        .clickable(onClick = onBack)
                        .padding(horizontal = theme.metrics.spacingMd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    TvIconView(
                        icon = TvIcon.Back,
                        size = theme.metrics.spacingLg,
                        tint = theme.colors.inkPrimary,
                    )
                    Text(
                        text = parentLabel,
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkPrimary,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = screenTitle,
                style = theme.typography.sectionTitle.textStyle,
                color = theme.colors.inkPrimary,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
        }
        HorizontalDivider(
            thickness = theme.hairlineBorder,
            color = theme.colors.borderSeparator,
        )
    }
}

internal fun rootTabTvIcon(tab: RootTab): TvIcon = when (tab) {
    RootTab.ATLAS -> TvIcon.Map
    RootTab.GARAGE -> TvIcon.Bicycle
    RootTab.DATA -> TvIcon.Journal
    RootTab.SETTINGS -> TvIcon.Settings
}

internal fun rootTabDisplayLabelRu(tab: RootTab): String = when (tab) {
    RootTab.ATLAS -> "Карта"
    RootTab.GARAGE -> "Гараж"
    RootTab.DATA -> "Журнал"
    RootTab.SETTINGS -> "Настройки"
}

@Composable
fun TraVerseBottomNavigationBar(
    activeTab: RootTab,
    onSelectTab: (RootTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val navBarHeight = theme.metrics.touchHudPrimary
    val iconSize = theme.metrics.spacingXl + theme.strongBorder

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(theme.colors.surfaceGlass),
    ) {
        HorizontalDivider(
            thickness = theme.hairlineBorder,
            color = theme.colors.surfaceGlassStroke,
        )
        NavigationBar(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(min = navBarHeight),
            containerColor = theme.colors.surfaceGlass,
            contentColor = theme.colors.inkPrimary,
            tonalElevation = 0.dp,
        ) {
            RootTab.entries.forEach { tab ->
                val selected = tab == activeTab
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelectTab(tab) },
                    icon = {
                        TvIconView(
                            icon = rootTabTvIcon(tab),
                            size = iconSize,
                            tint = LocalContentColor.current,
                        )
                    },
                    label = {
                        Text(
                            text = rootTabDisplayLabelRu(tab),
                            style = theme.typography.captionMetric.textStyle,
                            maxLines = 1,
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = theme.colors.accentPrimary,
                        selectedTextColor = theme.colors.accentPrimary,
                        indicatorColor = theme.colors.accentPrimaryTint,
                        unselectedIconColor = theme.colors.inkSecondary,
                        unselectedTextColor = theme.colors.inkSecondary,
                    ),
                )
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
