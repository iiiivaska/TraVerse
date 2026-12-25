package com.traverse.app.ui.components

import android.animation.ValueAnimator
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.traverse.app.di.AppThemeSelection
import com.traverse.app.ui.model.GarageWearComponent
import com.traverse.app.ui.navigation.RootTab
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHaptics
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.components.TvMotion
import com.traverse.designsystem.components.TvOverlayBadge
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvColorTokens
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.designsystem.generated.TvVisualPreset
import com.traverse.domain.garage.Bike3DCameraPreset
import com.traverse.domain.garage.Bike3DComponentRole
import com.traverse.domain.garage.BikeWearSeverity
import com.traverse.domain.garage.ProceduralBike3DModel
import com.traverse.domain.garage.Projected3DSegment
import com.traverse.domain.quest.BikeValhallaProfile
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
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
    isPrivacyCenterLocked: Boolean = false,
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
                isPrivacyCenterLocked = isPrivacyCenterLocked,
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

                // Crisp 120° geometric hexagonal step frontier (TraVerse 3.0 sharp-hex invariant, 0 rounding)
                val hexR = w * 0.085f
                val dxH = hexR * 0.866f
                val dyH = hexR * 0.5f
                val leftFrontier = Path().apply {
                    moveTo(w * 0.28f, 0f)
                    lineTo(w * 0.28f, h * 0.14f)
                    lineTo(w * 0.28f + dxH, h * 0.14f + dyH)
                    lineTo(w * 0.28f + dxH, h * 0.14f + dyH + hexR)
                    lineTo(w * 0.28f, h * 0.14f + dyH * 2f + hexR)
                    lineTo(w * 0.28f, h * 0.14f + dyH * 2f + hexR * 2f)
                    lineTo(w * 0.28f - dxH, h * 0.14f + dyH * 3f + hexR * 2f)
                    lineTo(w * 0.28f - dxH, h * 0.14f + dyH * 3f + hexR * 3f)
                    lineTo(w * 0.28f, h * 0.14f + dyH * 4f + hexR * 3f)
                    lineTo(w * 0.28f, h)
                }
                val rightFrontier = Path().apply {
                    moveTo(w * 0.72f, 0f)
                    lineTo(w * 0.72f, h * 0.18f)
                    lineTo(w * 0.72f - dxH, h * 0.18f + dyH)
                    lineTo(w * 0.72f - dxH, h * 0.18f + dyH + hexR)
                    lineTo(w * 0.72f, h * 0.18f + dyH * 2f + hexR)
                    lineTo(w * 0.72f, h * 0.18f + dyH * 2f + hexR * 2f)
                    lineTo(w * 0.72f + dxH, h * 0.18f + dyH * 3f + hexR * 2f)
                    lineTo(w * 0.72f + dxH, h * 0.18f + dyH * 3f + hexR * 3f)
                    lineTo(w * 0.72f, h * 0.18f + dyH * 4f + hexR * 3f)
                    lineTo(w * 0.72f, h)
                }
                val leftFogPoly = Path().apply {
                    moveTo(0f, 0f)
                    addPath(leftFrontier)
                    lineTo(0f, h)
                    close()
                }
                val rightFogPoly = Path().apply {
                    moveTo(w, 0f)
                    addPath(rightFrontier)
                    lineTo(w, h)
                    close()
                }
                val coldStartHex = Path().apply {
                    val cx = w * 0.50f
                    val cy = h * 0.52f
                    val r = w * 0.17f
                    for (i in 0 until 6) {
                        val angle = (PI / 3.0) * i - (PI / 6.0)
                        val px = cx + (r * cos(angle)).toFloat()
                        val py = cy + (r * sin(angle)).toFloat()
                        if (i == 0) moveTo(px, py) else lineTo(px, py)
                    }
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
                            drawPath(
                                path = coldStartHex,
                                color = frontierHaloColor,
                                style = Stroke(width = spacingSmPx * 0.9f, join = StrokeJoin.Miter),
                            )
                            drawPath(
                                path = coldStartHex,
                                color = frontierStrokeColor,
                                style = Stroke(width = strongPx * 1.2f, join = StrokeJoin.Miter),
                            )
                            drawCircle(color = inversePill, radius = spacingSmPx * 2.0f, center = sparkCenter)
                            drawCircle(color = theme.colors.accentPrimary, radius = spacingSmPx * 1.1f, center = sparkCenter)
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
                            // Unexplored fog flanks + sharp 120° miter-joined frontier halo & razor edge
                            drawPath(leftFogPoly, color = fogOverlayColor)
                            drawPath(rightFogPoly, color = fogOverlayColor)
                            val haloStroke = Stroke(width = spacingSmPx * 0.85f, cap = StrokeCap.Butt, join = StrokeJoin.Miter)
                            val frontierStroke = Stroke(width = strongPx * 1.2f, cap = StrokeCap.Butt, join = StrokeJoin.Miter)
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
            .pointerInput(safeSamples.size, theme.metrics.spacingMd) {
                val hPad = theme.metrics.spacingMd.toPx()
                val usableW = (size.width - hPad * 2f).coerceAtLeast(1f)
                detectTapGestures { offset ->
                    val frac = ((offset.x - hPad) / usableW).coerceIn(0f, 1f)
                    latestOnScrub?.invoke(frac)
                }
            }
            .pointerInput(safeSamples.size, theme.metrics.spacingMd) {
                val hPad = theme.metrics.spacingMd.toPx()
                val usableW = (size.width - hPad * 2f).coerceAtLeast(1f)
                detectHorizontalDragGestures(
                    onDragEnd = { latestOnScrub?.invoke(null) },
                    onDragCancel = { latestOnScrub?.invoke(null) },
                ) { change, _ ->
                    change.consume()
                    val frac = ((change.position.x - hPad) / usableW).coerceIn(0f, 1f)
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
                val hPadPx = theme.metrics.spacingMd.toPx()
                val plotW = (w - hPadPx * 2f).coerceAtLeast(1f)
                val strongPx = theme.strongBorder.toPx()
                val hairlinePx = theme.hairlineBorder.toPx()
                val spacingSmPx = theme.metrics.spacingSm.toPx()

                val points: List<Offset>
                val peak: Offset?
                if (safeSamples.size >= 2) {
                    val minElev = safeSamples.min()
                    val maxElev = safeSamples.max()
                    val rawSpan = (maxElev - minElev).takeIf { it > 0.01 } ?: 1.0
                    // +15% Y-axis headroom so peak never clips into a flat trapezoid or collides with the peak badge.
                    val paddedSpan = rawSpan * 1.15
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
                        val x = hPadPx + plotW * (idx.toFloat() / lastIdx.toFloat())
                        val normalized = if (maxElev - minElev <= 0.01) {
                            0.45f
                        } else {
                            ((elev - minElev) / paddedSpan).toFloat().coerceIn(0f, 1f)
                        }
                        val y = h * (0.88f - normalized * 0.54f)
                        built.add(Offset(x, y))
                    }
                    points = built
                    peak = built[peakIdx]
                } else {
                    points = listOf(Offset(hPadPx, h * 0.72f), Offset(w - hPadPx, h * 0.72f))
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
                    lineTo(points.last().x, h)
                    lineTo(points.first().x, h)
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

internal fun bikeWearColorByRemainingResource(
    wearFraction: Float,
    colors: TvColorTokens,
): Color {
    val clampedWear = if (wearFraction.isFinite()) wearFraction.coerceIn(0f, 1f) else 0f
    val remainingPercent = (1f - clampedWear) * 100f
    return when {
        remainingPercent > 40f -> colors.wearOk
        remainingPercent > 15f -> colors.wearSoon
        else -> colors.wearOverdue
    }
}

internal fun bikeWearTintByRemainingResource(
    wearFraction: Float,
    colors: TvColorTokens,
): Color {
    val clampedWear = if (wearFraction.isFinite()) wearFraction.coerceIn(0f, 1f) else 0f
    val remainingPercent = (1f - clampedWear) * 100f
    return when {
        remainingPercent > 40f -> colors.wearOkTint
        remainingPercent > 15f -> colors.wearSoonTint
        else -> colors.wearOverdueTint
    }
}

internal fun bikeWearStatusBadgeByRemainingRu(wearFraction: Float): String {
    val clampedWear = if (wearFraction.isFinite()) wearFraction.coerceIn(0f, 1f) else 0f
    val remainingPct = ((1f - clampedWear) * 100f).toInt().coerceIn(0, 100)
    return when {
        remainingPct > 40 -> "$remainingPct%"
        remainingPct > 15 -> "Скоро ТО"
        else -> "Пора на ТО"
    }
}

internal fun detectBike3DComponentTap(
    tapX: Float,
    tapY: Float,
    widthPx: Float,
    heightPx: Float,
    segments: List<Projected3DSegment>,
): GarageWearComponent? {
    if (widthPx <= 1f || heightPx <= 1f || segments.isEmpty()) return null
    val drawW = widthPx * 0.86f
    val drawH = heightPx * 0.72f
    val scale = min(drawW / 1.92f, drawH / 1.18f)
    val centerX = widthPx * 0.50f
    val centerY = heightPx * 0.54f
    val hitRadius = min(widthPx, heightPx) * 0.20f

    var bestChainDist = Float.POSITIVE_INFINITY
    var bestPadsDist = Float.POSITIVE_INFINITY

    for (seg in segments) {
        val role = seg.role
        if (role != Bike3DComponentRole.CHAIN_DRIVETRAIN &&
            role != Bike3DComponentRole.BRAKE_CALIPERS_ROTORS
        ) {
            continue
        }
        val sx = centerX + seg.startX * scale
        val sy = centerY + seg.startY * scale
        val ex = centerX + seg.endX * scale
        val ey = centerY + seg.endY * scale
        val dist = distancePointToSegment(tapX, tapY, sx, sy, ex, ey)
        if (role == Bike3DComponentRole.CHAIN_DRIVETRAIN && dist < bestChainDist) {
            bestChainDist = dist
        } else if (role == Bike3DComponentRole.BRAKE_CALIPERS_ROTORS && dist < bestPadsDist) {
            bestPadsDist = dist
        }
    }

    val minDist = min(bestChainDist, bestPadsDist)
    if (minDist > hitRadius) return null
    return if (bestChainDist <= bestPadsDist) GarageWearComponent.CHAIN else GarageWearComponent.PADS
}

private fun distancePointToSegment(
    px: Float,
    py: Float,
    ax: Float,
    ay: Float,
    bx: Float,
    by: Float,
): Float {
    val dx = bx - ax
    val dy = by - ay
    val lenSq = dx * dx + dy * dy
    if (lenSq <= 1e-4f) return hypot((px - ax).toDouble(), (py - ay).toDouble()).toFloat()
    val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0f, 1f)
    val projX = ax + t * dx
    val projY = ay + t * dy
    return hypot((px - projX).toDouble(), (py - projY).toDouble()).toFloat()
}

@Composable
internal fun rememberAndroidReduceMotion(override: Boolean? = null): Boolean {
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
    focusedComponent: GarageWearComponent? = null,
    onComponentTapped: ((GarageWearComponent) -> Unit)? = null,
    initialPreset: Bike3DCameraPreset = Bike3DCameraPreset.THREE_QUARTER,
    reduceMotionOverride: Boolean? = null,
) {
    val theme = LocalTvTheme.current
    // 220dp airy studio showroom height (64*3 + 20 + 8 = 220dp, 100% tokenized).
    val slotHeight = theme.metrics.touchHudPrimary * 3 + theme.metrics.spacingXl + theme.metrics.spacingSm
    val reduceMotion = rememberAndroidReduceMotion(reduceMotionOverride)
    val coroutineScope = rememberCoroutineScope()
    val view = LocalView.current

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
    var hasDraggedOnce by remember { mutableStateOf(false) }
    var fromProfile by remember { mutableStateOf(profile) }
    var targetProfile by remember { mutableStateOf(profile) }
    val latestOnComponentTapped by rememberUpdatedState(onComponentTapped)

    val yawAnimatable = remember(initialPreset) { Animatable(initialPreset.yawRadians) }
    val pitchAnimatable = remember(initialPreset) { Animatable(initialPreset.pitchRadians) }
    val morphAnimatable = remember { Animatable(1f) }
    val hintAlpha by animateFloatAsState(
        targetValue = if (hasDraggedOnce) 0f else 0.72f,
        animationSpec = TvMotion.resolvedTimingSpec(TvMotion.themeCrossfade, reduceMotion),
        label = "rotate3dHintFade",
    )

    LaunchedEffect(profile, reduceMotion) {
        if (profile != targetProfile) {
            fromProfile = targetProfile
            targetProfile = profile
            if (bike3DShouldAnimateTransition(reduceMotion)) {
                morphAnimatable.snapTo(0f)
                morphAnimatable.animateTo(
                    targetValue = 1f,
                    animationSpec = TvMotion.profileMorph.toSpringSpec(),
                )
            } else {
                fromProfile = profile
                morphAnimatable.snapTo(1f)
            }
        }
    }

    val highlightToken = if (theme.isDarkAppearance) {
        theme.colors.surfaceInversePill
    } else {
        theme.colors.inkInverse
    }
    val sceneDescription = "3D-модель велосипеда $bikeName. Проведите пальцем, чтобы повернуть, или нажмите на цепь и тормоза для перехода к износу."

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(slotHeight)
            .semantics { contentDescription = sceneDescription },
        shape = RoundedCornerShape(theme.metrics.radiusXl),
        color = theme.colors.surfaceCard,
        border = if (theme.isDarkAppearance) {
            BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
        } else {
            null
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(targetProfile, latestOnComponentTapped) {
                    detectTapGestures { offset ->
                        val segments = ProceduralBike3DModel.projectRig(
                            profile = targetProfile,
                            yawRadians = yawAnimatable.value,
                            pitchRadians = pitchAnimatable.value,
                        )
                        val tapped = detectBike3DComponentTap(
                            tapX = offset.x,
                            tapY = offset.y,
                            widthPx = size.width.toFloat(),
                            heightPx = size.height.toFloat(),
                            segments = segments,
                        )
                        if (tapped != null) {
                            TvHaptics.perform(view, TvHapticCue.Selection)
                            latestOnComponentTapped?.invoke(tapped)
                        }
                    }
                }
                .pointerInput(reduceMotion) {
                    var smoothedVelocityRadPerSec = 0f
                    var lastEventTimeNanos = 0L
                    var activeDragYaw = yawAnimatable.value
                    detectHorizontalDragGestures(
                        onDragStart = {
                            hasDraggedOnce = true
                            smoothedVelocityRadPerSec = 0f
                            lastEventTimeNanos = 0L
                            activeDragYaw = yawAnimatable.value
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
                                    )
                                }
                            } else {
                                showcaseState = showcaseState.copy(
                                    yawRadians = ProceduralBike3DModel.normalizeYawRadians(activeDragYaw),
                                )
                            }
                        },
                        onDragCancel = {
                            smoothedVelocityRadPerSec = 0f
                            showcaseState = showcaseState.copy(
                                yawRadians = ProceduralBike3DModel.normalizeYawRadians(activeDragYaw),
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
                        val drawH = h * 0.72f
                        val scale = min(drawW / 1.92f, drawH / 1.18f)
                        val centerX = w * 0.50f
                        val centerY = h * 0.54f
                        val unitStrokePx = (scale * 0.0185f).coerceIn(1.4f, 3.8f)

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
                                    color = colors.inkPrimary.copy(alpha = 0.045f),
                                    topLeft = topLeft,
                                    size = Size(ovalW, ovalH),
                                )
                                drawOval(
                                    color = colors.inkPrimary.copy(alpha = 0.025f),
                                    topLeft = Offset(topLeft.x + ovalW * 0.14f, topLeft.y + ovalH * 0.18f),
                                    size = Size(ovalW * 0.72f, ovalH * 0.64f),
                                )
                            }

                            for (seg in segments) {
                                val start = Offset(centerX + seg.startX * scale, centerY + seg.startY * scale)
                                val end = Offset(centerX + seg.endX * scale, centerY + seg.endY * scale)
                                val strokePx = (unitStrokePx * seg.thicknessFactor).coerceAtLeast(0.8f)
                                val light = seg.normalLightFactor

                                when (seg.role) {
                                    Bike3DComponentRole.GROUND_SHADOW -> {
                                        drawLine(
                                            color = colors.borderSeparator.copy(alpha = 0.14f),
                                            start = start,
                                            end = end,
                                            strokeWidth = (strokePx * 0.50f).coerceAtLeast(0.6f),
                                            cap = StrokeCap.Round,
                                        )
                                    }

                                    Bike3DComponentRole.SPOKE -> {
                                        drawLine(
                                            color = colors.inkTertiary.copy(alpha = 0.30f + 0.28f * light),
                                            start = start,
                                            end = end,
                                            strokeWidth = strokePx,
                                            cap = StrokeCap.Round,
                                        )
                                    }

                                    Bike3DComponentRole.CHAIN_DRIVETRAIN,
                                    Bike3DComponentRole.BRAKE_CALIPERS_ROTORS,
                                    -> {
                                        val isChain = seg.role == Bike3DComponentRole.CHAIN_DRIVETRAIN
                                        val isFocused = (isChain && focusedComponent == GarageWearComponent.CHAIN) ||
                                            (!isChain && focusedComponent == GarageWearComponent.PADS)
                                        val wearColor = bikeWearColorByRemainingResource(
                                            wearFraction = if (isChain) chainWearFraction else padsWearFraction,
                                            colors = colors,
                                        )
                                        // Elevated diegetic wear glow so chain & brake nodes stand out cleanly and invite tap-to-focus.
                                        drawLine(
                                            color = wearColor.copy(alpha = if (isFocused) 0.48f else 0.32f),
                                            start = start,
                                            end = end,
                                            strokeWidth = strokePx * if (isFocused) 3.1f else 2.4f,
                                            cap = StrokeCap.Round,
                                        )
                                        drawLine(
                                            color = wearColor.copy(alpha = 0.88f + 0.12f * light),
                                            start = start,
                                            end = end,
                                            strokeWidth = strokePx * 1.25f,
                                            cap = StrokeCap.Round,
                                        )
                                        val ridgeShift = strokePx * 0.16f
                                        drawLine(
                                            color = highlightToken.copy(alpha = 0.22f + 0.22f * light),
                                            start = Offset(start.x - ridgeShift, start.y - ridgeShift),
                                            end = Offset(end.x - ridgeShift, end.y - ridgeShift),
                                            strokeWidth = (strokePx * 0.36f).coerceAtLeast(0.65f),
                                            cap = StrokeCap.Round,
                                        )
                                    }

                                    Bike3DComponentRole.FRAME,
                                    Bike3DComponentRole.TIRE,
                                    Bike3DComponentRole.RIM,
                                    Bike3DComponentRole.CONTACT_POINTS,
                                    -> {
                                        val baseColor = bike3DRoleBaseColor(
                                            role = seg.role,
                                            colors = colors,
                                            chainWearFraction = chainWearFraction,
                                            padsWearFraction = padsWearFraction,
                                        )
                                        drawLine(
                                            color = baseColor.copy(alpha = 0.64f + 0.36f * light),
                                            start = start,
                                            end = end,
                                            strokeWidth = strokePx,
                                            cap = StrokeCap.Round,
                                        )
                                        val ridgeShift = strokePx * 0.16f
                                        val ridgeAlpha = if (theme.isDarkAppearance) {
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

            // Single quiet rotate_3d hint icon in top-right, fading out cleanly after the first drag.
            if (hintAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(theme.metrics.spacingLg)
                        .alpha(hintAlpha),
                ) {
                    TvIconView(
                        icon = TvIcon.Rotate3d,
                        size = theme.metrics.spacingLg,
                        tint = theme.colors.inkTertiary,
                        contentDescription = "Повернуть модель велосипеда",
                    )
                }
            }
        }
    }
}

@Composable
fun TraVerseThemePickerRow(
    selectedTheme: AppThemeSelection,
    onSelectTheme: (AppThemeSelection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current
    val paletteCards = remember {
        listOf(
            Triple(AppThemeSelection.ALABASTER, "Alabaster", "День"),
            Triple(AppThemeSelection.ALPINE, "Alpine", "Топо"),
            Triple(AppThemeSelection.OBSIDIAN, "Obsidian", "Ночь"),
        )
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            paletteCards.forEach { (option, title, subtitle) ->
                TraVerseThemePreviewTile(
                    selection = option,
                    title = title,
                    subtitle = subtitle,
                    isSelected = option == selectedTheme,
                    onClick = {
                        TvHaptics.perform(view, TvHapticCue.LightImpact)
                        onSelectTheme(option)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        val isAuto = selectedTheme == AppThemeSelection.AUTO
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchMin)
                .semantics {
                    role = Role.Switch
                    selected = isAuto
                    contentDescription = "Авто по системной теме"
                },
            shape = RoundedCornerShape(theme.metrics.radiusChip),
            color = if (isAuto) theme.colors.accentPrimarySoft else theme.colors.surfaceSunken,
            border = BorderStroke(
                width = theme.hairlineBorder,
                color = if (isAuto) theme.colors.accentPrimary else theme.colors.borderSubtle,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        TvHaptics.perform(view, TvHapticCue.Selection)
                        onSelectTheme(if (isAuto) AppThemeSelection.ALABASTER else AppThemeSelection.AUTO)
                    }
                    .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Авто по заходу солнца",
                    style = theme.typography.bodySecondary.textStyle,
                    color = if (isAuto) theme.colors.accentPrimary else theme.colors.inkPrimary,
                )
                Switch(
                    checked = isAuto,
                    onCheckedChange = { checked ->
                        TvHaptics.perform(view, TvHapticCue.Selection)
                        onSelectTheme(if (checked) AppThemeSelection.AUTO else AppThemeSelection.ALABASTER)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = theme.colors.inkOnAccent,
                        checkedTrackColor = theme.colors.accentPrimary,
                        uncheckedThumbColor = theme.colors.inkSecondary,
                        uncheckedTrackColor = theme.colors.surfaceElevated,
                        uncheckedBorderColor = theme.colors.borderSubtle,
                    ),
                )
            }
        }
    }
}

@Composable
private fun TraVerseThemePreviewTile(
    selection: AppThemeSelection,
    title: String,
    subtitle: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val previewTheme = remember(selection) {
        when (selection) {
            AppThemeSelection.ALPINE -> TvTheme.resolve(TvVisualPreset.ALPINE)
            AppThemeSelection.OBSIDIAN -> TvTheme.resolve(TvVisualPreset.OBSIDIAN)
            AppThemeSelection.ALABASTER,
            AppThemeSelection.AUTO,
            -> TvTheme.resolve(TvVisualPreset.ALABASTER)
        }
    }
    val previewHeight = theme.metrics.touchHudSecondary
    val borderWidth = if (isSelected) theme.strongBorder else theme.hairlineBorder
    val borderColor = if (isSelected) theme.colors.accentPrimary else theme.colors.borderSubtle

    Surface(
        modifier = modifier
            .semantics {
                role = Role.RadioButton
                selected = isSelected
                contentDescription = "Тема $title ($subtitle)"
            },
        shape = RoundedCornerShape(theme.metrics.radiusInnerCard),
        color = if (isSelected) theme.colors.accentPrimarySoft else theme.colors.surfacePrimary,
        border = BorderStroke(borderWidth, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(theme.metrics.spacingSm),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(previewHeight)
                    .clip(RoundedCornerShape(theme.metrics.radiusBadgeSm))
                    .background(previewTheme.mapFog.land)
                    .drawWithCache {
                        val w = size.width
                        val h = size.height
                        val strongPx = theme.strongBorder.toPx()
                        val parkPatch = Path().apply {
                            moveTo(0f, 0f)
                            lineTo(w * 0.44f, 0f)
                            lineTo(w * 0.34f, h * 0.52f)
                            lineTo(0f, h * 0.42f)
                            close()
                        }
                        val river = Path().apply {
                            moveTo(w * 0.10f, h * 0.88f)
                            cubicTo(w * 0.38f, h * 0.72f, w * 0.62f, h * 0.46f, w * 0.96f, h * 0.22f)
                        }
                        val route = Path().apply {
                            moveTo(w * 0.22f, h * 0.72f)
                            lineTo(w * 0.50f, h * 0.50f)
                            lineTo(w * 0.78f, h * 0.32f)
                        }
                        val fogCorner = Path().apply {
                            moveTo(w * 0.56f, 0f)
                            lineTo(w, 0f)
                            lineTo(w, h * 0.66f)
                            lineTo(w * 0.74f, h * 0.50f)
                            lineTo(w * 0.64f, h * 0.24f)
                            close()
                        }
                        val frontier = Path().apply {
                            moveTo(w * 0.56f, 0f)
                            lineTo(w * 0.64f, h * 0.24f)
                            lineTo(w * 0.74f, h * 0.50f)
                            lineTo(w, h * 0.66f)
                        }
                        onDrawBehind {
                            drawPath(parkPatch, color = previewTheme.mapFog.park)
                            drawPath(
                                path = river,
                                color = previewTheme.mapFog.water,
                                style = Stroke(width = strongPx * 3.4f, cap = StrokeCap.Round),
                            )
                            drawPath(fogCorner, color = previewTheme.mapFog.fog)
                            drawPath(
                                path = frontier,
                                color = previewTheme.mapFog.frontierStroke,
                                style = Stroke(width = strongPx * 0.9f, join = StrokeJoin.Miter),
                            )
                            drawPath(
                                path = route,
                                color = previewTheme.mapFog.routeCasing,
                                style = Stroke(width = strongPx * 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                            drawPath(
                                path = route,
                                color = previewTheme.mapFog.plannedRoute,
                                style = Stroke(width = strongPx * 1.4f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                    },
            )
            Text(
                text = title,
                style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                color = if (isSelected) theme.colors.accentPrimary else theme.colors.inkPrimary,
                maxLines = 1,
            )
            Text(
                text = subtitle,
                style = theme.typography.captionMetric.textStyle,
                color = theme.colors.inkTertiary,
                maxLines = 1,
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
    val view = LocalView.current
    val barHeight = theme.metrics.touchHudPrimary - theme.strongBorder
    val barCorner = theme.metrics.radiusDock
    val innerPillCorner = theme.metrics.radiusDockPill
    val sideMargin = theme.metrics.spacingLg
    val dockPadding = theme.metrics.spacingXs
    val iconSize = theme.metrics.spacingXl
    val specularColor = theme.colors.surfaceGlassSpecular
    val hairlinePx = theme.hairlineBorder

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = sideMargin,
                end = sideMargin,
                top = theme.metrics.spacingXs,
                bottom = theme.metrics.spacingSm,
            ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight)
                .drawWithContent {
                    drawContent()
                    // Machined top specular highlight (TraVerse 3.0 Liquid Glass craft)
                    if (!theme.isOpaqueSurfaceRequired && specularColor.alpha > 0f) {
                        val inset = barCorner.toPx() * 0.65f
                        drawLine(
                            color = specularColor,
                            start = Offset(inset, hairlinePx.toPx()),
                            end = Offset(size.width - inset, hairlinePx.toPx()),
                            strokeWidth = hairlinePx.toPx(),
                        )
                    }
                },
            shape = RoundedCornerShape(barCorner),
            color = theme.colors.surfaceGlass.copy(alpha = 0.92f),
            border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassBorder),
            shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.dock.elevation,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(dockPadding),
                horizontalArrangement = Arrangement.spacedBy(dockPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RootTab.entries.forEach { tab ->
                    val isSelected = tab == activeTab
                    val label = rootTabDisplayLabelRu(tab)
                    val contentColor = if (isSelected) theme.colors.accentPrimary else theme.colors.inkTertiary

                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .semantics {
                                role = Role.Tab
                                selected = isSelected
                                contentDescription = label
                            },
                        shape = RoundedCornerShape(innerPillCorner),
                        color = if (isSelected) theme.colors.surfaceElevated else Color.Transparent,
                        border = if (isSelected && theme.isDarkAppearance) {
                            BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassBorder)
                        } else {
                            null
                        },
                        shadowElevation = if (isSelected && !theme.isDarkAppearance) {
                            theme.elevation.cardSubtle.elevation
                        } else {
                            0.dp
                        },
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable {
                                    if (!isSelected) {
                                        TvHaptics.perform(view, TvHapticCue.Selection)
                                        onSelectTab(tab)
                                    }
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(theme.hairlineBorder, Alignment.CenterVertically),
                        ) {
                            TvIconView(
                                icon = rootTabTvIcon(tab),
                                size = iconSize,
                                tint = contentColor,
                            )
                            Text(
                                text = label,
                                style = theme.typography.captionMetric.textStyle.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = contentColor,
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
