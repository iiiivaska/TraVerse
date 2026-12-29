package com.traverse.app.ui

import com.traverse.adapters.nativebridge.NativeFogPrepBridge
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.adapters.nativebridge.NativeRoutingBridge
import com.traverse.app.di.AndroidLocalPreferences
import com.traverse.app.di.AndroidRegionPackDownloadAdapter
import com.traverse.app.di.RegionPackManifestParser
import com.traverse.app.di.RegionPackDownloadUiState
import com.traverse.domain.quest.RegionBBox
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.di.TraVerseNativeBridges
import com.traverse.app.di.TraVerseStoragePaths
import com.traverse.app.ui.components.LiveMapHost
import com.traverse.app.ui.components.MapCameraCommand
import com.traverse.app.ui.components.MapCameraCycleStage
import com.traverse.app.ui.components.buildLiveSessionTrackFeatureCollection
import com.traverse.app.ui.components.offlineStyle
import com.traverse.app.ui.components.offlineWorldStyle
import com.traverse.app.ui.io.AndroidTimeLapseMp4Exporter
import com.traverse.app.ui.flows.RideSilhouetteBuilder
import com.traverse.app.ui.flows.deduplicateGazetteerResults
import com.traverse.app.ui.io.AndroidLocationSignalSample
import com.traverse.app.ui.io.AndroidRideNotificationUpdateController
import com.traverse.app.ui.io.AndroidWalCrashRecovery
import com.traverse.app.ui.io.RideVoiceAnnouncing
import com.traverse.app.ui.io.TraVerseRideRecordingService
import com.traverse.app.ui.model.ThenManeuverIconKind
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvVisualPreset
import com.traverse.domain.navigation.MapCameraTrackingMode
import com.traverse.domain.search.GazetteerEntry
import com.traverse.domain.search.GazetteerKind
import com.traverse.domain.search.GazetteerSearchResult
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.Route
import com.traverse.domain.model.RouteManeuver
import com.traverse.domain.model.Territory
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.RideVoiceUtterance
import com.traverse.domain.navigation.RouteManeuverType
import com.traverse.domain.navigation.UpcomingManeuver
import com.traverse.domain.navigation.VoiceLocale
import com.traverse.domain.ports.Clock
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetrics
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.presentation.atlas.AtlasMapUiState
import com.traverse.presentation.ride.ActiveRideHudEffect
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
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
        assertEquals(ThenManeuverIconKind.TURN_LEFT, projected.thenManeuverIcon)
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

    @Test
    fun activeRideHudEffectsFansOutVoiceCueRouteRecalculatedAndRideFinalizedWithoutChannelCompetition() {
        val tempRoot = Files.createTempDirectory("traverse-v21-effects-fanout").toFile()
        try {
            val paths = TraVerseStoragePaths(
                mainDbFile = File(tempRoot, "main/main.sqlite"),
                healthKitDbFile = File(tempRoot, "hk/hk.sqlite"),
                cacheDbFile = File(tempRoot, "cache/unlocked_hexes.sqlite"),
                walDirectory = File(tempRoot, "wal").apply { mkdirs() },
            )
            val mainDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { MainDatabase.Schema.create(it) }
            val hkDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { HealthKitDatabase.Schema.create(it) }
            val cacheDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UnlockedHexCacheDatabase.Schema.create(it) }
            val storageHandle = TraVerseAppGraph.openStorageHandle(paths, mainDriver, hkDriver, cacheDriver)
            val jni = com.traverse.adapters.nativebridge.JvmJniNativeBridge.loadFromAbsolutePath(
                checkNotNull(System.getProperty("traverse.jni.lib.path")),
            )
            val spokenUtterances = CopyOnWriteArrayList<RideVoiceUtterance>()
            val recordingAnnouncer = object : RideVoiceAnnouncing {
                override fun speak(utterance: RideVoiceUtterance, locale: VoiceLocale) {
                    spokenUtterances.add(utterance)
                }
                override fun stopAndAbandonFocus() = Unit
                override fun shutdown() = Unit
            }
            val rerouteCoords = listOf(
                GeoCoordinate(55.7350, 37.6100),
                GeoCoordinate(55.7365, 37.6060),
                GeoCoordinate(55.7380, 37.6010),
            )
            val reroutePoly = QuestRouteMetricsCalculator.encodePolyline(rerouteCoords)
            val rerouteBridge = object : NativeRoutingBridge {
                override fun abiVersion(): Int = com.traverse.adapters.nativebridge.NativeLoaderConfig.EXPECTED_ROUTE_ABI_VERSION
                override fun openActor(tilesTarPath: String): Long = 1L
                override fun closeActor(actorHandle: Long) = Unit
                override fun workerStackSize(actorHandle: Long): Long = 16L * 1024L * 1024L
                override fun route(
                    actorHandle: Long,
                    waypoints: List<GeoCoordinate>,
                    searchCutoffMeters: Double,
                    stepsFactor: Double,
                ): com.traverse.adapters.nativebridge.NativeRouteResponse =
                    com.traverse.adapters.nativebridge.NativeRouteResponse(
                        status = com.traverse.adapters.nativebridge.TvRouteStatus.OK,
                        polyline6 = reroutePoly,
                        distanceMeters = 900.0,
                        durationSeconds = 120.0,
                    )

                override fun routeV3(
                    actorHandle: Long,
                    waypoints: List<GeoCoordinate>,
                    options: com.traverse.adapters.nativebridge.NativeRouteOptionsV3,
                ): com.traverse.adapters.nativebridge.NativeRouteResponse =
                    com.traverse.adapters.nativebridge.NativeRouteResponse(
                        status = com.traverse.adapters.nativebridge.TvRouteStatus.OK,
                        polyline6 = reroutePoly,
                        distanceMeters = 900.0,
                        durationSeconds = 120.0,
                    )
            }
            val prefs = AndroidLocalPreferences.inMemory().apply {
                isHudVoiceEnabled = true
            }
            val nowBaseMs = 1_770_000_000_000L
            var fakeNowMs = nowBaseMs
            val graph = TraVerseAppGraph.create(
                riderId = UuidV7.generate(nowBaseMs),
                storageHandle = storageHandle,
                nativeBridges = TraVerseNativeBridges(
                    recording = jni.recording,
                    routing = rerouteBridge,
                    fogPrep = NoOpFogPrepBridge,
                ),
                localPreferences = prefs,
                clock = Clock { fakeNowMs },
                voiceAnnouncer = recordingAnnouncer,
            )
            try {
                runBlocking {
                    assertTrue(
                        graph.routingAdapter.open(File(tempRoot, "routing.tar").apply { writeBytes(byteArrayOf(1)) }.absolutePath),
                    )
                    val uiObservedEffects = CopyOnWriteArrayList<ActiveRideHudEffect>()
                    val uiCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                        graph.activeRideHudEffects.collect { effect ->
                            uiObservedEffects.add(effect)
                        }
                    }
                    try {
                        val routePts = listOf(
                            GeoCoordinate(55.7313, 37.6001),
                            GeoCoordinate(55.7332, 37.6030),
                            GeoCoordinate(55.7341, 37.6038),
                            GeoCoordinate(55.7380, 37.6010),
                        )
                        val navRoute = Route(
                            id = UuidV7.generate(nowBaseMs),
                            name = "Набережная",
                            encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(routePts),
                            distanceMeters = 1_200.0,
                            createdAtMs = nowBaseMs,
                            maneuvers = listOf(
                                RouteManeuver(
                                    type = OdinManeuverType.RIGHT,
                                    beginShapeIndex = 1,
                                    endShapeIndex = 2,
                                    lengthMeters = 112.0,
                                    timeSeconds = 18.0,
                                    streetName = "ул. Остоженка",
                                    coordinate = GeoCoordinate(55.7332, 37.6030),
                                ),
                                RouteManeuver(
                                    type = OdinManeuverType.DESTINATION,
                                    beginShapeIndex = 3,
                                    endShapeIndex = 3,
                                    lengthMeters = 0.0,
                                    timeSeconds = 0.0,
                                    coordinate = GeoCoordinate(55.7380, 37.6010),
                                ),
                            ),
                        )
                        graph.activeRideHudViewModel.onIntent(
                            ActiveRideHudIntent.StartRide(
                                riderId = graph.riderId,
                                title = "Тест эффектов",
                                navigationRoute = navRoute,
                                navigationWaypoints = listOf(routePts.first(), routePts.last()),
                            ),
                        )
                        withTimeout(3_000L) {
                            while (uiObservedEffects.none { it is ActiveRideHudEffect.RideStarted }) delay(10L)
                        }
                        // 1. Approach maneuver (<= 35 m) -> VoiceCue handled directly by TraVerseAppGraph voiceGuidanceController without blocking UI channel!
                        fakeNowMs = nowBaseMs + 2_000L
                        graph.activeRideHudViewModel.onIntent(
                            ActiveRideHudIntent.RecordFix(
                                point = TrackPoint(
                                    latDeg = 55.7330,
                                    lonDeg = 37.6027,
                                    timestampMs = fakeNowMs,
                                    speedMps = 6.0,
                                    horizontalAccuracyMeters = 5.0,
                                ),
                                discoveredHexId = HexId(0x8a1f1d480000001L),
                            ),
                        )
                        withTimeout(3_000L) {
                            while (spokenUtterances.isEmpty()) {
                                delay(10L)
                            }
                        }
                        val utterancesAfterTurnCue = spokenUtterances.size
                        // 2. Sustain realistic cycling speed (~5 m/s) heading strictly east off-route (> 50 m cross-track, > 20 m between fixes) -> RouteRecalculated + voice announcement handled in TraVerseAppGraph!
                        val offRoutePoints = listOf(
                            Triple(55.7330, 37.6042, 20_000L), // ~94 m east of route in 18 s (~5.2 m/s)
                            Triple(55.7330, 37.6046, 25_000L), // ~25 m east in 5 s (~5.0 m/s)
                            Triple(55.7330, 37.6050, 30_000L), // ~25 m east in 5 s (~5.0 m/s)
                            Triple(55.7330, 37.6054, 35_000L), // ~25 m east in 5 s (~5.0 m/s)
                            Triple(55.7330, 37.6058, 40_000L), // ~25 m east in 5 s (~5.0 m/s)
                        )
                        offRoutePoints.forEachIndexed { idx, (lat, lon, offsetMs) ->
                            fakeNowMs = nowBaseMs + offsetMs
                            graph.activeRideHudViewModel.onIntent(
                                ActiveRideHudIntent.RecordFix(
                                    point = TrackPoint(
                                        latDeg = lat,
                                        lonDeg = lon,
                                        timestampMs = fakeNowMs,
                                        speedMps = 5.0,
                                        horizontalAccuracyMeters = 5.0,
                                    ),
                                    discoveredHexId = HexId(0x8a1f1d480000002L + idx),
                                ),
                            )
                            delay(25L)
                        }
                        withTimeout(3_000L) {
                            while (graph.activeRideHudViewModel.uiState.value.rerouteCount < 1 ||
                                spokenUtterances.size <= utterancesAfterTurnCue
                            ) {
                                delay(10L)
                            }
                        }
                        // 3. Finish ride -> RideFinalized must NEVER be stolen by TraVerseAppGraph collector!
                        fakeNowMs = nowBaseMs + 45_000L
                        graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
                        withTimeout(3_000L) {
                            while (uiObservedEffects.none { it is ActiveRideHudEffect.RideFinalized }) {
                                val phase = graph.activeRideHudViewModel.uiState.value.phase
                                val err = graph.activeRideHudViewModel.uiState.value.errorMessage
                                if (err != null) error("FinishRide failed: phase=$phase err=$err effects=$uiObservedEffects")
                                delay(10L)
                            }
                        }

                        assertTrue(spokenUtterances.size > utterancesAfterTurnCue, "Voice announcer must receive both turn VoiceCue and RouteRecalculated cue")
                        assertTrue(uiObservedEffects.none { it is ActiveRideHudEffect.VoiceCue || it is ActiveRideHudEffect.RouteRecalculated })
                        assertTrue(uiObservedEffects.any { it is ActiveRideHudEffect.RideStarted })
                        assertTrue(uiObservedEffects.any { it is ActiveRideHudEffect.RideFinalized })
                    } finally {
                        uiCollector.cancel()
                    }
                }
            } finally {
                graph.close()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun bufferedHudLifecycleChannelDeletesWalImmediatelyAndDeliversRideFinalizedAndEmptyRideDiscardedAfterZeroSubscriberGap() {
        val tempRoot = Files.createTempDirectory("traverse-v21-buffered-lifecycle").toFile()
        try {
            val paths = TraVerseStoragePaths(
                mainDbFile = File(tempRoot, "main/main.sqlite"),
                healthKitDbFile = File(tempRoot, "hk/hk.sqlite"),
                cacheDbFile = File(tempRoot, "cache/unlocked_hexes.sqlite"),
                walDirectory = File(tempRoot, "wal").apply { mkdirs() },
            )
            val mainDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { MainDatabase.Schema.create(it) }
            val hkDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { HealthKitDatabase.Schema.create(it) }
            val cacheDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UnlockedHexCacheDatabase.Schema.create(it) }
            val storageHandle = TraVerseAppGraph.openStorageHandle(paths, mainDriver, hkDriver, cacheDriver)
            val jni = com.traverse.adapters.nativebridge.JvmJniNativeBridge.loadFromAbsolutePath(
                checkNotNull(System.getProperty("traverse.jni.lib.path")),
            )
            val nowBaseMs = 1_770_000_000_000L
            var fakeNowMs = nowBaseMs
            val graph = TraVerseAppGraph.create(
                riderId = UuidV7.generate(nowBaseMs),
                storageHandle = storageHandle,
                nativeBridges = TraVerseNativeBridges(
                    recording = jni.recording,
                    routing = NoOpRoutingBridge,
                    fogPrep = NoOpFogPrepBridge,
                ),
                localPreferences = AndroidLocalPreferences.inMemory(),
                clock = Clock { fakeNowMs },
            )
            try {
                runBlocking {
                    // Case 1: RideFinalized emitted with ZERO active UI collectors (simulating Activity recreation during finishRide()).
                    graph.activeRideHudViewModel.onIntent(
                        ActiveRideHudIntent.StartRide(
                            riderId = graph.riderId,
                            title = "Заезд без активного UI",
                        ),
                    )
                    withTimeout(3_000L) {
                        while (graph.activeRideHudViewModel.uiState.value.phase != RideRecordingPhase.RECORDING) {
                            delay(10L)
                        }
                    }
                    val finalizedRideId = assertNotNull(graph.activeRideHudViewModel.uiState.value.activeRideId)
                    val finalizedWal = AndroidWalCrashRecovery.walFileFor(paths.walDirectory, finalizedRideId)
                    assertTrue(finalizedWal.isFile, "WAL file must exist while recording")

                    val rideFixes = listOf(
                        Triple(55.7330, 37.6020, 2_000L),
                        Triple(55.7332, 37.6023, 7_000L),
                        Triple(55.7334, 37.6026, 12_000L),
                    )
                    rideFixes.forEachIndexed { idx, (lat, lon, offsetMs) ->
                        fakeNowMs = nowBaseMs + offsetMs
                        graph.activeRideHudViewModel.onIntent(
                            ActiveRideHudIntent.RecordFix(
                                point = TrackPoint(
                                    latDeg = lat,
                                    lonDeg = lon,
                                    timestampMs = fakeNowMs,
                                    speedMps = 5.0,
                                    horizontalAccuracyMeters = 5.0,
                                ),
                                discoveredHexId = HexId(0x8a1f1d480000010L + idx),
                            ),
                        )
                    }
                    withTimeout(3_000L) {
                        while (graph.activeRideHudViewModel.uiState.value.confirmedFixCount < rideFixes.size) {
                            delay(10L)
                        }
                    }

                    // Finalize while ZERO UI subscribers are attached to graph.activeRideHudEffects!
                    fakeNowMs = nowBaseMs + 20_000L
                    graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
                    withTimeout(3_000L) {
                        while (finalizedWal.exists()) {
                            delay(10L)
                        }
                    }
                    assertFalse(finalizedWal.exists(), "ADR-003 §2.3: WAL must be deleted immediately in TraVerseAppGraph even with 0 UI subscribers")

                    // Attach UI collector AFTER finishRide() completed -> must still receive buffered RideFinalized!
                    val reattachedEffects = CopyOnWriteArrayList<ActiveRideHudEffect>()
                    val collector1 = launch(start = CoroutineStart.UNDISPATCHED) {
                        graph.activeRideHudEffects.collect { reattachedEffects.add(it) }
                    }
                    try {
                        withTimeout(3_000L) {
                            while (reattachedEffects.none { it is ActiveRideHudEffect.RideFinalized && it.ride.id == finalizedRideId }) {
                                delay(10L)
                            }
                        }
                    } finally {
                        collector1.cancel()
                    }
                    assertTrue(reattachedEffects.any { it is ActiveRideHudEffect.RideFinalized && it.ride.id == finalizedRideId })

                    // Case 2: EmptyRideDiscarded emitted while ZERO UI subscribers are attached (collector1 was cancelled).
                    fakeNowMs = nowBaseMs + 30_000L
                    graph.activeRideHudViewModel.onIntent(
                        ActiveRideHudIntent.StartRide(
                            riderId = graph.riderId,
                            title = "Пустой заезд без UI",
                        ),
                    )
                    withTimeout(3_000L) {
                        while (graph.activeRideHudViewModel.uiState.value.phase != RideRecordingPhase.RECORDING) {
                            delay(10L)
                        }
                    }
                    val emptyRideId = assertNotNull(graph.activeRideHudViewModel.uiState.value.activeRideId)
                    val emptyWal = AndroidWalCrashRecovery.walFileFor(paths.walDirectory, emptyRideId)
                    assertTrue(emptyWal.isFile, "WAL file must exist for started empty ride")

                    fakeNowMs = nowBaseMs + 35_000L
                    graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
                    withTimeout(3_000L) {
                        while (emptyWal.exists()) {
                            delay(10L)
                        }
                    }
                    assertFalse(emptyWal.exists(), "ADR-003 §2.3: Empty ride WAL must be deleted immediately even with 0 UI subscribers")

                    val reattachedEffects2 = CopyOnWriteArrayList<ActiveRideHudEffect>()
                    val collector2 = launch(start = CoroutineStart.UNDISPATCHED) {
                        graph.activeRideHudEffects.collect { reattachedEffects2.add(it) }
                    }
                    try {
                        withTimeout(3_000L) {
                            while (reattachedEffects2.none { it is ActiveRideHudEffect.EmptyRideDiscarded && it.rideId == emptyRideId }) {
                                delay(10L)
                            }
                        }
                    } finally {
                        collector2.cancel()
                    }
                    assertTrue(reattachedEffects2.any { it is ActiveRideHudEffect.EmptyRideDiscarded && it.rideId == emptyRideId })
                }
            } finally {
                graph.close()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun rejectedBasemapCannotReturnThroughInstalledStateOrPreferences() = withMapHost { host ->
        val packDir = host.graph.regionPackDirectory.apply { mkdirs() }
        val installed = RegionPackDownloadUiState.Installed(packDir, null)
        val artifact = File(packDir, "basemap.pmtiles")
        val overview = File(packDir.parentFile, "overview.pmtiles")
        fun verifyOverviewOnly() {
            assertNull(host.resolveInstalledPackDir(installed))
            assertNull(host.resolveInstalledPackDir(RegionPackDownloadUiState.Idle))
            val snapshot = host.graph.worldTileRouterCoordinator.refreshFromDisk()
            assertTrue(snapshot.mountedPacks.isEmpty())
            val styles = listOf(
                offlineWorldStyle(overview, snapshot.generation, snapshot.bboxes, TvTheme.Alabaster, false),
                AndroidTimeLapseMp4Exporter.buildCleanBaseMapStyleJson(
                    overview, TvTheme.Alabaster, snapshot.generation, snapshot.bboxes,
                ),
            )
            for (style in styles) {
                assertTrue(style.contains(overview.absolutePath))
                assertFalse(style.contains("basemap.pmtiles"))
                assertFalse(style.contains("world.traverse.local"))
            }
        }
        artifact.createNewFile()
        verifyOverviewOnly()
        artifact.delete()
        val outside = File(host.graph.regionPacksRoot.parentFile, "outside").apply { writeText("fixture") }
        Files.createSymbolicLink(artifact.toPath(), outside.toPath())
        verifyOverviewOnly()
    }

    @Test
    fun newCameraRequestsReplaceOlderCommandsAcrossMapRecreation() = withMapHost { host ->
        val minsk = GeoCoordinate(53.9, 27.56)
        val moscow = RegionBBox(55.6, 55.9, 37.35, 37.85)
        host.requestFlyTo(minsk)
        val old = assertNotNull(host.pendingCameraCommand.value)
        host.requestFlyToBounds(moscow)
        host.acknowledgeCameraCommand(old)
        val bounds = host.pendingCameraCommand.value as MapCameraCommand.FitBounds
        assertEquals(moscow, bounds.bbox)
        host.acknowledgeCameraCommand(bounds)
        assertNull(host.pendingCameraCommand.value)

        host.requestFlyToBounds(moscow)
        host.requestFlyTo(minsk)
        val search = host.pendingCameraCommand.value as MapCameraCommand.FlyTo
        assertEquals(minsk, search.coordinate)
        host.requestRecenter()
        host.acknowledgeCameraCommand(search)
        val recenter = host.pendingCameraCommand.value as MapCameraCommand.Recenter
        host.requestRecenter()
        host.acknowledgeCameraCommand(recenter)
        assertTrue(host.pendingCameraCommand.value is MapCameraCommand.Recenter)
        host.requestFlyToBounds(moscow)
        assertTrue(host.pendingCameraCommand.value is MapCameraCommand.FitBounds)
    }

    private fun withMapHost(block: (LiveMapHost) -> Unit) {
        val tempRoot = Files.createTempDirectory("traverse-v21-flyto-freepan").toFile()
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
            val graph = TraVerseAppGraph.create(
                riderId = UuidV7.generate(1_770_000_000_000L),
                storageHandle = storageHandle,
                nativeBridges = TraVerseNativeBridges(
                    recording = NoOpRecordingBridge,
                    routing = NoOpRoutingBridge,
                    fogPrep = NoOpFogPrepBridge,
                ),
            )
            try {
                block(LiveMapHost(graph = graph, preview = false))
            } finally {
                graph.close()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun requestFlyToSwitchesToFreePanPreservingBearingAndIgnoresSubsequentLocationSignals() = withMapHost { host ->
        // 1. From FOLLOW_NORTH_UP -> requestFlyTo enters FREE_PAN and subsequent 1 Hz GPS fixes keep FREE_PAN.
        assertEquals(MapCameraTrackingMode.FOLLOW_NORTH_UP, host.cameraSnapshot.value.mode)
        val targetNorthUp = GeoCoordinate(55.7558, 37.6173)
        host.requestFlyTo(targetNorthUp, nowMs = 1_000L)
        assertEquals(MapCameraTrackingMode.FREE_PAN, host.cameraSnapshot.value.mode)
        assertEquals(targetNorthUp, (host.pendingCameraCommand.value as MapCameraCommand.FlyTo).coordinate)

        host.onLocationSignal(
            signal = AndroidLocationSignalSample(
                coordinate = GeoCoordinate(55.7310, 37.6010),
                horizontalAccuracyMeters = 5.0,
                speedMps = 4.5,
                bearingDeg = 90.0,
                timestampMs = 2_000L,
            ),
        )
        assertEquals(MapCameraTrackingMode.FREE_PAN, host.cameraSnapshot.value.mode)

        // 2. From FOLLOW_HEADING_UP -> requestFlyTo enters FREE_PAN preserving non-zero cameraBearingDeg, and subsequent GPS fixes keep FREE_PAN + bearing.
        host.cycleTrackingMode(nowMs = 3_000L)
        assertEquals(MapCameraTrackingMode.FOLLOW_HEADING_UP, host.cameraSnapshot.value.mode)
        host.onLocationSignal(
            signal = AndroidLocationSignalSample(
                coordinate = GeoCoordinate(55.7320, 37.6020),
                horizontalAccuracyMeters = 5.0,
                speedMps = 6.0,
                bearingDeg = 135.0,
                timestampMs = 4_000L,
            ),
        )
        val bearingBeforeFlyTo = host.cameraSnapshot.value.cameraBearingDeg
        assertTrue(bearingBeforeFlyTo != 0.0, "Expected non-zero heading bearing in FOLLOW_HEADING_UP")

        val targetHeadingUp = GeoCoordinate(55.7290, 37.6010)
        host.requestFlyTo(targetHeadingUp, nowMs = 5_000L)
        assertEquals(MapCameraTrackingMode.FREE_PAN, host.cameraSnapshot.value.mode)
        assertEquals(bearingBeforeFlyTo, host.cameraSnapshot.value.cameraBearingDeg)
        assertEquals(targetHeadingUp, (host.pendingCameraCommand.value as MapCameraCommand.FlyTo).coordinate)

        host.onLocationSignal(
            signal = AndroidLocationSignalSample(
                coordinate = GeoCoordinate(55.7330, 37.6030),
                horizontalAccuracyMeters = 5.0,
                speedMps = 6.0,
                bearingDeg = 220.0,
                timestampMs = 6_000L,
            ),
        )
        assertEquals(MapCameraTrackingMode.FREE_PAN, host.cameraSnapshot.value.mode)
        assertEquals(bearingBeforeFlyTo, host.cameraSnapshot.value.cameraBearingDeg)
    }

    @Test
    fun resolveThenManeuverIconKindMapsAllManeuverTypesAccurately() {
        fun sample(
            type: RouteManeuverType,
            odinType: OdinManeuverType? = null,
            roundaboutExit: Int = 0,
        ) = UpcomingManeuver(
            id = 1,
            type = type,
            odinType = odinType,
            alongRouteMeters = 200.0,
            distanceMeters = 110.0,
            roundaboutExitCount = roundaboutExit,
        )

        assertEquals(ThenManeuverIconKind.TURN_LEFT, TraVerseUiProjector.resolveThenManeuverIconKind(sample(RouteManeuverType.TURN_LEFT)))
        assertEquals(ThenManeuverIconKind.TURN_LEFT, TraVerseUiProjector.resolveThenManeuverIconKind(sample(RouteManeuverType.KEEP_LEFT)))
        assertEquals(ThenManeuverIconKind.TURN_RIGHT, TraVerseUiProjector.resolveThenManeuverIconKind(sample(RouteManeuverType.TURN_RIGHT)))
        assertEquals(ThenManeuverIconKind.TURN_RIGHT, TraVerseUiProjector.resolveThenManeuverIconKind(sample(RouteManeuverType.KEEP_RIGHT)))
        assertEquals(ThenManeuverIconKind.U_TURN, TraVerseUiProjector.resolveThenManeuverIconKind(sample(RouteManeuverType.U_TURN)))
        assertEquals(
            ThenManeuverIconKind.ROUNDABOUT,
            TraVerseUiProjector.resolveThenManeuverIconKind(sample(RouteManeuverType.TURN_RIGHT, OdinManeuverType.ROUNDABOUT_ENTER, roundaboutExit = 2)),
        )
        assertEquals(
            ThenManeuverIconKind.ROUNDABOUT,
            TraVerseUiProjector.resolveThenManeuverIconKind(sample(RouteManeuverType.ARRIVE_GOAL, OdinManeuverType.ROUNDABOUT_ENTER)),
        )
        assertEquals(ThenManeuverIconKind.STRAIGHT, TraVerseUiProjector.resolveThenManeuverIconKind(sample(RouteManeuverType.ARRIVE_GOAL)))
    }

    @Test
    fun rideSilhouetteExcludesQuarantinedMotorizedSegmentsWithFallback() {
        val cleanBikeSegment = TrackSegment(
            index = 0,
            points = listOf(
                TrackPoint(53.900, 27.550, 1000L),
                TrackPoint(53.910, 27.560, 2000L),
            ),
            suspectedMotorized = false,
        )
        val distantCarSegment = TrackSegment(
            index = 1,
            points = listOf(
                TrackPoint(55.750, 37.610, 3000L),
                TrackPoint(55.800, 37.700, 4000L),
            ),
            suspectedMotorized = true,
        )
        val filtered = RideSilhouetteBuilder.buildNormalizedSilhouette(listOf(cleanBikeSegment, distantCarSegment))
        assertEquals(1, filtered.size)
        val xs = filtered.first().map { it.first }
        // Clean segment should span full normalized width (not collapsed to a dot by distant motorized segment)
        assertTrue((xs.max() - xs.min()) > 0.5f)

        // When all segments are quarantined, fallback renders them instead of empty silhouette
        val fallback = RideSilhouetteBuilder.buildNormalizedSilhouette(listOf(distantCarSegment))
        assertEquals(1, fallback.size)
    }

    @Test
    fun deduplicateGazetteerResultsKeepsClosestPerNormalizedNameAndKind() {
        fun item(name: String, kind: GazetteerKind, dist: Double) = GazetteerSearchResult(
            entry = GazetteerEntry(
                kind = kind,
                coordinate = GeoCoordinate(55.75, 37.61),
                nameRu = name,
            ),
            score = 1.0,
            distanceFromCameraMeters = dist,
            isExplored = false,
        )

        val deduped = deduplicateGazetteerResults(
            listOf(
                item("Парковое кольцо Москвы", GazetteerKind.PARK, 4_200.0),
                item("парковое  кольцо москвы", GazetteerKind.PARK, 1_100.0),
                item("Парковая улица", GazetteerKind.STREET, 2_500.0),
                item("Парковая улица", GazetteerKind.STREET, 900.0),
                item("Берёзовая аллея", GazetteerKind.STREET, 1_500.0),
                item("Березовая аллея", GazetteerKind.STREET, 800.0),
                item("Парковая улица", GazetteerKind.PARK, 3_000.0),
            ),
        )
        assertEquals(4, deduped.size)
        assertEquals(1_100.0, deduped[0].distanceFromCameraMeters)
        assertEquals(900.0, deduped[1].distanceFromCameraMeters)
        assertEquals(800.0, deduped[2].distanceFromCameraMeters)
        assertEquals(GazetteerKind.PARK, deduped[3].entry.kind)
    }

    @Test
    fun exactRouteBuilderUsesFallbackHexCountAndOmitsZeroHexSuffixAndFormatsRussianLabels() {
        val riderId = UuidV7.generate(1_770_000_000_000L)
        val sampleRoute = Route(
            id = UuidV7.generate(1_770_000_000_000L),
            name = "Минск круг",
            encodedPolyline = "_{~fI_~}dD??",
            distanceMeters = 3_400.0,
            createdAtMs = 1_770_000_000_000L,
        )
        val zeroHexState = AtlasMapUiState(
            territory = Territory(riderId = riderId, unlockedHexes = emptySet()),
            plannedRoute = sampleRoute,
            plannedRouteMetrics = null,
            predictedNewHexIds = emptySet(),
        )
        val noZeroSuffix = TraVerseUiProjector.projectExactRouteBuilder(state = zeroHexState)
        assertEquals("Свежий круг в туман · 3,4 км", noZeroSuffix.peekPreviewLineRu)
        assertFalse(noZeroSuffix.peekPreviewLineRu.contains("+0"))
        assertFalse(noZeroSuffix.topSummaryLineRu.contains("+0"))

        val fallbackMetrics = QuestRouteMetrics(
            distanceMeters = 3_400.0,
            distanceKm = 3.4,
            estimatedMinutes = 12,
            newHexCount = 21,
            totalRouteHexCount = 21,
            elevationGainMeters = 45.0,
            maxGradePercent = 3.2,
            peakElevationMeters = 189.0,
            elevationProfileMeters = listOf(160.0, 189.0),
            hasDemData = true,
            profile = BikeValhallaProfile.LIGHT_GRAVEL,
            questTitle = "Минск круг",
            questSubtitle = "",
        )
        val withFallback = TraVerseUiProjector.projectExactRouteBuilder(
            state = zeroHexState,
            fallbackMetrics = fallbackMetrics,
        )
        assertEquals("Свежий круг в туман · 3,4 км · +21 новый гекс", withFallback.peekPreviewLineRu)
        assertEquals("Пик 189 м", TraVerseUiProjector.projectQuest(fallbackMetrics).reliefPeakCleanLabel)

        val rideId = UuidV7.generate(1_770_000_000_000L)
        val postRide = TraVerseUiProjector.projectPostRide(
            state = PostRideSummaryUiState(
                summaryModel = PostRideSummaryModel(
                    rideId = rideId,
                    defaultTitle = "Вечерний круг",
                    newHexesCount = 24,
                    cityPercentBefore = 18.9,
                    cityPercentAfter = 19.2,
                    largestClusterDelta = 12,
                    distanceMeters = 28_400.0,
                    activeDurationMs = 52L * 60_000L,
                    averageSpeedKmh = 21.8,
                    elevationGainMeters = 194.0,
                    hasQuarantinedSegments = false,
                    isSocialShareEligible = true,
                ),
                activePrivacyZoneCount = 1,
            ),
            fallbackOverridden = false,
        )
        assertEquals("+24 гекса · 28,4 км", postRide.shareHeroText)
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
