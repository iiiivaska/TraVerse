package com.traverse.presentation

import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.Route
import com.traverse.domain.model.RouteManeuver
import com.traverse.domain.model.SavedRoute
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
import com.traverse.presentation.atlas.InMemorySavedRouteLibraryPort
import com.traverse.presentation.atlas.ManualRouteBuilderStatus
import com.traverse.presentation.atlas.SavedRouteLibraryPort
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
import com.traverse.presentation.summary.PostRideSummaryModel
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
import kotlinx.coroutines.CompletableDeferred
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

    @Test
    fun postRideSummaryCountsOnlyNewlyUnlockedHexesOnRepeatRideAndSupportsPrecomputedSummary() = runTest {
        val storage = FakeStoragePort()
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
        val firstRideId = UuidV7.generate(1_759_000_000_000L)
        val repeatRideId = UuidV7.generate(1_760_000_000_000L)
        storage.saveRide(
            Ride(
                id = firstRideId,
                riderId = riderId,
                startedAtMs = 1_759_000_000_000L,
                endedAtMs = 1_759_000_600_000L,
                distanceMeters = 3_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex1, hex2),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )
        storage.saveRide(
            Ride(
                id = repeatRideId,
                riderId = riderId,
                startedAtMs = 1_760_000_000_000L,
                endedAtMs = 1_760_000_600_000L,
                distanceMeters = 3_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex1, hex2),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PostRideSummaryViewModel(
                storagePort = storage,
                circleClipper = FakeCircleClipperPort(),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            // Repeat ride over previously unlocked hexes -> 0 new hexes and cityPercentBefore == cityPercentAfter
            vm.onIntent(PostRideSummaryIntent.LoadRide(repeatRideId))
            advanceUntilIdle()
            val repeatSummary = assertNotNull(vm.uiState.value.summaryModel)
            assertEquals(0, repeatSummary.newHexesCount)
            assertEquals(2.0, repeatSummary.cityPercentAfter, 1e-6)
            assertEquals(repeatSummary.cityPercentAfter, repeatSummary.cityPercentBefore, 1e-6)

            // Precomputed summary passed via LoadRide is honored
            val customPrecomputed = repeatSummary.copy(
                defaultTitle = "Из HUD",
                largestClusterDelta = 5,
            )
            vm.onIntent(PostRideSummaryIntent.LoadRide(repeatRideId, precomputedSummary = customPrecomputed))
            advanceUntilIdle()
            assertEquals("Из HUD", vm.uiState.value.summaryModel?.defaultTitle)
            assertEquals(5, vm.uiState.value.summaryModel?.largestClusterDelta)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun postRideSummaryExcludesTenMinutePauseFromActiveDurationAndUpdatesOnDescentOverride() = runTest {
        val storage = FakeStoragePort()
        val rideId = UuidV7.generate(1_760_000_000_000L)
        val t0 = 1_760_000_000_000L
        // 2 minutes moving (60s seg 0 + 60s seg 1) separated by a 10-minute manual pause gap (600s) + quarantined segment
        val track = Track(
            id = UuidV7.generate(t0 + 1L),
            rideId = rideId,
            segments = listOf(
                TrackSegment(
                    index = 0,
                    points = listOf(
                        TrackPoint(53.9000, 27.5500, timestampMs = t0, altitudeMeters = 200.0, speedMps = 6.0),
                        TrackPoint(53.9032, 27.5500, timestampMs = t0 + 60_000L, altitudeMeters = 210.0, speedMps = 6.0),
                    ),
                ),
                // 10-minute pause gap between t0+60s and t0+660s
                TrackSegment(
                    index = 1,
                    points = listOf(
                        TrackPoint(53.9032, 27.5500, timestampMs = t0 + 660_000L, altitudeMeters = 210.0, speedMps = 6.0),
                        TrackPoint(53.9064, 27.5500, timestampMs = t0 + 720_000L, altitudeMeters = 225.0, speedMps = 6.0),
                    ),
                ),
                TrackSegment(
                    index = 2,
                    points = listOf(
                        TrackPoint(53.9064, 27.5500, timestampMs = t0 + 720_000L, altitudeMeters = 225.0, speedMps = 14.0),
                        TrackPoint(53.9096, 27.5500, timestampMs = t0 + 750_000L, altitudeMeters = 240.0, speedMps = 14.0),
                    ),
                    suspectedMotorized = true,
                ),
            ),
        )
        storage.saveRide(
            Ride(
                id = rideId,
                riderId = riderId,
                startedAtMs = t0,
                endedAtMs = t0 + 750_000L,
                distanceMeters = 711.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex1),
                track = track,
                provenance = RideProvenance(
                    sourceProvider = SourceProvider.NATIVE_GPS,
                    integrityFlag = IntegrityFlag.TRIMMED_MOTORIZED,
                ),
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PostRideSummaryViewModel(
                storagePort = storage,
                circleClipper = FakeCircleClipperPort(),
                redactor = FakeRedactorPort(),
                scope = scope,
                trackHexResolver = { setOf(hex2) },
            )
            vm.onIntent(PostRideSummaryIntent.LoadRide(rideId))
            advanceUntilIdle()

            val summaryBefore = assertNotNull(vm.uiState.value.summaryModel)
            // Only the 2 clean 60s segments count -> 120_000 ms (NOT 750_000 ms!)
            assertEquals(120_000L, summaryBefore.activeDurationMs)
            // 711 m in 120 s = ~21.33 km/h (NOT ~3.4 km/h!)
            assertTrue(summaryBefore.averageSpeedKmh > 20.0 && summaryBefore.averageSpeedKmh < 23.0)
            assertEquals(25.0, summaryBefore.elevationGainMeters, 1e-6)

            // Overriding quarantined descent restores segment 2 (+30s, +15m elevation gain, higher distance & avg speed)
            vm.onIntent(PostRideSummaryIntent.OverrideQuarantinedDescent)
            advanceUntilIdle()
            val summaryAfter = assertNotNull(vm.uiState.value.summaryModel)
            assertFalse(summaryAfter.hasQuarantinedSegments)
            assertEquals(150_000L, summaryAfter.activeDurationMs)
            assertEquals(40.0, summaryAfter.elevationGainMeters, 1e-6)
            assertTrue(summaryAfter.averageSpeedKmh > summaryBefore.averageSpeedKmh)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun atlasMapClearRouteCancelsInFlightSavedRouteAndPastRideLoadAndSelectRegionPackResetsGazetteer() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val storage = FakeStoragePort()
        val moscowPack = RegionPack(
            packId = "ru-mow-moscow",
            name = "Москва",
            packVersion = "v1",
            graphEpochId = "epoch-mow",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("2/000/820/133"),
            sizeBytes = 94L * 1024L * 1024L,
            isDownloaded = true,
            isHomePack = true,
            totalRideableHexCount = 1000L,
        )
        val minskPack = RegionPack(
            packId = "by-hm-minsk",
            name = "Минск",
            packVersion = "v1",
            graphEpochId = "epoch-minsk",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("2/000/820/134"),
            sizeBytes = 61L * 1024L * 1024L,
            isDownloaded = true,
            isHomePack = false,
            totalRideableHexCount = 500L,
        )
        storage.saveRegionPack(moscowPack)
        storage.saveRegionPack(minskPack)

        val savedId = UuidV7.generate(1_760_000_000_001L)
        val savedRoute = SavedRoute(
            id = savedId,
            title = "Задержанный маршрут",
            regionPackId = "by-hm-minsk",
            encodedPolyline6 = QuestRouteMetricsCalculator.encodePolyline(
                listOf(GeoCoordinate(53.9000, 27.5500), GeoCoordinate(53.9100, 27.5600)),
                6,
            ),
            distanceMeters = 1_500.0,
            createdAtMs = clock.currentMs,
        )
        val loadGate = CompletableDeferred<SavedRoute?>()
        val backingLib = InMemorySavedRouteLibraryPort()
        backingLib.saveRoute(savedRoute)
        val slowLibrary = object : SavedRouteLibraryPort by backingLib {
            override suspend fun getRoute(routeId: String): SavedRoute? = loadGate.await()
        }

        val moscowGazGate = CompletableDeferred<List<GazetteerEntry>>()
        val minskGazGate = CompletableDeferred<List<GazetteerEntry>>()
        val gazPort = AtlasGazetteerPort { packId ->
            if (packId == "ru-mow-moscow") moscowGazGate.await() else minskGazGate.await()
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = storage,
                routingEngine = FakeRoutingEnginePort(),
                redactor = FakeRedactorPort(),
                scope = scope,
                clock = clock,
                gazetteerPort = gazPort,
                savedRouteLibrary = slowLibrary,
            )
            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()

            // 1. Start loadSavedRouteForNavigation, then immediately ClearRoute before loadGate resolves
            vm.loadSavedRouteForNavigation(savedId.value)
            advanceUntilIdle()
            vm.onIntent(AtlasMapIntent.ClearRoute)
            loadGate.complete(savedRoute)
            advanceUntilIdle()
            assertNull(vm.uiState.value.plannedRoute)
            assertFalse(vm.uiState.value.isRoutingInProgress)

            // 2. Gazetteer generation guard & reset on SelectRegionPack
            vm.openSearch()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isGazetteerIndexing)

            // Switch pack to Minsk while Moscow gazetteer is still in-flight
            vm.onIntent(AtlasMapIntent.SelectRegionPack("by-hm-minsk"))
            assertTrue(vm.uiState.value.isGazetteerIndexing)

            // Completing stale Moscow load MUST NOT clear isGazetteerIndexing or pollute Minsk results
            moscowGazGate.complete(
                listOf(GazetteerEntry(GazetteerKind.PARK, GeoCoordinate(55.75, 37.62), "Парк Зарядье")),
            )
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isGazetteerIndexing)

            minskGazGate.complete(
                listOf(GazetteerEntry(GazetteerKind.PARK, GeoCoordinate(53.9045, 27.5740), "Парк Горького")),
            )
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isGazetteerIndexing)

            vm.updateSearchQuery("парк")
            assertEquals(1, vm.uiState.value.searchResults.size)
            assertEquals("Парк Горького", vm.uiState.value.searchResults[0].entry.nameRu)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun activeRideHudClearsNavigationRouteOnFinishAndIgnoresStaleInFlightReroute() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort()
        val routeCoords = listOf(
            GeoCoordinate(53.9000, 27.5500),
            GeoCoordinate(53.9050, 27.5500),
            GeoCoordinate(53.9050, 27.5600),
        )
        val navRoute = Route(
            id = UuidV7.generate(1_759_999_000_000L),
            name = "Навигация",
            encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(routeCoords, 6),
            distanceMeters = 1_200.0,
            createdAtMs = clock.currentMs,
        )

        val rerouteGate = CompletableDeferred<Route?>()
        val slowRerouter = object : RoutingEnginePort {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = null
            override suspend fun computeRouteWithPreferences(
                waypoints: List<GeoCoordinate>,
                profile: BikeValhallaProfile,
                preferences: RoutingPreferences,
                maxAlternates: Int,
            ): ComputedRouteCandidates? = rerouteGate.await()?.let { ComputedRouteCandidates(primary = it) }
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(123)),
                redactor = FakeRedactorPort(),
                scope = scope,
                routingEngine = slowRerouter,
            )
            vm.onIntent(
                ActiveRideHudIntent.StartRide(
                    riderId = riderId,
                    navigationRoute = navRoute,
                    navigationWaypoints = listOf(routeCoords.first(), routeCoords.last()),
                ),
            )
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.activeRoute)

            // Trigger 3 off-route fixes so slowRerouter enters in-flight state
            val offRoutePts = listOf(
                GeoCoordinate(53.9015, 27.5530),
                GeoCoordinate(53.9018, 27.5535),
                GeoCoordinate(53.9021, 27.5540),
            )
            for ((idx, pt) in offRoutePts.withIndex()) {
                clock.advanceBy(3_000L)
                vm.onIntent(
                    ActiveRideHudIntent.RecordFix(
                        point = TrackPoint(pt.latDeg, pt.lonDeg, timestampMs = clock.currentMs, speedMps = 6.0, horizontalAccuracyMeters = 5.0),
                        discoveredHexId = hex1,
                        startH3Res8 = if (idx == 0) startRes8 else null,
                    ),
                )
                advanceUntilIdle()
            }
            assertTrue(vm.uiState.value.isRerouting)

            // Finish ride while reroute is still suspended -> must cancel reroute & clear activeRoute
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.SUMMARY, vm.uiState.value.phase)
            assertNull(vm.uiState.value.activeRoute)
            assertFalse(vm.uiState.value.isRerouting)

            // Late reroute completion after finishRide MUST be ignored
            rerouteGate.complete(navRoute.copy(id = UuidV7.generate(clock.currentMs + 500L), name = "Поздний"))
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.SUMMARY, vm.uiState.value.phase)
            assertNull(vm.uiState.value.activeRoute)
            assertEquals(0, vm.uiState.value.rerouteCount)

            // Starting a subsequent free ride (navigationRoute = null) MUST NOT inherit the previous ride's route
            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, navigationRoute = null))
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)
            assertNull(vm.uiState.value.activeRoute)
            assertNull(vm.uiState.value.nextManeuver)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun postRideSummaryScopesCityPercentStrictlyToActiveRegionPackAcrossMultipleRegions() = runTest {
        val storage = FakeStoragePort()
        storage.saveRegionPack(
            RegionPack(
                packId = "ru-mow-moscow",
                name = "Москва",
                packVersion = "v1",
                graphEpochId = "epoch-mow",
                hexDenominatorVersion = 1,
                valhallaTileIds = listOf("2/000/820/133"),
                sizeBytes = 94L * 1024L * 1024L,
                isDownloaded = true,
                isHomePack = true,
                totalRideableHexCount = 100L,
            ),
        )
        storage.saveRegionPack(
            RegionPack(
                packId = "by-hm-minsk",
                name = "Минск",
                packVersion = "v1",
                graphEpochId = "epoch-minsk",
                hexDenominatorVersion = 1,
                valhallaTileIds = listOf("2/000/820/134"),
                sizeBytes = 61L * 1024L * 1024L,
                isDownloaded = true,
                isHomePack = false,
                totalRideableHexCount = 50L,
            ),
        )

        // Prior Minsk ride unlocked hex2 & hex3 (outside Moscow!)
        val minskRideId = UuidV7.generate(1_759_000_000_000L)
        storage.saveRide(
            Ride(
                id = minskRideId,
                riderId = riderId,
                startedAtMs = 1_759_000_000_000L,
                endedAtMs = 1_759_000_600_000L,
                distanceMeters = 4_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex2, hex3),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )
        // New Moscow ride unlocks hex1 (inside Moscow)
        val moscowRideId = UuidV7.generate(1_760_000_000_000L)
        storage.saveRide(
            Ride(
                id = moscowRideId,
                riderId = riderId,
                startedAtMs = 1_760_000_000_000L,
                endedAtMs = 1_760_000_600_000L,
                distanceMeters = 2_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex1),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )

        val packIndex = InMemoryRegionPackHexIndex(
            mapOf(
                "ru-mow-moscow" to setOf(hex1),
                "by-hm-minsk" to setOf(hex2, hex3),
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PostRideSummaryViewModel(
                storagePort = storage,
                circleClipper = FakeCircleClipperPort(),
                redactor = FakeRedactorPort(),
                scope = scope,
                regionPackHexIndex = packIndex,
            )
            vm.onIntent(PostRideSummaryIntent.LoadRide(moscowRideId))
            advanceUntilIdle()

            val summary = assertNotNull(vm.uiState.value.summaryModel)
            assertEquals(1, summary.newHexesCount)
            // Strictly scoped to Moscow (0/100 -> 1/100), NOT inflated by Minsk's hex2 & hex3 (which would be 2% -> 3%)!
            assertEquals(0.0, summary.cityPercentBefore, 1e-6)
            assertEquals(1.0, summary.cityPercentAfter, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun activeRideHudFinalSummaryExcludesQuarantinedMotorizedElevationAndDuration() = runTest {
        val t0 = 1_760_000_000_000L
        val clock = FakeClock(t0)
        val storage = FakeStoragePort()
        val p0 = TrackPoint(53.9000, 27.5500, timestampMs = t0, altitudeMeters = 200.0, speedMps = 6.0)
        val p1 = TrackPoint(53.9032, 27.5500, timestampMs = t0 + 60_000L, altitudeMeters = 210.0, speedMps = 6.0)
        // Simulated motorized segment with huge 500 m GPS altitude spike & 60s motorized duration
        val p2 = TrackPoint(53.9112, 27.5500, timestampMs = t0 + 120_000L, altitudeMeters = 710.0, speedMps = 18.0)

        val recording = FakeRecordingPort().apply {
            onFinalizeRide = { rideId ->
                Track(
                    id = UuidV7.generate(t0 + 1L),
                    rideId = rideId,
                    segments = listOf(
                        TrackSegment(index = 0, points = listOf(p0, p1), suspectedMotorized = false),
                        TrackSegment(index = 1, points = listOf(p1, p2), suspectedMotorized = true),
                    ),
                )
            }
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(77)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.RecordFix(p0, discoveredHexId = hex1, startH3Res8 = startRes8))
            clock.advanceBy(60_000L)
            vm.onIntent(ActiveRideHudIntent.RecordFix(p1, discoveredHexId = hex2))
            clock.advanceBy(60_000L)
            vm.onIntent(ActiveRideHudIntent.RecordFix(p2, discoveredHexId = hex3))
            advanceUntilIdle()

            // Live snapshot accumulated +510 m and 120 s before finalization anti-cheat quarantine
            assertEquals(510.0, vm.uiState.value.elevationGainMeters, 1e-6)
            assertEquals(120_000L, vm.uiState.value.elapsedActiveMs)

            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            val summary = assertNotNull(vm.uiState.value.postRideSummary)
            assertTrue(summary.hasQuarantinedSegments)
            // Finalized summary MUST exclude quarantined motorized segment's +500m spike and 60s duration!
            assertEquals(10.0, summary.elevationGainMeters, 1e-6)
            assertEquals(10.0, vm.uiState.value.elevationGainMeters, 1e-6)
            assertEquals(60_000L, summary.activeDurationMs)
            // Clean segment 0 distance (~356m) / 60s = ~21.3 km/h (NOT halved to ~10.6 km/h by motorized 60s!)
            assertTrue(summary.averageSpeedKmh > 20.0 && summary.averageSpeedKmh < 23.0)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun atlasMapViewModelPersistsSavedRoutesWhenStoragePortImplementsSavedRouteLibraryPort() = runTest {
        val sharedLibrary = InMemorySavedRouteLibraryPort()
        class PersistentStorageDouble : FakeStoragePort(), SavedRouteLibraryPort by sharedLibrary

        val clock = FakeClock(1_760_000_000_000L)
        val wp1 = GeoCoordinate(53.9000, 27.5500)
        val wp2 = GeoCoordinate(53.9050, 27.5560)
        val routing = FakeRoutingEnginePort().apply {
            handler = { wps ->
                Route(
                    id = UuidV7.generate(clock.currentMs),
                    name = "Route",
                    encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(wps, 6),
                    distanceMeters = 800.0,
                    createdAtMs = clock.currentMs,
                )
            }
        }

        val scope1 = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val savedId: String
        try {
            val vm1 = AtlasMapViewModel(
                riderId = riderId,
                storagePort = PersistentStorageDouble(),
                routingEngine = routing,
                redactor = FakeRedactorPort(),
                scope = scope1,
                clock = clock,
            )
            vm1.onIntent(AtlasMapIntent.CalculateRoute(listOf(wp1, wp2)))
            advanceUntilIdle()
            vm1.saveCurrentPlannedRoute("Сохранённый круг")
            advanceUntilIdle()
            assertEquals(1, vm1.uiState.value.savedRoutes.size)
            savedId = vm1.uiState.value.savedRoutes[0].id
        } finally {
            scope1.cancel()
        }

        // Recreate AtlasMapViewModel without passing savedRouteLibrary explicitly
        val scope2 = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm2 = AtlasMapViewModel(
                riderId = riderId,
                storagePort = PersistentStorageDouble(),
                routingEngine = routing,
                redactor = FakeRedactorPort(),
                scope = scope2,
                clock = clock,
            )
            vm2.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()
            assertEquals(1, vm2.uiState.value.savedRoutes.size)
            assertEquals(savedId, vm2.uiState.value.savedRoutes[0].id)
            assertEquals("Сохранённый круг", vm2.uiState.value.savedRoutes[0].title)
        } finally {
            scope2.cancel()
        }
    }

    @Test
    fun repeatPastRideBridgesTrackSegmentGapsViaRoutingEngineAndRejectsUnbridgeableGaps() = runTest {
        val t0 = 1_760_000_000_000L
        val clock = FakeClock(t0)
        val storage = FakeStoragePort()

        // Ride with two clean segments separated by an excised motorized segment (~1.1 km gap)
        val seg1Start = TrackPoint(53.9000, 27.5500, timestampMs = t0, altitudeMeters = 200.0)
        val seg1End = TrackPoint(53.9010, 27.5500, timestampMs = t0 + 30_000L, altitudeMeters = 205.0)
        val motorizedPt = TrackPoint(53.9060, 27.5500, timestampMs = t0 + 90_000L, altitudeMeters = 210.0)
        val seg2Start = TrackPoint(53.9110, 27.5500, timestampMs = t0 + 150_000L, altitudeMeters = 215.0)
        val seg2End = TrackPoint(53.9120, 27.5500, timestampMs = t0 + 180_000L, altitudeMeters = 220.0)

        val gappedRideId = UuidV7.generate(t0 + 1L)
        storage.saveRide(
            Ride(
                id = gappedRideId,
                riderId = riderId,
                title = "Заезд с переездом",
                startedAtMs = t0,
                endedAtMs = t0 + 180_000L,
                distanceMeters = 1_400.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex1),
                track = Track(
                    id = UuidV7.generate(t0 + 2L),
                    rideId = gappedRideId,
                    segments = listOf(
                        TrackSegment(index = 0, points = listOf(seg1Start, seg1End), suspectedMotorized = false),
                        TrackSegment(index = 1, points = listOf(seg1End, motorizedPt, seg2Start), suspectedMotorized = true),
                        TrackSegment(index = 2, points = listOf(seg2Start, seg2End), suspectedMotorized = false),
                    ),
                ),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )

        // Single continuous segment ride -> must preserve exact geometry without calling router
        val singleSegRideId = UuidV7.generate(t0 + 10L)
        storage.saveRide(
            Ride(
                id = singleSegRideId,
                riderId = riderId,
                title = "Непрерывный трек",
                startedAtMs = t0,
                endedAtMs = t0 + 60_000L,
                distanceMeters = 220.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex1),
                track = Track(
                    id = UuidV7.generate(t0 + 11L),
                    rideId = singleSegRideId,
                    segments = listOf(
                        TrackSegment(index = 0, points = listOf(seg1Start, seg1End), suspectedMotorized = false),
                    ),
                ),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )

        val roadDetourPoint = GeoCoordinate(53.9060, 27.5620)
        val bridgeCalls = mutableListOf<List<GeoCoordinate>>()
        var allowBridge = true
        val routing = FakeRoutingEnginePort().apply {
            handler = { wps ->
                bridgeCalls.add(wps)
                if (!allowBridge) {
                    null
                } else {
                    Route(
                        id = UuidV7.generate(clock.currentMs),
                        name = "Bridge",
                        encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(
                            listOf(wps.first(), roadDetourPoint, wps.last()),
                            Route.DEFAULT_POLYLINE_PRECISION,
                        ),
                        distanceMeters = 1_600.0,
                        createdAtMs = clock.currentMs,
                    )
                }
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
                clock = clock,
            )
            val effects = mutableListOf<AtlasMapEffect>()
            val effJob = scope.launch { vm.effects.collect { effects.add(it) } }

            // 1. Single continuous segment preserves exact original geometry with zero router calls
            vm.repeatPastRideAsRoute(singleSegRideId.value, reverse = false)
            advanceUntilIdle()
            assertEquals(0, bridgeCalls.size)
            val singleDecoded = QuestRouteMetricsCalculator.decodePolyline(
                assertNotNull(vm.uiState.value.plannedRoute).encodedPolyline,
                Route.DEFAULT_POLYLINE_PRECISION,
            )
            assertEquals(2, singleDecoded.size)

            // 2. Excised motorized segment gap -> bridged via routingEngine (detour vertex spliced in, NOT straight chord)
            vm.onIntent(AtlasMapIntent.ClearRoute)
            vm.repeatPastRideAsRoute(gappedRideId.value, reverse = false)
            advanceUntilIdle()
            assertEquals(1, bridgeCalls.size)
            assertEquals(seg1End.latDeg, bridgeCalls[0][0].latDeg, 1e-6)
            assertEquals(seg2Start.latDeg, bridgeCalls[0][1].latDeg, 1e-6)
            val bridgedRoute = assertNotNull(vm.uiState.value.plannedRoute)
            val bridgedDecoded = QuestRouteMetricsCalculator.decodePolyline(
                bridgedRoute.encodedPolyline,
                Route.DEFAULT_POLYLINE_PRECISION,
            )
            assertEquals(5, bridgedDecoded.size)
            assertTrue(
                bridgedDecoded.any { kotlin.math.abs(it.lonDeg - roadDetourPoint.lonDeg) < 1e-4 },
                "Bridged route must include road detour geometry rather than a direct straight chord",
            )

            // 3. Reverse mode bridges in reverse direction (seg2Start -> seg1End)
            vm.repeatPastRideAsRoute(gappedRideId.value, reverse = true)
            advanceUntilIdle()
            assertEquals(2, bridgeCalls.size)
            assertEquals(seg2Start.latDeg, bridgeCalls[1][0].latDeg, 1e-6)
            assertEquals(seg1End.latDeg, bridgeCalls[1][1].latDeg, 1e-6)
            assertEquals("Заезд с переездом (обратно)", vm.uiState.value.plannedRoute?.name)

            // 4. Unbridgeable gap (router returns null) -> explicitly rejected, NEVER draws straight line
            vm.onIntent(AtlasMapIntent.ClearRoute)
            effects.clear()
            allowBridge = false
            vm.repeatPastRideAsRoute(gappedRideId.value, reverse = false)
            advanceUntilIdle()
            assertNull(vm.uiState.value.plannedRoute)
            assertNotNull(vm.uiState.value.errorMessage)
            assertEquals(ManualRouteBuilderStatus.ROUTE_UNAVAILABLE, vm.uiState.value.manualRouteBuilderStatus)
            assertTrue(effects.any { it is AtlasMapEffect.RouteUnavailable })

            effJob.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rideDetailScrubberExcludesInterSegmentGapDistanceAndNeverInterpolatesInsideGap() = runTest {
        val t0 = 1_760_000_000_000L
        val storage = FakeStoragePort()
        val rideId = UuidV7.generate(t0)

        // Segment 0: ~1.0 km (lat 53.900 -> 53.909), elevation 200 -> 210 m
        // Gap: ~5.67 km (lat 53.909 -> 53.960) — e.g. manual pause transport or excised motorized segment
        // Segment 1: ~1.0 km (lat 53.960 -> 53.969), elevation 250 -> 260 m
        val seg0 = TrackSegment(
            index = 0,
            points = listOf(
                TrackPoint(53.9000, 27.5500, timestampMs = t0, altitudeMeters = 200.0),
                TrackPoint(53.9090, 27.5500, timestampMs = t0 + 180_000L, altitudeMeters = 210.0),
            ),
            suspectedMotorized = false,
        )
        val motorizedGap = TrackSegment(
            index = 1,
            points = listOf(
                TrackPoint(53.9090, 27.5500, timestampMs = t0 + 180_000L, altitudeMeters = 210.0),
                TrackPoint(53.9600, 27.5500, timestampMs = t0 + 480_000L, altitudeMeters = 250.0),
            ),
            suspectedMotorized = true,
        )
        val seg2 = TrackSegment(
            index = 2,
            points = listOf(
                TrackPoint(53.9600, 27.5500, timestampMs = t0 + 480_000L, altitudeMeters = 250.0),
                TrackPoint(53.9690, 27.5500, timestampMs = t0 + 660_000L, altitudeMeters = 260.0),
            ),
            suspectedMotorized = false,
        )

        storage.saveRide(
            Ride(
                id = rideId,
                riderId = riderId,
                title = "Заезд с 5-км разрывом",
                startedAtMs = t0,
                endedAtMs = t0 + 660_000L,
                distanceMeters = 2_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex1),
                track = Track(
                    id = UuidV7.generate(t0 + 1L),
                    rideId = rideId,
                    segments = listOf(seg0, motorizedGap, seg2),
                ),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = RideDetailViewModel(
                storagePort = storage,
                circleClipper = FakeCircleClipperPort(),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(RideDetailIntent.Load(rideId))
            advanceUntilIdle()

            val samples = vm.uiState.value.elevationScrubSamples
            assertTrue(samples.isNotEmpty())
            // Total scrubbed distance must be ~2.0 km (NOT ~7.67 km with the 5.67 km gap!)
            val maxDistKm = samples.last().distanceKm
            assertTrue(maxDistKm in 1.9..2.1, "Expected ~2.0 km excluding 5 km gap, got $maxDistKm km")

            // Midpoint fraction 0.5 and every sample in [0, 1] must stay strictly on seg0 or seg2, NEVER in the gap!
            val mid = assertNotNull(vm.sampleElevationAt(0.5))
            assertTrue(mid.distanceKm in 0.95..1.05, "Expected midpoint distance ~1.0 km, got ${mid.distanceKm}")
            assertFalse(
                mid.coordinate.latDeg > 53.9091 && mid.coordinate.latDeg < 53.9599,
                "Scrubber midpoint must never land inside the 5 km gap: lat=${mid.coordinate.latDeg}",
            )
            for (step in 0..100) {
                val sample = assertNotNull(vm.sampleElevationAt(step / 100.0))
                val inGap = sample.coordinate.latDeg > 53.9091 && sample.coordinate.latDeg < 53.9599
                assertFalse(inGap, "Sample at $step% fell inside inter-segment gap: lat=${sample.coordinate.latDeg}")
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun atlasTimeLapseDefaultWallClockExcludesPreviousYearRideFromLast30DaysAndThisYear() = runTest {
        val storage = FakeStoragePort()
        // Historical ride from 2020-06-15 UTC (far older than real system wall clock)
        val oldEpochMs = 1_592_179_200_000L
        val oldRideId = UuidV7.generate(oldEpochMs)
        storage.saveRide(
            Ride(
                id = oldRideId,
                riderId = riderId,
                title = "Старый заезд 2020",
                startedAtMs = oldEpochMs,
                endedAtMs = oldEpochMs + 1_800_000L,
                distanceMeters = 8_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex1),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            // Construct WITHOUT passing clock — must use real system wall clock, NOT maxDataEpochMs!
            val vm = AtlasTimeLapseViewModel(
                storagePort = storage,
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(AtlasTimeLapseIntent.Load(reduceMotionEnabled = true))
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.visibleHexes.size)

            vm.onIntent(AtlasTimeLapseIntent.SetPeriodFilter(TimeLapsePeriodFilter.LAST_30_DAYS))
            advanceUntilIdle()
            assertEquals(0, vm.uiState.value.visibleHexes.size)

            vm.onIntent(AtlasTimeLapseIntent.SetPeriodFilter(TimeLapsePeriodFilter.THIS_YEAR))
            advanceUntilIdle()
            assertEquals(0, vm.uiState.value.visibleHexes.size)

            vm.onIntent(AtlasTimeLapseIntent.SetPeriodFilter(TimeLapsePeriodFilter.ALL_TIME))
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.visibleHexes.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun activeRideHudPreservesAttachedLoopWaypointsAcrossStartRideWithoutRoute() = runTest {
        val t0 = 1_760_000_000_000L
        val clock = FakeClock(t0)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort()

        // Loop A -> B -> C -> D -> A (3 intermediate waypoints B, C, D)
        val wpA = GeoCoordinate(53.9000, 27.5500)
        val wpB = GeoCoordinate(53.9050, 27.5600)
        val wpC = GeoCoordinate(53.9100, 27.5500)
        val wpD = GeoCoordinate(53.9050, 27.5400)
        val loopWaypoints = listOf(wpA, wpB, wpC, wpD, wpA)
        val loopRoute = Route(
            id = UuidV7.generate(t0),
            name = "Минское кольцо",
            encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(loopWaypoints, 6),
            distanceMeters = 4_000.0,
            createdAtMs = t0,
        )

        val rerouteWaypointsCaptured = mutableListOf<List<GeoCoordinate>>()
        val routing = FakeRoutingEnginePort().apply {
            handler = { wps ->
                rerouteWaypointsCaptured.add(wps)
                Route(
                    id = UuidV7.generate(clock.currentMs),
                    name = "Rerouted Loop",
                    encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(wps, 6),
                    distanceMeters = 3_800.0,
                    createdAtMs = clock.currentMs,
                )
            }
        }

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
                routingEngine = routing,
            )

            // 1. Attach loop route with 3 intermediate pins BEFORE starting ride
            vm.onIntent(
                ActiveRideHudIntent.AttachNavigationRoute(
                    route = loopRoute,
                    waypoints = loopWaypoints,
                ),
            )
            // 2. StartRide with navigationRoute = null -> must preserve attached loop waypoints!
            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, navigationRoute = null))
            advanceUntilIdle()
            assertEquals(loopRoute.id, vm.uiState.value.activeRoute?.id)

            // 3. Go off-route (> 35 m away, >= 12 m apart, speed >= 1.8 m/s) -> reroute MUST retain intermediate loop pins B, C, D + A
            for (sec in 0..5) {
                clock.advanceBy(3_000L)
                vm.onIntent(
                    ActiveRideHudIntent.RecordFix(
                        point = TrackPoint(
                            latDeg = 53.9020 + sec * 0.0002,
                            lonDeg = 27.5750,
                            timestampMs = clock.currentMs,
                            speedMps = 5.0,
                        ),
                        discoveredHexId = hex1,
                        startH3Res8 = if (sec == 0) startRes8 else null,
                    ),
                )
                advanceUntilIdle()
            }

            assertTrue(rerouteWaypointsCaptured.isNotEmpty(), "Expected off-route reroute to trigger")
            val requestedWps = rerouteWaypointsCaptured.first()
            // Must contain current off-route position + intermediate pins B, C, D + final A (NOT collapsed to [pos, A]!)
            assertTrue(requestedWps.size >= 4, "Intermediate loop waypoints were lost: $requestedWps")
            assertTrue(
                requestedWps.any { kotlin.math.abs(it.latDeg - wpB.latDeg) < 1e-4 && kotlin.math.abs(it.lonDeg - wpB.lonDeg) < 1e-4 },
                "Missing intermediate waypoint B in reroute",
            )
            assertTrue(
                requestedWps.any { kotlin.math.abs(it.latDeg - wpC.latDeg) < 1e-4 && kotlin.math.abs(it.lonDeg - wpC.lonDeg) < 1e-4 },
                "Missing intermediate waypoint C in reroute",
            )
            assertTrue(
                requestedWps.any { kotlin.math.abs(it.latDeg - wpD.latDeg) < 1e-4 && kotlin.math.abs(it.lonDeg - wpD.lonDeg) < 1e-4 },
                "Missing intermediate waypoint D in reroute",
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rideDetailScrubberIncludesDistanceOfSegmentWithoutAltitudeData() = runTest {
        val t0 = 1_760_000_000_000L
        val storage = FakeStoragePort()
        val rideId = UuidV7.generate(t0)

        // Segment 0: ~1.0 km WITHOUT altitudeMeters (and no DEM resolver)
        val seg0NoAlt = TrackSegment(
            index = 0,
            points = listOf(
                TrackPoint(53.9000, 27.5500, timestampMs = t0, altitudeMeters = null),
                TrackPoint(53.9090, 27.5500, timestampMs = t0 + 180_000L, altitudeMeters = null),
            ),
            suspectedMotorized = false,
        )
        // Segment 1: ~1.0 km WITH altitudeMeters
        val seg1WithAlt = TrackSegment(
            index = 1,
            points = listOf(
                TrackPoint(53.9090, 27.5500, timestampMs = t0 + 180_000L, altitudeMeters = 220.0),
                TrackPoint(53.9180, 27.5500, timestampMs = t0 + 360_000L, altitudeMeters = 235.0),
            ),
            suspectedMotorized = false,
        )
        storage.saveRide(
            Ride(
                id = rideId,
                riderId = riderId,
                title = "Частичная высота",
                startedAtMs = t0,
                endedAtMs = t0 + 360_000L,
                distanceMeters = 2_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(hex1),
                track = Track(
                    id = UuidV7.generate(t0 + 1L),
                    rideId = rideId,
                    segments = listOf(seg0NoAlt, seg1WithAlt),
                ),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = RideDetailViewModel(
                storagePort = storage,
                circleClipper = FakeCircleClipperPort(),
                redactor = FakeRedactorPort(),
                scope = scope,
                elevationResolver = null,
            )
            vm.onIntent(RideDetailIntent.Load(rideId))
            advanceUntilIdle()

            val samples = vm.uiState.value.elevationScrubSamples
            assertTrue(samples.isNotEmpty())
            // Total scrubbed distance MUST include seg0 (1 km) + seg1 (1 km) = ~2.0 km!
            assertTrue(
                samples.last().distanceKm in 1.95..2.05,
                "Expected ~2.0 km total scrubber distance, got ${samples.last().distanceKm}",
            )
            // sampleElevationAt(0.0) MUST return start of Segment 0 (53.9000), NOT Segment 1 (53.9090)!
            val startSample = assertNotNull(vm.sampleElevationAt(0.0))
            assertEquals(53.9000, startSample.coordinate.latDeg, 1e-4)
            assertEquals(0.0, startSample.distanceKm, 1e-6)
            // sampleElevationAt(1.0) returns end of Segment 1 (53.9180, 235 m)
            val endSample = assertNotNull(vm.sampleElevationAt(1.0))
            assertEquals(53.9180, endSample.coordinate.latDeg, 1e-4)
            assertEquals(235.0, endSample.elevationMeters, 1e-4)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun saveAndLoadExactLoopRoutePreservesFullNavigationWaypointsIncludingOriginAndClosingLoop() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val storage = FakeStoragePort()
        val library = InMemorySavedRouteLibraryPort()
        val packBBox = com.traverse.domain.quest.RegionBBox(
            minLat = 53.80,
            maxLat = 54.00,
            minLon = 27.40,
            maxLon = 27.70,
        )
        // Rider origin A, user pins B and C, returnToOrigin = true -> full Valhalla sequence [A, B, C, A]
        val originA = GeoCoordinate(53.9000, 27.5500)
        val pinB = GeoCoordinate(53.9080, 27.5620)
        val pinC = GeoCoordinate(53.9150, 27.5480)
        val routing = FakeRoutingEnginePort().apply {
            handler = { wps ->
                Route(
                    id = UuidV7.generate(clock.currentMs),
                    name = "Loop",
                    encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(wps, 6),
                    distanceMeters = 4_200.0,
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
                clock = clock,
                savedRouteLibrary = library,
            )
            vm.onIntent(AtlasMapIntent.EnterExactRouteBuilder)
            vm.onIntent(
                AtlasMapIntent.TapMapForExactWaypoint(
                    coordinate = pinB,
                    riderOrigin = originA,
                    packBBox = packBBox,
                    regionName = "Минск",
                ),
            )
            advanceUntilIdle()
            vm.onIntent(
                AtlasMapIntent.TapMapForExactWaypoint(
                    coordinate = pinC,
                    riderOrigin = originA,
                    packBBox = packBBox,
                    regionName = "Минск",
                ),
            )
            advanceUntilIdle()
            vm.onIntent(AtlasMapIntent.ToggleExactRouteReturnToOrigin)
            advanceUntilIdle()

            // Verify plannedNavigationWaypoints has the complete loop [A, B, C, A] (NOT just [B, C]!)
            assertEquals(listOf(originA, pinB, pinC, originA), vm.uiState.value.plannedNavigationWaypoints)

            // Save -> clear -> load -> verify persisted AND reloaded waypoints preserve full [A, B, C, A]
            vm.saveCurrentPlannedRoute("Петля Минск")
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.savedRoutes.size)
            val savedSummary = vm.uiState.value.savedRoutes[0]
            assertEquals(listOf(originA, pinB, pinC, originA), savedSummary.waypoints)

            vm.onIntent(AtlasMapIntent.ClearRoute)
            assertTrue(vm.uiState.value.plannedNavigationWaypoints.isEmpty())

            vm.loadSavedRouteForNavigation(savedSummary.id)
            advanceUntilIdle()
            assertEquals(listOf(originA, pinB, pinC, originA), vm.uiState.value.plannedNavigationWaypoints)
            assertEquals(
                listOf(originA, pinB, pinC, originA),
                vm.uiState.value.exactWaypoints.map { it.coordinate },
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun importGpxForNavigationResetsIsRoutingInProgressWhenCancellingInFlightRouteCalculation() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val storage = FakeStoragePort()
        val gate = kotlinx.coroutines.CompletableDeferred<Route?>()
        val slowRouting = object : RoutingEnginePort {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = gate.await()
        }

        val validGpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1"><trk><name>Импорт GPX</name><trkseg>
              <trkpt lat="53.9000" lon="27.5500"><ele>200.0</ele></trkpt>
              <trkpt lat="53.9060" lon="27.5580"><ele>215.0</ele></trkpt>
            </trkseg></trk></gpx>
        """.trimIndent()

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = storage,
                routingEngine = slowRouting,
                redactor = FakeRedactorPort(),
                scope = scope,
                clock = clock,
            )

            // 1. Start a suspended route calculation -> isRoutingInProgress == true
            vm.onIntent(
                AtlasMapIntent.CalculateRoute(
                    listOf(GeoCoordinate(53.9000, 27.5500), GeoCoordinate(53.9100, 27.5600)),
                ),
            )
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isRoutingInProgress)

            // 2. Import INVALID GPX while calculation is suspended -> MUST clear isRoutingInProgress!
            vm.importGpxForNavigation("<not-valid-gpx")
            testScheduler.runCurrent()
            assertFalse(vm.uiState.value.isRoutingInProgress)
            assertNotNull(vm.uiState.value.errorMessage)

            // 3. Start another suspended route calculation -> import VALID GPX -> MUST clear isRoutingInProgress!
            vm.onIntent(
                AtlasMapIntent.CalculateRoute(
                    listOf(GeoCoordinate(53.9000, 27.5500), GeoCoordinate(53.9100, 27.5600)),
                ),
            )
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isRoutingInProgress)

            vm.importGpxForNavigation(validGpx)
            testScheduler.runCurrent()
            assertFalse(vm.uiState.value.isRoutingInProgress)
            assertEquals("Импорт GPX", vm.uiState.value.plannedRoute?.name)
            assertNull(vm.uiState.value.errorMessage)

            gate.complete(null)
            advanceUntilIdle()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun postRideSummaryPreservesDisabledAutoPauseStopDurationMatchingActiveRideHud() = runTest {
        val t0 = 1_760_500_000_000L
        val clock = FakeClock(t0)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort()

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val hudVm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(55)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            // Disable Auto-Pause BEFORE starting ride
            hudVm.onIntent(ActiveRideHudIntent.SetAutoPauseEnabled(false))
            hudVm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()

            // Move 10s -> stop 10s (speed 0.0 m/s, same coord) -> move 10s = 30s total active duration
            hudVm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(53.9000, 27.5500, timestampMs = clock.currentMs, speedMps = 5.0),
                    discoveredHexId = hex1,
                    startH3Res8 = startRes8,
                ),
            )
            clock.advanceBy(10_000L)
            hudVm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(53.9005, 27.5500, timestampMs = clock.currentMs, speedMps = 5.0),
                    discoveredHexId = hex1,
                ),
            )
            // 10s complete stop at the same coordinate (would trigger Auto-Pause if enabled!)
            clock.advanceBy(1_000L)
            hudVm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(53.9005, 27.5500, timestampMs = clock.currentMs, speedMps = 0.0),
                ),
            )
            clock.advanceBy(9_000L)
            hudVm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(53.9005, 27.5500, timestampMs = clock.currentMs, speedMps = 0.0),
                ),
            )
            // Resume moving for another 10s
            clock.advanceBy(10_000L)
            hudVm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(53.9010, 27.5500, timestampMs = clock.currentMs, speedMps = 5.0),
                    discoveredHexId = hex2,
                ),
            )
            advanceUntilIdle()
            assertFalse(hudVm.uiState.value.isAutoPaused)
            assertEquals(30_000L, hudVm.uiState.value.elapsedActiveMs)

            hudVm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            val hudSummary = assertNotNull(hudVm.uiState.value.postRideSummary)
            assertEquals(30_000L, hudSummary.activeDurationMs)

            // Load via PostRideSummaryViewModel WITHOUT precomputedSummary (exact TraVerseAppRoot.kt:1292 path!)
            val summaryVm = PostRideSummaryViewModel(
                storagePort = storage,
                circleClipper = FakeCircleClipperPort(),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            summaryVm.onIntent(PostRideSummaryIntent.LoadRide(hudSummary.rideId))
            advanceUntilIdle()

            val loadedSummary = assertNotNull(summaryVm.uiState.value.summaryModel)
            // MUST match HUD's 30s (including the 10s stop because Auto-Pause was disabled!)
            assertEquals(hudSummary.activeDurationMs, loadedSummary.activeDurationMs)
            assertEquals(hudSummary.averageSpeedKmh, loadedSummary.averageSpeedKmh, 1e-6)

            // Also verify direct PostRideSummaryModel.computeActiveDurationMs(ride, autoPauseEnabled = false)
            // includes stops inside a segment while still excluding manual pauses between segments!
            val storedRide = assertNotNull(storage.getRideById(hudSummary.rideId))
            assertEquals(30_000L, PostRideSummaryModel.computeActiveDurationMs(storedRide, autoPauseEnabled = false))
            assertTrue(
                PostRideSummaryModel.computeActiveDurationMs(storedRide, autoPauseEnabled = true) < 30_000L,
                "With autoPauseEnabled=true, the 10s stop must be excluded from active duration",
            )
        } finally {
            scope.cancel()
        }
    }
}
