package com.traverse.adapters.nativebridge

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.Route
import com.traverse.domain.model.RouteManeuver
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.quest.CheckedBicycleRoute
import com.traverse.domain.quest.CheckedBicycleRouting
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.traverse.domain.ports.RouteRevision
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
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

sealed interface RoutingCandidatesOutcome {
    data class Success(
        val primary: RoutingOutcome.Success,
        val alternates: List<RoutingOutcome.Success> = emptyList(),
    ) : RoutingCandidatesOutcome

    data object NoSuitableEdges : RoutingCandidatesOutcome

    data object NoPath : RoutingCandidatesOutcome

    data object EpochMismatch : RoutingCandidatesOutcome

    data object OutOfSpace : RoutingCandidatesOutcome

    data object ActorClosed : RoutingCandidatesOutcome

    data object InvalidInput : RoutingCandidatesOutcome

    data class EngineError(val status: TvRouteStatus) : RoutingCandidatesOutcome
}

class NativeRoutingAdapter(
    private val bridge: NativeRoutingBridge,
    private val clock: Clock,
    private val uuidGenerator: UuidV7Generator,
    private val redactor: RedactorPort,
    private val searchCutoffMeters: Double = DEFAULT_SEARCH_CUTOFF_METERS,
    private val stepsFactor: Double = DEFAULT_STEPS_FACTOR,
    private val onDiagnostic: ((String) -> Unit)? = null,
) : CheckedBicycleRouting {
    private val actorRevision = RouteRevision()
    val graphChanges = actorRevision.changes
    fun bindRouteChanges(serialize: (() -> Unit) -> Unit) = actorRevision.bind(serialize)
    val graphRevision: Long get() = actorRevision.value

    private val mutex = Mutex()
    private var actorHandle: Long = 0L
    private var defaultCosting: TvRouteCosting = TvRouteCosting.BICYCLE
    private var defaultLanguage: String = DEFAULT_LANGUAGE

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
        actorRevision.advance()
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

    suspend fun setDefaultLanguage(language: String) = mutex.withLock {
        defaultLanguage = language.trim().ifEmpty { DEFAULT_LANGUAGE }
    }

    suspend fun currentDefaultLanguage(): String = mutex.withLock { defaultLanguage }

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

    suspend fun revalidateIndexed(archive: BicycleArchive, revision: Long): Boolean = mutex.withLock {
        currentCoroutineContext().ensureActive()
        val valid = graphRevision == revision && actorHandle > 0 && bridge.validateIndexed(actorHandle, archive, true)
        currentCoroutineContext().ensureActive()
        valid
    }

    fun indexedStillCurrent(archive: BicycleArchive, revision: Long): Boolean =
        tryIndexedCheck(archive, revision) == true

    // A missed tryLock carries no evidence about the files. Admission still requires a positive check.
    internal fun tryIndexedCheck(archive: BicycleArchive, revision: Long): Boolean? {
        if (graphRevision != revision) return false
        if (!mutex.tryLock()) return null
        return try {
            graphRevision == revision && actorHandle > 0 && bridge.validateIndexed(actorHandle, archive, false)
        } finally {
            mutex.unlock()
        }
    }

    fun indexedRoutes(archive: BicycleArchive): CheckedBicycleRouting {
        val expected = graphRevision
        return object : CheckedBicycleRouting by this@NativeRoutingAdapter {
            override suspend fun computeCheckedRoute(
                waypoints: List<GeoCoordinate>,
                profile: BikeValhallaProfile,
                preferences: RoutingPreferences,
            ): CheckedBicycleRoute? = solveChecked(waypoints, profile, preferences, archive, expected)
        }
    }

    override suspend fun computeCheckedRoute(
        waypoints: List<GeoCoordinate>,
        profile: BikeValhallaProfile,
        preferences: RoutingPreferences,
    ): CheckedBicycleRoute? = solveChecked(waypoints, profile, preferences, null, graphRevision)

    private suspend fun solveChecked(
        waypoints: List<GeoCoordinate>,
        profile: BikeValhallaProfile,
        preferences: RoutingPreferences,
        archive: BicycleArchive?,
        expected: Long,
    ): CheckedBicycleRoute? = mutex.withLock {
        if (expected != graphRevision || actorHandle <= 0 || waypoints.size !in 2..50) return@withLock null
        val options = NativeRouteOptionsV3(
            NativeRouteOptionsV2(
                costing = TvRouteCosting.fromBikeProfile(profile),
                roadPreference = TvRouteRoadPreference.fromCode(preferences.roadPreference.code),
                optimizationMode = TvRouteOptimizationMode.fromCode(preferences.optimization.code),
                searchCutoffMeters = searchCutoffMeters, stepsFactor = stepsFactor,
            ),
            TvRouteLanguage.fromLanguageTag(defaultLanguage),
        )
        currentCoroutineContext().ensureActive()
        val checked = if (archive == null) bridge.routeChecked(actorHandle, waypoints, options)
        else bridge.routeIndexed(actorHandle, waypoints, options, archive)
        if (checked == null) return@withLock null
        currentCoroutineContext().ensureActive()
        if (checked.response.status != TvRouteStatus.OK) return@withLock null
        val route = toRouteSuccess(checked.response, DEFAULT_ROUTE_NAME)?.route ?: return@withLock null
        CheckedBicycleRoute(route, checked.evidence)
    }

    override suspend fun computeRouteWithPreferences(
        waypoints: List<GeoCoordinate>,
        profile: BikeValhallaProfile,
        preferences: RoutingPreferences,
        maxAlternates: Int,
    ): ComputedRouteCandidates? = computeRouteWithPreferencesInternal(
        waypoints = waypoints,
        profile = profile,
        preferences = preferences,
        maxAlternates = maxAlternates,
        language = null,
    )

    suspend fun computeRouteWithPreferences(
        waypoints: List<GeoCoordinate>,
        profile: BikeValhallaProfile,
        preferences: RoutingPreferences,
        maxAlternates: Int = 0,
        language: String,
    ): ComputedRouteCandidates? = computeRouteWithPreferencesInternal(
        waypoints = waypoints,
        profile = profile,
        preferences = preferences,
        maxAlternates = maxAlternates,
        language = language,
    )

    private suspend fun computeRouteWithPreferencesInternal(
        waypoints: List<GeoCoordinate>,
        profile: BikeValhallaProfile,
        preferences: RoutingPreferences,
        maxAlternates: Int,
        language: String?,
    ): ComputedRouteCandidates? {
        val nativeRoadPref = when (preferences.roadPreference) {
            RoadPreference.BIKE_PATHS_QUIET -> TvRouteRoadPreference.BIKE_PATHS_QUIET
            RoadPreference.ROADS_FAST -> TvRouteRoadPreference.FAST_ROADS
            RoadPreference.MIXED_TRAILS -> TvRouteRoadPreference.MIXED_TRAILS
        }
        val nativeOptMode = when (preferences.optimization) {
            RouteOptimization.FASTEST -> TvRouteOptimizationMode.FASTEST
            RouteOptimization.FLATTEST -> TvRouteOptimizationMode.FLATTEST
            RouteOptimization.MORE_FOG -> TvRouteOptimizationMode.MORE_FOG
        }
        return when (
            val outcome = computeRouteCandidatesDetailed(
                waypoints = waypoints,
                costing = TvRouteCosting.fromBikeProfile(profile),
                roadPreference = nativeRoadPref,
                optimizationMode = nativeOptMode,
                maxAlternates = maxAlternates,
                language = language,
            )
        ) {
            is RoutingCandidatesOutcome.Success -> ComputedRouteCandidates(
                primary = outcome.primary.route,
                alternates = outcome.alternates.map { it.route },
            )

            RoutingCandidatesOutcome.NoSuitableEdges,
            RoutingCandidatesOutcome.NoPath,
            RoutingCandidatesOutcome.EpochMismatch,
            RoutingCandidatesOutcome.OutOfSpace,
            RoutingCandidatesOutcome.ActorClosed,
            RoutingCandidatesOutcome.InvalidInput,
            is RoutingCandidatesOutcome.EngineError,
            -> null
        }
    }

    suspend fun computeRouteCandidates(
        waypoints: List<GeoCoordinate>,
        profile: BikeValhallaProfile,
        roadPreference: TvRouteRoadPreference = TvRouteRoadPreference.BIKE_PATHS_QUIET,
        optimizationMode: TvRouteOptimizationMode = TvRouteOptimizationMode.FASTEST,
        maxAlternates: Int = 0,
        routeName: String = DEFAULT_ROUTE_NAME,
        language: String? = null,
    ): List<Route>? =
        when (
            val outcome = computeRouteCandidatesDetailed(
                waypoints = waypoints,
                routeName = routeName,
                costing = TvRouteCosting.fromBikeProfile(profile),
                roadPreference = roadPreference,
                optimizationMode = optimizationMode,
                maxAlternates = maxAlternates,
                language = language,
            )
        ) {
            is RoutingCandidatesOutcome.Success ->
                buildList(1 + outcome.alternates.size) {
                    add(outcome.primary.route)
                    outcome.alternates.forEach { add(it.route) }
                }

            RoutingCandidatesOutcome.NoSuitableEdges,
            RoutingCandidatesOutcome.NoPath,
            RoutingCandidatesOutcome.EpochMismatch,
            RoutingCandidatesOutcome.OutOfSpace,
            RoutingCandidatesOutcome.ActorClosed,
            RoutingCandidatesOutcome.InvalidInput,
            is RoutingCandidatesOutcome.EngineError,
            -> null
        }

    suspend fun computeRouteCandidatesDetailed(
        waypoints: List<GeoCoordinate>,
        routeName: String = DEFAULT_ROUTE_NAME,
        costing: TvRouteCosting? = null,
        roadPreference: TvRouteRoadPreference = TvRouteRoadPreference.BIKE_PATHS_QUIET,
        optimizationMode: TvRouteOptimizationMode = TvRouteOptimizationMode.FASTEST,
        maxAlternates: Int = 0,
        language: String? = null,
    ): RoutingCandidatesOutcome = mutex.withLock {
        if (waypoints.size < 2 || routeName.isBlank() ||
            maxAlternates !in 0..NativeRouteOptionsV2.MAX_ALTERNATES
        ) {
            return@withLock RoutingCandidatesOutcome.InvalidInput
        }
        val handle = actorHandle
        if (handle <= 0L) {
            return@withLock RoutingCandidatesOutcome.ActorClosed
        }
        val optionsV2 = NativeRouteOptionsV2(
            costing = costing ?: defaultCosting,
            roadPreference = roadPreference,
            optimizationMode = optimizationMode,
            searchCutoffMeters = searchCutoffMeters,
            stepsFactor = stepsFactor,
            maxAlternates = maxAlternates,
        )
        val resolvedLang = TvRouteLanguage.fromLanguageTag(language ?: defaultLanguage)
        val optionsV3 = NativeRouteOptionsV3(base = optionsV2, language = resolvedLang)

        val response = if (maxAlternates == 0) {
            val v3Primary = bridge.routeV3(
                actorHandle = handle,
                waypoints = waypoints,
                options = optionsV3,
            )
            if (v3Primary != null) {
                NativeRouteCandidatesResponse(
                    status = v3Primary.status,
                    primary = v3Primary,
                    alternates = emptyList(),
                )
            } else {
                bridge.routeV2(
                    actorHandle = handle,
                    waypoints = waypoints,
                    options = optionsV2,
                )
            }
        } else {
            val v2 = bridge.routeV2(
                actorHandle = handle,
                waypoints = waypoints,
                options = optionsV2,
            )
            if (v2.status == TvRouteStatus.OK && v2.primary.maneuvers.isEmpty()) {
                val v3Primary = bridge.routeV3(
                    actorHandle = handle,
                    waypoints = waypoints,
                    options = optionsV3.copy(base = optionsV2.copy(maxAlternates = 0)),
                )
                if (v3Primary != null && v3Primary.status == TvRouteStatus.OK && v3Primary.polyline6.isNotBlank()) {
                    v2.copy(primary = v3Primary)
                } else {
                    v2
                }
            } else {
                v2
            }
        }
        when (response.status) {
            TvRouteStatus.OK -> {
                val primarySuccess = toRouteSuccess(response.primary, routeName)
                if (primarySuccess == null) {
                    emitDiagnostic("Routing actor returned invalid v2 primary payload")
                    RoutingCandidatesOutcome.EngineError(TvRouteStatus.ERR_INTERNAL)
                } else {
                    val altSuccesses = response.alternates.mapIndexedNotNull { idx, alt ->
                        toRouteSuccess(alt, "$routeName (${idx + 2})")
                    }
                    RoutingCandidatesOutcome.Success(
                        primary = primarySuccess,
                        alternates = altSuccesses,
                    )
                }
            }

            TvRouteStatus.ERR_NO_SUITABLE_EDGES -> {
                emitDiagnostic("Routing v2 failed: TV_ROUTE_ERR_NO_SUITABLE_EDGES(171)")
                RoutingCandidatesOutcome.NoSuitableEdges
            }

            TvRouteStatus.ERR_NO_PATH -> RoutingCandidatesOutcome.NoPath
            TvRouteStatus.ERR_EPOCH_MISMATCH -> {
                emitDiagnostic("Routing v2 failed: TV_ROUTE_ERR_EPOCH_MISMATCH")
                RoutingCandidatesOutcome.EpochMismatch
            }

            TvRouteStatus.ERR_ENOSPC -> {
                emitDiagnostic("Routing v2 failed: TV_ROUTE_ERR_ENOSPC")
                RoutingCandidatesOutcome.OutOfSpace
            }

            TvRouteStatus.ERR_INVALID_ARG -> RoutingCandidatesOutcome.InvalidInput
            TvRouteStatus.ERR_OUT_OF_MEMORY,
            TvRouteStatus.ERR_IO,
            TvRouteStatus.ERR_CORRUPT_ARCHIVE,
            TvRouteStatus.ERR_NOT_FOUND,
            TvRouteStatus.ERR_INTERNAL,
            -> {
                emitDiagnostic("Routing v2 failed: status=${response.status}")
                RoutingCandidatesOutcome.EngineError(response.status)
            }
        }
    }

    private fun toRouteSuccess(
        response: NativeRouteResponse,
        routeName: String,
    ): RoutingOutcome.Success? {
        if (response.polyline6.isBlank() ||
            !response.distanceMeters.isFinite() ||
            response.distanceMeters < 0.0
        ) {
            return null
        }
        val domainManeuvers = mapNativeManeuvers(response.polyline6, response.maneuvers)
        return RoutingOutcome.Success(
            route = Route(
                id = uuidGenerator.next(),
                name = routeName,
                encodedPolyline = response.polyline6,
                polylinePrecision = Route.DEFAULT_POLYLINE_PRECISION,
                distanceMeters = response.distanceMeters,
                createdAtMs = clock.nowEpochMs().coerceAtLeast(0L),
                maneuvers = domainManeuvers,
            ),
            durationSeconds = response.durationSeconds.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            maxSnapDistanceMeters = response.maxSnapDistanceMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            tilesTraversed = response.tilesTraversed.coerceAtLeast(0),
        )
    }

    private fun mapNativeManeuvers(
        polyline6: String,
        nativeManeuvers: List<NativeRouteManeuver>,
    ): List<RouteManeuver> {
        if (nativeManeuvers.isEmpty()) return emptyList()
        val decodedPoints = QuestRouteMetricsCalculator.decodePolyline(
            encoded = polyline6,
            precision = Route.DEFAULT_POLYLINE_PRECISION,
        )
        return nativeManeuvers.map { m ->
            val beginIdx = m.beginShapeIndex.coerceAtLeast(0)
            val endIdx = m.endShapeIndex.coerceAtLeast(beginIdx)
            val lengthMeters = m.lengthMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val timeSeconds = m.timeSeconds.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            RouteManeuver(
                type = OdinManeuverType.fromValhallaCode(m.typeCode),
                beginShapeIndex = beginIdx,
                endShapeIndex = endIdx,
                roundaboutExitCount = m.roundaboutExitCount.coerceAtLeast(0),
                lengthMeters = lengthMeters,
                timeSeconds = timeSeconds,
                streetName = m.streetName.trim().takeIf { it.isNotEmpty() },
                verbalInstruction = m.instruction.trim().takeIf { it.isNotEmpty() },
                coordinate = decodedPoints.getOrNull(beginIdx),
            )
        }
    }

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
                            maneuvers = mapNativeManeuvers(response.polyline6, response.maneuvers),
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
            actorRevision.advance()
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
        const val DEFAULT_LANGUAGE: String = "ru"
    }
}
