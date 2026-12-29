package com.traverse.app.ui.flows

import android.content.ComponentCallbacks
import android.content.res.Configuration
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.traverse.adapters.nativebridge.FogFrameOutcome
import com.traverse.adapters.nativebridge.NativeFogCellInput
import com.traverse.adapters.nativebridge.NativeFogPrepAdapter
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.app.R
import com.traverse.app.di.OverviewBasemapExtractor
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.app.di.TraVerseWorldMapLibreBootstrap
import com.traverse.app.ui.components.FogGeoJsonPayload
import com.traverse.app.ui.components.FogUnionGeometry
import com.traverse.app.ui.components.FogUnionGeometryCache
import com.traverse.app.ui.components.FogViewportBounds
import com.traverse.app.ui.components.LiveMapCameraPolicy
import com.traverse.app.ui.components.LiveMapHost
import com.traverse.app.ui.components.LocalMapHost
import com.traverse.app.ui.components.NativeSharpHexFogSession
import com.traverse.app.ui.components.SparseFogUnionBuilder
import com.traverse.app.ui.components.TraVerseFogStylePolicy
import com.traverse.app.ui.components.TraVerseOsmAttributionBadge
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.components.Cartography35Assets
import com.traverse.app.ui.components.offlineWorldStyle
import com.traverse.app.ui.components.rememberAndroidReduceMotion
import com.traverse.app.ui.components.strongBorder
import com.traverse.app.ui.io.MilestonePostcardLayout
import com.traverse.app.ui.io.MilestonePostcardSpec
import com.traverse.app.ui.io.PostcardGeometryLayout
import com.traverse.app.ui.model.PrivacyZoneStatusFormatter
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHaptics
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.components.TvTactileScrubber
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.territory.HexNeighborResolver
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
import com.traverse.domain.territory.TimeLapseKeyframe
import com.traverse.domain.territory.TimeLapsePlaybackSpeed
import com.traverse.domain.territory.TimedHexUnlock
import com.traverse.mapfog.FogGeometryBuffer
import com.traverse.mapfog.FogLodMode
import com.traverse.mapfog.MapEngineController
import com.traverse.presentation.timelapse.AtlasTimeLapseShareSnapshot
import com.traverse.presentation.timelapse.AtlasTimeLapseUiState
import com.traverse.presentation.timelapse.TimeLapsePeriodFilter
import com.traverse.presentation.timelapse.TimeLapseVideoExportState
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource

object AtlasTimeLapseUiFormatter {
    fun formatTopCounterRu(keyframe: TimeLapseKeyframe?): String {
        if (keyframe == null) return "0,0 км · +0 гексов"
        val km = TraVerseUiProjector.formatDecimalCommaRu(keyframe.cumulativeDistanceKm, 1)
        val hexPhrase = formatHexCountRu(keyframe.cumulativeHexCount)
        return "$km км · +$hexPhrase"
    }

    fun formatDateLabelCleanRu(rawDateLabel: String?): String {
        if (rawDateLabel.isNullOrBlank()) return "История открытий"
        return rawDateLabel.lowercase(Locale("ru", "RU"))
    }

    fun formatRideCountRu(count: Int): String {
        val abs = count.coerceAtLeast(0)
        val mod100 = abs % 100
        val mod10 = abs % 10
        return when {
            mod100 in 11..14 -> "$abs поездок"
            mod10 == 1 -> "$abs поездка"
            mod10 in 2..4 -> "$abs поездки"
            else -> "$abs поездок"
        }
    }

    fun formatHexCountRu(count: Int): String {
        val abs = count.coerceAtLeast(0)
        val mod100 = abs % 100
        val mod10 = abs % 10
        return when {
            mod100 in 11..14 -> "${TraVerseUiProjector.formatIntSpaced(abs)} гексов"
            mod10 == 1 -> "${TraVerseUiProjector.formatIntSpaced(abs)} гекс"
            mod10 in 2..4 -> "${TraVerseUiProjector.formatIntSpaced(abs)} гекса"
            else -> "${TraVerseUiProjector.formatIntSpaced(abs)} гексов"
        }
    }

    fun nextSpeed(current: TimeLapsePlaybackSpeed): TimeLapsePlaybackSpeed = when (current) {
        TimeLapsePlaybackSpeed.NORMAL_1X -> TimeLapsePlaybackSpeed.FAST_2X
        TimeLapsePlaybackSpeed.FAST_2X -> TimeLapsePlaybackSpeed.NORMAL_1X
    }

    fun buildEraPostcardSpec(
        regionName: String,
        snapshot: AtlasTimeLapseShareSnapshot,
        activePrivacyZones: List<PrivacyZone>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
        neighborResolver: HexNeighborResolver,
    ): MilestonePostcardSpec {
        // INVARIANT: Apple 5.1.3 & ADR-003 §2.5 — Era Postcard strictly uses SHARE_SAFE_NON_HEALTHKIT snapshot hexes with active Privacy Zones masked.
        val shareSafeHexes = snapshot.visibleHexes.mapTo(LinkedHashSet(snapshot.visibleHexes.size)) { unlock ->
            Hex(
                id = unlock.hexId,
                firstUnlockedAtMs = unlock.unlockedAtMs,
                provenanceBitmask = Hex.PROVENANCE_NATIVE_GPS,
            )
        }
        val evaluation = TerritoryMilestoneEvaluator.evaluateAchievements(
            unlockedHexes = shareSafeHexes,
            neighborResolver = neighborResolver,
        )
        val base = MilestonePostcardLayout.buildSpec(
            regionName = regionName,
            evaluation = evaluation,
            unlockedHexes = shareSafeHexes,
            activePrivacyZones = activePrivacyZones,
            hexCenterResolver = hexCenterResolver,
            neighborResolver = neighborResolver,
        )
        val eraDate = formatDateLabelCleanRu(snapshot.keyframe.dateLabelRu)
        val kmText = TraVerseUiProjector.formatDecimalCommaRu(snapshot.keyframe.cumulativeDistanceKm, 1)
        val privacyStatus = PrivacyZoneStatusFormatter.format(activePrivacyZones, isMaskingEnabled = true)
        return base.copy(
            headlineText = "$regionName · $eraDate",
            islandStatText = "$kmText км · +${formatHexCountRu(snapshot.keyframe.cumulativeHexCount)}",
            unlockedHexesText = "${formatRideCountRu(snapshot.keyframe.cumulativeRideCount)} · Связная зона ${TraVerseUiProjector.formatIntSpaced(evaluation.islandStats.largestIslandCount)}",
            achievementBadgeText = eraDate.uppercase(Locale("ru", "RU")),
            headerBadgeText = if (privacyStatus.hasActiveZones) "ДОМ СКРЫТ" else "ЭПОХА АТЛАСА",
            privacyBadgeText = privacyStatus.badgeTextRu,
            showPrivacyZoneChip = privacyStatus.hasActiveZones,
            attributionText = PostcardGeometryLayout.OSM_ATTRIBUTION_TEXT,
        )
    }
}

@Composable
fun AtlasTimeLapseScreen(
    state: AtlasTimeLapseUiState,
    regionName: String,
    activePrivacyZones: List<PrivacyZone> = emptyList(),
    statusMessage: String?,
    statusTone: TvToastTone,
    isExportingPostcard: Boolean,
    onLoad: (reduceMotion: Boolean) -> Unit,
    onDisposeTimeLapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onScrubToKeyframe: (Int) -> Unit,
    onStepDelta: (Int) -> Unit,
    onSelectSpeed: (TimeLapsePlaybackSpeed) -> Unit,
    onSelectPeriodFilter: (TimeLapsePeriodFilter) -> Unit = {},
    onShareEraPostcard: () -> Unit,
    onStartVideoExport: () -> Unit = {},
    onCancelVideoExport: () -> Unit = {},
    onVideoExportReady: (String) -> Unit = {},
    onStartFirstRide: () -> Unit,
    onOpenPrivacyZones: (() -> Unit)? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current
    val host = LocalMapHost.current
    val reduceMotion = rememberAndroidReduceMotion()
    var lastHandledVideoPath by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(reduceMotion) {
        onLoad(reduceMotion)
    }

    LaunchedEffect(state.videoExportState) {
        val ready = state.videoExportState as? TimeLapseVideoExportState.Ready
        if (ready != null && ready.outputPath != lastHandledVideoPath) {
            lastHandledVideoPath = ready.outputPath
            TvHaptics.perform(view, TvHapticCue.Success)
            onVideoExportReady(ready.outputPath)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onDisposeTimeLapse()
        }
    }

    val topCounterText = remember(state.currentKeyframe) {
        AtlasTimeLapseUiFormatter.formatTopCounterRu(state.currentKeyframe)
    }
    val dateLabelText = remember(state.currentKeyframe?.dateLabelRu) {
        AtlasTimeLapseUiFormatter.formatDateLabelCleanRu(state.currentKeyframe?.dateLabelRu)
    }
    val ridesSubtitleText = remember(state.currentKeyframe) {
        val kf = state.currentKeyframe
        if (kf == null) {
            regionName
        } else {
            "$dateLabelText · ${AtlasTimeLapseUiFormatter.formatRideCountRu(kf.cumulativeRideCount)}"
        }
    }
    val dockCorner = theme.metrics.radiusXl
    val controlSize = theme.metrics.touchMin + theme.metrics.spacingXs
    val density = LocalDensity.current
    var bottomDockHeightPx by remember { mutableIntStateOf(0) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(theme.mapFog.ground),
    ) {
        if (host != null) {
            AtlasTimeLapseLiveMapView(
                host = host,
                visibleHexes = state.visibleHexes,
                maskedPrivacyZones = if (state.maskPrivacyZones) activePrivacyZones else emptyList(),
                reduceMotion = reduceMotion,
            )
        } else {
            AtlasTimeLapseFallbackCanvas(
                visibleHexCount = state.visibleHexes.size,
                totalHexCount = state.timeline?.totalHexCount ?: 0,
            )
        }

        val attributionBottomPad = with(density) { bottomDockHeightPx.toDp() } + theme.metrics.spacingSm
        TraVerseOsmAttributionBadge(
            interactive = true,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(
                    start = theme.metrics.spacingLg,
                    bottom = attributionBottomPad,
                ),
        )

        // Top floating glass bar: Close button (left) + Counter pill (right)
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier
                    .size(controlSize)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Закрыть таймлапс"
                    },
                shape = CircleShape,
                color = theme.colors.surfaceGlass,
                border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassStroke),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable {
                            TvHaptics.perform(view, TvHapticCue.LightImpact)
                            onClose()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    TvIconView(
                        icon = TvIcon.Close,
                        size = theme.metrics.spacingXl,
                        tint = theme.colors.inkPrimary,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(theme.metrics.radiusPill),
                color = theme.colors.surfaceGlass,
                border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassStroke),
            ) {
                Text(
                    text = topCounterText,
                    style = theme.typography.metricInline.textStyle,
                    color = theme.colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        horizontal = theme.metrics.spacingLg,
                        vertical = theme.metrics.spacingSm + theme.strongBorder,
                    ),
                )
            }
        }

        // Bottom minimal glass control dock
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { bottomDockHeightPx = it.height }
                .navigationBarsPadding()
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
            shape = RoundedCornerShape(dockCorner),
            color = theme.colors.surfaceCard.copy(alpha = 0.95f),
            border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassStroke),
            shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.dock.elevation,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingLg),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                when {
                    state.isLoading && state.timeline == null -> {
                        Text(
                            text = "Подготовка хронологии открытий…",
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkSecondary,
                        )
                    }

                    state.isEmpty -> {
                        Text(
                            text = "Пока нет открытых участков",
                            style = theme.typography.sectionTitle.textStyle,
                            color = theme.colors.inkPrimary,
                        )
                        Text(
                            text = "Совершите первую поездку или импортируйте GPX/FIT, чтобы увидеть историю открытия города.",
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkSecondary,
                        )
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = controlSize)
                                .semantics { role = Role.Button },
                            shape = RoundedCornerShape(theme.metrics.radiusLg),
                            color = theme.colors.accentPrimary,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = controlSize)
                                    .clickable(onClick = onStartFirstRide)
                                    .padding(horizontal = theme.metrics.spacingLg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Начать поездку",
                                    style = theme.typography.buttonLabel.textStyle,
                                    color = theme.colors.inkOnAccent,
                                )
                            }
                        }
                    }

                    else -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Таймлапс атласа",
                                    style = theme.typography.sectionTitle.textStyle,
                                    color = theme.colors.inkPrimary,
                                    maxLines = 1,
                                )
                                Text(
                                    text = ridesSubtitleText,
                                    style = theme.typography.bodySecondary.textStyle,
                                    color = theme.colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            // Honest Privacy Zone indicator: never claim «Дом скрыт» when 0 zones are configured.
                            val privacyStatus = remember(activePrivacyZones, state.maskPrivacyZones) {
                                PrivacyZoneStatusFormatter.format(
                                    zones = activePrivacyZones,
                                    isMaskingEnabled = state.maskPrivacyZones,
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .then(
                                        if (!privacyStatus.hasActiveZones && onOpenPrivacyZones != null) {
                                            Modifier.clickable(onClick = onOpenPrivacyZones)
                                        } else {
                                            Modifier
                                        },
                                    ),
                                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TvIconView(
                                    icon = TvIcon.Shield,
                                    size = theme.metrics.spacingLg,
                                    tint = if (privacyStatus.hasActiveZones && state.maskPrivacyZones) {
                                        theme.colors.wearOk
                                    } else {
                                        theme.colors.inkTertiary
                                    },
                                )
                                Text(
                                    text = privacyStatus.badgeTextRu,
                                    style = theme.typography.captionMetric.textStyle,
                                    color = theme.colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        if (state.growthCurveNormalized.size >= 2) {
                            AtlasTimeLapseSparkline(
                                points = state.growthCurveNormalized,
                                progressFraction = state.progressFraction.toFloat(),
                            )
                        }

                        // Period filter chips (30 дн / Сезон / Год / Всё время)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                        ) {
                            val periodOptions = remember {
                                listOf(
                                    TimeLapsePeriodFilter.LAST_30_DAYS to "30 дн",
                                    TimeLapsePeriodFilter.THIS_SEASON to "Сезон",
                                    TimeLapsePeriodFilter.THIS_YEAR to "Год",
                                    TimeLapsePeriodFilter.ALL_TIME to "Всё время",
                                )
                            }
                            periodOptions.forEach { (filter, label) ->
                                val isSelected = state.periodFilter == filter
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(theme.metrics.spacing3xl)
                                        .semantics {
                                            role = Role.Tab
                                            contentDescription = "Период таймлапса: $label"
                                        },
                                    shape = RoundedCornerShape(theme.metrics.radiusPill),
                                    color = if (isSelected) theme.colors.accentPrimaryTint else theme.colors.surfaceElevated,
                                    border = if (isSelected) BorderStroke(theme.hairlineBorder, theme.colors.accentPrimary) else null,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clickable {
                                                TvHaptics.perform(view, TvHapticCue.Selection)
                                                onSelectPeriodFilter(filter)
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = label,
                                            style = theme.typography.captionMetric.textStyle,
                                            color = if (isSelected) theme.colors.accentPrimary else theme.colors.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }

                        // Timeline scrubber with >= 20dp outer horizontal safe inset for Android Predictive Back
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = theme.metrics.spacingXs),
                        ) {
                            val totalFrames = state.keyframeCount.coerceAtLeast(1)
                            val frameLabel = "${state.currentKeyframeIndex + 1}/$totalFrames"
                            TvTactileScrubber(
                                value = state.progressFraction.toFloat(),
                                valueLabel = frameLabel,
                                onValueChange = { fraction ->
                                    val lastIdx = (state.keyframeCount - 1).coerceAtLeast(0)
                                    val nextIdx = (fraction * lastIdx).roundToInt().coerceIn(0, lastIdx)
                                    if (nextIdx != state.currentKeyframeIndex) {
                                        onScrubToKeyframe(nextIdx)
                                    }
                                },
                                enabled = state.keyframeCount > 1,
                                contentDescription = "Шкала времени таймлапса",
                            )
                        }

                        if (!statusMessage.isNullOrBlank()) {
                            TvToast(message = statusMessage, tone = statusTone)
                        }
                        val err = state.errorMessage
                        if (!err.isNullOrBlank()) {
                            TvToast(message = err, tone = TvToastTone.Error)
                        }
                        val videoErr = (state.videoExportState as? TimeLapseVideoExportState.Error)?.message
                        if (!videoErr.isNullOrBlank()) {
                            TvToast(message = videoErr, tone = TvToastTone.Error)
                        }

                        // Playback controls row (Play/Pause, Restart, 1x / 2x)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Play / Pause primary circular button
                            Surface(
                                modifier = Modifier
                                    .size(controlSize)
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = if (state.isPlaying) "Пауза" else "Воспроизвести"
                                    },
                                shape = CircleShape,
                                color = theme.colors.accentPrimary,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clickable(enabled = state.keyframeCount > 1 && !state.isVideoExportInProgress) {
                                            TvHaptics.perform(view, TvHapticCue.MediumImpact)
                                            onTogglePlayPause()
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TvIconView(
                                        icon = if (state.isPlaying) TvIcon.Pause else TvIcon.Play,
                                        size = theme.metrics.spacingXl,
                                        tint = theme.colors.inkOnAccent,
                                    )
                                }
                            }

                            // Restart from beginning (↺)
                            Surface(
                                modifier = Modifier
                                    .size(controlSize)
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "Сначала"
                                    },
                                shape = RoundedCornerShape(theme.metrics.radiusMd),
                                color = theme.colors.surfaceElevated,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clickable(enabled = state.currentKeyframeIndex > 0 && !state.isVideoExportInProgress) {
                                            TvHaptics.perform(view, TvHapticCue.Selection)
                                            onScrubToKeyframe(0)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    TvIconView(
                                        icon = TvIcon.Refresh,
                                        size = theme.metrics.spacingLg,
                                        tint = if (state.currentKeyframeIndex > 0) theme.colors.inkPrimary else theme.colors.inkTertiary,
                                    )
                                }
                            }

                            // Speed toggle 1× / 2×
                            Surface(
                                modifier = Modifier
                                    .heightIn(min = controlSize)
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "Скорость воспроизведения ${state.playbackSpeed.chipLabelRu}"
                                    },
                                shape = RoundedCornerShape(theme.metrics.radiusMd),
                                color = theme.colors.surfaceElevated,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .heightIn(min = controlSize)
                                        .clickable(enabled = !state.isVideoExportInProgress) {
                                            TvHaptics.perform(view, TvHapticCue.Selection)
                                            onSelectSpeed(AtlasTimeLapseUiFormatter.nextSpeed(state.playbackSpeed))
                                        }
                                        .padding(horizontal = theme.metrics.spacingMd),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = state.playbackSpeed.chipLabelRu,
                                        style = theme.typography.metricInline.textStyle,
                                        color = theme.colors.inkPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.weight(1f))
                        }

                        // v2.2 Share Row: «Открытка» + «Видео 9:16» pair, or inline non-blocking progress bar
                        val actionBarHeight = theme.metrics.touchMin
                        val actionBarRadius = theme.metrics.radiusButtonLg
                        val actionGap = theme.metrics.spacingSm + theme.strongBorder
                        val exportState = state.videoExportState
                        if (exportState is TimeLapseVideoExportState.Preparing ||
                            exportState is TimeLapseVideoExportState.Encoding
                        ) {
                            val pct = (exportState as? TimeLapseVideoExportState.Encoding)?.progressPercent ?: 0
                            val progressFraction = (pct / 100f).coerceIn(0f, 1f)
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(actionBarHeight),
                                shape = RoundedCornerShape(actionBarRadius),
                                color = theme.colors.surfaceElevated,
                                border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    if (progressFraction > 0f) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(progressFraction)
                                                .fillMaxHeight()
                                                .background(theme.colors.accentPrimaryTint),
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .fillMaxWidth(progressFraction)
                                                .height(theme.strongBorder)
                                                .background(theme.colors.accentPrimary),
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(start = theme.metrics.spacingLg, end = theme.metrics.spacingXs),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "Готовим видео… $pct%",
                                            style = theme.typography.buttonLabel.textStyle.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontFeatureSettings = "tnum",
                                            ),
                                            color = theme.colors.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Box(
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = actionBarHeight, minHeight = actionBarHeight)
                                                .clickable {
                                                    TvHaptics.perform(view, TvHapticCue.LightImpact)
                                                    onCancelVideoExport()
                                                }
                                                .padding(horizontal = theme.metrics.spacingMd)
                                                .semantics {
                                                    role = Role.Button
                                                    contentDescription = "Отменить экспорт видео"
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "Отмена",
                                                style = theme.typography.buttonLabel.textStyle.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                ),
                                                color = theme.colors.inkSecondary,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(actionGap),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(actionBarHeight)
                                        .semantics {
                                            role = Role.Button
                                            contentDescription = "Поделиться открыткой"
                                        },
                                    shape = RoundedCornerShape(actionBarRadius),
                                    color = theme.colors.surfaceElevated,
                                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clickable(enabled = !isExportingPostcard) {
                                                TvHaptics.perform(view, TvHapticCue.LightImpact)
                                                onShareEraPostcard()
                                            }
                                            .padding(horizontal = theme.metrics.spacingMd),
                                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_postcard_image),
                                            contentDescription = null,
                                            modifier = Modifier.size(theme.metrics.spacingLg + theme.strongBorder),
                                            tint = theme.colors.inkPrimary,
                                        )
                                        Text(
                                            text = if (isExportingPostcard) "Готовим…" else "Открытка",
                                            style = theme.typography.buttonLabel.textStyle,
                                            color = theme.colors.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                Surface(
                                    modifier = Modifier
                                        .weight(1.25f)
                                        .height(actionBarHeight)
                                        .semantics {
                                            role = Role.Button
                                            contentDescription = "Экспортировать видео 9:16"
                                        },
                                    shape = RoundedCornerShape(actionBarRadius),
                                    color = theme.colors.accentPrimary,
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clickable {
                                                TvHaptics.perform(view, TvHapticCue.MediumImpact)
                                                onStartVideoExport()
                                            }
                                            .padding(horizontal = theme.metrics.spacingMd),
                                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_video_movie),
                                            contentDescription = null,
                                            modifier = Modifier.size(theme.metrics.spacingLg + theme.strongBorder),
                                            tint = theme.colors.inkOnAccent,
                                        )
                                        Text(
                                            text = "Видео 9:16",
                                            style = theme.typography.buttonLabel.textStyle,
                                            color = theme.colors.inkOnAccent,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AtlasTimeLapseSparkline(
    points: List<Double>,
    progressFraction: Float,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val sparkHeight = theme.metrics.spacing3xl
    val clampedProgress = progressFraction.coerceIn(0f, 1f)
    val lineColor = theme.colors.accentPrimary
    val mutedColor = theme.colors.borderControl
    val strokePxWidth = theme.strongBorder

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(sparkHeight),
    ) {
        val w = size.width
        val h = size.height
        if (points.size < 2 || w <= 1f || h <= 1f) return@Canvas
        val lastIdx = (points.size - 1).coerceAtLeast(1)
        val fullPath = Path()
        val activePath = Path()
        val splitIdx = (clampedProgress * lastIdx).roundToInt().coerceIn(0, lastIdx)

        for (i in points.indices) {
            val x = w * (i.toFloat() / lastIdx.toFloat())
            val y = h * (0.90f - points[i].toFloat().coerceIn(0f, 1f) * 0.78f)
            if (i == 0) {
                fullPath.moveTo(x, y)
                activePath.moveTo(x, y)
            } else {
                fullPath.lineTo(x, y)
                if (i <= splitIdx) activePath.lineTo(x, y)
            }
        }
        val activeX = w * (splitIdx.toFloat() / lastIdx.toFloat())
        val fillPath = Path().apply {
            addPath(activePath)
            lineTo(activeX, h)
            lineTo(0f, h)
            close()
        }
        drawPath(
            path = fullPath,
            color = mutedColor,
            style = Stroke(width = strokePxWidth.toPx() * 0.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                listOf(lineColor.copy(alpha = 0.22f), lineColor.copy(alpha = 0.02f)),
            ),
        )
        drawPath(
            path = activePath,
            color = lineColor,
            style = Stroke(width = strokePxWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun AtlasTimeLapseLiveMapView(
    host: LiveMapHost,
    visibleHexes: List<TimedHexUnlock>,
    maskedPrivacyZones: List<PrivacyZone>,
    reduceMotion: Boolean,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val theme = LocalTvTheme.current
    remember(context) {
        TraVerseWorldMapLibreBootstrap.install(context)
        true
    }
    val graph = host.graph
    val downloadState by host.downloadState.collectAsStateWithLifecycle()
    val worldSnapshot by graph.worldMountedPacks.collectAsStateWithLifecycle()
    val installedPackDir = remember(host, downloadState) {
        host.resolveInstalledPackDir(downloadState)
    }
    val tilesFile = remember(installedPackDir) {
        installedPackDir?.let { File(it, "basemap.pmtiles").takeIf(File::isFile) }
    }
    val packBBox = remember(host, downloadState, tilesFile) {
        if (tilesFile != null) host.resolvePackBBox(downloadState) else null
    }
    var overviewTilesFile by remember(context) {
        mutableStateOf(
            OverviewBasemapExtractor.destinationFile(context.noBackupFilesDir)
                .takeIf { it.isFile && it.length() > 0L },
        )
    }
    LaunchedEffect(context) {
        val extracted = withContext(Dispatchers.IO) {
            OverviewBasemapExtractor.ensureExtracted(context)
        }
        if (extracted != null && extracted.absolutePath != overviewTilesFile?.absolutePath) {
            overviewTilesFile = extracted
        }
    }

    val view = remember(context, owner) {
        MapView(context, MapEngineController.defaultSurfaceViewOptions()).apply {
            onCreate(null)
        }
    }
    // INVARIANT: isolated FogUnionGeometryCache ensures Time-Lapse scrubbing never mutates live Atlas fog state.
    val timeLapseUnionCache = remember(view) { FogUnionGeometryCache(maxEntries = 16) }
    var map by remember(view) { mutableStateOf<MapLibreMap?>(null) }
    var style by remember(view) { mutableStateOf<Style?>(null) }

    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())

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

    var liveViewport by remember(view) { mutableStateOf<FogViewportBounds?>(null) }
    val emitTimeLapseViewportSnapshot = remember(view) {
        { activeMap: MapLibreMap ->
            val b = activeMap.projection.visibleRegion.latLngBounds
            val zoom = activeMap.cameraPosition.zoom
            if (b.latitudeSouth.isFinite() && b.latitudeNorth.isFinite() &&
                b.longitudeWest.isFinite() && b.longitudeEast.isFinite() &&
                zoom.isFinite()
            ) {
                liveViewport = FogViewportBounds(
                    minLat = b.latitudeSouth,
                    maxLat = b.latitudeNorth,
                    minLon = b.longitudeWest,
                    maxLon = b.longitudeEast,
                    zoom = zoom,
                )
            }
        }
    }

    DisposableEffect(map, theme, tilesFile, packBBox) {
        val active = map
        val idleListener = MapLibreMap.OnCameraIdleListener {
            active?.let { emitTimeLapseViewportSnapshot(it) }
        }
        if (active != null) {
            active.addOnCameraIdleListener(idleListener)
            emitTimeLapseViewportSnapshot(active)
        }
        onDispose {
            active?.removeOnCameraIdleListener(idleListener)
        }
    }

    val fallbackSingleTiles = tilesFile?.takeIf { worldSnapshot.mountedPacks.isEmpty() }
    LaunchedEffect(map, theme, overviewTilesFile, worldSnapshot.generation, fallbackSingleTiles, reduceMotion) {
        val active = map ?: return@LaunchedEffect
        style = null
        active.uiSettings.isLogoEnabled = false
        active.uiSettings.isAttributionEnabled = false
        active.uiSettings.isCompassEnabled = false

        val defaultTarget = LiveMapCameraPolicy.resolveRecenterTarget(
            hasLocationPermission = false,
            lastKnownUserLocation = null,
            installedPackBBox = worldSnapshot.bboxes.firstOrNull() ?: packBBox,
        )
        val hasRegional = worldSnapshot.mountedPacks.isNotEmpty() || tilesFile != null
        if (active.cameraPosition.zoom < 1.0) {
            active.moveCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(defaultTarget.latDeg, defaultTarget.lonDeg))
                        .zoom(if (hasRegional) 12.6 else 4.5)
                        .tilt(if (reduceMotion) 0.0 else 32.0)
                        .build(),
                ),
            )
        }
        val patterns = Cartography35Assets.getOrBuildPatternSetAsync(graph.nativeFogPrepBridge, theme)
        val styleJson = offlineWorldStyle(
            overviewTiles = overviewTilesFile,
            worldTileGeneration = worldSnapshot.generation,
            installedPackBBoxes = worldSnapshot.bboxes,
            theme = theme,
            relief = false,
            initialPitchDeg = if (reduceMotion) 0.0 else 32.0,
            fallbackRegionalTiles = fallbackSingleTiles,
            fallbackPackBBox = packBBox,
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
        style = loaded
        emitTimeLapseViewportSnapshot(active)
    }

    val nativeTimeLapseFogSession = remember(view) {
        graph.nativeFogUnionBridge?.let { bridge ->
            NativeSharpHexFogSession(
                bridge = bridge,
                batchCellResolver = graph::resolveFogCellsBatch,
            )
        }
    }
    DisposableEffect(nativeTimeLapseFogSession) {
        onDispose {
            nativeTimeLapseFogSession?.close()
        }
    }

    val fogViewportBounds = remember(liveViewport, packBBox) {
        AtlasTimeLapseViewportPolicy.resolveFogViewportBounds(
            liveViewport = liveViewport,
            packBBox = packBBox,
        )
    }
    var nativeFogGeoJson by remember(view) { mutableStateOf<FogGeoJsonPayload?>(null) }
    var unionGeometry by remember(view) { mutableStateOf(FogUnionGeometry.EMPTY) }
    LaunchedEffect(nativeTimeLapseFogSession, visibleHexes, maskedPrivacyZones, fogViewportBounds, theme) {
        val isSunlightHud = theme.mode == TvThemeMode.SunlightHud
        val insetMacroM = if (isSunlightHud) 0.0 else theme.mapFog.cloudAmphitheaterInsetMacroM.toDouble()
        val insetUpperM = if (isSunlightHud) 0.0 else theme.mapFog.cloudAmphitheaterInsetUpperM.toDouble()
        withContext(Dispatchers.Default) {
            val hexIds = visibleHexes.map { it.hexId }
            if (nativeTimeLapseFogSession != null) {
                nativeFogGeoJson = nativeTimeLapseFogSession.buildForViewport(
                    hexIds = hexIds,
                    maskedPrivacyZones = maskedPrivacyZones,
                    viewport = fogViewportBounds,
                    insetMacroM = insetMacroM,
                    insetUpperM = insetUpperM,
                )
            } else {
                val rev = SparseFogUnionBuilder.computeHexIdsRevision(hexIds)
                val pzSig = SparseFogUnionBuilder.computePrivacyZonesSignature(maskedPrivacyZones)
                unionGeometry = timeLapseUnionCache.getOrCompute(rev, pzSig) {
                    SparseFogUnionBuilder.buildHexUnion(
                        hexIds = hexIds,
                        hexCenterResolver = { id -> graph.cachedHexCenter(id) },
                        neighborResolver = { id -> runCatching { graph.h3.gridDiskK1(id) }.getOrDefault(emptyList()) },
                        maskedPrivacyZones = maskedPrivacyZones,
                        cellsRevision = rev,
                        privacyZonesSignature = pzSig,
                    )
                }
            }
        }
    }

    LaunchedEffect(style, nativeFogGeoJson, unionGeometry) {
        val loaded = style ?: return@LaunchedEffect
        val zeroGcPayload = nativeFogGeoJson
        if (zeroGcPayload != null) {
            loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MASK_ID)?.setGeoJson(zeroGcPayload.maskGeoJson)
            loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_COLLAR_ID)?.setGeoJson(zeroGcPayload.collarMaskGeoJson)
            loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MACRO_ID)?.setGeoJson(zeroGcPayload.macroMaskGeoJson)
            loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_UPPER_ID)?.setGeoJson(zeroGcPayload.upperMaskGeoJson)
            loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_HEX_FACETS_ID)?.setGeoJson(zeroGcPayload.facetsGeoJson)
            loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_FRONTIER_ID)?.setGeoJson(zeroGcPayload.frontierGeoJson)
            return@LaunchedEffect
        }
        val (maskFc, facetsFc, frontierFc) = withContext(Dispatchers.Default) {
            Triple(
                SparseFogUnionBuilder.buildMaskFeatureCollection(unionGeometry),
                SparseFogUnionBuilder.buildHexFacetsFeatureCollection(unionGeometry),
                SparseFogUnionBuilder.buildFrontierFeatureCollection(unionGeometry),
            )
        }
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MASK_ID)?.setGeoJson(maskFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_COLLAR_ID)
            ?.setGeoJson(org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList()))
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MACRO_ID)?.setGeoJson(maskFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_UPPER_ID)?.setGeoJson(maskFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_HEX_FACETS_ID)?.setGeoJson(facetsFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_FRONTIER_ID)?.setGeoJson(frontierFc)
    }
}

internal object AtlasTimeLapseViewportPolicy {
    fun resolveFogViewportBounds(
        liveViewport: FogViewportBounds?,
        packBBox: RegionPackCatalogBBox?,
    ): FogViewportBounds = when {
        liveViewport != null -> liveViewport
        packBBox != null -> FogViewportBounds(
            minLat = packBBox.minLat,
            maxLat = packBBox.maxLat,
            minLon = packBBox.minLon,
            maxLon = packBBox.maxLon,
            zoom = 12.6,
        )
        else -> FogViewportBounds.DEFAULT_WORLD
    }
}

@Composable
private fun AtlasTimeLapseFallbackCanvas(
    visibleHexCount: Int,
    totalHexCount: Int,
) {
    val theme = LocalTvTheme.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.mapFog.ground),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(color = theme.mapFog.fog)
            val fraction = if (totalHexCount > 0) {
                (visibleHexCount.toFloat() / totalHexCount.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val radius = (minOf(w, h) * 0.36f) * (0.25f + 0.75f * fraction)
            val cx = w * 0.50f
            val cy = h * 0.42f
            val hexPath = Path().apply {
                for (i in 0 until 6) {
                    val angle = (kotlin.math.PI / 3.0) * i - (kotlin.math.PI / 6.0)
                    val px = cx + (radius * kotlin.math.cos(angle)).toFloat()
                    val py = cy + (radius * kotlin.math.sin(angle)).toFloat()
                    if (i == 0) moveTo(px, py) else lineTo(px, py)
                }
                close()
            }
            drawPath(path = hexPath, color = theme.mapFog.ground)
            drawPath(
                path = hexPath,
                color = theme.mapFog.frontierStroke,
                style = Stroke(width = 4f, join = StrokeJoin.Miter),
            )
        }
    }
}
