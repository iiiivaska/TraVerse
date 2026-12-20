package com.traverse.presentation.atlas

import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.Route
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.ExactWaypointRoutePlanner
import com.traverse.domain.quest.FogLoopStrategy
import com.traverse.domain.quest.LoopDistancePreset
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.quest.RideableHexSnapshot
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SmartLoopAndExactWaypointViewModelTest {
    private val riderId = UuidV7.generate(1_765_100_000_000L)
    private val moscowBBox = RegionBBox(
        minLat = 55.60,
        maxLat = 55.90,
        minLon = 37.35,
        maxLon = 37.85,
    )

    private fun moscowPack(isHomePack: Boolean = true): RegionPack = RegionPack(
        packId = "ru-mow-moscow",
        name = "Москва",
        packVersion = "2026.12",
        graphEpochId = "epoch-1",
        hexDenominatorVersion = 1,
        valhallaTileIds = listOf("0/000"),
        totalRideableHexCount = 500L,
        sizeBytes = 12_000_000L,
        isDownloaded = true,
        isHomePack = isHomePack,
    )

    private fun spbPack(): RegionPack = RegionPack(
        packId = "ru-spe-spb",
        name = "Санкт-Петербург",
        packVersion = "2026.12",
        graphEpochId = "epoch-1",
        hexDenominatorVersion = 1,
        valhallaTileIds = listOf("0/001"),
        totalRideableHexCount = 400L,
        sizeBytes = 10_000_000L,
        isDownloaded = true,
        isHomePack = false,
    )

    private data class RecordedPrefCall(
        val waypoints: List<GeoCoordinate>,
        val profile: BikeValhallaProfile,
        val preferences: RoutingPreferences,
        val maxAlternates: Int,
    )

    private class RecordingPreferencesRoutingEngine(
        var handler: suspend (
            waypoints: List<GeoCoordinate>,
            profile: BikeValhallaProfile,
            preferences: RoutingPreferences,
            maxAlternates: Int,
        ) -> ComputedRouteCandidates? = { _, _, _, _ -> null },
    ) : RoutingEnginePort {
        val calls = mutableListOf<RecordedPrefCall>()

        override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? =
            computeRouteWithPreferences(
                waypoints = waypoints,
                profile = BikeValhallaProfile.CITY,
                preferences = RoutingPreferences.DEFAULT,
                maxAlternates = 0,
            )?.primary

        override suspend fun computeRouteForProfile(
            waypoints: List<GeoCoordinate>,
            profile: BikeValhallaProfile,
        ): Route? =
            computeRouteWithPreferences(
                waypoints = waypoints,
                profile = profile,
                preferences = RoutingPreferences.DEFAULT,
                maxAlternates = 0,
            )?.primary

        override suspend fun computeRouteWithPreferences(
            waypoints: List<GeoCoordinate>,
            profile: BikeValhallaProfile,
            preferences: RoutingPreferences,
            maxAlternates: Int,
        ): ComputedRouteCandidates? {
            calls.add(RecordedPrefCall(waypoints, profile, preferences, maxAlternates))
            return handler(waypoints, profile, preferences, maxAlternates)
        }
    }

    private fun encodePolyline6(points: List<GeoCoordinate>): String {
        var lastLat = 0L
        var lastLon = 0L
        val out = StringBuilder()
        fun writeSigned(v: Long) {
            var value = if (v < 0) (v shl 1).inv() else (v shl 1)
            while (value >= 0x20L) {
                out.append(((0x20L or (value and 0x1FL)) + 63L).toInt().toChar())
                value = value ushr 5
            }
            out.append((value + 63L).toInt().toChar())
        }
        for (p in points) {
            val lat = (p.latDeg * 1_000_000.0).roundToLong()
            val lon = (p.lonDeg * 1_000_000.0).roundToLong()
            writeSigned(lat - lastLat)
            writeSigned(lon - lastLon)
            lastLat = lat
            lastLon = lon
        }
        return out.toString()
    }

    private fun routeFromPoints(
        name: String,
        points: List<GeoCoordinate>,
        distanceMeters: Double,
        idSeed: Long = 1_765_100_001_000L,
    ): Route = Route(
        id = UuidV7.generate(idSeed),
        name = name,
        encodedPolyline = encodePolyline6(points),
        polylinePrecision = 6,
        distanceMeters = distanceMeters,
        createdAtMs = idSeed,
    )

    private fun syntheticCellFor(coord: GeoCoordinate): HexId {
        val latBucket = ((coord.latDeg - 55.0) * 500.0).roundToLong().coerceIn(0L, 4_095L)
        val lonBucket = ((coord.lonDeg - 37.0) * 500.0).roundToLong().coerceIn(0L, 4_095L)
        return HexId(0x8a11aa000000000L or (latBucket shl 16) or lonBucket)
    }

    @Test
    fun exactWaypointsPreserveExactCoordinatesSupportOneToEightPinsUndoMoveLoopAndGpx() = runTest {
        val storage = FakeStoragePort().apply { saveRegionPack(moscowPack()) }
        var routeSeq = 0L
        val routing = RecordingPreferencesRoutingEngine { waypoints, _, _, _ ->
            routeSeq++
            ComputedRouteCandidates(
                primary = routeFromPoints(
                    name = "Exact $routeSeq",
                    points = waypoints,
                    distanceMeters = waypoints.size * 1_800.0,
                    idSeed = 1_765_100_010_000L + routeSeq,
                ),
            )
        }
        val riderOrigin = GeoCoordinate(55.751234, 37.618423)
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = storage,
                routingEngine = routing,
                redactor = FakeRedactorPort(),
                scope = scope,
                cellResolver = ::syntheticCellFor,
                elevationResolver = { _, _ -> 142.0 },
                clock = FakeClock(1_765_100_000_000L),
            )
            vm.onIntent(AtlasMapIntent.Load)
            vm.onIntent(AtlasMapIntent.EnterExactRouteBuilder)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isExactRouteBuilderActive)
            assertFalse(vm.uiState.value.canUndoWaypoint)

            // Place 8 exact pins — verify ZERO H3-center snapping (exact coordinates reach RoutingEnginePort)
            val pins = (1..8).map { i ->
                GeoCoordinate(55.750123 + i * 0.008111, 37.610456 + i * 0.009222)
            }
            for ((idx, pin) in pins.withIndex()) {
                vm.onIntent(
                    AtlasMapIntent.TapMapForExactWaypoint(
                        coordinate = pin,
                        hitRadiusMeters = 20.0,
                        riderOrigin = riderOrigin,
                        packBBox = moscowBBox,
                        regionName = "Москва",
                    ),
                )
                advanceUntilIdle()
                assertEquals(idx + 1, vm.uiState.value.exactWaypoints.size)
                assertEquals(pin, vm.uiState.value.exactWaypoints.last().coordinate)
                assertEquals(pin, routing.calls.last().waypoints.last())
                assertTrue(vm.uiState.value.canUndoWaypoint)
                assertNotNull(vm.uiState.value.plannedRoute)
                assertTrue(vm.uiState.value.predictedNewHexIds.isNotEmpty())
            }

            // 9th pin rejected with LIMIT_REACHED
            val callsBeforeNinth = routing.calls.size
            vm.onIntent(
                AtlasMapIntent.TapMapForExactWaypoint(
                    coordinate = GeoCoordinate(55.88, 37.80),
                    hitRadiusMeters = 20.0,
                    riderOrigin = riderOrigin,
                    packBBox = moscowBBox,
                    regionName = "Москва",
                ),
            )
            advanceUntilIdle()
            assertEquals(8, vm.uiState.value.exactWaypoints.size)
            assertEquals(ManualRouteBuilderStatus.LIMIT_REACHED, vm.uiState.value.manualRouteBuilderStatus)
            assertEquals(callsBeforeNinth, routing.calls.size)

            // Outside pack rejected
            vm.onIntent(
                AtlasMapIntent.TapMapForExactWaypoint(
                    coordinate = GeoCoordinate(59.93, 30.33),
                    hitRadiusMeters = 20.0,
                    riderOrigin = riderOrigin,
                    packBBox = moscowBBox,
                ),
            )
            assertEquals(ManualRouteBuilderStatus.OUTSIDE_REGION_PACK, vm.uiState.value.manualRouteBuilderStatus)

            // Tap within hitRadius of pin #8 removes it
            vm.onIntent(
                AtlasMapIntent.TapMapForExactWaypoint(
                    coordinate = pins[7],
                    hitRadiusMeters = 30.0,
                    riderOrigin = riderOrigin,
                    packBBox = moscowBBox,
                ),
            )
            advanceUntilIdle()
            assertEquals(7, vm.uiState.value.exactWaypoints.size)

            // Undo restores pin #8
            vm.onIntent(AtlasMapIntent.UndoExactWaypoint)
            advanceUntilIdle()
            assertEquals(8, vm.uiState.value.exactWaypoints.size)
            assertEquals(pins[7], vm.uiState.value.exactWaypoints.last().coordinate)

            // Move pin #1 to an exact coordinate and verify drag updates in-place
            val pin1Id = vm.uiState.value.exactWaypoints.first().id
            val draggedCoord = GeoCoordinate(55.762345, 37.627891)
            vm.onIntent(AtlasMapIntent.MoveExactWaypoint(id = pin1Id, coordinate = draggedCoord))
            advanceUntilIdle()
            assertEquals(draggedCoord, vm.uiState.value.exactWaypoints.first().coordinate)
            assertEquals(draggedCoord, routing.calls.last().waypoints[1])

            // Remove pin #2 explicitly
            val pin2Id = vm.uiState.value.exactWaypoints[1].id
            vm.onIntent(AtlasMapIntent.RemoveExactWaypoint(id = pin2Id))
            advanceUntilIdle()
            assertEquals(7, vm.uiState.value.exactWaypoints.size)
            assertTrue(vm.uiState.value.exactWaypoints.none { it.id == pin2Id })

            // Toggle Return-to-Origin appends riderOrigin at end of Valhalla waypoints
            vm.onIntent(AtlasMapIntent.ToggleExactRouteReturnToOrigin)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.exactRouteReturnToOrigin)
            assertEquals(riderOrigin, routing.calls.last().waypoints.first())
            assertEquals(riderOrigin, routing.calls.last().waypoints.last())

            // Export GPX writes exact dragged pin coordinates (<wpt>)
            vm.onIntent(AtlasMapIntent.ExportManualRouteGpx(metadataDescription = "Exact pins"))
            val gpx = assertNotNull(vm.uiState.value.exportedManualRouteGpx)
            assertTrue(gpx.contains("<wpt lat=\"55.762345\" lon=\"37.627891\">"))
            assertTrue(gpx.contains("<name>Точка 1</name>"))

            // Exit builder with locked route preserves plannedRoute
            vm.onIntent(AtlasMapIntent.ExitExactRouteBuilder)
            assertFalse(vm.uiState.value.isExactRouteBuilderActive)
            assertNotNull(vm.uiState.value.plannedRoute)

            // ClearExactRoute wipes pins, undo stack, predicted hexes, and route
            vm.onIntent(AtlasMapIntent.ClearExactRoute)
            assertTrue(vm.uiState.value.exactWaypoints.isEmpty())
            assertFalse(vm.uiState.value.canUndoWaypoint)
            assertFalse(vm.uiState.value.exactRouteReturnToOrigin)
            assertNull(vm.uiState.value.plannedRoute)
            assertTrue(vm.uiState.value.predictedNewHexIds.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rapidExactPinDragCancelsPreviousJobAndDiscardsStaleNonCancellableResult() = runTest {
        val riderOrigin = GeoCoordinate(55.7500, 37.6100)
        val initialPin = GeoCoordinate(55.7600, 37.6200)
        val midDragPin = GeoCoordinate(55.7700, 37.6300)
        val finalDragPin = GeoCoordinate(55.7800, 37.6400)

        val staleGate = CompletableDeferred<ComputedRouteCandidates?>()
        val staleRoute = routeFromPoints("Stale Drag Route", listOf(riderOrigin, midDragPin), 2_200.0, 1_765_100_020_000L)
        val freshRoute = routeFromPoints("Final Drag Route", listOf(riderOrigin, finalDragPin), 3_400.0, 1_765_100_021_000L)

        var callNum = 0
        val routing = RecordingPreferencesRoutingEngine { waypoints, _, _, _ ->
            callNum++
            when (callNum) {
                1 -> ComputedRouteCandidates(routeFromPoints("Initial", waypoints, 1_500.0, 1_765_100_019_000L))
                2 -> withContext(NonCancellable) { staleGate.await() }
                else -> ComputedRouteCandidates(freshRoute)
            }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = FakeStoragePort(),
                routingEngine = routing,
                redactor = FakeRedactorPort(),
                scope = scope,
                cellResolver = ::syntheticCellFor,
            )
            vm.onIntent(AtlasMapIntent.EnterExactRouteBuilder)
            vm.onIntent(
                AtlasMapIntent.TapMapForExactWaypoint(
                    coordinate = initialPin,
                    riderOrigin = riderOrigin,
                    packBBox = moscowBBox,
                ),
            )
            advanceUntilIdle()
            val pinId = vm.uiState.value.exactWaypoints.single().id

            // First drag starts slow non-cancellable computation
            vm.onIntent(AtlasMapIntent.MoveExactWaypoint(id = pinId, coordinate = midDragPin))
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isRoutingInProgress)

            // Second rapid drag supersedes the first
            vm.onIntent(AtlasMapIntent.MoveExactWaypoint(id = pinId, coordinate = finalDragPin))
            advanceUntilIdle()
            assertEquals(freshRoute, vm.uiState.value.plannedRoute)
            assertFalse(vm.uiState.value.isRoutingInProgress)

            // Stale first drag resolves late — MUST NOT overwrite freshRoute
            staleGate.complete(ComputedRouteCandidates(staleRoute))
            advanceUntilIdle()
            assertEquals(freshRoute, vm.uiState.value.plannedRoute)
            assertEquals(finalDragPin, vm.uiState.value.exactWaypoints.single().coordinate)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun routingPreferencesFlattestUsesDemTieBreakAndMoreFogUsesTvhxCorridorDetour() = runTest {
        val storage = FakeStoragePort().apply { saveRegionPack(moscowPack()) }
        val start = GeoCoordinate(55.7500, 37.6000)
        val end = GeoCoordinate(55.7500, 37.6400) // ~2.5 km east leg (>= 1.2 km)

        // Steep primary vs flat alternate for FLATTEST
        val steepPrimary = routeFromPoints(
            name = "Steep Primary",
            points = listOf(start, GeoCoordinate(55.7550, 37.6200), end),
            distanceMeters = 2_600.0,
            idSeed = 1_765_100_030_000L,
        )
        val flatAlternate = routeFromPoints(
            name = "Flat Alternate",
            points = listOf(start, GeoCoordinate(55.7450, 37.6200), end),
            distanceMeters = 2_800.0,
            idSeed = 1_765_100_031_000L,
        )

        // Unexplored TVHX corridor cluster slightly north of the leg for MORE_FOG detour
        val corridorCoords = listOf(
            GeoCoordinate(55.7545, 37.6190),
            GeoCoordinate(55.7548, 37.6200),
            GeoCoordinate(55.7546, 37.6210),
        )
        val corridorHexMap = corridorCoords.mapIndexed { idx, pt ->
            HexId(0x8a11aa688100000L + idx.toLong()) to pt
        }.toMap()
        val sortedIds = corridorHexMap.keys.map { it.raw }.sortedWith { a, b ->
            a.toULong().compareTo(b.toULong())
        }.toLongArray()
        val snapshot = RideableHexSnapshot(
            sortedH3Ids = sortedIds,
            elevationsMeters = ShortArray(sortedIds.size) { 140 },
        )

        val fogDetourRoute = routeFromPoints(
            name = "Fog Detour Route",
            points = listOf(
                start,
                GeoCoordinate(55.7545, 37.6100),
                GeoCoordinate(55.7548, 37.6200),
                GeoCoordinate(55.7546, 37.6300),
                end,
            ),
            distanceMeters = 3_050.0, // <= 1.30 * 2600 = 3380m
            idSeed = 1_765_100_032_000L,
        )

        val routing = RecordingPreferencesRoutingEngine { waypoints, _, preferences, _ ->
            when {
                preferences.optimization == RouteOptimization.FLATTEST ->
                    ComputedRouteCandidates(primary = steepPrimary, alternates = listOf(flatAlternate))

                preferences.optimization == RouteOptimization.MORE_FOG && waypoints.size == 3 ->
                    ComputedRouteCandidates(primary = fogDetourRoute)

                else ->
                    ComputedRouteCandidates(primary = steepPrimary)
            }
        }

        // Already unlock cells along steepPrimary so fogDetourRoute clearly wins on newHexCount
        val unlockedOnDirect = ExactWaypointRoutePlanner.predictNewHexIds(
            route = steepPrimary,
            cellResolver = { lat, lon -> syntheticCellFor(GeoCoordinate(lat, lon)) },
        )
        storage.saveRide(
            Ride(
                id = UuidV7.generate(1_765_100_029_000L),
                riderId = riderId,
                startedAtMs = 1_765_100_029_000L,
                endedAtMs = 1_765_100_029_500L,
                distanceMeters = 2_500.0,
                startH3Res8 = HexId(0x8828308281fffffL),
                unlockedHexIds = unlockedOnDirect,
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = storage,
                routingEngine = routing,
                redactor = FakeRedactorPort(),
                scope = scope,
                cellResolver = ::syntheticCellFor,
                hexCenterResolver = { id -> corridorHexMap[id] },
                elevationResolver = { lat, _ -> if (lat > 55.751) 320.0 else 120.0 },
                rideableHexSnapshotProvider = { packId -> if (packId == "ru-mow-moscow") snapshot else null },
            )
            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()

            vm.onIntent(AtlasMapIntent.EnterExactRouteBuilder)
            vm.onIntent(
                AtlasMapIntent.TapMapForExactWaypoint(
                    coordinate = end,
                    riderOrigin = start,
                    packBBox = moscowBBox,
                    regionName = "Москва",
                ),
            )
            advanceUntilIdle()
            assertEquals(steepPrimary, vm.uiState.value.plannedRoute)

            // Switch to FLATTEST -> requests maxAlternates=2 and picks flatAlternate via DEM tie-break!
            vm.onIntent(
                AtlasMapIntent.SetRoutingPreferences(
                    RoutingPreferences(
                        roadPreference = RoadPreference.ROADS_FAST,
                        optimization = RouteOptimization.FLATTEST,
                    ),
                ),
            )
            advanceUntilIdle()
            assertEquals(flatAlternate, vm.uiState.value.plannedRoute)
            assertEquals(2, routing.calls.last().maxAlternates)
            assertEquals(RoadPreference.ROADS_FAST, routing.calls.last().preferences.roadPreference)

            // Switch to MORE_FOG -> runs 1-via TVHX corridor detour and adopts higher newHexCount route!
            vm.onIntent(
                AtlasMapIntent.SetRoutingPreferences(
                    RoutingPreferences(
                        roadPreference = RoadPreference.MIXED_TRAILS,
                        optimization = RouteOptimization.MORE_FOG,
                    ),
                ),
            )
            advanceUntilIdle()
            assertEquals(fogDetourRoute, vm.uiState.value.plannedRoute)
            assertTrue(routing.calls.any { it.preferences.optimization == RouteOptimization.MORE_FOG && it.waypoints.size == 3 })
            assertTrue(vm.uiState.value.predictedNewHexIds.isNotEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun smartFogLoopRespectsFreeQuotaDoesNotConsumeOnFailureAndEnforcesPaywall() = runTest {
        val clock = FakeClock(1_765_100_000_000L)
        val engine = EntitlementEngine(clock)
        val storage = FakeStoragePort().apply {
            saveRegionPack(moscowPack(isHomePack = true))
            saveRegionPack(spbPack())
            saveQuotaState(QuotaState(homeRegionPackId = "ru-mow-moscow"))
        }

        val origin = GeoCoordinate(55.75, 37.60)
        var shouldFailRouting = true
        var loopSeq = 0L
        val routing = RecordingPreferencesRoutingEngine { waypoints, _, _, _ ->
            if (shouldFailRouting) return@RecordingPreferencesRoutingEngine null
            loopSeq++
            ComputedRouteCandidates(
                primary = routeFromPoints(
                    name = "Smart Loop $loopSeq",
                    points = waypoints,
                    distanceMeters = 15_200.0,
                    idSeed = 1_765_100_050_000L + loopSeq,
                ),
            )
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = storage,
                routingEngine = routing,
                redactor = FakeRedactorPort(),
                scope = scope,
                cellResolver = ::syntheticCellFor,
                elevationResolver = { _, _ -> 140.0 },
                entitlementEngine = engine,
                clock = clock,
            )
            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()
            assertEquals(3, vm.uiState.value.remainingFreeSmartQuests)

            // 1. Failed Valhalla routing MUST NOT consume Free quota (ADR-004 §2.3)
            vm.onIntent(
                AtlasMapIntent.GenerateSmartFogLoop(
                    riderOrigin = origin,
                    packBBox = moscowBBox,
                    regionName = "Москва",
                ),
            )
            advanceUntilIdle()
            assertNull(vm.uiState.value.plannedRoute)
            assertEquals(3, vm.uiState.value.remainingFreeSmartQuests)
            assertFalse(vm.uiState.value.smartLoopPaywallRequired)
            assertTrue(storage.getQuotaState().smartQuestUsageEpochMs.isEmpty())

            // 2. Onboarding first quest succeeds without consuming monthly 3/3 counter
            shouldFailRouting = false
            vm.onIntent(
                AtlasMapIntent.GenerateSmartFogLoop(
                    riderOrigin = origin,
                    packBBox = moscowBBox,
                    regionName = "Москва",
                    isOnboardingFirstQuest = true,
                ),
            )
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.plannedRoute)
            assertNotNull(vm.uiState.value.plannedRouteMetrics)
            assertNotNull(vm.uiState.value.smartLoopSectorTitleRu)
            assertEquals(3, vm.uiState.value.remainingFreeSmartQuests)
            assertTrue(storage.getQuotaState().onboardingFirstQuestUsed)

            // 3. Preset & strategy selection + 3 valid Free loops consume 3 -> 2 -> 1 -> 0
            vm.onIntent(AtlasMapIntent.SetSmartLoopPreset(LoopDistancePreset.MEDIUM_30_KM))
            vm.onIntent(AtlasMapIntent.SetSmartLoopStrategy(FogLoopStrategy.FAST_RECON))
            assertEquals(LoopDistancePreset.MEDIUM_30_KM, vm.uiState.value.smartLoopPreset)
            assertEquals(FogLoopStrategy.FAST_RECON, vm.uiState.value.smartLoopStrategy)

            val sectorTitles = mutableListOf<String?>()
            repeat(3) { idx ->
                clock.advanceBy(60_000L)
                vm.onIntent(
                    AtlasMapIntent.GenerateSmartFogLoop(
                        shuffleNextSector = idx > 0,
                        riderOrigin = origin,
                        packBBox = moscowBBox,
                        regionName = "Москва",
                    ),
                )
                advanceUntilIdle()
                assertNotNull(vm.uiState.value.plannedRoute)
                assertEquals(2 - idx, vm.uiState.value.remainingFreeSmartQuests)
                assertFalse(vm.uiState.value.smartLoopPaywallRequired)
                sectorTitles.add(vm.uiState.value.smartLoopSectorTitleRu)
            }
            assertEquals(2, vm.uiState.value.smartLoopVariantIndex)
            assertNotEquals(sectorTitles[0], sectorTitles[1])

            // 4. 4th Free attempt triggers paywall without invoking Valhalla
            val callsBeforePaywall = routing.calls.size
            vm.onIntent(
                AtlasMapIntent.GenerateSmartFogLoop(
                    riderOrigin = origin,
                    packBBox = moscowBBox,
                    regionName = "Москва",
                ),
            )
            advanceUntilIdle()
            assertTrue(vm.uiState.value.smartLoopPaywallRequired)
            assertEquals(0, vm.uiState.value.remainingFreeSmartQuests)
            assertEquals(callsBeforePaywall, routing.calls.size)

            // 5. Switching to non-home pack on Free triggers paywall even with fresh quota
            storage.saveQuotaState(QuotaState(homeRegionPackId = "ru-mow-moscow"))
            vm.onIntent(AtlasMapIntent.SelectRegionPack("ru-spe-spb"))
            vm.onIntent(
                AtlasMapIntent.GenerateSmartFogLoop(
                    riderOrigin = GeoCoordinate(59.93, 30.33),
                    packBBox = RegionBBox(59.80, 60.10, 30.10, 30.60),
                    regionName = "Санкт-Петербург",
                ),
            )
            advanceUntilIdle()
            assertTrue(vm.uiState.value.smartLoopPaywallRequired)
            assertEquals(callsBeforePaywall, routing.calls.size)

            // 6. Pro entitlement unlocks unlimited loops in any pack with remainingFreeSmartQuests == null
            storage.saveEntitlementState(
                PersistedEntitlementState(
                    planType = PlanType.PRO_ANNUAL,
                    paidThroughEpochMs = clock.nowEpochMs() + 30L * EntitlementEngine.DAY_MS,
                    lastVerifiedOnlineEpochMs = clock.nowEpochMs(),
                ),
            )
            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()
            assertNull(vm.uiState.value.remainingFreeSmartQuests)

            vm.onIntent(AtlasMapIntent.SetSmartLoopPreset(LoopDistancePreset.LONG_50_KM))
            vm.onIntent(
                AtlasMapIntent.GenerateSmartFogLoop(
                    riderOrigin = GeoCoordinate(59.93, 30.33),
                    packBBox = RegionBBox(59.80, 60.10, 30.10, 30.60),
                    regionName = "Санкт-Петербург",
                ),
            )
            advanceUntilIdle()
            assertFalse(vm.uiState.value.smartLoopPaywallRequired)
            assertNull(vm.uiState.value.remainingFreeSmartQuests)
            assertNotNull(vm.uiState.value.plannedRoute)
            assertTrue(routing.calls.size > callsBeforePaywall)
        } finally {
            scope.cancel()
        }
    }
}
