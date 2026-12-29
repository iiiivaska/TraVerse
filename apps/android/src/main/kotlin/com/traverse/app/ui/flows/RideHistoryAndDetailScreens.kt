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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.traverse.app.di.OverviewBasemapExtractor
import com.traverse.app.di.TraVerseWorldMapLibreBootstrap
import com.traverse.app.ui.components.Cartography35Assets
import com.traverse.app.ui.components.LiveMapHost
import com.traverse.app.ui.components.LocalMapHost
import com.traverse.app.ui.components.FogUnionGeometry
import com.traverse.app.ui.components.SparseFogUnionBuilder
import com.traverse.app.ui.components.TraVerseCompactChipButton
import com.traverse.app.ui.components.TraVerseElevationChart
import com.traverse.app.ui.components.TraVerseOsmAttributionBadge
import com.traverse.app.ui.components.TraVerseSecondaryTopBar
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.components.offlineWorldStyle
import com.traverse.app.ui.components.strongBorder
import com.traverse.app.ui.io.AndroidShareExportGateway
import com.traverse.app.ui.model.TerritoryDashboardProjection
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHaptics
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.RideSummary
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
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
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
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
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

enum class JournalSegment(val labelRu: String) {
    RIDES("Поездки"),
    PROGRESS("Прогресс"),
}

data class RideMonthGroup(
    val monthKey: String,
    val monthTitleRu: String,
    val rides: List<RideSummary>,
)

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
    const val CASING_HUD_TOP_LAYER_ID: String = "ride-detail-casing-hud-top"
    const val LINE_XRAY_LAYER_ID: String = "ride-detail-line-xray"
    const val MOTORIZED_XRAY_LAYER_ID: String = "ride-detail-motorized-xray"
    const val SCRUB_SOURCE_ID: String = "ride-detail-scrub-source"
    const val SCRUB_LAYER_ID: String = "ride-detail-scrub-marker"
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

    fun buildScrubPointFeatureCollection(coordinate: GeoCoordinate?): FeatureCollection {
        if (coordinate == null || !coordinate.latDeg.isFinite() || !coordinate.lonDeg.isFinite()) {
            return FeatureCollection.fromFeatures(emptyList())
        }
        return FeatureCollection.fromFeatures(
            listOf(Feature.fromGeometry(Point.fromLngLat(coordinate.lonDeg, coordinate.latDeg))),
        )
    }

    fun flattenCoordinates(displaySegments: List<TrackSegment>): List<GeoCoordinate> {
        val result = ArrayList<GeoCoordinate>()
        for (segment in displaySegments) {
            for (pt in segment.points) {
                if (pt.latDeg.isFinite() && pt.lonDeg.isFinite()) {
                    result.add(GeoCoordinate(pt.latDeg, pt.lonDeg))
                }
            }
        }
        return result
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
    private val COMPACT_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM", RU_LOCALE)
    private val FULL_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm", RU_LOCALE)
    private val MONTH_KEY_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM", Locale.US)
    private val MONTH_TITLE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("LLLL yyyy", RU_LOCALE)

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

    fun formatCompactDate(
        startedAtMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String = Instant.ofEpochMilli(startedAtMs.coerceAtLeast(0L))
        .atZone(zoneId)
        .format(COMPACT_DATE_FORMATTER)

    fun formatRideDateTime(
        startedAtMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String = Instant.ofEpochMilli(startedAtMs.coerceAtLeast(0L))
        .atZone(zoneId)
        .format(FULL_DATE_FORMATTER)

    fun groupSummariesByMonth(
        summaries: List<RideSummary>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<RideMonthGroup> {
        if (summaries.isEmpty()) return emptyList()
        val ordered = LinkedHashMap<String, Pair<String, MutableList<RideSummary>>>()
        for (summary in summaries) {
            val zoned = Instant.ofEpochMilli(summary.startedAtMs.coerceAtLeast(0L)).atZone(zoneId)
            val key = zoned.format(MONTH_KEY_FORMATTER)
            val rawMonth = zoned.format(MONTH_TITLE_FORMATTER)
            val titledMonth = rawMonth.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase(RU_LOCALE) else ch.toString()
            }
            val bucket = ordered.getOrPut(key) { titledMonth to ArrayList() }
            bucket.second.add(summary)
        }
        return ordered.map { (key, value) ->
            RideMonthGroup(monthKey = key, monthTitleRu = value.first, rides = value.second)
        }
    }

    fun formatDurationHuman(durationMs: Long): String {
        val totalMinutes = (durationMs.coerceAtLeast(0L) / 60_000L)
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0L -> "${hours} ч ${minutes} мин"
            totalMinutes > 0L -> "${minutes} мин"
            durationMs > 0L -> "< 1 мин"
            else -> "0 мин"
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
        if (distanceMeters <= 0.0 || durationMs <= 0L) return "0,0 км/ч"
        val kmh = (distanceMeters / (durationMs / 1000.0)) * 3.6
        return if (kmh.isFinite()) "${TraVerseUiProjector.formatDecimalCommaRu(kmh, 1)} км/ч" else "0,0 км/ч"
    }

    fun formatNewHexesStripRu(count: Int): String {
        val abs = count.coerceAtLeast(0)
        val mod100 = abs % 100
        val mod10 = abs % 10
        val noun = when {
            mod100 in 11..14 -> "новых гексов"
            mod10 == 1 -> "новый гекс"
            mod10 in 2..4 -> "новых гекса"
            else -> "новых гексов"
        }
        return "+${TraVerseUiProjector.formatIntSpaced(abs)} $noun"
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
        val chooser = Intent.createChooser(sendIntent, "Экспорт трека GPX").apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }
}

object RideSilhouetteBuilder {
    private const val MAX_SILHOUETTE_POINTS = 28

    /**
     * Simplifies a ride's real GPS segments into normalized `[0f..1f] x [0f..1f]` vector points
     * for 2dp mini-silhouettes inside the Logbook 44×44dp tiles.
     */
    fun buildNormalizedSilhouette(segments: List<TrackSegment>): List<List<Pair<Float, Float>>> {
        val sourceSegments = segments.filterNot { it.suspectedMotorized }.ifEmpty { segments }
        val validSegments = sourceSegments.mapNotNull { seg ->
            val pts = seg.points.filter { it.latDeg.isFinite() && it.lonDeg.isFinite() }
            pts.takeIf { it.size >= 2 }
        }
        if (validSegments.isEmpty()) return emptyList()
        val allPts = validSegments.flatten()
        val minLat = allPts.minOf { it.latDeg }
        val maxLat = allPts.maxOf { it.latDeg }
        val minLon = allPts.minOf { it.lonDeg }
        val maxLon = allPts.maxOf { it.lonDeg }
        val midLatRad = Math.toRadians((minLat + maxLat) * 0.5)
        val lonScale = cos(midLatRad).coerceIn(0.15, 1.0)
        val spanX = maxOf((maxLon - minLon) * lonScale, 1e-5)
        val spanY = maxOf(maxLat - minLat, 1e-5)
        val maxSpan = maxOf(spanX, spanY)
        val offsetX = (1.0 - spanX / maxSpan) * 0.5
        val offsetY = (1.0 - spanY / maxSpan) * 0.5

        val totalPoints = allPts.size.coerceAtLeast(1)
        return validSegments.map { seg ->
            val quota = ((seg.size.toDouble() / totalPoints) * MAX_SILHOUETTE_POINTS)
                .roundToInt()
                .coerceIn(2, MAX_SILHOUETTE_POINTS)
            val sampled = if (seg.size <= quota) {
                seg
            } else {
                val last = seg.lastIndex
                List(quota) { i ->
                    val srcIdx = ((i.toDouble() / (quota - 1).toDouble()) * last).roundToInt().coerceIn(0, last)
                    seg[srcIdx]
                }
            }
            sampled.map { pt ->
                val nx = (offsetX + ((pt.lonDeg - minLon) * lonScale) / maxSpan).toFloat().coerceIn(0f, 1f)
                val ny = (offsetY + (maxLat - pt.latDeg) / maxSpan).toFloat().coerceIn(0f, 1f)
                nx to ny
            }
        }
    }
}

private const val INITIAL_VISIBLE_HISTORY_RIDES = 30

@Composable
fun JournalLogbookScreen(
    rideHistory: RideHistoryUiState,
    territoryDashboard: TerritoryDashboardProjection,
    onQuickImportFile: () -> Unit,
    onStartFirstRide: () -> Unit,
    onSelectRideHistorySource: (RideSourceFilter) -> Unit,
    onSelectRideHistoryBike: (UuidV7?) -> Unit,
    onOpenRideDetail: (UuidV7) -> Unit,
    onResetRideHistoryFilters: () -> Unit,
    onOpenTimeLapse: () -> Unit,
    onOpenMilestonePostcard: () -> Unit,
    rideSilhouettes: Map<UuidV7, List<List<Pair<Float, Float>>>> = emptyMap(),
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current
    var selectedSegment by rememberSaveable { mutableStateOf(JournalSegment.RIDES) }
    val addButtonSize = theme.metrics.touchMin + theme.metrics.spacingXs
    val segmentHeight = theme.metrics.touchMin

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(
                top = theme.metrics.spacingMd,
                bottom = theme.metrics.touchHudPrimary + theme.metrics.touchHudSecondary,
            ),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
    ) {
        // Header: Журнал (title.large) + Таймлапс button + quick file import (+)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = theme.metrics.spacingLg),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Журнал",
                style = theme.typography.titleLarge.textStyle,
                color = theme.colors.inkPrimary,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    modifier = Modifier
                        .heightIn(min = theme.metrics.touchMin)
                        .semantics { role = Role.Button },
                    shape = RoundedCornerShape(theme.metrics.radiusPill),
                    color = theme.colors.accentPrimarySoft,
                ) {
                    Row(
                        modifier = Modifier
                            .clickable {
                                TvHaptics.perform(view, TvHapticCue.Selection)
                                onOpenTimeLapse()
                            }
                            .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconView(
                            icon = TvIcon.PlayCircle,
                            size = theme.metrics.spacingLg,
                            tint = theme.colors.accentPrimary,
                        )
                        Text(
                            text = "Таймлапс",
                            style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = theme.colors.accentPrimary,
                            maxLines = 1,
                        )
                    }
                }
                Surface(
                    modifier = Modifier
                        .size(addButtonSize)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Импортировать поездку"
                        },
                    shape = CircleShape,
                    color = theme.colors.surfaceSunken,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable {
                                TvHaptics.perform(view, TvHapticCue.LightImpact)
                                onQuickImportFile()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        TvIconView(
                            icon = TvIcon.Plus,
                            size = theme.metrics.spacingXl,
                            tint = theme.colors.inkPrimary,
                        )
                    }
                }
            }
        }

        // Clean TraVerse 3.0 Season Summary Card
        if (rideHistory.allSummaries.isNotEmpty()) {
            val seasonKm = remember(rideHistory.allSummaries) {
                rideHistory.allSummaries.sumOf { it.distanceMeters } / 1000.0
            }
            val seasonKmText = remember(seasonKm) { TraVerseUiProjector.formatDecimalCommaRu(seasonKm, 1) }
            val pctText = remember(territoryDashboard.masteryPercentPrecise) {
                TraVerseUiProjector.formatDecimalCommaRu(territoryDashboard.masteryPercentPrecise, 1)
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = theme.metrics.spacingLg),
                shape = RoundedCornerShape(theme.metrics.radiusCard),
                color = theme.colors.surfacePrimary,
                border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(theme.metrics.spacingLg),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Text(
                            text = "$seasonKmText км",
                            style = theme.typography.displayHero.textStyle,
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                        )
                        Text(
                            text = "${territoryDashboard.regionName} · $pctText%",
                            style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = theme.colors.accentPrimary,
                            maxLines = 1,
                        )
                    }
                    Text(
                        text = "${rideHistory.allSummaries.size} заездов · ${TraVerseUiProjector.formatIntSpaced(territoryDashboard.shareableHexCount)} открытых гексов",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                        maxLines = 1,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(theme.metrics.spacingXs + theme.hairlineBorder)
                            .clip(RoundedCornerShape(theme.metrics.radiusPill))
                            .background(theme.colors.surfaceSunken),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(territoryDashboard.masteryProgressFraction.coerceIn(0.03f, 1f))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(theme.metrics.radiusPill))
                                .background(theme.colors.accentPrimary),
                        )
                    }
                }
            }
        }

        // Clean 2-segment switch: Поездки | Прогресс
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = theme.metrics.spacingLg)
                .height(segmentHeight),
            shape = RoundedCornerShape(theme.metrics.radiusMd),
            color = theme.colors.surfaceElevated,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(theme.metrics.spacingXs),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                JournalSegment.entries.forEach { segment ->
                    val isSelected = selectedSegment == segment
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .semantics {
                                role = Role.Tab
                                selected = isSelected
                            },
                        shape = RoundedCornerShape(theme.metrics.radiusSm),
                        color = if (isSelected) theme.colors.surfaceCard else Color.Transparent,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable {
                                    if (!isSelected) {
                                        TvHaptics.perform(view, TvHapticCue.Selection)
                                        selectedSegment = segment
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = segment.labelRu,
                                style = theme.typography.buttonLabel.textStyle,
                                color = if (isSelected) theme.colors.inkPrimary else theme.colors.inkSecondary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        when (selectedSegment) {
            JournalSegment.RIDES -> {
                JournalRidesSegmentContent(
                    state = rideHistory,
                    rideSilhouettes = rideSilhouettes,
                    onStartFirstRide = onStartFirstRide,
                    onImportFile = onQuickImportFile,
                    onSelectSourceFilter = onSelectRideHistorySource,
                    onSelectBikeFilter = onSelectRideHistoryBike,
                    onOpenRideDetail = onOpenRideDetail,
                    onResetFilters = onResetRideHistoryFilters,
                )
            }

            JournalSegment.PROGRESS -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
                ) {
                    JournalProgressSegmentContent(
                        dashboard = territoryDashboard,
                        onOpenTimeLapse = onOpenTimeLapse,
                        onOpenMilestonePostcard = onOpenMilestonePostcard,
                    )
                }
            }
        }
    }
}

@Composable
private fun JournalRidesSegmentContent(
    state: RideHistoryUiState,
    rideSilhouettes: Map<UuidV7, List<List<Pair<Float, Float>>>>,
    onStartFirstRide: () -> Unit,
    onImportFile: () -> Unit,
    onSelectSourceFilter: (RideSourceFilter) -> Unit,
    onSelectBikeFilter: (UuidV7?) -> Unit,
    onOpenRideDetail: (UuidV7) -> Unit,
    onResetFilters: () -> Unit,
) {
    val theme = LocalTvTheme.current
    var visibleLimit by remember(state.sourceFilter, state.bikeFilterId) {
        mutableIntStateOf(INITIAL_VISIBLE_HISTORY_RIDES)
    }
    val visibleSummaries = remember(state.filteredSummaries, visibleLimit) {
        state.filteredSummaries.take(visibleLimit)
    }
    val monthGroups = remember(visibleSummaries) {
        RideHistoryUiFormatter.groupSummariesByMonth(visibleSummaries)
    }
    val remainingCount = (state.filteredSummaries.size - visibleSummaries.size).coerceAtLeast(0)

    val historyError = state.errorMessage
    if (!historyError.isNullOrBlank()) {
        Box(modifier = Modifier.padding(horizontal = theme.metrics.spacingLg)) {
            TvToast(message = historyError, tone = TvToastTone.Error)
        }
    }

    when {
        state.isLoading && state.allSummaries.isEmpty() -> {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = theme.metrics.spacingLg),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceCard,
            ) {
                Text(
                    text = "Загружаем поездки…",
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                    modifier = Modifier.padding(theme.metrics.spacingXl),
                )
            }
        }

        state.allSummaries.isEmpty() -> {
            Box(modifier = Modifier.padding(horizontal = theme.metrics.spacingLg)) {
                JournalRidesEmptyState(
                    onStartRide = onStartFirstRide,
                    onImportFiles = onImportFile,
                )
            }
        }

        else -> {
            // Edge-to-edge horizontal LazyRow filter chips (smooth bleed past screen edge without 16dp hard clip)
            val showFilters = state.allSummaries.size > 1 || state.bikes.size > 1
            if (showFilters) {
                val sourceFilters = remember {
                    listOf(
                        RideSourceFilter.ALL to "Все",
                        RideSourceFilter.NATIVE_GPS to "Записи",
                        RideSourceFilter.FILE_IMPORT to "Импорт",
                    )
                }
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = theme.metrics.spacingLg),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(sourceFilters, key = { it.first.name }) { (filter, label) ->
                        JournalFilterPill(
                            label = label,
                            selected = state.sourceFilter == filter,
                            onClick = { onSelectSourceFilter(filter) },
                        )
                    }
                    if (state.bikes.size > 1) {
                        items(state.bikes, key = { it.id.value }) { bike ->
                            JournalFilterPill(
                                label = bike.name,
                                selected = state.bikeFilterId == bike.id,
                                onClick = {
                                    val next = if (state.bikeFilterId == bike.id) null else bike.id
                                    onSelectBikeFilter(next)
                                },
                            )
                        }
                    }
                }
            }

            if (state.filteredSummaries.isEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg),
                    shape = RoundedCornerShape(theme.metrics.radiusLg),
                    color = theme.colors.surfaceCard,
                    border = if (theme.isDarkAppearance) {
                        BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                    } else {
                        null
                    },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(theme.metrics.spacingXl),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                    ) {
                        Text(
                            text = "По этому фильтру поездок нет",
                            style = theme.typography.sectionTitle.textStyle,
                            color = theme.colors.inkPrimary,
                        )
                        Surface(
                            modifier = Modifier
                                .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                                .semantics { role = Role.Button },
                            shape = RoundedCornerShape(theme.metrics.radiusMd),
                            color = theme.colors.surfaceElevated,
                        ) {
                            Box(
                                modifier = Modifier
                                    .clickable(onClick = onResetFilters)
                                    .padding(horizontal = theme.metrics.spacingLg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Сбросить фильтры",
                                    style = theme.typography.buttonLabel.textStyle,
                                    color = theme.colors.inkPrimary,
                                )
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXl),
                ) {
                    monthGroups.forEach { group ->
                        key(group.monthKey) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm + theme.strongBorder),
                            ) {
                                Text(
                                    text = group.monthTitleRu,
                                    style = theme.typography.sectionTitle.textStyle,
                                    color = theme.colors.inkPrimary,
                                    modifier = Modifier.padding(top = theme.metrics.spacingXs),
                                )
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(theme.metrics.radiusLg),
                                    color = theme.colors.surfaceCard,
                                    border = if (theme.isDarkAppearance) {
                                        BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                                    } else {
                                        null
                                    },
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        group.rides.forEachIndexed { idx, summary ->
                                            key(summary.id.value) {
                                                JournalRideRow(
                                                    summary = summary,
                                                    bikes = state.bikes,
                                                    silhouetteSegments = rideSilhouettes[summary.id].orEmpty(),
                                                    onClick = { onOpenRideDetail(summary.id) },
                                                )
                                                if (idx < group.rides.lastIndex) {
                                                    HorizontalDivider(
                                                        thickness = theme.hairlineBorder,
                                                        color = theme.colors.borderSeparator,
                                                        modifier = Modifier.padding(
                                                            start = theme.metrics.spacingLg + theme.metrics.touchMin + theme.metrics.spacingMd,
                                                        ),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (remainingCount > 0) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                                .semantics { role = Role.Button },
                            shape = RoundedCornerShape(theme.metrics.radiusMd),
                            color = theme.colors.surfaceElevated,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { visibleLimit += INITIAL_VISIBLE_HISTORY_RIDES }
                                    .padding(vertical = theme.metrics.spacingMd),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Показать ещё ($remainingCount)",
                                    style = theme.typography.buttonLabel.textStyle,
                                    color = theme.colors.inkPrimary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JournalFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalTvTheme.current
    Surface(
        modifier = Modifier
            .heightIn(min = theme.metrics.spacing3xl + theme.metrics.spacingXs)
            .semantics {
                role = Role.Button
                this.selected = selected
            },
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = if (selected) theme.colors.accentPrimaryTint else theme.colors.surfaceCard,
        border = if (selected) {
            BorderStroke(theme.hairlineBorder, theme.colors.accentPrimary)
        } else if (theme.isDarkAppearance) {
            BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
        } else {
            null
        },
    ) {
        Box(
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = theme.typography.bodySecondary.textStyle,
                color = if (selected) theme.colors.accentPrimary else theme.colors.inkPrimary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun JournalRidesEmptyState(
    onStartRide: () -> Unit,
    onImportFiles: () -> Unit,
) {
    val theme = LocalTvTheme.current
    val buttonHeight = theme.metrics.touchHudSecondary
    val silhouetteSize = theme.metrics.touchHudPrimary + theme.metrics.spacingLg

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(theme.metrics.radiusXl),
        color = theme.colors.surfaceCard,
        border = if (theme.isDarkAppearance) {
            BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
        } else {
            null
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(theme.metrics.spacing2xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            // Quiet route contour illustration
            Box(
                modifier = Modifier
                    .size(silhouetteSize)
                    .clip(CircleShape)
                    .background(theme.colors.surfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(theme.metrics.touchMin)) {
                    val w = size.width
                    val h = size.height
                    val path = Path().apply {
                        moveTo(w * 0.14f, h * 0.78f)
                        cubicTo(w * 0.28f, h * 0.22f, w * 0.56f, h * 0.82f, w * 0.86f, h * 0.24f)
                    }
                    drawPath(
                        path = path,
                        color = theme.colors.accentPrimary,
                        style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawCircle(color = theme.colors.accentPrimary, radius = 6f, center = Offset(w * 0.14f, h * 0.78f))
                    drawCircle(color = theme.colors.accentSecondary, radius = 6f, center = Offset(w * 0.86f, h * 0.24f))
                }
            }

            Text(
                text = "Здесь появятся ваши поездки",
                style = theme.typography.titleScreen.textStyle,
                color = theme.colors.inkPrimary,
            )
            Text(
                text = "Выезжайте на прогулку или импортируйте прошлые маршруты, чтобы открыть карту города.",
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkSecondary,
            )

            Spacer(modifier = Modifier.height(theme.metrics.spacingXs))

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = buttonHeight)
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.accentPrimary,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = buttonHeight)
                        .clickable(onClick = onStartRide)
                        .padding(horizontal = theme.metrics.spacingLg),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvIconView(icon = TvIcon.Play, size = theme.metrics.spacingXl, tint = theme.colors.inkOnAccent)
                    Text(
                        text = "Начать поездку",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkOnAccent,
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusMd),
                color = theme.colors.surfaceElevated,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                        .clickable(onClick = onImportFiles)
                        .padding(horizontal = theme.metrics.spacingLg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Импортировать GPX или FIT",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun JournalRideRow(
    summary: RideSummary,
    bikes: List<Bike>,
    silhouetteSegments: List<List<Pair<Float, Float>>> = emptyList(),
    onClick: () -> Unit,
) {
    val theme = LocalTvTheme.current
    val titleText = remember(summary.title, summary.startedAtMs) {
        RideHistoryUiFormatter.formatRideTitle(summary.title, summary.startedAtMs)
    }
    val dateText = remember(summary.startedAtMs) {
        RideHistoryUiFormatter.formatCompactDate(summary.startedAtMs)
    }
    val bikeLabel = remember(summary.bikeId, bikes) {
        if (summary.bikeId == null) {
            null
        } else {
            RideHistoryUiFormatter.resolveRideBikeDisplayLabel(summary.bikeId, bikes)
        }
    }
    val subtitleText = remember(dateText, bikeLabel) {
        if (bikeLabel != null) "$dateText · $bikeLabel" else dateText
    }
    val distanceText = remember(summary.distanceMeters) {
        "${TraVerseUiProjector.formatDecimalCommaRu(summary.distanceMeters / 1000.0, 1)} км"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = theme.metrics.touchHudPrimary)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "$titleText, $distanceText"
            }
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 44×44dp matte surface.elevated tile with real simplified 2dp vector track silhouette
        Box(
            modifier = Modifier
                .size(theme.metrics.touchMin)
                .clip(RoundedCornerShape(theme.metrics.radiusSm + theme.strongBorder))
                .background(theme.colors.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            if (silhouetteSegments.isNotEmpty()) {
                val strokeWidthDp = theme.strongBorder
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(theme.metrics.spacingSm),
                ) {
                    val w = size.width
                    val h = size.height
                    val strokePx = strokeWidthDp.toPx()
                    for (seg in silhouetteSegments) {
                        if (seg.size < 2) continue
                        val path = Path().apply {
                            moveTo(seg[0].first * w, seg[0].second * h)
                            for (i in 1 until seg.size) {
                                lineTo(seg[i].first * w, seg[i].second * h)
                            }
                        }
                        drawPath(
                            path = path,
                            color = theme.colors.accentPrimary,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                }
            } else {
                TvIconView(
                    icon = TvIcon.Route,
                    size = theme.metrics.spacingXl,
                    tint = theme.colors.accentPrimary,
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
        ) {
            Text(
                text = titleText,
                style = theme.typography.bodyPrimary.textStyle.copy(fontWeight = FontWeight.SemiBold),
                color = theme.colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitleText,
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(theme.hairlineBorder),
            ) {
                Text(
                    text = distanceText,
                    style = theme.typography.metricInline.textStyle.copy(fontWeight = FontWeight.SemiBold),
                    color = theme.colors.inkPrimary,
                    maxLines = 1,
                )
                if (summary.unlockedHexCount > 0) {
                    Text(
                        text = "+${TraVerseUiProjector.russianHexNounPhrase(summary.unlockedHexCount)}",
                        style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                        color = theme.colors.accentSecondary,
                        maxLines = 1,
                    )
                }
            }
            TvIconView(
                icon = TvIcon.ChevronForward,
                size = theme.metrics.spacingLg,
                tint = theme.colors.inkTertiary,
            )
        }
    }
}

@Composable
private fun JournalProgressSegmentContent(
    dashboard: TerritoryDashboardProjection,
    onOpenTimeLapse: () -> Unit,
    onOpenMilestonePostcard: () -> Unit,
) {
    val theme = LocalTvTheme.current
    val pctText = remember(dashboard.masteryPercentPrecise) {
        TraVerseUiProjector.formatDecimalCommaRu(dashboard.masteryPercentPrecise, 1)
    }
    val barHeight = theme.metrics.spacingXs + theme.strongBorder // 6dp thin bar

    // Calm city coverage card
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.surfaceCard,
        border = if (theme.isDarkAppearance) {
            BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
        } else {
            null
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(theme.metrics.spacingXl),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Text(
                text = "${dashboard.regionName} · открыто $pctText%",
                style = theme.typography.titleScreen.textStyle,
                color = theme.colors.inkPrimary,
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(barHeight)
                    .clip(RoundedCornerShape(theme.metrics.radiusPill))
                    .background(theme.colors.surfaceElevated),
            ) {
                val fraction = dashboard.masteryProgressFraction.coerceIn(0f, 1f)
                if (fraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(theme.metrics.radiusPill))
                            .background(theme.colors.accentPrimary),
                    )
                }
            }

            Text(
                text = "${TraVerseUiProjector.formatIntSpaced(dashboard.shareableHexCount)} исследованных участков · связная зона ${TraVerseUiProjector.formatIntSpaced(dashboard.largestIslandCount)}",
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkSecondary,
            )
        }
    }

    // Atlas Time-Lapse entry card
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.surfaceCard,
        border = if (theme.isDarkAppearance) {
            BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
        } else {
            null
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = theme.metrics.touchHudPrimary)
                .clickable(onClick = onOpenTimeLapse)
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(theme.metrics.touchMin)
                    .clip(CircleShape)
                    .background(theme.colors.accentPrimaryTint),
                contentAlignment = Alignment.Center,
            ) {
                TvIconView(
                    icon = TvIcon.PlayCircle,
                    size = theme.metrics.spacingXl,
                    tint = theme.colors.accentPrimary,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Таймлапс атласа",
                    style = theme.typography.bodyPrimary.textStyle.copy(fontWeight = FontWeight.SemiBold),
                    color = theme.colors.inkPrimary,
                )
                Text(
                    text = "Как открывалась карта по датам",
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                )
            }
            TvIconView(
                icon = TvIcon.ChevronForward,
                size = theme.metrics.spacingLg,
                tint = theme.colors.inkTertiary,
            )
        }
    }

    // Clean 4 milestones (25% / 50% / 75% / 90%) without arcade clutter
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = theme.metrics.spacingSm),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm + theme.strongBorder),
    ) {
        Text(
            text = "Вехи",
            style = theme.typography.sectionTitle.textStyle,
            color = theme.colors.inkPrimary,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceCard,
            border = if (theme.isDarkAppearance) {
                BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
            } else {
                null
            },
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                val milestones = TerritoryMilestoneEvaluator.REGION_MASTERY_PERCENT_THRESHOLDS
                milestones.forEachIndexed { idx, threshold ->
                    val reached = dashboard.masteryPercentInt >= threshold
                    val title = when (threshold) {
                        25 -> "Четверть города · 25%"
                        50 -> "Половина города · 50%"
                        75 -> "Большая часть · 75%"
                        else -> "Почти весь город · 90%"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = theme.metrics.touchHudSecondary)
                            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = title,
                            style = theme.typography.bodyPrimary.textStyle,
                            color = if (reached) theme.colors.inkPrimary else theme.colors.inkSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        if (reached) {
                            TvIconView(
                                icon = TvIcon.Check,
                                size = theme.metrics.spacingXl,
                                tint = theme.colors.wearOk,
                                contentDescription = "Достигнуто",
                            )
                        } else {
                            val leftPct = (threshold - dashboard.masteryPercentInt).coerceAtLeast(1)
                            Text(
                                text = "Ещё $leftPct%",
                                style = theme.typography.bodySecondary.textStyle,
                                color = theme.colors.inkTertiary,
                            )
                        }
                    }
                    if (idx < milestones.lastIndex) {
                        HorizontalDivider(
                            thickness = theme.hairlineBorder,
                            color = theme.colors.borderSeparator,
                            modifier = Modifier.padding(horizontal = theme.metrics.spacingLg),
                        )
                    }
                }
            }
        }
    }

    // 9:16 Milestone Postcard button
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = theme.metrics.touchHudSecondary)
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.accentPrimary,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchHudSecondary)
                .clickable(onClick = onOpenMilestonePostcard)
                .padding(horizontal = theme.metrics.spacingLg),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvIconView(icon = TvIcon.Share, size = theme.metrics.spacingXl, tint = theme.colors.inkOnAccent)
            Text(
                text = "Открытка 9:16",
                style = theme.typography.buttonLabel.textStyle,
                color = theme.colors.inkOnAccent,
            )
        }
    }
}

@Composable
fun RideDetailScreen(
    state: RideDetailUiState,
    primaryPrivacyRadiusLabel: String? = null,
    activePrivacyZones: List<com.traverse.domain.model.PrivacyZone> = emptyList(),
    statusMessage: String?,
    statusTone: TvToastTone,
    onBack: () -> Unit,
    onTogglePrivacyPreview: () -> Unit,
    onOpenTimeLapse: () -> Unit = {},
    onSaveMetadata: (title: String?, bikeId: UuidV7?) -> Unit,
    onExportPostcard: () -> Unit,
    onExportGpx: () -> Unit,
    onConfirmDelete: () -> Unit,
    onRepeatRoute: ((reverse: Boolean) -> Unit)? = null,
    sampleElevationAt: ((Double) -> com.traverse.domain.navigation.ElevationScrubSample?)? = null,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current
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
    var scrubbedElevationFraction by remember(ride?.id) { mutableStateOf<Float?>(null) }

    val flattenedTrackPoints = remember(state.displaySegments) {
        RideDetailTrackGeoJsonBuilder.flattenCoordinates(state.displaySegments)
    }
    val scrubReadout = remember(
        scrubbedElevationFraction,
        flattenedTrackPoints,
        state.elevationProfileMeters,
        ride?.distanceMeters,
        sampleElevationAt,
    ) {
        val frac = scrubbedElevationFraction ?: return@remember null
        val exactSample = sampleElevationAt?.invoke(frac.toDouble())
        if (exactSample != null) {
            val sign = if (exactSample.gradePercent >= 0.05) "+" else ""
            com.traverse.app.ui.model.ElevationScrubReadout(
                fraction = frac,
                coordinate = exactSample.coordinate,
                distanceKmText = "${TraVerseUiProjector.formatDecimalCommaRu(exactSample.distanceKm, 1)} км",
                altitudeMetersText = "${exactSample.elevationMeters.roundToInt()} м",
                gradePercentText = "$sign${TraVerseUiProjector.formatDecimalCommaRu(exactSample.gradePercent, 1)}%",
            )
        } else {
            TraVerseUiProjector.computeElevationScrubReadout(
                fraction = frac,
                routePoints = flattenedTrackPoints,
                elevationProfileMeters = state.elevationProfileMeters,
                totalDistanceKm = (ride?.distanceMeters ?: 0.0) / 1000.0,
            )
        }
    }

    if (showDeleteDialog && ride != null) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = {
                Text(
                    text = "Удалить «$displayTitle»?",
                    style = theme.typography.sectionTitle.textStyle,
                    color = theme.colors.inkPrimary,
                )
            },
            text = {
                Text(
                    text = "Поездка будет удалена из журнала, пробег велосипеда обновится, а уникальные участки вернутся в туман.",
                    style = theme.typography.bodySecondary.textStyle,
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
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.accentTimerRed,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(
                        text = "Отмена",
                        style = theme.typography.buttonLabel.textStyle,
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
            parentLabel = "Журнал",
            screenTitle = "Детали заезда",
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = theme.metrics.spacing2xl),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
        ) {
            if (state.isLoading && ride == null) {
                Text(
                    text = "Загружаем маршрут и профиль высот…",
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                    modifier = Modifier.padding(theme.metrics.spacingLg),
                )
            } else if (ride == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(theme.metrics.spacingLg),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                ) {
                    TvToast(
                        message = state.errorMessage ?: "Поездка не найдена",
                        tone = TvToastTone.Error,
                    )
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs),
                        shape = RoundedCornerShape(theme.metrics.radiusMd),
                        color = theme.colors.surfaceElevated,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onBack)
                                .padding(vertical = theme.metrics.spacingMd),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Вернуться в журнал",
                                style = theme.typography.buttonLabel.textStyle,
                                color = theme.colors.inkPrimary,
                            )
                        }
                    }
                }
            } else {
                // 42% live MapLibre map with solid 2-layer track + floating glass Таймлапс button
                RideDetailTrackMapHero(
                    displaySegments = state.displaySegments,
                    unlockedHexIds = ride.unlockedHexIds,
                    maskedPrivacyZones = if (state.isMaskPrivacyZonesOnPreview) activePrivacyZones else emptyList(),
                    scrubCoordinate = scrubReadout?.coordinate,
                    isMaskPrivacyZonesOnPreview = state.isMaskPrivacyZonesOnPreview,
                    activePrivacyZoneCount = state.activePrivacyZoneCount,
                    primaryPrivacyRadiusLabel = primaryPrivacyRadiusLabel,
                    onTogglePrivacyPreview = onTogglePrivacyPreview,
                    onOpenTimeLapse = onOpenTimeLapse,
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
                ) {
                    val kmText = TraVerseUiProjector.formatDecimalCommaRu(ride.distanceMeters / 1000.0, 1)
                    val durationText = RideHistoryUiFormatter.formatDurationHuman(ride.endedAtMs - ride.startedAtMs)
                    val hexesStripText = RideHistoryUiFormatter.formatNewHexesStripRu(ride.unlockedHexIds.size)
                    val dateText = RideHistoryUiFormatter.formatRideDateTime(ride.startedAtMs)
                    val bikeLabel = RideHistoryUiFormatter.resolveRideBikeDisplayLabel(ride.bikeId, state.bikes)

                    // Editable title + date & bike subtitle
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    draftTitle = ride.title.orEmpty()
                                    draftBikeId = RideHistoryUiFormatter.resolveEditableBikeId(ride.bikeId, state.bikes)
                                    isEditingMetadata = !isEditingMetadata
                                },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = displayTitle,
                                style = theme.typography.titleScreen.textStyle,
                                color = theme.colors.inkPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (isEditingMetadata) "Скрыть" else "Изменить",
                                style = theme.typography.bodySecondary.textStyle,
                                color = theme.colors.accentPrimary,
                                modifier = Modifier.padding(start = theme.metrics.spacingSm),
                            )
                        }
                        Text(
                            text = "$dateText · $bikeLabel",
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkSecondary,
                        )
                    }

                    // Inline metadata editor (title + bike reassignment with deleted-bike fallback)
                    if (isEditingMetadata) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(theme.metrics.radiusLg),
                            color = theme.colors.surfaceCard,
                            border = if (theme.isDarkAppearance) {
                                BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                            } else {
                                null
                            },
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(theme.metrics.spacingLg),
                                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                            ) {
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
                                            style = theme.typography.bodySecondary.textStyle,
                                        )
                                    },
                                    singleLine = true,
                                    textStyle = theme.typography.bodyPrimary.textStyle,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Text(
                                    text = "Велосипед",
                                    style = theme.typography.bodySecondary.textStyle,
                                    color = theme.colors.inkSecondary,
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                                ) {
                                    JournalFilterPill(
                                        label = unassignedChipLabel,
                                        selected = draftBikeId == null,
                                        onClick = { draftBikeId = null },
                                    )
                                    state.bikes.forEach { bike ->
                                        JournalFilterPill(
                                            label = bike.name,
                                            selected = draftBikeId == bike.id,
                                            onClick = { draftBikeId = bike.id },
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                                ) {
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs),
                                        shape = RoundedCornerShape(theme.metrics.radiusMd),
                                        color = theme.colors.surfaceElevated,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { isEditingMetadata = false }
                                                .padding(vertical = theme.metrics.spacingMd),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "Отмена",
                                                style = theme.typography.buttonLabel.textStyle,
                                                color = theme.colors.inkPrimary,
                                            )
                                        }
                                    }
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs),
                                        shape = RoundedCornerShape(theme.metrics.radiusMd),
                                        color = theme.colors.accentPrimary,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable(enabled = !state.isSavingMetadata) {
                                                    onSaveMetadata(draftTitle, draftBikeId)
                                                    isEditingMetadata = false
                                                }
                                                .padding(vertical = theme.metrics.spacingMd),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = if (state.isSavingMetadata) "Сохраняем…" else "Сохранить",
                                                style = theme.typography.buttonLabel.textStyle,
                                                color = theme.colors.inkOnAccent,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Single clean 3-metric strip without nested cards
                    Text(
                        text = "$kmText км · $durationText · $hexesStripText",
                        style = theme.typography.metricInline.textStyle,
                        color = theme.colors.inkPrimary,
                    )

                    // Interactive elevation profile with >= 20dp horizontal inset for Android Predictive Back
                    if (state.hasElevationData && state.elevationProfileMeters.size >= 2) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = theme.metrics.spacingXs),
                            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Профиль высот",
                                    style = theme.typography.sectionTitle.textStyle,
                                    color = theme.colors.inkPrimary,
                                )
                                val readoutLabel = if (scrubReadout != null) {
                                    "${scrubReadout.distanceKmText} · ${scrubReadout.altitudeMetersText} · ${scrubReadout.gradePercentText}"
                                } else {
                                    "+${state.elevationGainMeters.roundToInt().coerceAtLeast(0)} м"
                                }
                                Text(
                                    text = readoutLabel,
                                    style = theme.typography.metricInline.textStyle,
                                    color = if (scrubReadout != null) theme.colors.accentPrimary else theme.colors.inkSecondary,
                                )
                            }
                            TraVerseElevationChart(
                                peakLabel = state.peakElevationMeters
                                    ?.takeIf { it.isFinite() }
                                    ?.let { "${it.roundToInt()} м" }
                                    .orEmpty(),
                                elevationProfileMeters = state.elevationProfileMeters,
                                scrubbedFraction = scrubbedElevationFraction,
                                onScrubFractionChange = { scrubbedElevationFraction = it },
                            )
                        }
                    }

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

                    // Repeat Route action (strictly hidden/blocked for Apple HealthKit rides per Apple 5.1.3)
                    val actionHeight = theme.metrics.touchMin + theme.metrics.spacingXs
                    if (onRepeatRoute != null && state.isExternalShareAllowed) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        ) {
                            Surface(
                                modifier = Modifier
                                    .weight(1.4f)
                                    .heightIn(min = actionHeight)
                                    .semantics { role = Role.Button },
                                shape = RoundedCornerShape(theme.metrics.radiusMd),
                                color = theme.colors.surfaceElevated,
                                border = BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = actionHeight)
                                        .clickable {
                                            TvHaptics.perform(view, TvHapticCue.MediumImpact)
                                            onRepeatRoute(false)
                                        }
                                        .padding(horizontal = theme.metrics.spacingMd),
                                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TvIconView(icon = TvIcon.Route, size = theme.metrics.spacingLg, tint = theme.colors.accentPrimary)
                                    Text(
                                        text = "Повторить маршрут",
                                        style = theme.typography.buttonLabel.textStyle,
                                        color = theme.colors.inkPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }
                            Surface(
                                modifier = Modifier
                                    .weight(0.9f)
                                    .heightIn(min = actionHeight)
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "Повторить маршрут в обратном направлении"
                                    },
                                shape = RoundedCornerShape(theme.metrics.radiusMd),
                                color = theme.colors.surfaceElevated,
                                border = BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = actionHeight)
                                        .clickable {
                                            TvHaptics.perform(view, TvHapticCue.MediumImpact)
                                            onRepeatRoute(true)
                                        }
                                        .padding(horizontal = theme.metrics.spacingSm),
                                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TvIconView(icon = TvIcon.Loop, size = theme.metrics.spacingLg, tint = theme.colors.inkPrimary)
                                    Text(
                                        text = "Обратно",
                                        style = theme.typography.captionMetric.textStyle,
                                        color = theme.colors.inkPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    // Bottom 2 buttons in row (48dp): Открытка 9:16 + Экспорт GPX
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    ) {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = actionHeight)
                                .semantics { role = Role.Button },
                            shape = RoundedCornerShape(theme.metrics.radiusMd),
                            color = if (state.isExternalShareAllowed) theme.colors.accentPrimary else theme.colors.surfaceElevated,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = actionHeight)
                                    .clickable(enabled = state.isExternalShareAllowed && !state.isPreparingExport) {
                                        TvHaptics.perform(view, TvHapticCue.LightImpact)
                                        onExportPostcard()
                                    }
                                    .padding(horizontal = theme.metrics.spacingMd),
                                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TvIconView(
                                    icon = TvIcon.Share,
                                    size = theme.metrics.spacingLg,
                                    tint = if (state.isExternalShareAllowed) theme.colors.inkOnAccent else theme.colors.inkTertiary,
                                )
                                Text(
                                    text = "Открытка 9:16",
                                    style = theme.typography.buttonLabel.textStyle,
                                    color = if (state.isExternalShareAllowed) theme.colors.inkOnAccent else theme.colors.inkTertiary,
                                    maxLines = 1,
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = actionHeight)
                                .semantics { role = Role.Button },
                            shape = RoundedCornerShape(theme.metrics.radiusMd),
                            color = theme.colors.surfaceElevated,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = actionHeight)
                                    .clickable(enabled = state.isExternalShareAllowed && !state.isPreparingExport) {
                                        TvHaptics.perform(view, TvHapticCue.LightImpact)
                                        onExportGpx()
                                    }
                                    .padding(horizontal = theme.metrics.spacingMd),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Экспорт GPX",
                                    style = theme.typography.buttonLabel.textStyle,
                                    color = if (state.isExternalShareAllowed) theme.colors.inkPrimary else theme.colors.inkTertiary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // Quiet destructive delete row at the bottom
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = theme.metrics.touchMin)
                            .clickable(enabled = !state.isDeleting) { showDeleteDialog = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (state.isDeleting) "Удаляем…" else "Удалить заезд",
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.accentTimerRed,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RideDetailTrackMapHero(
    displaySegments: List<TrackSegment>,
    unlockedHexIds: Set<HexId>,
    maskedPrivacyZones: List<com.traverse.domain.model.PrivacyZone>,
    scrubCoordinate: GeoCoordinate?,
    isMaskPrivacyZonesOnPreview: Boolean,
    activePrivacyZoneCount: Int,
    primaryPrivacyRadiusLabel: String? = null,
    onTogglePrivacyPreview: () -> Unit,
    onOpenTimeLapse: () -> Unit,
) {
    val theme = LocalTvTheme.current
    val host = LocalMapHost.current
    // ~42% viewport height (280dp tokenized: 64*4 + 24 = 280dp)
    val mapHeight = theme.metrics.touchHudPrimary * 4 + theme.metrics.spacing2xl
    val densePillBacking = theme.colors.surfaceCard.copy(alpha = 0.96f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(mapHeight)
            .background(theme.mapFog.ground),
    ) {
        if (host != null) {
            RideDetailLiveMapLibreView(
                host = host,
                displaySegments = displaySegments,
                scrubCoordinate = scrubCoordinate,
                unlockedHexIds = unlockedHexIds,
                maskedPrivacyZones = maskedPrivacyZones,
            )
        } else {
            RideDetailFallbackTrackCanvas(displaySegments = displaySegments)
        }

        // Top-right dense pill Privacy toggle strictly when active zones exist
        if (activePrivacyZoneCount > 0) {
            val maskedLabel = if (!primaryPrivacyRadiusLabel.isNullOrBlank()) {
                "Дом скрыт ($primaryPrivacyRadiusLabel)"
            } else {
                "Дом скрыт"
            }
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(theme.metrics.spacingMd)
                    .heightIn(min = theme.metrics.touchMin)
                    .semantics {
                        role = Role.Button
                        contentDescription = if (isMaskPrivacyZonesOnPreview) "Показать полный трек" else "Скрыть дом"
                    },
                shape = RoundedCornerShape(theme.metrics.radiusPill),
                color = densePillBacking,
                border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassStroke),
            ) {
                Row(
                    modifier = Modifier
                        .clickable(onClick = onTogglePrivacyPreview)
                        .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvIconView(
                        icon = TvIcon.Shield,
                        size = theme.metrics.spacingLg,
                        tint = if (isMaskPrivacyZonesOnPreview) theme.colors.wearOk else theme.colors.inkSecondary,
                    )
                    Text(
                        text = if (isMaskPrivacyZonesOnPreview) maskedLabel else "Полный трек",
                        style = theme.typography.captionMetric.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                }
            }
        }

        // Bottom-right high-contrast dense pill Таймлапс button
        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(theme.metrics.spacingMd)
                .heightIn(min = theme.metrics.touchMin)
                .semantics {
                    role = Role.Button
                    contentDescription = "Открыть таймлапс заезда"
                },
            shape = RoundedCornerShape(theme.metrics.radiusPill),
            color = densePillBacking,
            border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassStroke),
        ) {
            Row(
                modifier = Modifier
                    .clickable(onClick = onOpenTimeLapse)
                    .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvIconView(
                    icon = TvIcon.PlayCircle,
                    size = theme.metrics.spacingLg,
                    tint = theme.colors.accentPrimary,
                )
                Text(
                    text = "Таймлапс",
                    style = theme.typography.buttonLabel.textStyle,
                    color = theme.colors.inkPrimary,
                )
            }
        }

        TraVerseOsmAttributionBadge(
            interactive = true,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(theme.metrics.spacingSm),
        )
    }
}

internal fun resolveRideDetailFogHexIds(
    unlockedHexIds: Set<HexId>,
    displaySegments: List<TrackSegment>,
    allowSegmentFallback: Boolean = true,
    cellResolver: (GeoCoordinate) -> HexId?,
): Set<HexId> {
    if (unlockedHexIds.isNotEmpty()) return unlockedHexIds
    if (!allowSegmentFallback) return emptySet()
    // INVARIANT: Legacy rides without stored hex IDs fall back strictly to non-motorized segments;
    // a 100% quarantined ride (all segments suspectedMotorized) never opens Fog of War.
    val cleanSegments = displaySegments.filter { !it.suspectedMotorized }
    if (cleanSegments.isEmpty()) return emptySet()
    val resolved = LinkedHashSet<HexId>()
    for (seg in cleanSegments) {
        for (pt in seg.points) {
            if (pt.latDeg.isFinite() && pt.lonDeg.isFinite()) {
                cellResolver(GeoCoordinate(pt.latDeg, pt.lonDeg))?.let(resolved::add)
            }
        }
    }
    return resolved
}

@Composable
internal fun RideDetailLiveMapLibreView(
    host: LiveMapHost,
    displaySegments: List<TrackSegment>,
    scrubCoordinate: GeoCoordinate?,
    unlockedHexIds: Set<HexId> = emptySet(),
    maskedPrivacyZones: List<com.traverse.domain.model.PrivacyZone> = emptyList(),
    allowSegmentFallback: Boolean = true,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val theme = LocalTvTheme.current
    val density = LocalDensity.current
    remember(context) {
        TraVerseWorldMapLibreBootstrap.install(context)
        true
    }
    val worldSnapshot by host.graph.worldMountedPacks.collectAsStateWithLifecycle()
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
    val scrubGeoJson = remember(scrubCoordinate) {
        RideDetailTrackGeoJsonBuilder.buildScrubPointFeatureCollection(scrubCoordinate)
    }
    val trackBounds = remember(displaySegments) {
        RideDetailTrackGeoJsonBuilder.computeBounds(displaySegments)
    }

    val fallbackSingleTiles = regionalTiles?.takeIf { worldSnapshot.mountedPacks.isEmpty() }
    LaunchedEffect(map, theme, overviewTilesFile, worldSnapshot.generation, fallbackSingleTiles) {
        val active = map ?: return@LaunchedEffect
        style = null
        active.uiSettings.isLogoEnabled = false
        active.uiSettings.isAttributionEnabled = false
        val patterns = Cartography35Assets.getOrBuildPatternSetAsync(host.graph.nativeFogPrepBridge, theme)
        val styleJson = offlineWorldStyle(
            overviewTiles = overviewTilesFile,
            worldTileGeneration = worldSnapshot.generation,
            installedPackBBoxes = worldSnapshot.bboxes,
            theme = theme,
            relief = false,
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
        // INVARIANT (R2-01): Keep solid fog mask + cloud layers visible with 0 holes until off-main-thread union is ready;
        // hide only facet/frontier/mist accent layers until computed.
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
        val source = GeoJsonSource(RideDetailTrackGeoJsonBuilder.SOURCE_ID, trackGeoJson)
        loaded.addSource(source)
        val xrayOpacity = Cartography35Assets.resolveRouteXrayOpacity(theme)
        // INVARIANT: Canonical 3D Z-Order — Pass-1 solid cased track strictly below buildings-3d; Pass-2 translucent X-ray above place-city & below pins/scrub.
        val casingLayer = LineLayer(
            RideDetailTrackGeoJsonBuilder.CASING_LAYER_ID,
            RideDetailTrackGeoJsonBuilder.SOURCE_ID,
        ).withProperties(
            PropertyFactory.lineColor(theme.mapFog.routeCasing.toArgb()),
            PropertyFactory.lineOpacity(theme.mapFog.routeCasingAlpha),
            PropertyFactory.lineWidth(9.0f),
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
            PropertyFactory.lineColor(theme.mapFog.plannedRoute.toArgb()),
            PropertyFactory.lineWidth(5.5f),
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
            PropertyFactory.lineWidth(4.5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        val casingHudTopLayer = LineLayer(
            RideDetailTrackGeoJsonBuilder.CASING_HUD_TOP_LAYER_ID,
            RideDetailTrackGeoJsonBuilder.SOURCE_ID,
        ).withProperties(
            PropertyFactory.visibility(if (isSunlightHud) Property.VISIBLE else Property.NONE),
            PropertyFactory.lineColor(theme.mapFog.routeCasing.toArgb()),
            PropertyFactory.lineOpacity(if (isSunlightHud) 1.0f else 0.0f),
            PropertyFactory.lineWidth(9.0f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        val cleanTrackXrayLayer = LineLayer(
            RideDetailTrackGeoJsonBuilder.LINE_XRAY_LAYER_ID,
            RideDetailTrackGeoJsonBuilder.SOURCE_ID,
        ).withFilter(
            Expression.neq(
                Expression.get(RideDetailTrackGeoJsonBuilder.PROP_MOTORIZED),
                Expression.literal(true),
            ),
        ).withProperties(
            PropertyFactory.lineColor(theme.mapFog.plannedRoute.toArgb()),
            PropertyFactory.lineOpacity(xrayOpacity),
            PropertyFactory.lineWidth(5.5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        val motorizedTrackXrayLayer = LineLayer(
            RideDetailTrackGeoJsonBuilder.MOTORIZED_XRAY_LAYER_ID,
            RideDetailTrackGeoJsonBuilder.SOURCE_ID,
        ).withFilter(
            Expression.eq(
                Expression.get(RideDetailTrackGeoJsonBuilder.PROP_MOTORIZED),
                Expression.literal(true),
            ),
        ).withProperties(
            PropertyFactory.lineColor(theme.colors.accentTimerRed.toArgb()),
            PropertyFactory.lineOpacity(xrayOpacity),
            PropertyFactory.lineWidth(4.5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        val scrubSource = GeoJsonSource(RideDetailTrackGeoJsonBuilder.SCRUB_SOURCE_ID, scrubGeoJson)
        loaded.addSource(scrubSource)
        val scrubLayer = CircleLayer(
            RideDetailTrackGeoJsonBuilder.SCRUB_LAYER_ID,
            RideDetailTrackGeoJsonBuilder.SCRUB_SOURCE_ID,
        ).withProperties(
            PropertyFactory.circleColor(theme.mapFog.pinFill.toArgb()),
            PropertyFactory.circleRadius(7.0f),
            PropertyFactory.circleStrokeColor(theme.mapFog.pinBorder.toArgb()),
            PropertyFactory.circleStrokeWidth(2.5f),
        )
        val groundedAnchorId = when {
            loaded.getLayer("buildings-3d") != null -> "buildings-3d"
            loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_MASK_ID) != null -> SparseFogUnionBuilder.LAYER_FOG_MASK_ID
            else -> null
        }
        if (groundedAnchorId != null) {
            loaded.addLayerBelow(casingLayer, groundedAnchorId)
            loaded.addLayerBelow(cleanTrackLayer, groundedAnchorId)
            loaded.addLayerBelow(motorizedTrackLayer, groundedAnchorId)
        } else {
            loaded.addLayer(casingLayer)
            loaded.addLayer(cleanTrackLayer)
            loaded.addLayer(motorizedTrackLayer)
        }
        val xrayUpperAnchorId = if (loaded.getLayer("elevation-scrub-marker") != null) "elevation-scrub-marker" else null
        if (xrayUpperAnchorId != null) {
            loaded.addLayerBelow(casingHudTopLayer, xrayUpperAnchorId)
            loaded.addLayerBelow(cleanTrackXrayLayer, xrayUpperAnchorId)
            loaded.addLayerBelow(motorizedTrackXrayLayer, xrayUpperAnchorId)
        } else {
            loaded.addLayer(casingHudTopLayer)
            loaded.addLayer(cleanTrackXrayLayer)
            loaded.addLayer(motorizedTrackXrayLayer)
        }
        loaded.addLayer(scrubLayer)
        style = loaded
    }

    LaunchedEffect(style, displaySegments, unlockedHexIds, maskedPrivacyZones, allowSegmentFallback) {
        val loaded = style ?: return@LaunchedEffect
        val fogResult = withContext(Dispatchers.Default) {
            val rideHexes = resolveRideDetailFogHexIds(
                unlockedHexIds = unlockedHexIds,
                displaySegments = displaySegments,
                allowSegmentFallback = allowSegmentFallback,
                cellResolver = { coord -> runCatching { host.graph.h3.cell(coord, 10) }.getOrNull() },
            )
            if (rideHexes.isEmpty()) {
                null
            } else {
                val geom = SparseFogUnionBuilder.buildHexUnion(
                    hexIds = rideHexes,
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
    }

    LaunchedEffect(style, trackGeoJson) {
        style
            ?.getSourceAs<GeoJsonSource>(RideDetailTrackGeoJsonBuilder.SOURCE_ID)
            ?.setGeoJson(trackGeoJson)
    }

    LaunchedEffect(style, scrubGeoJson) {
        style
            ?.getSourceAs<GeoJsonSource>(RideDetailTrackGeoJsonBuilder.SCRUB_SOURCE_ID)
            ?.setGeoJson(scrubGeoJson)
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
        val casingPx = theme.strongBorder.toPx() * 4.0f
        val trackPx = theme.strongBorder.toPx() * 2.4f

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
                color = theme.mapFog.routeCasing,
                style = Stroke(width = casingPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                path = path,
                color = if (segment.suspectedMotorized) theme.colors.accentTimerRed else theme.mapFog.plannedRoute,
                style = Stroke(width = trackPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}
