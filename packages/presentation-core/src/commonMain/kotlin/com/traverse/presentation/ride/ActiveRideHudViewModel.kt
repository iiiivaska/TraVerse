package com.traverse.presentation.ride

import androidx.lifecycle.viewModelScope
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.RemoteEntitlementSnapshot
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RecordingPort
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import com.traverse.presentation.core.GeoMath
import com.traverse.presentation.core.InFlightGate
import com.traverse.presentation.core.StateViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

public enum class RideRecordingPhase {
    IDLE,
    RECORDING,
    PAUSED,
    FINALIZING,
    SUMMARY,
}

public data class ActiveRideHudUiState(
    val phase: RideRecordingPhase = RideRecordingPhase.IDLE,
    val activeRideId: UuidV7? = null,
    val riderId: UuidV7? = null,
    val selectedBikeId: UuidV7? = null,
    val activeQuestId: UuidV7? = null,
    val rideTitle: String? = null,
    val startedAtMs: Long? = null,
    val elapsedActiveMs: Long = 0L,
    val distanceMeters: Double = 0.0,
    val currentSpeedMps: Double = 0.0,
    val confirmedFixCount: Int = 0,
    val newHexCount: Int = 0,
    val sessionHexIds: Set<HexId> = emptySet(),
    val gapRecoveryCount: Int = 0,
    val accessState: AccessState = AccessState.FREE,
    val isMidRideEntitlementProtected: Boolean = false,
    val completedRide: Ride? = null,
    val errorMessage: String? = null,
) {
    public val isRideActive: Boolean
        get() = phase == RideRecordingPhase.RECORDING ||
            phase == RideRecordingPhase.PAUSED ||
            phase == RideRecordingPhase.FINALIZING
}

public sealed interface ActiveRideHudIntent {
    public data class StartRide(
        val riderId: UuidV7,
        val bikeId: UuidV7? = null,
        val questId: UuidV7? = null,
        val title: String? = null,
    ) : ActiveRideHudIntent

    public data class RecordFix(
        val point: TrackPoint,
        val discoveredHexId: HexId? = null,
        val startH3Res8: HexId? = null,
    ) : ActiveRideHudIntent

    public data object PauseRide : ActiveRideHudIntent

    public data object ResumeRide : ActiveRideHudIntent

    public data object MarkSystemInterruption : ActiveRideHudIntent

    public data object FinishRide : ActiveRideHudIntent

    public data object DiscardEmptyRide : ActiveRideHudIntent

    public data class EvaluateEntitlement(val remote: RemoteEntitlementSnapshot?) : ActiveRideHudIntent

    public data object ResetToIdle : ActiveRideHudIntent

    public data object DismissError : ActiveRideHudIntent
}

public sealed interface ActiveRideHudEffect {
    public data class RideStarted(val rideId: UuidV7) : ActiveRideHudEffect

    public data class RideFinalized(val ride: Ride) : ActiveRideHudEffect

    public data class EmptyRideDiscarded(val rideId: UuidV7) : ActiveRideHudEffect

    public data class WalAppendRejected(val timestampMs: Long) : ActiveRideHudEffect

    public data object MidRideDowngradeDeferred : ActiveRideHudEffect

    public data class PostRideDowngradeApplied(val showOfflineRecheckBanner: Boolean) : ActiveRideHudEffect
}

public fun interface StartCellResolverPort {
    public suspend fun resolveStartH3Res8(firstPoint: TrackPoint): HexId?
}

public class ActiveRideHudViewModel(
    private val recordingPort: RecordingPort,
    private val storagePort: StoragePort,
    private val entitlementEngine: EntitlementEngine,
    private val clock: Clock,
    private val idGenerator: UuidV7Generator,
    private val redactor: RedactorPort,
    scope: CoroutineScope,
    private val startCellResolver: StartCellResolverPort = StartCellResolverPort { null },
) : StateViewModel<ActiveRideHudUiState, ActiveRideHudEffect>(
    initialState = ActiveRideHudUiState(),
    scope = scope,
) {
    private val transitionGate = InFlightGate()
    private val fixMutex = Mutex()
    private var entitlementJob: Job? = null
    private var entitlementGeneration: Long = 0L
    private var baselineUnlockedHexIds: Set<HexId> = emptySet()
    private var firstConfirmedPoint: TrackPoint? = null
    private var lastConfirmedPoint: TrackPoint? = null
    private var capturedStartH3Res8: HexId? = null
    private var startRequested: Boolean = false
    private var finalizeRequested: Boolean = false
    private var dispatchSegmentEpoch: Long = 0L
    private var lastConfirmedSegmentEpoch: Long? = null
    private val gapBoundaryTimestampsMs: MutableList<Long> = mutableListOf()
    private val hexByConfirmedPoint: MutableMap<TrackPoint, HexId> = linkedMapOf()

    public fun onIntent(intent: ActiveRideHudIntent) {
        when (intent) {
            is ActiveRideHudIntent.StartRide -> startRide(intent)
            is ActiveRideHudIntent.RecordFix -> recordFix(intent)
            ActiveRideHudIntent.PauseRide -> pauseRide()
            ActiveRideHudIntent.ResumeRide -> resumeRide()
            ActiveRideHudIntent.MarkSystemInterruption -> markSystemInterruption()
            ActiveRideHudIntent.FinishRide -> finishRide()
            ActiveRideHudIntent.DiscardEmptyRide -> discardEmptyRide()
            is ActiveRideHudIntent.EvaluateEntitlement -> evaluateEntitlement(intent.remote)
            ActiveRideHudIntent.ResetToIdle -> resetToIdle()
            ActiveRideHudIntent.DismissError -> updateState { it.copy(errorMessage = null) }
        }
    }

    private fun startRide(intent: ActiveRideHudIntent.StartRide) {
        if (currentState.phase != RideRecordingPhase.IDLE && currentState.phase != RideRecordingPhase.SUMMARY) {
            return
        }
        if (!transitionGate.tryAcquire()) return

        startRequested = true
        viewModelScope.launch {
            try {
                fixMutex.withLock {
                    val result = runCancellableCatching {
                        val rideId = idGenerator.next()
                        val startedAtMs = clock.nowEpochMs().coerceAtLeast(0L)
                        val started = recordingPort.startRide(rideId)
                        if (!started) {
                            error("Recording WAL failed to start")
                        }
                        val baseline = storagePort.getLiveUnlockedHexes().mapTo(LinkedHashSet()) { it.id }
                        val persistedEntitlement = storagePort.getEntitlementState()
                        val eval = entitlementEngine.reconcile(
                            persisted = persistedEntitlement,
                            remote = null,
                            isRideActive = true,
                        )
                        Triple(rideId to startedAtMs, baseline, eval)
                    }
                    result.fold(
                        onSuccess = { (idAndStart, baseline, eval) ->
                            val (rideId, startedAtMs) = idAndStart
                            invalidateInFlightEntitlement()
                            baselineUnlockedHexIds = baseline
                            firstConfirmedPoint = null
                            lastConfirmedPoint = null
                            capturedStartH3Res8 = null
                            finalizeRequested = false
                            dispatchSegmentEpoch = 0L
                            lastConfirmedSegmentEpoch = null
                            gapBoundaryTimestampsMs.clear()
                            hexByConfirmedPoint.clear()
                            updateState {
                                ActiveRideHudUiState(
                                    phase = RideRecordingPhase.RECORDING,
                                    activeRideId = rideId,
                                    riderId = intent.riderId,
                                    selectedBikeId = intent.bikeId,
                                    activeQuestId = intent.questId,
                                    rideTitle = intent.title,
                                    startedAtMs = startedAtMs,
                                    accessState = eval.accessState,
                                    isMidRideEntitlementProtected = eval.activeRideDowngradeDeferred,
                                )
                            }
                            // INVARIANT: never suspend on UI effect delivery while holding fixMutex (background GPS recording has no active UI collector).
                            tryEmitEffect(ActiveRideHudEffect.RideStarted(rideId))
                        },
                        onFailure = { error ->
                            updateState {
                                it.copy(errorMessage = scrubError(redactor, error, "Failed to start Ride"))
                            }
                        },
                    )
                }
            } finally {
                startRequested = false
                transitionGate.release()
            }
        }
    }

    private fun recordFix(intent: ActiveRideHudIntent.RecordFix) {
        if (finalizeRequested) return
        if (currentState.phase != RideRecordingPhase.RECORDING && !startRequested) return

        // INVARIANT: bind fix to its dispatch segment epoch so Pause/Resume during an in-flight WAL append cannot shift the gap boundary (ADR-003 §2.3).
        val fixSegmentEpoch = dispatchSegmentEpoch
        viewModelScope.launch {
            fixMutex.withLock {
                val state = currentState
                val rideId = state.activeRideId ?: return@withLock
                if (state.phase != RideRecordingPhase.RECORDING && state.phase != RideRecordingPhase.PAUSED) {
                    return@withLock
                }

                val result = runCancellableCatching {
                    recordingPort.appendFix(rideId, intent.point)
                }
                result.fold(
                    onSuccess = { confirmed ->
                        if (!confirmed) {
                            updateState { it.copy(errorMessage = "GPS fix could not be persisted to WAL") }
                            tryEmitEffect(ActiveRideHudEffect.WalAppendRejected(intent.point.timestampMs))
                            return@fold
                        }
                        val previous = lastConfirmedPoint
                        val previousEpoch = lastConfirmedSegmentEpoch
                        val crossedGap = previous != null && previousEpoch != null && fixSegmentEpoch != previousEpoch
                        val isContinuous = previous != null && !crossedGap
                        if (crossedGap) {
                            gapBoundaryTimestampsMs += intent.point.timestampMs
                        }
                        val deltaMeters = if (isContinuous) {
                            GeoMath.haversineMeters(previous!!, intent.point)
                        } else {
                            0.0
                        }
                        val deltaMs = if (isContinuous) {
                            (intent.point.timestampMs - previous!!.timestampMs).coerceAtLeast(0L)
                        } else {
                            0L
                        }
                        val speedMps = intent.point.speedMps ?: if (deltaMs > 0L) {
                            deltaMeters / (deltaMs / 1_000.0)
                        } else {
                            0.0
                        }

                        if (firstConfirmedPoint == null) {
                            firstConfirmedPoint = intent.point
                        }
                        lastConfirmedPoint = intent.point
                        lastConfirmedSegmentEpoch = fixSegmentEpoch
                        if (capturedStartH3Res8 == null && intent.startH3Res8 != null) {
                            capturedStartH3Res8 = intent.startH3Res8
                        }
                        if (intent.discoveredHexId != null) {
                            hexByConfirmedPoint[intent.point] = intent.discoveredHexId
                        }

                        updateState { current ->
                            val updatedHexes = if (intent.discoveredHexId != null) {
                                current.sessionHexIds + intent.discoveredHexId
                            } else {
                                current.sessionHexIds
                            }
                            val newlyUnlocked = updatedHexes.count { it !in baselineUnlockedHexIds }
                            current.copy(
                                distanceMeters = current.distanceMeters + deltaMeters,
                                elapsedActiveMs = current.elapsedActiveMs + deltaMs,
                                currentSpeedMps = if (current.phase == RideRecordingPhase.RECORDING) speedMps else 0.0,
                                confirmedFixCount = current.confirmedFixCount + 1,
                                sessionHexIds = updatedHexes,
                                newHexCount = newlyUnlocked,
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to record GPS fix"))
                        }
                    },
                )
            }
        }
    }

    private fun pauseRide() {
        if (currentState.phase != RideRecordingPhase.RECORDING) return
        // INVARIANT: advance segment epoch so post-resume fixes split into a new TrackSegment without straight-line distance (ADR-003 §2.3).
        dispatchSegmentEpoch++
        updateState { it.copy(phase = RideRecordingPhase.PAUSED, currentSpeedMps = 0.0) }
    }

    private fun resumeRide() {
        if (currentState.phase != RideRecordingPhase.PAUSED) return
        updateState { it.copy(phase = RideRecordingPhase.RECORDING, errorMessage = null) }
    }

    private fun markSystemInterruption() {
        if (currentState.phase != RideRecordingPhase.RECORDING && currentState.phase != RideRecordingPhase.PAUSED) {
            return
        }
        // INVARIANT: advance segment epoch and preserve confirmed WAL fixes as a clean gap rather than discarding the active Track (ADR-003 §2.3).
        dispatchSegmentEpoch++
        updateState {
            it.copy(
                phase = RideRecordingPhase.PAUSED,
                currentSpeedMps = 0.0,
                gapRecoveryCount = it.gapRecoveryCount + 1,
            )
        }
    }

    private fun finishRide() {
        val currentPhase = currentState.phase
        if (currentPhase != RideRecordingPhase.RECORDING && currentPhase != RideRecordingPhase.PAUSED) {
            return
        }
        if (!transitionGate.tryAcquire()) return

        // WHY: defer FINALIZING phase transition until fixMutex is acquired so already-queued RecordFix coroutines flush first.
        finalizeRequested = true
        viewModelScope.launch {
            var finalized = false
            try {
                fixMutex.withLock {
                    updateState {
                        it.copy(phase = RideRecordingPhase.FINALIZING, currentSpeedMps = 0.0, errorMessage = null)
                    }
                    val snapshot = currentState
                    val rideId = snapshot.activeRideId ?: return@withLock
                    val riderId = snapshot.riderId ?: return@withLock
                    val startedAtMs = snapshot.startedAtMs ?: clock.nowEpochMs().coerceAtLeast(0L)

                    val result = runCancellableCatching {
                        val rawTrack = recordingPort.finalizeRide(rideId)
                        // INVARIANT: null Track with confirmed WAL fixes is a finalization error — keep PAUSED for recovery (ADR-003 §2.3).
                        if (snapshot.confirmedFixCount > 0 && rawTrack == null) {
                            error("Recording WAL finalization returned no Track")
                        }
                        // WHY: 0 confirmed fixes OR a non-null empty Track (all fixes filtered by anti-cheat) exits cleanly to IDLE without trapping the Rider in PAUSED.
                        if (snapshot.confirmedFixCount == 0 || rawTrack == null || rawTrack.allPoints.isEmpty()) {
                            invalidateInFlightEntitlement()
                            val persistedEntitlement = storagePort.getEntitlementState()
                            val postRideEval = if (
                                persistedEntitlement.deferredDowngradePending ||
                                persistedEntitlement.planType.isRecurringOrTrial
                            ) {
                                val eval = entitlementEngine.reconcile(
                                    persisted = persistedEntitlement,
                                    remote = null,
                                    isRideActive = false,
                                )
                                storagePort.saveEntitlementState(eval.updatedState)
                                eval
                            } else {
                                null
                            }
                            return@runCancellableCatching FinalizeOutcome.DiscardedEmpty(rideId, postRideEval)
                        }
                        val track = splitTrackAtGapBoundaries(rawTrack, gapBoundaryTimestampsMs)
                        val endedAtMs = maxOf(startedAtMs, clock.nowEpochMs().coerceAtLeast(0L))
                        // INVARIANT: startH3Res8 must be a genuine H3 Res 8 cell for MultiSourceDeduplicator — never a Res 10 hex or placeholder.
                        val startCell = capturedStartH3Res8
                            ?: firstConfirmedPoint?.let { startCellResolver.resolveStartH3Res8(it) }
                            ?: error("Missing H3 Res 8 start cell for Ride")
                        val hasMotorizedSegments = track.segments.any { it.suspectedMotorized }
                        val integrityFlag = if (hasMotorizedSegments) {
                            IntegrityFlag.TRIMMED_MOTORIZED
                        } else {
                            IntegrityFlag.CLEAN
                        }
                        // INVARIANT: ADR-003 §2.4 prohibits revealing Hexes from suspected_motorized segments or anti-cheat dropped GPS points.
                        val eligibleHexIds = track.segments
                            .asSequence()
                            .filterNot { it.suspectedMotorized }
                            .flatMap { it.points.asSequence() }
                            .mapNotNull { hexByConfirmedPoint[it] }
                            .toCollection(LinkedHashSet())
                        // INVARIANT: compute persisted Ride distance strictly within final non-motorized TrackSegments so GPS-jump splits never add straight-line distance (ADR-003 §2.3 & §2.4).
                        val finalDistanceMeters = GeoMath.trackDistanceMeters(track)
                        val ride = Ride(
                            id = rideId,
                            riderId = riderId,
                            bikeId = snapshot.selectedBikeId,
                            questId = snapshot.activeQuestId,
                            title = snapshot.rideTitle,
                            startedAtMs = startedAtMs,
                            endedAtMs = endedAtMs,
                            distanceMeters = finalDistanceMeters,
                            startH3Res8 = startCell,
                            unlockedHexIds = eligibleHexIds,
                            track = track,
                            provenance = RideProvenance(
                                sourceProvider = SourceProvider.NATIVE_GPS,
                                integrityFlag = integrityFlag,
                            ),
                        )
                        // INVARIANT: ingestRideWithDeduplication atomically and idempotently updates Bike.cumulativeDistanceMeters alongside persisting the Ride.
                        storagePort.ingestRideWithDeduplication(ride)

                        invalidateInFlightEntitlement()
                        val persistedEntitlement = storagePort.getEntitlementState()
                        val postRideEval = if (
                            persistedEntitlement.deferredDowngradePending ||
                            persistedEntitlement.planType.isRecurringOrTrial
                        ) {
                            // INVARIANT: finalize ADR-004 deferred mid-ride downgrade only after Ride persists cleanly.
                            val eval = entitlementEngine.reconcile(
                                persisted = persistedEntitlement,
                                remote = null,
                                isRideActive = false,
                            )
                            storagePort.saveEntitlementState(eval.updatedState)
                            eval
                        } else {
                            null
                        }
                        FinalizeOutcome.Persisted(ride, postRideEval)
                    }
                    result.fold(
                        onSuccess = { outcome ->
                            finalized = true
                            when (outcome) {
                                is FinalizeOutcome.DiscardedEmpty -> {
                                    val postRideEval = outcome.postRideEval
                                    val downgradedAfterRide = postRideEval != null && !postRideEval.accessState.hasProAccess
                                    clearSessionTracking()
                                    updateState { current ->
                                        ActiveRideHudUiState(
                                            accessState = postRideEval?.accessState ?: current.accessState,
                                        )
                                    }
                                    if (downgradedAfterRide) {
                                        tryEmitEffect(
                                            ActiveRideHudEffect.PostRideDowngradeApplied(
                                                showOfflineRecheckBanner = postRideEval!!.showOfflineRecheckBanner,
                                            ),
                                        )
                                    }
                                    tryEmitEffect(ActiveRideHudEffect.EmptyRideDiscarded(outcome.rideId))
                                }

                                is FinalizeOutcome.Persisted -> {
                                    val ride = outcome.ride
                                    val postRideEval = outcome.postRideEval
                                    val downgradedAfterRide = postRideEval != null && !postRideEval.accessState.hasProAccess
                                    updateState { current ->
                                        current.copy(
                                            phase = RideRecordingPhase.SUMMARY,
                                            distanceMeters = ride.distanceMeters,
                                            completedRide = ride,
                                            accessState = postRideEval?.accessState ?: current.accessState,
                                            isMidRideEntitlementProtected = false,
                                            errorMessage = null,
                                        )
                                    }
                                    if (downgradedAfterRide) {
                                        tryEmitEffect(
                                            ActiveRideHudEffect.PostRideDowngradeApplied(
                                                showOfflineRecheckBanner = postRideEval!!.showOfflineRecheckBanner,
                                            ),
                                        )
                                    }
                                    tryEmitEffect(ActiveRideHudEffect.RideFinalized(ride))
                                }
                            }
                        },
                        onFailure = { error ->
                            // INVARIANT: keep active Ride paused on finalization error and advance segment epoch so post-resume fixes split cleanly without bridging movement during pause (ADR-003 §2.3).
                            dispatchSegmentEpoch++
                            updateState {
                                it.copy(
                                    phase = RideRecordingPhase.PAUSED,
                                    errorMessage = scrubError(redactor, error, "Failed to finalize Ride"),
                                )
                            }
                        },
                    )
                }
            } finally {
                finalizeRequested = false
                if (!finalized && currentState.phase == RideRecordingPhase.FINALIZING) {
                    dispatchSegmentEpoch++
                    updateState { it.copy(phase = RideRecordingPhase.PAUSED) }
                }
                transitionGate.release()
            }
        }
    }

    private fun splitTrackAtGapBoundaries(track: Track, boundaryTimestampsMs: List<Long>): Track {
        if (boundaryTimestampsMs.isEmpty() || track.segments.isEmpty()) return track

        // INVARIANT: match gap boundaries by timestamp >= boundary rather than exact TrackPoint equality so anti-cheat dropping the first post-resume fix never merges segments across a gap (ADR-003 §2.3).
        val sortedBoundaries = boundaryTimestampsMs.sorted()
        val resultSegments = mutableListOf<TrackSegment>()
        var nextBreakIdx = 0
        var nextSegmentIndex = 0

        for (segment in track.segments) {
            if (segment.points.isEmpty()) {
                resultSegments += segment.copy(index = nextSegmentIndex++)
                continue
            }
            var currentPoints = mutableListOf<TrackPoint>()
            for (point in segment.points) {
                var crossedBoundary = false
                while (nextBreakIdx < sortedBoundaries.size && point.timestampMs >= sortedBoundaries[nextBreakIdx]) {
                    nextBreakIdx++
                    crossedBoundary = true
                }
                if (crossedBoundary && currentPoints.isNotEmpty()) {
                    resultSegments += TrackSegment(
                        index = nextSegmentIndex++,
                        points = currentPoints,
                        suspectedMotorized = segment.suspectedMotorized,
                    )
                    currentPoints = mutableListOf()
                }
                currentPoints += point
            }
            if (currentPoints.isNotEmpty()) {
                resultSegments += TrackSegment(
                    index = nextSegmentIndex++,
                    points = currentPoints,
                    suspectedMotorized = segment.suspectedMotorized,
                )
            }
        }
        return track.copy(segments = resultSegments)
    }

    private fun evaluateEntitlement(remote: RemoteEntitlementSnapshot?) {
        entitlementJob?.cancel()
        val generation = ++entitlementGeneration
        entitlementJob = viewModelScope.launch {
            val result = runCancellableCatching {
                val persisted = storagePort.getEntitlementState()
                val eval = entitlementEngine.reconcile(
                    persisted = persisted,
                    remote = remote,
                    isRideActive = currentState.isRideActive,
                )
                if (generation != entitlementGeneration) return@runCancellableCatching null
                storagePort.saveEntitlementState(eval.updatedState)
                eval
            }
            if (generation != entitlementGeneration) return@launch
            result.fold(
                onSuccess = { eval ->
                    if (eval == null) return@fold
                    // INVARIANT: ADR-004 mid-ride protection never interrupts or stops an active Ride.
                    updateState { current ->
                        current.copy(
                            accessState = eval.accessState,
                            isMidRideEntitlementProtected = eval.activeRideDowngradeDeferred,
                        )
                    }
                    if (eval.activeRideDowngradeDeferred) {
                        tryEmitEffect(ActiveRideHudEffect.MidRideDowngradeDeferred)
                    }
                },
                onFailure = { error ->
                    updateState {
                        it.copy(errorMessage = scrubError(redactor, error, "Failed to evaluate entitlement"))
                    }
                },
            )
        }
    }

    private fun invalidateInFlightEntitlement() {
        entitlementGeneration++
        entitlementJob?.cancel()
        entitlementJob = null
    }

    private fun discardEmptyRide() {
        if (currentState.confirmedFixCount > 0) return
        finishRide()
    }

    private fun resetToIdle() {
        if (currentState.phase != RideRecordingPhase.SUMMARY && currentState.phase != RideRecordingPhase.IDLE) {
            return
        }
        clearSessionTracking()
        updateState { current ->
            ActiveRideHudUiState(accessState = current.accessState)
        }
    }

    private fun clearSessionTracking() {
        baselineUnlockedHexIds = emptySet()
        firstConfirmedPoint = null
        lastConfirmedPoint = null
        capturedStartH3Res8 = null
        startRequested = false
        finalizeRequested = false
        dispatchSegmentEpoch = 0L
        lastConfirmedSegmentEpoch = null
        gapBoundaryTimestampsMs.clear()
        hexByConfirmedPoint.clear()
    }

    private sealed interface FinalizeOutcome {
        data class DiscardedEmpty(
            val rideId: UuidV7,
            val postRideEval: com.traverse.domain.entitlements.EntitlementEvaluation?,
        ) : FinalizeOutcome

        data class Persisted(
            val ride: Ride,
            val postRideEval: com.traverse.domain.entitlements.EntitlementEvaluation?,
        ) : FinalizeOutcome
    }
}
