package com.traverse.presentation

import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.Route
import com.traverse.domain.model.RouteManeuver
import com.traverse.domain.model.SavedRouteSource
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.domain.search.GazetteerEntry
import com.traverse.domain.search.GazetteerKind
import com.traverse.domain.territory.HexNeighborResolver
import com.traverse.domain.territory.TimeLapseScope
import com.traverse.presentation.atlas.AtlasGazetteerPort
import com.traverse.presentation.atlas.AtlasMapEffect
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.atlas.AtlasMapViewModel
import com.traverse.presentation.atlas.InMemoryRegionPackHexIndex
import com.traverse.presentation.history.RideDetailEffect
import com.traverse.presentation.history.RideDetailIntent
import com.traverse.presentation.history.RideDetailViewModel
import com.traverse.presentation.packs.RegionPackDisplayNames
import com.traverse.presentation.packs.RegionPackDownloadOutcome
import com.traverse.presentation.packs.RegionPackManagerIntent
import com.traverse.presentation.packs.RegionPackManagerViewModel
import com.traverse.presentation.packs.RegionPackTransferPort
import com.traverse.presentation.ride.ActiveRideHudEffect
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.ActiveRideHudViewModel
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.presentation.summary.PostRideSummaryIntent
import com.traverse.presentation.summary.PostRideSummaryViewModel
import com.traverse.presentation.testsupport.FakeCircleClipperPort
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRecordingPort
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeRoutingEnginePort
import com.traverse.presentation.testsupport.FakeStoragePort
import com.traverse.presentation.timelapse.AtlasTimeLapseEffect
import com.traverse.presentation.timelapse.AtlasTimeLapseIntent
import com.traverse.presentation.timelapse.AtlasTimeLapseViewModel
import com.traverse.presentation.timelapse.TimeLapsePeriodFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class Wave2FieldNavigatorPresentationTest {
    private val riderId = UuidV7.generate(1_760_000_000_000L)
    private val startRes8 = HexId(0x881f1d48a1fffffL)
    private val hex1 = HexId(0x8a1f1d48a25ffffL)
    private val hex2 = HexId(0x8a1f1d48a26ffffL)
    private val hex3 = HexId(0x8a1f1d48a27ffffL)

    @Test
    fun minskRegionPackLocalizedAndPresentInFallbackCatalog() = runTest {
        assertEquals("Минск", RegionPackDisplayNames.localizedName("by-hm-minsk"))
        assertEquals("Minsk", RegionPackDisplayNames.localizedNameEn("by-hm-minsk"))
        val minskDesc = RegionPackDisplayNames.DEFAULT_FALLBACK_CATALOG.firstOrNull { it.packId == "by-hm-minsk" }
        assertNotNull(minskDesc)
        assertEquals("Минск", minskDesc.displayName)
        assertEquals(53.9006, minskDesc.centerLatDeg)
        assertEquals(27.5590, minskDesc.centerLonDeg)

        val storage = FakeStoragePort()
        val clock = FakeClock(1_760_000_000_000L)
        val transfer = object : RegionPackTransferPort {
            override suspend fun downloadPack(packId: String, onProgress: (Double) -> Unit) =
                RegionPackDownloadOutcome.Cancelled
            override suspend fun deletePackFiles(packId: String) = true
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = RegionPackManagerViewModel(
                storagePort = storage,
                transferPort = transfer,
                entitlementEngine = EntitlementEngine(clock),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(RegionPackManagerIntent.Load())
            advanceUntilIdle()
            val minskItem = vm.uiState.value.packs.firstOrNull { it.packId == "by-hm-minsk" }
            assertNotNull(minskItem)
            assertEquals("Минск", minskItem.displayName)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun atlasMapSupportsOfflineSearchSavedRoutesGpxImportRepeatAnd60FpsScrubber() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val storage = FakeStoragePort()
        val unlockedCoord = GeoCoordinate(53.9045, 27.5740)
        val unexploredCoord = GeoCoordinate(53.9056, 27.5540)

        // Seed 1 NATIVE_GPS ride (unlocks hex1) and 1 APPLE_HEALTHKIT ride
        val nativeRideId = UuidV7.generate(1_759_000_000_000L)
        val nativeRide = Ride(
            id = nativeRideId,
            riderId = riderId,
            title = "Вечерний Минск",
            startedAtMs = 1_759_000_000_000L,
            endedAtMs = 1_759_001_800_000L,
            distanceMeters = 1_500.0,
            startH3Res8 = startRes8,
            unlockedHexIds = setOf(hex1),
            track = Track(
                id = UuidV7.generate(1_759_000_000_001L),
                rideId = nativeRideId,
                segments = listOf(
                    TrackSegment(
                        index = 0,
                        points = listOf(
                            TrackPoint(53.9000, 27.5500, timestampMs = 1_759_000_000_000L, altitudeMeters = 200.0),
                            TrackPoint(53.9045, 27.5740, timestampMs = 1_759_000_900_000L, altitudeMeters = 225.0),
                            TrackPoint(53.9100, 27.5800, timestampMs = 1_759_001_800_000L, altitudeMeters = 210.0),
                        ),
                    ),
                ),
            ),
            provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
        )
        val hkRideId = UuidV7.generate(1_759_500_000_000L)
        val hkRide = nativeRide.copy(
            id = hkRideId,
            track = nativeRide.track?.copy(rideId = hkRideId),
            provenance = RideProvenance(
                sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                socialVisibilityEligible = false,
            ),
        )
        storage.saveRide(nativeRide)
        storage.saveRide(hkRide)
        storage.saveRegionPack(
            RegionPack(
                packId = "by-hm-minsk",
                name = "Минск",
                packVersion = "v1",
                graphEpochId = "epoch-minsk",
                hexDenominatorVersion = 1,
                valhallaTileIds = listOf("2/000/820/133"),
                sizeBytes = 61L * 1024L * 1024L,
                isDownloaded = true,
                isHomePack = true,
                totalRideableHexCount = 1000L,
            ),
        )

        val entries = listOf(
            GazetteerEntry(GazetteerKind.PARK, unlockedCoord, "Парк Горького", "Gorky Park"),
            GazetteerEntry(GazetteerKind.STREET, unexploredCoord, "улица Немига", "Nemiga St"),
        )
        val routing = FakeRoutingEnginePort().apply {
            handler = { wps ->
                Route(
                    id = UuidV7.generate(clock.currentMs),
                    name = "Route",
                    encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(wps, 6),
                    distanceMeters = 2_000.0,
                    createdAtMs = clock.currentMs,
                )
            }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = storage,
                routingEngine = routing,
                redactor = FakeRedactorPort(),
                scope = scope,
                cellResolver = { coord ->
                    if (kotlin.math.abs(coord.latDeg - unlockedCoord.latDeg) < 0.001) hex1 else hex2
                },
                elevationResolver = { lat, _ -> 200.0 + (lat - 53.90) * 1_000.0 },
                clock = clock,
                gazetteerPort = AtlasGazetteerPort { entries },
            )
            val effects = mutableListOf<AtlasMapEffect>()
            val effJob = scope.launch { vm.effects.collect { effects.add(it) } }

            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()

            // 1. Offline Place Search with isExplored annotation
            vm.openSearch()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isSearchOpen)
            assertFalse(vm.uiState.value.isGazetteerIndexing)

            vm.updateSearchQuery("парк", cameraCenter = GeoCoordinate(53.9006, 27.5590))
            assertEquals(1, vm.uiState.value.searchResults.size)
            assertEquals("Парк Горького", vm.uiState.value.searchResults[0].entry.nameRu)
            assertEquals(true, vm.uiState.value.searchResults[0].isExplored)
            assertFalse(vm.uiState.value.toString().contains("парк"))

            vm.updateSearchQuery("немига", cameraCenter = GeoCoordinate(53.9006, 27.5590))
            assertEquals(1, vm.uiState.value.searchResults.size)
            assertEquals(false, vm.uiState.value.searchResults[0].isExplored)

            val nemigaResult = vm.uiState.value.searchResults[0]
            vm.selectSearchResultFlyTo(nemigaResult)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isSearchOpen)
            assertTrue(effects.any { it is AtlasMapEffect.FlyToCoordinate })

            // 2. Import GPX for navigation (MUST NOT write to rides or unlocked_hexes)
            val ridesCountBefore = storage.rides.size
            val gpxXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <gpx version="1.1">
                  <trk><name>Трек Немига</name><trkseg>
                    <trkpt lat="53.9000" lon="27.5500"><ele>200.0</ele></trkpt>
                    <trkpt lat="53.9056" lon="27.5540"><ele>220.0</ele></trkpt>
                    <trkpt lat="53.9120" lon="27.5600"><ele>235.0</ele></trkpt>
                  </trkseg></trk>
                </gpx>
            """.trimIndent()
            vm.importGpxForNavigation(gpxXml)
            advanceUntilIdle()

            assertEquals(ridesCountBefore, storage.rides.size)
            assertNotNull(vm.uiState.value.plannedRoute)
            assertEquals("Трек Немига", vm.uiState.value.plannedRoute?.name)
            assertTrue(vm.uiState.value.predictedNewHexIds.contains(hex2))
            assertTrue(vm.uiState.value.elevationScrubSamples.isNotEmpty())
            assertTrue(vm.uiState.value.elevationScrubSamples.size <= 128)

            // 3. 60 FPS scrubber pure lookup without mutating UiState
            val stateBeforeScrub = vm.uiState.value
            val midSample = vm.sampleElevationAt(0.5)
            assertNotNull(midSample)
            assertEquals(stateBeforeScrub, vm.uiState.value)

            // 4. Saved Routes Library: save -> toggleFavorite -> load -> delete
            vm.saveCurrentPlannedRoute("Мой Минский Круг")
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.savedRoutes.size)
            val savedId = vm.uiState.value.savedRoutes[0].id
            assertEquals("Мой Минский Круг", vm.uiState.value.savedRoutes[0].title)
            assertEquals(SavedRouteSource.IMPORTED_GPX, vm.uiState.value.savedRoutes[0].source)
            assertFalse(vm.uiState.value.savedRoutes[0].isFavorite)

            vm.toggleSavedRouteFavorite(savedId)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.savedRoutes[0].isFavorite)

            vm.onIntent(AtlasMapIntent.ClearRoute)
            assertNull(vm.uiState.value.plannedRoute)
            assertNull(vm.sampleElevationAt(0.5))

            vm.loadSavedRouteForNavigation(savedId)
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.plannedRoute)
            assertEquals("Мой Минский Круг", vm.uiState.value.plannedRoute?.name)

            vm.deleteSavedRoute(savedId)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.savedRoutes.isEmpty())

            // 5. Repeat past ride: NATIVE_GPS works (reversed), APPLE_HEALTHKIT strictly rejected (Apple 5.1.3)
            vm.repeatPastRideAsRoute(hkRideId.value, reverse = false)
            advanceUntilIdle()
            assertTrue(effects.any { it is AtlasMapEffect.HealthKitRouteBlocked })

            vm.repeatPastRideAsRoute(nativeRideId.value, reverse = true)
            advanceUntilIdle()
            assertEquals("Вечерний Минск (обратно)", vm.uiState.value.plannedRoute?.name)
            assertTrue(vm.uiState.value.elevationScrubSamples.isNotEmpty())

            effJob.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun activeRideHudWiresAutoRerouteOdinAutoPauseLiveFogAndPostRideSummary() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val storage = FakeStoragePort()
        val bikeId = UuidV7.generate(1_758_000_000_000L)
        storage.saveBike(
            Bike(
                id = bikeId,
                name = "Gravel",
                brand = "LIGHT_GRAVEL",
                cumulativeDistanceMeters = 2_000_000.0,
                createdAtMs = 1_758_000_000_000L,
            ),
        )
        storage.saveMaintenanceSchedule(
            MaintenanceSchedule(
                id = UuidV7.generate(1_758_000_000_001L),
                bikeId = bikeId,
                componentName = "Цепь",
                intervalMeters = 1_500_000.0,
                lastServicedOdometerMeters = 0.0,
            ),
        )
        storage.saveRegionPack(
            RegionPack(
                packId = "by-hm-minsk",
                name = "Минск",
                packVersion = "v1",
                graphEpochId = "epoch-minsk",
                hexDenominatorVersion = 1,
                valhallaTileIds = listOf("2/000/820/133"),
                sizeBytes = 61L * 1024L * 1024L,
                isDownloaded = true,
                isHomePack = true,
                totalRideableHexCount = 100L,
            ),
        )

        val initialCoords = listOf(
            GeoCoordinate(53.9000, 27.5500),
            GeoCoordinate(53.9050, 27.5500),
            GeoCoordinate(53.9050, 27.5600),
        )
        val initialRoute = Route(
            id = UuidV7.generate(1_759_999_000_000L),
            name = "Минский заезд",
            encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(initialCoords, 6),
            distanceMeters = 1_200.0,
            createdAtMs = clock.currentMs,
            maneuvers = listOf(
                RouteManeuver(
                    type = OdinManeuverType.RIGHT,
                    beginShapeIndex = 1,
                    endShapeIndex = 1,
                    roundaboutExitCount = 0,
                    lengthMeters = 600.0,
                    timeSeconds = 120.0,
                    streetName = "улица Немига",
                    verbalInstruction = "Поверните направо на улица Немига",
                ),
                RouteManeuver(
                    type = OdinManeuverType.DESTINATION,
                    beginShapeIndex = 2,
                    endShapeIndex = 2,
                    lengthMeters = 0.0,
                    timeSeconds = 0.0,
                ),
            ),
        )

        var rerouteCalls = 0
        val reroutingPort = object : RoutingEnginePort {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = null
            override suspend fun computeRouteWithPreferences(
                waypoints: List<GeoCoordinate>,
                profile: BikeValhallaProfile,
                preferences: RoutingPreferences,
                maxAlternates: Int,
            ): ComputedRouteCandidates {
                rerouteCalls++
                val newCoords = listOf(waypoints.first(), GeoCoordinate(53.9050, 27.5600))
                return ComputedRouteCandidates(
                    primary = Route(
                        id = UuidV7.generate(clock.currentMs + rerouteCalls),
                        name = "Перестроенный",
                        encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(newCoords, 6),
                        distanceMeters = 900.0,
                        createdAtMs = clock.currentMs,
                        maneuvers = listOf(
                            RouteManeuver(
                                type = OdinManeuverType.ROUNDABOUT_ENTER,
                                beginShapeIndex = 0,
                                endShapeIndex = 1,
                                roundaboutExitCount = 2,
                                lengthMeters = 900.0,
                                timeSeconds = 180.0,
                                streetName = "проспект Победителей",
                            ),
                            RouteManeuver(
                                type = OdinManeuverType.DESTINATION,
                                beginShapeIndex = 1,
                                endShapeIndex = 1,
                            ),
                        ),
                    ),
                )
            }
        }

        val recording = FakeRecordingPort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(99)),
                redactor = FakeRedactorPort(),
                scope = scope,
                routingEngine = reroutingPort,
                neighborResolver = HexNeighborResolver { cell ->
                    when (cell) {
                        hex1 -> listOf(hex2)
                        hex2 -> listOf(hex1, hex3)
                        hex3 -> listOf(hex2)
                        else -> emptyList()
                    }
                },
                regionPackHexIndex = InMemoryRegionPackHexIndex(mapOf("by-hm-minsk" to setOf(hex1, hex2, hex3))),
            )
            val effects = mutableListOf<ActiveRideHudEffect>()
            val effJob = scope.launch { vm.effects.collect { effects.add(it) } }

            vm.onIntent(
                ActiveRideHudIntent.StartRide(
                    riderId = riderId,
                    bikeId = bikeId,
                    navigationRoute = initialRoute,
                    navigationWaypoints = listOf(initialCoords.first(), initialCoords.last()),
                ),
            )
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)
            assertTrue(vm.uiState.value.gpsListeningRequired)
            assertEquals("улица Немига", vm.uiState.value.nextManeuverStreetName)
            // INVARIANT: Lock Screen text NEVER leaks street names!
            assertNotNull(vm.uiState.value.lockScreenSafeManeuverText)
            assertFalse(vm.uiState.value.lockScreenSafeManeuverText!!.contains("Немига"))

            // Move along route -> accumulate distance, elevation gain, live fog hexes
            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(53.9000, 27.5500, timestampMs = clock.currentMs, altitudeMeters = 200.0, speedMps = 6.0),
                    discoveredHexId = hex1,
                    startH3Res8 = startRes8,
                ),
            )
            clock.advanceBy(10_000L)
            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(53.9010, 27.5500, timestampMs = clock.currentMs, altitudeMeters = 212.0, speedMps = 6.0),
                    discoveredHexId = hex2,
                ),
            )
            advanceUntilIdle()
            assertEquals(setOf(hex1.raw, hex2.raw), vm.uiState.value.liveSessionHexIds)
            assertEquals(2, vm.uiState.value.liveSessionCoordinates.size)
            assertEquals(12.0, vm.uiState.value.elevationGainMeters, 1e-6)
            assertTrue(vm.uiState.value.averageSpeedKmh > 0.0)

            // Auto-Pause after 6 seconds stopped (< 1.0 m/s, < 5 m displacement)
            val elapsedBeforeStop = vm.uiState.value.elapsedActiveMs
            clock.advanceBy(1_000L)
            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(53.9010, 27.5500, timestampMs = clock.currentMs, altitudeMeters = 212.0, speedMps = 0.2),
                ),
            )
            clock.advanceBy(6_000L)
            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(53.9010, 27.5500, timestampMs = clock.currentMs, altitudeMeters = 212.0, speedMps = 0.1),
                ),
            )
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isAutoPaused)
            assertTrue(vm.uiState.value.gpsListeningRequired)

            val elapsedWhilePaused = vm.uiState.value.elapsedActiveMs
            clock.advanceBy(10_000L)
            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(53.9010, 27.5500, timestampMs = clock.currentMs, altitudeMeters = 212.0, speedMps = 0.0),
                ),
            )
            advanceUntilIdle()
            assertEquals(elapsedWhilePaused, vm.uiState.value.elapsedActiveMs)
            assertTrue(elapsedWhilePaused > elapsedBeforeStop)

            // Resume on movement + 3 off-route fixes (> 35 m east, >= 12 m apart, speed >= 1.8 m/s) -> triggers auto-reroute!
            val offRouteFixes = listOf(
                GeoCoordinate(53.9015, 27.5530),
                GeoCoordinate(53.9018, 27.5535),
                GeoCoordinate(53.9021, 27.5540),
            )
            for (pt in offRouteFixes) {
                clock.advanceBy(3_000L)
                vm.onIntent(
                    ActiveRideHudIntent.RecordFix(
                        point = TrackPoint(pt.latDeg, pt.lonDeg, timestampMs = clock.currentMs, altitudeMeters = 215.0, speedMps = 6.0, horizontalAccuracyMeters = 5.0),
                        discoveredHexId = hex3,
                    ),
                )
                advanceUntilIdle()
            }
            assertFalse(vm.uiState.value.isAutoPaused)
            assertEquals(1, rerouteCalls)
            assertEquals(1, vm.uiState.value.rerouteCount)
            assertFalse(vm.uiState.value.isRerouting)
            assertEquals("проспект Победителей", vm.uiState.value.nextManeuverStreetName)
            assertEquals(2, vm.uiState.value.nextManeuverRoundaboutExit)
            assertFalse(vm.uiState.value.lockScreenSafeManeuverText!!.contains("Победителей"))
            assertTrue(effects.any { it is ActiveRideHudEffect.RouteRecalculated })
            assertTrue(effects.any { it is ActiveRideHudEffect.VoiceCue && it.utterance.text == "Маршрут перестроен" })

            // Finish ride -> PostRideSummaryModel populated + updateRideTitle persists
            clock.advanceBy(5_000L)
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.SUMMARY, vm.uiState.value.phase)
            val summary = assertNotNull(vm.uiState.value.postRideSummary)
            assertEquals(3, summary.newHexesCount)
            assertEquals(0.0, summary.cityPercentBefore, 1e-6)
            assertEquals(3.0, summary.cityPercentAfter, 1e-6)
            assertEquals(3, summary.largestClusterDelta)
            assertNotNull(summary.overdueMaintenanceAlert)
            assertTrue(summary.overdueMaintenanceAlert!!.contains("Цепь"))

            vm.updateRideTitle(summary.rideId, "Минск Эпик")
            advanceUntilIdle()
            assertEquals("Минск Эпик", vm.uiState.value.postRideSummary?.defaultTitle)
            assertEquals("Минск Эпик", storage.rides[summary.rideId]?.title)

            effJob.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun postRideSummaryAndRideDetailExposeScrubberAndApple513Isolation() = runTest {
        val storage = FakeStoragePort()
        val nativeId = UuidV7.generate(1_760_000_000_000L)
        val hkId = UuidV7.generate(1_760_100_000_000L)
        val baseTrack = Track(
            id = UuidV7.generate(1_760_000_000_001L),
            rideId = nativeId,
            segments = listOf(
                TrackSegment(
                    index = 0,
                    points = listOf(
                        TrackPoint(53.9000, 27.5500, timestampMs = 1_760_000_000_000L, altitudeMeters = 200.0),
                        TrackPoint(53.9040, 27.5550, timestampMs = 1_760_000_300_000L, altitudeMeters = 230.0),
                        TrackPoint(53.9080, 27.5600, timestampMs = 1_760_000_600_000L, altitudeMeters = 215.0),
                    ),
                ),
            ),
        )
        storage.saveRide(
            Ride(
                id = nativeId,
                riderId = riderId,
                title = "Тест",
                startedAtMs = 1_760_000_000_000L,
                endedAtMs = 1_760_000_600_000L,
                distanceMeters = 1_100.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex1),
                track = baseTrack,
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )
        storage.saveRide(
            Ride(
                id = hkId,
                riderId = riderId,
                startedAtMs = 1_760_100_000_000L,
                endedAtMs = 1_760_100_600_000L,
                distanceMeters = 1_100.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex2),
                track = baseTrack.copy(rideId = hkId),
                provenance = RideProvenance(
                    sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                    socialVisibilityEligible = false,
                ),
            ),
        )

        var repeatedPair: Pair<UuidV7, Boolean>? = null
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val summaryVm = PostRideSummaryViewModel(
                storagePort = storage,
                circleClipper = FakeCircleClipperPort(),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            summaryVm.onIntent(PostRideSummaryIntent.LoadRide(nativeId))
            advanceUntilIdle()
            assertNotNull(summaryVm.uiState.value.summaryModel)
            summaryVm.updateRideTitle(nativeId.value, "Новое название")
            advanceUntilIdle()
            assertEquals("Новое название", summaryVm.uiState.value.summaryModel?.defaultTitle)
            assertEquals("Новое название", storage.rides[nativeId]?.title)

            val detailVm = RideDetailViewModel(
                storagePort = storage,
                circleClipper = FakeCircleClipperPort(),
                redactor = FakeRedactorPort(),
                scope = scope,
                onRepeatRideAsRoute = { ride, rev -> repeatedPair = ride.id to rev },
            )
            val detailEffects = mutableListOf<RideDetailEffect>()
            val effJob = scope.launch { detailVm.effects.collect { detailEffects.add(it) } }

            detailVm.onIntent(RideDetailIntent.Load(nativeId))
            advanceUntilIdle()
            assertTrue(detailVm.uiState.value.elevationScrubSamples.isNotEmpty())
            val stateBefore = detailVm.uiState.value
            val scrubbed = detailVm.sampleElevationAt(0.5)
            assertNotNull(scrubbed)
            assertEquals(stateBefore, detailVm.uiState.value)

            assertTrue(detailVm.repeatRideAsRoute(reverse = true))
            assertEquals(nativeId to true, repeatedPair)

            // HealthKit ride MUST be blocked from repeatRideAsRoute
            detailVm.onIntent(RideDetailIntent.Load(hkId))
            advanceUntilIdle()
            repeatedPair = null
            assertFalse(detailVm.repeatRideAsRoute(reverse = false))
            advanceUntilIdle()
            assertNull(repeatedPair)
            assertTrue(detailEffects.any { it is RideDetailEffect.ShareBlockedHealthKit })

            effJob.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun atlasTimeLapsePeriodFilterFiltersTimelineAndPreservesApple513() = runTest {
        // Reference date: 2026-07-15T12:00:00Z = 1_784_116_800_000L
        val refMs = 1_784_116_800_000L
        val dayMs = 86_400_000L
        val clock = FakeClock(refMs)
        val storage = FakeStoragePort()

        // 1. Old ride from 2025 (outside THIS_YEAR)
        val oldId = UuidV7.generate(refMs - 400L * dayMs)
        storage.saveRide(
            Ride(
                id = oldId,
                riderId = riderId,
                startedAtMs = refMs - 400L * dayMs,
                endedAtMs = refMs - 400L * dayMs + 3_600_000L,
                distanceMeters = 5_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex1),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )
        // 2. Recent ride (10 days ago, inside LAST_30_DAYS, THIS_SEASON, THIS_YEAR)
        val recentId = UuidV7.generate(refMs - 10L * dayMs)
        storage.saveRide(
            Ride(
                id = recentId,
                riderId = riderId,
                startedAtMs = refMs - 10L * dayMs,
                endedAtMs = refMs - 10L * dayMs + 3_600_000L,
                distanceMeters = 8_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex2),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )
        // 3. Recent HealthKit ride (5 days ago -> must NEVER leak into share snapshot!)
        val hkId = UuidV7.generate(refMs - 5L * dayMs)
        storage.saveRide(
            Ride(
                id = hkId,
                riderId = riderId,
                startedAtMs = refMs - 5L * dayMs,
                endedAtMs = refMs - 5L * dayMs + 3_600_000L,
                distanceMeters = 6_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex3),
                provenance = RideProvenance(
                    sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                    socialVisibilityEligible = false,
                ),
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasTimeLapseViewModel(
                storagePort = storage,
                redactor = FakeRedactorPort(),
                scope = scope,
                clock = clock,
            )
            val effects = mutableListOf<AtlasTimeLapseEffect>()
            val effJob = scope.launch { vm.effects.collect { effects.add(it) } }

            vm.onIntent(AtlasTimeLapseIntent.Load(reduceMotionEnabled = true))
            advanceUntilIdle()
            assertEquals(TimeLapsePeriodFilter.ALL_TIME, vm.uiState.value.periodFilter)
            assertEquals(3, vm.uiState.value.visibleHexes.size)

            vm.setPeriodFilter(TimeLapsePeriodFilter.LAST_30_DAYS)
            assertEquals(TimeLapsePeriodFilter.LAST_30_DAYS, vm.uiState.value.periodFilter)
            // Only hex2 and hex3 fall within last 30 days (hex1 from 400 days ago filtered out)
            assertEquals(setOf(hex2, hex3), vm.uiState.value.visibleHexes.map { it.hexId }.toSet())

            // Prepare share snapshot under LAST_30_DAYS -> MUST enforce SHARE_SAFE_NON_HEALTHKIT (excludes hex3!)
            vm.onIntent(AtlasTimeLapseIntent.PrepareShareSnapshot)
            advanceUntilIdle()
            val ready = assertIs<AtlasTimeLapseEffect.ShareSnapshotReady>(effects.last())
            assertEquals(TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT, ready.snapshot.scope)
            assertEquals(setOf(hex2), ready.snapshot.visibleHexes.map { it.hexId }.toSet())
            assertTrue(ready.snapshot.excludedHealthKitHexCount >= 1)

            // Back to ALL_TIME
            vm.onIntent(AtlasTimeLapseIntent.SetPeriodFilter(TimeLapsePeriodFilter.ALL_TIME))
            assertEquals(TimeLapsePeriodFilter.ALL_TIME, vm.uiState.value.periodFilter)

            effJob.cancel()
        } finally {
            scope.cancel()
        }
    }
}
