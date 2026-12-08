package com.traverse.presentation.summary

import androidx.lifecycle.viewModelScope
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.Ride
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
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

public data class PostRideSummaryUiState(
    val isLoading: Boolean = false,
    val isPreparingExport: Boolean = false,
    val ride: Ride? = null,
    val integrityFlag: IntegrityFlag = IntegrityFlag.CLEAN,
    val quarantinedSegmentCount: Int = 0,
    val isSocialShareEligible: Boolean = false,
    val activePrivacyZoneCount: Int = 0,
    val exportPreview: UnifiedExportSnapshot? = null,
    val errorMessage: String? = null,
) {
    public val canOverrideDescent: Boolean
        get() = ride != null && (integrityFlag == IntegrityFlag.TRIMMED_MOTORIZED || quarantinedSegmentCount > 0)
}

public sealed interface PostRideSummaryIntent {
    public data class LoadRide(val rideId: UuidV7) : PostRideSummaryIntent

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
) : StateViewModel<PostRideSummaryUiState, PostRideSummaryEffect>(
    initialState = PostRideSummaryUiState(),
    scope = scope,
) {
    private val exportOrchestrator = UnifiedExportSnapshotOrchestrator(circleClipper)
    private val overrideGate = InFlightGate()
    private var loadJob: Job? = null
    private var exportJob: Job? = null
    private var rideLoadGeneration: Long = 0L
    private var latestExportRequestId: Long = 0L

    public fun onIntent(intent: PostRideSummaryIntent) {
        when (intent) {
            is PostRideSummaryIntent.LoadRide -> loadRide(intent.rideId)
            PostRideSummaryIntent.OverrideQuarantinedDescent -> overrideQuarantinedDescent()
            is PostRideSummaryIntent.PrepareExportPreview -> prepareExportPreview(intent.seed, intent.forSocialShare)
            PostRideSummaryIntent.ConfirmExport -> confirmExport()
            PostRideSummaryIntent.ClearExportPreview -> invalidateExportPreview()
            PostRideSummaryIntent.DismissError -> updateState { it.copy(errorMessage = null) }
        }
    }

    private fun loadRide(rideId: UuidV7) {
        val loadGeneration = ++rideLoadGeneration
        invalidateExportPreview()
        loadJob?.cancel()
        // WHY: clear prior Ride synchronously before launching so PrepareExportPreview/ConfirmExport cannot operate on a stale Ride while switching.
        updateState {
            it.copy(
                isLoading = true,
                ride = null,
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
                    ride to zones
                }
                if (loadGeneration != rideLoadGeneration) return@launch
                result.fold(
                    onSuccess = { (ride, zones) ->
                        if (ride == null) {
                            updateState {
                                it.copy(
                                    ride = null,
                                    activePrivacyZoneCount = PrivacyZonePolicy.activeZonesForExport(zones).size,
                                    exportPreview = null,
                                    errorMessage = "Ride not found",
                                )
                            }
                            return@fold
                        }
                        val activeZones = PrivacyZonePolicy.activeZonesForExport(zones)
                        val quarantined = ride.track?.segments?.count { it.suspectedMotorized } ?: 0
                        val socialEligible = ride.provenance.socialVisibilityEligible &&
                            !ride.provenance.sourceProvider.isHealthKit
                        updateState {
                            it.copy(
                                ride = ride,
                                integrityFlag = ride.provenance.integrityFlag,
                                quarantinedSegmentCount = quarantined,
                                isSocialShareEligible = socialEligible,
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
                    updatedRide
                }
                // WHY: discard UI update if Rider switched to another Ride while saveRide() was suspended.
                if (rideLoadGeneration != expectedGeneration || currentState.ride?.id != targetRideId) return@launch
                result.fold(
                    onSuccess = { updatedRide ->
                        updateState {
                            it.copy(
                                ride = updatedRide,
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
}
