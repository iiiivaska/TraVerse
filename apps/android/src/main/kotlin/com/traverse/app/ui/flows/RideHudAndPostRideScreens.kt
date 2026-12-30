package com.traverse.app.ui.flows

import android.content.ComponentCallbacks
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.res.painterResource
import com.traverse.app.R
import com.traverse.app.ui.model.ThenManeuverIconKind
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.stateDescription
import kotlin.coroutines.resume
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.traverse.app.di.OverviewBasemapExtractor
import com.traverse.app.di.TraVerseWorldMapLibreBootstrap
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.Cartography35Assets
import com.traverse.app.ui.components.LiveMapHost
import com.traverse.app.ui.components.LocalMapHost
import com.traverse.app.ui.components.FogUnionGeometry
import com.traverse.app.ui.components.SparseFogUnionBuilder
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.components.TraVerseOsmAttributionBadge
import com.traverse.app.ui.components.offlineWorldStyle
import com.traverse.app.ui.components.strongBorder
import com.traverse.app.ui.io.PostcardGeometryLayout
import com.traverse.app.ui.model.HudBannerDirection
import com.traverse.app.ui.model.MapSignalHudProjection
import com.traverse.app.ui.model.PostRideDisplayProjection
import com.traverse.app.ui.model.RideHudDisplayProjection
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.TvThemeProvider
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHaptics
import com.traverse.designsystem.components.TvHoldActionButton
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.components.TvLeaderRow
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvMotion
import com.traverse.designsystem.components.TvOverlayBadge
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvSecondaryButton
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.components.TvWarningActionCard
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvColorTokens
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.designsystem.generated.TvVisualPreset
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.presentation.ride.RideRecordingPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.FeatureCollection

internal object ActiveRideHudPolicy {
    const val RAIN_LOCK_UNLOCK_HOLD_MS: Int = 1_000
    const val FINISH_HOLD_MS: Int = 1_500
    const val FINISH_UNDO_WINDOW_SECONDS: Int = 5
    const val FINISH_BUTTON_LABEL_RU: String = "Финиш"
    const val FINISH_HOLD_HINT_RU: String = "Удерживайте 1,5 с"
    const val HERO_SPEED_SCALE_MULTIPLIER: Float = 1.25f

    fun resolvePauseButtonColors(theme: TvTheme): Pair<Color, Color> =
        if (theme.isDarkAppearance) {
            theme.colors.surfaceElevated to theme.colors.inkPrimary
        } else {
            theme.colors.inkPrimary to theme.colors.inkInverse
        }

    fun resolveClimbColor(gradePercent: Double, colors: TvColorTokens): Color = when {
        gradePercent >= 8.0 -> colors.hudClimbHigh
        gradePercent >= 4.0 -> colors.hudClimbMed
        else -> colors.hudClimbLow
    }

    fun formatClimbSummaryRu(gradePercent: Double, remainingMeters: Int?): String {
        val gradeText = TraVerseUiProjector.formatDecimalCommaRu(gradePercent, 1)
        return if (remainingMeters != null && remainingMeters > 0) {
            "Подъём · +$gradeText% · осталось $remainingMeters м"
        } else {
            "Подъём · +$gradeText%"
        }
    }
}

/**
 * TraVerse 2.0 0.4s Glance Active Ride HUD:
 * - 100% Opaque surfaces (surfaceHudBase / surfaceHudCard, ZERO glass/blur!)
 * - Tab Bar hidden
 * - 64sp Oswald Bold tabular speed + 30sp Oswald Bold maneuver banner
 * - Contextual GPS weak-signal bar (ONLY when GPS lost > 5s)
 * - Contextual Climb card (ONLY when grade >= 3%)
 * - Glove-sized 64dp Pause/Resume + 1.5s Hold-to-Finish with 5s Undo + Rain Lock (1s hold-to-unlock)
 */
@Composable
fun RideHudActiveSunlightScreen(
    hud: RideHudDisplayProjection,
    onTogglePauseResume: () -> Unit,
    onOpenGpsLostTunnel: () -> Unit,
    onFinishRide: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleNightHud: (() -> Unit)? = null,
    onToggleVoiceGuidance: () -> Unit = {},
    signalHud: MapSignalHudProjection = MapSignalHudProjection(),
    onRecenterInHud: () -> Unit = {},
    initialShowMapOverlay: Boolean = false,
) {
    val theme = LocalTvTheme.current
    val fontScale = LocalDensity.current.fontScale
    val view = LocalView.current
    var rainLocked by remember { mutableStateOf(false) }
    var showMapOverlay by remember(initialShowMapOverlay) { mutableStateOf(initialShowMapOverlay) }
    var finishUndoRemainingSec by remember { mutableIntStateOf(0) }
    var leftMetricCycleIdx by remember { mutableIntStateOf(0) }

    LaunchedEffect(hud.isRerouting) {
        if (hud.isRerouting) {
            TvHaptics.perform(view, TvHapticCue.LightImpact)
        }
    }

    BackHandler(enabled = rainLocked) {
        // Swallow wet-screen back gestures while Rain Lock is enabled.
    }

    LaunchedEffect(finishUndoRemainingSec) {
        if (finishUndoRemainingSec <= 0) return@LaunchedEffect
        var remaining = finishUndoRemainingSec
        while (remaining > 0) {
            delay(1_000L)
            remaining -= 1
            if (remaining <= 0) {
                finishUndoRemainingSec = 0
                onFinishRide()
            } else {
                finishUndoRemainingSec = remaining
            }
        }
    }

    val bannerIcon = when (hud.bannerDirection) {
        HudBannerDirection.TURN_RIGHT -> TvIcon.TurnRight
        HudBannerDirection.TURN_LEFT -> TvIcon.TurnLeft
        HudBannerDirection.STRAIGHT -> TvIcon.Straight
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceHudBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        // 1. Top Maneuver Banner (rerouting amber / Odin street-name maneuver / quiet free-ride strip)
        if (hud.isRerouting) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchHudPrimary + theme.metrics.spacingMd),
                shape = RoundedCornerShape(theme.metrics.radiusXl),
                color = theme.colors.accentAmber,
                shadowElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                ) {
                    TvIconView(
                        icon = TvIcon.Refresh,
                        size = theme.metrics.spacing2xl,
                        tint = theme.colors.inkOnAccent,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        Text(
                            text = "Перестраиваю маршрут…",
                            style = theme.typography.sectionTitle.textStyle,
                            color = theme.colors.inkOnAccent,
                            maxLines = 1,
                        )
                        Text(
                            text = "Офлайн-перерасчёт маршрута",
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkOnAccent,
                            maxLines = 1,
                        )
                    }
                    HudMapToggleButton(
                        isMapVisible = showMapOverlay,
                        enabled = !rainLocked,
                        onClick = { showMapOverlay = !showMapOverlay },
                        onDarkBanner = false,
                    )
                }
            }
        } else if (hud.hasPlannedRoute) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = theme.metrics.touchHudPrimary + theme.metrics.spacingMd),
                    shape = RoundedCornerShape(theme.metrics.radiusCard),
                    color = theme.colors.hudManeuverBg,
                    shadowElevation = 0.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                    ) {
                        TvIconView(
                            icon = bannerIcon,
                            size = theme.metrics.touchMin,
                            tint = theme.colors.hudManeuverArrow,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                        ) {
                            Text(
                                text = hud.hudManeuverCleanDistanceText,
                                style = theme.typography.hudManeuverDistance.resolvedForFontScale(fontScale),
                                color = theme.colors.hudManeuverInk,
                            )
                            Text(
                                text = hud.hudManeuverCleanInstructionText,
                                style = theme.typography.bodyPrimary.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = theme.colors.hudManeuverInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        HudMapToggleButton(
                            isMapVisible = showMapOverlay,
                            enabled = !rainLocked,
                            onClick = { showMapOverlay = !showMapOverlay },
                            onDarkBanner = true,
                        )
                    }
                }
                // Compact 34dp second maneuver pill strictly when thenManeuver != null (high-contrast in Sunlight HUD)
                val thenText = hud.thenManeuverText
                if (!thenText.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier
                            .height(theme.metrics.spacing3xl + theme.strongBorder),
                        shape = RoundedCornerShape(theme.metrics.radiusPill),
                        color = if (theme.isOpaqueSurfaceRequired) theme.colors.surfaceInversePill else theme.colors.surfaceHudCard,
                        border = BorderStroke(
                            width = if (theme.isOpaqueSurfaceRequired) theme.strongBorder else theme.hairlineBorder,
                            color = if (theme.isOpaqueSurfaceRequired) theme.colors.borderStrong else theme.colors.borderSubtle,
                        ),
                        shadowElevation = 0.dp,
                    ) {
                        val thenTint = if (theme.isOpaqueSurfaceRequired) theme.colors.inkInverse else theme.colors.accentPrimary
                        val thenTextColor = if (theme.isOpaqueSurfaceRequired) theme.colors.inkInverse else theme.colors.inkPrimary
                        Row(
                            modifier = Modifier
                                .padding(horizontal = theme.metrics.spacingMd),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                        ) {
                            val thenIconSize = theme.metrics.spacingMd + theme.strongBorder
                            when (hud.thenManeuverIcon) {
                                ThenManeuverIconKind.ROUNDABOUT -> Icon(
                                    painter = painterResource(id = R.drawable.ic_nav_roundabout),
                                    contentDescription = null,
                                    modifier = Modifier.size(thenIconSize),
                                    tint = thenTint,
                                )
                                ThenManeuverIconKind.TURN_LEFT -> TvIconView(
                                    icon = TvIcon.TurnLeft,
                                    size = thenIconSize,
                                    tint = thenTint,
                                )
                                ThenManeuverIconKind.TURN_RIGHT -> TvIconView(
                                    icon = TvIcon.TurnRight,
                                    size = thenIconSize,
                                    tint = thenTint,
                                )
                                ThenManeuverIconKind.U_TURN -> TvIconView(
                                    icon = TvIcon.Undo,
                                    size = thenIconSize,
                                    tint = thenTint,
                                )
                                ThenManeuverIconKind.STRAIGHT,
                                null,
                                -> TvIconView(
                                    icon = TvIcon.Straight,
                                    size = thenIconSize,
                                    tint = thenTint,
                                )
                            }
                            Text(
                                text = thenText,
                                style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = thenTextColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        } else {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceHudCard,
                shadowElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingSm),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f, fill = false),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(theme.metrics.spacingSm)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        hud.isAutoPaused -> theme.colors.accentAmber
                                        hud.isPaused -> theme.colors.wearSoon
                                        else -> theme.colors.wearOk
                                    },
                                ),
                        )
                        Column {
                            Text(
                                text = when {
                                    hud.phase == RideRecordingPhase.FINALIZING -> "Сохранение"
                                    hud.isAutoPaused -> "Автопауза"
                                    hud.isPaused -> "Пауза"
                                    else -> hud.hudManeuverCleanDistanceText
                                },
                                style = theme.typography.bodySecondary.textStyle,
                                color = theme.colors.inkPrimary,
                            )
                            if (!hud.isPaused && !hud.isAutoPaused) {
                                hud.recordingGuidanceNote?.let { note ->
                                    Text(
                                        text = note,
                                        style = theme.typography.bodyCaption.textStyle,
                                        color = theme.colors.inkSecondary,
                                    )
                                }
                            }
                        }
                    }
                    HudMapToggleButton(
                        isMapVisible = showMapOverlay,
                        enabled = !rainLocked,
                        onClick = { showMapOverlay = !showMapOverlay },
                        onDarkBanner = false,
                    )
                }
            }
        }

        // Optional split live MapLibre preview panel (with Heading-Up + crisp Sunlight border)
        if (showMapOverlay) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(theme.metrics.radiusCard),
                color = theme.mapFog.land,
                border = BorderStroke(
                    width = if (theme.isOpaqueSurfaceRequired) theme.strongBorder else theme.hairlineBorder,
                    color = if (theme.isOpaqueSurfaceRequired) theme.colors.borderStrong else theme.colors.borderSubtle,
                ),
                shadowElevation = 0.dp,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AtlasMapBackdrop(style = AtlasBackdropStyle.SUNLIGHT_NAVIGATION)
                    val autoRecenterText = signalHud.autoRecenterPillText
                    if (!autoRecenterText.isNullOrBlank()) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = theme.metrics.spacingMd)
                                .semantics { role = Role.Button },
                            shape = RoundedCornerShape(theme.metrics.radiusPill),
                            color = theme.colors.hudManeuverBg,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clickable(enabled = !rainLocked, onClick = onRecenterInHud)
                                    .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingSm),
                                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TvIconView(
                                    icon = TvIcon.Compass,
                                    size = theme.metrics.spacingLg,
                                    tint = theme.colors.hudManeuverArrow,
                                )
                                Text(
                                    text = autoRecenterText,
                                    style = theme.typography.captionMetric.textStyle,
                                    color = theme.colors.hudManeuverInk,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Contextual GPS weak-signal bar (ONLY shown when GPS lost > 5s)
        if (hud.isGpsWeakOrLost) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !rainLocked, onClick = onOpenGpsLostTunnel),
                shape = RoundedCornerShape(theme.metrics.radiusMd),
                color = theme.colors.surfaceHudCard,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvIconView(
                        icon = TvIcon.SignalLost,
                        size = theme.metrics.spacingLg,
                        tint = theme.colors.accentTimerRed,
                    )
                    Text(
                        text = "Слабый сигнал GPS — запись продолжится на выезде",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkPrimary,
                        maxLines = 2,
                    )
                }
            }
        }

        if (!hud.errorMessage.isNullOrBlank()) {
            TvToast(message = hud.errorMessage, tone = TvToastTone.Error)
        }

        // 3. TraVerse 3.0 Sunlight Telemetry Cockpit (21:1 pure inkPrimary on surfaceHudCard + crisp 1.5dp border)
        val baseHeroSpeedStyle = theme.typography.hudSpeedHero.resolvedForFontScale(fontScale)
        val scaledHeroSpeedStyle = if (showMapOverlay) {
            baseHeroSpeedStyle
        } else {
            baseHeroSpeedStyle.copy(
                fontSize = baseHeroSpeedStyle.fontSize * ActiveRideHudPolicy.HERO_SPEED_SCALE_MULTIPLIER,
                lineHeight = baseHeroSpeedStyle.lineHeight * ActiveRideHudPolicy.HERO_SPEED_SCALE_MULTIPLIER,
            )
        }
        val hudCardBorder = BorderStroke(
            width = if (theme.isOpaqueSurfaceRequired) theme.strongBorder else theme.hairlineBorder,
            color = if (theme.isOpaqueSurfaceRequired) theme.colors.borderStrong else theme.colors.borderSubtle,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusCard),
            color = theme.colors.surfaceHudCard,
            border = hudCardBorder,
            shadowElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = theme.metrics.spacingLg,
                        vertical = if (showMapOverlay) theme.metrics.spacingMd else theme.metrics.spacing2xl,
                    ),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Text(
                            text = hud.hudSpeedCleanText,
                            style = scaledHeroSpeedStyle,
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            text = "км/ч",
                            style = theme.typography.bodySecondary.textStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = theme.colors.inkSecondary,
                            modifier = Modifier.padding(bottom = theme.metrics.spacingSm),
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        if (hud.isAutoPaused) {
                            Surface(
                                shape = RoundedCornerShape(theme.metrics.radiusPill),
                                color = theme.colors.statusWarnSoft,
                                border = BorderStroke(theme.hairlineBorder, theme.colors.statusWarn),
                            ) {
                                Text(
                                    text = "Автопауза",
                                    style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                    color = theme.colors.statusWarn,
                                    modifier = Modifier.padding(
                                        horizontal = theme.metrics.spacingSm,
                                        vertical = theme.strongBorder,
                                    ),
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(theme.metrics.radiusPill),
                            color = theme.colors.accentSecondarySoft,
                        ) {
                            val hudHexCount = hud.hudNewHexesCleanText.filter { it.isDigit() }.toIntOrNull() ?: 0
                            Text(
                                text = "+${TraVerseUiProjector.russianHexNounPhrase(hudHexCount)}",
                                style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.Bold),
                                color = theme.colors.accentSecondary,
                                modifier = Modifier.padding(
                                    horizontal = theme.metrics.spacingMd,
                                    vertical = theme.metrics.spacingXs,
                                ),
                            )
                        }
                    }
                }

                // Compact 3-up Sunlight Telemetry Row (Дистанция · Время · Набор)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !rainLocked) {
                            TvHaptics.perform(view, TvHapticCue.Selection)
                            leftMetricCycleIdx = (leftMetricCycleIdx + 1) % 2
                        }
                        .semantics {
                            role = Role.Button
                            contentDescription = "Метрики заезда"
                        },
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    val (firstLabel, firstVal) = when (leftMetricCycleIdx % 2) {
                        1 -> "Средняя" to hud.averageSpeedKmhText
                        else -> "Дистанция" to hud.hudDistanceCleanText
                    }
                    HudCompactMetricColumn(
                        value = firstVal,
                        label = firstLabel,
                        fontScale = fontScale,
                        modifier = Modifier.weight(1f),
                    )
                    HudCompactMetricColumn(
                        value = hud.hudElapsedCleanText,
                        label = "Время",
                        fontScale = fontScale,
                        modifier = Modifier.weight(1f),
                    )
                    HudCompactMetricColumn(
                        value = hud.elevationGainMetersText,
                        label = "Набор",
                        fontScale = fontScale,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // 4. Contextual Climb Card (ONLY shown when grade >= 3%)
        val climbGrade = hud.activeClimbGradePercent
        if (climbGrade != null && climbGrade >= 3.0) {
            val climbColor = ActiveRideHudPolicy.resolveClimbColor(climbGrade, theme.colors)
            val barFill = ((climbGrade / 12.0).toFloat()).coerceIn(0.15f, 1f)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusInnerCard),
                color = theme.colors.surfaceHudCard,
                border = hudCardBorder,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconView(icon = TvIcon.Elevation, size = theme.metrics.spacingLg, tint = climbColor)
                        Text(
                            text = ActiveRideHudPolicy.formatClimbSummaryRu(climbGrade, hud.activeClimbRemainingMeters),
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(theme.metrics.spacingXs + theme.strongBorder)
                            .clip(RoundedCornerShape(theme.metrics.radiusPill))
                            .background(theme.colors.surfaceSunken),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(barFill)
                                .height(theme.metrics.spacingXs + theme.strongBorder)
                                .clip(RoundedCornerShape(theme.metrics.radiusPill))
                                .background(climbColor),
                        )
                    }
                }
            }
        }

        if (!showMapOverlay) {
            Spacer(modifier = Modifier.weight(1f))
        }

        // Pending 5s Undo Finish banner
        if (finishUndoRemainingSec > 0) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.hudManeuverBg,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Завершаем заезд (${finishUndoRemainingSec} с)",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.hudManeuverInk,
                    )
                    Text(
                        text = "Отменить завершение",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.hudManeuverArrow,
                        modifier = Modifier
                            .clickable {
                                TvHaptics.perform(view, TvHapticCue.LightImpact)
                                finishUndoRemainingSec = 0
                            }
                            .padding(vertical = theme.metrics.spacingXs),
                    )
                }
            }
        }

        // 6. Bottom Thumb Zone: Rain Lock + Voice row above 64dp Pause & Hold-to-Finish
        if (rainLocked) {
            TvHoldActionButton(
                title = "Удерживайте · Разблокировать",
                holdingTitle = "Разблокировка…",
                icon = TvIcon.Lock,
                holdDurationMillis = ActiveRideHudPolicy.RAIN_LOCK_UNLOCK_HOLD_MS,
                onConfirm = { rainLocked = false },
            )
        } else if (hud.isSavePending) {
            TvPrimaryButton(
                title = "Повторить сохранение",
                onClick = onFinishRide,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                HudUtilityButton(
                    icon = TvIcon.RainDrop,
                    label = "Защита от дождя",
                    active = false,
                    onClick = {
                        TvHaptics.perform(view, TvHapticCue.MediumImpact)
                        rainLocked = true
                    },
                    modifier = Modifier.weight(1f),
                )
                HudUtilityButton(
                    icon = if (hud.isVoiceEnabled) TvIcon.Voice else TvIcon.VoiceMuted,
                    label = if (hud.isVoiceEnabled) "Голос вкл." else "Голос выкл.",
                    active = hud.isVoiceEnabled,
                    onClick = {
                        TvHaptics.perform(view, TvHapticCue.Selection)
                        onToggleVoiceGuidance()
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HudPauseResumeButton(
                    isPaused = hud.isPaused,
                    onClick = {
                        TvHaptics.perform(view, TvHapticCue.MediumImpact)
                        onTogglePauseResume()
                    },
                    modifier = Modifier.weight(0.47f),
                )
                if (hud.canFinishRide) {
                    HudDangerHoldFinishButton(
                        title = ActiveRideHudPolicy.FINISH_BUTTON_LABEL_RU,
                        hint = ActiveRideHudPolicy.FINISH_HOLD_HINT_RU,
                        holdingTitle = "Завершаем…",
                        holdDurationMillis = ActiveRideHudPolicy.FINISH_HOLD_MS,
                        enabled = finishUndoRemainingSec == 0,
                        onConfirm = {
                            finishUndoRemainingSec = ActiveRideHudPolicy.FINISH_UNDO_WINDOW_SECONDS
                        },
                        modifier = Modifier.weight(0.53f),
                    )
                }
            }
        }
    }
}

@Composable
private fun HudCompactMetricColumn(
    value: String,
    label: String,
    fontScale: Float,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(theme.hairlineBorder),
    ) {
        Text(
            text = value,
            style = theme.typography.metricInline.resolvedForFontScale(fontScale).copy(fontWeight = FontWeight.Bold),
            color = theme.colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = label,
            style = theme.typography.captionMetric.textStyle,
            color = theme.colors.inkSecondary,
        )
    }
}

@Composable
private fun HudMapToggleButton(
    isMapVisible: Boolean,
    onClick: () -> Unit,
    onDarkBanner: Boolean,
    enabled: Boolean = true,
) {
    val theme = LocalTvTheme.current
    val bgColor = if (onDarkBanner) {
        theme.colors.hudManeuverInk.copy(alpha = 0.14f)
    } else {
        theme.colors.surfaceElevated
    }
    val fgColor = if (onDarkBanner) theme.colors.hudManeuverInk else theme.colors.inkPrimary

    Surface(
        modifier = Modifier
            .heightIn(min = theme.metrics.touchMin)
            .semantics {
                role = Role.Button
                contentDescription = if (isMapVisible) "Скрыть карту" else "Показать карту"
            },
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = bgColor,
    ) {
        Row(
            modifier = Modifier
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvIconView(icon = TvIcon.Map, size = theme.metrics.spacingLg, tint = fgColor)
            Text(
                text = if (isMapVisible) "Скрыть" else "Карта",
                style = theme.typography.captionMetric.textStyle,
                color = fgColor,
            )
        }
    }
}

@Composable
private fun HudUtilityButton(
    icon: TvIcon,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    Surface(
        modifier = modifier
            .heightIn(min = theme.metrics.touchMin)
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = theme.colors.surfaceSunken,
        border = BorderStroke(
            width = theme.hairlineBorder,
            color = if (active) theme.colors.accentPrimary.copy(alpha = 0.40f) else theme.colors.borderSubtle,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchMin)
                .clickable(onClick = onClick)
                .padding(horizontal = theme.metrics.spacingSm),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvIconView(
                icon = icon,
                size = theme.metrics.spacingLg + theme.strongBorder,
                tint = if (active) theme.colors.accentPrimary else theme.colors.inkSecondary,
            )
            Text(
                text = label,
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HudPauseResumeButton(
    isPaused: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val (buttonBg, buttonFg) = ActiveRideHudPolicy.resolvePauseButtonColors(theme)
    val buttonBorder = if (theme.isDarkAppearance) {
        BorderStroke(theme.hairlineBorder, theme.colors.borderControl)
    } else {
        null
    }
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = TvMotion.hudPauseToggle.toSpringSpec(),
        label = "hudPauseScale",
    )

    Surface(
        modifier = modifier
            .heightIn(min = theme.metrics.touchHudPrimary)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = buttonBg,
        border = buttonBorder,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchHudPrimary)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
                .padding(horizontal = theme.metrics.spacingSm),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvIconView(
                icon = if (isPaused) TvIcon.Play else TvIcon.Pause,
                size = theme.metrics.spacing2xl,
                tint = buttonFg,
            )
            Text(
                text = if (isPaused) "Продолжить" else "Пауза",
                style = theme.typography.buttonLabel.textStyle,
                color = buttonFg,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun HudDangerHoldFinishButton(
    title: String,
    hint: String,
    holdingTitle: String,
    holdDurationMillis: Int,
    enabled: Boolean,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnConfirm by rememberUpdatedState(onConfirm)
    var isHolding by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }

    val baseBg = if (theme.isOpaqueSurfaceRequired) {
        theme.colors.surfacePrimary
    } else {
        theme.colors.statusDangerSoft
    }
    val dangerInk = theme.colors.statusDanger
    val borderWidth = if (theme.isOpaqueSurfaceRequired) theme.strongBorder else theme.hairlineBorder
    val scale by animateFloatAsState(
        targetValue = if (isHolding) 0.97f else 1f,
        animationSpec = TvMotion.hudPauseToggle.toSpringSpec(),
        label = "hudDangerHoldScale",
    )

    Surface(
        modifier = modifier
            .heightIn(min = theme.metrics.touchHudPrimary)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .semantics {
                role = Role.Button
                contentDescription = "$title. $hint"
                if (isHolding) {
                    stateDescription = "${(progress.value * 100f).toInt()}%"
                }
                if (enabled) {
                    onLongClick(label = title) {
                        TvHaptics.perform(view, TvHapticCue.HeavyImpact)
                        latestOnConfirm()
                        true
                    }
                }
            },
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = baseBg,
        border = BorderStroke(borderWidth, dangerInk),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchHudPrimary)
                .pointerInput(holdDurationMillis) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        if (!latestEnabled) return@awaitEachGesture
                        isHolding = true
                        TvHaptics.perform(view, TvHapticCue.LightImpact)
                        val holdJob = scope.launch {
                            progress.snapTo(0f)
                            progress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = holdDurationMillis.coerceAtLeast(250),
                                    easing = LinearEasing,
                                ),
                            )
                            if (isHolding && latestEnabled) {
                                TvHaptics.perform(view, TvHapticCue.HeavyImpact)
                                isHolding = false
                                latestOnConfirm()
                            }
                        }
                        waitForUpOrCancellation()
                        isHolding = false
                        holdJob.cancel()
                        scope.launch { progress.snapTo(0f) }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (progress.value > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(dangerInk.copy(alpha = 0.22f)),
                )
            }
            Column(
                modifier = Modifier.padding(
                    horizontal = theme.metrics.spacingSm,
                    vertical = theme.metrics.spacingXs,
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvIconView(
                        icon = TvIcon.FinishFlag,
                        size = theme.metrics.spacingLg,
                        tint = dangerInk,
                    )
                    Text(
                        text = title,
                        style = theme.typography.buttonLabel.textStyle.copy(fontWeight = FontWeight.SemiBold),
                        color = dangerInk,
                    )
                }
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = hint,
                        modifier = Modifier
                            .graphicsLayer { alpha = if (isHolding) 0f else 1f }
                            .clearAndSetSemantics { },
                        style = theme.typography.captionMetric.textStyle,
                        color = dangerInk,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = holdingTitle,
                        modifier = Modifier
                            .graphicsLayer { alpha = if (isHolding) 1f else 0f }
                            .clearAndSetSemantics { },
                        style = theme.typography.captionMetric.textStyle,
                        color = dangerInk,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
fun RideHudGpsLostTunnelScreen(
    hud: RideHudDisplayProjection,
    onFinishRide: () -> Unit,
    onReturnToActiveHud: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceHudBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceHudCard,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingLg),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvIconView(
                    icon = TvIcon.SignalLost,
                    size = theme.metrics.spacing2xl,
                    tint = theme.colors.accentTimerRed,
                )
                Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs)) {
                    Text(
                        text = if (hud.isSavePending) "Пауза" else "Слабый сигнал GPS",
                        style = theme.typography.sectionTitle.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                    Text(
                        text = if (hud.isSavePending) {
                            hud.errorMessage ?: "Не удалось сохранить заезд."
                        } else {
                            "Поездка не прерывается — трек автоматически продолжится на выезде из тоннеля."
                        },
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(theme.metrics.radiusXl)),
        ) {
            AtlasMapBackdrop(style = AtlasBackdropStyle.GPS_LOST_TUNNEL)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            TvSecondaryButton(
                title = "Назад к экрану",
                onClick = onReturnToActiveHud,
                modifier = Modifier.weight(1f),
            )
            TvPrimaryButton(
                title = if (hud.isSavePending) "Сохранить" else "Завершить",
                onClick = onFinishRide,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun PostRideAntiCheatQuarantineScreen(
    summary: PostRideDisplayProjection,
    onKeepTrim: () -> Unit,
    onOverrideDescent: () -> Unit,
    onSaveAndOpenShareCard: () -> Unit,
    onBackToAtlas: () -> Unit,
    modifier: Modifier = Modifier,
    rideSegments: List<TrackSegment> = emptyList(),
    rideUnlockedHexIds: Set<HexId> = emptySet(),
    maskedPrivacyZones: List<com.traverse.domain.model.PrivacyZone> = emptyList(),
    primaryPrivacyRadiusLabel: String? = null,
    isPrivacyMaskApplied: Boolean = false,
    onUpdateRideTitle: (String) -> Unit = {},
    onOpenGarage: () -> Unit = {},
) {
    val theme = LocalTvTheme.current
    val fontScale = LocalDensity.current.fontScale
    val host = LocalMapHost.current
    var trimConfirmed by remember { mutableStateOf(false) }
    var draftTitle by remember(summary.rideId, summary.rideTitle) { mutableStateOf(summary.rideTitle) }
    val showPrivacyShield = isPrivacyMaskApplied && (summary.activePrivacyZoneCount > 0 || maskedPrivacyZones.isNotEmpty())
    val privacyShieldLabel = if (!primaryPrivacyRadiusLabel.isNullOrBlank()) {
        "Дом скрыт · $primaryPrivacyRadiusLabel"
    } else {
        "Дом скрыт"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceCanvas),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.95f),
        ) {
            if (host != null && rideSegments.isNotEmpty()) {
                var attributionHeightPx by remember { mutableIntStateOf(0) }
                RideDetailLiveMapLibreView(
                    host = host,
                    displaySegments = rideSegments,
                    scrubCoordinate = null,
                    unlockedHexIds = rideUnlockedHexIds,
                    maskedPrivacyZones = maskedPrivacyZones,
                    allowSegmentFallback = !isPrivacyMaskApplied,
                    bottomOverlayHeightPx = attributionHeightPx,
                )
                TraVerseOsmAttributionBadge(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .onSizeChanged { attributionHeightPx = it.height }
                        .padding(theme.metrics.spacingSm),
                )
            } else {
                AtlasMapBackdrop(
                    style = if (summary.hasQuarantinedTail) {
                        AtlasBackdropStyle.QUARANTINE_TAIL
                    } else {
                        AtlasBackdropStyle.STANDARD_QUEST
                    },
                )
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                shape = RoundedCornerShape(theme.metrics.radiusPill),
                color = theme.colors.surfaceGlass,
                border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassBorder),
            ) {
                Row(
                    modifier = Modifier
                        .clickable(onClick = onBackToAtlas)
                        .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvIconView(icon = TvIcon.Back, size = theme.metrics.spacingLg, tint = theme.colors.inkPrimary)
                    Text(
                        text = "На карту",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                }
            }

            // TraVerse 3.0 Privacy Zone Shield Badge on bottom-right of Post-Ride map (shown strictly when masking is applied)
            if (showPrivacyShield) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                    shape = RoundedCornerShape(theme.metrics.radiusPill),
                    color = theme.colors.surfaceGlass,
                    border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassBorder),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingXs + theme.strongBorder),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconView(icon = TvIcon.Shield, size = theme.metrics.spacingLg, tint = theme.colors.statusOk)
                        Text(
                            text = privacyShieldLabel,
                            style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.15f),
            shape = RoundedCornerShape(
                topStart = theme.metrics.radiusSheet,
                topEnd = theme.metrics.radiusSheet,
                bottomStart = 0.dp,
                bottomEnd = 0.dp,
            ),
            color = theme.colors.surfacePrimary,
            border = if (theme.isDarkAppearance) BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassBorder) else null,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(theme.metrics.spacingLg),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                if (!summary.hasQuarantinedTail) {
                    // TraVerse 3.0 Post-Ride Celebration Summary
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Отличный заезд!",
                            style = theme.typography.titleScreen.textStyle,
                            color = theme.colors.inkPrimary,
                        )
                        if (!summary.selectedBikeLabel.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(theme.metrics.radiusPill),
                                color = theme.colors.surfaceSunken,
                                border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
                            ) {
                                Row(
                                    modifier = Modifier.padding(
                                        horizontal = theme.metrics.spacingMd,
                                        vertical = theme.metrics.spacingXs,
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TvIconView(
                                        icon = TvIcon.Bicycle,
                                        size = theme.metrics.spacingLg,
                                        tint = theme.colors.accentPrimary,
                                    )
                                    Text(
                                        text = summary.selectedBikeLabel,
                                        style = theme.typography.captionMetric.textStyle,
                                        color = theme.colors.inkPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    // Hero Distance + Calm AccentSecondary Hexes & City Delta pill
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${summary.distanceKmText.replace('.', ',')} км",
                            style = theme.typography.displayHero.resolvedForFontScale(fontScale),
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                        )
                        Surface(
                            shape = RoundedCornerShape(theme.metrics.radiusChip),
                            color = theme.colors.accentSecondarySoft,
                        ) {
                            Text(
                                text = "+${TraVerseUiProjector.russianHexNounPhrase(summary.unlockedHexCount)}" +
                                    (summary.cityDeltaText?.let { " · $it" }.orEmpty()),
                                style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.Bold),
                                color = theme.colors.accentSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(
                                    horizontal = theme.metrics.spacingMd,
                                    vertical = theme.metrics.spacingSm,
                                ),
                            )
                        }
                    }

                    // Clean 3-up metrics (В пути · Средняя · Набор)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    ) {
                        PostRideMetricTile(
                            value = summary.activeDurationText,
                            label = "В пути",
                            accent = false,
                            fontScale = fontScale,
                            modifier = Modifier.weight(1f),
                        )
                        PostRideMetricTile(
                            value = summary.averageSpeedKmhText,
                            label = "Средняя",
                            accent = false,
                            fontScale = fontScale,
                            modifier = Modifier.weight(1f),
                        )
                        PostRideMetricTile(
                            value = summary.elevationGainMetersText,
                            label = "Набор",
                            accent = false,
                            fontScale = fontScale,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // Inline branded ride title editor (surface.sunken, R: 16dp)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        Text(
                            text = "Название заезда",
                            style = theme.typography.captionMetric.textStyle,
                            color = theme.colors.inkSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = draftTitle,
                                onValueChange = { draftTitle = it },
                                placeholder = {
                                    Text(
                                        text = "Например: Утренний круг",
                                        style = theme.typography.bodySecondary.textStyle,
                                    )
                                },
                                shape = RoundedCornerShape(theme.metrics.radiusButtonLg),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = theme.colors.surfaceSunken,
                                    unfocusedContainerColor = theme.colors.surfaceSunken,
                                    focusedBorderColor = theme.colors.accentPrimary,
                                    unfocusedBorderColor = theme.colors.borderSubtle,
                                ),
                                singleLine = true,
                                textStyle = theme.typography.bodyPrimary.textStyle,
                                modifier = Modifier.weight(1f),
                            )
                            if (draftTitle.trim().isNotEmpty() && draftTitle.trim() != summary.rideTitle.trim()) {
                                Surface(
                                    modifier = Modifier
                                        .heightIn(min = theme.metrics.touchMin)
                                        .semantics { role = Role.Button },
                                    shape = RoundedCornerShape(theme.metrics.radiusButtonLg),
                                    color = theme.colors.accentPrimary,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clickable { onUpdateRideTitle(draftTitle.trim()) }
                                            .padding(horizontal = theme.metrics.spacingMd),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        TvIconView(
                                            icon = TvIcon.Check,
                                            size = theme.metrics.spacingXl,
                                            tint = theme.colors.inkOnAccent,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!summary.overdueMaintenanceAlert.isNullOrBlank()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics {
                                    role = Role.Button
                                    contentDescription = "Открыть гараж: ${summary.overdueMaintenanceAlert}"
                                },
                            shape = RoundedCornerShape(theme.metrics.radiusButtonLg),
                            color = theme.colors.statusWarnSoft,
                            border = BorderStroke(theme.hairlineBorder, theme.colors.statusWarn.copy(alpha = 0.45f)),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = theme.metrics.touchMin)
                                    .clickable(onClick = onOpenGarage)
                                    .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingMd),
                                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TvIconView(
                                    icon = TvIcon.Wrench,
                                    size = theme.metrics.spacingLg,
                                    tint = theme.colors.statusWarn,
                                )
                                Text(
                                    text = summary.overdueMaintenanceAlert,
                                    style = theme.typography.bodySecondary.textStyle.copy(fontWeight = FontWeight.Medium),
                                    color = theme.colors.inkPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "›",
                                    style = theme.typography.sectionTitle.textStyle,
                                    color = theme.colors.statusWarn,
                                )
                            }
                        }
                    }

                    if (summary.unlockedAchievementTitles.isNotEmpty()) {
                        TvToast(
                            message = "Новое достижение: ${summary.unlockedAchievementTitles.first()}",
                            tone = TvToastTone.Success,
                        )
                    } else if (summary.isDescentOverridden) {
                        TvToast(
                            message = "Спуск подтверждён — участки восстановлены на карте",
                            tone = TvToastTone.Info,
                        )
                    }
                } else {
                    Text(
                        text = "Итог поездки",
                        style = theme.typography.titleScreen.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                    Text(
                        text = "${summary.distanceKmText.replace('.', ',')} км · +${summary.unlockedHexCount} новых участков",
                        style = theme.typography.metricInline.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                    TvWarningActionCard(
                        title = "Найден быстрый участок трека",
                        message = summary.quarantinedMessage,
                        primaryActionLabel = "Оставить обрезку",
                        secondaryActionLabel = "Это был спуск",
                        onPrimaryAction = {
                            trimConfirmed = true
                            onKeepTrim()
                        },
                        onSecondaryAction = {
                            trimConfirmed = false
                            onOverrideDescent()
                        },
                    )
                    if (trimConfirmed) {
                        TvToast(
                            message = "Обрезка сохранена — быстрый участок исключён",
                            tone = TvToastTone.Success,
                        )
                    }
                }

                if (!summary.errorMessage.isNullOrBlank()) {
                    TvToast(message = summary.errorMessage, tone = TvToastTone.Error)
                }

                TraVerse20PrimaryActionButton(
                    title = "Открытка 9:16",
                    onClick = {
                        val trimmed = draftTitle.trim()
                        if (trimmed.isNotEmpty() && trimmed != summary.rideTitle.trim()) {
                            onUpdateRideTitle(trimmed)
                        }
                        onSaveAndOpenShareCard()
                    },
                    isLoading = summary.isPreparingExport,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun PostRideMetricTile(
    value: String,
    label: String,
    accent: Boolean,
    fontScale: Float,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(theme.metrics.radiusMd),
        color = theme.colors.surfaceElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
        ) {
            Text(
                text = value,
                style = theme.typography.metricInline.resolvedForFontScale(fontScale),
                color = if (accent) theme.colors.accentPrimary else theme.colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = label,
                style = theme.typography.captionMetric.textStyle,
                color = theme.colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun PostRideShareCardPrivacyZoneScreen(
    summary: PostRideDisplayProjection,
    shareStatusMessage: String?,
    shareStatusTone: TvToastTone,
    onSharePostcard: () -> Unit,
    onBackToAtlas: () -> Unit,
    modifier: Modifier = Modifier,
    exportPreview: UnifiedExportSnapshot? = null,
    onMapSnapshotCaptured: ((Bitmap) -> Unit)? = null,
    selectedPreset: TvVisualPreset? = null,
    onSelectPreset: ((TvVisualPreset) -> Unit)? = null,
    maskedPrivacyZones: List<com.traverse.domain.model.PrivacyZone> = emptyList(),
    primaryPrivacyRadiusLabel: String? = null,
) {
    val theme = LocalTvTheme.current
    val fontScale = LocalDensity.current.fontScale
    val host = LocalMapHost.current
    val hasActivePrivacyZone = summary.activePrivacyZoneCount > 0 ||
        (exportPreview != null && exportPreview.appliedZoneIds.isNotEmpty())
    val postcardPrivacyLabel = if (!primaryPrivacyRadiusLabel.isNullOrBlank()) {
        "Дом скрыт · $primaryPrivacyRadiusLabel"
    } else {
        "Дом скрыт"
    }
    var localPostcardPreset by remember(theme.preset) {
        mutableStateOf(if (theme.isDarkAppearance) TvVisualPreset.OBSIDIAN else TvVisualPreset.ALABASTER)
    }
    val postcardPreset = selectedPreset ?: localPostcardPreset

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceCanvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        // Header: Back button + Открытка 9:16 (single privacy badge lives inside the postcard itself)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier
                    .size(theme.metrics.touchMin)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Назад"
                    },
                shape = CircleShape,
                color = theme.colors.surfaceSunken,
                border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(onClick = onBackToAtlas),
                    contentAlignment = Alignment.Center,
                ) {
                    TvIconView(
                        icon = TvIcon.Back,
                        size = theme.metrics.spacingXl,
                        tint = theme.colors.inkPrimary,
                    )
                }
            }
            Text(
                text = "Открытка 9:16",
                style = theme.typography.titleScreen.textStyle,
                color = theme.colors.inkPrimary,
                modifier = Modifier.weight(1f),
            )
        }

        // Gallery 9:16 Postcard Frame (Rapha / Leica aesthetic, ZERO debug banners, sharp H3 hexes!)
        TvThemeProvider(preset = postcardPreset, mode = postcardPreset.defaultMode) {
            val posterTheme = LocalTvTheme.current
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(theme.metrics.radiusDock),
                color = posterTheme.colors.surfacePrimary,
                border = BorderStroke(theme.hairlineBorder, posterTheme.colors.surfaceGlassBorder),
                shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.dock.elevation,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (exportPreview != null && host != null) {
                        PostcardLiveMapLibreSnapshot(
                            host = host,
                            snapshot = exportPreview,
                            maskedPrivacyZones = maskedPrivacyZones,
                            onSnapshotCaptured = onMapSnapshotCaptured,
                        )
                    } else if (exportPreview != null) {
                        PostcardMaskedTrackCanvas(
                            snapshot = exportPreview,
                            showPrivacyZoneIndicator = hasActivePrivacyZone,
                        )
                    } else {
                        AtlasMapBackdrop(style = AtlasBackdropStyle.SHARE_POSTCARD)
                    }

                    // Subtle top header bar over map
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        posterTheme.colors.surfacePrimary.copy(alpha = 0.86f),
                                        Color.Transparent,
                                    ),
                                ),
                            )
                            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = summary.rideTitle,
                            style = posterTheme.typography.bodyPrimary.textStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = posterTheme.colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (hasActivePrivacyZone) {
                            Surface(
                                shape = RoundedCornerShape(theme.metrics.radiusPill),
                                color = posterTheme.colors.surfaceGlass.copy(alpha = 0.90f),
                                border = BorderStroke(theme.hairlineBorder, posterTheme.colors.surfaceGlassBorder),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingXs),
                                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TvIconView(icon = TvIcon.Shield, size = theme.metrics.spacingMd + theme.strongBorder, tint = posterTheme.colors.statusOk)
                                    Text(
                                        text = postcardPrivacyLabel,
                                        style = posterTheme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                        color = posterTheme.colors.inkPrimary,
                                    )
                                }
                            }
                        }
                    }

                    // Bottom gallery veil without heavy box — Leica/Rapha stat block + strong scrim so stats never clash with route
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    0.0f to Color.Transparent,
                                    0.28f to posterTheme.colors.surfacePrimary.copy(alpha = 0.86f),
                                    0.58f to posterTheme.colors.surfacePrimary.copy(alpha = 0.98f),
                                    1.0f to posterTheme.colors.surfacePrimary,
                                ),
                            )
                            .padding(
                                start = theme.metrics.spacingXl,
                                end = theme.metrics.spacingXl,
                                top = theme.metrics.spacing3xl + theme.metrics.spacingLg,
                                bottom = theme.metrics.spacingLg,
                            ),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        Text(
                            text = "${summary.distanceKmText.replace('.', ',')} км",
                            style = posterTheme.typography.displayHero.resolvedForFontScale(fontScale),
                            color = posterTheme.colors.inkPrimary,
                            maxLines = 1,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "+${TraVerseUiProjector.russianHexNounPhrase(summary.unlockedHexCount)}",
                                style = posterTheme.typography.metricInline.textStyle.copy(fontWeight = FontWeight.Bold),
                                color = posterTheme.colors.accentSecondary,
                                maxLines = 1,
                            )
                            Text(
                                text = "· ${summary.activeDurationText} · ${summary.elevationGainMetersText}",
                                style = posterTheme.typography.bodySecondary.textStyle,
                                color = posterTheme.colors.inkSecondary,
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = Modifier.height(theme.metrics.spacingXs))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "TraVerse · traverse.bike",
                                style = posterTheme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = posterTheme.colors.inkSecondary,
                                maxLines = 1,
                            )
                            Text(
                                text = PostcardGeometryLayout.OSM_ATTRIBUTION_TEXT,
                                style = posterTheme.typography.captionMetric.textStyle,
                                color = posterTheme.colors.inkTertiary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // Gallery style segmented switcher: Светлая · Alabaster | Ночная · Obsidian
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(theme.metrics.radiusButtonMd))
                .background(theme.colors.surfaceSunken)
                .padding(theme.metrics.spacingXs),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
        ) {
            val styles = listOf(
                TvVisualPreset.ALABASTER to "Светлая · Alabaster",
                TvVisualPreset.OBSIDIAN to "Ночная · Obsidian",
            )
            styles.forEach { (preset, label) ->
                val isSelected = postcardPreset == preset
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(theme.metrics.spacing3xl + theme.metrics.spacingXs)
                        .semantics { role = Role.Tab },
                    shape = RoundedCornerShape(theme.metrics.radiusBadgeSm + theme.strongBorder),
                    color = if (isSelected) theme.colors.surfaceElevated else Color.Transparent,
                    shadowElevation = if (isSelected && !theme.isDarkAppearance) theme.elevation.cardSubtle.elevation else 0.dp,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable {
                                localPostcardPreset = preset
                                onSelectPreset?.invoke(preset)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isSelected) theme.colors.inkPrimary else theme.colors.inkSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (!summary.isSocialShareEligible) {
            TvToast(
                message = "Треки из изолированного хранилища здоровья нельзя публиковать",
                tone = TvToastTone.Error,
            )
        } else if (!shareStatusMessage.isNullOrBlank()) {
            TvToast(message = shareStatusMessage, tone = shareStatusTone)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvSecondaryButton(
                title = "На карту",
                onClick = onBackToAtlas,
                modifier = Modifier.weight(1f),
            )
            TraVerse20PrimaryActionButton(
                title = "Поделиться",
                onClick = onSharePostcard,
                enabled = summary.isSocialShareEligible && summary.hasExportPreview,
                isLoading = summary.isPreparingExport,
                modifier = Modifier.weight(1.6f),
            )
        }
    }
}

@Composable
private fun TraVerse20PrimaryActionButton(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
) {
    val theme = LocalTvTheme.current
    val buttonHeight = theme.metrics.touchMin + theme.metrics.spacingXs + theme.strongBorder
    val effectiveEnabled = enabled && !isLoading
    Surface(
        modifier = modifier
            .heightIn(min = buttonHeight)
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = if (effectiveEnabled || isLoading) theme.colors.accentPrimary else theme.colors.surfaceElevated,
        shadowElevation = 0.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = buttonHeight)
                .clickable(enabled = effectiveEnabled, onClick = onClick)
                .padding(horizontal = theme.metrics.spacingLg),
            contentAlignment = Alignment.Center,
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(theme.metrics.spacingXl),
                    color = theme.colors.inkOnAccent,
                    strokeWidth = theme.strongBorder,
                )
            } else {
                Text(
                    text = title,
                    style = theme.typography.buttonLabel.textStyle,
                    color = if (effectiveEnabled) theme.colors.inkOnAccent else theme.colors.inkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// Fix B9: Real MapLibre map + masked solid 2-layer route snapshot for 9:16 Share Postcard (Cube/Horizon/Vice).
@Composable
private fun PostcardLiveMapLibreSnapshot(
    host: LiveMapHost,
    snapshot: UnifiedExportSnapshot,
    maskedPrivacyZones: List<com.traverse.domain.model.PrivacyZone> = emptyList(),
    onSnapshotCaptured: ((Bitmap) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val theme = LocalTvTheme.current
    val density = LocalDensity.current
    val boundsPaddingPx = remember(density, theme.metrics.spacing3xl) {
        with(density) { theme.metrics.spacing3xl.roundToPx() }
    }
    remember(context) {
        TraVerseWorldMapLibreBootstrap.install(context)
        true
    }
    val worldSnapshot by host.graph.worldMountedPacks.collectAsStateWithLifecycle()
    var overviewTilesFile by remember(context) {
        mutableStateOf(
            OverviewBasemapExtractor.destinationFile(context.noBackupFilesDir)
                .takeIf { it.isFile && it.length() > 0L },
        )
    }
    LaunchedEffect(context) {
        val extracted = withContext(Dispatchers.IO) { OverviewBasemapExtractor.ensureExtracted(context) }
        if (extracted != null && extracted.absolutePath != overviewTilesFile?.absolutePath) {
            overviewTilesFile = extracted
        }
    }

    val trackGeoJson = remember(snapshot.maskedTrackSegments) {
        RideDetailTrackGeoJsonBuilder.buildSegmentsFeatureCollection(snapshot.maskedTrackSegments)
    }
    val trackBounds = remember(snapshot.maskedTrackSegments) {
        RideDetailTrackGeoJsonBuilder.computeBounds(snapshot.maskedTrackSegments)
    }
    val view = remember(context, owner) {
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)).apply {
            onCreate(null)
        }
    }
    var map by remember(view) { mutableStateOf<MapLibreMap?>(null) }
    var style by remember(view) { mutableStateOf<Style?>(null) }
    var fogReady by remember(view) { mutableStateOf(false) }
    var cameraPositioned by remember(view) { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
    }

    DisposableEffect(view) {
        var alive = true
        var started = false
        var resumed = false
        val lifecycle = object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                view.onStart()
                started = true
            }

            override fun onResume(owner: LifecycleOwner) {
                view.onResume()
                resumed = true
            }

            override fun onPause(owner: LifecycleOwner) {
                if (resumed) view.onPause()
                resumed = false
            }

            override fun onStop(owner: LifecycleOwner) {
                if (started) view.onStop()
                started = false
            }
        }
        val memory = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() = view.onLowMemory()
        }
        owner.lifecycle.addObserver(lifecycle)
        context.registerComponentCallbacks(memory)
        view.getMapAsync { if (alive) map = it }
        onDispose {
            alive = false
            owner.lifecycle.removeObserver(lifecycle)
            context.unregisterComponentCallbacks(memory)
            lifecycle.onPause(owner)
            lifecycle.onStop(owner)
            view.onDestroy()
        }
    }

    LaunchedEffect(map, theme, overviewTilesFile, worldSnapshot.generation, trackGeoJson) {
        val active = map ?: return@LaunchedEffect
        style = null
        fogReady = false
        active.uiSettings.isLogoEnabled = false
        active.uiSettings.isAttributionEnabled = false
        active.uiSettings.isCompassEnabled = false
        active.uiSettings.setAllGesturesEnabled(false)
        val patterns = Cartography35Assets.getOrBuildPatternSetAsync(host.graph.nativeFogPrepBridge, theme)
        val styleJson = offlineWorldStyle(
            overviewTiles = overviewTilesFile,
            worldTileGeneration = worldSnapshot.generation,
            installedPackBBoxes = worldSnapshot.bboxes,
            theme = theme,
            relief = false,
        )
        val styleBuilder = Cartography35Assets.attachPatterns(
            Style.Builder().fromJson(styleJson),
            patterns,
        )
        val loaded = suspendCancellableCoroutine<Style> { cont ->
            active.setStyle(styleBuilder) { loadedStyle ->
                if (cont.isActive) {
                    cont.resume(loadedStyle)
                }
            }
        }
        // INVARIANT (R2-01): Keep solid fog mask + cloud layers visible with 0 holes until off-main-thread union is ready;
        // hide only facet/frontier/mist accent layers until computed strictly from snapshot.maskedHexIds.
        val isSunlightHud = theme.mode == TvThemeMode.SunlightHud
        val emptyMaskFc = SparseFogUnionBuilder.buildMaskFeatureCollection(FogUnionGeometry.EMPTY)
        val emptyFeaturesFc = FeatureCollection.fromFeatures(emptyList())
        val cloudVis = if (isSunlightHud) "none" else "visible"
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MASK_ID)?.setGeoJson(emptyMaskFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_COLLAR_ID)?.setGeoJson(emptyFeaturesFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MACRO_ID)?.setGeoJson(emptyMaskFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_UPPER_ID)?.setGeoJson(emptyMaskFc)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_MASK_ID)
            ?.setProperties(PropertyFactory.visibility("visible"))
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_CLOUD_COLLAR_ID)
            ?.setProperties(PropertyFactory.visibility(cloudVis))
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_CLOUD_MACRO_ID)
            ?.setProperties(PropertyFactory.visibility(cloudVis))
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_CLOUD_CROWN_ID)
            ?.setProperties(PropertyFactory.visibility(cloudVis))
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_CLOUD_MICRO_ID)
            ?.setProperties(PropertyFactory.visibility(cloudVis))
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_FRONTIER_MIST_OUTER_ID)
            ?.setProperties(PropertyFactory.visibility("none"))
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_HEX_FACETS_ID)
            ?.setProperties(PropertyFactory.visibility("none"))
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_FRONTIER_HALO_ID)
            ?.setProperties(PropertyFactory.visibility("none"))
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_FRONTIER_ID)
            ?.setProperties(PropertyFactory.visibility("none"))
        loaded.addSource(GeoJsonSource("postcard-route-src", trackGeoJson))
        val xrayOpacity = Cartography35Assets.resolveRouteXrayOpacity(theme)
        val postcardCasing = LineLayer("postcard-route-casing", "postcard-route-src").withProperties(
            PropertyFactory.lineColor(theme.mapFog.routeCasing.toArgb()),
            PropertyFactory.lineOpacity(theme.mapFog.routeCasingAlpha),
            PropertyFactory.lineWidth(9.0f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        val postcardLine = LineLayer("postcard-route-line", "postcard-route-src").withProperties(
            PropertyFactory.lineColor(theme.mapFog.plannedRoute.toArgb()),
            PropertyFactory.lineWidth(5.5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        val postcardCasingHudTop = LineLayer("postcard-route-casing-hud-top", "postcard-route-src").withProperties(
            PropertyFactory.visibility(if (isSunlightHud) Property.VISIBLE else Property.NONE),
            PropertyFactory.lineColor(theme.mapFog.routeCasing.toArgb()),
            PropertyFactory.lineOpacity(if (isSunlightHud) 1.0f else 0.0f),
            PropertyFactory.lineWidth(9.0f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        val postcardLineXray = LineLayer("postcard-route-xray", "postcard-route-src").withProperties(
            PropertyFactory.lineColor(theme.mapFog.plannedRoute.toArgb()),
            PropertyFactory.lineOpacity(xrayOpacity),
            PropertyFactory.lineWidth(5.5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        val groundedAnchorId = when {
            loaded.getLayer("buildings-3d") != null -> "buildings-3d"
            loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_MASK_ID) != null -> SparseFogUnionBuilder.LAYER_FOG_MASK_ID
            else -> null
        }
        if (groundedAnchorId != null) {
            loaded.addLayerBelow(postcardCasing, groundedAnchorId)
            loaded.addLayerBelow(postcardLine, groundedAnchorId)
        } else {
            loaded.addLayer(postcardCasing)
            loaded.addLayer(postcardLine)
        }
        val xrayUpperAnchorId = if (loaded.getLayer("elevation-scrub-marker") != null) "elevation-scrub-marker" else null
        if (xrayUpperAnchorId != null) {
            loaded.addLayerBelow(postcardCasingHudTop, xrayUpperAnchorId)
            loaded.addLayerBelow(postcardLineXray, xrayUpperAnchorId)
        } else {
            loaded.addLayer(postcardCasingHudTop)
            loaded.addLayer(postcardLineXray)
        }
        style = loaded
    }

    LaunchedEffect(style, snapshot.maskedHexIds, maskedPrivacyZones) {
        val loaded = style ?: return@LaunchedEffect
        fogReady = false
        // INVARIANT (Privacy Zone): NEVER re-derive H3 cells from maskedTrackSegments — render STRICTLY snapshot.maskedHexIds + maskedPrivacyZones.
        val fogResult = withContext(Dispatchers.Default) {
            if (snapshot.maskedHexIds.isEmpty()) {
                null
            } else {
                val geom = SparseFogUnionBuilder.buildHexUnion(
                    hexIds = snapshot.maskedHexIds,
                    hexCenterResolver = { id -> host.graph.cachedHexCenter(id) },
                    neighborResolver = { id -> runCatching { host.graph.h3.gridDiskK1(id) }.getOrDefault(emptyList()) },
                    maskedPrivacyZones = maskedPrivacyZones,
                )
                if (geom.isEmpty) {
                    null
                } else {
                    Triple(
                        SparseFogUnionBuilder.buildMaskFeatureCollection(geom),
                        SparseFogUnionBuilder.buildHexFacetsFeatureCollection(geom),
                        SparseFogUnionBuilder.buildFrontierFeatureCollection(geom),
                    )
                }
            }
        }
        val accentVisProp = PropertyFactory.visibility(if (fogResult != null) "visible" else "none")
        val cloudVisProp = PropertyFactory.visibility(if (theme.mode == TvThemeMode.SunlightHud) "none" else "visible")
        val emptyFc = FeatureCollection.fromFeatures(emptyList())
        val maskFc = fogResult?.first ?: SparseFogUnionBuilder.buildMaskFeatureCollection(FogUnionGeometry.EMPTY)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MASK_ID)?.setGeoJson(maskFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_COLLAR_ID)?.setGeoJson(emptyFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MACRO_ID)?.setGeoJson(maskFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_UPPER_ID)?.setGeoJson(maskFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_HEX_FACETS_ID)
            ?.setGeoJson(fogResult?.second ?: emptyFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_FRONTIER_ID)
            ?.setGeoJson(fogResult?.third ?: emptyFc)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_MASK_ID)?.setProperties(PropertyFactory.visibility("visible"))
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_CLOUD_COLLAR_ID)?.setProperties(cloudVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_CLOUD_MACRO_ID)?.setProperties(cloudVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_CLOUD_CROWN_ID)?.setProperties(cloudVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_CLOUD_MICRO_ID)?.setProperties(cloudVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_FRONTIER_MIST_OUTER_ID)?.setProperties(accentVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_HEX_FACETS_ID)?.setProperties(accentVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_FRONTIER_HALO_ID)?.setProperties(accentVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_FRONTIER_ID)?.setProperties(accentVisProp)
        fogReady = true
    }

    DisposableEffect(view, map, style, fogReady, cameraPositioned, snapshot.rideId, theme.preset) {
        val active = map
        if (active == null || style == null || !fogReady || !cameraPositioned) {
            return@DisposableEffect onDispose { }
        }
        var captured = false
        val listener = MapView.OnDidFinishRenderingMapListener { fully ->
            if (fully && !captured) {
                captured = true
                runCatching {
                    active.snapshot { bitmap ->
                        onSnapshotCaptured?.invoke(bitmap)
                    }
                }
            }
        }
        view.addOnDidFinishRenderingMapListener(listener)
        onDispose {
            view.removeOnDidFinishRenderingMapListener(listener)
        }
    }

    LaunchedEffect(map, style, fogReady, trackBounds, boundsPaddingPx) {
        val active = map ?: return@LaunchedEffect
        if (style == null || !fogReady || trackBounds == null) return@LaunchedEffect
        cameraPositioned = false
        if (trackBounds.isDegenerate) {
            active.moveCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(trackBounds.centerLat, trackBounds.centerLon))
                        .zoom(14.5)
                        .build(),
                ),
            )
        } else {
            val bounds = LatLngBounds.Builder()
                .include(LatLng(trackBounds.minLat, trackBounds.minLon))
                .include(LatLng(trackBounds.maxLat, trackBounds.maxLon))
                .build()
            val topPad = (boundsPaddingPx * 1.4f).toInt()
            val bottomPad = (boundsPaddingPx * 3.8f).toInt()
            active.moveCamera(
                CameraUpdateFactory.newLatLngBounds(
                    bounds,
                    boundsPaddingPx,
                    topPad,
                    boundsPaddingPx,
                    bottomPad,
                ),
            )
        }
        cameraPositioned = true
        delay(1_800L)
        runCatching {
            active.snapshot { bitmap ->
                onSnapshotCaptured?.invoke(bitmap)
            }
        }
    }
}

@Composable
private fun PostcardMaskedTrackCanvas(
    snapshot: UnifiedExportSnapshot,
    showPrivacyZoneIndicator: Boolean,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(theme.mapFog.ground)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val hairlinePx = theme.hairlineBorder.toPx()
                val strongPx = theme.strongBorder.toPx()
                val spacingSmPx = theme.metrics.spacingSm.toPx()
                // Dashed ring used strictly for Privacy Zone boundary; route track itself is 100% solid 2-layer cased.
                val privacyDashEffect = PathEffect.dashPathEffect(floatArrayOf(spacingSmPx * 1.4f, spacingSmPx), 0f)
                val geometry = PostcardGeometryLayout.projectMaskedTrack(
                    snapshot = snapshot,
                    left = 0f,
                    top = 0f,
                    width = w,
                    height = h,
                    paddingRatio = 0.14f,
                )
                val segmentPaths = geometry.segments.mapNotNull { seg ->
                    if (seg.size < 2) {
                        null
                    } else {
                        Path().apply {
                            moveTo(seg[0].x, seg[0].y)
                            for (idx in 1 until seg.size) {
                                lineTo(seg[idx].x, seg[idx].y)
                            }
                        }
                    }
                }
                val singlePoints = geometry.segments.filter { it.size == 1 }.map { it.first() }
                val firstPoint = geometry.segments.firstOrNull()?.firstOrNull()
                val lastPoint = geometry.segments.lastOrNull()?.lastOrNull()
                val gridColor = theme.colors.borderSeparator
                val casingColor = theme.mapFog.routeCasing
                val routeColor = theme.mapFog.plannedRoute
                val pinFill = theme.mapFog.pinFill
                val privacyFill = theme.mapFog.privacyZone
                val privacyStroke = theme.colors.borderFocus

                onDrawBehind {
                    val cols = 6
                    val rows = 6
                    for (c in 1 until cols) {
                        val x = w * (c.toFloat() / cols.toFloat())
                        drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = hairlinePx)
                    }
                    for (r in 1 until rows) {
                        val y = h * (r.toFloat() / rows.toFloat())
                        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = hairlinePx)
                    }

                    if (showPrivacyZoneIndicator) {
                        val zoneMarkers = geometry.gapMarkers.ifEmpty {
                            listOf(com.traverse.app.ui.io.PostcardCanvasPoint(w * 0.28f, h * 0.66f))
                        }
                        val zoneRadius = minOf(w, h) * 0.14f
                        for (pt in zoneMarkers) {
                            val center = Offset(pt.x, pt.y)
                            drawCircle(color = privacyFill, radius = zoneRadius, center = center)
                            drawCircle(
                                color = privacyStroke,
                                radius = zoneRadius,
                                center = center,
                                style = Stroke(width = strongPx, pathEffect = privacyDashEffect),
                            )
                        }
                    }

                    // INVARIANT: draw each clipped <trkseg> as an independent solid 2-layer Path — zero chords bridging Privacy Zone gaps.
                    val casingStroke = Stroke(width = strongPx * 4.0f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val trackStroke = Stroke(width = strongPx * 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    for (path in segmentPaths) {
                        drawPath(path = path, color = casingColor, style = casingStroke)
                        drawPath(path = path, color = routeColor, style = trackStroke)
                    }
                    for (pt in singlePoints) {
                        drawCircle(color = routeColor, radius = spacingSmPx, center = Offset(pt.x, pt.y))
                    }
                    if (firstPoint != null) {
                        val start = Offset(firstPoint.x, firstPoint.y)
                        drawCircle(color = casingColor, radius = spacingSmPx * 1.4f, center = start)
                        drawCircle(color = pinFill, radius = spacingSmPx * 0.9f, center = start)
                    }
                    if (lastPoint != null) {
                        val end = Offset(lastPoint.x, lastPoint.y)
                        drawCircle(color = casingColor, radius = spacingSmPx * 1.5f, center = end)
                        drawCircle(color = routeColor, radius = spacingSmPx, center = end)
                    }
                }
            },
    )
}
