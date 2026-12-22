package com.traverse.presentation.history

import androidx.lifecycle.viewModelScope
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.Ride
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.ElevationProfileScrubber
import com.traverse.domain.navigation.ElevationScrubSample
import com.traverse.domain.ports.CircleClipperPort
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.privacy.PrivacyZonePolicy
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.domain.privacy.UnifiedExportSnapshotOrchestrator
import com.traverse.presentation.core.GeoMath
import com.traverse.presentation.core.InFlightGate
import com.traverse.presentation.core.StateViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

public data class RideElevationProfile(
    val elevationGainMeters: Double = 0.0,
    val maxGradePercent: Double = 0.0,
    val peakElevationMeters: Double? = null,
    val elevationProfileMeters: List<Double> = emptyList(),
) {
    public val hasElevationData: Boolean
        get() = elevationProfileMeters.isNotEmpty()
}

public data class RideDetailUiState(
    val isLoading: Boolean = false,
    val isSavingMetadata: Boolean = false,
    val isPreparingExport: Boolean = false,
    val isDeleting: Boolean = false,
    val ride: Ride? = null,
    val bikes: List<Bike> = emptyList(),
    val displaySegments: List<TrackSegment> = emptyList(),
    val isMaskPrivacyZonesOnPreview: Boolean = true,
    val activePrivacyZoneCount: Int = 0,
    val isExternalShareAllowed: Boolean = false,
    val shareBlockedReason: String? = null,
    val elevationGainMeters: Double = 0.0,
    val maxGradePercent: Double = 0.0,
    val peakElevationMeters: Double? = null,
    val elevationProfileMeters: List<Double> = emptyList(),
    val elevationScrubSamples: List<ElevationScrubSample> = emptyList(),
    val hasElevationData: Boolean = false,
    val exportSnapshot: UnifiedExportSnapshot? = null,
    val errorMessage: String? = null,
)

public sealed interface RideDetailIntent {
    public data class Load(val rideId: UuidV7) : RideDetailIntent

    public data class SaveMetadata(
        val title: String?,
        val bikeId: UuidV7?,
    ) : RideDetailIntent

    public data object ToggleOnDevicePrivacyPreview : RideDetailIntent

    public data class PrepareShareExport(val seed: Long) : RideDetailIntent

    public data class ExportGpx(val seed: Long) : RideDetailIntent

    public data class RepeatRideAsRoute(val reverse: Boolean = false) : RideDetailIntent

    public data object DeleteRide : RideDetailIntent

    public data object DismissError : RideDetailIntent
}

public sealed interface RideDetailEffect {
    public data class MetadataSaved(val rideId: UuidV7) : RideDetailEffect

    public data class ShareExportReady(val snapshot: UnifiedExportSnapshot) : RideDetailEffect

    public data class GpxExportReady(val snapshot: UnifiedExportSnapshot) : RideDetailEffect

    public data class ShareBlockedHealthKit(val reason: String) : RideDetailEffect

    public data class RideDeleted(val rideId: UuidV7) : RideDetailEffect
}

public class RideDetailViewModel(
    private val storagePort: StoragePort,
    circleClipper: CircleClipperPort,
    private val redactor: RedactorPort,
    scope: CoroutineScope,
    private val elevationResolver: ((Double, Double) -> Double?)? = null,
    private val onRepeatRideAsRoute: ((Ride, Boolean) -> Unit)? = null,
) : StateViewModel<RideDetailUiState, RideDetailEffect>(
    initialState = RideDetailUiState(),
    scope = scope,
) {
    private val exportOrchestrator = UnifiedExportSnapshotOrchestrator(circleClipper)
    private val mutationGate = InFlightGate()
    private var loadJob: Job? = null
    private var exportJob: Job? = null
    private var loadGeneration: Long = 0L
    private var exportRequestId: Long = 0L
    private var cachedPrivacyZones: List<PrivacyZone> = emptyList()
    private var activeElevationScrubber: RideSegmentElevationScrubber = RideSegmentElevationScrubber.EMPTY

    public fun onIntent(intent: RideDetailIntent) {
        when (intent) {
            is RideDetailIntent.Load -> load(intent.rideId)
            is RideDetailIntent.SaveMetadata -> saveMetadata(intent.title, intent.bikeId)
            RideDetailIntent.ToggleOnDevicePrivacyPreview -> toggleOnDevicePrivacyPreview()
            is RideDetailIntent.PrepareShareExport -> prepareExport(intent.seed, isGpx = false)
            is RideDetailIntent.ExportGpx -> prepareExport(intent.seed, isGpx = true)
            is RideDetailIntent.RepeatRideAsRoute -> repeatRideAsRoute(intent.reverse)
            RideDetailIntent.DeleteRide -> deleteRide()
            RideDetailIntent.DismissError -> updateState { it.copy(errorMessage = null) }
        }
    }

    /**
     * Pure 60/120 FPS elevation lookup along the loaded ride's non-motorized track geometry.
     * Never mutates [RideDetailUiState].
     */
    public fun sampleElevationAt(fraction: Double): ElevationScrubSample? =
        activeElevationScrubber.sampleAt(fraction)

    public fun repeatRideAsRoute(reverse: Boolean = false): Boolean {
        val ride = currentState.ride ?: return false
        // INVARIANT: Apple 5.1.3 — APPLE_HEALTHKIT rides cannot be repeated/saved as routes in main.sqlite.
        if (ride.provenance.sourceProvider.isHealthKit) {
            updateState {
                it.copy(
                    isExternalShareAllowed = false,
                    shareBlockedReason = HEALTHKIT_SHARE_BLOCKED_RU,
                    errorMessage = HEALTHKIT_SHARE_BLOCKED_RU,
                )
            }
            tryEmitEffect(RideDetailEffect.ShareBlockedHealthKit(HEALTHKIT_SHARE_BLOCKED_RU))
            return false
        }
        onRepeatRideAsRoute?.invoke(ride, reverse)
        return true
    }

    private fun load(rideId: UuidV7) {
        val generation = ++loadGeneration
        invalidateExport()
        loadJob?.cancel()
        activeElevationScrubber = RideSegmentElevationScrubber.EMPTY
        // WHY: clear prior Ride synchronously before launching so SaveMetadata/Export/Delete cannot act on a stale Ride.
        updateState {
            it.copy(
                isLoading = true,
                isSavingMetadata = false,
                isDeleting = false,
                ride = null,
                displaySegments = emptyList(),
                isExternalShareAllowed = false,
                shareBlockedReason = null,
                elevationGainMeters = 0.0,
                maxGradePercent = 0.0,
                peakElevationMeters = null,
                elevationProfileMeters = emptyList(),
                elevationScrubSamples = emptyList(),
                hasElevationData = false,
                exportSnapshot = null,
                errorMessage = null,
            )
        }
        loadJob = viewModelScope.launch {
            try {
                val result = runCancellableCatching {
                    val ride = storagePort.getRideById(rideId)
                    val bikes = storagePort.getAllBikes()
                    val zones = storagePort.getAllPrivacyZones()
                    Triple(ride, bikes, zones)
                }
                if (generation != loadGeneration) return@launch
                result.fold(
                    onSuccess = { (ride, bikes, zones) ->
                        cachedPrivacyZones = zones
                        val activeZones = PrivacyZonePolicy.activeZonesForExport(zones)
                        if (ride == null) {
                            updateState {
                                it.copy(
                                    ride = null,
                                    bikes = bikes,
                                    activePrivacyZoneCount = activeZones.size,
                                    displaySegments = emptyList(),
                                    errorMessage = "Заезд не найден",
                                )
                            }
                            return@fold
                        }
                        val profile = computeElevationProfile(ride.track, elevationResolver)
                        val scrubber = buildElevationScrubber(ride.track, elevationResolver)
                        activeElevationScrubber = scrubber
                        val externalShareAllowed = !ride.provenance.sourceProvider.isHealthKit &&
                            ride.provenance.socialVisibilityEligible
                        updateState { state ->
                            val segments = computeDisplaySegments(
                                track = ride.track,
                                activePrivacyZones = activeZones,
                                maskPrivacyZones = state.isMaskPrivacyZonesOnPreview,
                            )
                            state.copy(
                                ride = ride,
                                bikes = bikes,
                                displaySegments = segments,
                                activePrivacyZoneCount = activeZones.size,
                                isExternalShareAllowed = externalShareAllowed,
                                shareBlockedReason = if (externalShareAllowed) null else HEALTHKIT_SHARE_BLOCKED_RU,
                                elevationGainMeters = profile.elevationGainMeters,
                                maxGradePercent = profile.maxGradePercent,
                                peakElevationMeters = profile.peakElevationMeters,
                                elevationProfileMeters = profile.elevationProfileMeters,
                                elevationScrubSamples = scrubber.samples,
                                hasElevationData = profile.hasElevationData || !scrubber.isEmpty,
                                exportSnapshot = null,
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Не удалось загрузить детали заезда"))
                        }
                    },
                )
            } finally {
                if (generation == loadGeneration) {
                    updateState { it.copy(isLoading = false) }
                }
            }
        }
    }

    private fun toggleOnDevicePrivacyPreview() {
        val activeZones = PrivacyZonePolicy.activeZonesForExport(cachedPrivacyZones)
        updateState { state ->
            val nextMask = !state.isMaskPrivacyZonesOnPreview
            val segments = computeDisplaySegments(
                track = state.ride?.track,
                activePrivacyZones = activeZones,
                maskPrivacyZones = nextMask,
            )
            state.copy(
                isMaskPrivacyZonesOnPreview = nextMask,
                displaySegments = segments,
            )
        }
    }

    private fun saveMetadata(title: String?, bikeId: UuidV7?) {
        if (currentState.isLoading) return
        val currentRide = currentState.ride ?: return
        if (!mutationGate.tryAcquire()) return

        val expectedGeneration = loadGeneration
        val targetRideId = currentRide.id
        val normalizedTitle = title?.trim()?.takeIf { it.isNotEmpty() }

        viewModelScope.launch {
            updateState { it.copy(isSavingMetadata = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val updated = storagePort.updateRideMetadata(
                        rideId = targetRideId,
                        title = normalizedTitle,
                        bikeId = bikeId,
                    )
                    if (!updated) {
                        null
                    } else {
                        val reloadedRide = storagePort.getRideById(targetRideId)
                            ?: currentRide.copy(title = normalizedTitle, bikeId = bikeId)
                        val refreshedBikes = storagePort.getAllBikes()
                        reloadedRide to refreshedBikes
                    }
                }
                if (loadGeneration != expectedGeneration || currentState.ride?.id != targetRideId) return@launch
                result.fold(
                    onSuccess = { refreshed ->
                        if (refreshed == null) {
                            updateState { it.copy(errorMessage = "Не удалось обновить данные заезда") }
                            return@fold
                        }
                        val (updatedRide, refreshedBikes) = refreshed
                        updateState {
                            it.copy(
                                ride = updatedRide,
                                bikes = refreshedBikes,
                                errorMessage = null,
                            )
                        }
                        emitEffect(RideDetailEffect.MetadataSaved(targetRideId))
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Не удалось сохранить изменения заезда"))
                        }
                    },
                )
            } finally {
                mutationGate.release()
                if (loadGeneration == expectedGeneration) {
                    updateState { it.copy(isSavingMetadata = false) }
                }
            }
        }
    }

    private fun prepareExport(seed: Long, isGpx: Boolean) {
        if (currentState.isLoading) return
        val ride = currentState.ride
        if (ride == null) {
            updateState { it.copy(errorMessage = "Сначала загрузите заезд для экспорта") }
            return
        }
        // INVARIANT: Apple 5.1.3(i) hard lock — APPLE_HEALTHKIT Rides must NEVER invoke UnifiedExportSnapshotOrchestrator or emit export artifacts.
        if (ride.provenance.sourceProvider.isHealthKit || !ride.provenance.socialVisibilityEligible) {
            updateState {
                it.copy(
                    isExternalShareAllowed = false,
                    shareBlockedReason = HEALTHKIT_SHARE_BLOCKED_RU,
                    exportSnapshot = null,
                    errorMessage = HEALTHKIT_SHARE_BLOCKED_RU,
                )
            }
            tryEmitEffect(RideDetailEffect.ShareBlockedHealthKit(HEALTHKIT_SHARE_BLOCKED_RU))
            return
        }
        val track = ride.track
        if (track == null) {
            updateState { it.copy(errorMessage = "У заезда нет GPS-трека для экспорта") }
            return
        }
        if (exportJob?.isActive == true) return

        val requestId = ++exportRequestId
        val expectedGeneration = loadGeneration
        val targetRideId = ride.id

        exportJob = viewModelScope.launch {
            updateState { it.copy(isPreparingExport = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val latestZones = storagePort.getAllPrivacyZones()
                    // INVARIANT: external exports ALWAYS apply active Privacy Zones via UnifiedExportSnapshotOrchestrator regardless of on-device preview toggle.
                    val snapshot = exportOrchestrator.buildSnapshot(
                        ride = ride,
                        track = track,
                        privacyZones = latestZones,
                        seed = seed,
                        forSocialShare = true,
                    )
                    latestZones to snapshot
                }
                if (requestId != exportRequestId ||
                    loadGeneration != expectedGeneration ||
                    currentState.ride?.id != targetRideId
                ) {
                    return@launch
                }
                result.fold(
                    onSuccess = { (latestZones, snapshot) ->
                        cachedPrivacyZones = latestZones
                        val activeZones = PrivacyZonePolicy.activeZonesForExport(latestZones)
                        updateState { state ->
                            state.copy(
                                activePrivacyZoneCount = activeZones.size,
                                displaySegments = computeDisplaySegments(
                                    track = ride.track,
                                    activePrivacyZones = activeZones,
                                    maskPrivacyZones = state.isMaskPrivacyZonesOnPreview,
                                ),
                                exportSnapshot = snapshot,
                                errorMessage = null,
                            )
                        }
                        if (isGpx) {
                            emitEffect(RideDetailEffect.GpxExportReady(snapshot))
                        } else {
                            emitEffect(RideDetailEffect.ShareExportReady(snapshot))
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(
                                exportSnapshot = null,
                                errorMessage = scrubError(redactor, error, "Не удалось подготовить экспорт заезда"),
                            )
                        }
                    },
                )
            } finally {
                if (requestId == exportRequestId) {
                    updateState { it.copy(isPreparingExport = false) }
                }
            }
        }
    }

    private fun deleteRide() {
        if (currentState.isLoading) return
        val currentRide = currentState.ride ?: return
        if (!mutationGate.tryAcquire()) return

        val expectedGeneration = loadGeneration
        val targetRideId = currentRide.id
        invalidateExport()

        viewModelScope.launch {
            updateState { it.copy(isDeleting = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    storagePort.deleteRide(targetRideId)
                }
                if (loadGeneration != expectedGeneration || currentState.ride?.id != targetRideId) return@launch
                result.fold(
                    onSuccess = { deleted ->
                        if (!deleted) {
                            updateState { it.copy(errorMessage = "Заезд уже удалён или не найден") }
                            return@fold
                        }
                        activeElevationScrubber = RideSegmentElevationScrubber.EMPTY
                        updateState {
                            it.copy(
                                ride = null,
                                displaySegments = emptyList(),
                                isExternalShareAllowed = false,
                                shareBlockedReason = null,
                                elevationGainMeters = 0.0,
                                maxGradePercent = 0.0,
                                peakElevationMeters = null,
                                elevationProfileMeters = emptyList(),
                                elevationScrubSamples = emptyList(),
                                hasElevationData = false,
                                exportSnapshot = null,
                                errorMessage = null,
                            )
                        }
                        emitEffect(RideDetailEffect.RideDeleted(targetRideId))
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Не удалось удалить заезд"))
                        }
                    },
                )
            } finally {
                mutationGate.release()
                if (loadGeneration == expectedGeneration) {
                    updateState { it.copy(isDeleting = false) }
                }
            }
        }
    }

    private fun invalidateExport() {
        exportRequestId++
        exportJob?.cancel()
        exportJob = null
        updateState { it.copy(isPreparingExport = false, exportSnapshot = null) }
    }

    public companion object {
        public const val HEALTHKIT_SHARE_BLOCKED_RU: String =
            "Данные Apple Health хранятся только локально (Apple 5.1.3)"
        public const val MAX_ELEVATION_PROFILE_POINTS: Int = 48
        private const val MIN_GRADE_WINDOW_METERS: Double = 15.0
        private const val MIN_FALLBACK_GRADE_DISTANCE_METERS: Double = 1.0
        private const val MAX_PLAUSIBLE_GRADE_PCT: Double = 45.0
        private const val EARTH_METERS_PER_DEGREE_LAT: Double = 111_320.0

        internal fun buildElevationScrubber(
            track: Track?,
            elevationResolver: ((Double, Double) -> Double?)?,
        ): RideSegmentElevationScrubber {
            if (track == null || track.segments.isEmpty()) return RideSegmentElevationScrubber.EMPTY
            val eligible = ArrayList<Pair<List<GeoCoordinate>, List<Double?>>>()
            var hasAnyElevation = false
            for (segment in track.segments) {
                if (segment.suspectedMotorized || segment.points.size < 2) continue
                val segCoords = ArrayList<GeoCoordinate>(segment.points.size)
                val segElevations = ArrayList<Double?>(segment.points.size)
                for (pt in segment.points) {
                    segCoords.add(GeoCoordinate(pt.latDeg, pt.lonDeg))
                    val resolved = pt.altitudeMeters?.takeIf { it.isFinite() }
                        ?: elevationResolver?.invoke(pt.latDeg, pt.lonDeg)?.takeIf { it.isFinite() }
                    if (resolved != null) hasAnyElevation = true
                    segElevations.add(resolved)
                }
                eligible.add(segCoords to segElevations)
            }
            if (eligible.isEmpty() || !hasAnyElevation) return RideSegmentElevationScrubber.EMPTY

            val slices = ArrayList<RideSegmentElevationScrubber.SegmentSlice>(eligible.size)
            var runningDistanceMeters = 0.0
            var lastKnownElevation: Double? = null
            for (idx in eligible.indices) {
                val (segCoords, rawElevations) = eligible[idx]
                val segHasElevation = rawElevations.any { it != null }
                val effectiveElevations = if (segHasElevation) {
                    lastKnownElevation = rawElevations.lastOrNull { it != null } ?: lastKnownElevation
                    rawElevations
                } else {
                    val fallbackEle = lastKnownElevation
                        ?: eligible.drop(idx + 1)
                            .firstNotNullOfOrNull { (_, nextEles) -> nextEles.firstOrNull { it != null } }
                        ?: 0.0
                    List(segCoords.size) { fallbackEle }
                }
                val segScrubber = ElevationProfileScrubber.build(
                    routePoints = segCoords,
                    elevationSamplesMeters = effectiveElevations,
                )
                if (segScrubber.isEmpty) continue
                val segLengthMeters = (segScrubber.totalDistanceKm * 1_000.0).coerceAtLeast(0.0)
                slices.add(
                    RideSegmentElevationScrubber.SegmentSlice(
                        startDistMeters = runningDistanceMeters,
                        lengthMeters = segLengthMeters,
                        scrubber = segScrubber,
                    ),
                )
                runningDistanceMeters += segLengthMeters
            }
            return RideSegmentElevationScrubber.fromSlices(slices, runningDistanceMeters)
        }

        internal fun computeElevationProfile(
            track: Track?,
            elevationResolver: ((Double, Double) -> Double?)?,
        ): RideElevationProfile {
            if (track == null || track.segments.isEmpty()) return RideElevationProfile()

            val allElevations = ArrayList<Double>()
            var elevationGainMeters = 0.0
            var maxGradePercent = 0.0

            for (segment in track.segments) {
                if (segment.suspectedMotorized || segment.points.isEmpty()) continue

                val segDistances = ArrayList<Double>()
                val segElevations = ArrayList<Double>()
                var cumulativeSegmentDistance = 0.0
                var previousPoint: TrackPoint? = null

                for (point in segment.points) {
                    if (previousPoint != null) {
                        val stepMeters = GeoMath.haversineMeters(previousPoint, point)
                        if (stepMeters.isFinite() && stepMeters > 0.0) {
                            cumulativeSegmentDistance += stepMeters
                        }
                    }
                    previousPoint = point

                    val resolvedAlt = point.altitudeMeters?.takeIf { it.isFinite() }
                        ?: elevationResolver?.invoke(point.latDeg, point.lonDeg)?.takeIf { it.isFinite() }
                    if (resolvedAlt != null) {
                        segDistances.add(cumulativeSegmentDistance)
                        segElevations.add(resolvedAlt)
                        allElevations.add(resolvedAlt)
                    }
                }

                if (segElevations.size >= 2) {
                    var windowStartDist = segDistances[0]
                    var windowStartElev = segElevations[0]
                    var segMaxGrade = 0.0

                    for (idx in 1 until segElevations.size) {
                        val deltaElev = segElevations[idx] - segElevations[idx - 1]
                        if (deltaElev.isFinite() && deltaElev > 0.0) {
                            elevationGainMeters += deltaElev
                        }
                        val windowDist = segDistances[idx] - windowStartDist
                        if (windowDist >= MIN_GRADE_WINDOW_METERS) {
                            val grade = abs(segElevations[idx] - windowStartElev) / windowDist * 100.0
                            if (grade.isFinite()) {
                                segMaxGrade = maxOf(segMaxGrade, minOf(MAX_PLAUSIBLE_GRADE_PCT, grade))
                            }
                            windowStartDist = segDistances[idx]
                            windowStartElev = segElevations[idx]
                        }
                    }

                    if (segMaxGrade == 0.0) {
                        val overallDist = segDistances.last() - segDistances.first()
                        if (overallDist >= MIN_FALLBACK_GRADE_DISTANCE_METERS) {
                            val grade = abs(segElevations.last() - segElevations.first()) / overallDist * 100.0
                            if (grade.isFinite()) {
                                segMaxGrade = minOf(MAX_PLAUSIBLE_GRADE_PCT, grade)
                            }
                        }
                    }
                    maxGradePercent = maxOf(maxGradePercent, segMaxGrade)
                }
            }

            if (allElevations.isEmpty()) return RideElevationProfile()

            return RideElevationProfile(
                elevationGainMeters = elevationGainMeters.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0,
                maxGradePercent = maxGradePercent.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0,
                peakElevationMeters = allElevations.maxOrNull(),
                elevationProfileMeters = downsamplePreservingPeak(allElevations, MAX_ELEVATION_PROFILE_POINTS),
            )
        }

        internal fun computeDisplaySegments(
            track: Track?,
            activePrivacyZones: List<PrivacyZone>,
            maskPrivacyZones: Boolean,
        ): List<TrackSegment> {
            val nonEmptySegments = track?.segments?.filter { it.points.isNotEmpty() }.orEmpty()
            if (!maskPrivacyZones || activePrivacyZones.isEmpty()) {
                return nonEmptySegments.mapIndexed { idx, segment -> segment.copy(index = idx) }
            }

            val result = ArrayList<TrackSegment>()
            var nextIndex = 0

            for (segment in nonEmptySegments) {
                val currentRun = ArrayList<TrackPoint>()
                for (point in segment.points) {
                    if (isPointInsideAnyZone(point, activePrivacyZones)) {
                        if (currentRun.isNotEmpty()) {
                            result.add(
                                TrackSegment(
                                    index = nextIndex++,
                                    points = currentRun.toList(),
                                    suspectedMotorized = segment.suspectedMotorized,
                                ),
                            )
                            currentRun.clear()
                        }
                        continue
                    }
                    if (currentRun.isNotEmpty() && doesChordIntersectAnyZone(currentRun.last(), point, activePrivacyZones)) {
                        result.add(
                            TrackSegment(
                                index = nextIndex++,
                                points = currentRun.toList(),
                                suspectedMotorized = segment.suspectedMotorized,
                            ),
                        )
                        currentRun.clear()
                    }
                    currentRun.add(point)
                }
                if (currentRun.isNotEmpty()) {
                    result.add(
                        TrackSegment(
                            index = nextIndex++,
                            points = currentRun.toList(),
                            suspectedMotorized = segment.suspectedMotorized,
                        ),
                    )
                }
            }

            return result
        }

        private fun isPointInsideAnyZone(
            point: TrackPoint,
            zones: List<PrivacyZone>,
        ): Boolean = zones.any { zone ->
            GeoMath.haversineMeters(
                fromLatDeg = point.latDeg,
                fromLonDeg = point.lonDeg,
                toLatDeg = zone.effectiveCenterLatDeg,
                toLonDeg = zone.effectiveCenterLonDeg,
            ) <= zone.radiusMeters
        }

        private fun doesChordIntersectAnyZone(
            from: TrackPoint,
            to: TrackPoint,
            zones: List<PrivacyZone>,
        ): Boolean = zones.any { zone ->
            val centerLat = zone.effectiveCenterLatDeg
            val centerLon = zone.effectiveCenterLonDeg
            val cosLat = cos(centerLat * PI / 180.0).coerceAtLeast(0.01)
            val ax = (from.lonDeg - centerLon) * EARTH_METERS_PER_DEGREE_LAT * cosLat
            val ay = (from.latDeg - centerLat) * EARTH_METERS_PER_DEGREE_LAT
            val bx = (to.lonDeg - centerLon) * EARTH_METERS_PER_DEGREE_LAT * cosLat
            val by = (to.latDeg - centerLat) * EARTH_METERS_PER_DEGREE_LAT
            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            if (lenSq <= 1e-9) return@any false
            val t = (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0)
            val closestX = ax + t * dx
            val closestY = ay + t * dy
            val distSq = closestX * closestX + closestY * closestY
            distSq <= zone.radiusMeters * zone.radiusMeters
        }

        private fun downsamplePreservingPeak(values: List<Double>, maxCount: Int): List<Double> {
            if (values.size <= maxCount || maxCount < 3) return values.toList()
            var peakIndex = 0
            var peakValue = values[0]
            for (idx in 1 until values.size) {
                if (values[idx] > peakValue) {
                    peakValue = values[idx]
                    peakIndex = idx
                }
            }
            val result = ArrayList<Double>(maxCount)
            val lastIndex = values.size - 1
            var includedPeak = false
            for (i in 0 until maxCount) {
                val srcIdx = ((i.toDouble() / (maxCount - 1).toDouble()) * lastIndex.toDouble())
                    .roundToInt()
                    .coerceIn(0, lastIndex)
                if (srcIdx == peakIndex) {
                    includedPeak = true
                }
                result.add(values[srcIdx])
            }
            if (!includedPeak) {
                val targetSlot = ((peakIndex.toDouble() / lastIndex.toDouble()) * (maxCount - 1).toDouble())
                    .roundToInt()
                    .coerceIn(1, maxCount - 2)
                result[targetSlot] = peakValue
            }
            return result
        }
    }
}

internal class RideSegmentElevationScrubber private constructor(
    private val slices: List<SegmentSlice>,
    private val totalDistanceMeters: Double,
    val samples: List<ElevationScrubSample>,
) {
    val isEmpty: Boolean
        get() = samples.isEmpty()

    internal data class SegmentSlice(
        val startDistMeters: Double,
        val lengthMeters: Double,
        val scrubber: ElevationProfileScrubber,
    ) {
        val endDistMeters: Double
            get() = startDistMeters + lengthMeters
    }

    fun sampleAt(fraction: Double): ElevationScrubSample? {
        if (slices.isEmpty()) return null
        val clamped = if (fraction.isFinite()) fraction.coerceIn(0.0, 1.0) else 0.0
        if (totalDistanceMeters <= 1e-9) {
            return slices.first().scrubber.sampleAt(clamped)?.copy(
                fraction = clamped,
                distanceKm = 0.0,
            )
        }
        val targetDist = clamped * totalDistanceMeters
        val slice: SegmentSlice
        val localFraction: Double
        if (targetDist <= 0.0) {
            slice = slices.firstOrNull { it.lengthMeters > 1e-9 } ?: slices.first()
            localFraction = 0.0
        } else if (targetDist >= totalDistanceMeters) {
            slice = slices.lastOrNull { it.lengthMeters > 1e-9 } ?: slices.last()
            localFraction = 1.0
        } else {
            val found = slices.firstOrNull { it.lengthMeters > 1e-9 && targetDist <= it.endDistMeters }
                ?: slices.lastOrNull { it.lengthMeters > 1e-9 }
                ?: slices.last()
            slice = found
            localFraction = if (found.lengthMeters > 1e-9) {
                ((targetDist - found.startDistMeters) / found.lengthMeters).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
        }
        return slice.scrubber.sampleAt(localFraction)?.copy(
            fraction = clamped,
            distanceKm = targetDist / 1_000.0,
        )
    }

    companion object {
        val EMPTY: RideSegmentElevationScrubber = RideSegmentElevationScrubber(
            slices = emptyList(),
            totalDistanceMeters = 0.0,
            samples = emptyList(),
        )

        fun fromSlices(
            slices: List<SegmentSlice>,
            totalDistanceMeters: Double,
        ): RideSegmentElevationScrubber {
            if (slices.isEmpty()) return EMPTY
            if (slices.size == 1) {
                return RideSegmentElevationScrubber(
                    slices = slices,
                    totalDistanceMeters = totalDistanceMeters,
                    samples = slices.first().scrubber.samples,
                )
            }
            val scrubber = RideSegmentElevationScrubber(
                slices = slices,
                totalDistanceMeters = totalDistanceMeters,
                samples = emptyList(),
            )
            val targetSamples = if (totalDistanceMeters > 1e-9) {
                ElevationProfileScrubber.MAX_SAMPLES
            } else {
                minOf(ElevationProfileScrubber.MAX_SAMPLES, slices.sumOf { it.scrubber.samples.size }).coerceAtLeast(2)
            }
            val precomputed = ArrayList<ElevationScrubSample>(targetSamples)
            for (s in 0 until targetSamples) {
                val f = s.toDouble() / (targetSamples - 1).toDouble()
                scrubber.sampleAt(f)?.let(precomputed::add)
            }
            return RideSegmentElevationScrubber(
                slices = slices,
                totalDistanceMeters = totalDistanceMeters,
                samples = precomputed,
            )
        }
    }
}
