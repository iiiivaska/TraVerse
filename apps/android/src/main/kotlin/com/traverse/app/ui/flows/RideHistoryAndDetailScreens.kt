package com.traverse.app.ui.flows

import android.app.Activity
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.traverse.app.di.OverviewBasemapExtractor
import com.traverse.app.ui.components.LiveMapHost
import com.traverse.app.ui.components.LocalMapHost
import com.traverse.app.ui.components.OSM_ATTRIBUTION
import com.traverse.app.ui.components.TraVerseCompactChipButton
import com.traverse.app.ui.components.TraVerseSecondaryTopBar
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.components.offlineStyle
import com.traverse.app.ui.components.strongBorder
import com.traverse.app.ui.io.AndroidShareExportGateway
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.components.TvInverseHeaderPill
import com.traverse.designsystem.components.TvLeaderRow
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvSecondaryButton
import com.traverse.designsystem.components.TvSecondaryButtonState
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.domain.model.Bike
import com.traverse.domain.model.RideSummary
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.presentation.history.RideDetailUiState
import com.traverse.presentation.history.RideDetailViewModel
import com.traverse.presentation.history.RideHistoryUiState
import com.traverse.presentation.history.RideSourceFilter
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

data class RideTrackBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
) {
    val centerLat: Double
        get() = (minLat + maxLat) * 0.5

    val centerLon: Double
        get() = (minLon + maxLon) * 0.5

    val isDegenerate: Boolean
        get() = abs(maxLat - minLat) < 1e-5 && abs(maxLon - minLon) < 1e-5
}

object RideDetailTrackGeoJsonBuilder {
    const val SOURCE_ID: String = "ride-detail-segments"
    const val CASING_LAYER_ID: String = "ride-detail-casing"
    const val LINE_LAYER_ID: String = "ride-detail-line"
    const val MOTORIZED_LAYER_ID: String = "ride-detail-motorized"
    const val PROP_SEGMENT_INDEX: String = "segment_index"
    const val PROP_MOTORIZED: String = "motorized"

    // INVARIANT: Each surviving displaySegment becomes an independent GeoJSON LineString so cut Privacy Zones or pauses never draw straight chords.
    fun buildSegmentsFeatureCollection(displaySegments: List<TrackSegment>): FeatureCollection {
        if (displaySegments.isEmpty()) return FeatureCollection.fromFeatures(emptyList())
        val features = ArrayList<Feature>(displaySegments.size)
        for (segment in displaySegments) {
            val coords = segment.points
                .filter { it.latDeg.isFinite() && it.lonDeg.isFinite() }
                .map { Point.fromLngLat(it.lonDeg, it.latDeg) }
            if (coords.size < 2) continue
            val feature = Feature.fromGeometry(LineString.fromLngLats(coords))
            feature.addNumberProperty(PROP_SEGMENT_INDEX, segment.index)
            feature.addBooleanProperty(PROP_MOTORIZED, segment.suspectedMotorized)
            features.add(feature)
        }
        return FeatureCollection.fromFeatures(features)
    }

    fun computeBounds(displaySegments: List<TrackSegment>): RideTrackBounds? {
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        var found = false
        for (segment in displaySegments) {
            for (pt in segment.points) {
                if (!pt.latDeg.isFinite() || !pt.lonDeg.isFinite()) continue
                found = true
                if (pt.latDeg < minLat) minLat = pt.latDeg
                if (pt.latDeg > maxLat) maxLat = pt.latDeg
                if (pt.lonDeg < minLon) minLon = pt.lonDeg
                if (pt.lonDeg > maxLon) maxLon = pt.lonDeg
            }
        }
        if (!found) return null
        return RideTrackBounds(
            minLat = minLat,
            maxLat = maxLat,
            minLon = minLon,
            maxLon = maxLon,
        )
    }
}

object RideHistoryUiFormatter {
    const val DELETED_BIKE_LABEL_RU: String = "Байк удалён / Без байка"
    const val NO_BIKE_LABEL_RU: String = "Без байка"
    private val RU_LOCALE: Locale = Locale("ru", "RU")
    private val FALLBACK_TITLE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM, HH:mm", RU_LOCALE)
    private val FULL_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm", RU_LOCALE)

    fun formatRideTitle(
        title: String?,
        startedAtMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val trimmed = title?.trim()
        if (!trimmed.isNullOrEmpty()) return trimmed
        val formatted = Instant.ofEpochMilli(startedAtMs.coerceAtLeast(0L))
            .atZone(zoneId)
            .format(FALLBACK_TITLE_FORMATTER)
        return "Заезд · $formatted"
    }

    fun formatRideDateTime(
        startedAtMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String = Instant.ofEpochMilli(startedAtMs.coerceAtLeast(0L))
        .atZone(zoneId)
        .format(FULL_DATE_FORMATTER)

    fun formatDurationHuman(durationMs: Long): String {
        val totalMinutes = (durationMs.coerceAtLeast(0L) / 60_000L)
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0L -> "${hours}ч ${minutes}м"
            totalMinutes > 0L -> "${minutes}м"
            durationMs > 0L -> "< 1м"
            else -> "0м"
        }
    }

    fun sourceBadgeLabel(provider: SourceProvider): String = when (provider) {
        SourceProvider.NATIVE_GPS -> "GPS"
        SourceProvider.FILE_IMPORT_FIT -> "FIT"
        SourceProvider.FILE_IMPORT_GPX -> "GPX"
        SourceProvider.FILE_IMPORT_TCX -> "TCX"
        SourceProvider.APPLE_HEALTHKIT -> "Health"
    }

    fun isRideBikeDeleted(rideBikeId: UuidV7?, availableBikes: List<Bike>): Boolean =
        rideBikeId != null && availableBikes.none { it.id == rideBikeId }

    // INVARIANT: StorageRepository.updateRideMetadata rejects unknown bikeIds; coerce deleted bikes to null so title rename succeeds.
    fun resolveEditableBikeId(rideBikeId: UuidV7?, availableBikes: List<Bike>): UuidV7? {
        if (rideBikeId == null) return null
        return if (availableBikes.any { it.id == rideBikeId }) rideBikeId else null
    }

    fun resolveRideBikeDisplayLabel(rideBikeId: UuidV7?, availableBikes: List<Bike>): String {
        if (rideBikeId == null) return NO_BIKE_LABEL_RU
        val matched = availableBikes.firstOrNull { it.id == rideBikeId }
        return matched?.name ?: DELETED_BIKE_LABEL_RU
    }

    fun formatAvgSpeedKmh(distanceMeters: Double, durationMs: Long): String {
        if (distanceMeters <= 0.0 || durationMs <= 0L) return "0.0 км/ч"
        val kmh = (distanceMeters / (durationMs / 1000.0)) * 3.6
        return if (kmh.isFinite()) "${TraVerseUiProjector.formatDecimal(kmh, 1)} км/ч" else "0.0 км/ч"
    }
}

object RideDetailExportHelper {
    private const val SHARED_EXPORTS_DIR = "shared_exports"

    fun prepareMaskedGpxFile(
        cacheDir: File,
        rideTitle: String,
        snapshot: UnifiedExportSnapshot,
    ): File {
        val exportDir = File(cacheDir, SHARED_EXPORTS_DIR)
        exportDir.mkdirs()
        val gpxFile = File(exportDir, "traverse-ride-${snapshot.rideId.value}.gpx")
        gpxFile.writeText(
            AndroidShareExportGateway.buildMaskedGpxXml(rideTitle, snapshot),
            Charsets.UTF_8,
        )
        return gpxFile
    }

    fun launchMaskedGpxSharesheet(
        context: Context,
        gpxFile: File,
        rideTitle: String,
        summaryText: String,
    ) {
        val authority = "${context.packageName}.fileprovider"
        val gpxUri = FileProvider.getUriForFile(context, authority, gpxFile)
        val sendIntent = AndroidShareExportGateway.buildShareIntent(
            gpxUri = gpxUri,
            postcardUri = null,
            summaryText = summaryText,
            rideTitle = rideTitle,
        )
        val chooser = Intent.createChooser(sendIntent, "Экспорт трека .GPX 1.1").apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }
}

private const val INITIAL_VISIBLE_HISTORY_RIDES = 25

@Composable
fun RideHistoryLedgerSection(
    state: RideHistoryUiState,
    onSelectSourceFilter: (RideSourceFilter) -> Unit,
    onSelectBikeFilter: (UuidV7?) -> Unit,
    onOpenRideDetail: (UuidV7) -> Unit,
    onResetFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    var visibleLimit by remember(state.sourceFilter, state.bikeFilterId) {
        mutableIntStateOf(INITIAL_VISIBLE_HISTORY_RIDES)
    }
    val visibleSummaries = remember(state.filteredSummaries, visibleLimit) {
        state.filteredSummaries.take(visibleLimit)
    }
    val remainingCount = (state.filteredSummaries.size - visibleSummaries.size).coerceAtLeast(0)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.surfaceAtlasDock,
        border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            TvInverseHeaderPill(
                title = "ИСТОРИЯ ЗАЕЗДОВ · SQLITE",
                value = "${TraVerseUiProjector.formatIntSpaced(state.totalRidesCount)} RIDE",
            )

            // Source filter chips: Все / GPS / Импорт
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val sourceFilters = listOf(
                    RideSourceFilter.ALL to "Все",
                    RideSourceFilter.NATIVE_GPS to "GPS",
                    RideSourceFilter.FILE_IMPORT to "Импорт",
                )
                sourceFilters.forEach { (filter, label) ->
                    TraVerseCompactChipButton(
                        label = label,
                        inverted = state.sourceFilter == filter,
                        onClick = { onSelectSourceFilter(filter) },
                    )
                }
            }

            // Bike selector chips: Все байки / each bike
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TraVerseCompactChipButton(
                    label = "Все байки",
                    inverted = state.bikeFilterId == null,
                    onClick = { onSelectBikeFilter(null) },
                )
                state.bikes.forEach { bike ->
                    TraVerseCompactChipButton(
                        label = bike.name,
                        inverted = state.bikeFilterId == bike.id,
                        onClick = { onSelectBikeFilter(bike.id) },
                    )
                }
            }

            // Aggregated filtered totals card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusMd),
                color = theme.colors.surfaceAtlasCard,
                border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(theme.metrics.spacingMd),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    ) {
                        RideHistoryTotalMetricCell(
                            label = "ЗАЕЗДОВ",
                            value = TraVerseUiProjector.formatIntSpaced(state.totalRidesCount),
                            valueColor = theme.colors.inkPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        RideHistoryTotalMetricCell(
                            label = "ДИСТАНЦИЯ",
                            value = "${TraVerseUiProjector.formatDecimal(state.totalDistanceKm, 1)} км",
                            valueColor = theme.colors.inkPrimary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    ) {
                        RideHistoryTotalMetricCell(
                            label = "ВРЕМЯ",
                            value = RideHistoryUiFormatter.formatDurationHuman(state.totalDurationMs),
                            valueColor = theme.colors.inkSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        RideHistoryTotalMetricCell(
                            label = "ГЕКСОВ",
                            value = "+${TraVerseUiProjector.formatIntSpaced(state.totalUnlockedHexes)}",
                            valueColor = theme.colors.accentAmber,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            val historyError = state.errorMessage
            if (!historyError.isNullOrBlank()) {
                TvToast(message = historyError, tone = TvToastTone.Error)
            }

            when {
                state.isLoading && state.allSummaries.isEmpty() -> {
                    Text(
                        text = "Загрузка истории заездов…",
                        style = theme.typography.bodyCaption.textStyle,
                        color = theme.colors.inkSecondary,
                        modifier = Modifier.padding(vertical = theme.metrics.spacingSm),
                    )
                }

                state.allSummaries.isEmpty() -> {
                    RideHistoryEmptyStateCard(
                        title = "История заездов пока пуста",
                        subtitle = "Запишите первый заезд на вкладке «Атлас» или импортируйте .fit / .gpx / .tcx / .zip треки ниже.",
                        actionLabel = null,
                        onActionClick = null,
                    )
                }

                state.filteredSummaries.isEmpty() -> {
                    RideHistoryEmptyStateCard(
                        title = "Нет заездов по выбранному фильтру",
                        subtitle = "Попробуйте выбрать другой источник или сбросить фильтр по велосипеду.",
                        actionLabel = "СБРОСИТЬ ФИЛЬТРЫ",
                        onActionClick = onResetFilters,
                    )
                }

                else -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    ) {
                        visibleSummaries.forEach { summary ->
                            key(summary.id.value) {
                                RideHistorySummaryCard(
                                    summary = summary,
                                    bikes = state.bikes,
                                    onClick = { onOpenRideDetail(summary.id) },
                                )
                            }
                        }
                        if (remainingCount > 0) {
                            TvSecondaryButton(
                                title = "ПОКАЗАТЬ ЕЩЁ ($remainingCount)",
                                onClick = { visibleLimit += INITIAL_VISIBLE_HISTORY_RIDES },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RideHistoryTotalMetricCell(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
    ) {
        Text(
            text = label,
            style = theme.typography.monoCapsule.textStyle,
            color = theme.colors.inkMuted,
            maxLines = 1,
        )
        Text(
            text = value,
            style = theme.typography.monoMetricMd.textStyle.copy(fontWeight = FontWeight.Bold),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RideHistoryEmptyStateCard(
    title: String,
    subtitle: String,
    actionLabel: String?,
    onActionClick: (() -> Unit)?,
) {
    val theme = LocalTvTheme.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(theme.metrics.radiusMd),
        color = theme.colors.surfaceAtlasCard,
        border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            Text(
                text = title,
                style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.SemiBold),
                color = theme.colors.inkPrimary,
            )
            Text(
                text = subtitle,
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkSecondary,
            )
            if (actionLabel != null && onActionClick != null) {
                TvSecondaryButton(
                    title = actionLabel,
                    onClick = onActionClick,
                )
            }
        }
    }
}

@Composable
private fun RideHistorySummaryCard(
    summary: RideSummary,
    bikes: List<Bike>,
    onClick: () -> Unit,
) {
    val theme = LocalTvTheme.current
    val titleText = remember(summary.title, summary.startedAtMs) {
        RideHistoryUiFormatter.formatRideTitle(summary.title, summary.startedAtMs)
    }
    val dateText = remember(summary.startedAtMs) {
        RideHistoryUiFormatter.formatRideDateTime(summary.startedAtMs)
    }
    val distanceText = remember(summary.distanceMeters) {
        "${TraVerseUiProjector.formatDecimal(summary.distanceMeters / 1000.0, 1)} км"
    }
    val durationText = remember(summary.durationMs) {
        RideHistoryUiFormatter.formatDurationHuman(summary.durationMs)
    }
    val sourceBadge = remember(summary.provenance.sourceProvider) {
        RideHistoryUiFormatter.sourceBadgeLabel(summary.provenance.sourceProvider)
    }
    val bikeLabel = remember(summary.bikeId, bikes) {
        RideHistoryUiFormatter.resolveRideBikeDisplayLabel(summary.bikeId, bikes)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = theme.metrics.touchMin)
            .semantics {
                role = Role.Button
                contentDescription = "$titleText, $distanceText, +${summary.unlockedHexCount} гексов"
            },
        shape = RoundedCornerShape(theme.metrics.radiusMd),
        color = theme.colors.surfaceAtlasCard,
        border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = titleText,
                    style = theme.typography.bodyMedium.textStyle.copy(fontWeight = FontWeight.SemiBold),
                    color = theme.colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "+${TraVerseUiProjector.formatIntSpaced(summary.unlockedHexCount)} гексов",
                    style = theme.typography.monoCapsule.textStyle.copy(fontWeight = FontWeight.Bold),
                    color = theme.colors.accentAmber,
                    modifier = Modifier.padding(start = theme.metrics.spacingSm),
                )
            }

            Text(
                text = "$dateText · $distanceText · $durationText",
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RideHistorySmallBadge(
                    label = sourceBadge,
                    bgColor = theme.colors.accentCobaltTint,
                    textColor = theme.colors.accentCorridor,
                    borderColor = theme.colors.accentCorridor,
                )
                RideHistorySmallBadge(
                    label = bikeLabel,
                    bgColor = theme.colors.surfaceBase,
                    textColor = theme.colors.inkSecondary,
                    borderColor = theme.colors.borderAtlasSubtle,
                )
            }
        }
    }
}

@Composable
private fun RideHistorySmallBadge(
    label: String,
    bgColor: Color,
    textColor: Color,
    borderColor: Color,
) {
    val theme = LocalTvTheme.current
    Surface(
        shape = RoundedCornerShape(theme.metrics.radiusSm),
        color = bgColor,
        border = BorderStroke(theme.hairlineBorder, borderColor),
    ) {
        Text(
            text = label,
            style = theme.typography.monoCapsule.textStyle,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(
                horizontal = theme.metrics.spacingSm,
                vertical = theme.metrics.spacingXs,
            ),
        )
    }
}

@Composable
fun RideDetailScreen(
    state: RideDetailUiState,
    statusMessage: String?,
    statusTone: TvToastTone,
    onBack: () -> Unit,
    onTogglePrivacyPreview: () -> Unit,
    onSaveMetadata: (title: String?, bikeId: UuidV7?) -> Unit,
    onExportPostcard: () -> Unit,
    onExportGpx: () -> Unit,
    onConfirmDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val ride = state.ride
    val displayTitle = remember(ride?.title, ride?.startedAtMs) {
        if (ride != null) {
            RideHistoryUiFormatter.formatRideTitle(ride.title, ride.startedAtMs)
        } else {
            "Детали заезда"
        }
    }

    var isEditingMetadata by remember(ride?.id) { mutableStateOf(false) }
    var draftTitle by remember(ride?.id, ride?.title) { mutableStateOf(ride?.title.orEmpty()) }
    var draftBikeId by remember(ride?.id, ride?.bikeId, state.bikes) {
        mutableStateOf(RideHistoryUiFormatter.resolveEditableBikeId(ride?.bikeId, state.bikes))
    }
    var showDeleteDialog by remember(ride?.id) { mutableStateOf(false) }

    if (showDeleteDialog && ride != null) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = {
                Text(
                    text = "Удалить «$displayTitle»?",
                    style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                    color = theme.colors.inkPrimary,
                )
            },
            text = {
                Text(
                    text = "Заезд будет удалён из истории, пробег привязанного велосипеда пересчитается, а уникальные для этого трека гексы H3 вернутся в туман.",
                    style = theme.typography.bodyRegular.textStyle,
                    color = theme.colors.inkSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onConfirmDelete()
                    },
                ) {
                    Text(
                        text = "Удалить",
                        style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                        color = theme.colors.accentTimerRed,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(
                        text = "Отмена",
                        style = theme.typography.monoLabel.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase),
    ) {
        TraVerseSecondaryTopBar(
            parentLabel = "Данные",
            screenTitle = displayTitle,
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            if (state.isLoading && ride == null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(theme.metrics.radiusLg),
                    color = theme.colors.surfaceAtlasDock,
                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
                ) {
                    Text(
                        text = "Загрузка трека и профиля высот…",
                        style = theme.typography.bodyRegular.textStyle,
                        color = theme.colors.inkSecondary,
                        modifier = Modifier.padding(theme.metrics.spacingLg),
                    )
                }
            } else if (ride == null) {
                TvToast(
                    message = state.errorMessage ?: "Заезд не найден",
                    tone = TvToastTone.Error,
                )
                TvSecondaryButton(
                    title = "ВЕРНУТЬСЯ К ДАННЫМ",
                    onClick = onBack,
                )
            } else {
                // Live MapLibre Track Preview (independent displaySegments, 0 cross-zone chords)
                RideDetailTrackMapCard(
                    displaySegments = state.displaySegments,
                    isMaskPrivacyZonesOnPreview = state.isMaskPrivacyZonesOnPreview,
                    activePrivacyZoneCount = state.activePrivacyZoneCount,
                    onTogglePrivacyPreview = onTogglePrivacyPreview,
                )

                // Key Metrics + Bike / Source badges
                val kmText = TraVerseUiProjector.formatDecimal(ride.distanceMeters / 1000.0, 1)
                val durationText = RideHistoryUiFormatter.formatDurationHuman(ride.endedAtMs - ride.startedAtMs)
                val speedText = RideHistoryUiFormatter.formatAvgSpeedKmh(
                    distanceMeters = ride.distanceMeters,
                    durationMs = ride.endedAtMs - ride.startedAtMs,
                )
                val dateText = RideHistoryUiFormatter.formatRideDateTime(ride.startedAtMs)
                val bikeLabel = RideHistoryUiFormatter.resolveRideBikeDisplayLabel(ride.bikeId, state.bikes)
                val sourceBadge = RideHistoryUiFormatter.sourceBadgeLabel(ride.provenance.sourceProvider)

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(theme.metrics.radiusLg),
                    color = theme.colors.surfaceAtlasDock,
                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(theme.metrics.spacingMd),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    ) {
                        TvInverseHeaderPill(
                            title = "$sourceBadge · $dateText".uppercase(),
                            value = "+${TraVerseUiProjector.formatIntSpaced(ride.unlockedHexIds.size)} H3",
                        )
                        Text(
                            text = displayTitle,
                            style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
                            color = theme.colors.inkPrimary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        ) {
                            RideHistoryTotalMetricCell(
                                label = "ДИСТАНЦИЯ",
                                value = "$kmText км",
                                valueColor = theme.colors.inkPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            RideHistoryTotalMetricCell(
                                label = "ВРЕМЯ",
                                value = durationText,
                                valueColor = theme.colors.inkPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            RideHistoryTotalMetricCell(
                                label = "СР. СКОРОСТЬ",
                                value = speedText,
                                valueColor = theme.colors.accentCorridor,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        TvLeaderRow(
                            label = "ВЕЛОСИПЕД",
                            value = bikeLabel,
                            accent = if (RideHistoryUiFormatter.isRideBikeDeleted(ride.bikeId, state.bikes)) {
                                TvLeaderRowAccent.Amber
                            } else {
                                TvLeaderRowAccent.Default
                            },
                        )
                        TvLeaderRow(
                            label = "СЕГМЕНТОВ НА КАРТЕ",
                            value = "${state.displaySegments.size}",
                            accent = TvLeaderRowAccent.Cobalt,
                        )
                    }
                }

                // 48-Point DEM / GPS Elevation Profile Chart
                RideDetailElevationCard(
                    elevationGainMeters = state.elevationGainMeters,
                    peakElevationMeters = state.peakElevationMeters,
                    maxGradePercent = state.maxGradePercent,
                    elevationProfileMeters = state.elevationProfileMeters,
                    hasElevationData = state.hasElevationData,
                )

                // Inline Metadata Edit Card (Title + Bike Reassignment with deleted-bike fallback)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(theme.metrics.radiusLg),
                    color = theme.colors.surfaceAtlasDock,
                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(theme.metrics.spacingMd),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    ) {
                        TvInverseHeaderPill(
                            title = "РЕДАКТИРОВАНИЕ ЗАЕЗДА",
                            value = if (isEditingMetadata) "РЕДАКТОР" else "НАЗВАНИЕ И БАЙК",
                        )
                        if (!isEditingMetadata) {
                            TvSecondaryButton(
                                title = "ИЗМЕНИТЬ НАЗВАНИЕ И БАЙК",
                                onClick = {
                                    draftTitle = ride.title.orEmpty()
                                    draftBikeId = RideHistoryUiFormatter.resolveEditableBikeId(ride.bikeId, state.bikes)
                                    isEditingMetadata = true
                                },
                            )
                        } else {
                            val isDeletedBike = RideHistoryUiFormatter.isRideBikeDeleted(ride.bikeId, state.bikes)
                            val unassignedChipLabel = if (isDeletedBike) {
                                RideHistoryUiFormatter.DELETED_BIKE_LABEL_RU
                            } else {
                                RideHistoryUiFormatter.NO_BIKE_LABEL_RU
                            }
                            OutlinedTextField(
                                value = draftTitle,
                                onValueChange = { draftTitle = it },
                                label = {
                                    Text(
                                        text = "Название заезда",
                                        style = theme.typography.bodyCaption.textStyle,
                                    )
                                },
                                singleLine = true,
                                textStyle = theme.typography.bodyMedium.textStyle,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = "ПРИВЯЗАННЫЙ ВЕЛОСИПЕД",
                                style = theme.typography.monoCapsule.textStyle,
                                color = theme.colors.inkMuted,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                            ) {
                                TraVerseCompactChipButton(
                                    label = unassignedChipLabel,
                                    inverted = draftBikeId == null,
                                    onClick = { draftBikeId = null },
                                )
                                state.bikes.forEach { bike ->
                                    TraVerseCompactChipButton(
                                        label = bike.name,
                                        inverted = draftBikeId == bike.id,
                                        onClick = { draftBikeId = bike.id },
                                    )
                                }
                            }
                            if (isDeletedBike) {
                                Text(
                                    text = "Предыдущий байк удалён из Гаража — при сохранении привязка безопасно очистится (или выберите новый байк).",
                                    style = theme.typography.bodyCaption.textStyle,
                                    color = theme.colors.inkSecondary,
                                )
                            }
                            TvPrimaryButton(
                                title = "СОХРАНИТЬ ИЗМЕНЕНИЯ",
                                onClick = {
                                    onSaveMetadata(draftTitle, draftBikeId)
                                    isEditingMetadata = false
                                },
                                state = if (state.isSavingMetadata) {
                                    TvPrimaryButtonState.Loading
                                } else {
                                    TvPrimaryButtonState.Default
                                },
                            )
                            TvSecondaryButton(
                                title = "ОТМЕНА",
                                onClick = { isEditingMetadata = false },
                                state = if (state.isSavingMetadata) {
                                    TvSecondaryButtonState.Disabled
                                } else {
                                    TvSecondaryButtonState.Default
                                },
                            )
                        }
                    }
                }

                // Re-Export Card (9:16 Postcard PNG & GPX 1.1 — Privacy Zones ALWAYS masked)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(theme.metrics.radiusLg),
                    color = theme.colors.surfaceAtlasDock,
                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(theme.metrics.spacingMd),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    ) {
                        TvInverseHeaderPill(
                            title = "ЭКСПОРТ · PRIVACY-SAFE",
                            value = if (state.isExternalShareAllowed) "9:16 + GPX" else "ЛОКАЛЬНО",
                        )
                        if (!state.isExternalShareAllowed) {
                            TvToast(
                                message = state.shareBlockedReason ?: RideDetailViewModel.HEALTHKIT_SHARE_BLOCKED_RU,
                                tone = TvToastTone.Info,
                            )
                        }
                        if (!statusMessage.isNullOrBlank()) {
                            TvToast(message = statusMessage, tone = statusTone)
                        }
                        val detailError = state.errorMessage
                        if (!detailError.isNullOrBlank()) {
                            TvToast(message = detailError, tone = TvToastTone.Error)
                        }
                        TvPrimaryButton(
                            title = "ПОДЕЛИТЬСЯ ОТКРЫТКОЙ 9:16",
                            onClick = onExportPostcard,
                            state = when {
                                state.isPreparingExport -> TvPrimaryButtonState.Loading
                                !state.isExternalShareAllowed -> TvPrimaryButtonState.Disabled
                                else -> TvPrimaryButtonState.Default
                            },
                        )
                        TvSecondaryButton(
                            title = "ЭКСПОРТ .GPX 1.1 (PRIVACY-SAFE)",
                            onClick = onExportGpx,
                            state = if (state.isExternalShareAllowed && !state.isPreparingExport) {
                                TvSecondaryButtonState.Default
                            } else {
                                TvSecondaryButtonState.Disabled
                            },
                        )
                    }
                }

                // Delete Ride Action
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(theme.metrics.radiusLg),
                    color = theme.colors.surfaceAtlasCard,
                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(theme.metrics.spacingMd),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    ) {
                        Text(
                            text = "УДАЛЕНИЕ ЗАЕЗДА",
                            style = theme.typography.monoCapsule.textStyle,
                            color = theme.colors.accentTimerRed,
                        )
                        Text(
                            text = "Удалит запись из main.sqlite, скорректирует пробег велосипеда и пересоберёт открытые гексы Атласа.",
                            style = theme.typography.bodyCaption.textStyle,
                            color = theme.colors.inkSecondary,
                        )
                        TvSecondaryButton(
                            title = if (state.isDeleting) "УДАЛЕНИЕ…" else "УДАЛИТЬ ЗАЕЗД",
                            onClick = { showDeleteDialog = true },
                            state = if (state.isDeleting) {
                                TvSecondaryButtonState.Disabled
                            } else {
                                TvSecondaryButtonState.Default
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RideDetailTrackMapCard(
    displaySegments: List<TrackSegment>,
    isMaskPrivacyZonesOnPreview: Boolean,
    activePrivacyZoneCount: Int,
    onTogglePrivacyPreview: () -> Unit,
) {
    val theme = LocalTvTheme.current
    val host = LocalMapHost.current
    val mapHeight = theme.metrics.touchHudPrimary * 4

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.surfaceAtlasDock,
        border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(mapHeight)
                    .clip(RoundedCornerShape(theme.metrics.radiusLg)),
            ) {
                if (host != null) {
                    RideDetailLiveMapLibreView(
                        host = host,
                        displaySegments = displaySegments,
                    )
                } else {
                    RideDetailFallbackTrackCanvas(displaySegments = displaySegments)
                }

                // On-device Privacy Zone preview toggle pill (external exports ALWAYS mask Privacy Zones!)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(theme.metrics.spacingSm),
                ) {
                    TraVerseCompactChipButton(
                        label = if (isMaskPrivacyZonesOnPreview) "Показать полный трек" else "Скрыть дом",
                        inverted = isMaskPrivacyZonesOnPreview,
                        onClick = onTogglePrivacyPreview,
                    )
                }

                if (host == null) {
                    Text(
                        text = OSM_ATTRIBUTION,
                        style = theme.typography.bodyCaption.textStyle,
                        color = theme.colors.inkPrimary,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .background(theme.colors.surfaceCard)
                            .padding(horizontal = theme.metrics.spacingXs),
                    )
                }
            }

            val caption = when {
                activePrivacyZoneCount == 0 ->
                    "Зоны приватности не заданы · на карте показан полный трек"
                isMaskPrivacyZonesOnPreview ->
                    "Скрыть дом: ВКЛ · ${formatHiddenPrivacyZonesRu(activePrivacyZoneCount)} (превью)"
                else ->
                    "Показать полный трек (только на экране) · Экспорт 9:16 и .gpx всегда маскирует Privacy Zone"
            }
            Text(
                text = caption,
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkSecondary,
                modifier = Modifier.padding(
                    start = theme.metrics.spacingMd,
                    end = theme.metrics.spacingMd,
                    bottom = theme.metrics.spacingMd,
                ),
            )
        }
    }
}

@Composable
private fun RideDetailLiveMapLibreView(
    host: LiveMapHost,
    displaySegments: List<TrackSegment>,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val theme = LocalTvTheme.current
    val density = LocalDensity.current
    val boundsPaddingPx = remember(density, theme.metrics.spacing3xl) {
        with(density) { theme.metrics.spacing3xl.roundToPx() }
    }
    val topOverlayPaddingPx = remember(density, theme.metrics.spacing3xl, theme.metrics.touchMin) {
        with(density) { (theme.metrics.spacing3xl + theme.metrics.touchMin).roundToPx() }
    }
    val downloadState by host.downloadState.collectAsStateWithLifecycle()
    val installedPackDir = remember(host, downloadState) {
        host.resolveInstalledPackDir(downloadState)
    }
    val regionalTiles = remember(installedPackDir) {
        installedPackDir?.let { File(it, "basemap.pmtiles").takeIf(File::isFile) }
    }
    val packBBox = remember(host, downloadState, regionalTiles) {
        if (regionalTiles != null) host.resolvePackBBox(downloadState) else null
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

    // INVARIANT: TextureView prevents SurfaceView punch-through artifacts inside RideDetail's verticalScroll container.
    val view = remember(context, owner) {
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)).apply {
            onCreate(null)
        }
    }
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

    val trackGeoJson = remember(displaySegments) {
        RideDetailTrackGeoJsonBuilder.buildSegmentsFeatureCollection(displaySegments)
    }
    val trackBounds = remember(displaySegments) {
        RideDetailTrackGeoJsonBuilder.computeBounds(displaySegments)
    }

    DisposableEffect(map, theme, regionalTiles, overviewTilesFile, packBBox) {
        val active = map
        var valid = true
        style = null
        if (active != null) {
            active.uiSettings.isLogoEnabled = false
            active.uiSettings.isAttributionEnabled = true
            val styleJson = offlineStyle(
                overviewTiles = overviewTilesFile,
                regionalTiles = regionalTiles,
                regionalPackBBox = packBBox,
                theme = theme,
                relief = false,
            )
            active.setStyle(Style.Builder().fromJson(styleJson)) { loaded ->
                if (!valid) return@setStyle
                val source = GeoJsonSource(RideDetailTrackGeoJsonBuilder.SOURCE_ID, trackGeoJson)
                loaded.addSource(source)
                val casingLayer = LineLayer(
                    RideDetailTrackGeoJsonBuilder.CASING_LAYER_ID,
                    RideDetailTrackGeoJsonBuilder.SOURCE_ID,
                ).withProperties(
                    PropertyFactory.lineColor(theme.mapFog.roadFill.toArgb()),
                    PropertyFactory.lineWidth(7.0f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
                val cleanTrackLayer = LineLayer(
                    RideDetailTrackGeoJsonBuilder.LINE_LAYER_ID,
                    RideDetailTrackGeoJsonBuilder.SOURCE_ID,
                ).withFilter(
                    Expression.neq(
                        Expression.get(RideDetailTrackGeoJsonBuilder.PROP_MOTORIZED),
                        Expression.literal(true),
                    ),
                ).withProperties(
                    PropertyFactory.lineColor(theme.mapFog.track.toArgb()),
                    PropertyFactory.lineWidth(4.2f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
                val motorizedTrackLayer = LineLayer(
                    RideDetailTrackGeoJsonBuilder.MOTORIZED_LAYER_ID,
                    RideDetailTrackGeoJsonBuilder.SOURCE_ID,
                ).withFilter(
                    Expression.eq(
                        Expression.get(RideDetailTrackGeoJsonBuilder.PROP_MOTORIZED),
                        Expression.literal(true),
                    ),
                ).withProperties(
                    PropertyFactory.lineColor(theme.colors.accentTimerRed.toArgb()),
                    PropertyFactory.lineWidth(4.2f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineDasharray(arrayOf(2.0f, 1.5f)),
                )
                loaded.addLayer(casingLayer)
                loaded.addLayer(cleanTrackLayer)
                loaded.addLayer(motorizedTrackLayer)
                style = loaded
            }
        }
        onDispose { valid = false }
    }

    LaunchedEffect(style, trackGeoJson) {
        style
            ?.getSourceAs<GeoJsonSource>(RideDetailTrackGeoJsonBuilder.SOURCE_ID)
            ?.setGeoJson(trackGeoJson)
    }

    LaunchedEffect(map, style, trackBounds, boundsPaddingPx, topOverlayPaddingPx) {
        val active = map ?: return@LaunchedEffect
        if (style == null || trackBounds == null) return@LaunchedEffect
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
            active.moveCamera(
                CameraUpdateFactory.newLatLngBounds(
                    bounds,
                    boundsPaddingPx,
                    topOverlayPaddingPx,
                    boundsPaddingPx,
                    boundsPaddingPx,
                ),
            )
        }
    }
}

private fun formatHiddenPrivacyZonesRu(count: Int): String {
    val abs = count.coerceAtLeast(0)
    val mod100 = abs % 100
    val mod10 = abs % 10
    return when {
        mod100 in 11..14 -> "скрыто $abs зон приватности"
        mod10 == 1 -> "скрыта $abs зона приватности"
        mod10 in 2..4 -> "скрыты $abs зоны приватности"
        else -> "скрыто $abs зон приватности"
    }
}

@Composable
private fun RideDetailFallbackTrackCanvas(
    displaySegments: List<TrackSegment>,
) {
    val theme = LocalTvTheme.current
    val bounds = remember(displaySegments) {
        RideDetailTrackGeoJsonBuilder.computeBounds(displaySegments)
    }
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.mapFog.ground),
    ) {
        val w = size.width
        val h = size.height
        val pad = minOf(w, h) * 0.14f
        val drawW = (w - pad * 2f).coerceAtLeast(1f)
        val drawH = (h - pad * 2f).coerceAtLeast(1f)
        val b = bounds ?: return@Canvas
        val lonSpan = (b.maxLon - b.minLon).takeIf { it > 1e-6 } ?: 1e-4
        val latSpan = (b.maxLat - b.minLat).takeIf { it > 1e-6 } ?: 1e-4
        val casingPx = theme.strongBorder.toPx() * 3.4f
        val trackPx = theme.strongBorder.toPx() * 2.0f

        for (segment in displaySegments) {
            if (segment.points.size < 2) continue
            val path = Path()
            segment.points.forEachIndexed { idx, pt ->
                val x = pad + (((pt.lonDeg - b.minLon) / lonSpan).toFloat().coerceIn(0f, 1f)) * drawW
                val y = pad + (1f - ((pt.latDeg - b.minLat) / latSpan).toFloat().coerceIn(0f, 1f)) * drawH
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = theme.mapFog.roadFill,
                style = Stroke(width = casingPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                path = path,
                color = if (segment.suspectedMotorized) theme.colors.accentTimerRed else theme.mapFog.track,
                style = Stroke(width = trackPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

@Composable
private fun RideDetailElevationCard(
    elevationGainMeters: Double,
    peakElevationMeters: Double?,
    maxGradePercent: Double,
    elevationProfileMeters: List<Double>,
    hasElevationData: Boolean,
) {
    val theme = LocalTvTheme.current
    val safeSamples = remember(elevationProfileMeters) {
        elevationProfileMeters.filter { it.isFinite() }
    }
    val gainInt = elevationGainMeters.roundToInt().coerceAtLeast(0)
    val peakText = peakElevationMeters?.takeIf { it.isFinite() }?.let { "${it.roundToInt()} м" } ?: "—"
    val gradeText = if (hasElevationData) "${TraVerseUiProjector.formatDecimal(maxGradePercent, 1)}%" else "—"
    val gainText = if (hasElevationData) "+${TraVerseUiProjector.formatIntSpaced(gainInt)} м" else "—"
    val chartHeight = theme.metrics.touchHudPrimary + theme.metrics.touchMin

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.surfaceAtlasDock,
        border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            TvInverseHeaderPill(
                title = "ПРОФИЛЬ ВЫСОТ · 48 ТОЧЕК DEM",
                value = if (hasElevationData) "+$gainInt М" else "НЕТ ДАННЫХ",
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                RideHistoryTotalMetricCell(
                    label = "НАБОР",
                    value = gainText,
                    valueColor = theme.colors.inkPrimary,
                    modifier = Modifier.weight(1f),
                )
                RideHistoryTotalMetricCell(
                    label = "ПИК",
                    value = peakText,
                    valueColor = theme.colors.accentAmber,
                    modifier = Modifier.weight(1f),
                )
                RideHistoryTotalMetricCell(
                    label = "МАКС. УКЛОН",
                    value = gradeText,
                    valueColor = theme.colors.accentCorridor,
                    modifier = Modifier.weight(1f),
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(chartHeight)
                    .clip(RoundedCornerShape(theme.metrics.radiusMd))
                    .background(theme.colors.surfaceAtlasCard),
                contentAlignment = Alignment.Center,
            ) {
                val gridColor = theme.colors.borderSubtle
                val lineColor = theme.colors.accentCorridor
                val peakHaloColor = theme.colors.surfaceDock
                val peakDotColor = theme.colors.accentAmber
                val hairlineWidth = theme.hairlineBorder
                val strokeWidth = theme.strongBorder
                val spacingSm = theme.metrics.spacingSm

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val hairlinePx = hairlineWidth.toPx()
                    val strokePx = strokeWidth.toPx()
                    val dotRadius = spacingSm.toPx() * 0.7f

                    drawLine(
                        color = gridColor,
                        start = Offset(0f, h * 0.25f),
                        end = Offset(w, h * 0.25f),
                        strokeWidth = hairlinePx,
                    )
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, h * 0.55f),
                        end = Offset(w, h * 0.55f),
                        strokeWidth = hairlinePx,
                    )
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, h * 0.85f),
                        end = Offset(w, h * 0.85f),
                        strokeWidth = hairlinePx,
                    )

                    if (!hasElevationData || safeSamples.size < 2) {
                        val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, h * 0.68f),
                            end = Offset(w, h * 0.68f),
                            strokeWidth = strokePx,
                            pathEffect = dash,
                        )
                        return@Canvas
                    }

                    val minElev = safeSamples.min()
                    val maxElev = safeSamples.max()
                    val span = maxElev - minElev
                    val isFlat = span <= 0.5
                    var peakIdx = 0
                    var peakVal = safeSamples[0]
                    val lastIdx = (safeSamples.size - 1).coerceAtLeast(1)
                    val pts = ArrayList<Offset>(safeSamples.size)

                    for (idx in safeSamples.indices) {
                        val elev = safeSamples[idx]
                        if (elev > peakVal) {
                            peakVal = elev
                            peakIdx = idx
                        }
                        val x = w * (idx.toFloat() / lastIdx.toFloat())
                        val normalized = if (isFlat) {
                            0.5f
                        } else {
                            ((elev - minElev) / span).toFloat().coerceIn(0f, 1f)
                        }
                        val y = h * (0.85f - normalized * 0.65f)
                        pts.add(Offset(x, y))
                    }

                    val linePath = Path().apply {
                        moveTo(pts[0].x, pts[0].y)
                        for (i in 1 until pts.size) {
                            val prev = pts[i - 1]
                            val curr = pts[i]
                            val midX = (prev.x + curr.x) * 0.5f
                            cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                        }
                    }
                    val areaPath = Path().apply {
                        addPath(linePath)
                        lineTo(w, h)
                        lineTo(0f, h)
                        close()
                    }
                    val fillBrush = Brush.verticalGradient(
                        colors = listOf(
                            lineColor.copy(alpha = 0.28f),
                            lineColor.copy(alpha = 0.03f),
                        ),
                    )
                    drawPath(path = areaPath, brush = fillBrush)
                    drawPath(
                        path = linePath,
                        color = lineColor,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    val peakPt = pts[peakIdx]
                    drawCircle(color = peakHaloColor, radius = dotRadius * 1.35f, center = peakPt)
                    drawCircle(color = peakDotColor, radius = dotRadius, center = peakPt)
                }

                if (!hasElevationData || safeSamples.size < 2) {
                    Text(
                        text = "Нет данных рельефа (GPS / DEM)",
                        style = theme.typography.bodyCaption.textStyle,
                        color = theme.colors.inkMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = theme.metrics.spacingMd),
                    )
                }
            }
        }
    }
}
