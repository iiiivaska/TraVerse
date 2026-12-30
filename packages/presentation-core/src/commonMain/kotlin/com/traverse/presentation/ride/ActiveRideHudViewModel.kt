package com.traverse.presentation.ride

import androidx.lifecycle.viewModelScope
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.RemoteEntitlementSnapshot
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.Route
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.navigation.AutoPauseState
import com.traverse.domain.navigation.OffRouteAutoRerouteEngine
import com.traverse.domain.navigation.OffRouteDecision
import com.traverse.domain.navigation.RideAutoPauseDetector
import com.traverse.domain.navigation.RideVoiceCueEngine
import com.traverse.domain.navigation.RideVoiceUtterance
import com.traverse.domain.navigation.RouteManeuver as NavRouteManeuver
import com.traverse.domain.navigation.RouteManeuverExtractor
import com.traverse.domain.navigation.UpcomingManeuver
import com.traverse.domain.navigation.VoiceLocale
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RecordingPort
import com.traverse.domain.ports.RecordingSessionStatusPort
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.domain.territory.HexNeighborResolver
import com.traverse.domain.territory.RegionPackExplorationProgress
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
import com.traverse.presentation.atlas.RegionPackHexIndexPort
import com.traverse.presentation.core.GeoMath
import com.traverse.presentation.core.StateViewModel
import com.traverse.presentation.garage.resolveDefaultSmartGaragePort
import com.traverse.presentation.summary.PostRideSummaryModel
import com.traverse.presentation.summary.PostRideSummarySessionCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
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
    val activeRoute: Route? = null,
    val isOffRoute: Boolean = false,
    val isRerouting: Boolean = false,
    val rerouteCount: Int = 0,
    val nextManeuver: UpcomingManeuver? = null,
    val nextManeuverStreetName: String? = null,
    val nextManeuverRoundaboutExit: Int = 0,
    val thenManeuver: UpcomingManeuver? = null,
    val lockScreenSafeManeuverText: String? = null,
    val remainingRouteMeters: Double? = null,
    val autoPauseEnabled: Boolean = true,
    val isAutoPaused: Boolean = false,
    val gpsListeningRequired: Boolean = false,
    val liveSessionCoordinates: List<GeoCoordinate> = emptyList(),
    val liveSessionHexIds: Set<Long> = emptySet(),
    val averageSpeedKmh: Double = 0.0,
    val elevationGainMeters: Double = 0.0,
    val postRideSummary: PostRideSummaryModel? = null,
    val isSavePending: Boolean = false,
) {
    public val isRideActive: Boolean
        get() = phase == RideRecordingPhase.RECORDING ||
            phase == RideRecordingPhase.PAUSED ||
            phase == RideRecordingPhase.FINALIZING

    // INVARIANT: ADR-006 §5.2 — never leak street names, live coordinates, or H3 cells in logs/breadcrumbs.
    override fun toString(): String =
        "ActiveRideHudUiState(phase=$phase, fixes=$confirmedFixCount, newHexes=$newHexCount, isOffRoute=$isOffRoute, isRerouting=$isRerouting, isAutoPaused=$isAutoPaused)"
}

public sealed interface ActiveRideHudIntent {
    public data class StartRide(
        val riderId: UuidV7,
        val bikeId: UuidV7? = null,
        val questId: UuidV7? = null,
        val title: String? = null,
        val navigationRoute: Route? = null,
        val navigationWaypoints: List<GeoCoordinate> = emptyList(),
        val bikeProfile: BikeValhallaProfile = BikeValhallaProfile.CITY,
        val routingPreferences: RoutingPreferences = RoutingPreferences.DEFAULT,
    ) : ActiveRideHudIntent

    public data class AttachNavigationRoute(
        val route: Route,
        val waypoints: List<GeoCoordinate> = emptyList(),
        val bikeProfile: BikeValhallaProfile = BikeValhallaProfile.CITY,
        val routingPreferences: RoutingPreferences = RoutingPreferences.DEFAULT,
    ) : ActiveRideHudIntent

    public data object ClearNavigationRoute : ActiveRideHudIntent

    public data class SetAutoPauseEnabled(val enabled: Boolean) : ActiveRideHudIntent

    public data class UpdateRideTitle(
        val rideId: UuidV7,
        val title: String,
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

    public data class VoiceCue(val utterance: RideVoiceUtterance) : ActiveRideHudEffect {
        // INVARIANT: ADR-006 §5.2 — voice utterance may include street names; redact in toString().
        override fun toString(): String = "ActiveRideHudEffect.VoiceCue(<redacted>)"
    }

    public data class RouteRecalculated(val route: Route) : ActiveRideHudEffect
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
    private val routingEngine: RoutingEnginePort? = null,
    private val voiceLocale: VoiceLocale = VoiceLocale.RU,
    private val autoPauseEnabledByDefault: Boolean = true,
    private val elevationResolver: ((Double, Double) -> Double?)? = null,
    private val neighborResolver: HexNeighborResolver? = null,
    private val regionPackHexIndex: RegionPackHexIndexPort = RegionPackHexIndexPort { _, _ -> null },
    private val smartGaragePort: com.traverse.presentation.garage.SmartGaragePort =
        resolveDefaultSmartGaragePort(storagePort),
) : StateViewModel<ActiveRideHudUiState, ActiveRideHudEffect>(
    initialState = ActiveRideHudUiState(autoPauseEnabled = autoPauseEnabledByDefault),
    scope = scope,
) {
    public constructor(
        recordingPort: RecordingPort,
        storagePort: StoragePort,
        entitlementEngine: EntitlementEngine,
        clock: Clock,
        idGenerator: UuidV7Generator,
        redactor: RedactorPort,
        scope: CoroutineScope,
        startCellResolver: StartCellResolverPort = StartCellResolverPort { null },
        routingEngine: RoutingEnginePort? = null,
        voiceLocale: VoiceLocale = VoiceLocale.RU,
        autoPauseEnabledByDefault: Boolean = true,
        elevationResolver: ((Double, Double) -> Double?)? = null,
        neighborResolver: HexNeighborResolver? = null,
        regionPackHexIndex: RegionPackHexIndexPort = RegionPackHexIndexPort { _, _ -> null },
    ) : this(
        recordingPort = recordingPort,
        storagePort = storagePort,
        entitlementEngine = entitlementEngine,
        clock = clock,
        idGenerator = idGenerator,
        redactor = redactor,
        scope = scope,
        startCellResolver = startCellResolver,
        routingEngine = routingEngine,
        voiceLocale = voiceLocale,
        autoPauseEnabledByDefault = autoPauseEnabledByDefault,
        elevationResolver = elevationResolver,
        neighborResolver = neighborResolver,
        regionPackHexIndex = regionPackHexIndex,
        smartGaragePort = resolveDefaultSmartGaragePort(storagePort),
    )

    private sealed interface Transition {
        data object Idle : Transition
        class Starting(val fixes: FixQueue = FixQueue()) : Transition
        class Active(val rideId: UuidV7, val fixes: FixQueue) : Transition
        data object Finishing : Transition
    }

    private class FixQueue {
        val opened = CompletableDeferred<UuidV7?>()
        private val tail = MutableStateFlow<Job?>(opened)

        // Reserve the FIFO position before dispatch. A null tail closes admission for this session.
        fun enqueue(scope: CoroutineScope, append: suspend (UuidV7) -> Unit) {
            val done = CompletableDeferred<Unit>()
            val previous = tail.getAndUpdate { if (it == null) null else done } ?: return
            scope.launch {
                previous.join()
                val rideId = opened.await() ?: return@launch
                append(rideId)
            }.invokeOnCompletion { done.complete(Unit) }
        }

        fun close(): Job = checkNotNull(tail.getAndUpdate { null })
    }

    private val transition = MutableStateFlow<Transition>(Transition.Idle)
    private val finalizeRequested: Boolean get() = transition.value == Transition.Finishing
    private val fixMutex = Mutex()
    private val rerouteEngine = OffRouteAutoRerouteEngine()
    private val voiceCueEngine = RideVoiceCueEngine(locale = voiceLocale)
    private val autoPauseDetector = RideAutoPauseDetector(enabled = autoPauseEnabledByDefault)
    private var entitlementJob: Job? = null
    private var rerouteJob: Job? = null
    private var rerouteGeneration: Long = 0L
    private var activeSessionGeneration: Long = 0L
    private var entitlementGeneration: Long = 0L
    private var baselineUnlockedHexIds: Set<HexId> = emptySet()
    private var baselineShareableHexIds: Set<HexId> = emptySet()
    private var firstConfirmedPoint: TrackPoint? = null
    private var lastConfirmedPoint: TrackPoint? = null
    private var lastAltitudeMeters: Double? = null
    private var lastLiveCoordinate: GeoCoordinate? = null
    private var capturedStartH3Res8: HexId? = null
    private var dispatchSegmentEpoch: Long = 0L
    private var lastConfirmedSegmentEpoch: Long? = null
    private val gapBoundaryTimestampsMs: MutableList<Long> = mutableListOf()
    private val hexByConfirmedPoint: MutableMap<TrackPoint, HexId> = linkedMapOf()
    private val liveCoordinatesBuffer: MutableList<GeoCoordinate> = mutableListOf()

    private var activeNavRoute: Route? = null
    private var activeNavWaypoints: List<GeoCoordinate> = emptyList()
    private var activeNavRoutePoints: List<GeoCoordinate> = emptyList()
    private var activeNavManeuvers: List<NavRouteManeuver> = emptyList()
    private var activeNavBikeProfile: BikeValhallaProfile = BikeValhallaProfile.CITY
    private var activeNavPreferences: RoutingPreferences = RoutingPreferences.DEFAULT
    private var lastAlongRouteMeters: Double? = null

    public fun onIntent(intent: ActiveRideHudIntent) {
        when (intent) {
            is ActiveRideHudIntent.StartRide -> startRide(intent)
            is ActiveRideHudIntent.AttachNavigationRoute -> attachNavigationRoute(
                route = intent.route,
                waypoints = intent.waypoints,
                bikeProfile = intent.bikeProfile,
                preferences = intent.routingPreferences,
            )
            ActiveRideHudIntent.ClearNavigationRoute -> clearNavigationRoute()
            is ActiveRideHudIntent.SetAutoPauseEnabled -> setAutoPauseEnabled(intent.enabled)
            is ActiveRideHudIntent.UpdateRideTitle -> updateRideTitle(intent.rideId, intent.title)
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

    public fun setAutoPauseEnabled(enabled: Boolean) {
        autoPauseDetector.setEnabled(enabled)
        updateState { state ->
            state.copy(
                autoPauseEnabled = enabled,
                isAutoPaused = if (enabled) state.isAutoPaused else false,
            )
        }
    }

    public fun attachNavigationRoute(
        route: Route,
        waypoints: List<GeoCoordinate> = emptyList(),
        bikeProfile: BikeValhallaProfile = BikeValhallaProfile.CITY,
        preferences: RoutingPreferences = RoutingPreferences.DEFAULT,
    ) {
        cancelInFlightReroute()
        val points = QuestRouteMetricsCalculator.decodePolyline(
            encoded = route.encodedPolyline,
            precision = route.polylinePrecision,
        )
        val effectiveWaypoints = when {
            waypoints.size >= 2 -> waypoints
            points.size >= 2 -> listOf(points.first(), points.last())
            else -> points
        }
        val maneuvers = RouteManeuverExtractor.extract(route)
        activeNavRoute = route
        activeNavWaypoints = effectiveWaypoints
        activeNavRoutePoints = points
        activeNavManeuvers = maneuvers
        activeNavBikeProfile = bikeProfile
        activeNavPreferences = preferences
        lastAlongRouteMeters = null
        rerouteEngine.reset()
        rerouteEngine.setRoute(
            waypoints = effectiveWaypoints,
            routePoints = points,
            preferredOptimization = preferences.optimization,
        )
        voiceCueEngine.reset()

        val initialProgress = points.firstOrNull()?.let { start ->
            RouteManeuverExtractor.computeProgress(
                location = start,
                routePoints = points,
                maneuvers = maneuvers,
                previousAlongRouteMeters = null,
            )
        }
        val upcoming = initialProgress?.nextUpcomingManeuver
        val thenMan = initialProgress?.thenManeuver
        updateState { state ->
            state.copy(
                activeRoute = route,
                isOffRoute = false,
                isRerouting = false,
                nextManeuver = upcoming,
                nextManeuverStreetName = upcoming?.streetName,
                nextManeuverRoundaboutExit = upcoming?.roundaboutExitCount ?: 0,
                thenManeuver = thenMan,
                lockScreenSafeManeuverText = upcoming?.lockScreenSafeLabel(voiceLocale),
                remainingRouteMeters = initialProgress?.remainingRouteMeters ?: route.distanceMeters,
            )
        }
    }

    public fun clearNavigationRoute() {
        clearNavigationStateInternal()
        updateState {
            it.copy(
                activeRoute = null,
                isOffRoute = false,
                isRerouting = false,
                nextManeuver = null,
                nextManeuverStreetName = null,
                nextManeuverRoundaboutExit = 0,
                thenManeuver = null,
                lockScreenSafeManeuverText = null,
                remainingRouteMeters = null,
            )
        }
    }

    public fun updateRideTitle(rideId: String, title: String) {
        val parsed = UuidV7.parseOrNull(rideId) ?: return
        updateRideTitle(parsed, title)
    }

    public fun updateRideTitle(rideId: UuidV7, title: String) {
        val normalized = title.trim()
        if (normalized.isEmpty()) return
        viewModelScope.launch {
            val res = runCancellableCatching {
                val existing = storagePort.getRideById(rideId) ?: currentState.completedRide?.takeIf { it.id == rideId }
                val updated = storagePort.updateRideMetadata(
                    rideId = rideId,
                    title = normalized,
                    bikeId = existing?.bikeId,
                )
                if (updated) {
                    storagePort.getRideById(rideId) ?: existing?.copy(title = normalized)
                } else {
                    null
                }
            }
            res.fold(
                onSuccess = { refreshed ->
                    if (refreshed != null && currentState.completedRide?.id == rideId) {
                        updateState { state ->
                            state.copy(
                                rideTitle = normalized,
                                completedRide = refreshed,
                                postRideSummary = state.postRideSummary?.copy(defaultTitle = normalized),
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

    public suspend fun startIndexedRide(
        intent: ActiveRideHudIntent.StartRide,
        isCurrent: () -> Boolean,
    ): Boolean {
        if (intent.navigationRoute == null) return false
        val accepted = CompletableDeferred<Boolean>(currentCoroutineContext()[Job])
        return try {
            startRide(intent, { accepted.isActive && isCurrent() }, accepted) && accepted.await()
        } finally {
            accepted.cancel()
        }
    }

    private fun startRide(
        intent: ActiveRideHudIntent.StartRide,
        isCurrent: (() -> Boolean)? = null,
        accepted: CompletableDeferred<Boolean>? = null,
    ): Boolean {
        if (currentState.phase != RideRecordingPhase.IDLE && currentState.phase != RideRecordingPhase.SUMMARY) {
            return false
        }
        val starting = Transition.Starting()
        if (!transition.compareAndSet(Transition.Idle, starting)) return false

        viewModelScope.launch {
            try {
                fixMutex.withLock {
                    if (isCurrent?.invoke() == false) return@withLock
                    val result = runCancellableCatching {
                        val rideId = idGenerator.next()
                        val startedAtMs = clock.nowEpochMs().coerceAtLeast(0L)
                        val started = recordingPort.startRide(rideId)
                        if (!started) {
                            error("Recording WAL failed to start")
                        }
                        val liveHexes = storagePort.getLiveUnlockedHexes()
                        val baseline = liveHexes.mapTo(LinkedHashSet()) { it.id }
                        val baselineShareable = TerritoryMilestoneEvaluator.filterShareableHexes(liveHexes)
                            .mapTo(LinkedHashSet()) { it.id }
                        val persistedEntitlement = storagePort.getEntitlementState()
                        val eval = entitlementEngine.reconcile(
                            persisted = persistedEntitlement,
                            remote = null,
                            isRideActive = true,
                        )
                        StartRideContext(rideId, startedAtMs, baseline, baselineShareable, eval)
                    }
                    result.fold(
                        onSuccess = { ctx ->
                            if (isCurrent?.invoke() == false) {
                                // No fixes can enter the new WAL while fixMutex is held.
                                recordingPort.finalizeRide(ctx.rideId)
                                return@withLock
                            }
                            val rideId = ctx.rideId
                            val startedAtMs = ctx.startedAtMs
                            invalidateInFlightEntitlement()
                            cancelInFlightReroute()
                            activeSessionGeneration++
                            baselineUnlockedHexIds = ctx.baseline
                            baselineShareableHexIds = ctx.baselineShareable
                            firstConfirmedPoint = null
                            lastConfirmedPoint = null
                            lastAltitudeMeters = null
                            lastLiveCoordinate = null
                            capturedStartH3Res8 = null
                            dispatchSegmentEpoch = 0L
                            lastConfirmedSegmentEpoch = null
                            gapBoundaryTimestampsMs.clear()
                            hexByConfirmedPoint.clear()
                            liveCoordinatesBuffer.clear()
                            autoPauseDetector.reset()
                            val keepAutoPause = currentState.autoPauseEnabled
                            autoPauseDetector.setEnabled(keepAutoPause)
                            val preserveRoute = intent.navigationRoute ?: activeNavRoute
                            // Arm FinishRide before notifying observers. fixMutex still orders RideStarted before finalization.
                            transition.value = Transition.Active(rideId, starting.fixes)
                            starting.fixes.opened.complete(rideId)
                            updateState {
                                ActiveRideHudUiState(
                                    phase = RideRecordingPhase.RECORDING,
                                    activeRideId = rideId,
                                    riderId = intent.riderId,
                                    selectedBikeId = intent.bikeId,
                                    activeQuestId = intent.questId,
                                    rideTitle = intent.title,
                                    startedAtMs = startedAtMs,
                                    accessState = ctx.eval.accessState,
                                    isMidRideEntitlementProtected = ctx.eval.activeRideDowngradeDeferred,
                                    autoPauseEnabled = keepAutoPause,
                                    isAutoPaused = false,
                                    gpsListeningRequired = true,
                                    activeRoute = preserveRoute,
                                )
                            }
                            if (intent.navigationRoute != null) {
                                attachNavigationRoute(
                                    route = intent.navigationRoute,
                                    waypoints = intent.navigationWaypoints,
                                    bikeProfile = intent.bikeProfile,
                                    preferences = intent.routingPreferences,
                                )
                            } else if (preserveRoute != null) {
                                attachNavigationRoute(
                                    route = preserveRoute,
                                    waypoints = activeNavWaypoints,
                                    bikeProfile = activeNavBikeProfile,
                                    preferences = activeNavPreferences,
                                )
                            }
                            // INVARIANT: never suspend on UI effect delivery while holding fixMutex (background GPS recording has no active UI collector).
                            tryEmitEffect(ActiveRideHudEffect.RideStarted(rideId))
                            accepted?.complete(true)
                        },
                        onFailure = { error ->
                            updateState {
                                it.copy(errorMessage = scrubError(redactor, error, "Failed to start Ride"))
                            }
                        },
                    )
                }
            } finally {
                if (transition.compareAndSet(starting, Transition.Idle)) starting.fixes.opened.complete(null)
            }
        }.invokeOnCompletion { accepted?.complete(false) }
        return true
    }

    private fun recordFix(intent: ActiveRideHudIntent.RecordFix) {
        val fixes = when (val session = transition.value) {
            is Transition.Starting -> session.fixes
            is Transition.Active -> {
                if (currentState.phase == RideRecordingPhase.PAUSED) return
                session.fixes
            }
            else -> return
        }

        // INVARIANT: bind fix to its dispatch segment epoch so Pause/Resume during an in-flight WAL append cannot shift the gap boundary (ADR-003 §2.3).
        val fixSegmentEpoch = dispatchSegmentEpoch
        fixes.enqueue(viewModelScope) { rideId ->
            fixMutex.withLock {
                val state = currentState
                if (state.activeRideId != rideId) return@withLock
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
                        val rawDeltaMs = if (isContinuous) {
                            (intent.point.timestampMs - previous!!.timestampMs).coerceAtLeast(0L)
                        } else {
                            0L
                        }
                        val speedMps = intent.point.speedMps ?: if (rawDeltaMs > 0L) {
                            deltaMeters / (rawDeltaMs / 1_000.0)
                        } else {
                            0.0
                        }
                        val coord = GeoCoordinate(intent.point.latDeg, intent.point.lonDeg)
                        val autoPauseTick = if (crossedGap) {
                            // Re-anchor auto-pause detector after manual pause/gap so gap duration never inflates active time.
                            val enabledNow = autoPauseDetector.enabled
                            autoPauseDetector.reset()
                            autoPauseDetector.setEnabled(enabledNow)
                            autoPauseDetector.onFix(
                                coordinate = coord,
                                speedMps = speedMps,
                                nowMs = intent.point.timestampMs,
                            )
                        } else {
                            autoPauseDetector.onFix(
                                coordinate = coord,
                                speedMps = speedMps,
                                nowMs = intent.point.timestampMs,
                            )
                        }
                        val activeDeltaMs = if (isContinuous) autoPauseTick.activeDurationDeltaMs else 0L
                        val isAutoPausedNow = autoPauseTick.state == AutoPauseState.AUTO_PAUSED

                        val resolvedAlt = intent.point.altitudeMeters?.takeIf { it.isFinite() }
                            ?: elevationResolver?.invoke(intent.point.latDeg, intent.point.lonDeg)?.takeIf { it.isFinite() }
                        val elevDelta = if (isContinuous && resolvedAlt != null && lastAltitudeMeters != null) {
                            (resolvedAlt - lastAltitudeMeters!!).coerceAtLeast(0.0)
                        } else {
                            0.0
                        }
                        if (resolvedAlt != null) {
                            lastAltitudeMeters = resolvedAlt
                        }

                        // Decimate live HUD polyline to >= 4 m spacing and cap at 2,000 points for smooth 60 FPS rendering.
                        val prevLive = lastLiveCoordinate
                        if (prevLive == null || crossedGap ||
                            GeoMath.haversineMeters(prevLive.latDeg, prevLive.lonDeg, coord.latDeg, coord.lonDeg) >= LIVE_TRACK_MIN_SPACING_METERS
                        ) {
                            if (liveCoordinatesBuffer.size >= MAX_LIVE_COORDINATES) {
                                // Downsample in-place by half while keeping first and latest coordinates.
                                val compacted = ArrayList<GeoCoordinate>(liveCoordinatesBuffer.size / 2 + 2)
                                for (idx in liveCoordinatesBuffer.indices step 2) {
                                    compacted.add(liveCoordinatesBuffer[idx])
                                }
                                liveCoordinatesBuffer.clear()
                                liveCoordinatesBuffer.addAll(compacted)
                            }
                            liveCoordinatesBuffer.add(coord)
                            lastLiveCoordinate = coord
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

                        val updatedHexes = if (intent.discoveredHexId != null) {
                            currentState.sessionHexIds + intent.discoveredHexId
                        } else {
                            currentState.sessionHexIds
                        }
                        val newlyUnlockedCount = updatedHexes.count { it !in baselineUnlockedHexIds }
                        val updatedLiveHexRawIds = if (intent.discoveredHexId != null) {
                            currentState.liveSessionHexIds + intent.discoveredHexId.raw
                        } else {
                            currentState.liveSessionHexIds
                        }

                        // Navigation progress, Odin maneuver preview, voice cue & off-route auto-reroute evaluation.
                        var nextUpcoming = currentState.nextManeuver
                        var thenMan = currentState.thenManeuver
                        var remainingRouteM = currentState.remainingRouteMeters
                        var isOffRouteNow = currentState.isOffRoute
                        var triggerReroute: OffRouteDecision.TriggerReroute? = null

                        if (activeNavRoute != null && activeNavRoutePoints.size >= 2) {
                            val progress = RouteManeuverExtractor.computeProgress(
                                location = coord,
                                routePoints = activeNavRoutePoints,
                                maneuvers = activeNavManeuvers,
                                previousAlongRouteMeters = lastAlongRouteMeters,
                            )
                            if (progress != null) {
                                lastAlongRouteMeters = progress.alongRouteMeters
                                nextUpcoming = progress.nextUpcomingManeuver
                                thenMan = progress.thenManeuver
                                remainingRouteM = progress.remainingRouteMeters

                                val cue = voiceCueEngine.evaluateTick(
                                    alongRouteMeters = progress.alongRouteMeters,
                                    crossTrackMeters = progress.crossTrackMeters,
                                    maneuvers = activeNavManeuvers,
                                    newHexCount = newlyUnlockedCount,
                                    nowMs = intent.point.timestampMs,
                                )
                                if (cue != null) {
                                    tryEmitEffect(ActiveRideHudEffect.VoiceCue(cue))
                                }

                                val rerouteDecision = rerouteEngine.evaluate(
                                    riderCoordinate = coord,
                                    crossTrackMeters = progress.crossTrackMeters,
                                    alongRouteMeters = progress.alongRouteMeters,
                                    horizontalAccuracyMeters = intent.point.horizontalAccuracyMeters,
                                    speedMps = speedMps,
                                    nowMs = intent.point.timestampMs,
                                )
                                when (rerouteDecision) {
                                    OffRouteDecision.StayOnRoute -> isOffRouteNow = false
                                    is OffRouteDecision.PendingOffRoute -> isOffRouteNow = true
                                    is OffRouteDecision.CoolingDown -> isOffRouteNow = true
                                    is OffRouteDecision.TriggerReroute -> {
                                        isOffRouteNow = true
                                        triggerReroute = rerouteDecision
                                    }
                                }
                            }
                        }

                        val newDistanceMeters = currentState.distanceMeters + deltaMeters
                        val newElapsedActiveMs = currentState.elapsedActiveMs + activeDeltaMs
                        val newAvgSpeedKmh = PostRideSummaryModel.computeAverageSpeedKmh(
                            distanceMeters = newDistanceMeters,
                            activeDurationMs = newElapsedActiveMs,
                        )
                        val liveSnapshotCoords = liveCoordinatesBuffer.toList()

                        updateState { current ->
                            current.copy(
                                distanceMeters = newDistanceMeters,
                                elapsedActiveMs = newElapsedActiveMs,
                                currentSpeedMps = if (current.phase == RideRecordingPhase.RECORDING && !isAutoPausedNow) speedMps else 0.0,
                                confirmedFixCount = current.confirmedFixCount + 1,
                                sessionHexIds = updatedHexes,
                                liveSessionHexIds = updatedLiveHexRawIds,
                                liveSessionCoordinates = liveSnapshotCoords,
                                newHexCount = newlyUnlockedCount,
                                averageSpeedKmh = newAvgSpeedKmh,
                                elevationGainMeters = current.elevationGainMeters + elevDelta,
                                isAutoPaused = isAutoPausedNow,
                                gpsListeningRequired = current.phase == RideRecordingPhase.RECORDING,
                                isOffRoute = isOffRouteNow,
                                nextManeuver = nextUpcoming,
                                nextManeuverStreetName = nextUpcoming?.streetName,
                                nextManeuverRoundaboutExit = nextUpcoming?.roundaboutExitCount ?: 0,
                                thenManeuver = thenMan,
                                lockScreenSafeManeuverText = nextUpcoming?.lockScreenSafeLabel(voiceLocale),
                                remainingRouteMeters = remainingRouteM,
                                errorMessage = null,
                            )
                        }

                        if (triggerReroute != null) {
                            launchOffRouteReroute(triggerReroute, intent.point.timestampMs)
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
        updateState {
            it.copy(
                phase = RideRecordingPhase.PAUSED,
                currentSpeedMps = 0.0,
                isAutoPaused = false,
                gpsListeningRequired = false,
            )
        }
    }

    private fun resumeRide() {
        updateState {
            if (it.phase != RideRecordingPhase.PAUSED || it.isSavePending || finalizeRequested) return@updateState it
            it.copy(
                phase = RideRecordingPhase.RECORDING,
                isAutoPaused = false,
                gpsListeningRequired = true,
                errorMessage = null,
            )
        }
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
                isAutoPaused = false,
                gpsListeningRequired = false,
                gapRecoveryCount = it.gapRecoveryCount + 1,
            )
        }
    }

    private fun finishRide() {
        val state = currentState
        if (state.phase != RideRecordingPhase.RECORDING && state.phase != RideRecordingPhase.PAUSED) return
        val active = transition.value as? Transition.Active ?: return
        if (state.activeRideId != active.rideId || !transition.compareAndSet(active, Transition.Finishing)) return
        val lastFix = active.fixes.close()

        // Cancel any in-flight off-route reroute immediately so stale reroute results cannot mutate FINALIZING/SUMMARY state.
        cancelInFlightReroute()
        viewModelScope.launch {
            var finalized = false
            var saveOnly = true
            try {
                lastFix.join()
                fixMutex.withLock {
                    updateState {
                        it.copy(
                            phase = RideRecordingPhase.FINALIZING,
                            gpsListeningRequired = false,
                            isAutoPaused = false,
                            currentSpeedMps = 0.0,
                            isRerouting = false,
                            errorMessage = null,
                        )
                    }
                    val snapshot = currentState
                    val rideId = snapshot.activeRideId ?: return@withLock
                    val riderId = snapshot.riderId ?: return@withLock
                    val startedAtMs = snapshot.startedAtMs ?: clock.nowEpochMs().coerceAtLeast(0L)

                    val result = runCancellableCatching {
                        val rawTrack = try {
                            recordingPort.finalizeRide(rideId)
                        } catch (error: Exception) {
                            // A failed call can already have closed the WAL. Keep admission frozen during the probe.
                            saveOnly = state.isSavePending || !isSessionConfirmedOpen(rideId)
                            throw error
                        }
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

                        val summaryModel = buildPostRideSummaryModel(
                            ride = ride,
                            snapshot = snapshot,
                            endedAtMs = endedAtMs,
                        )

                        invalidateInFlightEntitlement()
                        cancelInFlightReroute()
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
                        FinalizeOutcome.Persisted(ride, postRideEval, summaryModel)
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
                                    // Clear active navigation route on ride completion so the next free StartRide(navigationRoute = null) never leaks it.
                                    activeSessionGeneration++
                                    clearNavigationStateInternal()
                                    updateState { current ->
                                        current.copy(
                                            phase = RideRecordingPhase.SUMMARY,
                                            isSavePending = false,
                                            distanceMeters = ride.distanceMeters,
                                            completedRide = ride,
                                            postRideSummary = outcome.summaryModel,
                                            averageSpeedKmh = outcome.summaryModel.averageSpeedKmh,
                                            elevationGainMeters = outcome.summaryModel.elevationGainMeters,
                                            activeRoute = null,
                                            isOffRoute = false,
                                            isRerouting = false,
                                            nextManeuver = null,
                                            nextManeuverStreetName = null,
                                            nextManeuverRoundaboutExit = 0,
                                            thenManeuver = null,
                                            lockScreenSafeManeuverText = null,
                                            remainingRouteMeters = null,
                                            isAutoPaused = false,
                                            gpsListeningRequired = false,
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
                            pauseAfterFinishFailure(saveOnly, error)
                        },
                    )
                }
            } finally {
                if (!finalized && currentState.phase == RideRecordingPhase.FINALIZING) {
                    pauseAfterFinishFailure(saveOnly, null)
                }
                transition.value = if (finalized) {
                    Transition.Idle
                } else {
                    Transition.Active(active.rideId, FixQueue().apply { opened.complete(active.rideId) })
                }
            }
        }
    }

    private suspend fun isSessionConfirmedOpen(rideId: UuidV7): Boolean =
        runCancellableCatching {
            (recordingPort as? RecordingSessionStatusPort)?.isSessionOpen(rideId) == true
        }.getOrDefault(false)

    private fun pauseAfterFinishFailure(saveOnly: Boolean, error: Throwable?) {
        dispatchSegmentEpoch++
        val message = if (saveOnly) {
            "Запись остановлена. Не удалось сохранить заезд."
        } else {
            error?.let { scrubError(redactor, it, "Failed to finalize Ride") }
        }
        updateState {
            it.copy(phase = RideRecordingPhase.PAUSED, isSavePending = saveOnly, errorMessage = message)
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
            ActiveRideHudUiState(
                accessState = current.accessState,
                autoPauseEnabled = current.autoPauseEnabled,
            )
        }
    }

    private fun clearSessionTracking() {
        activeSessionGeneration++
        clearNavigationStateInternal()
        baselineUnlockedHexIds = emptySet()
        baselineShareableHexIds = emptySet()
        firstConfirmedPoint = null
        lastConfirmedPoint = null
        lastAltitudeMeters = null
        lastLiveCoordinate = null
        capturedStartH3Res8 = null
        dispatchSegmentEpoch = 0L
        lastConfirmedSegmentEpoch = null
        gapBoundaryTimestampsMs.clear()
        hexByConfirmedPoint.clear()
        liveCoordinatesBuffer.clear()
        autoPauseDetector.reset()
        autoPauseDetector.setEnabled(currentState.autoPauseEnabled)
    }

    private fun clearNavigationStateInternal() {
        cancelInFlightReroute()
        activeNavRoute = null
        activeNavWaypoints = emptyList()
        activeNavRoutePoints = emptyList()
        activeNavManeuvers = emptyList()
        lastAlongRouteMeters = null
        rerouteEngine.reset()
        voiceCueEngine.reset()
    }

    private fun launchOffRouteReroute(
        trigger: OffRouteDecision.TriggerReroute,
        triggerNowMs: Long,
    ) {
        val engine = routingEngine ?: return
        if (finalizeRequested || rerouteJob?.isActive == true || rerouteEngine.inFlight) return

        val gen = ++rerouteGeneration
        val sessionGen = activeSessionGeneration
        val targetProfile = activeNavBikeProfile
        val targetPrefs = activeNavPreferences.copy(optimization = trigger.preferredOptimization)
        rerouteEngine.markRerouteStarted()
        updateState { it.copy(isOffRoute = true, isRerouting = true) }

        rerouteJob = viewModelScope.launch {
            val result = runCancellableCatching {
                engine.computeRouteWithPreferences(
                    waypoints = trigger.remainingWaypoints,
                    profile = targetProfile,
                    preferences = targetPrefs,
                    maxAlternates = 0,
                )?.primary
            }
            val livePhase = currentState.phase
            if (gen != rerouteGeneration ||
                sessionGen != activeSessionGeneration ||
                finalizeRequested ||
                (livePhase != RideRecordingPhase.RECORDING && livePhase != RideRecordingPhase.PAUSED)
            ) {
                return@launch
            }
            val finishMs = maxOf(triggerNowMs, clock.nowEpochMs().coerceAtLeast(0L))
            result.fold(
                onSuccess = { newRoute ->
                    if (newRoute != null) {
                        val newPoints = QuestRouteMetricsCalculator.decodePolyline(
                            encoded = newRoute.encodedPolyline,
                            precision = newRoute.polylinePrecision,
                        )
                        val newManeuvers = RouteManeuverExtractor.extract(newRoute)
                        activeNavRoute = newRoute
                        activeNavWaypoints = trigger.remainingWaypoints
                        activeNavRoutePoints = newPoints
                        activeNavManeuvers = newManeuvers
                        lastAlongRouteMeters = null
                        rerouteEngine.markRerouteSucceeded(
                            nowMs = finishMs,
                            newWaypoints = trigger.remainingWaypoints,
                            newRoutePoints = newPoints,
                        )
                        val cue = voiceCueEngine.onRouteRecalculated(voiceLocale)
                        val progress = trigger.remainingWaypoints.firstOrNull()?.let { start ->
                            RouteManeuverExtractor.computeProgress(
                                location = start,
                                routePoints = newPoints,
                                maneuvers = newManeuvers,
                                previousAlongRouteMeters = null,
                            )
                        }
                        val upcoming = progress?.nextUpcomingManeuver
                        val thenMan = progress?.thenManeuver
                        updateState { state ->
                            state.copy(
                                activeRoute = newRoute,
                                isOffRoute = false,
                                isRerouting = false,
                                rerouteCount = state.rerouteCount + 1,
                                nextManeuver = upcoming,
                                nextManeuverStreetName = upcoming?.streetName,
                                nextManeuverRoundaboutExit = upcoming?.roundaboutExitCount ?: 0,
                                thenManeuver = thenMan,
                                lockScreenSafeManeuverText = upcoming?.lockScreenSafeLabel(voiceLocale),
                                remainingRouteMeters = progress?.remainingRouteMeters ?: newRoute.distanceMeters,
                            )
                        }
                        tryEmitEffect(ActiveRideHudEffect.VoiceCue(cue))
                        tryEmitEffect(ActiveRideHudEffect.RouteRecalculated(newRoute))
                    } else {
                        rerouteEngine.markRerouteFailed(finishMs)
                        updateState { it.copy(isRerouting = false) }
                    }
                },
                onFailure = {
                    rerouteEngine.markRerouteFailed(finishMs)
                    updateState { it.copy(isRerouting = false) }
                },
            )
        }
    }

    private fun cancelInFlightReroute() {
        rerouteGeneration++
        rerouteJob?.cancel()
        rerouteJob = null
        if (rerouteEngine.inFlight) {
            rerouteEngine.markRerouteFailed(clock.nowEpochMs().coerceAtLeast(0L))
        }
    }

    private suspend fun buildPostRideSummaryModel(
        ride: Ride,
        snapshot: ActiveRideHudUiState,
        endedAtMs: Long,
    ): PostRideSummaryModel {
        val newHexCount = ride.unlockedHexIds.count { it !in baselineUnlockedHexIds }
        val afterShareableIds = baselineShareableHexIds + ride.unlockedHexIds
        val packs = storagePort.getAllRegionPacks()
        val activePack = packs.firstOrNull { it.isDownloaded && it.isHomePack }
            ?: packs.firstOrNull { it.isDownloaded }
            ?: packs.firstOrNull()

        var cityPercentBefore = 0.0
        var cityPercentAfter = 0.0
        if (activePack != null && activePack.totalRideableHexCount > 0L) {
            val totalRideable = activePack.totalRideableHexCount.toDouble()
            val beforeCount = regionPackHexIndex.countUnlockedHexesInPack(activePack.packId, baselineShareableHexIds)
                ?: baselineShareableHexIds.size
            val afterCount = regionPackHexIndex.countUnlockedHexesInPack(activePack.packId, afterShareableIds)
                ?: afterShareableIds.size
            cityPercentBefore = ((beforeCount.toDouble() / totalRideable) * 100.0).coerceIn(0.0, 100.0)
            cityPercentAfter = ((afterCount.toDouble() / totalRideable) * 100.0).coerceIn(0.0, 100.0)
        }

        val resolver = neighborResolver
        val beforeIslands = if (resolver != null) {
            TerritoryMilestoneEvaluator.computeIslands(baselineShareableHexIds, resolver)
        } else {
            null
        }
        val afterIslands = if (resolver != null) {
            TerritoryMilestoneEvaluator.computeIslands(afterShareableIds, resolver)
        } else {
            null
        }
        val largestClusterDelta = if (beforeIslands != null && afterIslands != null) {
            (afterIslands.largestIslandCount - beforeIslands.largestIslandCount).coerceAtLeast(0)
        } else {
            0
        }

        val packProgressBefore = if (activePack != null && activePack.totalRideableHexCount > 0L) {
            listOf(
                RegionPackExplorationProgress(
                    packId = activePack.packId,
                    totalRideableHexCount = activePack.totalRideableHexCount,
                    unlockedShareableHexCount = (cityPercentBefore / 100.0 * activePack.totalRideableHexCount).toLong(),
                    isActivePack = true,
                ),
            )
        } else {
            emptyList()
        }
        val packProgressAfter = if (activePack != null && activePack.totalRideableHexCount > 0L) {
            listOf(
                RegionPackExplorationProgress(
                    packId = activePack.packId,
                    totalRideableHexCount = activePack.totalRideableHexCount,
                    unlockedShareableHexCount = (cityPercentAfter / 100.0 * activePack.totalRideableHexCount).toLong(),
                    isActivePack = true,
                ),
            )
        } else {
            emptyList()
        }
        val safeNeighborResolver = resolver ?: HexNeighborResolver { emptyList() }
        val beforeHexSet = baselineShareableHexIds.mapTo(LinkedHashSet()) { id ->
            Hex(id = id, firstUnlockedAtMs = 0L, provenanceBitmask = SourceProvider.NATIVE_GPS.provenanceBit)
        }
        val afterHexSet = afterShareableIds.mapTo(LinkedHashSet()) { id ->
            Hex(id = id, firstUnlockedAtMs = endedAtMs, provenanceBitmask = SourceProvider.NATIVE_GPS.provenanceBit)
        }
        val beforeAchievements = TerritoryMilestoneEvaluator.evaluateAchievements(
            unlockedHexes = beforeHexSet,
            neighborResolver = safeNeighborResolver,
            regionPacks = packProgressBefore,
            completedQuestsCount = 0,
        ).unlockedAchievements.mapTo(HashSet()) { it.code }
        val newlyUnlockedAchievements = TerritoryMilestoneEvaluator.evaluateAchievements(
            unlockedHexes = afterHexSet,
            neighborResolver = safeNeighborResolver,
            regionPacks = packProgressAfter,
            completedQuestsCount = if (ride.questId != null) 1 else 0,
        ).unlockedAchievements.filter { it.code !in beforeAchievements }

        val overdueAlert = if (ride.bikeId != null) {
            val bikeId = ride.bikeId!!
            val bike = storagePort.getBikeById(bikeId)
            val schedules = storagePort.getMaintenanceSchedulesForBike(bikeId)
            if (bike != null && schedules.isNotEmpty()) {
                val hkContext = com.traverse.presentation.garage.SmartGarageHealthKitMileageDeduplicator.loadBikeContext(
                    storagePort = storagePort,
                    bikeId = bikeId,
                )
                val metaList = smartGaragePort.listScheduleMetaForBike(bikeId)
                val metaById = metaList.associateBy { it.scheduleId }
                val presetMap = metaList.associate { it.scheduleId to it.presetKind }
                PostRideSummaryModel.findOverdueMaintenanceAlert(
                    bikeOdometerMeters = bike.cumulativeDistanceMeters,
                    schedules = schedules,
                    nowMs = endedAtMs,
                    localHealthKitRides = hkContext.bikeHkRides,
                    presetByScheduleId = presetMap,
                    supersededMainRides = hkContext.supersededMainRides,
                    metaByScheduleId = metaById,
                )
            } else {
                null
            }
        } else {
            null
        }

        val segments = ride.track?.segments.orEmpty()
        val hasQuarantinedSegments = ride.provenance.integrityFlag == IntegrityFlag.TRIMMED_MOTORIZED ||
            segments.any { it.suspectedMotorized }
        val fallbackDurationMs = snapshot.elapsedActiveMs.takeIf { it > 0L } ?: ride.durationMs.coerceAtLeast(0L)
        // INVARIANT: ADR-003 §2.4 — exclude suspected_motorized segments and anti-cheat dropped spikes from final elevation & active duration.
        val activeDurationMs = if (hasQuarantinedSegments) {
            PostRideSummaryModel.computeActiveDurationMs(
                segments = segments,
                fallbackDurationMs = fallbackDurationMs,
                autoPauseEnabled = snapshot.autoPauseEnabled,
            )
        } else {
            fallbackDurationMs
        }
        val elevGain = PostRideSummaryModel.computeElevationGainMeters(segments, elevationResolver)
        val summary = PostRideSummaryModel(
            rideId = ride.id,
            defaultTitle = ride.title?.trim()?.takeIf { it.isNotEmpty() }
                ?: PostRideSummaryModel.defaultTitleForTimestamp(ride.startedAtMs),
            newHexesCount = newHexCount,
            cityPercentBefore = cityPercentBefore,
            cityPercentAfter = cityPercentAfter,
            largestClusterDelta = largestClusterDelta,
            distanceMeters = ride.distanceMeters,
            activeDurationMs = activeDurationMs,
            averageSpeedKmh = PostRideSummaryModel.computeAverageSpeedKmh(ride.distanceMeters, activeDurationMs),
            elevationGainMeters = elevGain,
            unlockedAchievements = newlyUnlockedAchievements,
            overdueMaintenanceAlert = overdueAlert,
            hasQuarantinedSegments = hasQuarantinedSegments,
            selectedBikeId = ride.bikeId,
            isSocialShareEligible = !ride.provenance.sourceProvider.isHealthKit && ride.provenance.socialVisibilityEligible,
        )
        PostRideSummarySessionCache.put(
            rideId = ride.id,
            summary = summary,
            autoPauseEnabled = snapshot.autoPauseEnabled,
        )
        return summary
    }

    private data class StartRideContext(
        val rideId: UuidV7,
        val startedAtMs: Long,
        val baseline: Set<HexId>,
        val baselineShareable: Set<HexId>,
        val eval: com.traverse.domain.entitlements.EntitlementEvaluation,
    )

    private sealed interface FinalizeOutcome {
        data class DiscardedEmpty(
            val rideId: UuidV7,
            val postRideEval: com.traverse.domain.entitlements.EntitlementEvaluation?,
        ) : FinalizeOutcome

        data class Persisted(
            val ride: Ride,
            val postRideEval: com.traverse.domain.entitlements.EntitlementEvaluation?,
            val summaryModel: PostRideSummaryModel,
        ) : FinalizeOutcome
    }

    private companion object {
        const val LIVE_TRACK_MIN_SPACING_METERS: Double = 4.0
        const val MAX_LIVE_COORDINATES: Int = 2_000
    }
}
