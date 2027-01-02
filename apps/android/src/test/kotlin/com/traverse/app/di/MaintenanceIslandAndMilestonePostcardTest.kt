package com.traverse.app.di

import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.traverse.app.ui.flows.drawMilestonePreviewCanvas
import com.traverse.app.ui.io.AndroidPostcardRenderer
import com.traverse.app.ui.io.MilestonePostcardLayout
import com.traverse.app.ui.io.PostcardGeometryLayout
import com.traverse.app.ui.io.PostcardPalette
import com.traverse.designsystem.generated.TvTheme
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.Route
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.territory.AchievementPillar
import com.traverse.domain.territory.HexNeighborResolver
import com.traverse.domain.territory.RegionPackExplorationProgress
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.storage.StorageRepository
import com.traverse.storage.backup.AtlasBackupService
import com.traverse.storage.backup.JvmZipArchiveCodec
import com.traverse.storage.db.cache.UnlockedHexCacheDatabase
import com.traverse.storage.db.hk.HealthKitDatabase
import com.traverse.storage.db.main.MainDatabase
import kotlinx.coroutines.runBlocking
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.Properties
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MaintenanceIslandAndMilestonePostcardTest {

    private fun openTestStorage(tempRoot: File): Pair<StorageRepository, () -> Unit> {
        val mainFile = File(File(tempRoot, "main"), "main.sqlite").apply { parentFile?.mkdirs() }
        val hkFile = File(File(tempRoot, "hk"), "hk.sqlite").apply { parentFile?.mkdirs() }
        val cacheFile = File(File(tempRoot, "cache"), "cache.sqlite").apply { parentFile?.mkdirs() }
        val props = Properties().apply { setProperty("foreign_keys", "true") }

        val mainDriver = JdbcSqliteDriver("jdbc:sqlite:${mainFile.absolutePath}", props)
        if (!mainFile.isFile || mainFile.length() == 0L) {
            MainDatabase.Schema.create(mainDriver)
        }
        val hkDriver = JdbcSqliteDriver("jdbc:sqlite:${hkFile.absolutePath}", props)
        if (!hkFile.isFile || hkFile.length() == 0L) {
            HealthKitDatabase.Schema.create(hkDriver)
        }
        val cacheDriver = JdbcSqliteDriver("jdbc:sqlite:${cacheFile.absolutePath}", props)
        if (!cacheFile.isFile || cacheFile.length() == 0L) {
            UnlockedHexCacheDatabase.Schema.create(cacheDriver)
        }

        val repo = StorageRepository(
            mainDb = MainDatabase(mainDriver),
            hkDb = HealthKitDatabase(hkDriver),
            cacheDb = UnlockedHexCacheDatabase(cacheDriver),
        )
        return repo to {
            mainDriver.close()
            hkDriver.close()
            cacheDriver.close()
        }
    }

    @Test
    fun legacyJsonMigratesOnceIdempotentlyIntoSqlitePreservingSignedWearOffsets() = runBlocking {
        val tempRoot = Files.createTempDirectory("traverse-pr6-migration-").toFile()
        try {
            val clock = Clock { 1_760_000_000_000L }
            val idGen = UuidV7Generator(clock)
            val (repo, closeDb) = openTestStorage(tempRoot)
            try {
                val bikeId = idGen.next()
                repo.saveBike(
                    Bike(
                        id = bikeId,
                        name = "Canyon Grizl CF 7",
                        brand = "LIGHT_GRAVEL",
                        isPrimary = true,
                        cumulativeDistanceMeters = 12_500.0,
                        createdAtMs = clock.nowEpochMs(),
                    ),
                )

                // Populate legacy v1.0 JSON file with signed negative chain offset (0 km bike with 180 km wear -> -167.5 km offset)
                val legacyFile = File(File(tempRoot, "storage"), AndroidFileMaintenanceStore.DEFAULT_FILENAME)
                val legacyStore = AndroidFileMaintenanceStore(legacyFile)
                legacyStore.setChainWearFraction(bikeId, bikeTotalKm = 12.5, wearFraction = 0.60f)
                legacyStore.setPadsWearFraction(bikeId, bikeTotalKm = 12.5, wearFraction = 0.40f)
                assertTrue(legacyFile.isFile)

                // First launch with SqliteMaintenanceScheduleStore migrates once and renames legacy JSON -> .migrated
                val sqliteStore1 = SqliteMaintenanceScheduleStore(
                    storage = repo,
                    idGenerator = idGen,
                    clock = clock,
                    legacyJsonFile = legacyFile,
                )
                assertFalse(legacyFile.exists(), "Legacy JSON must be renamed after migration")
                assertTrue(
                    SqliteMaintenanceScheduleStore.migratedSentinelFor(legacyFile).isFile,
                    "Migrated sentinel must exist",
                )

                val migratedSchedules = repo.getMaintenanceSchedulesForBike(bikeId)
                assertEquals(2, migratedSchedules.size)
                val migratedOffsets = sqliteStore1.getWearOffsets(bikeId)
                assertEquals(0.60f, migratedOffsets.chainWearFraction(12.5), 0.005f)
                assertEquals(0.40f, migratedOffsets.padsWearFraction(12.5), 0.005f)

                // Reset chain lubrication to 0 km and verify persistence across restart without re-migrating
                sqliteStore1.resetChainLubrication(bikeId, bikeTotalKm = 12.5)
                val sqliteStore2 = SqliteMaintenanceScheduleStore(
                    storage = repo,
                    idGenerator = idGen,
                    clock = clock,
                    legacyJsonFile = legacyFile,
                )
                assertEquals(2, repo.getMaintenanceSchedulesForBike(bikeId).size)
                assertEquals(0.0f, sqliteStore2.getWearOffsets(bikeId).chainWearFraction(12.5), 0.001f)
                assertEquals(0.40f, sqliteStore2.getWearOffsets(bikeId).padsWearFraction(12.5), 0.005f)

                // Reset pads wear to 0 km as well
                sqliteStore2.resetPadsWear(bikeId, bikeTotalKm = 12.5)
                assertEquals(0.0f, sqliteStore2.getWearOffsets(bikeId).padsWearFraction(12.5), 0.001f)
            } finally {
                closeDb()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun deletingBikeCascadesMaintenanceSchedulesAndBackupV2RoundTripPreservesWear() = runBlocking {
        val tempRoot = Files.createTempDirectory("traverse-pr6-backup-").toFile()
        val restoreRoot = Files.createTempDirectory("traverse-pr6-restore-").toFile()
        try {
            val clock = Clock { 1_760_000_000_000L }
            val idGen = UuidV7Generator(clock)
            val (repo, closeDb) = openTestStorage(tempRoot)
            val backupBytes: ByteArray
            val bikeKeepId = idGen.next()
            val bikeDeleteId = idGen.next()
            try {
                repo.saveBike(
                    Bike(
                        id = bikeKeepId,
                        name = "Trek Checkpoint",
                        brand = "ROAD",
                        isPrimary = true,
                        cumulativeDistanceMeters = 50_000.0,
                        createdAtMs = clock.nowEpochMs(),
                    ),
                )
                repo.saveBike(
                    Bike(
                        id = bikeDeleteId,
                        name = "City Commuter",
                        brand = "CITY",
                        isPrimary = false,
                        cumulativeDistanceMeters = 10_000.0,
                        createdAtMs = clock.nowEpochMs() + 1L,
                    ),
                )
                val store = SqliteMaintenanceScheduleStore(storage = repo, idGenerator = idGen, clock = clock)
                store.setChainWearFraction(bikeKeepId, bikeTotalKm = 50.0, wearFraction = 0.75f)
                store.setPadsWearFraction(bikeKeepId, bikeTotalKm = 50.0, wearFraction = 0.25f)
                store.setChainWearFraction(bikeDeleteId, bikeTotalKm = 10.0, wearFraction = 0.50f)

                // ON DELETE CASCADE when bikeDeleteId is removed
                assertEquals(1, repo.getMaintenanceSchedulesForBike(bikeDeleteId).size)
                repo.deleteBike(bikeDeleteId)
                assertEquals(0, repo.getMaintenanceSchedulesForBike(bikeDeleteId).size)

                // Export .zip v2 backup
                val backupService = AtlasBackupService(repo, JvmZipArchiveCodec())
                backupBytes = backupService.exportBackupZip(exportedAtMs = clock.nowEpochMs())
            } finally {
                closeDb()
            }

            // Restore into a completely fresh SQLite DB and verify wear schedules survive 100%
            val (restoredRepo, closeRestored) = openTestStorage(restoreRoot)
            try {
                val restoreService = AtlasBackupService(restoredRepo, JvmZipArchiveCodec())
                val summary = restoreService.restoreBackupZip(backupBytes)
                assertEquals(1, summary.restoredBikes)
                assertEquals(2, summary.restoredMaintenanceSchedules)

                val restoredStore = SqliteMaintenanceScheduleStore(storage = restoredRepo, idGenerator = idGen, clock = clock)
                val restoredOffsets = restoredStore.getWearOffsets(bikeKeepId)
                assertEquals(0.75f, restoredOffsets.chainWearFraction(50.0), 0.005f)
                assertEquals(0.25f, restoredOffsets.padsWearFraction(50.0), 0.005f)
            } finally {
                closeRestored()
            }
        } finally {
            tempRoot.deleteRecursively()
            restoreRoot.deleteRecursively()
        }
    }

    @Test
    fun territoryDashboardAndMilestonePostcardExcludeHealthKitAndMaskPrivacyZones() {
        val hex1 = HexId(0x8a1f1d481707fffL)
        val hex2 = HexId(0x8a1f1d481717fffL)
        val hex3 = HexId(0x8a1f1d481727fffL)
        val hkOnlyHex = HexId(0x8a1f1d481737fffL)

        // Neighbor graph: hex1-hex2-hex3 form a 3-hex connected island; hkOnlyHex is adjacent to hex3 but HK-only!
        val adjacency = mapOf(
            hex1 to listOf(hex1, hex2),
            hex2 to listOf(hex1, hex2, hex3),
            hex3 to listOf(hex2, hex3, hkOnlyHex),
            hkOnlyHex to listOf(hex3, hkOnlyHex),
        )
        val neighborResolver = HexNeighborResolver { cell -> adjacency[cell].orEmpty() }

        val coords = mapOf(
            hex1 to GeoCoordinate(55.7500, 37.6100), // inside home privacy zone
            hex2 to GeoCoordinate(55.7700, 37.6300), // outside privacy zone (~2.5 km away)
            hex3 to GeoCoordinate(55.7720, 37.6350), // outside privacy zone
            hkOnlyHex to GeoCoordinate(55.7740, 37.6400), // HK-only, must NEVER appear!
        )

        val unlockedHexes = setOf(
            Hex(id = hex1, firstUnlockedAtMs = 1_000L, provenanceBitmask = Hex.PROVENANCE_NATIVE_GPS),
            Hex(id = hex2, firstUnlockedAtMs = 2_000L, provenanceBitmask = Hex.PROVENANCE_NATIVE_GPS),
            Hex(id = hex3, firstUnlockedAtMs = 3_000L, provenanceBitmask = Hex.PROVENANCE_FILE_IMPORT_GPX),
            Hex(id = hkOnlyHex, firstUnlockedAtMs = 4_000L, provenanceBitmask = Hex.PROVENANCE_APPLE_HEALTHKIT),
        )
        val pack = RegionPack(
            packId = "ru-mow-moscow",
            name = "Москва",
            sizeBytes = 94L * 1024L * 1024L,
            packVersion = "v1",
            graphEpochId = "moscow-2026",
            hexDenominatorVersion = 1,
            valhallaTileIds = emptyList(),
            totalRideableHexCount = 10L, // 3 shareable / 10 = 30% -> crosses 25% milestone!
            isDownloaded = true,
            isHomePack = true,
        )

        val evaluation = TerritoryMilestoneEvaluator.evaluateAchievements(
            unlockedHexes = unlockedHexes,
            neighborResolver = neighborResolver,
            regionPacks = listOf(
                RegionPackExplorationProgress.fromUnlockedHexes(pack, unlockedHexes, isActivePack = true),
            ),
            completedQuestsCount = 2,
        )

        assertEquals(3, evaluation.shareableHexCount)
        assertEquals(1, evaluation.excludedHealthKitOnlyHexCount)
        assertEquals(3, evaluation.islandStats.largestIslandCount)
        assertFalse(hkOnlyHex in evaluation.islandStats.largestIslandHexIds)

        val dashboard = TraVerseUiProjector.projectTerritoryDashboard(
            evaluation = evaluation,
            regionName = "Москва",
            activePrivacyZoneCount = 1,
        )
        assertEquals(30, dashboard.masteryPercentInt)
        assertEquals(25, dashboard.reachedMilestonePercent)
        assertEquals(50, dashboard.nextMilestonePercent)
        assertEquals(3, dashboard.largestIslandCount)
        assertEquals(4, dashboard.pillars.size)
        assertEquals(
            listOf(
                AchievementPillar.HEX_TOTAL,
                AchievementPillar.TERRITORY_ISLAND,
                AchievementPillar.REGION_MASTERY,
                AchievementPillar.QUESTS_COMPLETED,
            ),
            dashboard.pillars.map { it.pillar },
        )

        val homeZone = PrivacyZone(
            id = UuidV7("0193a5b0-0000-7000-8000-000000000001"),
            name = "Дом",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 55.7500,
            centerLonDeg = 37.6100,
            radiusMeters = 500.0,
            jitterLatDeg = 0.0,
            jitterLonDeg = 0.0,
            createdAtMs = 1_000L,
            active = true,
        )

        // With active Privacy Zone: hex1 masked out, hkOnlyHex excluded -> strictly 2 surviving dots, honest "ДОМ СКРЫТ" badge
        val specWithZone = MilestonePostcardLayout.buildSpec(
            regionName = "Москва",
            evaluation = evaluation,
            unlockedHexes = unlockedHexes,
            activePrivacyZones = listOf(homeZone),
            hexCenterResolver = { coords[it] },
            neighborResolver = neighborResolver,
        )
        assertEquals("ДОМ СКРЫТ", specWithZone.headerBadgeText)
        assertTrue(specWithZone.showPrivacyZoneChip)
        assertTrue(specWithZone.privacySummaryText.contains("100% локальный рендер"))
        assertFalse(specWithZone.privacySummaryText.contains("Apple Health", ignoreCase = true))
        assertEquals(PostcardGeometryLayout.OSM_ATTRIBUTION_TEXT, specWithZone.attributionText)
        assertEquals(2, specWithZone.constellation.dots.size)
        assertEquals(1, specWithZone.constellation.maskedOutHexCount)
        assertTrue(specWithZone.headlineText.contains("25%"))
        assertEquals("MilestonePostcardSpec(<redacted>)", specWithZone.toString())

        // With 0 Privacy Zones: honest "ЗОНА НЕ ЗАДАНА" badge, showPrivacyZoneChip = false, still excludes hkOnlyHex (3 dots)
        val specWithoutZone = MilestonePostcardLayout.buildSpec(
            regionName = "Москва",
            evaluation = evaluation,
            unlockedHexes = unlockedHexes,
            activePrivacyZones = emptyList(),
            hexCenterResolver = { coords[it] },
            neighborResolver = neighborResolver,
        )
        assertEquals("ЗОНА НЕ ЗАДАНА", specWithoutZone.headerBadgeText)
        assertFalse(specWithoutZone.showPrivacyZoneChip)
        assertEquals(3, specWithoutZone.constellation.dots.size)
        assertEquals(0, specWithoutZone.constellation.maskedOutHexCount)
        assertNotNull(specWithoutZone.islandStatText)
    }

    @Test
    fun milestonePostcardPreviewAndPngOmitPrivacyZoneMarkerWhenCenterInsideFrame() {
        val hexInsideRadius = HexId(0x8a1f1d481707fffL)
        val hexInsideBuffer = HexId(0x8a1f1d481717fffL)
        val hexNorth = HexId(0x8a1f1d481727fffL)
        val hexSouth = HexId(0x8a1f1d481737fffL)
        val hexWest = HexId(0x8a1f1d481747fffL)
        val hexEast = HexId(0x8a1f1d481757fffL)

        // Active HOME Privacy Zone with jittered effectiveCenter = (55.7505, 37.6105), radius 500m (+100m buffer = 600m).
        val homeZone = PrivacyZone(
            id = UuidV7("0193a5b0-0000-7000-8000-000000000107"),
            name = "Дом",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 55.7500,
            centerLonDeg = 37.6100,
            radiusMeters = 500.0,
            jitterLatDeg = 0.0005,
            jitterLonDeg = 0.0005,
            createdAtMs = 1_000L,
            active = true,
        )

        // Four allowed hexes surround effectiveCenter on N/S/W/E (~2 km away) so the zone center falls squarely inside the frame bbox.
        val coords = mapOf(
            hexInsideRadius to GeoCoordinate(55.7505, 37.6105), // 0 m from effectiveCenter (masked)
            hexInsideBuffer to GeoCoordinate(55.7554, 37.6105), // ~545 m from effectiveCenter (masked by +100m buffer)
            hexNorth to GeoCoordinate(55.7685, 37.6105),        // ~2.0 km N (allowed)
            hexSouth to GeoCoordinate(55.7325, 37.6105),        // ~2.0 km S (allowed)
            hexWest to GeoCoordinate(55.7505, 37.5785),         // ~2.0 km W (allowed)
            hexEast to GeoCoordinate(55.7505, 37.6425),         // ~2.0 km E (allowed)
        )
        val allowedCoords = listOf(hexNorth, hexSouth, hexWest, hexEast).map { coords.getValue(it) }
        assertTrue(
            homeZone.effectiveCenterLatDeg > allowedCoords.minOf { it.latDeg } &&
                homeZone.effectiveCenterLatDeg < allowedCoords.maxOf { it.latDeg } &&
                homeZone.effectiveCenterLonDeg > allowedCoords.minOf { it.lonDeg } &&
                homeZone.effectiveCenterLonDeg < allowedCoords.maxOf { it.lonDeg },
            "Fixture invariant: active privacy zone effectiveCenter must lie strictly inside the allowed hexes bbox",
        )

        val adjacency = mapOf(
            hexInsideRadius to listOf(hexInsideRadius),
            hexInsideBuffer to listOf(hexInsideBuffer),
            hexNorth to listOf(hexNorth, hexEast),
            hexEast to listOf(hexEast, hexNorth),
            hexSouth to listOf(hexSouth),
            hexWest to listOf(hexWest),
        )
        val neighborResolver = HexNeighborResolver { cell -> adjacency[cell].orEmpty() }
        val unlockedHexes = coords.keys.mapIndexed { index, id ->
            Hex(id = id, firstUnlockedAtMs = 1_000L + index, provenanceBitmask = Hex.PROVENANCE_NATIVE_GPS)
        }.toSet()
        val pack = RegionPack(
            packId = "ru-mow-moscow",
            name = "Москва",
            sizeBytes = 94L * 1024L * 1024L,
            packVersion = "v1",
            graphEpochId = "moscow-2026",
            hexDenominatorVersion = 1,
            valhallaTileIds = emptyList(),
            totalRideableHexCount = 24L,
            isDownloaded = true,
            isHomePack = true,
        )
        val evaluation = TerritoryMilestoneEvaluator.evaluateAchievements(
            unlockedHexes = unlockedHexes,
            neighborResolver = neighborResolver,
            regionPacks = listOf(
                RegionPackExplorationProgress.fromUnlockedHexes(pack, unlockedHexes, isActivePack = true),
            ),
            completedQuestsCount = 1,
        )

        val spec = MilestonePostcardLayout.buildSpec(
            regionName = "Москва",
            evaluation = evaluation,
            unlockedHexes = unlockedHexes,
            activePrivacyZones = listOf(homeZone),
            hexCenterResolver = { coords[it] },
            neighborResolver = neighborResolver,
        )

        // 1) Projection & filtering: both protected hexes excluded, all 4 surrounding allowed hexes kept,
        //    and no projected dot lands near the projected zone center at the middle of the map frame (540, 748).
        assertTrue(spec.showPrivacyZoneChip)
        assertEquals("ДОМ СКРЫТ", spec.headerBadgeText)
        assertEquals(2, spec.constellation.maskedOutHexCount)
        assertEquals(4, spec.constellation.dots.size)
        val frameCenterX = 64f + (PostcardGeometryLayout.POSTCARD_WIDTH_PX - 128f) * 0.5f
        val frameCenterY = 176f + 1144f * 0.5f
        assertTrue(
            spec.constellation.dots.all { dot ->
                hypot((dot.x - frameCenterX).toDouble(), (dot.y - frameCenterY).toDouble()) > 150.0
            },
            "All surviving allowed hexes must remain outside the central masked zone area",
        )
        val expectedHexPathDraws = spec.constellation.dots.sumOf { dot -> if (dot.isLargestIsland) 2 else 1 }

        // 2) Protected Compose preview path: drawMilestonePreviewCanvas must draw 0 circles (no privacy zone marker)
        //    while drawing the grid and all 4 surviving allowed hexes.
        var composeCircles = 0
        var composePaths = 0
        var composeLines = 0
        val recordingComposeCanvas = Proxy.newProxyInstance(
            ComposeCanvas::class.java.classLoader,
            arrayOf(ComposeCanvas::class.java),
        ) { _, method, _ ->
            when {
                method.name.startsWith("drawCircle") -> composeCircles += 1
                method.name.startsWith("drawPath") -> composePaths += 1
                method.name.startsWith("drawLine") -> composeLines += 1
            }
            Unit
        } as ComposeCanvas

        val previewTheme = TvTheme.AtlasLight
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = recordingComposeCanvas,
            size = Size(952f, 1144f),
        ) {
            drawMilestonePreviewCanvas(
                spec = spec,
                gridColor = previewTheme.colors.borderSeparator,
                corridorColor = previewTheme.mapFog.plannedRoute,
                amberColor = previewTheme.colors.accentSecondary,
                haloColor = previewTheme.colors.inkInverse,
            )
        }
        assertEquals(12, composeLines, "Protected Compose preview must render the 6x8 topo grid")
        assertEquals(expectedHexPathDraws, composePaths, "Protected Compose preview must preserve all allowed hexes")

        // 3) Exported 1080x1920 PNG path: AndroidPostcardRenderer.drawMilestonePostcard must draw 0 circles
        //    while preserving all 4 allowed hexes and the honest "ДОМ СКРЫТ" chip.
        val pngCircles = mutableListOf<Triple<Float, Float, Float>>()
        var pngPaths = 0
        var pngLines = 0
        val pngTexts = mutableListOf<String>()
        val recordingPngCanvas = object : AndroidCanvas() {
            override fun drawCircle(cx: Float, cy: Float, radius: Float, paint: AndroidPaint) {
                pngCircles += Triple(cx, cy, radius)
            }

            override fun drawPath(path: AndroidPath, paint: AndroidPaint) {
                pngPaths += 1
            }

            override fun drawLine(startX: Float, startY: Float, stopX: Float, stopY: Float, paint: AndroidPaint) {
                pngLines += 1
            }

            override fun drawText(text: String, x: Float, y: Float, paint: AndroidPaint) {
                pngTexts += text
            }
        }
        val mapRect = RectF(
            64f,
            176f,
            (PostcardGeometryLayout.POSTCARD_WIDTH_PX - 64).toFloat(),
            1320f,
        )
        AndroidPostcardRenderer.drawMilestonePostcard(
            canvas = recordingPngCanvas,
            width = PostcardGeometryLayout.POSTCARD_WIDTH_PX.toFloat(),
            height = PostcardGeometryLayout.POSTCARD_HEIGHT_PX.toFloat(),
            mapRect = mapRect,
            spec = spec,
            palette = PostcardPalette.fromTheme(TvTheme.AtlasLight),
        )
        assertTrue(
            composeCircles == 0 && pngCircles.isEmpty(),
            "Privacy zone marker circle leaked into milestone postcard: composeCircles=$composeCircles, pngCircles=$pngCircles",
        )
        assertEquals(12, pngLines, "Exported milestone PNG must render the 6x8 topo grid")
        assertEquals(expectedHexPathDraws, pngPaths, "Exported milestone PNG must preserve all allowed hexes")
        assertTrue(pngTexts.contains("ДОМ СКРЫТ"), "Exported milestone PNG must retain honest privacy chip text")
        assertTrue(pngTexts.contains("TRAVERSE · ВЕХА АТЛАСА"), "Exported milestone PNG must render full postcard header")
    }

    @Test
    fun startRideIntentCarriesPlannedRouteQuestIdAndUnlocksQuestsCompletedPillar() = runBlocking {
        val tempRoot = Files.createTempDirectory("traverse-pr6-quest-").toFile()
        try {
            val clock = Clock { 1_760_000_000_000L }
            val idGen = UuidV7Generator(clock)
            val riderId = idGen.next()
            val bikeId = idGen.next()
            val routeId = idGen.next()
            val plannedRoute = Route(
                id = routeId,
                name = "Квест: Центр",
                encodedPolyline = "_p~iF~ps|U_ulLnnqC",
                distanceMeters = 1_500.0,
                createdAtMs = 1_760_000_000_000L,
            )

            val questIntent = TraVerseUiProjector.buildStartRideIntent(
                riderId = riderId,
                bikeId = bikeId,
                plannedRoute = plannedRoute,
                title = "Квест: Центр",
            )
            assertEquals(routeId, questIntent.questId)

            val freeRideIntent = TraVerseUiProjector.buildStartRideIntent(
                riderId = riderId,
                bikeId = bikeId,
                plannedRoute = null,
                title = "Свободный заезд",
            )
            assertEquals(null, freeRideIntent.questId)

            val (repo, closeDb) = openTestStorage(tempRoot)
            try {
                val rideId = idGen.next()
                val cell = HexId(0x8a1f1d481707fffL)
                val startRes8 = HexId(0x881f1d4817fffffL)
                val ride = Ride(
                    id = rideId,
                    riderId = riderId,
                    bikeId = null,
                    questId = questIntent.questId,
                    title = questIntent.title,
                    startedAtMs = 1_760_000_000_000L,
                    endedAtMs = 1_760_000_600_000L,
                    distanceMeters = 1_500.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(cell),
                    res7FilterHexIds = setOf(HexId(0x871f1d481ffffffL)),
                    provenance = RideProvenance(
                        sourceProvider = SourceProvider.NATIVE_GPS,
                        integrityFlag = IntegrityFlag.CLEAN,
                        socialVisibilityEligible = true,
                    ),
                    track = Track(
                        id = idGen.next(),
                        rideId = rideId,
                        segments = listOf(
                            TrackSegment(
                                index = 0,
                                points = listOf(
                                    TrackPoint(55.75, 37.61, 1_760_000_000_000L),
                                    TrackPoint(55.76, 37.62, 1_760_000_600_000L),
                                ),
                            ),
                        ),
                    ),
                )
                repo.saveRide(ride)
                val completedQuests = repo.getMainRidesOnly().count { it.questId != null }
                assertEquals(1, completedQuests)

                val evaluation = TerritoryMilestoneEvaluator.evaluateAchievements(
                    unlockedHexes = setOf(Hex(cell, 1_760_000_600_000L, Hex.PROVENANCE_NATIVE_GPS)),
                    neighborResolver = HexNeighborResolver { listOf(it) },
                    completedQuestsCount = completedQuests,
                )
                val quest1 = evaluation.achievements.first { it.code == "QUESTS_COMPLETED_1" }
                assertTrue(quest1.isUnlocked, "QUESTS_COMPLETED_1 must unlock after completing a ride started from a planned quest")
                assertEquals(1, quest1.currentValue)
            } finally {
                closeDb()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun crossRegionHexesDoNotInflateActivePackMasteryAndNewChapterRequiresRealHexesInBothPacks() = runBlocking {
        val moscowHexes = (1L..5L).map { HexId(0x8a1100000000000L + it) }.toSet()
        val spbHexes = (1L..2L).map { HexId(0x8a2200000000000L + it) }.toSet()
        val spbHkOnlyHex = HexId(0x8a2200000000099L)

        val spbPack = RegionPack(
            packId = "ru-spe-spb",
            name = "Санкт-Петербург",
            sizeBytes = 60L * 1024L * 1024L,
            packVersion = "v1",
            graphEpochId = "spb-2026",
            hexDenominatorVersion = 1,
            valhallaTileIds = emptyList(),
            totalRideableHexCount = 10L,
            isDownloaded = true,
            isHomePack = true,
        )
        val moscowPack = RegionPack(
            packId = "ru-mow-moscow",
            name = "Москва",
            sizeBytes = 94L * 1024L * 1024L,
            packVersion = "v1",
            graphEpochId = "moscow-2026",
            hexDenominatorVersion = 1,
            valhallaTileIds = emptyList(),
            totalRideableHexCount = 10L,
            isDownloaded = true,
            isHomePack = false,
        )
        val tvhxIndexByPack = mapOf(
            spbPack.packId to (spbHexes + spbHkOnlyHex),
            moscowPack.packId to moscowHexes,
        )

        // Scenario A: 2 installed packs, but shareable hexes exist ONLY in Moscow (active pack is SPb).
        val moscowOnlyUnlocked = (moscowHexes.map { Hex(it, 1_000L, Hex.PROVENANCE_NATIVE_GPS) } +
            Hex(spbHkOnlyHex, 2_000L, Hex.PROVENANCE_APPLE_HEALTHKIT)).toSet()
        val progressA = TraVerseUiProjector.buildRegionPackExplorationProgress(
            regionPacks = listOf(spbPack, moscowPack),
            activePackId = spbPack.packId,
            unlockedHexes = moscowOnlyUnlocked,
            countInPackHexIndex = { packId, shareableIds ->
                tvhxIndexByPack[packId]?.let { packSet -> shareableIds.count { it in packSet } }
            },
        )
        val evalA = TerritoryMilestoneEvaluator.evaluateAchievements(
            unlockedHexes = moscowOnlyUnlocked,
            neighborResolver = HexNeighborResolver { listOf(it) },
            regionPacks = progressA,
        )
        assertEquals(0.0, evalA.activePackMasteryPercent, 0.001, "Moscow hexes and HealthKit-only SPb hexes must NEVER inflate SPb mastery %")
        assertEquals(1, evalA.exploredPackCount)
        assertFalse(
            evalA.achievements.first { it.code == TerritoryMilestoneEvaluator.CODE_NEW_CHAPTER }.isUnlocked,
            "NEW_CHAPTER must stay locked when 2 packs are downloaded but only 1 has shareable hexes",
        )

        // Scenario B: real shareable hexes in BOTH SPb (2/10 = 20%) and Moscow (5/10 = 50%).
        val bothUnlocked = (moscowOnlyUnlocked + spbHexes.map { Hex(it, 3_000L, Hex.PROVENANCE_NATIVE_GPS) }).toSet()
        val progressB = TraVerseUiProjector.buildRegionPackExplorationProgress(
            regionPacks = listOf(spbPack, moscowPack),
            activePackId = spbPack.packId,
            unlockedHexes = bothUnlocked,
            countInPackHexIndex = { packId, shareableIds ->
                tvhxIndexByPack[packId]?.let { packSet -> shareableIds.count { it in packSet } }
            },
        )
        val evalB = TerritoryMilestoneEvaluator.evaluateAchievements(
            unlockedHexes = bothUnlocked,
            neighborResolver = HexNeighborResolver { listOf(it) },
            regionPacks = progressB,
        )
        assertEquals(20.0, evalB.activePackMasteryPercent, 0.001, "SPb mastery must count strictly 2/10 SPb hexes (not 7/10)")
        assertFalse(evalB.achievements.first { it.code == "REGION_MASTERY_25" }.isUnlocked)
        assertEquals(2, evalB.exploredPackCount)
        assertTrue(
            evalB.achievements.first { it.code == TerritoryMilestoneEvaluator.CODE_NEW_CHAPTER }.isUnlocked,
            "NEW_CHAPTER must unlock when >= 2 installed packs have real shareable hexes",
        )

        // Scenario C: bbox fallback when hex_index.bin.zst is absent still rejects cross-city hexes.
        val spbBBox = RegionPackCatalogBBox(minLon = 29.5, minLat = 59.7, maxLon = 30.8, maxLat = 60.2)
        val moscowBBox = RegionPackCatalogBBox(minLon = 37.0, minLat = 55.4, maxLon = 38.2, maxLat = 56.1)
        val progressBBoxFallback = TraVerseUiProjector.buildRegionPackExplorationProgress(
            regionPacks = listOf(spbPack, moscowPack),
            activePackId = spbPack.packId,
            unlockedHexes = moscowOnlyUnlocked,
            countInPackHexIndex = { _, _ -> null },
            packBBoxResolver = { id -> if (id == spbPack.packId) spbBBox else moscowBBox },
            hexCenterResolver = { hex ->
                if (hex in moscowHexes) GeoCoordinate(55.75, 37.61) else GeoCoordinate(59.93, 30.33)
            },
        )
        assertEquals(0L, progressBBoxFallback.first { it.packId == spbPack.packId }.unlockedShareableHexCount)
        assertEquals(5L, progressBBoxFallback.first { it.packId == moscowPack.packId }.unlockedShareableHexCount)

        // Scenario D: deleted pack tombstone (isDownloaded = false) is ignored and never selected as active.
        val deletedMoscow = moscowPack.copy(isDownloaded = false)
        val progressWithDeleted = TraVerseUiProjector.buildRegionPackExplorationProgress(
            regionPacks = listOf(deletedMoscow, spbPack),
            activePackId = null,
            unlockedHexes = bothUnlocked,
            countInPackHexIndex = { packId, shareableIds ->
                tvhxIndexByPack[packId]?.let { packSet -> shareableIds.count { it in packSet } }
            },
        )
        assertEquals(1, progressWithDeleted.size)
        assertEquals(spbPack.packId, progressWithDeleted.single().packId)
        assertTrue(progressWithDeleted.single().isActivePack)
    }
}
