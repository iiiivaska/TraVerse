package com.traverse.presentation.atlas

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.Route
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RegionBBox
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ManualHexRouteBuilderViewModelTest {
    private val riderId = UuidV7.generate(1_765_094_400_000L)
    private val moscowBBox = RegionBBox(
        minLat = 55.65,
        maxLat = 55.85,
        minLon = 37.45,
        maxLon = 37.78,
    )

    private fun hexId(idx: Int): HexId = HexId(0x8a11aa688007fffL + idx.toLong())

    private fun coord(idx: Int): GeoCoordinate =
        GeoCoordinate(latDeg = 55.70 + idx * 0.015, lonDeg = 37.55 + idx * 0.015)

    private fun routeFixture(name: String, distanceMeters: Double = 4_200.0): Route = Route(
        id = UuidV7.generate(1_765_094_400_100L + distanceMeters.toLong()),
        name = name,
        encodedPolyline = "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
        polylinePrecision = 5,
        distanceMeters = distanceMeters,
        createdAtMs = 1_765_094_400_000L,
    )

    private class RecordingProfileRoutingEngine(
        var handler: suspend (List<GeoCoordinate>, BikeValhallaProfile) -> Route? = { _, _ -> null },
    ) : RoutingEnginePort {
        val calls = mutableListOf<Pair<List<GeoCoordinate>, BikeValhallaProfile>>()

        override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? =
            computeRouteForProfile(waypoints, BikeValhallaProfile.CITY)

        override suspend fun computeRouteForProfile(
            waypoints: List<GeoCoordinate>,
            profile: BikeValhallaProfile,
        ): Route? {
            calls.add(waypoints to profile)
            return handler(waypoints, profile)
        }
    }

    @Test
    fun selectOneToFiveHexesUndoAndLimitReachedWorkDeterministically() = runTest {
        val storage = FakeStoragePort()
        storage.saveRegionPack(
            RegionPack(
                packId = "ru-mow-moscow",
                name = "Москва",
                packVersion = "2026.12",
                graphEpochId = "epoch-1",
                hexDenominatorVersion = 1,
                valhallaTileIds = listOf("0/000"),
                totalRideableHexCount = 100L,
                sizeBytes = 10_000_000L,
                isDownloaded = true,
                isHomePack = true,
            ),
        )
        storage.saveRide(
            Ride(
                id = UuidV7.generate(1_765_094_401_000L),
                riderId = riderId,
                startedAtMs = 1_765_094_401_000L,
                endedAtMs = 1_765_094_461_000L,
                distanceMeters = 1_500.0,
                startH3Res8 = HexId(0x8828308281fffffL),
                unlockedHexIds = setOf(hexId(2)),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )

        val points = (1..6).map(::coord)
        val cellMap = points.mapIndexed { idx, pt -> pt to hexId(idx + 1) }.toMap()
        val centerMap = (1..6).associate { idx -> hexId(idx) to coord(idx) }
        val routing = RecordingProfileRoutingEngine { waypoints, profile ->
            routeFixture("Manual ${waypoints.size} ${profile.storageCode}", distanceMeters = waypoints.size * 1_000.0)
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = storage,
                routingEngine = routing,
                redactor = FakeRedactorPort(),
                scope = scope,
                cellResolver = { pt -> cellMap[pt] ?: hexId(99) },
                hexCenterResolver = { id -> centerMap[id] },
                elevationResolver = { lat, _ -> 120.0 + (lat - 38.0) * 10.0 },
            )
            vm.onIntent(AtlasMapIntent.Load)
            vm.onIntent(AtlasMapIntent.ToggleManualRouteBuilder)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isManualRouteBuilderActive)

            val riderOrigin = GeoCoordinate(55.68, 37.50)
            for (i in 0 until 5) {
                vm.onIntent(
                    AtlasMapIntent.TapHexForManualRoute(
                        tap = points[i],
                        riderOrigin = riderOrigin,
                        packBBox = moscowBBox,
                        regionName = "Москва",
                    ),
                )
                advanceUntilIdle()
                assertEquals(i + 1, vm.uiState.value.selectedRouteHexes.size)
                assertNotNull(vm.uiState.value.plannedRoute)
                assertNotNull(vm.uiState.value.plannedRouteMetrics)
                assertTrue(vm.uiState.value.plannedRouteMetrics!!.hasDemData)
                assertNull(vm.uiState.value.manualRouteBuilderStatus)
            }

            // 6th tap must trigger LIMIT_REACHED without changing selection or calling routing
            val callsBeforeSixth = routing.calls.size
            vm.onIntent(
                AtlasMapIntent.TapHexForManualRoute(
                    tap = points[5],
                    riderOrigin = riderOrigin,
                    packBBox = moscowBBox,
                    regionName = "Москва",
                ),
            )
            advanceUntilIdle()
            assertEquals(5, vm.uiState.value.selectedRouteHexes.size)
            assertEquals(ManualRouteBuilderStatus.LIMIT_REACHED, vm.uiState.value.manualRouteBuilderStatus)
            assertEquals(callsBeforeSixth, routing.calls.size)

            // Re-tap hex #3 for 1-tap undo
            vm.onIntent(
                AtlasMapIntent.TapHexForManualRoute(
                    tap = points[2],
                    riderOrigin = riderOrigin,
                    packBBox = moscowBBox,
                    regionName = "Москва",
                ),
            )
            advanceUntilIdle()
            assertEquals(4, vm.uiState.value.selectedRouteHexes.size)
            assertTrue(vm.uiState.value.selectedRouteHexes.none { it.hexId == hexId(3) })
            assertNull(vm.uiState.value.manualRouteBuilderStatus)

            // Explicit RemoveManualRouteHex removes hex #4
            vm.onIntent(AtlasMapIntent.RemoveManualRouteHex(hexId(4)))
            advanceUntilIdle()
            assertEquals(3, vm.uiState.value.selectedRouteHexes.size)
            assertTrue(vm.uiState.value.selectedRouteHexes.none { it.hexId == hexId(4) })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun loopToggleAndBikeProfileSwitchRecomputeRouteAndExportGpx() = runTest {
        val p1 = coord(1)
        val p2 = coord(2)
        val riderOrigin = GeoCoordinate(55.68, 37.50)
        val routing = RecordingProfileRoutingEngine { waypoints, profile ->
            routeFixture("Route ${profile.storageCode} ${waypoints.size}")
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = FakeStoragePort(),
                routingEngine = routing,
                redactor = FakeRedactorPort(),
                scope = scope,
                cellResolver = { pt ->
                    when (pt) {
                        p1 -> hexId(1)
                        p2 -> hexId(2)
                        else -> hexId(50)
                    }
                },
                hexCenterResolver = { id ->
                    when (id) {
                        hexId(1) -> p1
                        hexId(2) -> p2
                        else -> null
                    }
                },
                elevationResolver = { _, _ -> 145.5 },
            )

            vm.onIntent(AtlasMapIntent.SetManualRouteBuilderActive(true))
            vm.onIntent(AtlasMapIntent.TapHexForManualRoute(p1, riderOrigin, moscowBBox, "Москва"))
            advanceUntilIdle()
            assertEquals(listOf(riderOrigin, p1), routing.calls.last().first)
            assertEquals(BikeValhallaProfile.CITY, routing.calls.last().second)

            // Toggle loop ON -> appends riderOrigin to waypoints
            vm.onIntent(AtlasMapIntent.ToggleManualRouteLoop())
            advanceUntilIdle()
            assertTrue(vm.uiState.value.manualRouteReturnToOrigin)
            assertEquals(listOf(riderOrigin, p1, riderOrigin), routing.calls.last().first)
            assertTrue(vm.uiState.value.plannedRouteMetrics!!.questTitle.startsWith("Петля"))

            // Switch activeBikeProfile -> recomputes with LIGHT_GRAVEL
            vm.onIntent(AtlasMapIntent.SetActiveBikeProfile(BikeValhallaProfile.LIGHT_GRAVEL))
            advanceUntilIdle()
            assertEquals(BikeValhallaProfile.LIGHT_GRAVEL, vm.uiState.value.activeBikeProfile)
            assertEquals(BikeValhallaProfile.LIGHT_GRAVEL, routing.calls.last().second)
            assertEquals(BikeValhallaProfile.LIGHT_GRAVEL, vm.uiState.value.plannedRouteMetrics!!.profile)

            // Export GPX -> valid GPX 1.1 with <wpt>, <rtept>, <trkpt>, <ele>, unclipped start
            vm.onIntent(AtlasMapIntent.ExportManualRouteGpx(metadataDescription = "Garmin export"))
            val gpx = assertNotNull(vm.uiState.value.exportedManualRouteGpx)
            assertTrue(gpx.contains("<gpx version=\"1.1\""))
            assertTrue(gpx.contains("<wpt lat=\"55.715000\" lon=\"37.565000\">"))
            assertTrue(gpx.contains("<ele>145.5</ele>"))
            assertTrue(gpx.contains("<name>Hex 1</name>"))
            assertTrue(gpx.contains("<rtept lat=\"38.500000\" lon=\"-120.200000\">"))
            assertTrue(gpx.contains("<trkpt lat=\"38.500000\" lon=\"-120.200000\">"))
            assertTrue(gpx.contains("<desc>Garmin export</desc>"))

            // Closing builder while a route is locked preserves plannedRoute
            vm.onIntent(AtlasMapIntent.SetManualRouteBuilderActive(false))
            assertFalse(vm.uiState.value.isManualRouteBuilderActive)
            assertNotNull(vm.uiState.value.plannedRoute)

            // ClearManualRoute resets everything
            vm.onIntent(AtlasMapIntent.ClearManualRoute)
            assertTrue(vm.uiState.value.selectedRouteHexes.isEmpty())
            assertNull(vm.uiState.value.plannedRoute)
            assertNull(vm.uiState.value.plannedRouteMetrics)
            assertNull(vm.uiState.value.exportedManualRouteGpx)
            assertFalse(vm.uiState.value.manualRouteReturnToOrigin)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rapidTapCancelsPreviousJobAndStaleResultNeverOverwritesNewerSelection() = runTest {
        val p1 = coord(1)
        val p2 = coord(2)
        val riderOrigin = GeoCoordinate(55.68, 37.50)

        val slowFirstRouteGate = CompletableDeferred<Route?>()
        val staleRoute = routeFixture("Stale First Route", distanceMeters = 1_111.0)
        val freshRoute = routeFixture("Fresh Second Route", distanceMeters = 2_222.0)

        var invocation = 0
        var firstWasCancelled = false
        val routing = RecordingProfileRoutingEngine { _, _ ->
            invocation++
            if (invocation == 1) {
                try {
                    slowFirstRouteGate.await()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    firstWasCancelled = true
                    throw cancelled
                }
            } else {
                freshRoute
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
                cellResolver = { pt -> if (pt == p1) hexId(1) else hexId(2) },
                hexCenterResolver = { id -> if (id == hexId(1)) p1 else p2 },
            )

            vm.onIntent(AtlasMapIntent.SetManualRouteBuilderActive(true))
            vm.onIntent(AtlasMapIntent.TapHexForManualRoute(p1, riderOrigin, moscowBBox, "Москва"))
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isRoutingInProgress)

            // Rapid second tap before first route completes
            vm.onIntent(AtlasMapIntent.TapHexForManualRoute(p2, riderOrigin, moscowBBox, "Москва"))
            advanceUntilIdle()

            assertTrue(firstWasCancelled, "First in-flight manualRouteJob must be cancelled on rapid tap")
            assertEquals(freshRoute, vm.uiState.value.plannedRoute)
            assertEquals(2, vm.uiState.value.selectedRouteHexes.size)
            assertFalse(vm.uiState.value.isRoutingInProgress)

            // Even completing the first deferred late must never overwrite freshRoute
            slowFirstRouteGate.complete(staleRoute)
            advanceUntilIdle()
            assertEquals(freshRoute, vm.uiState.value.plannedRoute)
            assertEquals("Маршрут · 2 гекса · Москва", vm.uiState.value.plannedRouteMetrics?.questTitle)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun exportWithoutRouteAndOutsidePackAndExitWithoutRouteBehaveSafely() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = FakeStoragePort(),
                routingEngine = RecordingProfileRoutingEngine(),
                redactor = FakeRedactorPort(),
                scope = scope,
                cellResolver = { hexId(1) },
                hexCenterResolver = { coord(1) },
            )

            vm.onIntent(AtlasMapIntent.ExportManualRouteGpx())
            assertNull(vm.uiState.value.exportedManualRouteGpx)
            assertEquals(ManualRouteBuilderStatus.NO_ROUTE_TO_EXPORT, vm.uiState.value.manualRouteBuilderStatus)

            vm.onIntent(AtlasMapIntent.SetManualRouteBuilderActive(true))
            vm.onIntent(
                AtlasMapIntent.TapHexForManualRoute(
                    tap = GeoCoordinate(59.93, 30.33),
                    riderOrigin = null,
                    packBBox = moscowBBox,
                    regionName = "Москва",
                ),
            )
            assertEquals(ManualRouteBuilderStatus.OUTSIDE_REGION_PACK, vm.uiState.value.manualRouteBuilderStatus)
            assertTrue(vm.uiState.value.selectedRouteHexes.isEmpty())

            // Exiting builder when no route is locked clears temporary state cleanly
            vm.onIntent(AtlasMapIntent.SetManualRouteBuilderActive(false))
            assertFalse(vm.uiState.value.isManualRouteBuilderActive)
            assertNull(vm.uiState.value.manualRouteBuilderStatus)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun nonCancellableStaleRoutingResultIsDiscardedByRequestIdAndRemovingLastHexClearsRoute() = runTest {
        val p1 = coord(1)
        val p2 = coord(2)
        val riderOrigin = GeoCoordinate(55.68, 37.50)

        val slowFirstGate = CompletableDeferred<Route?>()
        val staleRoute = routeFixture("Stale NonCancellable Route", distanceMeters = 1_111.0)
        val freshRoute = routeFixture("Fresh Route", distanceMeters = 3_333.0)

        var call = 0
        val routing = RecordingProfileRoutingEngine { _, _ ->
            call++
            if (call == 1) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    slowFirstGate.await()
                }
            } else {
                freshRoute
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
                cellResolver = { pt -> if (pt == p1) hexId(1) else hexId(2) },
                hexCenterResolver = { id -> if (id == hexId(1)) p1 else p2 },
            )

            vm.onIntent(AtlasMapIntent.TapHexForManualRoute(p1, riderOrigin, moscowBBox, "Москва"))
            testScheduler.runCurrent()

            vm.onIntent(AtlasMapIntent.TapHexForManualRoute(p2, riderOrigin, moscowBBox, "Москва"))
            advanceUntilIdle()
            assertEquals(freshRoute, vm.uiState.value.plannedRoute)

            // Stale non-cancellable call resolves AFTER freshRoute was already published
            slowFirstGate.complete(staleRoute)
            advanceUntilIdle()
            assertEquals(freshRoute, vm.uiState.value.plannedRoute)
            assertFalse(vm.uiState.value.isRoutingInProgress)

            // Explicit ComputeManualRoute recomputes cleanly
            val callsBeforeManual = routing.calls.size
            vm.onIntent(AtlasMapIntent.ComputeManualRoute())
            advanceUntilIdle()
            assertEquals(callsBeforeManual + 1, routing.calls.size)
            assertEquals(freshRoute, vm.uiState.value.plannedRoute)

            // Removing both hexes clears plannedRoute and plannedRouteMetrics
            vm.onIntent(AtlasMapIntent.RemoveManualRouteHex(hexId(2)))
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.selectedRouteHexes.size)

            vm.onIntent(AtlasMapIntent.RemoveManualRouteHex(hexId(1)))
            advanceUntilIdle()
            assertTrue(vm.uiState.value.selectedRouteHexes.isEmpty())
            assertNull(vm.uiState.value.plannedRoute)
            assertNull(vm.uiState.value.plannedRouteMetrics)
            assertFalse(vm.uiState.value.isRoutingInProgress)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun missingCellResolverReportsUnresolvableCoordinateWithoutCrashing() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = FakeStoragePort(),
                routingEngine = RecordingProfileRoutingEngine(),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(
                AtlasMapIntent.TapHexForManualRoute(
                    tap = coord(1),
                    riderOrigin = null,
                    packBBox = moscowBBox,
                    regionName = "Москва",
                ),
            )
            assertEquals(ManualRouteBuilderStatus.UNRESOLVABLE_COORDINATE, vm.uiState.value.manualRouteBuilderStatus)
            assertTrue(vm.uiState.value.selectedRouteHexes.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun staleRouteAndMetricsAreInvalidatedOnInputChangeAndFailureBlockingGpxExport() = runTest {
        val p1 = coord(1)
        val p2 = coord(2)
        val riderOrigin = GeoCoordinate(55.68, 37.50)

        val initialRoute = routeFixture("Initial Route", distanceMeters = 2_000.0)
        val inFlightGate = CompletableDeferred<Route?>()
        var mode = "initial"
        val routing = RecordingProfileRoutingEngine { _, _ ->
            when (mode) {
                "initial" -> initialRoute
                "suspend" -> inFlightGate.await()
                "fail" -> throw IllegalStateException("Valhalla route failed")
                else -> initialRoute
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
                cellResolver = { pt -> if (pt == p1) hexId(1) else hexId(2) },
                hexCenterResolver = { id -> if (id == hexId(1)) p1 else p2 },
            )

            vm.onIntent(AtlasMapIntent.SetManualRouteBuilderActive(true))
            vm.onIntent(AtlasMapIntent.TapHexForManualRoute(p1, riderOrigin, moscowBBox, "Москва"))
            advanceUntilIdle()
            assertEquals(initialRoute, vm.uiState.value.plannedRoute)
            assertNotNull(vm.uiState.value.plannedRouteMetrics)

            // 1. Hex input change while recomputation is in flight immediately invalidates stale route & blocks GPX
            mode = "suspend"
            vm.onIntent(AtlasMapIntent.TapHexForManualRoute(p2, riderOrigin, moscowBBox, "Москва"))
            assertNull(vm.uiState.value.plannedRoute)
            assertNull(vm.uiState.value.plannedRouteMetrics)
            vm.onIntent(AtlasMapIntent.ExportManualRouteGpx())
            assertNull(vm.uiState.value.exportedManualRouteGpx)
            assertEquals(ManualRouteBuilderStatus.NO_ROUTE_TO_EXPORT, vm.uiState.value.manualRouteBuilderStatus)

            // Complete recomputation to get a valid 2-hex route again
            val twoHexRoute = routeFixture("Two Hex Route", distanceMeters = 4_000.0)
            inFlightGate.complete(twoHexRoute)
            advanceUntilIdle()
            assertEquals(twoHexRoute, vm.uiState.value.plannedRoute)
            assertNotNull(vm.uiState.value.plannedRouteMetrics)

            // 2. Profile switch that throws leaves plannedRoute & metrics null and blocks GPX export
            mode = "fail"
            vm.onIntent(AtlasMapIntent.SetActiveBikeProfile(BikeValhallaProfile.MTB))
            assertNull(vm.uiState.value.plannedRoute)
            assertNull(vm.uiState.value.plannedRouteMetrics)
            advanceUntilIdle()
            assertNull(vm.uiState.value.plannedRoute)
            assertNull(vm.uiState.value.plannedRouteMetrics)
            assertEquals(ManualRouteBuilderStatus.ROUTE_UNAVAILABLE, vm.uiState.value.manualRouteBuilderStatus)

            vm.onIntent(AtlasMapIntent.ExportManualRouteGpx())
            assertNull(vm.uiState.value.exportedManualRouteGpx)
            assertEquals(ManualRouteBuilderStatus.NO_ROUTE_TO_EXPORT, vm.uiState.value.manualRouteBuilderStatus)

            // 3. Loop toggle invalidates existing route immediately and after failure
            mode = "initial"
            vm.onIntent(AtlasMapIntent.ComputeManualRoute())
            advanceUntilIdle()
            assertEquals(initialRoute, vm.uiState.value.plannedRoute)

            mode = "fail"
            vm.onIntent(AtlasMapIntent.ToggleManualRouteLoop())
            assertNull(vm.uiState.value.plannedRoute)
            assertNull(vm.uiState.value.plannedRouteMetrics)
            advanceUntilIdle()
            assertNull(vm.uiState.value.plannedRoute)
            assertNull(vm.uiState.value.plannedRouteMetrics)
            vm.onIntent(AtlasMapIntent.ExportManualRouteGpx())
            assertNull(vm.uiState.value.exportedManualRouteGpx)
            assertEquals(ManualRouteBuilderStatus.NO_ROUTE_TO_EXPORT, vm.uiState.value.manualRouteBuilderStatus)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun calculateRouteClearsManualRouteBuilderStateAndPreventsManualHexLeakIntoGpx() = runTest {
        val p1 = coord(1)
        val p2 = coord(2)
        val riderOrigin = GeoCoordinate(55.68, 37.50)
        val manualRoute = routeFixture("Manual Route", distanceMeters = 3_000.0)
        val autoQuestRoute = routeFixture("Auto Quest Route", distanceMeters = 8_500.0)

        var returnAutoQuest = false
        val routing = RecordingProfileRoutingEngine { _, _ ->
            if (returnAutoQuest) autoQuestRoute else manualRoute
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = FakeStoragePort(),
                routingEngine = routing,
                redactor = FakeRedactorPort(),
                scope = scope,
                cellResolver = { pt -> if (pt == p1) hexId(1) else hexId(2) },
                hexCenterResolver = { id -> if (id == hexId(1)) p1 else p2 },
            )

            vm.onIntent(AtlasMapIntent.SetManualRouteBuilderActive(true))
            vm.onIntent(AtlasMapIntent.TapHexForManualRoute(p1, riderOrigin, moscowBBox, "Москва"))
            vm.onIntent(AtlasMapIntent.TapHexForManualRoute(p2, riderOrigin, moscowBBox, "Москва"))
            vm.onIntent(AtlasMapIntent.ToggleManualRouteLoop())
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isManualRouteBuilderActive)
            assertEquals(2, vm.uiState.value.selectedRouteHexes.size)
            assertTrue(vm.uiState.value.manualRouteReturnToOrigin)
            assertNotNull(vm.uiState.value.plannedRouteMetrics)

            returnAutoQuest = true
            vm.onIntent(
                AtlasMapIntent.CalculateRoute(
                    listOf(GeoCoordinate(55.70, 37.55), GeoCoordinate(55.78, 37.65)),
                ),
            )
            assertFalse(vm.uiState.value.isManualRouteBuilderActive)
            assertTrue(vm.uiState.value.selectedRouteHexes.isEmpty())
            assertFalse(vm.uiState.value.manualRouteReturnToOrigin)
            assertNull(vm.uiState.value.plannedRouteMetrics)
            assertNull(vm.uiState.value.exportedManualRouteGpx)

            advanceUntilIdle()
            assertEquals(autoQuestRoute, vm.uiState.value.plannedRoute)
            assertTrue(vm.uiState.value.selectedRouteHexes.isEmpty())

            vm.onIntent(AtlasMapIntent.ExportManualRouteGpx())
            val gpx = assertNotNull(vm.uiState.value.exportedManualRouteGpx)
            assertFalse(gpx.contains("<wpt "), "Auto-quest GPX export must not leak cleared manual hex waypoints")
        } finally {
            scope.cancel()
        }
    }
}
