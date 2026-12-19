package com.traverse.adapters.nativebridge

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BikeValhallaProfile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface RoutingOutcome {
    data class Success(
        val route: Route,
        val durationSeconds: Double,
        val maxSnapDistanceMeters: Double,
        val tilesTraversed: Int,
    ) : RoutingOutcome

    data object NoSuitableEdges : RoutingOutcome

    data object NoPath : RoutingOutcome

    data object EpochMismatch : RoutingOutcome

    data object OutOfSpace : RoutingOutcome

    data object ActorClosed : RoutingOutcome

    data object InvalidInput : RoutingOutcome

    data class EngineError(val status: TvRouteStatus) : RoutingOutcome
}

class NativeRoutingAdapter(
    private val bridge: NativeRoutingBridge,
    private val clock: Clock,
    private val uuidGenerator: UuidV7Generator,
    private val redactor: RedactorPort,
    private val searchCutoffMeters: Double = DEFAULT_SEARCH_CUTOFF_METERS,
    private val stepsFactor: Double = DEFAULT_STEPS_FACTOR,
    private val onDiagnostic: ((String) -> Unit)? = null,
) : RoutingEnginePort {
    private val mutex = Mutex()
    private var actorHandle: Long = 0L
    private var defaultCosting: TvRouteCosting = TvRouteCosting.BICYCLE

    init {
        require(searchCutoffMeters.isFinite() && searchCutoffMeters > 0.0 && searchCutoffMeters <= MAX_SEARCH_CUTOFF_METERS) {
            "searchCutoffMeters must be finite in (0, $MAX_SEARCH_CUTOFF_METERS]"
        }
        require(stepsFactor.isFinite() && stepsFactor > 0.0) {
            "stepsFactor must be finite and positive"
        }
    }

    suspend fun open(tilesTarPath: String): Boolean = mutex.withLock {
        if (bridge.abiVersion() != NativeLoaderConfig.EXPECTED_ROUTE_ABI_VERSION) {
            emitDiagnostic("Routing actor open rejected: ABI mismatch")
            return@withLock false
        }
        if (tilesTarPath.isBlank()) {
            emitDiagnostic("Routing actor open rejected: blank archive path")
            return@withLock false
        }
        closeLocked()
        val handle = bridge.openActor(tilesTarPath)
        if (handle <= 0L) {
            emitDiagnostic("Routing actor open failed")
            return@withLock false
        }
        // INVARIANT: ADR-001/ADR-002 require >= 16 MB dedicated pthread stack for Valhalla Actor.
        val stackSize = bridge.workerStackSize(handle)
        if (stackSize < NativeLoaderConfig.MIN_ROUTER_STACK_BYTES) {
            bridge.closeActor(handle)
            emitDiagnostic("Routing actor rejected: worker stack $stackSize < ${NativeLoaderConfig.MIN_ROUTER_STACK_BYTES}")
            return@withLock false
        }
        actorHandle = handle
        true
    }

    suspend fun isOpen(): Boolean = mutex.withLock { actorHandle > 0L }

    suspend fun close() = mutex.withLock { closeLocked() }

    suspend fun setDefaultCosting(costing: TvRouteCosting) = mutex.withLock {
        defaultCosting = costing
    }

    suspend fun setDefaultBikeProfile(profile: BikeValhallaProfile) =
        setDefaultCosting(TvRouteCosting.fromBikeProfile(profile))

    suspend fun currentDefaultCosting(): TvRouteCosting = mutex.withLock { defaultCosting }

    override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? =
        computeRouteWithCosting(waypoints, costing = null)

    suspend fun computeRoute(
        waypoints: List<GeoCoordinate>,
        profile: BikeValhallaProfile,
    ): Route? = computeRouteWithCosting(waypoints, costing = TvRouteCosting.fromBikeProfile(profile))

    override suspend fun computeRouteForProfile(
        waypoints: List<GeoCoordinate>,
        profile: BikeValhallaProfile,
    ): Route? = computeRoute(waypoints, profile)

    private suspend fun computeRouteWithCosting(
        waypoints: List<GeoCoordinate>,
        costing: TvRouteCosting?,
    ): Route? =
        when (val outcome = computeRouteDetailed(waypoints = waypoints, costing = costing)) {
            is RoutingOutcome.Success -> outcome.route
            RoutingOutcome.NoSuitableEdges,
            RoutingOutcome.NoPath,
            RoutingOutcome.EpochMismatch,
            RoutingOutcome.OutOfSpace,
            RoutingOutcome.ActorClosed,
            RoutingOutcome.InvalidInput,
            is RoutingOutcome.EngineError,
            -> null
        }

    suspend fun computeRouteDetailed(
        waypoints: List<GeoCoordinate>,
        routeName: String = DEFAULT_ROUTE_NAME,
        costing: TvRouteCosting? = null,
    ): RoutingOutcome = mutex.withLock {
        if (waypoints.size < 2 || routeName.isBlank()) {
            return@withLock RoutingOutcome.InvalidInput
        }
        val handle = actorHandle
        if (handle <= 0L) {
            return@withLock RoutingOutcome.ActorClosed
        }
        val resolvedCosting = costing ?: defaultCosting
        val response = if (resolvedCosting == TvRouteCosting.BICYCLE) {
            bridge.route(
                actorHandle = handle,
                waypoints = waypoints,
                searchCutoffMeters = searchCutoffMeters,
                stepsFactor = stepsFactor,
            )
        } else {
            bridge.route(
                actorHandle = handle,
                waypoints = waypoints,
                searchCutoffMeters = searchCutoffMeters,
                stepsFactor = stepsFactor,
                costing = resolvedCosting,
            )
        }
        when (response.status) {
            TvRouteStatus.OK -> {
                if (response.polyline6.isBlank() ||
                    !response.distanceMeters.isFinite() ||
                    response.distanceMeters < 0.0
                ) {
                    emitDiagnostic("Routing actor returned invalid payload")
                    RoutingOutcome.EngineError(TvRouteStatus.ERR_INTERNAL)
                } else {
                    RoutingOutcome.Success(
                        route = Route(
                            id = uuidGenerator.next(),
                            name = routeName,
                            encodedPolyline = response.polyline6,
                            polylinePrecision = Route.DEFAULT_POLYLINE_PRECISION,
                            distanceMeters = response.distanceMeters,
                            createdAtMs = clock.nowEpochMs().coerceAtLeast(0L),
                        ),
                        durationSeconds = response.durationSeconds.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
                        maxSnapDistanceMeters = response.maxSnapDistanceMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
                        tilesTraversed = response.tilesTraversed.coerceAtLeast(0),
                    )
                }
            }

            TvRouteStatus.ERR_NO_SUITABLE_EDGES -> {
                emitDiagnostic("Routing failed: TV_ROUTE_ERR_NO_SUITABLE_EDGES(171)")
                RoutingOutcome.NoSuitableEdges
            }

            TvRouteStatus.ERR_NO_PATH -> RoutingOutcome.NoPath
            TvRouteStatus.ERR_EPOCH_MISMATCH -> {
                emitDiagnostic("Routing failed: TV_ROUTE_ERR_EPOCH_MISMATCH")
                RoutingOutcome.EpochMismatch
            }

            TvRouteStatus.ERR_ENOSPC -> {
                emitDiagnostic("Routing failed: TV_ROUTE_ERR_ENOSPC")
                RoutingOutcome.OutOfSpace
            }

            TvRouteStatus.ERR_INVALID_ARG -> RoutingOutcome.InvalidInput
            TvRouteStatus.ERR_OUT_OF_MEMORY,
            TvRouteStatus.ERR_IO,
            TvRouteStatus.ERR_CORRUPT_ARCHIVE,
            TvRouteStatus.ERR_NOT_FOUND,
            TvRouteStatus.ERR_INTERNAL,
            -> {
                emitDiagnostic("Routing failed: status=${response.status}")
                RoutingOutcome.EngineError(response.status)
            }
        }
    }

    private fun closeLocked() {
        val current = actorHandle
        if (current > 0L) {
            actorHandle = 0L
            bridge.closeActor(current)
        }
    }

    private fun emitDiagnostic(message: String) {
        onDiagnostic?.invoke(redactor.redactMessage(message))
    }

    companion object {
        const val DEFAULT_SEARCH_CUTOFF_METERS: Double = 500.0
        const val MAX_SEARCH_CUTOFF_METERS: Double = 500.0
        const val DEFAULT_STEPS_FACTOR: Double = 50.0
        const val DEFAULT_ROUTE_NAME: String = "Offline Route"
    }
}
