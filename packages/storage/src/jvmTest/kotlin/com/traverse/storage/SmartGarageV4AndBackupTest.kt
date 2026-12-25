package com.traverse.storage

import app.cash.sqldelight.db.QueryResult
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.Bike
import com.traverse.domain.model.HexId
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.storage.backup.AtlasBackupManifest
import com.traverse.storage.backup.AtlasBackupSecurityException
import com.traverse.storage.backup.AtlasBackupService
import com.traverse.storage.backup.JvmZipArchiveCodec
import com.traverse.storage.backup.Sha256
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SmartGarageV4AndBackupTest {
    private val rng = Random(20262203)
    private val codec = JvmZipArchiveCodec()
    private val riderId = UuidV7.generate(1_766_000_000_000L, rng)
    private val startCell = HexId(0x881f1d4a89fffffL)
    private val res7Cell = HexId(0x871f1d4a8ffffffL)

    private fun id(ts: Long): UuidV7 = UuidV7.generate(ts, rng)

    private fun jvmSha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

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

    private fun sampleBike(ts: Long, name: String, distanceMeters: Double = 45_000.0): Bike = Bike(
        id = id(ts),
        name = name,
        brand = "Canyon",
        model = "Grail",
        isPrimary = true,
        cumulativeDistanceMeters = distanceMeters,
        createdAtMs = ts,
    )

    private fun sampleRide(
        provider: SourceProvider,
        startMs: Long,
        bikeId: UuidV7? = null,
        title: String? = "Gravel Loop",
        distanceMeters: Double = 18_500.0,
    ): Ride {
        val rideId = id(startMs)
        return Ride(
            id = rideId,
            riderId = riderId,
            bikeId = bikeId,
            title = title,
            startedAtMs = startMs,
            endedAtMs = startMs + 3_000_000L,
            distanceMeters = distanceMeters,
            startH3Res8 = startCell,
            unlockedHexIds = setOf(HexId(0x8a1f1d48a4b7fffL)),
            res7FilterHexIds = setOf(res7Cell),
            track = Track(
                id = id(startMs + 1L),
                rideId = rideId,
                segments = listOf(
                    TrackSegment(
                        index = 0,
                        points = listOf(
                            TrackPoint(55.7512, 37.6184, startMs, altitudeMeters = 145.0),
                            TrackPoint(55.7610, 37.6280, startMs + 3_000_000L, altitudeMeters = 165.0),
                        ),
                    ),
                ),
            ),
            provenance = RideProvenance(
                sourceProvider = provider,
                externalSourceBundleId = if (provider.isHealthKit) "com.apple.health" else null,
            ),
        )
    }

    private fun sampleRoute(id: String = id(1_766_001_000_000L).value): SavedRouteRecord = SavedRouteRecord(
        id = id,
        title = "Krylatskoye Hills",
        regionPackId = "ru-mow-moscow",
        encodedPolyline6 = "y~_tI_~cdF_pR~qS",
        waypointsJson = """[{"lat":55.7558,"lon":37.6173}]""",
        distanceMeters = 28_000.0,
        elevationGainMeters = 340.0,
        estimatedMinutes = 82,
        bikeProfile = "GRAVEL",
        roadPreference = "QUIET_ROADS",
        routeOptimization = "MAX_NEW_HEXES",
        isLoop = true,
        isFavorite = true,
        sourceKind = SavedRouteRecord.SOURCE_USER_PLANNED,
        createdAtMs = 1_766_001_000_000L,
        lastUsedAtMs = 1_766_001_500_000L,
    )

    @Test
    fun pureKotlinSha256MatchesJvmMessageDigestAcrossBoundarySizes() {
        val inputs = listOf(
            ByteArray(0),
            "abc".encodeToByteArray(),
            "a".repeat(55).encodeToByteArray(),
            "a".repeat(56).encodeToByteArray(),
            "a".repeat(63).encodeToByteArray(),
            "a".repeat(64).encodeToByteArray(),
            "a".repeat(65).encodeToByteArray(),
            "b".repeat(128).encodeToByteArray(),
            """{"notes":"Смазал парафином Squirt","presetKind":"CHAIN"}""".encodeToByteArray(),
        )
        for (input in inputs) {
            assertEquals(jvmSha256Hex(input), Sha256.hex(input))
        }
    }

    @Test
    fun liveMigrationFromV3UpgradesToV4PreservesAllDataAnd3SqmIsIdempotent() = runTest {
        val v3SchemaDb = Paths.get("src/commonMain/sqldelight/main/databases/3.db")
        val migrationSqlPath = Paths.get("src/commonMain/sqldelight/main/com/traverse/storage/db/main/3.sqm")
        assertTrue(Files.exists(v3SchemaDb), "Expected checked-in 3.db at $v3SchemaDb")
        assertTrue(Files.exists(migrationSqlPath), "Expected 3.sqm at $migrationSqlPath")

        val migrationSql = Files.readString(migrationSqlPath)
        assertFalse(
            migrationSql.uppercase().contains("ALTER TABLE"),
            "3.sqm MUST NOT use ALTER TABLE (iOS dual-driver idempotency invariant)",
        )

        val tmpDir = Files.createTempDirectory("traverse-sqldelight-v3-to-v4")
        try {
            val mainDbFile = tmpDir.resolve("main.sqlite")
            Files.copy(v3SchemaDb, mainDbFile, StandardCopyOption.REPLACE_EXISTING)
            val mainUrl = "jdbc:sqlite:$mainDbFile"
            val hkUrl = "jdbc:sqlite:${tmpDir.resolve("hk.sqlite")}"
            val cacheUrl = "jdbc:sqlite:${tmpDir.resolve("cache.sqlite")}"

            val existingBikeId = id(1_766_000_000_100L).value
            val existingRideId = id(1_766_000_000_200L).value
            val existingScheduleId = id(1_766_000_000_300L).value
            val existingRouteId = id(1_766_000_000_400L).value

            java.sql.DriverManager.getConnection(mainUrl).use { conn ->
                conn.createStatement().use { st ->
                    st.execute("PRAGMA foreign_keys = ON;")
                    st.execute("PRAGMA user_version = 3;")
                    st.execute(
                        """
                        INSERT INTO bikes(id, name, brand, model, is_primary, cumulative_distance_meters, created_at_ms)
                        VALUES ('$existingBikeId', 'V3 Grail', 'Canyon', 'Grail', 1, 125000.0, 1766000000100);
                        """.trimIndent(),
                    )
                    st.execute(
                        """
                        INSERT INTO maintenance_schedules(
                            id, bike_id, component_name, interval_meters, interval_days,
                            last_serviced_at_ms, last_serviced_odometer_meters
                        ) VALUES ('$existingScheduleId', '$existingBikeId', 'Цепь', 300000.0, NULL, 1766000000150, 90000.0);
                        """.trimIndent(),
                    )
                    st.execute(
                        """
                        INSERT INTO rides(
                            id, rider_id, bike_id, quest_id, title, started_at_ms, ended_at_ms, distance_meters,
                            start_h3_res8, h3_library_version, hex_set_format_version, track_json, source_provider,
                            device_manufacturer, device_model, external_source_id, external_source_bundle_id,
                            integrity_flag, social_visibility_eligible, imported_at_ms
                        ) VALUES (
                            '$existingRideId', '${riderId.value}', '$existingBikeId', NULL, 'Pre-V4 Ride',
                            1766000000200, 1766000003200, 35000.0, ${startCell.raw}, 4, 1, NULL, 'NATIVE_GPS',
                            NULL, NULL, NULL, NULL, 'CLEAN', 1, NULL
                        );
                        """.trimIndent(),
                    )
                    st.execute(
                        """
                        INSERT INTO saved_routes(
                            id, title, region_pack_id, encoded_polyline6, waypoints_json,
                            distance_meters, elevation_gain_meters, estimated_minutes,
                            bike_profile, road_preference, route_optimization,
                            is_loop, is_favorite, source_kind, created_at_ms, last_used_at_ms
                        ) VALUES (
                            '$existingRouteId', 'Pre-V4 Saved Route', 'ru-mow-moscow', 'abc123', '[]',
                            22000.0, 210.0, 65, 'GRAVEL', 'QUIET_ROADS', 'MAX_NEW_HEXES',
                            1, 1, 'USER_PLANNED', 1766000000400, 1766000000500
                        );
                        """.trimIndent(),
                    )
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

                // All existing v3 rows survived migration with zero data loss.
                assertEquals("V3 Grail", bundle.repository.getBikeById(UuidV7(existingBikeId))?.name)
                assertEquals("Pre-V4 Ride", bundle.repository.getRideById(UuidV7(existingRideId))?.title)
                assertEquals(1, bundle.repository.getAllMaintenanceSchedules().size)
                assertEquals("Pre-V4 Saved Route", bundle.repository.getSavedRoute(existingRouteId)?.title)

                // Re-executing every statement in 3.sqm twice must be 100% idempotent (iOS dual-driver safety!).
                val statements = migrationSql.split(';')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                assertEquals(4, statements.size)
                repeat(2) {
                    for (stmt in statements) {
                        bundle.mainDriver.execute(identifier = null, sql = stmt, parameters = 0)
                    }
                }

                // Verify both indexes exist after migration & idempotent re-run.
                for (indexName in listOf(
                    "idx_maintenance_history_bike_serviced",
                    "idx_maintenance_history_schedule",
                )) {
                    val exists = bundle.mainDriver.executeQuery(
                        identifier = null,
                        sql = "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = '$indexName';",
                        mapper = { cursor ->
                            assertTrue(cursor.next().value)
                            QueryResult.Value((cursor.getLong(0) ?: 0L) == 1L)
                        },
                        parameters = 0,
                    ).value
                    assertTrue(exists, "Expected index $indexName after v3 -> v4 migration")
                }

                // Post-migration Smart Garage 2.2 operations succeed against the migrated v3 schedule.
                val meta = MaintenanceScheduleMetaRecord(
                    scheduleId = existingScheduleId,
                    presetKind = "CHAIN",
                    notes = "Waxed chain after v4 upgrade",
                    createdAtMs = 1_766_000_000_900L,
                )
                bundle.repository.upsertMaintenanceScheduleMeta(meta)
                assertEquals(listOf(meta), bundle.repository.listMaintenanceScheduleMetaForBike(existingBikeId))

                val history = bundle.repository.recordMaintenanceServiceAndHistory(
                    historyEntryId = id(1_766_000_001_000L).value,
                    bikeId = existingBikeId,
                    scheduleId = existingScheduleId,
                    componentName = "Цепь",
                    presetKind = "CHAIN",
                    actionLabel = "Смазал",
                    servicedAtMs = 1_766_000_001_000L,
                    backupEligibleOdometerMeters = 125_000.0,
                    notes = "Squirt lube",
                )
                assertEquals(listOf(history), bundle.repository.listMaintenanceHistoryForBike(existingBikeId))
            }
        } finally {
            tmpDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun foreignKeySemanticsScheduleUpdatePreservationCascadeAndSetNull() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bikeA = sampleBike(1_766_002_000_000L, "Gravel A", distanceMeters = 80_000.0)
            val bikeB = sampleBike(1_766_002_000_100L, "Road B", distanceMeters = 40_000.0).copy(isPrimary = false)
            repo.saveBike(bikeA)
            repo.saveBike(bikeB)

            val schedChainA = MaintenanceSchedule(
                id = id(1_766_002_001_000L),
                bikeId = bikeA.id,
                componentName = "Цепь",
                intervalMeters = 300_000.0,
                lastServicedOdometerMeters = 0.0,
            )
            val schedSealantA = MaintenanceSchedule(
                id = id(1_766_002_001_100L),
                bikeId = bikeA.id,
                componentName = "Герметик",
                intervalDays = 90,
                lastServicedAtMs = 1_766_002_000_500L,
            )
            val schedChainB = MaintenanceSchedule(
                id = id(1_766_002_001_200L),
                bikeId = bikeB.id,
                componentName = "Цепь шоссе",
                intervalMeters = 400_000.0,
            )
            repo.saveMaintenanceSchedule(schedChainA)
            repo.saveMaintenanceSchedule(schedSealantA)
            repo.saveMaintenanceSchedule(schedChainB)

            val metaChainA = MaintenanceScheduleMetaRecord(
                scheduleId = schedChainA.id.value,
                presetKind = "CHAIN",
                notes = "KMC X11",
                lastAlertedCycleToken = "0:0",
                createdAtMs = 1_766_002_001_000L,
            )
            val metaSealantA = MaintenanceScheduleMetaRecord(
                scheduleId = schedSealantA.id.value,
                presetKind = "TUBELESS_SEALANT",
                notes = "Stan's 60 ml",
                createdAtMs = 1_766_002_001_100L,
            )
            val metaChainB = MaintenanceScheduleMetaRecord(
                scheduleId = schedChainB.id.value,
                presetKind = "CHAIN",
                notes = "Ultegra",
                createdAtMs = 1_766_002_001_200L,
            )
            repo.upsertMaintenanceScheduleMeta(metaChainA)
            repo.upsertMaintenanceScheduleMeta(metaSealantA)
            repo.upsertMaintenanceScheduleMeta(metaChainB)

            val hChainA = repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-chain-a-1",
                bikeId = bikeA.id.value,
                scheduleId = schedChainA.id.value,
                componentName = "Цепь",
                presetKind = "CHAIN",
                actionLabel = "Смазал",
                servicedAtMs = 1_766_002_100_000L,
                backupEligibleOdometerMeters = 80_000.0,
                notes = "Before rainy ride",
            )
            val hChainB = repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-chain-b-1",
                bikeId = bikeB.id.value,
                scheduleId = schedChainB.id.value,
                componentName = "Цепь шоссе",
                presetKind = "CHAIN",
                actionLabel = "Смазал",
                servicedAtMs = 1_766_002_200_000L,
                backupEligibleOdometerMeters = 40_000.0,
            )

            // Updating an existing schedule via saveMaintenanceSchedule MUST NOT cascade-delete meta
            // or nullify maintenance_history.schedule_id!
            repo.saveMaintenanceSchedule(schedChainA.copy(intervalMeters = 350_000.0, lastServicedAtMs = 1_766_002_100_000L, lastServicedOdometerMeters = 80_000.0))
            assertEquals(
                metaChainA.copy(lastAlertedCycleToken = null),
                repo.getMaintenanceScheduleMeta(schedChainA.id.value),
            )
            assertEquals(schedChainA.id.value, repo.listMaintenanceHistoryForBike(bikeA.id.value).single().scheduleId)

            // Deleting schedChainA MUST cascade-delete its meta while PRESERVING history with schedule_id = NULL!
            assertTrue(repo.deleteMaintenanceSchedule(schedChainA.id))
            assertNull(repo.getMaintenanceScheduleMeta(schedChainA.id.value))
            assertEquals(listOf(metaSealantA), repo.listMaintenanceScheduleMetaForBike(bikeA.id.value))
            val preservedHistory = repo.listMaintenanceHistoryForBike(bikeA.id.value).single()
            assertEquals(hChainA.copy(scheduleId = null), preservedHistory)

            // Deleting bikeA MUST cascade-delete bikeA's remaining schedules, meta, AND maintenance_history,
            // while leaving bikeB's schedules, meta, and history untouched!
            assertTrue(repo.deleteBike(bikeA.id))
            assertTrue(repo.getMaintenanceSchedulesForBike(bikeA.id).isEmpty())
            assertTrue(repo.listMaintenanceScheduleMetaForBike(bikeA.id.value).isEmpty())
            assertTrue(repo.listMaintenanceHistoryForBike(bikeA.id.value).isEmpty())
            assertEquals(listOf(schedChainB.copy(lastServicedAtMs = 1_766_002_200_000L, lastServicedOdometerMeters = 40_000.0)), repo.getAllMaintenanceSchedules())
            assertEquals(listOf(metaChainB.copy(lastAlertedCycleToken = null)), repo.listMaintenanceScheduleMetaForBike(bikeB.id.value))
            assertEquals(listOf(hChainB), repo.listMaintenanceHistoryForBike(bikeB.id.value))
        }
    }

    @Test
    fun atomicRecordServiceUndoRoundTripAndStampTokensPreservePresetAndNotes() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bike = sampleBike(1_766_003_000_000L, "Endurace", distanceMeters = 320_000.0)
            repo.saveBike(bike)

            val initialOdometerOffset = -120_000.0
            val schedWithMeta = MaintenanceSchedule(
                id = id(1_766_003_001_000L),
                bikeId = bike.id,
                componentName = "Цепь",
                intervalMeters = 300_000.0,
                lastServicedAtMs = 1_766_003_000_500L,
                lastServicedOdometerMeters = initialOdometerOffset,
            )
            val schedWithoutMeta = MaintenanceSchedule(
                id = id(1_766_003_001_100L),
                bikeId = bike.id,
                componentName = "Колодки",
                intervalMeters = 1_500_000.0,
                lastServicedOdometerMeters = 0.0,
            )
            repo.saveMaintenanceSchedule(schedWithMeta)
            repo.saveMaintenanceSchedule(schedWithoutMeta)

            val originalMeta = MaintenanceScheduleMetaRecord(
                scheduleId = schedWithMeta.id.value,
                presetKind = "CHAIN",
                notes = "Wax every 300 km",
                lastAlertedCycleToken = null,
                createdAtMs = 1_766_003_001_000L,
            )
            repo.upsertMaintenanceScheduleMeta(originalMeta)

            // stampMaintenanceAlertCycleTokens creates missing meta with CUSTOM and updates existing without touching presetKind/notes!
            val cycleToken1 = "1766003000500:-1200000"
            val cycleToken2 = "0:0"
            repo.stampMaintenanceAlertCycleTokens(
                mapOf(
                    schedWithMeta.id.value to cycleToken1,
                    schedWithoutMeta.id.value to cycleToken2,
                ),
            )

            val stamped1 = assertNotNull(repo.getMaintenanceScheduleMeta(schedWithMeta.id.value))
            assertEquals("CHAIN", stamped1.presetKind)
            assertEquals("Wax every 300 km", stamped1.notes)
            assertEquals(1_766_003_001_000L, stamped1.createdAtMs)
            assertEquals(cycleToken1, stamped1.lastAlertedCycleToken)

            val stamped2 = assertNotNull(repo.getMaintenanceScheduleMeta(schedWithoutMeta.id.value))
            assertEquals(MaintenanceScheduleMetaRecord.DEFAULT_PRESET_KIND, stamped2.presetKind)
            assertNull(stamped2.notes)
            assertEquals(cycleToken2, stamped2.lastAlertedCycleToken)

            // Record service atomically updates schedule, inserts history, and clears lastAlertedCycleToken while keeping meta intact
            val entry1 = repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-undo-1",
                bikeId = bike.id.value,
                scheduleId = schedWithMeta.id.value,
                componentName = "Цепь",
                presetKind = "CHAIN",
                actionLabel = "Смазал",
                servicedAtMs = 1_766_003_500_000L,
                backupEligibleOdometerMeters = 320_000.0,
                notes = "Hot wax",
            )
            val afterServiceSched = repo.getMaintenanceSchedulesForBike(bike.id).single { it.id == schedWithMeta.id }
            assertEquals(1_766_003_500_000L, afterServiceSched.lastServicedAtMs)
            assertEquals(320_000.0, afterServiceSched.lastServicedOdometerMeters, 1e-6)
            assertEquals(listOf(entry1), repo.listMaintenanceHistoryForBike(bike.id.value))
            val afterServiceMeta = assertNotNull(repo.getMaintenanceScheduleMeta(schedWithMeta.id.value))
            assertEquals("CHAIN", afterServiceMeta.presetKind)
            assertEquals("Wax every 300 km", afterServiceMeta.notes)
            assertNull(afterServiceMeta.lastAlertedCycleToken)

            // Mismatched undo scheduleId is rejected cleanly without mutating anything
            assertFalse(
                repo.undoMaintenanceService(
                    historyEntryId = entry1.id,
                    scheduleId = schedWithoutMeta.id.value,
                    previousServicedAtMs = 1_766_003_000_500L,
                    previousServicedOdometerMeters = initialOdometerOffset,
                    previousAlertCycleToken = cycleToken1,
                ),
            )
            assertEquals(1, repo.listMaintenanceHistoryForBike(bike.id.value).size)

            // Atomic 5-second Undo deletes history row AND restores schedule (including negative offset!) & alert token
            assertTrue(
                repo.undoMaintenanceService(
                    historyEntryId = entry1.id,
                    scheduleId = schedWithMeta.id.value,
                    previousServicedAtMs = 1_766_003_000_500L,
                    previousServicedOdometerMeters = initialOdometerOffset,
                    previousAlertCycleToken = cycleToken1,
                ),
            )
            assertTrue(repo.listMaintenanceHistoryForBike(bike.id.value).isEmpty())
            val undoneSched = repo.getMaintenanceSchedulesForBike(bike.id).single { it.id == schedWithMeta.id }
            assertEquals(1_766_003_000_500L, undoneSched.lastServicedAtMs)
            assertEquals(initialOdometerOffset, undoneSched.lastServicedOdometerMeters, 1e-6)
            assertEquals(cycleToken1, repo.getMaintenanceScheduleMeta(schedWithMeta.id.value)?.lastAlertedCycleToken)

            // Second undo on already-deleted entry returns false
            assertFalse(
                repo.undoMaintenanceService(
                    historyEntryId = entry1.id,
                    scheduleId = schedWithMeta.id.value,
                    previousServicedAtMs = 1_766_003_000_500L,
                    previousServicedOdometerMeters = initialOdometerOffset,
                    previousAlertCycleToken = cycleToken1,
                ),
            )

            // History ordering (serviced_at_ms DESC, id DESC), notes update, and deletion
            val h1 = repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-a",
                bikeId = bike.id.value,
                scheduleId = schedWithMeta.id.value,
                componentName = "Цепь",
                presetKind = "CHAIN",
                actionLabel = "Смазал",
                servicedAtMs = 1_766_004_000_000L,
                backupEligibleOdometerMeters = 320_000.0,
            )
            val h2 = repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-b",
                bikeId = bike.id.value,
                scheduleId = schedWithMeta.id.value,
                componentName = "Цепь",
                presetKind = "CHAIN",
                actionLabel = "Смазал",
                servicedAtMs = 1_766_004_000_000L,
                backupEligibleOdometerMeters = 325_000.0,
            )
            val h3 = repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-c",
                bikeId = bike.id.value,
                scheduleId = schedWithMeta.id.value,
                componentName = "Цепь",
                presetKind = "CHAIN",
                actionLabel = "Заменил",
                servicedAtMs = 1_766_005_000_000L,
                backupEligibleOdometerMeters = 620_000.0,
            )
            assertEquals(listOf(h3.id, h2.id, h1.id), repo.listMaintenanceHistoryForBike(bike.id.value).map { it.id })

            assertTrue(repo.updateMaintenanceHistoryNotes(h1.id, "Updated note"))
            assertEquals("Updated note", repo.listMaintenanceHistoryForBike(bike.id.value).last().notes)
            assertTrue(repo.updateMaintenanceHistoryNotes(h1.id, null))
            assertNull(repo.listMaintenanceHistoryForBike(bike.id.value).last().notes)
            assertFalse(repo.updateMaintenanceHistoryNotes("missing-entry", "Nope"))

            assertTrue(repo.deleteMaintenanceHistoryEntry(h2.id))
            assertFalse(repo.deleteMaintenanceHistoryEntry(h2.id))
            assertEquals(listOf(h3.id, h1.id), repo.listMaintenanceHistoryForBike(bike.id.value).map { it.id })

            // Record service rejects unknown schedule or mismatched bikeId without modifying DB
            assertFailsWith<IllegalArgumentException> {
                repo.recordMaintenanceServiceAndHistory(
                    historyEntryId = "hist-bad",
                    bikeId = bike.id.value,
                    scheduleId = "missing-schedule",
                    componentName = "Цепь",
                    actionLabel = "Смазал",
                    servicedAtMs = 1_766_006_000_000L,
                    backupEligibleOdometerMeters = 330_000.0,
                )
            }
            assertEquals(2, repo.listMaintenanceHistoryForBike(bike.id.value).size)
        }
    }

    @Test
    fun backupV1V2V3BackwardCompatibleRestoreOntoV4() = runTest {
        val bike = sampleBike(1_766_006_000_000L, "Compat Bike", distanceMeters = 18_500.0)
        val schedule = MaintenanceSchedule(
            id = id(1_766_006_000_100L),
            bikeId = bike.id,
            componentName = "Цепь",
            intervalMeters = 300_000.0,
            lastServicedOdometerMeters = 0.0,
        )
        val ride = sampleRide(SourceProvider.NATIVE_GPS, startMs = 1_766_006_100_000L, bikeId = bike.id)
        val route = sampleRoute(id = "compat-v3-route")
        val zone = PrivacyZone(
            id = id(1_766_006_000_200L),
            name = "Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 55.7558,
            centerLonDeg = 37.6173,
            radiusMeters = 500.0,
            jitterLatDeg = 0.001,
            jitterLonDeg = -0.001,
            createdAtMs = 1_766_006_000_200L,
            active = true,
        )
        val pack = RegionPack(
            packId = "ru-mow-moscow",
            name = "Москва",
            packVersion = "2026.12.1",
            graphEpochId = "epoch-1",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("2/000/123"),
            totalRideableHexCount = 50_000L,
            sizeBytes = 94_000_000L,
            isDownloaded = false,
            isHomePack = true,
        )

        // 1. N-3 (v1) -> v4
        val v1Archive = rawZip(
            AtlasBackupService.ENTRY_MANIFEST to
                """{"formatVersion":1,"exportedAtMs":1766006500000,"includesHealthKitData":false,"rideCount":1,"bikeCount":1,"privacyZoneCount":1,"regionPackCount":1}""",
            AtlasBackupService.ENTRY_BIKES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(bike)),
            AtlasBackupService.ENTRY_PRIVACY_ZONES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(zone)),
            AtlasBackupService.ENTRY_REGION_PACKS to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(pack)),
            AtlasBackupService.ENTRY_RIDES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(ride)),
        )
        JvmStorageFactory.createInMemory().use { target ->
            val summary = AtlasBackupService(target.repository, codec).restoreBackupZip(v1Archive)
            assertEquals(1, summary.restoredRides)
            assertEquals(1, summary.restoredBikes)
            assertEquals(0, summary.restoredMaintenanceSchedules)
            assertEquals(0, summary.restoredSavedRoutes)
            assertEquals(0, summary.restoredMaintenanceScheduleMeta)
            assertEquals(0, summary.restoredMaintenanceHistory)
        }

        // 2. N-2 (v2) -> v4
        val v2Archive = rawZip(
            AtlasBackupService.ENTRY_MANIFEST to
                """{"formatVersion":2,"exportedAtMs":1766006500000,"includesHealthKitData":false,"rideCount":1,"rideChunkCount":1,"bikeCount":1,"privacyZoneCount":1,"regionPackCount":1,"maintenanceScheduleCount":1}""",
            AtlasBackupService.ENTRY_BIKES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(bike)),
            AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(schedule)),
            AtlasBackupService.ENTRY_PRIVACY_ZONES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(zone)),
            AtlasBackupService.ENTRY_REGION_PACKS to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(pack)),
            AtlasBackupService.ENTRY_RIDES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(ride)),
        )
        JvmStorageFactory.createInMemory().use { target ->
            val summary = AtlasBackupService(target.repository, codec).restoreBackupZip(v2Archive)
            assertEquals(1, summary.restoredRides)
            assertEquals(1, summary.restoredMaintenanceSchedules)
            assertEquals(0, summary.restoredSavedRoutes)
            assertEquals(0, summary.restoredMaintenanceScheduleMeta)
            assertEquals(0, summary.restoredMaintenanceHistory)
            assertEquals(listOf(schedule), target.repository.getAllMaintenanceSchedules())
        }

        // 3. N-1 (v3) -> v4
        val v3Archive = rawZip(
            AtlasBackupService.ENTRY_MANIFEST to
                """{"formatVersion":3,"exportedAtMs":1766006500000,"includesHealthKitData":false,"rideCount":1,"rideChunkCount":1,"bikeCount":1,"privacyZoneCount":1,"regionPackCount":1,"maintenanceScheduleCount":1,"savedRouteCount":1}""",
            AtlasBackupService.ENTRY_BIKES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(bike)),
            AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(schedule)),
            AtlasBackupService.ENTRY_PRIVACY_ZONES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(zone)),
            AtlasBackupService.ENTRY_REGION_PACKS to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(pack)),
            AtlasBackupService.ENTRY_SAVED_ROUTES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(route)),
            AtlasBackupService.ENTRY_RIDES to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(ride)),
        )
        JvmStorageFactory.createInMemory().use { target ->
            val summary = AtlasBackupService(target.repository, codec).restoreBackupZip(v3Archive)
            assertEquals(1, summary.restoredRides)
            assertEquals(1, summary.restoredMaintenanceSchedules)
            assertEquals(1, summary.restoredSavedRoutes)
            assertEquals(0, summary.restoredMaintenanceScheduleMeta)
            assertEquals(0, summary.restoredMaintenanceHistory)
            assertEquals(listOf(route), target.repository.listSavedRoutes())
            assertTrue(target.repository.listAllMaintenanceScheduleMeta().isEmpty())
            assertTrue(target.repository.listAllMaintenanceHistory().isEmpty())
        }
    }

    @Test
    fun backupV4FullRoundTripSha256VerificationPreserveLocalAndZeroHealthKit() = runTest {
        val bike = sampleBike(1_766_007_000_000L, "Smart Garage V4 Bike", distanceMeters = 0.0)
        val ride = sampleRide(SourceProvider.NATIVE_GPS, startMs = 1_766_007_100_000L, bikeId = bike.id, distanceMeters = 32_000.0)
        val hkRide = sampleRide(SourceProvider.APPLE_HEALTHKIT, startMs = 1_766_011_200_000L, bikeId = bike.id, title = "HK PHI Ride", distanceMeters = 14_000.0)
        val route = sampleRoute(id = "v4-route-1")
        val schedActive = MaintenanceSchedule(
            id = id(1_766_007_200_000L),
            bikeId = bike.id,
            componentName = "Цепь",
            intervalMeters = 300_000.0,
            lastServicedOdometerMeters = 0.0,
        )
        val schedRetired = MaintenanceSchedule(
            id = id(1_766_007_200_100L),
            bikeId = bike.id,
            componentName = "Зимняя шиповка",
            intervalMeters = 2_000_000.0,
        )
        val metaActive = MaintenanceScheduleMetaRecord(
            scheduleId = schedActive.id.value,
            presetKind = "CHAIN",
            notes = "Secret wax formula",
            lastAlertedCycleToken = "1766007300000:320000",
            createdAtMs = 1_766_007_200_000L,
        )
        val entitlement = PersistedEntitlementState(
            planType = PlanType.PRO_ANNUAL,
            paidThroughEpochMs = 1_797_543_000_000L,
            maxSeenWallClockMs = 1_766_007_900_000L,
        )
        val quota = QuotaState(
            onboardingFirstQuestUsed = true,
            homeRegionPackId = "ru-mow-moscow",
            maxSeenWallClockMs = 1_766_007_900_000L,
        )

        val exportTs = 1_766_008_000_000L
        val v4Zip: ByteArray
        val expectedHistory: List<MaintenanceHistoryRecord>

        JvmStorageFactory.createInMemory().use { src ->
            val repo = src.repository
            repo.saveBike(bike)
            repo.ingestRideWithDeduplication(ride)
            repo.ingestRideWithDeduplication(hkRide)
            repo.saveSavedRoute(route)
            repo.saveEntitlementState(entitlement)
            repo.saveQuotaState(quota)
            repo.saveMaintenanceSchedule(schedActive)
            repo.saveMaintenanceSchedule(schedRetired)
            repo.upsertMaintenanceScheduleMeta(metaActive)

            // Active schedule history + retired schedule history (schedule_id becomes NULL on schedule deletion!)
            repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-v4-active",
                bikeId = bike.id.value,
                scheduleId = schedActive.id.value,
                componentName = "Цепь",
                presetKind = "CHAIN",
                actionLabel = "Смазал",
                servicedAtMs = 1_766_007_300_000L,
                backupEligibleOdometerMeters = 32_000.0,
                notes = "Clean lube",
                newAlertCycleToken = metaActive.lastAlertedCycleToken,
            )
            repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-v4-retired",
                bikeId = bike.id.value,
                scheduleId = schedRetired.id.value,
                componentName = "Зимняя шиповка",
                presetKind = "TIRES",
                actionLabel = "Заменил",
                servicedAtMs = 1_766_007_400_000L,
                backupEligibleOdometerMeters = 32_000.0,
                notes = "Removed after winter",
            )
            assertTrue(repo.deleteMaintenanceSchedule(schedRetired.id))
            expectedHistory = repo.listMaintenanceHistoryForBike(bike.id.value)
            assertEquals(2, expectedHistory.size)
            assertNull(expectedHistory.first { it.id == "hist-v4-retired" }.scheduleId)

            val service = AtlasBackupService(repo, codec)
            v4Zip = service.exportBackupZip(exportedAtMs = exportTs)
            val repeatZip = service.exportBackupZip(exportedAtMs = exportTs)
            assertContentEquals(v4Zip, repeatZip, "v4 backup export must be byte-for-byte deterministic")
        }

        // Verify v4 manifest, checksums map, and strictly 0 HealthKit PHI
        val decoded = codec.decode(v4Zip)
        assertTrue(AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULE_META in decoded)
        assertTrue(AtlasBackupService.ENTRY_MAINTENANCE_HISTORY in decoded)
        val manifest = AtlasBackupService.BACKUP_JSON.decodeFromString<AtlasBackupManifest>(
            decoded.getValue(AtlasBackupService.ENTRY_MANIFEST).decodeToString(),
        )
        assertEquals(4, AtlasBackupService.CURRENT_FORMAT_VERSION)
        assertEquals(4, manifest.formatVersion)
        assertEquals(1, manifest.maintenanceScheduleCount)
        assertEquals(1, manifest.maintenanceScheduleMetaCount)
        assertEquals(2, manifest.maintenanceHistoryCount)
        assertEquals(decoded.keys - AtlasBackupService.ENTRY_MANIFEST, manifest.checksums.keys)
        for ((entryName, expectedHash) in manifest.checksums) {
            assertEquals(jvmSha256Hex(decoded.getValue(entryName)), expectedHash)
        }
        val allPayloadText = decoded.values.joinToString("\n") { it.decodeToString() }
        assertFalse("APPLE_HEALTHKIT" in allPayloadText)
        assertFalse(hkRide.id.value in allPayloadText)

        // Restore into empty v4 DB & verify lossless round-trip + idempotency + hk.sqlite untouched
        JvmStorageFactory.createInMemory().use { target ->
            val service = AtlasBackupService(target.repository, codec)
            val s1 = service.restoreBackupZip(v4Zip)
            assertEquals(1, s1.restoredRides)
            assertEquals(1, s1.restoredBikes)
            assertEquals(1, s1.restoredMaintenanceSchedules)
            assertEquals(1, s1.restoredSavedRoutes)
            assertEquals(1, s1.restoredMaintenanceScheduleMeta)
            assertEquals(2, s1.restoredMaintenanceHistory)

            assertEquals(listOf(metaActive), target.repository.listMaintenanceScheduleMetaForBike(bike.id.value))
            assertEquals(expectedHistory, target.repository.listMaintenanceHistoryForBike(bike.id.value))
            assertTrue(target.repository.getHealthKitRidesOnly().isEmpty())

            // Idempotent re-restore
            val s2 = service.restoreBackupZip(v4Zip)
            assertEquals(s1, s2)
            assertEquals(expectedHistory, target.repository.listMaintenanceHistoryForBike(bike.id.value))

            // Identical re-export bytes & SHA-256
            assertContentEquals(v4Zip, service.exportBackupZip(exportedAtMs = exportTs))

            // hk.sqlite stays strictly isolated at user_version = 1 with zero Smart Garage tables
            val hkVersion = target.hkDriver.executeQuery(
                identifier = null,
                sql = "PRAGMA user_version;",
                mapper = { cursor ->
                    assertTrue(cursor.next().value)
                    QueryResult.Value(cursor.getLong(0))
                },
                parameters = 0,
            ).value
            assertEquals(1L, hkVersion)
            val hkGarageTableCount = target.hkDriver.executeQuery(
                identifier = null,
                sql = "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN ('maintenance_schedule_meta', 'maintenance_history');",
                mapper = { cursor ->
                    assertTrue(cursor.next().value)
                    QueryResult.Value(cursor.getLong(0) ?: 0L)
                },
                parameters = 0,
            ).value
            assertEquals(0L, hkGarageTableCount)
        }

        // Restore with preserveLocal = true keeps local meta/history edits while adding missing archive history
        JvmStorageFactory.createInMemory().use { localTarget ->
            val localRepo = localTarget.repository
            localRepo.saveBike(bike)
            localRepo.saveMaintenanceSchedule(schedActive)
            val localMeta = metaActive.copy(notes = "Locally edited meta note")
            localRepo.upsertMaintenanceScheduleMeta(localMeta)
            val localHistory = expectedHistory.first { it.id == "hist-v4-active" }.copy(notes = "Local history note")
            localRepo.insertMaintenanceHistoryEntry(localHistory)

            val summary = AtlasBackupService(localRepo, codec).restoreBackupZip(v4Zip, preserveLocal = true)
            assertEquals(0, summary.restoredMaintenanceScheduleMeta)
            assertEquals(1, summary.restoredMaintenanceHistory)
            assertEquals(listOf(localMeta), localRepo.listMaintenanceScheduleMetaForBike(bike.id.value))
            val historyById = localRepo.listMaintenanceHistoryForBike(bike.id.value).associateBy { it.id }
            assertEquals(setOf("hist-v4-active", "hist-v4-retired"), historyById.keys)
            assertEquals(localHistory, historyById.getValue("hist-v4-active"))
        }
    }

    @Test
    fun backupV4RejectsTamperingVersionSmugglingCountMismatchAndHealthKitForgery() = runTest {
        val bike = sampleBike(1_766_009_000_000L, "Security Bike")
        val sched = MaintenanceSchedule(
            id = id(1_766_009_000_100L),
            bikeId = bike.id,
            componentName = "Цепь",
            intervalMeters = 300_000.0,
        )
        val meta = MaintenanceScheduleMetaRecord(
            scheduleId = sched.id.value,
            presetKind = "CHAIN",
            notes = "Clean",
            createdAtMs = 1_766_009_000_100L,
        )
        val hist = MaintenanceHistoryRecord(
            id = "hist-sec-1",
            bikeId = bike.id.value,
            scheduleId = sched.id.value,
            componentName = "Цепь",
            presetKind = "CHAIN",
            actionLabel = "Смазал",
            servicedAtMs = 1_766_009_000_200L,
            odometerMeters = 45_000.0,
        )

        // Build a valid v4 archive first so we can tamper individual entries cleanly
        val validV4Zip = JvmStorageFactory.createInMemory().use { src ->
            src.repository.saveBike(bike)
            src.repository.saveMaintenanceSchedule(sched)
            src.repository.upsertMaintenanceScheduleMeta(meta)
            src.repository.insertMaintenanceHistoryEntry(hist)
            AtlasBackupService(src.repository, codec).exportBackupZip(exportedAtMs = 1_766_009_500_000L)
        }
        val validEntries = codec.decode(validV4Zip)

        JvmStorageFactory.createInMemory().use { bundle ->
            val service = AtlasBackupService(bundle.repository, codec)

            // 1. Tampering 1 byte in maintenance_history.json must fail SHA-256 verification atomically
            val tamperedHistoryEntries = LinkedHashMap(validEntries)
            val originalHistoryJson = tamperedHistoryEntries.getValue(AtlasBackupService.ENTRY_MAINTENANCE_HISTORY).decodeToString()
            tamperedHistoryEntries[AtlasBackupService.ENTRY_MAINTENANCE_HISTORY] =
                originalHistoryJson.replace("Смазал", "СмазаЛ").encodeToByteArray()
            assertFailsWith<AtlasBackupSecurityException> {
                service.restoreBackupZip(codec.encode(tamperedHistoryEntries))
            }
            assertTrue(bundle.repository.getAllBikes().isEmpty(), "Failed restore must leave DB empty")

            // 2. Tampering 1 byte in maintenance_schedule_meta.json must fail SHA-256 verification
            val tamperedMetaEntries = LinkedHashMap(validEntries)
            val originalMetaJson = tamperedMetaEntries.getValue(AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULE_META).decodeToString()
            tamperedMetaEntries[AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULE_META] =
                originalMetaJson.replace("Clean", "Dirty").encodeToByteArray()
            assertFailsWith<AtlasBackupSecurityException> {
                service.restoreBackupZip(codec.encode(tamperedMetaEntries))
            }

            // 3. Stripping checksums from a v4 manifest must be rejected
            val manifestWithoutChecksums = AtlasBackupService.BACKUP_JSON
                .decodeFromString<AtlasBackupManifest>(validEntries.getValue(AtlasBackupService.ENTRY_MANIFEST).decodeToString())
                .copy(checksums = emptyMap())
            val strippedEntries = LinkedHashMap(validEntries)
            strippedEntries[AtlasBackupService.ENTRY_MANIFEST] =
                AtlasBackupService.BACKUP_JSON.encodeToString(manifestWithoutChecksums).encodeToByteArray()
            assertFailsWith<AtlasBackupSecurityException> {
                service.restoreBackupZip(codec.encode(strippedEntries))
            }

            // 4. Version smuggling: v1, v2, and v3 MUST reject maintenance_schedule_meta.json & maintenance_history.json
            for (olderVersion in listOf(1, 2, 3)) {
                val smuggledMeta = rawZip(
                    AtlasBackupService.ENTRY_MANIFEST to
                        """{"formatVersion":$olderVersion,"exportedAtMs":1000,"includesHealthKitData":false,"rideCount":0,"bikeCount":0,"privacyZoneCount":0,"regionPackCount":0}""",
                    AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULE_META to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(meta)),
                    AtlasBackupService.ENTRY_RIDES to "[]",
                )
                assertFailsWith<AtlasBackupSecurityException>(
                    message = "Expected v$olderVersion to reject maintenance_schedule_meta.json",
                ) {
                    service.restoreBackupZip(smuggledMeta)
                }

                val smuggledHistory = rawZip(
                    AtlasBackupService.ENTRY_MANIFEST to
                        """{"formatVersion":$olderVersion,"exportedAtMs":1000,"includesHealthKitData":false,"rideCount":0,"bikeCount":0,"privacyZoneCount":0,"regionPackCount":0}""",
                    AtlasBackupService.ENTRY_MAINTENANCE_HISTORY to AtlasBackupService.BACKUP_JSON.encodeToString(listOf(hist)),
                    AtlasBackupService.ENTRY_RIDES to "[]",
                )
                assertFailsWith<AtlasBackupSecurityException>(
                    message = "Expected v$olderVersion to reject maintenance_history.json",
                ) {
                    service.restoreBackupZip(smuggledHistory)
                }
            }

            // 5. Forged APPLE_HEALTHKIT inside v4 maintenance_history.json (even with valid SHA-256!) must be rejected
            val forgedHistoryJson = """[{"id":"hk-h1","bikeId":"${bike.id.value}","scheduleId":null,"componentName":"Chain","presetKind":"APPLE_HEALTHKIT","actionLabel":"Serviced","servicedAtMs":1000,"odometerMeters":100.0,"notes":null}]"""
            val forgedRidesJson = "[]"
            val forgedChecksums = mapOf(
                AtlasBackupService.ENTRY_MAINTENANCE_HISTORY to Sha256.hex(forgedHistoryJson.encodeToByteArray()),
                AtlasBackupService.ENTRY_RIDES to Sha256.hex(forgedRidesJson.encodeToByteArray()),
            )
            val forgedManifest = AtlasBackupManifest(
                formatVersion = 4,
                exportedAtMs = 1_000L,
                rideCount = 0,
                bikeCount = 0,
                privacyZoneCount = 0,
                regionPackCount = 0,
                maintenanceHistoryCount = 1,
                checksums = forgedChecksums,
            )
            val forgedHkHistoryZip = rawZip(
                AtlasBackupService.ENTRY_MANIFEST to AtlasBackupService.BACKUP_JSON.encodeToString(forgedManifest),
                AtlasBackupService.ENTRY_MAINTENANCE_HISTORY to forgedHistoryJson,
                AtlasBackupService.ENTRY_RIDES to forgedRidesJson,
            )
            assertFailsWith<AtlasBackupSecurityException> {
                service.restoreBackupZip(forgedHkHistoryZip)
            }
            assertTrue(bundle.repository.listAllMaintenanceHistory().isEmpty())

            // 6. Direct record construction rejects APPLE_HEALTHKIT provenance
            assertFailsWith<IllegalArgumentException> {
                MaintenanceScheduleMetaRecord(scheduleId = sched.id.value, presetKind = "APPLE_HEALTHKIT")
            }
            assertFailsWith<IllegalArgumentException> {
                MaintenanceHistoryRecord(
                    id = "bad-hk",
                    bikeId = bike.id.value,
                    componentName = "Chain",
                    presetKind = "HEALTHKIT",
                    actionLabel = "Serviced",
                    servicedAtMs = 1_000L,
                    odometerMeters = 100.0,
                )
            }
        }
    }

    @Test
    fun iosBridgeBlockingHelpersAndAdr006RedactionWorkCleanly() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bike = sampleBike(1_766_010_000_000L, "iOS Bridge Bike")
            val sched = MaintenanceSchedule(
                id = id(1_766_010_000_100L),
                bikeId = bike.id,
                componentName = "ТО вилки",
                intervalMeters = 1_000_000.0,
                intervalDays = 180,
                lastServicedAtMs = 1_766_010_000_050L,
                lastServicedOdometerMeters = 10_000.0,
            )
            repo.saveBike(bike)
            repo.saveMaintenanceSchedule(sched)

            val meta = MaintenanceScheduleMetaRecord(
                scheduleId = sched.id.value,
                presetKind = "FORK_SERVICE",
                notes = "SensitiveHomeShopNote",
                lastAlertedCycleToken = "1766010000050:100000",
                createdAtMs = 1_766_010_000_100L,
            )
            repo.upsertMaintenanceScheduleMetaBlocking(meta)
            val decodedMeta = StorageRepository.BRIDGE_JSON.decodeFromString<List<MaintenanceScheduleMetaRecord>>(
                repo.maintenanceScheduleMetaForBikeJsonBlocking(bike.id.value),
            )
            assertEquals(listOf(meta), decodedMeta)

            repo.stampMaintenanceAlertCycleTokensBlocking(mapOf(sched.id.value to "1766010000050:999999"))
            assertEquals(
                "1766010000050:999999",
                repo.listMaintenanceScheduleMetaForBikeBlocking(bike.id.value).single().lastAlertedCycleToken,
            )

            val history = repo.recordMaintenanceServiceAndHistoryBlocking(
                historyEntryId = "ios-hist-1",
                bikeId = bike.id.value,
                scheduleId = sched.id.value,
                componentName = "ТО вилки",
                presetKind = "FORK_SERVICE",
                actionLabel = "Обслужил",
                servicedAtMs = 1_766_010_500_000L,
                backupEligibleOdometerMeters = 45_000.0,
                notes = "Lower leg service at home address",
            )
            val decodedHistory = StorageRepository.BRIDGE_JSON.decodeFromString<List<MaintenanceHistoryRecord>>(
                repo.maintenanceHistoryForBikeJsonBlocking(bike.id.value),
            )
            assertEquals(listOf(history), decodedHistory)

            assertTrue(repo.updateMaintenanceHistoryNotesBlocking(history.id, "Updated iOS note"))
            assertEquals("Updated iOS note", repo.listMaintenanceHistoryForBikeBlocking(bike.id.value).single().notes)

            assertTrue(
                repo.undoMaintenanceServiceBlocking(
                    historyEntryId = history.id,
                    scheduleId = sched.id.value,
                    previousServicedAtMs = 1_766_010_000_050L,
                    previousServicedOdometerMeters = 10_000.0,
                    previousAlertCycleToken = "1766010000050:999999",
                ),
            )
            assertTrue(repo.listMaintenanceHistoryForBikeBlocking(bike.id.value).isEmpty())

            // ADR-006 Redaction: notes and identifiers must NEVER leak via toString()
            val metaStr = meta.toString()
            val histStr = history.toString()
            assertEquals("MaintenanceScheduleMetaRecord(<redacted>)", metaStr)
            assertEquals("MaintenanceHistoryRecord(<redacted>)", histStr)
            for (secret in listOf(
                "SensitiveHomeShopNote",
                "Lower leg service at home address",
                sched.id.value,
                bike.id.value,
                "1766010000050:100000",
                "ТО вилки",
            )) {
                assertFalse(metaStr.contains(secret), "meta.toString() leaked '$secret'")
                assertFalse(histStr.contains(secret), "history.toString() leaked '$secret'")
            }

            // Orphan meta & orphan history in a valid v4 archive are filtered cleanly without FK violation
            val orphanMeta = MaintenanceScheduleMetaRecord(scheduleId = "orphan-sched-id", presetKind = "CUSTOM")
            val orphanHist = MaintenanceHistoryRecord(
                id = "orphan-hist-id",
                bikeId = "orphan-bike-id",
                scheduleId = "orphan-sched-id",
                componentName = "Ghost",
                actionLabel = "Serviced",
                servicedAtMs = 1_000L,
                odometerMeters = 100.0,
            )
            val histWithMissingSched = MaintenanceHistoryRecord(
                id = "valid-bike-missing-sched-hist",
                bikeId = bike.id.value,
                scheduleId = "deleted-sched-id",
                componentName = "Old Tire",
                actionLabel = "Replaced",
                servicedAtMs = 2_000L,
                odometerMeters = 500.0,
            )
            val bikesJson = AtlasBackupService.BACKUP_JSON.encodeToString(listOf(bike))
            val metaJson = AtlasBackupService.BACKUP_JSON.encodeToString(listOf(orphanMeta))
            val histJson = AtlasBackupService.BACKUP_JSON.encodeToString(listOf(orphanHist, histWithMissingSched))
            val ridesJson = "[]"
            val checksums = mapOf(
                AtlasBackupService.ENTRY_BIKES to Sha256.hex(bikesJson.encodeToByteArray()),
                AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULE_META to Sha256.hex(metaJson.encodeToByteArray()),
                AtlasBackupService.ENTRY_MAINTENANCE_HISTORY to Sha256.hex(histJson.encodeToByteArray()),
                AtlasBackupService.ENTRY_RIDES to Sha256.hex(ridesJson.encodeToByteArray()),
            )
            val orphanManifest = AtlasBackupManifest(
                formatVersion = 4,
                exportedAtMs = 2_500L,
                rideCount = 0,
                bikeCount = 1,
                privacyZoneCount = 0,
                regionPackCount = 0,
                maintenanceScheduleMetaCount = 1,
                maintenanceHistoryCount = 2,
                checksums = checksums,
            )
            val orphanZip = rawZip(
                AtlasBackupService.ENTRY_MANIFEST to AtlasBackupService.BACKUP_JSON.encodeToString(orphanManifest),
                AtlasBackupService.ENTRY_BIKES to bikesJson,
                AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULE_META to metaJson,
                AtlasBackupService.ENTRY_MAINTENANCE_HISTORY to histJson,
                AtlasBackupService.ENTRY_RIDES to ridesJson,
            )
            JvmStorageFactory.createInMemory().use { orphanTarget ->
                val summary = AtlasBackupService(orphanTarget.repository, codec).restoreBackupZip(orphanZip)
                assertEquals(0, summary.restoredMaintenanceScheduleMeta)
                assertEquals(1, summary.restoredMaintenanceHistory)
                val restoredEntry = orphanTarget.repository.listMaintenanceHistoryForBike(bike.id.value).single()
                assertEquals(histWithMissingSched.copy(scheduleId = null), restoredEntry)
            }
        }
    }

    @Test
    fun round2UndoRejectsNullScheduleIdAndStaleHistoryAndStampSkipsDeletedSchedules() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bike = sampleBike(1_766_011_000_000L, "Round 2 Bike", distanceMeters = 250_000.0)
            repo.saveBike(bike)

            val schedDeleted = MaintenanceSchedule(
                id = id(1_766_011_000_100L),
                bikeId = bike.id,
                componentName = "Зимние покрышки",
                intervalMeters = 2_000_000.0,
            )
            val schedActive = MaintenanceSchedule(
                id = id(1_766_011_000_200L),
                bikeId = bike.id,
                componentName = "Цепь",
                intervalMeters = 300_000.0,
                lastServicedAtMs = 1_766_011_000_500L,
                lastServicedOdometerMeters = 50_000.0,
            )
            repo.saveMaintenanceSchedule(schedDeleted)
            repo.saveMaintenanceSchedule(schedActive)

            // 1. Deleted schedule's history row (schedule_id == NULL) MUST NOT undo another schedule!
            val hDeleted = repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-deleted-sched",
                bikeId = bike.id.value,
                scheduleId = schedDeleted.id.value,
                componentName = "Зимние покрышки",
                presetKind = "TIRES",
                actionLabel = "Заменил",
                servicedAtMs = 1_766_011_000_500L,
                backupEligibleOdometerMeters = 50_000.0,
            )
            assertTrue(repo.deleteMaintenanceSchedule(schedDeleted.id))
            assertNull(repo.listMaintenanceHistoryForBike(bike.id.value).single { it.id == hDeleted.id }.scheduleId)

            assertFalse(
                repo.undoMaintenanceService(
                    historyEntryId = hDeleted.id,
                    scheduleId = schedActive.id.value,
                    previousServicedAtMs = null,
                    previousServicedOdometerMeters = 0.0,
                    previousAlertCycleToken = null,
                ),
                "Undo with schedule_id == NULL must be rejected",
            )
            assertEquals(
                1_766_011_000_500L,
                repo.getMaintenanceSchedulesForBike(bike.id).single { it.id == schedActive.id }.lastServicedAtMs,
            )
            assertEquals(1, repo.listMaintenanceHistoryForBike(bike.id.value).size)

            // 2. Stale undo (h1 after newer h2) MUST return false and never overwrite h2!
            val h1 = repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-r2-1",
                bikeId = bike.id.value,
                scheduleId = schedActive.id.value,
                componentName = "Цепь",
                presetKind = "CHAIN",
                actionLabel = "Смазал",
                servicedAtMs = 1_766_011_100_000L,
                backupEligibleOdometerMeters = 100_000.0,
            )
            val h2 = repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-r2-2",
                bikeId = bike.id.value,
                scheduleId = schedActive.id.value,
                componentName = "Цепь",
                presetKind = "CHAIN",
                actionLabel = "Смазал",
                servicedAtMs = 1_766_011_200_000L,
                backupEligibleOdometerMeters = 200_000.0,
            )
            assertFalse(
                repo.undoMaintenanceService(
                    historyEntryId = h1.id,
                    scheduleId = schedActive.id.value,
                    previousServicedAtMs = 1_766_011_000_500L,
                    previousServicedOdometerMeters = 50_000.0,
                    previousAlertCycleToken = null,
                ),
                "Stale undo of h1 after h2 must be rejected",
            )
            val schedAfterStale = repo.getMaintenanceSchedulesForBike(bike.id).single { it.id == schedActive.id }
            assertEquals(1_766_011_200_000L, schedAfterStale.lastServicedAtMs)
            assertEquals(200_000.0, schedAfterStale.lastServicedOdometerMeters, 1e-6)
            assertTrue(repo.listMaintenanceHistoryForBike(bike.id.value).any { it.id == h1.id })
            assertTrue(repo.listMaintenanceHistoryForBike(bike.id.value).any { it.id == h2.id })

            // 3. Even with identical timestamp & odometer, only the latest entry (by serviced_at_ms DESC, id DESC) can undo!
            val hSame1 = repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-same-1",
                bikeId = bike.id.value,
                scheduleId = schedActive.id.value,
                componentName = "Цепь",
                presetKind = "CHAIN",
                actionLabel = "Смазал",
                servicedAtMs = 1_766_011_300_000L,
                backupEligibleOdometerMeters = 250_000.0,
            )
            val hSame2 = repo.recordMaintenanceServiceAndHistory(
                historyEntryId = "hist-same-2",
                bikeId = bike.id.value,
                scheduleId = schedActive.id.value,
                componentName = "Цепь",
                presetKind = "CHAIN",
                actionLabel = "Смазал",
                servicedAtMs = 1_766_011_300_000L,
                backupEligibleOdometerMeters = 250_000.0,
            )
            assertFalse(
                repo.undoMaintenanceService(
                    historyEntryId = hSame1.id,
                    scheduleId = schedActive.id.value,
                    previousServicedAtMs = 1_766_011_200_000L,
                    previousServicedOdometerMeters = 200_000.0,
                    previousAlertCycleToken = null,
                ),
                "Non-latest entry with identical timestamp/odometer must be rejected",
            )
            assertTrue(
                repo.undoMaintenanceService(
                    historyEntryId = hSame2.id,
                    scheduleId = schedActive.id.value,
                    previousServicedAtMs = 1_766_011_200_000L,
                    previousServicedOdometerMeters = 200_000.0,
                    previousAlertCycleToken = null,
                ),
            )
            val schedAfterLatestUndo = repo.getMaintenanceSchedulesForBike(bike.id).single { it.id == schedActive.id }
            assertEquals(1_766_011_200_000L, schedAfterLatestUndo.lastServicedAtMs)
            assertEquals(200_000.0, schedAfterLatestUndo.lastServicedOdometerMeters, 1e-6)

            // 4. stampMaintenanceAlertCycleTokens skips missing/deleted scheduleId without failing the batch
            repo.upsertMaintenanceScheduleMeta(
                MaintenanceScheduleMetaRecord(
                    scheduleId = schedActive.id.value,
                    presetKind = "CHAIN",
                    notes = "Keep note",
                    createdAtMs = 1_766_011_000_200L,
                ),
            )
            repo.stampMaintenanceAlertCycleTokens(
                mapOf(
                    schedDeleted.id.value to "ghost-token",
                    "totally-nonexistent-schedule-id" to "missing-token",
                    schedActive.id.value to "1766011200000:2000000",
                ),
            )
            val stampedActive = assertNotNull(repo.getMaintenanceScheduleMeta(schedActive.id.value))
            assertEquals("1766011200000:2000000", stampedActive.lastAlertedCycleToken)
            assertEquals("CHAIN", stampedActive.presetKind)
            assertEquals("Keep note", stampedActive.notes)
            assertNull(repo.getMaintenanceScheduleMeta(schedDeleted.id.value))
            assertNull(repo.getMaintenanceScheduleMeta("totally-nonexistent-schedule-id"))
        }
    }

    @Test
    fun round2BackupRejectsPreV4ChecksumsAndDecouplesCrossBikeHistoryScheduleId() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val service = AtlasBackupService(bundle.repository, codec)
            val ridesJson = "[]"
            val ridesHash = Sha256.hex(ridesJson.encodeToByteArray())

            // 1. Pre-v4 archives (v1, v2, v3) MUST reject non-empty manifest.checksums
            for (olderVersion in listOf(1, 2, 3)) {
                val manifestWithChecksums =
                    """{"formatVersion":$olderVersion,"exportedAtMs":1000,"includesHealthKitData":false,"rideCount":0,"bikeCount":0,"privacyZoneCount":0,"regionPackCount":0,"checksums":{"rides.json":"$ridesHash"}}"""
                val zip = rawZip(
                    AtlasBackupService.ENTRY_MANIFEST to manifestWithChecksums,
                    AtlasBackupService.ENTRY_RIDES to ridesJson,
                )
                assertFailsWith<AtlasBackupSecurityException>(
                    message = "Expected v$olderVersion archive with checksums to be rejected",
                ) {
                    service.restoreBackupZip(zip)
                }
            }

            // 2. v4 restore decouples maintenance_history.scheduleId when it points to a different bike's schedule
            val bikeA = sampleBike(1_766_012_000_000L, "Bike A")
            val bikeB = sampleBike(1_766_012_000_100L, "Bike B").copy(isPrimary = false)
            val schedB = MaintenanceSchedule(
                id = id(1_766_012_000_200L),
                bikeId = bikeB.id,
                componentName = "Цепь B",
                intervalMeters = 300_000.0,
            )
            val crossBikeHistory = MaintenanceHistoryRecord(
                id = "hist-cross-bike",
                bikeId = bikeA.id.value,
                scheduleId = schedB.id.value,
                componentName = "Цепь A",
                presetKind = "CHAIN",
                actionLabel = "Смазал",
                servicedAtMs = 1_766_012_000_500L,
                odometerMeters = 45_000.0,
            )
            val bikesJson = AtlasBackupService.BACKUP_JSON.encodeToString(listOf(bikeA, bikeB))
            val schedsJson = AtlasBackupService.BACKUP_JSON.encodeToString(listOf(schedB))
            val histJson = AtlasBackupService.BACKUP_JSON.encodeToString(listOf(crossBikeHistory))
            val checksums = mapOf(
                AtlasBackupService.ENTRY_BIKES to Sha256.hex(bikesJson.encodeToByteArray()),
                AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULES to Sha256.hex(schedsJson.encodeToByteArray()),
                AtlasBackupService.ENTRY_MAINTENANCE_HISTORY to Sha256.hex(histJson.encodeToByteArray()),
                AtlasBackupService.ENTRY_RIDES to ridesHash,
            )
            val manifest = AtlasBackupManifest(
                formatVersion = 4,
                exportedAtMs = 1_766_012_001_000L,
                rideCount = 0,
                bikeCount = 2,
                privacyZoneCount = 0,
                regionPackCount = 0,
                maintenanceScheduleCount = 1,
                maintenanceHistoryCount = 1,
                checksums = checksums,
            )
            val crossBikeZip = rawZip(
                AtlasBackupService.ENTRY_MANIFEST to AtlasBackupService.BACKUP_JSON.encodeToString(manifest),
                AtlasBackupService.ENTRY_BIKES to bikesJson,
                AtlasBackupService.ENTRY_MAINTENANCE_SCHEDULES to schedsJson,
                AtlasBackupService.ENTRY_MAINTENANCE_HISTORY to histJson,
                AtlasBackupService.ENTRY_RIDES to ridesJson,
            )

            val summary = service.restoreBackupZip(crossBikeZip)
            assertEquals(1, summary.restoredMaintenanceHistory)
            val restored = bundle.repository.listMaintenanceHistoryForBike(bikeA.id.value).single()
            assertNull(restored.scheduleId, "Cross-bike scheduleId must be decoupled to null on restore")
            assertEquals(bikeA.id.value, restored.bikeId)
        }
    }
}
