package com.traverse.app.ui

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeBatchFogCellsResolved
import com.traverse.adapters.nativebridge.NativeClipCircle
import com.traverse.adapters.nativebridge.NativeClipResult
import com.traverse.adapters.nativebridge.NativeFogCellInput
import com.traverse.adapters.nativebridge.NativeFogCorridorPoint
import com.traverse.adapters.nativebridge.NativeFogGeometry
import com.traverse.adapters.nativebridge.NativeFogPrepBridge
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.adapters.nativebridge.NativeGpsFix
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.adapters.nativebridge.NativeRouteResponse
import com.traverse.adapters.nativebridge.NativeRoutingBridge
import com.traverse.adapters.nativebridge.NativeWalRecovery
import com.traverse.adapters.nativebridge.NativeFogUnionEngine
import com.traverse.adapters.nativebridge.NativeFogUnionQuery
import com.traverse.adapters.nativebridge.TvFogRingKind
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.adapters.nativebridge.TvFogUnionLod
import com.traverse.adapters.nativebridge.TvFogUnionStyle
import com.traverse.adapters.nativebridge.TvRecStatus
import com.traverse.adapters.nativebridge.TvRouteStatus
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.di.TraVerseNativeBridges
import com.traverse.app.di.TraVerseStorageHandle
import com.traverse.app.di.TraVerseStoragePaths
import com.traverse.app.ui.components.Cartography35Assets
import com.traverse.app.ui.components.FogViewportBounds
import com.traverse.app.ui.components.NativeSharpHexFogSession
import com.traverse.app.ui.flows.AtlasTimeLapseViewportPolicy
import com.traverse.app.ui.flows.SmartGarage22Formatter
import com.traverse.app.ui.io.AndroidTimeLapseMp4Exporter
import com.traverse.app.ui.io.TimeLapsePrivacyMaskGeometry
import com.traverse.app.ui.io.TimeLapseVideoHudFormatter
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.generated.TvTheme
import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.garage.MaintenanceHistoryEntry
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.RideSummary
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.ClipCircle
import com.traverse.domain.ports.Clock
import com.traverse.domain.timelapse.TimeLapseVideoExportPlanResult
import com.traverse.domain.timelapse.TimeLapseVideoExportPlanner
import com.traverse.domain.timelapse.TimeLapseVideoResolution
import com.traverse.domain.timelapse.WebMercatorCameraFrame
import com.traverse.domain.timelapse.WebMercatorFrameProjector
import com.traverse.presentation.garage.BikeGarageIntent
import com.traverse.presentation.summary.PostRideSummaryModel
import com.traverse.storage.JvmStorageFactory
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class TraVerseV22AndroidShellTest {

    @Test
    fun batchH3AndNativeSharpHexFogSessionRunZeroPerFrameJniWithSharp120DegHexes() = runTest {
        val libPath = assertNotNull(
            System.getProperty("traverse.jni.lib.path"),
            "traverse.jni.lib.path must be set by Gradle test task",
        )
        val jni = JvmJniNativeBridge.loadFromAbsolutePath(libPath)
        val batchCalls = AtomicInteger(0)
        val singleCenterCalls = AtomicInteger(0)
        val countingRecording = object : NativeRecordingBridge by jni.recording {
            override fun cellsToFogInputsBatch(cellIds: LongArray): NativeBatchFogCellsResolved {
                batchCalls.incrementAndGet()
                return jni.recording.cellsToFogInputsBatch(cellIds)
            }

            override fun cellToLatLng(cell: Long): GeoCoordinate {
                singleCenterCalls.incrementAndGet()
                return jni.recording.cellToLatLng(cell)
            }
        }

        val tempRoot = Files.createTempDirectory("traverse-v22-fog-test-").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_790_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(11))
            val paths = testStoragePaths(tempRoot)
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }
            val graph = TraVerseAppGraph.create(
                riderId = idGen.next(),
                storageHandle = handle,
                nativeBridges = TraVerseNativeBridges(
                    recording = countingRecording,
                    routing = StubRoutingBridge(),
                    fogPrep = jni.fogPrep,
                    fogUnion = jni.fogUnion,
                ),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
            )

            // Collect ~60 Moscow H3 Res 10 cells
            val initialCells = LinkedHashSet<HexId>()
            for (i in 0..59) {
                val lat = 55.7300 + (i / 10) * 0.0025
                val lon = 37.5800 + (i % 10) * 0.0035
                initialCells.add(HexId(jni.recording.latLngToCell(lat, lon, 10)))
            }

            // 1. Cold load -> exactly 1 batch JNI call, 0 single cellToLatLng calls
            val resolved1 = graph.resolveFogCellsBatch(initialCells)
            assertEquals(TvRecStatus.OK, resolved1.status)
            assertEquals(initialCells.size, resolved1.count)
            assertEquals(1, batchCalls.get(), "Cold load must execute exactly 1 batch JNI call")
            assertEquals(0, singleCenterCalls.get(), "Cold load must perform 0 single cellToLatLng JNI calls")

            // 2. Repeated read -> 0 additional JNI calls
            val resolved2 = graph.resolveFogCellsBatch(initialCells)
            assertEquals(initialCells.size, resolved2.count)
            assertEquals(1, batchCalls.get(), "Warm read must execute 0 per-frame JNI calls")

            // 3. Delta unlock (+3 new cells) -> 1 delta batch call only
            val expanded = LinkedHashSet(initialCells)
            for (k in 0..2) {
                expanded.add(HexId(jni.recording.latLngToCell(55.7600 + k * 0.004, 37.6200, 10)))
            }
            val resolved3 = graph.resolveFogCellsBatch(expanded)
            assertEquals(expanded.size, resolved3.count)
            assertEquals(2, batchCalls.get(), "Delta unlock must perform only 1 delta batch JNI call")

            // 4. NativeSharpHexFogSession emits amphitheater GeoJSON directly in SHARP_HEX mode (CHAIKIN = 0)
            val session = NativeSharpHexFogSession(
                bridge = jni.fogUnion,
                batchCellResolver = graph::resolveFogCellsBatch,
            )
            assertEquals(TvFogUnionStyle.SHARP_HEX, session.activeStyle)
            val moscowVp = FogViewportBounds(55.71, 55.78, 37.56, 37.65, zoom = 13.5)
            val payload = session.buildForViewport(expanded, emptyList(), moscowVp)
            assertTrue(payload.maskGeoJson.contains("\"FeatureCollection\""))
            assertTrue(payload.maskGeoJson.contains("\"Polygon\""))
            assertTrue(payload.collarMaskGeoJson.contains("\"FeatureCollection\""))
            assertTrue(payload.macroMaskGeoJson.contains("\"FeatureCollection\""))
            assertTrue(payload.upperMaskGeoJson.contains("\"FeatureCollection\""))
            assertTrue(payload.frontierGeoJson.contains("\"FeatureCollection\""))
            assertTrue(payload.ringCount > 0, "Expected non-zero sharp-hex rings")

            // Tiny pan inside overscan guard band must reuse cached payload (0 extra native builds)
            val (uploadsBefore, buildsBefore) = session.statsForTest()
            val tinyPan = FogViewportBounds(55.712, 55.782, 37.562, 37.652, zoom = 13.5)
            val cachedPayload = session.buildForViewport(expanded, emptyList(), tinyPan)
            val (uploadsAfter, buildsAfter) = session.statsForTest()
            assertEquals(uploadsBefore, uploadsAfter)
            assertEquals(buildsBefore, buildsAfter)
            assertEquals(payload.maskGeoJson, cachedPayload.maskGeoJson)

            session.close()
            assertTrue(session.isClosed)
            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun demReliefCrossfadeIs240MsAndCleanBaseMapStyleStripsFog() {
        assertEquals(240L, Cartography35Assets.DEM_CROSSFADE_MS)
        val cleanStyle = AndroidTimeLapseMp4Exporter.buildCleanBaseMapStyleJson(
            overviewTiles = null,
            regionalTiles = File("/tmp/basemap.pmtiles"),
            packBBox = RegionPackCatalogBBox(55.55, 55.95, 37.30, 37.90),
            theme = TvTheme.Alabaster,
        )
        assertFalse(
            cleanStyle.contains("""[[-180,-85],[180,-85],[180,85],[-180,85],[-180,-85]]"""),
            "Clean base snapshot style must strip world fog polygon",
        )
        assertTrue(cleanStyle.contains("\"water\""))
        assertTrue(cleanStyle.contains("\"roads\""))
    }

    @Test
    fun timeLapseHudFormatterHandlesRussianPluralsSubTenthPercentAndHonestPrivacyBadge() {
        assertEquals("+1 гекс · 0,5 км", TimeLapseVideoHudFormatter.formatHeroMetricsRu(1, 500.0))
        assertEquals("+4 гекса · 12,4 км", TimeLapseVideoHudFormatter.formatHeroMetricsRu(4, 12_400.0))
        assertEquals("+142 гекса · 284,6 км", TimeLapseVideoHudFormatter.formatHeroMetricsRu(142, 284_600.0))
        assertEquals("+145 гексов · 10,0 км", TimeLapseVideoHudFormatter.formatHeroMetricsRu(145, 10_000.0))

        // Critical invariant: when hexes > 0 and < 0.1%, display "< 0,1%" instead of "0,0%"!
        assertEquals("Москва · открыто < 0,1%", TimeLapseVideoHudFormatter.formatCityProgressRu("Москва", 18, 0))
        assertEquals("Москва · открыто 0,0%", TimeLapseVideoHudFormatter.formatCityProgressRu("Москва", 0, 0))
        assertEquals("Москва · открыто 19,2%", TimeLapseVideoHudFormatter.formatCityProgressRu("Москва", 142, 192))
        assertEquals("© OpenStreetMap", TimeLapseVideoHudFormatter.CLEAN_OSM_ATTRIBUTION)

        val nowMs = 1_790_000_000_000L
        val idGen = UuidV7Generator(Clock { nowMs }, Random(7))
        val hexes = setOf(
            Hex(HexId(0x8a1f1d488007fffL), nowMs - 86_400_000L, Hex.PROVENANCE_NATIVE_GPS),
            Hex(HexId(0x8a1f1d48800ffffL), nowMs, Hex.PROVENANCE_NATIVE_GPS),
        )
        val summaries = listOf(
            RideSummary(
                id = idGen.next(),
                riderId = idGen.next(),
                startedAtMs = nowMs - 86_400_000L,
                endedAtMs = nowMs - 82_800_000L,
                distanceMeters = 18_400.0,
                unlockedHexCount = 2,
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )
        val centerResolver: (HexId) -> GeoCoordinate = { hex ->
            if (hex.raw == 0x8a1f1d488007fffL) GeoCoordinate(55.7558, 37.6173) else GeoCoordinate(55.7350, 37.5950)
        }

        // Case A: Active privacy zone -> green shield + "Дом скрыт · 500 м"
        val zone = PrivacyZone(
            id = idGen.next(),
            name = "Дом",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 55.7000,
            centerLonDeg = 37.5000,
            radiusMeters = 500.0,
            jitterLatDeg = 0.0,
            jitterLonDeg = 0.0,
            createdAtMs = nowMs,
            active = true,
        )
        val withZone = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes = hexes,
            rideSummaries = summaries,
            activePrivacyZones = listOf(zone),
            hexCenterResolver = centerResolver,
            privacyTrimSeed = 123L,
            cityNameRu = "Москва",
        ) as TimeLapseVideoExportPlanResult.Ready
        val (showShieldOn, badgeOn) = TimeLapseVideoHudFormatter.resolveFooterBadge(withZone.plan)
        assertTrue(showShieldOn)
        assertEquals("Дом скрыт · 500 м", badgeOn)

        // Case B: 0 privacy zones -> NO shield, honest "Атлас открытий"
        val withoutZone = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes = hexes,
            rideSummaries = summaries,
            activePrivacyZones = emptyList(),
            hexCenterResolver = centerResolver,
            privacyTrimSeed = 123L,
            cityNameRu = "Москва",
        ) as TimeLapseVideoExportPlanResult.Ready
        val (showShieldOff, badgeOff) = TimeLapseVideoHudFormatter.resolveFooterBadge(withoutZone.plan)
        assertFalse(showShieldOff)
        assertEquals("Атлас открытий", badgeOff)

        // Camera frame rescaling 1080p -> 720p preserves center
        val rescaled = AndroidTimeLapseMp4Exporter.rescaleCameraFrameIfNeeded(
            withZone.plan.cameraFrame,
            TimeLapseVideoResolution.HD_720P,
        )
        assertEquals(720, rescaled.widthPx)
        assertEquals(1280, rescaled.heightPx)
        assertEquals(withZone.plan.cameraFrame.centerLatDeg, rescaled.centerLatDeg, 1e-6)
        assertEquals(withZone.plan.cameraFrame.centerLonDeg, rescaled.centerLonDeg, 1e-6)
    }

    @Test
    fun timeLapseExporterTempPathLivesInShareDirAndCleanupDeletesTmp() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-v22-mp4-path-").toFile()
        try {
            val libPath = assertNotNull(System.getProperty("traverse.jni.lib.path"))
            val jni = JvmJniNativeBridge.loadFromAbsolutePath(libPath)
            val exporter = AndroidTimeLapseMp4Exporter(
                context = null,
                cacheDir = tempRoot,
                recordingBridge = jni.recording,
                fogPrepBridge = jni.fogPrep,
                fogUnionBridge = jni.fogUnion,
            )
            val nowMs = 1_790_000_000_000L
            val idGen = UuidV7Generator(Clock { nowMs }, Random(9))
            val plan = (TimeLapseVideoExportPlanner.buildPlan(
                shareSafeUnlockedHexes = setOf(Hex(HexId(0x8a1f1d488007fffL), nowMs, Hex.PROVENANCE_NATIVE_GPS)),
                rideSummaries = emptyList(),
                activePrivacyZones = emptyList(),
                hexCenterResolver = { GeoCoordinate(55.7558, 37.6173) },
                privacyTrimSeed = 1L,
            ) as TimeLapseVideoExportPlanResult.Ready).plan

            val tmpPath = exporter.allocateTempOutputPath(plan)
            assertTrue(tmpPath.contains("${File.separator}share${File.separator}traverse-timelapse-"))
            assertTrue(tmpPath.endsWith(".mp4.tmp"))

            val f = File(tmpPath).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            assertTrue(f.isFile)
            exporter.cleanupTempFile(tmpPath)
            assertFalse(f.exists(), "cleanupTempFile must guarantee deletion of .mp4.tmp")

            // Verify share_export_paths.xml exposes share/ cache-path for FileProvider
            val xmlFile = File("src/main/res/xml/share_export_paths.xml")
            assertTrue(xmlFile.isFile)
            val xml = xmlFile.readText(Charsets.UTF_8)
            assertTrue(xml.contains("""path="share/""""), "share_export_paths.xml must expose cache-path share/")
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun smartGarage22EndToEndCustomComponentsRemainingLifeHistoryUndoAndPostRideAlert() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-v22-garage-test-").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val nowMs = 1_790_000_000_000L
            val dayMs = 86_400_000L
            val clock = Clock { nowMs }
            val idGen = UuidV7Generator(clock, Random(77))
            val paths = testStoragePaths(tempRoot)
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }
            val libPath = assertNotNull(System.getProperty("traverse.jni.lib.path"))
            val jni = JvmJniNativeBridge.loadFromAbsolutePath(libPath)

            val graph = TraVerseAppGraph.create(
                riderId = idGen.next(),
                storageHandle = handle,
                nativeBridges = TraVerseNativeBridges(
                    recording = jni.recording,
                    routing = StubRoutingBridge(),
                    fogPrep = jni.fogPrep,
                    fogUnion = jni.fogUnion,
                ),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
            )

            // 1. Add bike + custom overdue chain (+40 km past 500 km -> 0% remaining) and tubeless sealant (90d)
            graph.bikeGarageViewModel.onIntent(BikeGarageIntent.AddBike(name = "Canyon Grizl", brand = "LIGHT_GRAVEL"))
            advanceUntilIdle()
            val bikeId = assertNotNull(graph.bikeGarageViewModel.uiState.value.activeBikeId)

            graph.bikeGarageViewModel.onIntent(
                BikeGarageIntent.AddCustomMaintenanceComponent(
                    bikeId = bikeId,
                    preset = MaintenanceComponentPreset.CHAIN,
                    title = "Цепь",
                    intervalKm = 500,
                    intervalDays = null,
                    alreadyUsedKm = 540.0, // +40 km overdue
                ),
            )
            advanceUntilIdle()
            graph.bikeGarageViewModel.onIntent(
                BikeGarageIntent.AddCustomMaintenanceComponent(
                    bikeId = bikeId,
                    preset = MaintenanceComponentPreset.TUBELESS_SEALANT,
                    title = "Герметик",
                    intervalKm = null,
                    intervalDays = 90,
                    alreadyElapsedDays = 95, // 5 days overdue
                ),
            )
            advanceUntilIdle()

            val projectedBefore = TraVerseUiProjector.projectGarage(
                state = graph.bikeGarageViewModel.uiState.value,
                chainSliderOverride = null,
            )
            assertEquals(2, projectedBefore.components.size)
            val chainItem = projectedBefore.components.first { it.preset == MaintenanceComponentPreset.CHAIN }
            val sealantItem = projectedBefore.components.first { it.preset == MaintenanceComponentPreset.TUBELESS_SEALANT }
            // Remaining-life scale ONLY (0% overdue, NEVER -8% or 108%!)
            assertEquals(0, chainItem.remainingPercent)
            assertTrue(chainItem.isOverdue)
            assertEquals("Пробег превышен на 40 км", chainItem.subtitleRu)
            assertEquals("Смазал", chainItem.actionLabel)

            assertEquals(0, sealantItem.remainingPercent)
            assertTrue(sealantItem.isOverdue)
            assertEquals("Просрочено на 5 дн.", sealantItem.subtitleRu)
            assertEquals("Обновил", sealantItem.actionLabel)

            // 2. Post-Ride calm alert for overdue components
            val schedules = graph.storage.getMaintenanceSchedulesForBike(bikeId)
            val alertText = PostRideSummaryModel.findOverdueMaintenanceAlert(
                bikeOdometerMeters = 0.0,
                schedules = schedules,
                nowMs = nowMs,
            )
            assertNotNull(alertText)
            assertTrue(alertText.startsWith("Пора обслужить:") && alertText.contains("и ещё 1"))

            // 3. 1-tap Service -> resets to 100%, records History entry, shows 5s Undo banner
            graph.bikeGarageViewModel.onIntent(BikeGarageIntent.RecordComponentServiced(chainItem.scheduleId))
            advanceUntilIdle()
            val projectedAfterService = TraVerseUiProjector.projectGarage(
                state = graph.bikeGarageViewModel.uiState.value,
                chainSliderOverride = null,
            )
            val chainReset = projectedAfterService.components.first { it.scheduleId == chainItem.scheduleId }
            assertEquals(100, chainReset.remainingPercent)
            assertFalse(chainReset.isOverdue)
            assertEquals(1, projectedAfterService.maintenanceHistory.size)
            val undoBanner = assertNotNull(projectedAfterService.undoBanner)
            val historyId = undoBanner.historyEntryId

            // 4. Edit note on history entry + verify month grouping
            graph.bikeGarageViewModel.onIntent(
                BikeGarageIntent.UpdateMaintenanceHistoryNote(historyId, "Squirt Wax"),
            )
            advanceUntilIdle()
            val withNote = TraVerseUiProjector.projectGarage(
                state = graph.bikeGarageViewModel.uiState.value,
                chainSliderOverride = null,
            )
            assertEquals("Squirt Wax", withNote.maintenanceHistory.single().notes)
            val grouped = SmartGarage22Formatter.groupHistoryByMonthRu(withNote.maintenanceHistory)
            assertEquals(1, grouped.size)

            // 5. Undo restores schedule back to 0% overdue and deletes history entry
            graph.bikeGarageViewModel.onIntent(BikeGarageIntent.UndoLastMaintenanceService)
            advanceUntilIdle()
            val afterUndo = TraVerseUiProjector.projectGarage(
                state = graph.bikeGarageViewModel.uiState.value,
                chainSliderOverride = null,
            )
            assertNull(afterUndo.undoBanner)
            assertTrue(afterUndo.maintenanceHistory.isEmpty())
            val chainRestored = afterUndo.components.first { it.scheduleId == chainItem.scheduleId }
            assertEquals(0, chainRestored.remainingPercent)

            // Verify all 7 presets have non-blank labels & icons
            assertEquals(7, MaintenanceComponentPreset.entries.size)
            for (preset in MaintenanceComponentPreset.entries) {
                assertTrue(SmartGarage22Formatter.presetChipLabelRu(preset).isNotBlank())
                assertNotNull(SmartGarage22Formatter.iconForPreset(preset))
            }

            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun timeLapseLiveViewportUpdatesAcrossRegionsAndLodZooms() {
        val libPath = assertNotNull(System.getProperty("traverse.jni.lib.path"))
        val jni = JvmJniNativeBridge.loadFromAbsolutePath(libPath)
        val moscowBBox = RegionPackCatalogBBox(55.55, 55.95, 37.30, 37.90)

        // Fallback to packBBox before first camera idle event
        val initialVp = AtlasTimeLapseViewportPolicy.resolveFogViewportBounds(
            liveViewport = null,
            packBBox = moscowBBox,
        )
        assertEquals(12.6, initialVp.zoom, 1e-6)
        assertEquals(moscowBBox.minLat, initialVp.minLat, 1e-6)

        // Multi-region exploration: Moscow + St. Petersburg
        val moscowHex = HexId(jni.recording.latLngToCell(55.7558, 37.6173, 10))
        val spbHex = HexId(jni.recording.latLngToCell(59.9343, 30.3351, 10))
        val multiRegionHexes = listOf(moscowHex, spbHex)

        val session = NativeSharpHexFogSession(
            bridge = jni.fogUnion,
            batchCellResolver = { ids -> jni.recording.cellsToFogInputsBatch(ids.map { it.raw }.toLongArray()) },
        )
        try {
            // 1. Pan camera to St. Petersburg -> live viewport overrides Moscow packBBox and reveals SPb hexes!
            val spbLiveVp = FogViewportBounds(59.88, 59.99, 30.25, 30.45, zoom = 12.8)
            val resolvedSpbVp = AtlasTimeLapseViewportPolicy.resolveFogViewportBounds(spbLiveVp, moscowBBox)
            assertEquals(spbLiveVp, resolvedSpbVp)
            val spbPayload = session.buildForViewport(multiRegionHexes, emptyList(), resolvedSpbVp)
            assertTrue(spbPayload.ringCount > 0, "Panning to St. Petersburg must reveal SPb hexes even with Moscow packBBox")
            assertEquals(TvFogUnionLod.RES10, spbPayload.resolvedLod)

            // 2. Zoom out to regional RES8 (< 11.0)
            val res8Vp = FogViewportBounds(59.4, 60.4, 29.5, 31.2, zoom = 10.0)
            val res8Payload = session.buildForViewport(multiRegionHexes, emptyList(), res8Vp)
            assertEquals(TvFogUnionLod.RES8, res8Payload.resolvedLod)
            assertTrue(res8Payload.ringCount > 0)

            // 3. Zoom out to wide-area RES7 (< 8.5) covering both regions
            val res7Vp = FogViewportBounds(54.0, 61.5, 28.0, 40.0, zoom = 7.2)
            val res7Payload = session.buildForViewport(multiRegionHexes, emptyList(), res7Vp)
            assertEquals(TvFogUnionLod.RES7, res7Payload.resolvedLod)
            assertTrue(res7Payload.ringCount > 0)
        } finally {
            session.close()
        }
    }

    @Test
    fun wideZoomMp4PrivacyZoneLodMaskKeepsCenter100PercentFogged() {
        val libPath = assertNotNull(System.getProperty("traverse.jni.lib.path"))
        val jni = JvmJniNativeBridge.loadFromAbsolutePath(libPath)

        // Effective 500m + 100m = 600m Privacy Zone centered at (55.7558, 37.6173)
        val pzLat = 55.7558
        val pzLon = 37.6173
        val pzRadiusMeters = 600.0
        val privacyCircle = ClipCircle(
            centerLatDeg = pzLat,
            centerLonDeg = pzLon,
            radiusMeters = pzRadiusMeters,
        )

        // Hex 650m north of the Privacy Zone center (outside 600m at RES10, but inside RES7 ~1450m stamp!)
        val hex650mLat = pzLat + (650.0 / 111_132.954)
        val hex650mLon = pzLon
        val distMeters = TimeLapsePrivacyMaskGeometry.haversineMeters(pzLat, pzLon, hex650mLat, hex650mLon)
        assertTrue(distMeters in 640.0..660.0, "Expected ~650m separation, got $distMeters")

        // Verify LOD padding thresholds
        assertEquals(TimeLapsePrivacyMaskGeometry.RES7_LOD_PADDING_METERS, TimeLapsePrivacyMaskGeometry.lodPaddingMetersForZoom(7.5))
        assertEquals(TimeLapsePrivacyMaskGeometry.RES8_LOD_PADDING_METERS, TimeLapsePrivacyMaskGeometry.lodPaddingMetersForZoom(10.0))
        assertEquals(TimeLapsePrivacyMaskGeometry.RES10_LOD_PADDING_METERS, TimeLapsePrivacyMaskGeometry.lodPaddingMetersForZoom(13.0))

        val hexId = jni.recording.latLngToCell(hex650mLat, hex650mLon, 10)
        val farHexId = jni.recording.latLngToCell(55.8200, 37.6173, 10) // ~7.1 km away (must stay revealed!)
        val resolved = jni.recording.cellsToFogInputsBatch(longArrayOf(hexId, farHexId))
        assertEquals(TvRecStatus.OK, resolved.status)

        // Native fog_union at zoom = 7.5 (< 8.5 -> RES7) with LOD-padded privacy circles
        val wideZoom = 7.5
        val engine = NativeFogUnionEngine(bridge = jni.fogUnion, defaultStyle = TvFogUnionStyle.SHARP_HEX)
        try {
            val paddedCircles = TimeLapsePrivacyMaskGeometry.buildLodPaddedNativeCircles(listOf(privacyCircle), wideZoom)
            assertEquals(1, paddedCircles.size)
            assertEquals(pzRadiusMeters + 1_600.0, paddedCircles[0].effectiveRadiusMeters, 1e-6)
            assertEquals(TvFogStatus.OK, engine.setPrivacyCircles(paddedCircles))
            assertEquals(TvFogStatus.OK, engine.setCells(resolved))

            val res = engine.buildGeoJson(
                NativeFogUnionQuery(
                    minLat = 54.8,
                    maxLat = 56.7,
                    minLon = 36.2,
                    maxLon = 39.0,
                    zoom = wideZoom,
                    lodOverride = TvFogUnionLod.AUTO,
                    includeRings = true,
                ),
            )
            assertEquals(TvFogStatus.OK, res.status)
            assertEquals(TvFogUnionLod.RES7, res.resolvedLod)

            // Verify NO revealed hole ring contains the Privacy Zone center!
            val totalPairs = res.coordsLatLon.size / 2
            var centerInsideAnyRevealedHole = false
            for (r in 0 until res.ringCount) {
                val kind = TvFogRingKind.fromCode(res.ringKinds[r].toInt() and 0xFF)
                if (kind != TvFogRingKind.REVEALED_HOLE) continue
                val start = res.ringStartIndices[r]
                val count = res.ringPointCounts[r]
                if (count < 3 || start < 0 || start + count > totalPairs) continue
                val ring = ArrayList<Pair<Double, Double>>(count)
                for (k in 0 until count) {
                    val idx = (start + k) * 2
                    ring.add(res.coordsLatLon[idx] to res.coordsLatLon[idx + 1])
                }
                if (TimeLapsePrivacyMaskGeometry.isPointInRing(pzLat, pzLon, ring)) {
                    centerInsideAnyRevealedHole = true
                }
            }
            assertFalse(
                centerInsideAnyRevealedHole,
                "Privacy Zone center MUST remain 100% fogged at zoom < 8.5 even with a hex 650m away",
            )
        } finally {
            engine.close()
        }

        // Verify airtight post-LOD geometric Web-Mercator pixel mask & beacon guard across z3..z18
        for (z in listOf(3.5, 7.5, 10.0, 13.0, 18.0)) {
            val worldSize = WebMercatorFrameProjector.worldSizePx(z)
            val centerMercY = WebMercatorFrameProjector.latDegToMercatorY(pzLat)
            val halfMercY = (1920.0 * 0.5) / worldSize
            val minLat = WebMercatorFrameProjector.mercatorYToLatDeg((centerMercY + halfMercY).coerceIn(0.0, 1.0))
            val maxLat = WebMercatorFrameProjector.mercatorYToLatDeg((centerMercY - halfMercY).coerceIn(0.0, 1.0))
            val halfLon = ((1080.0 * 0.5) / worldSize) * 360.0
            val frame = WebMercatorCameraFrame(
                centerLatDeg = pzLat,
                centerLonDeg = pzLon,
                zoom = z,
                minLat = minOf(minLat, maxLat),
                maxLat = maxOf(minLat, maxLat),
                minLon = pzLon - halfLon,
                maxLon = pzLon + halfLon,
                widthPx = 1080,
                heightPx = 1920,
            )
            val circlesPx = TimeLapsePrivacyMaskGeometry.projectCirclesToPixels(frame, listOf(privacyCircle))
            assertEquals(1, circlesPx.size)
            val centerPx = frame.project(pzLat, pzLon)
            assertTrue(
                TimeLapsePrivacyMaskGeometry.isPixelInsideAnyPrivacyCircle(centerPx.x, centerPx.y, circlesPx),
                "Privacy circle pixel mask must cover center at z=$z",
            )
        }
        assertTrue(TimeLapsePrivacyMaskGeometry.isCoordInsideAnyPrivacyCircle(pzLat, pzLon, listOf(privacyCircle)))
        assertFalse(TimeLapsePrivacyMaskGeometry.isCoordInsideAnyPrivacyCircle(hex650mLat, hex650mLon, listOf(privacyCircle)))
    }

    @Test
    fun staleShareFilesSweepAndNonCancellableCleanupWorkSafely() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-v22-sweep-test-").toFile()
        try {
            val shareDir = File(tempRoot, AndroidTimeLapseMp4Exporter.SHARE_CACHE_SUBDIR).apply { mkdirs() }
            val nowMs = 1_790_000_000_000L

            val staleTmp = File(shareDir, "traverse-timelapse-old.mp4.tmp").apply {
                writeBytes(byteArrayOf(1))
                setLastModified(nowMs - AndroidTimeLapseMp4Exporter.STALE_TMP_MAX_AGE_MS - 10_000L)
            }
            val activeTmp = File(shareDir, "traverse-timelapse-active.mp4.tmp").apply {
                writeBytes(byteArrayOf(2))
                setLastModified(nowMs - AndroidTimeLapseMp4Exporter.STALE_TMP_MAX_AGE_MS - 10_000L)
            }
            val staleMp4 = File(shareDir, "traverse-timelapse-yesterday.mp4").apply {
                writeBytes(byteArrayOf(3))
                setLastModified(nowMs - AndroidTimeLapseMp4Exporter.STALE_MP4_MAX_AGE_MS - 10_000L)
            }
            val freshMp4 = File(shareDir, "traverse-timelapse-fresh.mp4").apply {
                writeBytes(byteArrayOf(4))
                setLastModified(nowMs - 60_000L)
            }

            val deleted = AndroidTimeLapseMp4Exporter.sweepStaleShareFiles(
                shareDir = shareDir,
                excludeFile = activeTmp,
                nowMs = nowMs,
            )
            assertEquals(2, deleted)
            assertFalse(staleTmp.exists(), "Stale orphaned .mp4.tmp must be swept")
            assertFalse(staleMp4.exists(), "Stale >24h .mp4 must be swept")
            assertTrue(activeTmp.exists(), "Excluded active .mp4.tmp must NOT be deleted")
            assertTrue(freshMp4.exists(), "Fresh .mp4 must NOT be deleted")

            // Verify cleanupTempFile still deletes even under a cancelled Job (NonCancellable)
            val libPath = assertNotNull(System.getProperty("traverse.jni.lib.path"))
            val jni = JvmJniNativeBridge.loadFromAbsolutePath(libPath)
            val exporter = AndroidTimeLapseMp4Exporter(
                context = null,
                cacheDir = tempRoot,
                recordingBridge = jni.recording,
                fogPrepBridge = jni.fogPrep,
                fogUnionBridge = jni.fogUnion,
            )
            val cleanupJob = launch {
                try {
                    delay(Long.MAX_VALUE)
                } finally {
                    exporter.cleanupTempFile(activeTmp.absolutePath)
                }
            }
            testScheduler.runCurrent()
            cleanupJob.cancel()
            cleanupJob.join()
            assertFalse(activeTmp.exists(), "cleanupTempFile must delete .mp4.tmp via NonCancellable even when cancelled")
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun testStoragePaths(root: File): TraVerseStoragePaths {
        val mainDir = File(root, "main").apply { mkdirs() }
        val hkDir = File(root, "hk").apply { mkdirs() }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val walDir = File(root, "wal").apply { mkdirs() }
        return TraVerseStoragePaths(
            mainDbFile = File(mainDir, "main.sqlite"),
            healthKitDbFile = File(hkDir, "hk.sqlite"),
            cacheDbFile = File(cacheDir, "unlocked_hexes.sqlite"),
            walDirectory = walDir,
        )
    }

    private class StubRoutingBridge : NativeRoutingBridge {
        override fun abiVersion(): Int = 1
        override fun openActor(tilesTarPath: String): Long = 1L
        override fun closeActor(actorHandle: Long) = Unit
        override fun workerStackSize(actorHandle: Long): Long = 16L * 1024L * 1024L
        override fun route(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            searchCutoffMeters: Double,
            stepsFactor: Double,
        ): NativeRouteResponse = NativeRouteResponse(status = TvRouteStatus.ERR_NO_PATH)
    }
}
