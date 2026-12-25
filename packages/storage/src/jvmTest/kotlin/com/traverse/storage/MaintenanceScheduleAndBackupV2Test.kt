package com.traverse.storage

import app.cash.sqldelight.db.QueryResult
import com.traverse.domain.model.Bike
import com.traverse.domain.model.HexId
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.storage.backup.AtlasBackupManifest
import com.traverse.storage.backup.AtlasBackupSecurityException
import com.traverse.storage.backup.AtlasBackupService
import com.traverse.storage.backup.JvmZipArchiveCodec
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MaintenanceScheduleAndBackupV2Test {
    private val rng = Random(2026)
    private val codec = JvmZipArchiveCodec()

    private fun id(ts: Long): UuidV7 = UuidV7.generate(ts, rng)

    private fun bike(ts: Long, name: String, primary: Boolean = false): Bike = Bike(
        id = id(ts),
        name = name,
        brand = "Canyon",
        model = "Grizl",
        isPrimary = primary,
        cumulativeDistanceMeters = 100.0,
        createdAtMs = ts,
    )

    private fun rawZip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.encodeToByteArray())
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun maintenanceScheduleCrudNegativeOffsetCascadeAndBikeUpdatePreservation() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bikeA = bike(1_765_000_000_000L, "Gravel A", primary = true)
            val bikeB = bike(1_765_000_000_100L, "Road B", primary = false)
            repo.saveBike(bikeA)
            repo.saveBike(bikeB)

            // Negative last_serviced_odometer_meters (#173 P1-3: 180 km initial wear on 0.1 km bike -> -179.9 km)
            val chainA = MaintenanceSchedule(
                id = id(1_765_000_001_000L),
                bikeId = bikeA.id,
                componentName = "Смазка цепи",
                intervalMeters = 300_000.0,
                intervalDays = 30,
                lastServicedAtMs = 1_765_000_000_500L,
                lastServicedOdometerMeters = -179_900.0,
            )
            val padsA = MaintenanceSchedule(
                id = id(1_765_000_001_100L),
                bikeId = bikeA.id,
                componentName = "Тормозные колодки",
                intervalMeters = 1_500_000.0,
                intervalDays = null,
                lastServicedAtMs = null,
                lastServicedOdometerMeters = 0.0,
            )
            val chainB = MaintenanceSchedule(
                id = id(1_765_000_001_200L),
                bikeId = bikeB.id,
                componentName = "Цепь шоссе",
                intervalMeters = 400_000.0,
                intervalDays = 60,
                lastServicedAtMs = 1_765_000_000_900L,
                lastServicedOdometerMeters = 12_500.0,
            )

            repo.saveMaintenanceSchedule(chainA)
            repo.saveMaintenanceSchedule(padsA)
            repo.saveMaintenanceSchedule(chainB)

            assertEquals(3, repo.getAllMaintenanceSchedules().size)
            assertEquals(setOf(chainA, padsA), repo.getMaintenanceSchedulesForBike(bikeA.id).toSet())
            assertEquals(listOf(chainB), repo.getMaintenanceSchedulesForBike(bikeB.id))

            // Upsert updates existing schedule cleanly and preserves negative odometer offset
            val updatedChainA = chainA.copy(
                intervalMeters = 350_000.0,
                lastServicedOdometerMeters = -210_000.0,
            )
            repo.saveMaintenanceSchedule(updatedChainA)
            val reloadedChainA = repo.getMaintenanceSchedulesForBike(bikeA.id).single { it.id == chainA.id }
            assertEquals(-210_000.0, reloadedChainA.lastServicedOdometerMeters, 1e-6)
            assertEquals(350_000.0, reloadedChainA.intervalMeters)

            // Updating bikeA via saveBike MUST NOT trigger ON DELETE CASCADE on its maintenance schedules
            repo.saveBike(bikeA.copy(name = "Gravel A Renamed", cumulativeDistanceMeters = 15_000.0))
            assertEquals(setOf(updatedChainA, padsA), repo.getMaintenanceSchedulesForBike(bikeA.id).toSet())

            // Single schedule delete returns true once, then false
            assertTrue(repo.deleteMaintenanceSchedule(padsA.id))
            assertFalse(repo.deleteMaintenanceSchedule(padsA.id))
            assertEquals(listOf(updatedChainA), repo.getMaintenanceSchedulesForBike(bikeA.id))

            // Foreign key rejects schedule for unknown bike
            val orphanSchedule = MaintenanceSchedule(
                id = id(1_765_000_002_000L),
                bikeId = id(1_765_000_002_100L),
                componentName = "Orphan",
                intervalMeters = 300_000.0,
            )
            assertFails { repo.saveMaintenanceSchedule(orphanSchedule) }

            // Deleting bikeA cascades and removes bikeA's schedules while leaving bikeB's schedule intact
            assertTrue(repo.deleteBike(bikeA.id))
            assertTrue(repo.getMaintenanceSchedulesForBike(bikeA.id).isEmpty())
            assertEquals(listOf(chainB), repo.getAllMaintenanceSchedules())

            // deleteMaintenanceSchedulesForBike clears bikeB schedules without deleting bikeB
            repo.deleteMaintenanceSchedulesForBike(bikeB.id)
            assertTrue(repo.getAllMaintenanceSchedules().isEmpty())
            assertEquals(bikeB, repo.getBikeById(bikeB.id))
        }
    }

    @Test
    fun liveMigrationFromV1DatabaseUpgradesToV2AndSupportsMaintenanceSchedules() = runTest {
        val v1SchemaDb = Paths.get("src/commonMain/sqldelight/main/databases/1.db")
        assertTrue(Files.exists(v1SchemaDb), "Expected checked-in 1.db at $v1SchemaDb")

        val tmpDir = Files.createTempDirectory("traverse-sqldelight-v1-to-v2")
        try {
            val mainDbFile = tmpDir.resolve("main.sqlite")
            Files.copy(v1SchemaDb, mainDbFile, StandardCopyOption.REPLACE_EXISTING)
            val mainUrl = "jdbc:sqlite:$mainDbFile"
            val hkUrl = "jdbc:sqlite:${tmpDir.resolve("hk.sqlite")}"
            val cacheUrl = "jdbc:sqlite:${tmpDir.resolve("cache.sqlite")}"

            // Ensure v1 database starts at PRAGMA user_version = 1 (matching real v1.0.0 devices)
            java.sql.DriverManager.getConnection(mainUrl).use { conn ->
                conn.createStatement().use { st ->
                    st.execute("PRAGMA user_version = 1;")
                }
            }

            JvmStorageFactory.create(mainUrl, hkUrl, cacheUrl).use { bundle ->
                val userVersion = bundle.mainDriver.executeQuery(
                    identifier = null,
                    sql = "PRAGMA user_version;",
                    mapper = { cursor ->
                        assertTrue(cursor.next().value)
                        QueryResult.Value(cursor.getLong(0))
                    },
                    parameters = 0,
                ).value
                assertEquals(4L, userVersion)

                val testBike = bike(1_765_000_010_000L, "Migrated Bike", primary = true)
                val schedule = MaintenanceSchedule(
                    id = id(1_765_000_010_100L),
                    bikeId = testBike.id,
                    componentName = "Цепь",
                    intervalMeters = 300_000.0,
                    lastServicedOdometerMeters = -50_000.0,
                )
                bundle.repository.saveBike(testBike)
                bundle.repository.saveMaintenanceSchedule(schedule)
                assertEquals(listOf(schedule), bundle.repository.getAllMaintenanceSchedules())
            }
        } finally {
            tmpDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun restoreAcceptsRealV1GoldenArchivesWithoutMaintenanceSchedules() = runTest {
        val fixtures = listOf(
            "/atlas/android.zip" to 2,
            "/atlas/ios.zip" to 1,
        )

        for ((resourcePath, expectedRideCount) in fixtures) {
            val zip = requireNotNull(javaClass.getResourceAsStream(resourcePath)) {
                "Missing golden v1 fixture: $resourcePath"
            }.use { it.readBytes() }

            val decodedManifest = AtlasBackupService.BACKUP_JSON.decodeFromString<AtlasBackupManifest>(
                codec.decode(zip).getValue(AtlasBackupService.ENTRY_MANIFEST).decodeToString(),
            )
            assertEquals(1, decodedManifest.formatVersion)
            assertEquals(0, decodedManifest.maintenanceScheduleCount)

            JvmStorageFactory.createInMemory().use { bundle ->
                val service = AtlasBackupService(bundle.repository, codec)
                val summary = service.restoreBackupZip(zip)
                assertEquals(expectedRideCount, summary.restoredRides, "Ride count mismatch for $resourcePath")
                assertEquals(0, summary.restoredMaintenanceSchedules, "v1 fixture must restore 0 schedules")
                assertTrue(bundle.repository.getAllMaintenanceSchedules().isEmpty())
                assertTrue(bundle.repository.getHealthKitRidesOnly().isEmpty())
            }
        }
    }

    @Test
    fun backupV2RoundTripIdempotencyPreserveLocalZeroHealthKitPhiAndOrphanFiltering() = runTest {
        val riderId = id(1_765_000_020_000L)
        val bike1 = bike(1_765_000_020_100L, "Gravel Backup", primary = true)
        val sched1 = MaintenanceSchedule(
            id = id(1_765_000_020_200L),
            bikeId = bike1.id,
            componentName = "Смазка цепи",
            intervalMeters = 300_000.0,
            intervalDays = 30,
            lastServicedAtMs = 1_765_000_020_150L,
            lastServicedOdometerMeters = -120_000.0,
        )
        val sched2 = MaintenanceSchedule(
            id = id(1_765_000_020_300L),
            bikeId = bike1.id,
            componentName = "Колодки",
            intervalMeters = 1_500_000.0,
            lastServicedOdometerMeters = 0.0,
        )
        val hkRideId = id(1_765_000_020_400L)
        val hkRide = Ride(
            id = hkRideId,
            riderId = riderId,
            bikeId = bike1.id,
            title = "HK PHI Workout",
            startedAtMs = 1_765_000_020_400L,
            endedAtMs = 1_765_000_021_400L,
            distanceMeters = 9_000.0,
            startH3Res8 = HexId(0x881f1d4a89fffffL),
            unlockedHexIds = setOf(HexId(99_001L)),
            provenance = RideProvenance(
                sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                externalSourceBundleId = "com.apple.health",
            ),
        )

        val v2BackupZip = JvmStorageFactory.createInMemory().use { src ->
            val repo = src.repository
            repo.saveBike(bike1)
            repo.saveMaintenanceSchedule(sched1)
            repo.saveMaintenanceSchedule(sched2)
            repo.saveRide(hkRide)

            // Deleting HealthKit data must never touch maintenance_schedules
            val zip = AtlasBackupService(repo, codec).exportBackupZip(exportedAtMs = 1_765_000_030_000L)
            repo.deleteAllHealthKitData()
            assertEquals(setOf(sched1, sched2), repo.getAllMaintenanceSchedules().toSet())
            zip
        }

        // Verify current manifest, maintenance_schedules.json entry, and 0 HealthKit PHI
        val decoded = codec.decode(v2BackupZip)
        assertTrue(AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULES in decoded)
        val manifest = AtlasBackupService.BACKUP_JSON.decodeFromString<AtlasBackupManifest>(
            decoded.getValue(AtlasBackupService.ENTRY_MANIFEST).decodeToString(),
        )
        assertEquals(AtlasBackupManifest.CURRENT_FORMAT_VERSION, manifest.formatVersion)
        assertEquals(4, manifest.formatVersion)
        assertEquals(2, manifest.maintenanceScheduleCount)
        val allPayloadText = decoded.values.joinToString("\n") { it.decodeToString() }
        assertFalse("APPLE_HEALTHKIT" in allPayloadText)
        assertFalse(hkRideId.value in allPayloadText)

        // Restore into empty DB + verify idempotency
        JvmStorageFactory.createInMemory().use { target ->
            val service = AtlasBackupService(target.repository, codec)
            val s1 = service.restoreBackupZip(v2BackupZip)
            assertEquals(2, s1.restoredMaintenanceSchedules)
            assertEquals(setOf(sched1, sched2), target.repository.getAllMaintenanceSchedules().toSet())

            val s2 = service.restoreBackupZip(v2BackupZip)
            assertEquals(s1, s2)
            assertEquals(setOf(sched1, sched2), target.repository.getAllMaintenanceSchedules().toSet())
        }

        // Restore with preserveLocal = true preserves locally edited sched1 while restoring missing sched2
        JvmStorageFactory.createInMemory().use { localTarget ->
            val localRepo = localTarget.repository
            localRepo.saveBike(bike1)
            val locallyEditedSched1 = sched1.copy(
                componentName = "Локальная правка цепи",
                lastServicedOdometerMeters = -250_000.0,
            )
            localRepo.saveMaintenanceSchedule(locallyEditedSched1)

            val service = AtlasBackupService(localRepo, codec)
            val summary = service.restoreBackupZip(v2BackupZip, preserveLocal = true)
            assertEquals(1, summary.restoredMaintenanceSchedules)
            val restoredMap = localRepo.getAllMaintenanceSchedules().associateBy { it.id }
            assertEquals(setOf(sched1.id, sched2.id), restoredMap.keys)
            assertEquals(locallyEditedSched1, restoredMap.getValue(sched1.id))
            assertEquals(sched2, restoredMap.getValue(sched2.id))
        }

        // Crafted v2 archive with an orphan schedule (unknown bikeId) filters it safely without FK crash
        val orphanSchedule = MaintenanceSchedule(
            id = id(1_765_000_040_000L),
            bikeId = id(1_765_000_040_100L),
            componentName = "Orphan Component",
            intervalMeters = 500_000.0,
        )
        val archiveWithOrphan = rawZip(
            AtlasBackupService.ENTRY_MANIFEST to AtlasBackupService.BACKUP_JSON.encodeToString(
                AtlasBackupManifest(
                    formatVersion = 2,
                    exportedAtMs = 1_765_000_040_200L,
                    rideCount = 0,
                    bikeCount = 1,
                    privacyZoneCount = 0,
                    regionPackCount = 0,
                    maintenanceScheduleCount = 2,
                ),
            ),
            AtlasBackupService.ENTRY_BIKES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(bike1)),
            AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULES to
                AtlasBackupService.BACKUP_JSON.encodeToString(listOf(sched1, orphanSchedule)),
            AtlasBackupService.ENTRY_RIDES to "[]",
        )
        JvmStorageFactory.createInMemory().use { orphanTarget ->
            val summary = AtlasBackupService(orphanTarget.repository, codec).restoreBackupZip(archiveWithOrphan)
            assertEquals(1, summary.restoredMaintenanceSchedules)
            assertEquals(listOf(sched1), orphanTarget.repository.getAllMaintenanceSchedules())
        }
    }

    @Test
    fun backupRestoreRejectsInvalidFormatVersionCountMismatchAndV1ScheduleSmuggling() = runTest {
        val bike1 = bike(1_765_000_050_000L, "Validation Bike", primary = true)
        val sched1 = MaintenanceSchedule(
            id = id(1_765_000_050_100L),
            bikeId = bike1.id,
            componentName = "Chain",
            intervalMeters = 300_000.0,
        )

        JvmStorageFactory.createInMemory().use { bundle ->
            val service = AtlasBackupService(bundle.repository, codec)

            // Unsupported formatVersion 0 and 4
            for (badVersion in listOf(0, AtlasBackupManifest.CURRENT_FORMAT_VERSION + 1)) {
                val badVersionZip = rawZip(
                    AtlasBackupService.ENTRY_MANIFEST to
                        """{"formatVersion":$badVersion,"exportedAtMs":1000,"includesHealthKitData":false,"rideCount":0,"bikeCount":0,"privacyZoneCount":0,"regionPackCount":0,"maintenanceScheduleCount":0}""",
                )
                assertFailsWith<IllegalArgumentException>(
                    message = "Expected rejection for formatVersion=$badVersion",
                ) {
                    service.restoreBackupZip(badVersionZip)
                }
            }

            // v2 count mismatch (manifest says 2, entry contains 1)
            val countMismatchZip = rawZip(
                AtlasBackupService.ENTRY_MANIFEST to
                    """{"formatVersion":2,"exportedAtMs":1000,"includesHealthKitData":false,"rideCount":0,"bikeCount":1,"privacyZoneCount":0,"regionPackCount":0,"maintenanceScheduleCount":2}""",
                AtlasBackupService.ENTRY_BIKES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(bike1)),
                AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULES to
                    AtlasBackupService.BACKUP_JSON.encodeToString(listOf(sched1)),
                AtlasBackupService.ENTRY_RIDES to "[]",
            )
            assertFailsWith<AtlasBackupSecurityException> {
                service.restoreBackupZip(countMismatchZip)
            }

            // v2 missing maintenance_schedules.json when manifest declares maintenanceScheduleCount = 1
            val missingEntryZip = rawZip(
                AtlasBackupService.ENTRY_MANIFEST to
                    """{"formatVersion":2,"exportedAtMs":1000,"includesHealthKitData":false,"rideCount":0,"bikeCount":1,"privacyZoneCount":0,"regionPackCount":0,"maintenanceScheduleCount":1}""",
                AtlasBackupService.ENTRY_BIKES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(bike1)),
                AtlasBackupService.ENTRY_RIDES to "[]",
            )
            assertFailsWith<AtlasBackupSecurityException> {
                service.restoreBackupZip(missingEntryZip)
            }

            // v1 archive smuggling maintenance_schedules.json must be rejected
            val v1SmuggleZip = rawZip(
                AtlasBackupService.ENTRY_MANIFEST to
                    """{"formatVersion":1,"exportedAtMs":1000,"includesHealthKitData":false,"rideCount":0,"bikeCount":1,"privacyZoneCount":0,"regionPackCount":0}""",
                AtlasBackupService.ENTRY_BIKES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(bike1)),
                AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULES to
                    AtlasBackupService.BACKUP_JSON.encodeToString(listOf(sched1)),
                AtlasBackupService.ENTRY_RIDES to "[]",
            )
            assertFailsWith<AtlasBackupSecurityException> {
                service.restoreBackupZip(v1SmuggleZip)
            }
        }
    }
}
