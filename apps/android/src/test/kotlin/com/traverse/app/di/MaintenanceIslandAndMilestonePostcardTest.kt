package com.traverse.app.di

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.traverse.app.ui.io.MilestonePostcardLayout
import com.traverse.app.ui.io.PostcardGeometryLayout
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.territory.AchievementPillar
import com.traverse.domain.territory.HexNeighborResolver
import com.traverse.domain.territory.RegionPackExplorationProgress
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
import com.traverse.storage.StorageRepository
import com.traverse.storage.backup.AtlasBackupService
import com.traverse.storage.backup.JvmZipArchiveCodec
import com.traverse.storage.db.cache.UnlockedHexCacheDatabase
import com.traverse.storage.db.hk.HealthKitDatabase
import com.traverse.storage.db.main.MainDatabase
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.Properties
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
}
