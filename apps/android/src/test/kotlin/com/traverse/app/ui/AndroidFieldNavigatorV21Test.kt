package com.traverse.app.ui

import com.traverse.adapters.nativebridge.NativeFogPrepBridge
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.adapters.nativebridge.NativeRoutingBridge
import com.traverse.app.di.AndroidLocalPreferences
import com.traverse.app.di.AndroidRegionPackDownloadAdapter
import com.traverse.app.di.RegionPackManifestParser
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.di.TraVerseNativeBridges
import com.traverse.app.di.TraVerseStoragePaths
import com.traverse.app.ui.components.LiveMapHost
import com.traverse.app.ui.components.MapCameraCycleStage
import com.traverse.app.ui.components.buildLiveSessionTrackFeatureCollection
import com.traverse.app.ui.components.offlineStyle
import com.traverse.app.ui.flows.RideSilhouetteBuilder
import com.traverse.app.ui.io.AndroidRideNotificationUpdateController
import com.traverse.app.ui.io.TraVerseRideRecordingService
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvVisualPreset
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.Route
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.RouteManeuverType
import com.traverse.domain.navigation.UpcomingManeuver
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.presentation.summary.PostRideSummaryModel
import com.traverse.presentation.summary.PostRideSummaryUiState
import com.traverse.storage.db.cache.UnlockedHexCacheDatabase
import com.traverse.storage.db.hk.HealthKitDatabase
import com.traverse.storage.db.main.MainDatabase
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidFieldNavigatorV21Test {

    @Test
    fun offlineStyleDeclaresIsolatedScrubCursorAndSolidLiveSessionTrack() {
        val fakeTiles = File("/tmp/minsk_basemap.pmtiles")
        for (preset in TvVisualPreset.entries) {
            val theme = TvTheme.resolve(preset)
            val styleJson = offlineStyle(
                overviewTiles = File("/tmp/world.pmtiles"),
                regionalTiles = fakeTiles,
                regionalPackBBox = RegionPackManifestParser.fallbackBBoxFor("by-hm-minsk"),
                theme = theme,
                relief = false,
            )
            val root = Json.parseToJsonElement(styleJson).jsonObject
            val sources = root["sources"]!!.jsonObject
            val layers = root["layers"]!!.jsonArray.map { it.jsonObject }
            val byId = layers.associateBy { it["id"]!!.jsonPrimitive.content }

            assertNotNull(sources[LiveMapHost.SOURCE_ELEVATION_SCRUB_CURSOR_ID])
            assertNotNull(sources[LiveMapHost.SOURCE_LIVE_SESSION_TRACK_ID])

            val scrubLayer = assertNotNull(byId["elevation-scrub-marker"])
            assertEquals(
                LiveMapHost.SOURCE_ELEVATION_SCRUB_CURSOR_ID,
                scrubLayer["source"]!!.jsonPrimitive.content,
            )

            val liveCasing = assertNotNull(byId[LiveMapHost.LAYER_LIVE_SESSION_TRACK_CASING_ID])
            val liveTrack = assertNotNull(byId[LiveMapHost.LAYER_LIVE_SESSION_TRACK_ID])
            // Anti-Slop Law #7: zero line-dasharray on live track layers.
            assertNull(liveCasing["paint"]!!.jsonObject["line-dasharray"])
            assertNull(liveTrack["paint"]!!.jsonObject["line-dasharray"])
        }
    }

    @Test
    fun liveSessionTrackGeoJsonBuildsCleanLineString() {
        val emptyFc = buildLiveSessionTrackFeatureCollection(listOf(GeoCoordinate(53.9, 27.55)))
        assertTrue(emptyFc.features().orEmpty().isEmpty())

        val fc = buildLiveSessionTrackFeatureCollection(
            listOf(
                GeoCoordinate(53.9006, 27.5590),
                GeoCoordinate(53.9050, 27.5650),
                GeoCoordinate(53.9090, 27.5710),
            ),
        )
        assertEquals(1, fc.features().orEmpty().size)
    }

    @Test
    fun fgsScreenOffRoutingLeaseAndAutoPauseGpsSurvivalPolicies() {
        val sampleRoute = Route(
            id = UuidV7.generate(1_770_000_000_000L),
            name = "Минск круг",
            encodedPolyline = "_{~fI_~}dD??",
            distanceMeters = 12_500.0,
            createdAtMs = 1_770_000_000_000L,
        )

        val activeGuided = ActiveRideHudUiState(
            phase = RideRecordingPhase.RECORDING,
            activeRoute = sampleRoute,
            isAutoPaused = false,
            gpsListeningRequired = true,
        )
        assertTrue(TraVerseRideRecordingService.shouldHoldScreenOffRoutingLease(activeGuided))
        assertTrue(TraVerseRideRecordingService.shouldKeepGpsListening(activeGuided))

        // AUTO_PAUSED keeps GPS listening active AND keeps Valhalla lease alive while screen is off.
        val autoPausedGuided = activeGuided.copy(isAutoPaused = true, gpsListeningRequired = true)
        assertTrue(TraVerseRideRecordingService.shouldHoldScreenOffRoutingLease(autoPausedGuided))
        assertTrue(TraVerseRideRecordingService.shouldKeepGpsListening(autoPausedGuided))

        // Manual PAUSED stops GPS immediately and releases Valhalla routing lease.
        val manualPaused = activeGuided.copy(
            phase = RideRecordingPhase.PAUSED,
            isAutoPaused = false,
            gpsListeningRequired = false,
        )
        assertFalse(TraVerseRideRecordingService.shouldHoldScreenOffRoutingLease(manualPaused))
        assertFalse(TraVerseRideRecordingService.shouldKeepGpsListening(manualPaused))

        // Free ride without active route does not hold Valhalla routing lease.
        val freeRide = activeGuided.copy(activeRoute = null)
        assertFalse(TraVerseRideRecordingService.shouldHoldScreenOffRoutingLease(freeRide))
        assertTrue(TraVerseRideRecordingService.shouldKeepGpsListening(freeRide))
    }

    @Test
    fun lockScreenNotificationIsStrictlyStreetNameFreeAndSupportsAutoPause() {
        val controller = AndroidRideNotificationUpdateController()
        val odinManeuver = UpcomingManeuver(
            id = 1,
            type = RouteManeuverType.TURN_RIGHT,
            odinType = OdinManeuverType.RIGHT,
            alongRouteMeters = 350.0,
            distanceMeters = 250.0,
            streetName = "ул. Остоженка",
            verbalInstruction = "Поверните направо на улицу Остоженка",
        )
        val hudState = ActiveRideHudUiState(
            phase = RideRecordingPhase.RECORDING,
            startedAtMs = 1_770_000_000_000L,
            elapsedActiveMs = 120_000L,
            distanceMeters = 3_400.0,
            currentSpeedMps = 6.2,
            newHexCount = 9,
            nextManeuver = odinManeuver,
            nextManeuverStreetName = "ул. Остоженка",
            lockScreenSafeManeuverText = odinManeuver.lockScreenSafeLabel(),
        )
        val model = assertNotNull(
            controller.evaluateUpdate(
                hudState = hudState,
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = 1_770_000_120_000L,
                nowMonoMs = 120_000L,
                force = true,
            ),
        )
        assertTrue(model.title.contains("250 м"))
        assertTrue(model.title.contains("Направо"))
        // INVARIANT: ADR-003/ADR-006 — ZERO street names on Lock Screen notification!
        assertFalse(model.title.contains("Остоженка"))
        assertFalse(model.collapsedText.contains("Остоженка"))
        assertFalse(model.expandedText.contains("Остоженка"))
        assertTrue(model.usesChronometer)

        val autoPausedModel = assertNotNull(
            controller.evaluateUpdate(
                hudState = hudState.copy(isAutoPaused = true, currentSpeedMps = 0.0),
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = 1_770_000_125_000L,
                nowMonoMs = 125_000L,
                force = false,
            ),
        )
        assertTrue(autoPausedModel.title.startsWith("Автопауза"))
        assertFalse(autoPausedModel.usesChronometer)
        assertTrue(autoPausedModel.expandedText.contains("Автопауза"))
    }

    @Test
    fun rideHudProjectionFormatsOdinStreetNameRoundaboutThenPillAndRerouting() {
        val mainManeuver = UpcomingManeuver(
            id = 2,
            type = RouteManeuverType.TURN_RIGHT,
            odinType = OdinManeuverType.ROUNDABOUT_ENTER,
            alongRouteMeters = 600.0,
            distanceMeters = 180.0,
            streetName = "Садовое кольцо",
            roundaboutExitCount = 2,
        )
        val thenManeuver = UpcomingManeuver(
            id = 3,
            type = RouteManeuverType.TURN_LEFT,
            odinType = OdinManeuverType.LEFT,
            alongRouteMeters = 710.0,
            distanceMeters = 110.0,
            streetName = "Пречистенка",
        )
        val state = ActiveRideHudUiState(
            phase = RideRecordingPhase.RECORDING,
            startedAtMs = 1_770_000_000_000L,
            elapsedActiveMs = 600_000L,
            distanceMeters = 4_200.0,
            currentSpeedMps = 6.5,
            confirmedFixCount = 120,
            newHexCount = 14,
            nextManeuver = mainManeuver,
            nextManeuverStreetName = "Садовое кольцо",
            nextManeuverRoundaboutExit = 2,
            thenManeuver = thenManeuver,
            averageSpeedKmh = 25.2,
            elevationGainMeters = 148.0,
        )
        val projected = TraVerseUiProjector.projectRideHud(state = state)
        assertEquals("Через 180 м", projected.hudManeuverCleanDistanceText)
        assertEquals("На кольце 2-й съезд · Садовое кольцо", projected.hudManeuverCleanInstructionText)
        assertEquals("Затем налево · 110 м", projected.thenManeuverText)
        assertEquals("25,2 км/ч", projected.averageSpeedKmhText)
        assertEquals("+148 м", projected.elevationGainMetersText)

        val rerouting = TraVerseUiProjector.projectRideHud(state = state.copy(isRerouting = true))
        assertTrue(rerouting.isRerouting)
        assertEquals("Перестраиваю маршрут…", rerouting.hudManeuverCleanDistanceText)
    }

    @Test
    fun minskCatalogEntryAndFallbackBBoxFixB1B2() {
        assertEquals("Минск", RegionPackManifestParser.defaultDisplayNameFor("by-hm-minsk"))
        val minskEntry = AndroidRegionPackDownloadAdapter.FALLBACK_CATALOG_DESCRIPTORS
            .firstOrNull { it.packId == "by-hm-minsk" }
        assertNotNull(minskEntry)
        assertEquals("Минск", minskEntry.displayName)
        val bbox = assertNotNull(RegionPackManifestParser.fallbackBBoxFor("by-hm-minsk"))
        assertTrue(bbox.contains(GeoCoordinate(53.9006, 27.5590)))
        assertFalse(bbox.contains(GeoCoordinate(55.7558, 37.6173)))
    }

    @Test
    fun postRideCelebrationProjectionAndSilhouettesAndAutoPausePrefs() {
        val rideId = UuidV7.generate(1_770_000_000_000L)
        val model = PostRideSummaryModel(
            rideId = rideId,
            defaultTitle = "Вечерний заезд",
            newHexesCount = 24,
            cityPercentBefore = 18.9,
            cityPercentAfter = 19.2,
            largestClusterDelta = 12,
            distanceMeters = 18_400.0,
            activeDurationMs = 52L * 60_000L,
            averageSpeedKmh = 21.2,
            elevationGainMeters = 194.0,
            overdueMaintenanceAlert = "Пора обслужить: Цепь",
            hasQuarantinedSegments = false,
            isSocialShareEligible = true,
        )
        val projected = TraVerseUiProjector.projectPostRide(
            state = PostRideSummaryUiState(summaryModel = model, activePrivacyZoneCount = 1),
            fallbackOverridden = false,
            regionName = "Москва",
            selectedBikeLabel = "Canyon Grizl CF 7",
        )
        assertFalse(projected.hasQuarantinedTail)
        assertEquals("Москва 18,9% → 19,2%", projected.cityDeltaText)
        assertEquals("Пора обслужить: Цепь", projected.overdueMaintenanceAlert)
        assertEquals("52 мин", projected.activeDurationText)
        assertEquals("21,2 км/ч", projected.averageSpeedKmhText)
        assertEquals("+194 м", projected.elevationGainMetersText)
        assertTrue(projected.privacySummaryText.contains("traverse.bike"))

        // Real track silhouettes differ by actual GPS geometry
        val lShape = listOf(
            TrackSegment(
                index = 0,
                points = listOf(
                    TrackPoint(53.90, 27.55, 1000L),
                    TrackPoint(53.91, 27.55, 2000L),
                    TrackPoint(53.91, 27.57, 3000L),
                ),
            ),
        )
        val diag = listOf(
            TrackSegment(
                index = 0,
                points = listOf(
                    TrackPoint(53.90, 27.55, 1000L),
                    TrackPoint(53.92, 27.58, 2000L),
                ),
            ),
        )
        val silL = RideSilhouetteBuilder.buildNormalizedSilhouette(lShape)
        val silDiag = RideSilhouetteBuilder.buildNormalizedSilhouette(diag)
        assertEquals(1, silL.size)
        assertEquals(3, silL.first().size)
        assertEquals(2, silDiag.first().size)
        assertNotEquals(silL, silDiag)

        // Auto-Pause preference persistence
        val prefs = AndroidLocalPreferences.inMemory()
        assertTrue(prefs.isAutoPauseEnabled)
        prefs.isAutoPauseEnabled = false
        assertFalse(prefs.isAutoPauseEnabled)
    }

    @Test
    fun hexCenterCachePreventsRedundantJniLookupsAcrossTenThousandUpdatesAndCameraCyclesThreeStates() {
        val tempRoot = Files.createTempDirectory("traverse-v21-cache-test").toFile()
        try {
            val paths = TraVerseStoragePaths(
                mainDbFile = File(tempRoot, "main/main.sqlite"),
                healthKitDbFile = File(tempRoot, "hk/hk.sqlite"),
                cacheDbFile = File(tempRoot, "cache/unlocked_hexes.sqlite"),
                walDirectory = File(tempRoot, "wal"),
            )
            val mainDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { MainDatabase.Schema.create(it) }
            val hkDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { HealthKitDatabase.Schema.create(it) }
            val cacheDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UnlockedHexCacheDatabase.Schema.create(it) }
            val storageHandle = TraVerseAppGraph.openStorageHandle(paths, mainDriver, hkDriver, cacheDriver)
            val jniCalls = AtomicInteger(0)
            val graph = TraVerseAppGraph.create(
                riderId = UuidV7.generate(1_770_000_000_000L),
                storageHandle = storageHandle,
                nativeBridges = TraVerseNativeBridges(
                    recording = NoOpRecordingBridge,
                    routing = NoOpRoutingBridge,
                    fogPrep = NoOpFogPrepBridge,
                ),
                hexCenterResolver = { hex ->
                    jniCalls.incrementAndGet()
                    GeoCoordinate(53.90 + (hex.raw % 100) * 0.0001, 27.55 + (hex.raw % 100) * 0.0001)
                },
            )
            try {
                // 12,000 lookups across 1,000 unique H3 cells -> strictly 1,000 underlying JNI invocations!
                val uniqueIds = List(1_000) { idx -> HexId(0x8a1f1d480000000L + idx.toLong()) }
                repeat(12) {
                    for (id in uniqueIds) {
                        assertNotNull(graph.cachedHexCenter(id))
                    }
                }
                assertEquals(1_000, jniCalls.get())
                assertEquals(1_000, graph.hexCenterCacheSize())

                // 3-state camera cycle (B8): CENTER_2D -> COURSE_3D_50 (50°) -> OVERVIEW_2D (0°) -> CENTER_2D
                val host = LiveMapHost(graph = graph, preview = false)
                assertEquals(MapCameraCycleStage.CENTER_2D, host.cameraCycleStage.value)
                val snap3d = host.cycleTrackingMode()
                assertEquals(MapCameraCycleStage.COURSE_3D_50, host.cameraCycleStage.value)
                assertEquals(LiveMapHost.COURSE_3D_PITCH_DEG, snap3d.cameraPitchDeg)

                val snapOverview = host.cycleTrackingMode()
                assertEquals(MapCameraCycleStage.OVERVIEW_2D, host.cameraCycleStage.value)
                assertEquals(0.0, snapOverview.cameraPitchDeg)
                assertEquals(0.0, snapOverview.cameraBearingDeg)

                val snapCenter = host.cycleTrackingMode()
                assertEquals(MapCameraCycleStage.CENTER_2D, host.cameraCycleStage.value)
                assertEquals(0.0, snapCenter.cameraPitchDeg)
            } finally {
                graph.close()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun prefetchCatalogPreservesActivatedMinskPackInsteadOfRevertingToMoscow() {
        val tempRoot = Files.createTempDirectory("traverse-v21-minsk-switch-test").toFile()
        try {
            val paths = TraVerseStoragePaths(
                mainDbFile = File(tempRoot, "main/main.sqlite"),
                healthKitDbFile = File(tempRoot, "hk/hk.sqlite"),
                cacheDbFile = File(tempRoot, "cache/unlocked_hexes.sqlite"),
                walDirectory = File(tempRoot, "wal"),
            )
            val mainDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { MainDatabase.Schema.create(it) }
            val hkDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { HealthKitDatabase.Schema.create(it) }
            val cacheDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UnlockedHexCacheDatabase.Schema.create(it) }
            val storageHandle = TraVerseAppGraph.openStorageHandle(paths, mainDriver, hkDriver, cacheDriver)
            val prefs = AndroidLocalPreferences.inMemory().apply {
                activeRegionPackId = "ru-mow-moscow"
            }
            val packsRoot = File(tempRoot, "region_packs").apply { mkdirs() }
            for (packId in listOf("ru-mow-moscow", "by-hm-minsk")) {
                val dir = File(packsRoot, packId).apply { mkdirs() }
                File(dir, "basemap.pmtiles").writeBytes(byteArrayOf(1, 2, 3, 4))
                File(dir, "routing.tar").writeBytes(byteArrayOf(5, 6, 7, 8))
                File(dir, "hex_index.bin.zst").writeBytes(byteArrayOf(9, 10, 11, 12))
                File(dir, "manifest.json").writeText(
                    """{"pack_id":"$packId","pack_version":"v1","graph_epoch_id":"e1","hex_denominator_version":"1","bbox":{"min_lat":53.8,"min_lon":27.32,"max_lat":53.99,"max_lon":27.74}}""",
                )
            }
            val graph = TraVerseAppGraph.create(
                riderId = UuidV7.generate(1_770_000_000_000L),
                storageHandle = storageHandle,
                nativeBridges = TraVerseNativeBridges(
                    recording = NoOpRecordingBridge,
                    routing = NoOpRoutingBridge,
                    fogPrep = NoOpFogPrepBridge,
                ),
                localPreferences = prefs,
            )
            try {
                kotlinx.coroutines.runBlocking {
                    assertTrue(graph.regionPackInstallCoordinator.activateInstalledPack("by-hm-minsk"))
                    assertEquals("by-hm-minsk", prefs.activeRegionPackId)
                    graph.regionPackInstallCoordinator.prefetchCatalog().join()
                    val mounted = graph.regionPackInstallCoordinator.uiState.value as? com.traverse.app.di.RegionPackDownloadUiState.Installed
                    assertNotNull(mounted)
                    assertEquals("by-hm-minsk", mounted!!.packDir.name)
                    assertEquals("by-hm-minsk", prefs.activeRegionPackId)
                }
            } finally {
                graph.close()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private object NoOpRecordingBridge : NativeRecordingBridge {
        override fun abiVersion(): Int = 1
        override fun h3PinMajor(): Int = 4
        override fun latLngToCell(lat: Double, lon: Double, resolution: Int): Long = 0x8a1f1d480000000L
        override fun cellToLatLng(cell: Long): GeoCoordinate = GeoCoordinate(53.9, 27.55)
        override fun cellToParent(cell: Long, resolution: Int): Long = 0x871f1d480ffffffL
        override fun gridDiskK1(cell: Long): LongArray = longArrayOf(cell)
        override fun decompressZstd(src: ByteArray, maxOutputBytes: Int): ByteArray = ByteArray(0)
        override fun trackToCells(points: List<com.traverse.adapters.nativebridge.NativeGpsFix>, resolution: Int): LongArray = LongArray(0)
        override fun confirmedDescentToCells(points: List<com.traverse.adapters.nativebridge.NativeGpsFix>, resolution: Int): LongArray = LongArray(0)
        override fun parseImportTrackFd(fd: Int, format: com.traverse.adapters.nativebridge.NativeImportFormat): com.traverse.adapters.nativebridge.NativeParsedTrack =
            com.traverse.adapters.nativebridge.NativeParsedTrack(format, emptyList())
        override fun streamImportZipFd(fd: Int): com.traverse.adapters.nativebridge.NativeZipImportResult =
            com.traverse.adapters.nativebridge.NativeZipImportResult(emptyList())
        override fun openWal(path: String): Long = 1L
        override fun appendFix(walHandle: Long, fix: com.traverse.adapters.nativebridge.NativeGpsFix): com.traverse.adapters.nativebridge.TvRecStatus =
            com.traverse.adapters.nativebridge.TvRecStatus.OK
        override fun recoverWal(path: String, gapBreakMs: Long): com.traverse.adapters.nativebridge.NativeWalRecovery =
            com.traverse.adapters.nativebridge.NativeWalRecovery(com.traverse.adapters.nativebridge.TvRecStatus.OK)
        override fun closeWal(walHandle: Long): com.traverse.adapters.nativebridge.TvRecStatus =
            com.traverse.adapters.nativebridge.TvRecStatus.OK
        override fun clipCircles(
            points: List<com.traverse.adapters.nativebridge.NativeGpsFix>,
            circles: List<com.traverse.adapters.nativebridge.NativeClipCircle>,
            minTrimMeters: Double,
            maxTrimMeters: Double,
            seed: Long,
        ): com.traverse.adapters.nativebridge.NativeClipResult =
            com.traverse.adapters.nativebridge.NativeClipResult(com.traverse.adapters.nativebridge.TvRecStatus.OK)
    }

    private object NoOpRoutingBridge : NativeRoutingBridge {
        override fun abiVersion(): Int = 3
        override fun openActor(tilesTarPath: String): Long = 1L
        override fun closeActor(actorHandle: Long) = Unit
        override fun workerStackSize(actorHandle: Long): Long = 16L * 1024L * 1024L
        override fun route(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            searchCutoffMeters: Double,
            stepsFactor: Double,
        ): com.traverse.adapters.nativebridge.NativeRouteResponse =
            com.traverse.adapters.nativebridge.NativeRouteResponse(com.traverse.adapters.nativebridge.TvRouteStatus.OK)
    }

    private object NoOpFogPrepBridge : NativeFogPrepBridge {
        override fun abiVersion(): Int = 1
        override fun h3PinMajor(): Int = 4
        override fun create(): Long = 1L
        override fun destroy(handle: Long) = Unit
        override fun setExploredCells(handle: Long, cells: List<com.traverse.adapters.nativebridge.NativeFogCellInput>): com.traverse.adapters.nativebridge.TvFogStatus =
            com.traverse.adapters.nativebridge.TvFogStatus.OK
        override fun setCorridors(handle: Long, points: List<com.traverse.adapters.nativebridge.NativeFogCorridorPoint>): com.traverse.adapters.nativebridge.TvFogStatus =
            com.traverse.adapters.nativebridge.TvFogStatus.OK
        override fun submitViewport(handle: Long, viewport: com.traverse.adapters.nativebridge.NativeFogViewport): com.traverse.adapters.nativebridge.TvFogStatus =
            com.traverse.adapters.nativebridge.TvFogStatus.OK
        override fun acquireLatest(handle: Long): com.traverse.adapters.nativebridge.NativeFogGeometry =
            com.traverse.adapters.nativebridge.NativeFogGeometry(com.traverse.adapters.nativebridge.TvFogStatus.ERR_NO_BUFFER_READY)
        override fun waitLatest(handle: Long, minGenerationId: Long, timeoutMs: Int): com.traverse.adapters.nativebridge.NativeFogGeometry =
            com.traverse.adapters.nativebridge.NativeFogGeometry(com.traverse.adapters.nativebridge.TvFogStatus.ERR_NO_BUFFER_READY)
        override fun prepareSync(handle: Long, viewport: com.traverse.adapters.nativebridge.NativeFogViewport): com.traverse.adapters.nativebridge.NativeFogGeometry =
            com.traverse.adapters.nativebridge.NativeFogGeometry(com.traverse.adapters.nativebridge.TvFogStatus.OK)
        override fun releaseBuffer(handle: Long, slotIndex: Int) = Unit
    }
}
