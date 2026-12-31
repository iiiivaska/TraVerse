package com.traverse.presentation.summary

import androidx.lifecycle.viewModelScope
import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.garage.MaintenanceRemainingCalculator
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.Ride
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.RideAutoPauseDetector
import com.traverse.domain.ports.CircleClipperPort
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.privacy.PrivacyZonePolicy
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.domain.privacy.UnifiedExportSnapshotOrchestrator
import com.traverse.domain.territory.MilestoneAchievement
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
import com.traverse.presentation.atlas.RegionPackHexIndexPort
import com.traverse.presentation.core.GeoMath
import com.traverse.presentation.core.InFlightGate
import com.traverse.presentation.core.StateViewModel
import com.traverse.presentation.garage.resolveDefaultSmartGaragePort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

public data class PostRideSummaryModel(
    val rideId: UuidV7,
    val defaultTitle: String,
    val newHexesCount: Int,
    val cityPercentBefore: Double,
    val cityPercentAfter: Double,
    val largestClusterDelta: Int,
    val distanceMeters: Double,
    val activeDurationMs: Long,
    val averageSpeedKmh: Double,
    val elevationGainMeters: Double,
    val unlockedAchievements: List<MilestoneAchievement> = emptyList(),
    val overdueMaintenanceAlert: String? = null,
    val hasQuarantinedSegments: Boolean = false,
    val selectedBikeId: UuidV7? = null,
    val isSocialShareEligible: Boolean = true,
) {
    // INVARIANT: ADR-006 §5.2 — never leak custom ride titles or identifiers into logs/breadcrumbs.
    override fun toString(): String =
        "PostRideSummaryModel(newHexes=$newHexesCount, hasQuarantine=$hasQuarantinedSegments, shareEligible=$isSocialShareEligible)"

    public companion object {
        private const val MILLIS_PER_HOUR: Long = 3_600_000L
        private const val MILLIS_PER_DAY: Long = 86_400_000L

        public fun defaultTitleForTimestamp(startedAtMs: Long): String {
            val hourUtc = (((startedAtMs % MILLIS_PER_DAY) + MILLIS_PER_DAY) % MILLIS_PER_DAY) / MILLIS_PER_HOUR
            return when (hourUtc.toInt()) {
                in 5..11 -> "Утренний заезд"
                in 12..17 -> "Дневной заезд"
                in 18..22 -> "Вечерний заезд"
                else -> "Ночной заезд"
            }
        }

        public fun findOverdueMaintenanceAlert(
            bikeOdometerMeters: Double,
            schedules: List<MaintenanceSchedule>,
            nowMs: Long,
        ): String? = findOverdueMaintenanceAlert(
            bikeOdometerMeters = bikeOdometerMeters,
            schedules = schedules,
            nowMs = nowMs,
            localHealthKitRides = emptyList(),
            presetByScheduleId = emptyMap(),
        )

        public fun findOverdueMaintenanceAlert(
            bikeOdometerMeters: Double,
            schedules: List<MaintenanceSchedule>,
            nowMs: Long,
            localHealthKitRides: List<Ride>,
            presetByScheduleId: Map<UuidV7, MaintenanceComponentPreset> = emptyMap(),
            supersededMainRides: List<Ride> = emptyList(),
            metaByScheduleId: Map<UuidV7, com.traverse.presentation.garage.MaintenanceScheduleMeta> = emptyMap(),
        ): String? {
            if (schedules.isEmpty()) return null
            data class DueCandidate(
                val index: Int,
                val schedule: MaintenanceSchedule,
                val preset: MaintenanceComponentPreset,
                val bindingWearFraction: Double,
            )

            val dueCandidates = ArrayList<DueCandidate>()
            for ((index, schedule) in schedules.withIndex()) {
                val bikeHkRides = localHealthKitRides.filter { it.bikeId == schedule.bikeId }
                val bikeSupersededMain = supersededMainRides.filter { it.bikeId == schedule.bikeId }
                val meta = metaByScheduleId[schedule.id]
                val effectiveDistanceSinceService =
                    com.traverse.presentation.garage.SmartGarageHealthKitMileageDeduplicator.computeEffectiveDistanceSinceServiceMeters(
                        schedule = schedule,
                        meta = meta,
                        backupEligibleBikeOdometerMeters = bikeOdometerMeters,
                        bikeHkRides = bikeHkRides,
                        supersededMainRides = bikeSupersededMain,
                    )
                val status = MaintenanceRemainingCalculator.evaluate(
                    schedule = schedule,
                    effectiveDistanceSinceServiceMeters = effectiveDistanceSinceService,
                    nowEpochMs = nowMs,
                )
                if (status.remainingPercent <= MaintenanceRemainingCalculator.OVERDUE_MAX_REMAINING_PERCENT) {
                    val preset = meta?.presetKind
                        ?: presetByScheduleId[schedule.id]
                        ?: MaintenanceComponentPreset.inferFromComponentName(schedule.componentName)
                    dueCandidates.add(
                        DueCandidate(
                            index = index,
                            schedule = schedule,
                            preset = preset,
                            bindingWearFraction = status.bindingWearFraction,
                        ),
                    )
                }
            }
            if (dueCandidates.isEmpty()) return null

            dueCandidates.sortWith(
                compareByDescending<DueCandidate> { it.bindingWearFraction }
                    .thenBy { it.index },
            )
            val primary = dueCandidates.first()
            val primaryName = primary.schedule.componentName.trim()
            val extraCount = dueCandidates.size - 1
            return if (extraCount == 0) {
                if (primary.preset == MaintenanceComponentPreset.TUBELESS_SEALANT) {
                    "Пора обновить: $primaryName"
                } else {
                    "Пора обслужить: $primaryName"
                }
            } else {
                "Пора обслужить: $primaryName и ещё $extraCount"
            }
        }

        public fun computeAverageSpeedKmh(distanceMeters: Double, activeDurationMs: Long): Double {
            if (!distanceMeters.isFinite() || distanceMeters <= 0.0 || activeDurationMs <= 0L) return 0.0
            val hours = activeDurationMs.toDouble() / MILLIS_PER_HOUR.toDouble()
            val kmh = (distanceMeters / 1_000.0) / hours
            return if (kmh.isFinite() && kmh >= 0.0) kmh else 0.0
        }

        public fun computeActiveDurationMs(
            ride: Ride,
            autoPauseEnabled: Boolean = true,
        ): Long = computeActiveDurationMs(
            segments = ride.track?.segments.orEmpty(),
            fallbackDurationMs = ride.durationMs,
            autoPauseEnabled = autoPauseEnabled,
        )

        public fun computeActiveDurationMs(
            segments: List<TrackSegment>,
            fallbackDurationMs: Long,
            autoPauseEnabled: Boolean = true,
        ): Long {
            var totalActiveMs = 0L
            var hasTimestampedSpan = false
            for (segment in segments) {
                if (segment.suspectedMotorized || segment.points.size < 2) continue
                if (!autoPauseEnabled) {
                    val spanMs = (segment.points.last().timestampMs - segment.points.first().timestampMs)
                        .coerceAtLeast(0L)
                    if (spanMs > 0L) {
                        hasTimestampedSpan = true
                        totalActiveMs += spanMs
                    }
                    continue
                }
                val detector = RideAutoPauseDetector(enabled = true)
                var prevPoint = segment.points.first()
                detector.onFix(
                    coordinate = GeoCoordinate(prevPoint.latDeg, prevPoint.lonDeg),
                    speedMps = prevPoint.speedMps,
                    nowMs = prevPoint.timestampMs,
                )
                for (idx in 1 until segment.points.size) {
                    val pt = segment.points[idx]
                    val dtMs = (pt.timestampMs - prevPoint.timestampMs).coerceAtLeast(0L)
                    if (dtMs > 0L) {
                        hasTimestampedSpan = true
                    }
                    val speedMps = pt.speedMps?.takeIf { it.isFinite() && it >= 0.0 } ?: if (dtMs > 0L) {
                        GeoMath.haversineMeters(prevPoint, pt) / (dtMs.toDouble() / 1_000.0)
                    } else {
                        0.0
                    }
                    detector.onFix(
                        coordinate = GeoCoordinate(pt.latDeg, pt.lonDeg),
                        speedMps = speedMps,
                        nowMs = pt.timestampMs,
                    )
                    prevPoint = pt
                }
                totalActiveMs += detector.totalActiveDurationMs
            }
            return if (hasTimestampedSpan) totalActiveMs else fallbackDurationMs.coerceAtLeast(0L)
        }

        public fun computeElevationGainMeters(
            segments: List<TrackSegment>,
            elevationResolver: ((Double, Double) -> Double?)? = null,
        ): Double {
            var gain = 0.0
            for (segment in segments) {
                if (segment.suspectedMotorized) continue
                var prevAlt: Double? = null
                for (pt in segment.points) {
                    val alt = pt.altitudeMeters?.takeIf { it.isFinite() }
                        ?: elevationResolver?.invoke(pt.latDeg, pt.lonDeg)?.takeIf { it.isFinite() }
                        ?: continue
                    if (prevAlt != null && alt > prevAlt) {
                        gain += (alt - prevAlt)
                    }
                    prevAlt = alt
                }
            }
            return gain
        }
    }
}

public data class PostRideSummaryUiState(
    val isLoading: Boolean = false,
    val isPreparingExport: Boolean = false,
    val ride: Ride? = null,
    val summaryModel: PostRideSummaryModel? = null,
    val integrityFlag: IntegrityFlag = IntegrityFlag.CLEAN,
    val quarantinedSegmentCount: Int = 0,
    val isSocialShareEligible: Boolean = false,
    val activePrivacyZoneCount: Int = 0,
    val exportPreview: UnifiedExportSnapshot? = null,
    val errorMessage: String? = null,
) {
    public val canOverrideDescent: Boolean
        get() = ride != null && (integrityFlag == IntegrityFlag.TRIMMED_MOTORIZED || quarantinedSegmentCount > 0)

    public val maintenanceAlertBanner: String?
        get() = summaryModel?.overdueMaintenanceAlert
}

public sealed interface PostRideSummaryIntent {
    public data class LoadRide(
        val rideId: UuidV7,
        val precomputedSummary: PostRideSummaryModel? = null,
        val autoPauseEnabled: Boolean? = null,
    ) : PostRideSummaryIntent

    public data class UpdateRideTitle(
        val rideId: UuidV7,
        val title: String,
    ) : PostRideSummaryIntent

    public data object OverrideQuarantinedDescent : PostRideSummaryIntent

    public data class PrepareExportPreview(
        val seed: Long,
        val forSocialShare: Boolean = true,
    ) : PostRideSummaryIntent

    public data object ConfirmExport : PostRideSummaryIntent

    public data object ClearExportPreview : PostRideSummaryIntent

    public data object DismissError : PostRideSummaryIntent
}

public sealed interface PostRideSummaryEffect {
    public data class ExportReady(val snapshot: UnifiedExportSnapshot) : PostRideSummaryEffect

    public data object ShareBlockedHealthKit : PostRideSummaryEffect

    public data object DescentOverridden : PostRideSummaryEffect
}

public fun interface TrackHexResolverPort {
    public suspend fun resolveHexIds(segments: List<TrackSegment>): Set<HexId>
}

public class PostRideSummaryViewModel(
    private val storagePort: StoragePort,
    circleClipper: CircleClipperPort,
    private val redactor: RedactorPort,
    scope: CoroutineScope,
    private val trackHexResolver: TrackHexResolverPort = TrackHexResolverPort { emptySet() },
    private val res7ParentResolver: ((HexId) -> HexId?)? = null,
    private val regionPackHexIndex: RegionPackHexIndexPort = RegionPackHexIndexPort { _, _ -> null },
    private val elevationResolver: ((Double, Double) -> Double?)? = null,
    private val autoPauseEnabledProvider: () -> Boolean = { true },
    private val smartGaragePort: com.traverse.presentation.garage.SmartGaragePort =
        resolveDefaultSmartGaragePort(storagePort),
    private val refreshConfirmedProgress: (() -> Unit)? = null,
) : StateViewModel<PostRideSummaryUiState, PostRideSummaryEffect>(
    initialState = PostRideSummaryUiState(),
    scope = scope,
) {
    public constructor(
        storagePort: StoragePort,
        circleClipper: CircleClipperPort,
        redactor: RedactorPort,
        scope: CoroutineScope,
        trackHexResolver: TrackHexResolverPort = TrackHexResolverPort { emptySet() },
        res7ParentResolver: ((HexId) -> HexId?)? = null,
        regionPackHexIndex: RegionPackHexIndexPort = RegionPackHexIndexPort { _, _ -> null },
        elevationResolver: ((Double, Double) -> Double?)? = null,
        autoPauseEnabledProvider: () -> Boolean = { true },
    ) : this(
        storagePort = storagePort,
        circleClipper = circleClipper,
        redactor = redactor,
        scope = scope,
        trackHexResolver = trackHexResolver,
        res7ParentResolver = res7ParentResolver,
        regionPackHexIndex = regionPackHexIndex,
        elevationResolver = elevationResolver,
        autoPauseEnabledProvider = autoPauseEnabledProvider,
        smartGaragePort = resolveDefaultSmartGaragePort(storagePort),
    )
    private val exportOrchestrator = UnifiedExportSnapshotOrchestrator(circleClipper)
    private val overrideGate = InFlightGate()
    private var loadJob: Job? = null
    private var exportJob: Job? = null
    private var rideLoadGeneration: Long = 0L
    private var latestExportRequestId: Long = 0L
    private var activeRideAutoPauseEnabled: Boolean = true

    public fun onIntent(intent: PostRideSummaryIntent) {
        when (intent) {
            is PostRideSummaryIntent.LoadRide -> loadRide(
                rideId = intent.rideId,
                precomputedSummary = intent.precomputedSummary,
                autoPauseEnabled = intent.autoPauseEnabled,
            )
            is PostRideSummaryIntent.UpdateRideTitle -> updateRideTitle(intent.rideId, intent.title)
            PostRideSummaryIntent.OverrideQuarantinedDescent -> overrideQuarantinedDescent()
            is PostRideSummaryIntent.PrepareExportPreview -> prepareExportPreview(intent.seed, intent.forSocialShare)
            PostRideSummaryIntent.ConfirmExport -> confirmExport()
            PostRideSummaryIntent.ClearExportPreview -> invalidateExportPreview()
            PostRideSummaryIntent.DismissError -> updateState { it.copy(errorMessage = null) }
        }
    }

    public fun updateRideTitle(rideId: String, title: String) {
        val parsed = UuidV7.parseOrNull(rideId) ?: return
        updateRideTitle(parsed, title)
    }

    public fun updateRideTitle(rideId: UuidV7, title: String) {
        val normalized = title.trim()
        if (normalized.isEmpty()) return
        val expectedGeneration = rideLoadGeneration
        viewModelScope.launch {
            val res = runCancellableCatching {
                val existing = storagePort.getRideById(rideId) ?: currentState.ride?.takeIf { it.id == rideId }
                val updated = storagePort.updateRideMetadata(
                    rideId = rideId,
                    title = normalized,
                    bikeId = existing?.bikeId,
                )
                if (updated) {
                    PostRideSummarySessionCache.updateTitle(rideId, normalized)
                    storagePort.getRideById(rideId) ?: existing?.copy(title = normalized)
                } else {
                    null
                }
            }
            if (expectedGeneration != rideLoadGeneration) return@launch
            res.fold(
                onSuccess = { refreshedRide ->
                    if (refreshedRide != null && currentState.ride?.id == rideId) {
                        updateState { state ->
                            state.copy(
                                ride = refreshedRide,
                                summaryModel = state.summaryModel?.copy(defaultTitle = normalized),
                                errorMessage = null,
                            )
                        }
                    }
                },
                onFailure = { error ->
                    updateState {
                        it.copy(errorMessage = scrubError(redactor, error, "Не удалось обновить название заезда"))
                    }
                },
            )
        }
    }

    private fun loadRide(
        rideId: UuidV7,
        precomputedSummary: PostRideSummaryModel? = null,
        autoPauseEnabled: Boolean? = null,
    ) {
        refreshConfirmedProgress?.invoke()
        val loadGeneration = ++rideLoadGeneration
        invalidateExportPreview()
        loadJob?.cancel()
        // WHY: clear prior Ride synchronously before launching so PrepareExportPreview/ConfirmExport cannot operate on a stale Ride while switching.
        updateState {
            it.copy(
                isLoading = true,
                ride = null,
                summaryModel = null,
                quarantinedSegmentCount = 0,
                isSocialShareEligible = false,
                exportPreview = null,
                errorMessage = null,
            )
        }
        loadJob = viewModelScope.launch {
            try {
                val result = runCancellableCatching {
                    val ride = storagePort.getRideById(rideId)
                    val zones = storagePort.getAllPrivacyZones()
                    val overdueAlert = if (ride?.bikeId != null) {
                        computeBikeMaintenanceAlert(bikeId = ride.bikeId!!, nowMs = ride.endedAtMs)
                    } else {
                        null
                    }
                    val unlockedHexes = storagePort.getLiveUnlockedHexes()
                    val packs = storagePort.getAllRegionPacks()
                    val quarantined = ride?.track?.segments?.count { it.suspectedMotorized } ?: 0
                    val socialEligible = ride != null &&
                        ride.provenance.socialVisibilityEligible &&
                        !ride.provenance.sourceProvider.isHealthKit
                    val cachedEntry = if (ride != null) PostRideSummarySessionCache.get(ride.id) else null
                    val resolvedAutoPause = autoPauseEnabled
                        ?: cachedEntry?.autoPauseEnabled
                        ?: autoPauseEnabledProvider()
                    val cachedSummary = cachedEntry?.summary?.takeIf {
                        precomputedSummary == null &&
                            it.rideId == ride?.id &&
                            (autoPauseEnabled == null || autoPauseEnabled == cachedEntry.autoPauseEnabled)
                    }
                    val summaryModel = if (ride == null) {
                        null
                    } else if (precomputedSummary != null && precomputedSummary.rideId == ride.id) {
                        precomputedSummary.copy(
                            hasQuarantinedSegments = quarantined > 0 || ride.provenance.integrityFlag == IntegrityFlag.TRIMMED_MOTORIZED,
                            isSocialShareEligible = socialEligible,
                        )
                    } else if (cachedSummary != null) {
                        cachedSummary.copy(
                            defaultTitle = ride.title?.trim()?.takeIf { it.isNotEmpty() } ?: cachedSummary.defaultTitle,
                            overdueMaintenanceAlert = overdueAlert ?: cachedSummary.overdueMaintenanceAlert,
                            hasQuarantinedSegments = quarantined > 0 || ride.provenance.integrityFlag == IntegrityFlag.TRIMMED_MOTORIZED,
                            isSocialShareEligible = socialEligible,
                        )
                    } else {
                        buildSummaryModelFromStorage(
                            ride = ride,
                            unlockedHexes = unlockedHexes,
                            packs = packs,
                            overdueAlert = overdueAlert,
                            quarantinedCount = quarantined,
                            socialEligible = socialEligible,
                            autoPauseEnabled = resolvedAutoPause,
                        )
                    }
                    LoadedSummaryContext(ride, zones, summaryModel, quarantined, socialEligible, resolvedAutoPause)
                }
                if (loadGeneration != rideLoadGeneration) return@launch
                result.fold(
                    onSuccess = { ctx ->
                        val ride = ctx.ride
                        val zones = ctx.zones
                        if (ride == null) {
                            updateState {
                                it.copy(
                                    ride = null,
                                    summaryModel = null,
                                    activePrivacyZoneCount = PrivacyZonePolicy.activeZonesForExport(zones).size,
                                    exportPreview = null,
                                    errorMessage = "Ride not found",
                                )
                            }
                            return@fold
                        }
                        activeRideAutoPauseEnabled = ctx.autoPauseEnabled
                        val activeZones = PrivacyZonePolicy.activeZonesForExport(zones)
                        updateState {
                            it.copy(
                                ride = ride,
                                summaryModel = ctx.summaryModel,
                                integrityFlag = ride.provenance.integrityFlag,
                                quarantinedSegmentCount = ctx.quarantinedCount,
                                isSocialShareEligible = ctx.socialEligible,
                                activePrivacyZoneCount = activeZones.size,
                                exportPreview = null,
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to load Ride summary"))
                        }
                    },
                )
            } finally {
                if (loadGeneration == rideLoadGeneration) {
                    updateState { it.copy(isLoading = false) }
                }
            }
        }
    }

    private fun overrideQuarantinedDescent() {
        if (currentState.isLoading) return
        val currentRide = currentState.ride ?: return
        if (!currentState.canOverrideDescent) return
        if (!overrideGate.tryAcquire()) return

        val expectedGeneration = rideLoadGeneration
        val targetRideId = currentRide.id
        invalidateExportPreview()
        viewModelScope.launch {
            try {
                val result = runCancellableCatching {
                    val quarantinedSegments = currentRide.track?.segments?.filter { it.suspectedMotorized }.orEmpty()
                    // INVARIANT: ADR-003 §2.4 requires restoring quarantined segment Hexes into unlockedHexIds when the Rider confirms a fast descent.
                    val restoredHexIds = if (quarantinedSegments.isNotEmpty()) {
                        trackHexResolver.resolveHexIds(quarantinedSegments)
                    } else {
                        emptySet()
                    }
                    val updatedTrack = currentRide.track?.let { track ->
                        track.copy(segments = track.segments.map { it.copy(suspectedMotorized = false) })
                    }
                    // INVARIANT: recompute Ride.distanceMeters across restored TrackSegments so garage & dedup include the overridden descent.
                    val updatedDistanceMeters = if (updatedTrack != null && updatedTrack.allPoints.size >= 2) {
                        GeoMath.trackDistanceMeters(updatedTrack)
                    } else {
                        currentRide.distanceMeters
                    }
                    val mergedHexIds = currentRide.unlockedHexIds + restoredHexIds
                    val updatedRes7Ids = if (res7ParentResolver != null) {
                        currentRide.res7FilterHexIds + restoredHexIds.mapNotNull { hex ->
                            runCatching { res7ParentResolver.invoke(hex) }.getOrNull()
                        }
                    } else {
                        currentRide.res7FilterHexIds
                    }
                    val updatedRide = currentRide.copy(
                        distanceMeters = updatedDistanceMeters,
                        unlockedHexIds = mergedHexIds,
                        res7FilterHexIds = updatedRes7Ids,
                        track = updatedTrack,
                        provenance = currentRide.provenance.copy(
                            integrityFlag = IntegrityFlag.USER_OVERRIDDEN_DESCENT,
                        ),
                    )
                    storagePort.ingestRideWithDeduplication(updatedRide)
                    PostRideSummarySessionCache.remove(targetRideId)
                    val refreshedHexes = storagePort.getLiveUnlockedHexes()
                    val refreshedPacks = storagePort.getAllRegionPacks()
                    val socialEligible = updatedRide.provenance.socialVisibilityEligible &&
                        !updatedRide.provenance.sourceProvider.isHealthKit
                    val refreshedOverdueAlert = if (updatedRide.bikeId != null) {
                        computeBikeMaintenanceAlert(bikeId = updatedRide.bikeId!!, nowMs = updatedRide.endedAtMs)
                    } else {
                        currentState.summaryModel?.overdueMaintenanceAlert
                    }
                    val refreshedSummary = buildSummaryModelFromStorage(
                        ride = updatedRide,
                        unlockedHexes = refreshedHexes,
                        packs = refreshedPacks,
                        overdueAlert = refreshedOverdueAlert,
                        quarantinedCount = 0,
                        socialEligible = socialEligible,
                        autoPauseEnabled = activeRideAutoPauseEnabled,
                    )
                    updatedRide to refreshedSummary
                }
                // WHY: discard UI update if Rider switched to another Ride while saveRide() was suspended.
                if (rideLoadGeneration != expectedGeneration || currentState.ride?.id != targetRideId) return@launch
                result.fold(
                    onSuccess = { (updatedRide, computedSummary) ->
                        val existing = currentState.summaryModel
                        val refreshedSummary = if (existing != null) {
                            computedSummary.copy(
                                defaultTitle = existing.defaultTitle,
                                largestClusterDelta = existing.largestClusterDelta,
                                unlockedAchievements = existing.unlockedAchievements,
                            )
                        } else {
                            computedSummary
                        }
                        updateState {
                            it.copy(
                                ride = updatedRide,
                                summaryModel = refreshedSummary,
                                integrityFlag = updatedRide.provenance.integrityFlag,
                                quarantinedSegmentCount = 0,
                                exportPreview = null,
                                errorMessage = null,
                            )
                        }
                        emitEffect(PostRideSummaryEffect.DescentOverridden)
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to override descent status"))
                        }
                    },
                )
            } finally {
                overrideGate.release()
            }
        }
    }

    private fun prepareExportPreview(seed: Long, forSocialShare: Boolean) {
        if (currentState.isLoading) return
        val ride = currentState.ride
        if (ride == null) {
            updateState { it.copy(errorMessage = "Load a Ride before preparing export") }
            return
        }
        if (forSocialShare && !currentState.isSocialShareEligible) {
            // INVARIANT: Apple 5.1.3 prohibits social export of APPLE_HEALTHKIT Rides.
            updateState { it.copy(exportPreview = null, errorMessage = "HealthKit Rides cannot be shared socially") }
            tryEmitEffect(PostRideSummaryEffect.ShareBlockedHealthKit)
            return
        }
        val track = ride.track
        if (track == null) {
            updateState { it.copy(errorMessage = "Ride has no Track to export") }
            return
        }
        if (exportJob?.isActive == true) return

        val requestId = ++latestExportRequestId
        val targetRideId = ride.id
        exportJob = viewModelScope.launch {
            updateState { it.copy(isPreparingExport = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val latestZones = storagePort.getAllPrivacyZones()
                    val snapshot = exportOrchestrator.buildSnapshot(
                        ride = ride,
                        track = track,
                        privacyZones = latestZones,
                        seed = seed,
                        forSocialShare = forSocialShare,
                    )
                    latestZones to snapshot
                }
                if (requestId != latestExportRequestId || currentState.ride?.id != targetRideId) return@launch
                result.fold(
                    onSuccess = { (latestZones, snapshot) ->
                        updateState {
                            it.copy(
                                activePrivacyZoneCount = PrivacyZonePolicy.activeZonesForExport(latestZones).size,
                                exportPreview = snapshot,
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(
                                exportPreview = null,
                                errorMessage = scrubError(redactor, error, "Failed to apply Privacy Zone clipping"),
                            )
                        }
                    },
                )
            } finally {
                if (requestId == latestExportRequestId) {
                    updateState { it.copy(isPreparingExport = false) }
                }
            }
        }
    }

    private fun invalidateExportPreview() {
        // WHY: bump requestId before cancelling so an in-flight preview from another Ride cannot overwrite current state.
        latestExportRequestId++
        exportJob?.cancel()
        exportJob = null
        updateState { it.copy(isPreparingExport = false, exportPreview = null) }
    }

    private fun confirmExport() {
        if (currentState.isLoading) return
        val preview = currentState.exportPreview
        if (preview == null) {
            updateState { it.copy(errorMessage = "Prepare a Privacy Zone preview before exporting") }
            return
        }
        tryEmitEffect(PostRideSummaryEffect.ExportReady(preview))
    }

    private suspend fun computeBikeMaintenanceAlert(
        bikeId: UuidV7,
        nowMs: Long,
    ): String? {
        val bike = storagePort.getBikeById(bikeId) ?: return null
        val schedules = storagePort.getMaintenanceSchedulesForBike(bikeId)
        if (schedules.isEmpty()) return null
        val hkContext = com.traverse.presentation.garage.SmartGarageHealthKitMileageDeduplicator.loadBikeContext(
            storagePort = storagePort,
            bikeId = bikeId,
        )
        val metaList = smartGaragePort.listScheduleMetaForBike(bikeId)
        val metaById = metaList.associateBy { it.scheduleId }
        val presetMap = metaList.associate { it.scheduleId to it.presetKind }
        return PostRideSummaryModel.findOverdueMaintenanceAlert(
            bikeOdometerMeters = bike.cumulativeDistanceMeters,
            schedules = schedules,
            nowMs = nowMs,
            localHealthKitRides = hkContext.bikeHkRides,
            presetByScheduleId = presetMap,
            supersededMainRides = hkContext.supersededMainRides,
            metaByScheduleId = metaById,
        )
    }

    private suspend fun buildSummaryModelFromStorage(
        ride: Ride,
        unlockedHexes: Set<Hex>,
        packs: List<com.traverse.domain.model.RegionPack>,
        overdueAlert: String?,
        quarantinedCount: Int,
        socialEligible: Boolean,
        autoPauseEnabled: Boolean = true,
    ): PostRideSummaryModel {
        val activePack = packs.firstOrNull { it.isDownloaded && it.isHomePack }
            ?: packs.firstOrNull { it.isDownloaded }
            ?: packs.firstOrNull()
        val unlockedById = unlockedHexes.associateBy { it.id }

        // Count strictly hexes whose earliest witness timestamp belongs to this ride (firstUnlockedAtMs >= ride.startedAtMs).
        val newHexCount = ride.unlockedHexIds.count { hexId ->
            val hex = unlockedById[hexId]
            hex != null && hex.firstUnlockedAtMs >= ride.startedAtMs
        }
        val shareableAfterIds = TerritoryMilestoneEvaluator.filterShareableHexes(unlockedHexes)
            .mapTo(LinkedHashSet()) { it.id }
        val newlyUnlockedShareableIds = if (socialEligible) {
            ride.unlockedHexIds.filterTo(LinkedHashSet()) { hexId ->
                val hex = unlockedById[hexId]
                hex != null && hex.isSocialAndBackupEligible && hex.firstUnlockedAtMs >= ride.startedAtMs
            }
        } else {
            emptySet()
        }
        val shareableBeforeIds = shareableAfterIds - newlyUnlockedShareableIds

        var pctBefore = 0.0
        var pctAfter = 0.0
        if (activePack != null && activePack.totalRideableHexCount > 0L) {
            val totalRideable = activePack.totalRideableHexCount.toDouble()
            // INVARIANT: intersect with activePack via regionPackHexIndex so hexes from other regions never inflate activePack %.
            val beforeCount = regionPackHexIndex.countUnlockedHexesInPack(activePack.packId, shareableBeforeIds)
                ?: shareableBeforeIds.size
            val afterCount = regionPackHexIndex.countUnlockedHexesInPack(activePack.packId, shareableAfterIds)
                ?: shareableAfterIds.size
            pctBefore = ((beforeCount.toDouble() / totalRideable) * 100.0).coerceIn(0.0, 100.0)
            pctAfter = ((afterCount.toDouble() / totalRideable) * 100.0).coerceIn(0.0, 100.0)
        }
        val segments = ride.track?.segments.orEmpty()
        val activeDurationMs = PostRideSummaryModel.computeActiveDurationMs(
            segments = segments,
            fallbackDurationMs = ride.durationMs,
            autoPauseEnabled = autoPauseEnabled,
        )
        val elevGain = PostRideSummaryModel.computeElevationGainMeters(segments, elevationResolver)
        return PostRideSummaryModel(
            rideId = ride.id,
            defaultTitle = ride.title?.trim()?.takeIf { it.isNotEmpty() }
                ?: PostRideSummaryModel.defaultTitleForTimestamp(ride.startedAtMs),
            newHexesCount = newHexCount,
            cityPercentBefore = pctBefore,
            cityPercentAfter = pctAfter,
            largestClusterDelta = 0,
            distanceMeters = ride.distanceMeters,
            activeDurationMs = activeDurationMs,
            averageSpeedKmh = PostRideSummaryModel.computeAverageSpeedKmh(ride.distanceMeters, activeDurationMs),
            elevationGainMeters = elevGain,
            unlockedAchievements = emptyList(),
            overdueMaintenanceAlert = overdueAlert,
            hasQuarantinedSegments = quarantinedCount > 0 || ride.provenance.integrityFlag == IntegrityFlag.TRIMMED_MOTORIZED,
            selectedBikeId = ride.bikeId,
            isSocialShareEligible = socialEligible,
        )
    }

    private data class LoadedSummaryContext(
        val ride: Ride?,
        val zones: List<com.traverse.domain.model.PrivacyZone>,
        val summaryModel: PostRideSummaryModel?,
        val quarantinedCount: Int,
        val socialEligible: Boolean,
        val autoPauseEnabled: Boolean,
    )
}

internal object PostRideSummarySessionCache {
    internal data class Entry(
        val summary: PostRideSummaryModel,
        val autoPauseEnabled: Boolean,
    )

    private const val MAX_ENTRIES: Int = 8
    private val mutex = Mutex()
    private val entries = LinkedHashMap<UuidV7, Entry>()

    suspend fun put(rideId: UuidV7, summary: PostRideSummaryModel, autoPauseEnabled: Boolean) {
        mutex.withLock {
            entries.remove(rideId)
            entries[rideId] = Entry(summary = summary, autoPauseEnabled = autoPauseEnabled)
            while (entries.size > MAX_ENTRIES) {
                val eldest = entries.keys.firstOrNull() ?: break
                entries.remove(eldest)
            }
        }
    }

    suspend fun get(rideId: UuidV7): Entry? = mutex.withLock {
        val entry = entries.remove(rideId) ?: return@withLock null
        entries[rideId] = entry
        entry
    }

    suspend fun updateTitle(rideId: UuidV7, title: String) {
        mutex.withLock {
            val existing = entries[rideId] ?: return@withLock
            entries[rideId] = existing.copy(summary = existing.summary.copy(defaultTitle = title))
        }
    }

    suspend fun remove(rideId: UuidV7) {
        mutex.withLock {
            entries.remove(rideId)
        }
    }
}
