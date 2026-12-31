package com.traverse.app.di

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import com.traverse.adapters.nativebridge.NativeRoutingBridge
import com.traverse.adapters.nativebridge.NativeRouteResponse
import com.traverse.adapters.nativebridge.TvRouteCosting
import com.traverse.adapters.nativebridge.TvRouteStatus
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.app.ui.io.AndroidLocationFeedMapper
import com.traverse.app.ui.io.AndroidShareExportGateway
import com.traverse.app.ui.io.PostcardGeometryLayout
import com.traverse.app.ui.model.BikeGarageIntentFactory
import com.traverse.app.ui.model.HudBannerDirection
import com.traverse.app.ui.model.InitialQuestTriggerPolicy
import com.traverse.app.ui.model.RideHudActiveTimer
import com.traverse.app.ui.model.RideHudRouteBannerCalculator
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RegionBBox
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.atlas.AtlasMapViewModel
import com.traverse.presentation.garage.BikeGarageIntent
import com.traverse.presentation.garage.BikeGarageViewModel
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.storage.JvmStorageFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidParityPr3Test {

    @Test
    fun hudActiveTimerTicksInRecordingPausesCleanlyAndNeverAccumulatesPausedTimeOnResume() {
        val timer = RideHudActiveTimer()
        val rideStart = 1_770_000_000_000L

        assertEquals(0L, timer.onStateChanged(RideRecordingPhase.RECORDING, rideStart, nowMonoMs = 10_000L))
        assertEquals(5_000L, timer.elapsedActiveMs(nowMonoMs = 15_000L))

        // Pause at t=15s -> stays frozen at 5s across a 30s pause
        assertEquals(5_000L, timer.onStateChanged(RideRecordingPhase.PAUSED, rideStart, nowMonoMs = 15_000L))
        assertEquals(5_000L, timer.elapsedActiveMs(nowMonoMs = 45_000L))

        // Resume at t=45s -> 1s later must read 6s, NOT 36s!
        assertEquals(5_000L, timer.onStateChanged(RideRecordingPhase.RECORDING, rideStart, nowMonoMs = 45_000L))
        assertEquals(6_000L, timer.elapsedActiveMs(nowMonoMs = 46_000L))

        // New ride resets accumulator cleanly
        assertEquals(0L, timer.onStateChanged(RideRecordingPhase.RECORDING, rideStart + 100_000L, nowMonoMs = 50_000L))
        assertEquals(2_000L, timer.elapsedActiveMs(nowMonoMs = 52_000L))

        // IDLE resets to 0
        assertEquals(0L, timer.onStateChanged(RideRecordingPhase.IDLE, null, nowMonoMs = 60_000L))
    }

    @Test
    fun hudProjectionUsesLiveRouteBannerDynamicScrubberLabelAndExplicitFinishState() {
        val freeRideHud = TraVerseUiProjector.projectRideHud(
            state = ActiveRideHudUiState(
                phase = RideRecordingPhase.RECORDING,
                startedAtMs = 1_770_000_000_000L,
            ),
            liveElapsedMs = 12_000L,
            questTargetKm = null,
            plannedRoutePoints = emptyList(),
        )
        assertEquals("00:12", freeRideHud.elapsedText)
        assertEquals("СВОБОДНЫЙ ЗАЕЗД", freeRideHud.questScrubberLabel)
        assertEquals("ЗАПИСЬ ТРЕКА · ОФЛАЙН WAL 1 ГЦ", freeRideHud.bannerInstructionText)
        assertFalse(freeRideHud.hasPlannedRoute)
        assertTrue(freeRideHud.canFinishRide)

        val routePoints = listOf(
            GeoCoordinate(55.7558, 37.6176),
            GeoCoordinate(55.7580, 37.6176), // North ~245 m
            GeoCoordinate(55.7580, 37.6240), // Turn right (East) ~400 m
        )
        val questHud = TraVerseUiProjector.projectRideHud(
            state = ActiveRideHudUiState(
                phase = RideRecordingPhase.PAUSED,
                startedAtMs = 1_770_000_000_000L,
                distanceMeters = 1_500.0,
                confirmedFixCount = 40,
            ),
            liveElapsedMs = 185_000L,
            questTargetKm = 6.0,
            plannedRoutePoints = routePoints,
            lastLiveCoordinate = GeoCoordinate(55.7579, 37.6176),
            questTitle = "Северный коридор · Москва",
        )
        assertEquals("03:05", questHud.elapsedText)
        assertEquals("6.0 КМ", questHud.questScrubberLabel)
        assertEquals("4.5", questHud.remainingQuestKmText)
        assertEquals(0.25f, questHud.progressFraction, 1e-3f)
        assertTrue(questHud.hasPlannedRoute)
        assertEquals(HudBannerDirection.TURN_RIGHT, questHud.bannerDirection)
        assertTrue(questHud.bannerInstructionText.contains("НАПРАВО"))
        assertFalse(questHud.bannerInstructionText.contains("НАБЕРЕЖНАЯ"))
        assertTrue(questHud.canFinishRide)

        val idleHud = TraVerseUiProjector.projectRideHud(ActiveRideHudUiState(phase = RideRecordingPhase.IDLE))
        assertFalse(idleHud.canFinishRide)
    }

    @Test
    fun mockLocationAcceptanceIsStrictlyGatedByAllowMockLocationsFlag() {
        assertNull(
            AndroidLocationFeedMapper.toTrackPoint(
                latDeg = 55.7558,
                lonDeg = 37.6176,
                timestampMs = 1_770_000_000_000L,
                altitudeMeters = 145.0,
                horizontalAccuracyMeters = 5.0,
                speedMps = 5.5,
                isMockLocation = true,
                allowMockLocations = false,
            ),
            "Release builds MUST reject mock locations",
        )
        val debugPoint = AndroidLocationFeedMapper.toTrackPoint(
            latDeg = 55.7558,
            lonDeg = 37.6176,
            timestampMs = 1_770_000_000_000L,
            altitudeMeters = 145.0,
            horizontalAccuracyMeters = 5.0,
            speedMps = 5.5,
            isMockLocation = true,
            allowMockLocations = true,
        )
        assertNotNull(debugPoint, "Debug E2E mode must accept mock emulator locations")
        assertEquals(55.7558, debugPoint.latDeg, 1e-6)
    }

    @Test
    fun postcardLayoutHonorsZeroZoneStateAndPreservesClippedTrksegGapsWithZeroChords() {
        val idGen = UuidV7Generator(Clock { 1_770_000_000_000L }, Random(301))
        val rideId = idGen.next()
        val seg1 = TrackSegment(
            index = 0,
            points = listOf(
                TrackPoint(55.7500, 37.6000, 1_770_000_000_000L, 140.0, 4.0, 5.0),
                TrackPoint(55.7520, 37.6050, 1_770_000_020_000L, 141.0, 4.0, 5.0),
            ),
        )
        val seg2 = TrackSegment(
            index = 1,
            points = listOf(
                TrackPoint(55.7600, 37.6200, 1_770_000_120_000L, 143.0, 4.0, 5.0),
                TrackPoint(55.7630, 37.6280, 1_770_000_140_000L, 144.0, 4.0, 5.0),
            ),
        )

        // 0 active Privacy Zones -> honest "ЗОНА НЕ ЗАДАНА" and chip hidden
        val snapshotZeroZones = UnifiedExportSnapshot(
            rideId = rideId,
            seed = 1L,
            appliedTrimMeters = 0.0,
            maskedTrackSegments = listOf(seg1),
            maskedFogCorridors = emptyList(),
            maskedHexIds = setOf(HexId(0x8a11aa688007fffL)),
            appliedZoneIds = emptyList(),
        )
        val specZero = PostcardGeometryLayout.buildRenderSpec(
            rideTitle = "Утренний заезд",
            distanceKmText = "4.2",
            confirmedNewHexCount = 0,
            snapshot = snapshotZeroZones,
            activePrivacyZoneCount = 0,
        )
        assertEquals("ЗОНА НЕ ЗАДАНА", specZero.headerBadgeText)
        assertEquals("Privacy Zone не задана", specZero.privacyBadgeText)
        assertEquals("0 гексов · 4,2 км", specZero.heroMetricText)
        val unknown = PostcardGeometryLayout.buildRenderSpec(
            rideTitle = "Повторный проезд",
            distanceKmText = "4.2",
            confirmedNewHexCount = null,
            snapshot = snapshotZeroZones,
        )
        assertEquals("4,2 км", unknown.heroMetricText)
        assertFalse(specZero.showPrivacyZoneChip)
        assertEquals("© OpenStreetMap contributors", specZero.attributionText)
        assertEquals("PostcardRenderSpec(<redacted>)", specZero.toString())
        assertEquals(1, specZero.geometry.segments.size)
        assertTrue(specZero.geometry.gapMarkers.isEmpty())

        // >=1 active Privacy Zone -> "ДОМ СКРЫТ", 2 separate segments (zero bridging chord)
        val snapshotClipped = UnifiedExportSnapshot(
            rideId = rideId,
            seed = 42L,
            appliedTrimMeters = 95.0,
            maskedTrackSegments = listOf(seg1, seg2),
            maskedFogCorridors = emptyList(),
            maskedHexIds = setOf(HexId(0x8a11aa688007fffL)),
            appliedZoneIds = listOf(idGen.next()),
        )
        val specClipped = PostcardGeometryLayout.buildRenderSpec(
            rideTitle = "Заезд мимо дома",
            distanceKmText = "6.4",
            confirmedNewHexCount = 8,
            snapshot = snapshotClipped,
            activePrivacyZoneCount = 1,
        )
        assertEquals("ДОМ СКРЫТ", specClipped.headerBadgeText)
        assertEquals("Privacy Zone скрыта", specClipped.privacyBadgeText)
        assertEquals("6,4 км", specClipped.heroMetricText)
        assertTrue(specClipped.showPrivacyZoneChip)
        assertEquals(2, specClipped.geometry.segments.size)
        assertEquals(1, specClipped.geometry.gapMarkers.size)

        // Verify share summary text also honors 0 vs >=1 zone state and includes OSM attribution
        val zeroSummary = AndroidShareExportGateway.buildShareSummaryText("Утро", "4.2", snapshotZeroZones, 0)
        assertTrue(zeroSummary.contains("Privacy Zone не задана"))
        assertTrue(zeroSummary.contains("© OpenStreetMap contributors"))
        assertFalse(zeroSummary.contains("гекс"))
        val confirmedZeroSummary = AndroidShareExportGateway.buildShareSummaryText(
            "Утро", "4.2", snapshotZeroZones, confirmedNewHexCount = 0,
        )
        assertTrue(confirmedZeroSummary.contains("0 гексов"))
        val clippedSummary = AndroidShareExportGateway.buildShareSummaryText("Вечер", "6.4", snapshotClipped, 1)
        assertTrue(clippedSummary.contains("скрыто 1 зон"))
        assertTrue(clippedSummary.contains("95 м"))
    }

    @Test
    fun p2FixesDeferInitialQuestUntilAtlasLoadsPreserveBikeModelAndHidePrimaryToggle() = runTest {
        // P2-1: InitialQuestTriggerPolicy blocks auto-quest until AtlasMapIntent.Load completes
        assertFalse(
            InitialQuestTriggerPolicy.shouldAutoGenerateQuest(
                usePreviewFixtures = false,
                isPackInstalled = true,
                hasAtlasLoadedOnce = false,
                isAtlasLoading = false,
                hasPlannedRoute = false,
                isRoutingInProgress = false,
            ),
            "Cold start must NOT generate quest before initial AtlasMapIntent.Load completes",
        )
        assertFalse(
            InitialQuestTriggerPolicy.shouldAutoGenerateQuest(
                usePreviewFixtures = false,
                isPackInstalled = true,
                hasAtlasLoadedOnce = true,
                isAtlasLoading = true,
                hasPlannedRoute = false,
                isRoutingInProgress = false,
            ),
        )
        assertTrue(
            InitialQuestTriggerPolicy.shouldAutoGenerateQuest(
                usePreviewFixtures = false,
                isPackInstalled = true,
                hasAtlasLoadedOnce = true,
                isAtlasLoading = false,
                hasPlannedRoute = false,
                isRoutingInProgress = false,
            ),
        )

        // End-to-end P2-1 verification: after AtlasMapIntent.Load loads unlocked hexes from SQLite,
        // the very first quest (variantIndex = 0) skips already-unlocked sector 0!
        val dispatcher = StandardTestDispatcher(testScheduler)
        val clock = Clock { 1_770_400_000_000L }
        val idGen = UuidV7Generator(clock, Random(302))
        val riderId = idGen.next()
        val bundle = JvmStorageFactory.createInMemory()
        try {
            val center = GeoCoordinate(55.7558, 37.6176)
            val bbox = RegionBBox(minLat = 55.70, maxLat = 55.79, minLon = 37.52, maxLon = 37.68)
            val cellForCoord: (Double, Double) -> HexId = { lat, lon ->
                val qLat = (lat * 1000.0).toLong()
                val qLon = (lon * 1000.0).toLong()
                HexId(((qLat and 0xFFFFFFL) shl 24) or (qLon and 0xFFFFFFL) or 1L)
            }
            val unblockedFirstPlan = QuestRouteMetricsCalculator.fogQuestWaypoints(
                center = center,
                bbox = bbox,
                unlockedHexIds = emptySet(),
                cellResolver = cellForCoord,
                variantIndex = 0,
            )
            val sector0GoalHex = cellForCoord(unblockedFirstPlan.waypoints.last().latDeg, unblockedFirstPlan.waypoints.last().lonDeg)
            bundle.repository.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    startedAtMs = 1_770_400_000_000L,
                    endedAtMs = 1_770_400_600_000L,
                    distanceMeters = 1_500.0,
                    startH3Res8 = HexId(0x8811aa6881fffffL),
                    unlockedHexIds = setOf(sector0GoalHex),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )

            val lastCosting = AtomicReference<TvRouteCosting?>(null)
            val routingAdapter = NativeRoutingAdapter(
                bridge = object : NativeRoutingBridge {
                    override fun abiVersion(): Int = 1
                    override fun openActor(tilesTarPath: String): Long = 1L
                    override fun closeActor(actorHandle: Long) = Unit
                    override fun workerStackSize(actorHandle: Long): Long = 16L * 1024L * 1024L
                    override fun route(
                        actorHandle: Long,
                        waypoints: List<GeoCoordinate>,
                        searchCutoffMeters: Double,
                        stepsFactor: Double,
                    ): NativeRouteResponse = route(actorHandle, waypoints, searchCutoffMeters, stepsFactor, TvRouteCosting.BICYCLE)

                    override fun route(
                        actorHandle: Long,
                        waypoints: List<GeoCoordinate>,
                        searchCutoffMeters: Double,
                        stepsFactor: Double,
                        costing: TvRouteCosting,
                    ): NativeRouteResponse {
                        lastCosting.set(costing)
                        return NativeRouteResponse(
                            status = TvRouteStatus.OK,
                            distanceMeters = 3200.0,
                            durationSeconds = 600.0,
                            maxSnapDistanceMeters = 10.0,
                            tilesTraversed = 1,
                            polyline6 = "_p~iF~ps|U_ulLnnqC",
                        )
                    }
                },
                clock = clock,
                uuidGenerator = idGen,
                redactor = TraVerseRedactor(),
            )
            assertTrue(routingAdapter.open("/tmp/test_tiles.tar"))

            val atlasVm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = bundle.repository,
                routingEngine = routingAdapter,
                redactor = TraVerseRedactor(),
                scope = CoroutineScope(dispatcher),
            )
            atlasVm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()
            val loadedUnlocked = atlasVm.uiState.value.territory.unlockedHexes.mapTo(HashSet()) { it.id }
            assertTrue(sector0GoalHex in loadedUnlocked)

            val deferredFirstPlan = QuestRouteMetricsCalculator.fogQuestWaypoints(
                center = center,
                bbox = bbox,
                unlockedHexIds = loadedUnlocked,
                cellResolver = cellForCoord,
                variantIndex = 0,
            )
            assertFalse(
                deferredFirstPlan.sectorTitleRu == unblockedFirstPlan.sectorTitleRu,
                "Deferred initial quest must filter out already-unlocked sector 0",
            )

            // Area 3 check: setting active Garage bike profile routes via matching tv_route_costing_t
            routingAdapter.setDefaultBikeProfile(BikeValhallaProfile.MTB)
            atlasVm.onIntent(AtlasMapIntent.CalculateRoute(deferredFirstPlan.waypoints))
            advanceUntilIdle()
            assertEquals(TvRouteCosting.MTB, lastCosting.get())

            // P2-2: Preserving existing bike.model during Garage edit
            val garageVm = BikeGarageViewModel(
                storagePort = bundle.repository,
                scheduleStore = com.traverse.presentation.garage.InMemoryMaintenanceScheduleStore(),
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = idGen,
                redactor = TraVerseRedactor(),
                scope = CoroutineScope(dispatcher),
            )
            garageVm.onIntent(
                BikeGarageIntent.AddBike(
                    name = "Canyon Grizl",
                    brand = BikeValhallaProfile.LIGHT_GRAVEL.storageCode,
                    model = "CF SL 7",
                    makePrimary = true,
                ),
            )
            advanceUntilIdle()
            val createdBike = garageVm.uiState.value.bikes.single().bike
            assertEquals("CF SL 7", createdBike.model)

            val updateIntent = BikeGarageIntentFactory.buildUpdateBikeIntent(
                state = garageVm.uiState.value,
                bikeId = createdBike.id,
                name = "Canyon Grizl Pro",
                profile = BikeValhallaProfile.ROAD,
            )
            assertEquals("CF SL 7", updateIntent.model, "UpdateBike intent must preserve existing bike.model")
            garageVm.onIntent(updateIntent)
            advanceUntilIdle()
            val editedBike = garageVm.uiState.value.bikes.single().bike
            assertEquals("Canyon Grizl Pro", editedBike.name)
            assertEquals(BikeValhallaProfile.ROAD.storageCode, editedBike.brand)
            assertEquals("CF SL 7", editedBike.model, "Saved bike must NOT overwrite model with null")

            // P2-3: Primary toggle hidden when editing an already-primary bike
            assertFalse(BikeGarageIntentFactory.shouldShowPrimaryToggleInBikeEditor(isEditing = true, activeBikeIsPrimary = true))
            assertTrue(BikeGarageIntentFactory.shouldShowPrimaryToggleInBikeEditor(isEditing = true, activeBikeIsPrimary = false))
            assertTrue(BikeGarageIntentFactory.shouldShowPrimaryToggleInBikeEditor(isEditing = false, activeBikeIsPrimary = true))
        } finally {
            bundle.close()
        }
    }

    @Test
    fun resolvesFullMoscowByLargestBBoxAreaFallsBackToCenterAndSoftUpgradesPreservingSqlite() = runTest {
        assertEquals("Москва", RegionPackManifestParser.defaultDisplayNameFor("ru-mow-moscow"))
        assertEquals("Москва · Центр", RegionPackManifestParser.defaultDisplayNameFor("ru-mow-moscow-center"))

        val centerEntry = RegionPackCatalogEntry(
            packId = "ru-mow-moscow-center",
            displayName = "Moscow Center",
            bbox = RegionPackCatalogBBox(minLon = 37.52, minLat = 55.70, maxLon = 37.68, maxLat = 55.79),
            totalBytes = 21_271_447L,
            hexCount = 6730,
            manifestPath = "packs/ru-mow-moscow-center/2026.12.19/manifest.json",
            manifestSha256 = "a".repeat(64),
            epoch = "epoch-center",
        )
        val fullEntry = RegionPackCatalogEntry(
            packId = "ru-mow-moscow",
            displayName = "Moscow",
            bbox = RegionPackCatalogBBox(minLon = 37.32, minLat = 55.57, maxLon = 37.88, maxLat = 55.92),
            totalBytes = 120_000_000L,
            hexCount = 65_000,
            manifestPath = "packs/ru-mow-moscow/2026.12.19/manifest.json",
            manifestSha256 = "b".repeat(64),
            epoch = "epoch-full",
        )
        val kremlin = GeoCoordinate(55.7520, 37.6175)
        val outerMkad = GeoCoordinate(55.8600, 37.4200)
        val outside = GeoCoordinate(52.5200, 13.4050)

        // 1. Overlapping center coordinate picks LARGEST bbox area (ru-mow-moscow beats ru-mow-moscow-center)
        val resolvedOverlap = RegionPackInstallCoordinator.resolvePreferredCatalogEntry(
            packs = listOf(centerEntry, fullEntry),
            lastKnownLocation = kremlin,
        )
        assertEquals("ru-mow-moscow", resolvedOverlap?.packId)

        // 2. Outer Moscow coordinate inside MKAD matches ru-mow-moscow
        val resolvedOuter = RegionPackInstallCoordinator.resolvePreferredCatalogEntry(
            packs = listOf(centerEntry, fullEntry),
            lastKnownLocation = outerMkad,
        )
        assertEquals("ru-mow-moscow", resolvedOuter?.packId)

        // 3. No GPS / outside all bboxes -> prefers ru-mow-moscow when present
        assertEquals(
            "ru-mow-moscow",
            RegionPackInstallCoordinator.resolvePreferredCatalogEntry(listOf(centerEntry, fullEntry), outside)?.packId,
        )
        assertEquals(
            "ru-mow-moscow",
            RegionPackInstallCoordinator.resolvePreferredCatalogEntry(listOf(centerEntry, fullEntry), null)?.packId,
        )

        // 4. Fallback to ru-mow-moscow-center TODAY when ru-mow-moscow is absent from catalog.json
        assertEquals(
            "ru-mow-moscow-center",
            RegionPackInstallCoordinator.resolvePreferredCatalogEntry(listOf(centerEntry), null)?.packId,
        )
        assertEquals(
            "ru-mow-moscow-center",
            RegionPackInstallCoordinator.resolvePreferredCatalogEntry(listOf(centerEntry), outerMkad)?.packId,
        )

        // 5. Soft background auto-upgrade from installed ru-mow-moscow-center -> ru-mow-moscow preserving main.sqlite
        val tempRoot = Files.createTempDirectory("traverse-pr3-soft-upgrade").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_500_000_000L }
            val idGen = UuidV7Generator(clock, Random(303))
            val paths = TraVerseStoragePaths(
                mainDbFile = File(tempRoot, "storage/main.sqlite"),
                healthKitDbFile = File(tempRoot, "healthkit/hk.sqlite"),
                cacheDbFile = File(tempRoot, "cache/unlocked_hexes.sqlite"),
                walDirectory = File(tempRoot, "wal"),
                importCheckpointsFile = File(tempRoot, "import_checkpoints/checkpoints.tsv"),
                diagnosticsDirectory = File(tempRoot, "diagnostics"),
            )
            paths.mainDbFile.parentFile?.mkdirs()
            paths.healthKitDbFile.parentFile?.mkdirs()
            paths.cacheDbFile.parentFile?.mkdirs()
            paths.walDirectory.mkdirs()

            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            try {
                val riderId = idGen.next()
                val existingRideId = idGen.next()
                bundle.repository.saveRide(
                    Ride(
                        id = existingRideId,
                        riderId = riderId,
                        title = "Saved Center Ride",
                        startedAtMs = 1_770_500_000_000L,
                        endedAtMs = 1_770_500_900_000L,
                        distanceMeters = 5_100.0,
                        startH3Res8 = HexId(0x8811aa6881fffffL),
                        unlockedHexIds = setOf(HexId(0x8a11aa688007fffL)),
                        provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                    ),
                )

                val regionPacksRoot = File(tempRoot, "region_packs")
                val bmCenter = "center-bm".toByteArray()
                val rtCenter = "center-rt".toByteArray()
                val hxCenter = "center-hx".toByteArray()
                val manifestCenter = buildManifestJson(
                    packId = "ru-mow-moscow-center",
                    basemap = bmCenter,
                    routing = rtCenter,
                    hexIndex = hxCenter,
                    minLon = 37.52,
                    minLat = 55.70,
                    maxLon = 37.68,
                    maxLat = 55.79,
                    hexCount = 6730,
                )
                val centerDir = File(regionPacksRoot, "ru-mow-moscow-center").apply { mkdirs() }
                File(centerDir, "basemap.pmtiles").writeBytes(bmCenter)
                File(centerDir, "routing.tar").writeBytes(rtCenter)
                File(centerDir, "hex_index.bin.zst").writeBytes(hxCenter)
                File(centerDir, "manifest.json").writeBytes(manifestCenter)

                val bmFull = ByteArray(1024) { 0x1A }
                val rtFull = ByteArray(2048) { 0x2B }
                val hxFull = ByteArray(256) { 0x3C }
                val manifestFull = buildManifestJson(
                    packId = "ru-mow-moscow",
                    basemap = bmFull,
                    routing = rtFull,
                    hexIndex = hxFull,
                    minLon = 37.32,
                    minLat = 55.57,
                    maxLon = 37.88,
                    maxLat = 55.92,
                    hexCount = 65_000,
                )
                val fullCatalogJson = """
                    {
                      "schema_version": 1,
                      "generated_at": "2026-12-19T12:00:00Z",
                      "packs": [
                        {
                          "pack_id": "ru-mow-moscow",
                          "display_name": "Москва",
                          "bbox": { "min_lon": 37.32, "min_lat": 55.57, "max_lon": 37.88, "max_lat": 55.92 },
                          "total_bytes": ${bmFull.size + rtFull.size + hxFull.size + manifestFull.size},
                          "hex_count": 65000,
                          "manifest_path": "packs/ru-mow-moscow/2026.12.19/manifest.json",
                          "manifest_sha256": "${sha256Hex(manifestFull)}",
                          "epoch": "epoch-full"
                        },
                        {
                          "pack_id": "ru-mow-moscow-center",
                          "display_name": "Москва · Центр",
                          "bbox": { "min_lon": 37.52, "min_lat": 55.70, "max_lon": 37.68, "max_lat": 55.79 },
                          "total_bytes": ${bmCenter.size + rtCenter.size + hxCenter.size + manifestCenter.size},
                          "hex_count": 6730,
                          "manifest_path": "packs/ru-mow-moscow-center/2026.12.19/manifest.json",
                          "manifest_sha256": "${sha256Hex(manifestCenter)}",
                          "epoch": "epoch-center"
                        }
                      ]
                    }
                """.trimIndent().toByteArray(Charsets.UTF_8)

                var failFullDownload = true
                val transport = RegionPackHttpTransport { url, _ ->
                    if (failFullDownload && url.contains("/ru-mow-moscow/")) {
                        throw IOException("Transient network error during soft upgrade")
                    }
                    val payload = when {
                        url.endsWith("/catalog.json") -> fullCatalogJson
                        url.endsWith("/ru-mow-moscow/2026.12.19/manifest.json") -> manifestFull
                        url.endsWith("/ru-mow-moscow/2026.12.19/basemap.pmtiles") -> bmFull
                        url.endsWith("/ru-mow-moscow/2026.12.19/routing.tar") -> rtFull
                        url.endsWith("/ru-mow-moscow/2026.12.19/hex_index.bin.zst") -> hxFull
                        else -> throw IOException("Unexpected URL: $url")
                    }
                    RegionPackHttpResponse(200, url, emptyMap(), ByteArrayInputStream(payload))
                }

                val prefs = AndroidLocalPreferences.inMemory().apply {
                    activeRegionPackId = AndroidLocalPreferences.LEGACY_MOSCOW_CENTER_PACK_ID
                }
                val catalogClient = RegionPackCatalogClient(
                    baseUrl = "https://cdn.traverse.test",
                    cacheFile = File(regionPacksRoot, ".catalog-cache.json"),
                    transport = transport,
                    ioDispatcher = dispatcher,
                )
                val coordinatorRef = AtomicReference<RegionPackInstallCoordinator?>(null)
                val downloader = AndroidRegionPackDownloadAdapter(
                    root = regionPacksRoot,
                    catalogClient = catalogClient,
                    transport = transport,
                    onPackInstalled = { meta -> coordinatorRef.get()?.persistInstalledPack(meta) },
                    ioDispatcher = dispatcher,
                )
                var reloadCount = 0
                val coordinator = RegionPackInstallCoordinator(
                    regionPacksRoot = regionPacksRoot,
                    defaultPackId = prefs.activeRegionPackId,
                    catalogClient = catalogClient,
                    downloadPack = downloader::resumeDownload,
                    storage = bundle.repository,
                    clock = clock,
                    redactor = TraVerseRedactor(),
                    scope = CoroutineScope(dispatcher),
                    onAtlasReload = { reloadCount++ },
                    onActivePackIdChanged = { prefs.activeRegionPackId = it },
                )
                coordinatorRef.set(coordinator)

                // Initial state mounts existing ru-mow-moscow-center
                val initial = coordinator.uiState.value as RegionPackDownloadUiState.Installed
                assertEquals("ru-mow-moscow-center", initial.packDir.name)

                // Failed background upgrade MUST keep activeRegionPackId on ru-mow-moscow-center and keep Installed
                coordinator.prefetchCatalog()
                advanceUntilIdle()
                assertEquals("ru-mow-moscow-center", prefs.activeRegionPackId)
                assertEquals(
                    "ru-mow-moscow-center",
                    (coordinator.uiState.value as RegionPackDownloadUiState.Installed).packDir.name,
                )

                // Healthy soft auto-upgrade downloads, verifies SHA-256, atomically swaps, switches activeRegionPackId, and preserves main.sqlite
                failFullDownload = false
                coordinator.prefetchCatalog()
                advanceUntilIdle()
                assertEquals("ru-mow-moscow", prefs.activeRegionPackId)
                val upgraded = coordinator.uiState.value as RegionPackDownloadUiState.Installed
                assertEquals("ru-mow-moscow", upgraded.packDir.name)
                assertTrue(reloadCount >= 1)

                // main.sqlite existing Ride + unlocked Hexes are 100% preserved, and ru-mow-moscow is saved as home pack
                assertNotNull(bundle.repository.getRideById(existingRideId))
                assertEquals(1, bundle.repository.getLiveUnlockedHexes().size)
                val fullPackRow = bundle.repository.getAllRegionPacks().firstOrNull { it.packId == "ru-mow-moscow" }
                assertNotNull(fullPackRow)
                assertTrue(fullPackRow.isDownloaded)
                assertTrue(fullPackRow.isHomePack)
            } finally {
                bundle.close()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun liveHostJniBridgeRejectsInvalidCostingCodeSafely() {
        val libPath = System.getProperty("traverse.jni.lib.path") ?: return
        val jni = JvmJniNativeBridge.loadFromAbsolutePath(libPath)
        val waypoints = listOf(GeoCoordinate(55.7510, 37.6170), GeoCoordinate(55.7600, 37.6300))
        // Stale actor handle returns ERR_INVALID_ARG cleanly across all TvRouteCosting values
        for (costing in TvRouteCosting.entries) {
            val resp = jni.routing.route(
                actorHandle = 999_999L,
                waypoints = waypoints,
                searchCutoffMeters = 500.0,
                stepsFactor = 50.0,
                costing = costing,
            )
            assertEquals(TvRouteStatus.ERR_INVALID_ARG, resp.status)
            assertTrue(abs(resp.distanceMeters) < 1e-6)
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun buildManifestJson(
        packId: String,
        basemap: ByteArray,
        routing: ByteArray,
        hexIndex: ByteArray,
        minLon: Double,
        minLat: Double,
        maxLon: Double,
        maxLat: Double,
        hexCount: Int,
    ): ByteArray = """
        {
          "schema_version": 1,
          "pack_id": "$packId",
          "pack_version": "2026.12.19",
          "graph_epoch_id": "epoch-$packId",
          "hex_denominator_version": 1,
          "bbox": {
            "min_lon": $minLon,
            "min_lat": $minLat,
            "max_lon": $maxLon,
            "max_lat": $maxLat
          },
          "owned_l2_tile_ids": ["838950"],
          "artifacts": {
            "basemap_pmtiles": {
              "filename": "basemap.pmtiles",
              "bytes": ${basemap.size},
              "sha256": "${sha256Hex(basemap)}"
            },
            "routing_tar": {
              "filename": "routing.tar",
              "bytes": ${routing.size},
              "sha256": "${sha256Hex(routing)}"
            },
            "hex_index_bin_zst": {
              "filename": "hex_index.bin.zst",
              "bytes": ${hexIndex.size},
              "sha256": "${sha256Hex(hexIndex)}",
              "hex_count": $hexCount
            }
          }
        }
    """.trimIndent().toByteArray(Charsets.UTF_8)
}
