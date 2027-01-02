package com.traverse.storage

import app.cash.sqldelight.db.QueryResult
import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.model.Bike
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.territory.ProgressAvailability
import com.traverse.storage.backup.AtlasBackupService
import com.traverse.storage.backup.JvmZipArchiveCodec
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MainRideProgressSourceOpeningDeltaTest {
    private val rng = Random(373_0008)
    private val riderId = UuidV7.generate(1_770_000_000_000L, rng)
    private val startCell = HexId(0x881f1d4a89fffffL)
    private val res7Cell = HexId(0x871f1d4a8ffffffL)

    private fun id(ts: Long): UuidV7 = UuidV7.generate(ts, rng)

    private fun ride(
        provider: SourceProvider = SourceProvider.NATIVE_GPS,
        startMs: Long,
        endMs: Long = startMs + 1_800_000L,
        distanceMeters: Double = 12_000.0,
        hexes: Set<HexId>,
        bikeId: UuidV7? = null,
        socialVisibilityEligible: Boolean = !provider.isHealthKit,
        externalSourceId: String? = null,
    ): Ride {
        val rideId = id(startMs)
        return Ride(
            id = rideId,
            riderId = riderId,
            bikeId = bikeId,
            title = "${provider.name} Ride",
            startedAtMs = startMs,
            endedAtMs = endMs,
            distanceMeters = distanceMeters,
            startH3Res8 = startCell,
            unlockedHexIds = hexes,
            res7FilterHexIds = setOf(res7Cell),
            track = Track(
                id = id(startMs + 1L),
                rideId = rideId,
                segments = listOf(
                    TrackSegment(
                        index = 0,
                        points = listOf(
                            TrackPoint(55.7512, 37.6184, startMs),
                            TrackPoint(55.7610, 37.6280, endMs),
                        ),
                    ),
                ),
            ),
            provenance = RideProvenance(
                sourceProvider = provider,
                externalSourceId = externalSourceId,
                externalSourceBundleId = if (provider.isHealthKit) "com.apple.health" else null,
                socialVisibilityEligible = socialVisibilityEligible,
            ),
        )
    }

    private fun homeZone(ts: Long, active: Boolean = true): PrivacyZone = PrivacyZone(
        id = id(ts),
        name = "Home",
        kind = PrivacyZoneKind.HOME,
        centerLatDeg = 55.7512,
        centerLonDeg = 37.6184,
        radiusMeters = 500.0,
        jitterLatDeg = 0.0011,
        jitterLonDeg = -0.0009,
        createdAtMs = ts,
        active = active,
    )

    @Test
    fun liveMigrationFromV3AndV4UpgradesToV5IsIdempotentAndEnforcesSchemaChecks() = runTest {
        val v3Db = Paths.get("src/commonMain/sqldelight/main/databases/3.db")
        val v4Db = Paths.get("src/commonMain/sqldelight/main/databases/4.db")
        val sqm4Path = Paths.get("src/commonMain/sqldelight/main/com/traverse/storage/db/main/4.sqm")
        assertTrue(Files.exists(v3Db))
        assertTrue(Files.exists(v4Db))
        assertTrue(Files.exists(sqm4Path))

        val sqm4Sql = Files.readString(sqm4Path)
        assertFalse(sqm4Sql.uppercase().contains("ALTER TABLE"), "4.sqm must be strictly additive")

        for ((label, sourceDb, startVersion) in listOf(
            Triple("v3-to-v5", v3Db, 3),
            Triple("v4-to-v5", v4Db, 4),
        )) {
            val tmpDir = Files.createTempDirectory("traverse-migration-$label")
            try {
                val mainFile = tmpDir.resolve("main.sqlite")
                Files.copy(sourceDb, mainFile, StandardCopyOption.REPLACE_EXISTING)
                val mainUrl = "jdbc:sqlite:$mainFile"
                val hkUrl = "jdbc:sqlite:${tmpDir.resolve("hk.sqlite")}"
                val cacheUrl = "jdbc:sqlite:${tmpDir.resolve("cache.sqlite")}"

                val preRideId = id(1_770_000_000_100L).value
                java.sql.DriverManager.getConnection(mainUrl).use { conn ->
                    conn.createStatement().use { st ->
                        st.execute("PRAGMA foreign_keys = ON;")
                        st.execute("PRAGMA user_version = $startVersion;")
                        st.execute(
                            """
                            INSERT INTO rides(
                                id, rider_id, bike_id, quest_id, title, started_at_ms, ended_at_ms, distance_meters,
                                start_h3_res8, h3_library_version, hex_set_format_version, track_json, source_provider,
                                device_manufacturer, device_model, external_source_id, external_source_bundle_id,
                                integrity_flag, social_visibility_eligible, imported_at_ms
                            ) VALUES (
                                '$preRideId', '${riderId.value}', NULL, NULL, 'Pre-Migration Ride',
                                1770000000100, 1770000001900, 10000.0, ${startCell.raw}, 4, 1, NULL, 'NATIVE_GPS',
                                NULL, NULL, NULL, NULL, 'CLEAN', 1, NULL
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
                    assertEquals(5L, userVersion)

                    // Existing ride survives migration without a fabricated opening delta receipt (PARTIAL / null).
                    assertEquals("Pre-Migration Ride", bundle.repository.getRideById(UuidV7(preRideId))?.title)
                    val rev = bundle.mainDb.mainDatabaseQueries.selectProgressRevisionState().executeAsOne()
                    assertEquals(0L, rev.history_version)
                    assertEquals(0L, rev.policy_version)
                    assertNull(bundle.mainDb.mainDatabaseQueries.selectRideOpeningDeltaByRideId(preRideId).executeAsOneOrNull())

                    // Re-running every statement in 4.sqm twice is 100% idempotent.
                    val statements = sqm4Sql.split(';').map { it.trim() }.filter { it.isNotEmpty() }
                    repeat(2) {
                        for (stmt in statements) {
                            bundle.mainDriver.execute(identifier = null, sql = stmt, parameters = 0)
                        }
                    }

                    // CHECK constraints reject invalid blob length, invalid h3_resolution, and non-singleton revision row.
                    assertFails {
                        bundle.mainDriver.execute(
                            null,
                            "INSERT INTO progress_revision_state(id, history_version, policy_version) VALUES (2, 0, 0);",
                            0,
                        )
                    }
                    assertFails {
                        bundle.mainDb.mainDatabaseQueries.upsertRideOpeningDelta(
                            ride_id = preRideId,
                            rider_id = riderId.value,
                            history_version = 1L,
                            policy_version = 0L,
                            h3_resolution = 10L,
                            credited_hex_count = 1L,
                            credited_h3_blob = ByteArray(0),
                        )
                    }
                    assertFails {
                        bundle.mainDb.mainDatabaseQueries.upsertRideOpeningDelta(
                            ride_id = preRideId,
                            rider_id = riderId.value,
                            history_version = 1L,
                            policy_version = 0L,
                            h3_resolution = 9L,
                            credited_hex_count = 0L,
                            credited_h3_blob = ByteArray(0),
                        )
                    }
                }
            } finally {
                tmpDir.toFile().deleteRecursively()
            }
        }
    }

    @Test
    fun distinctPlusNRepeatZeroMeasureFalseDuplicateAndCascadeDeleteWithoutCreditTheft() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val h1 = HexId(0x8a1f1d48a4b0fffL)
            val h2 = HexId(0x8a1f1d48a4b1fffL)
            val h3 = HexId(0x8a1f1d48a4b2fffL)
            val h4 = HexId(0x8a1f1d48a4b3fffL)
            val source = repo.observeMainRideProgress(riderId, this)
            advanceUntilIdle()

            // 1. Distinct +2 via saveRide -> sorted little-endian blob of 16 bytes, history_version = 1
            val r1 = ride(startMs = 1_000_000L, hexes = setOf(h2, h1))
            repo.saveRide(r1)
            advanceUntilIdle()

            val delta1 = assertNotNull(bundle.mainDb.mainDatabaseQueries.selectRideOpeningDeltaByRideId(r1.id.value).executeAsOneOrNull())
            assertEquals(1L, delta1.history_version)
            assertEquals(0L, delta1.policy_version)
            assertEquals(2L, delta1.credited_hex_count)
            assertContentEquals(OpeningDeltaBlobCodec.encode(setOf(h1, h2)), delta1.credited_h3_blob)

            val p1 = assertNotNull(source.currentProjection())
            assertEquals(1L, p1.revision?.historyVersion)
            assertEquals(0L, p1.revision?.policyVersion)
            assertNull(p1.revision?.installedCoverageVersion)
            assertEquals(2, p1.confirmedNewHexCount(r1.id))
            assertEquals(2, p1.confirmedNewHexCountForExport(r1.id))
            assertEquals(ProgressAvailability.READY, p1.rideAvailability(r1.id))

            // 2. Distinct repeat on identical hexes -> proven +0 with 0-byte blob, history_version = 2
            val r2 = ride(startMs = 10_000_000L, hexes = setOf(h1, h2))
            val d2 = repo.ingestRideWithDeduplication(r2, MultiSourceDeduplicator())
            assertTrue(d2 is DeduplicationDecision.KeepAsDistinct)
            advanceUntilIdle()

            val delta2 = assertNotNull(bundle.mainDb.mainDatabaseQueries.selectRideOpeningDeltaByRideId(r2.id.value).executeAsOneOrNull())
            assertEquals(2L, delta2.history_version)
            assertEquals(0L, delta2.credited_hex_count)
            assertEquals(0, delta2.credited_h3_blob.size)

            val p2 = assertNotNull(source.currentProjection())
            assertEquals(2L, p2.revision?.historyVersion)
            assertEquals(2, p2.confirmedNewHexCount(r1.id))
            assertNull(p2.confirmedNewHexCountForExport(r1.id))
            assertEquals(0, p2.confirmedNewHexCount(r2.id))
            assertEquals(0, p2.confirmedNewHexCountForExport(r2.id))

            // 3. Duplicate import (FIT upgrades GPX, and exact idempotent replay) never double-counts +N
            val gpx = ride(provider = SourceProvider.FILE_IMPORT_GPX, startMs = 20_000_000L, hexes = setOf(h2, h3))
            assertTrue(repo.ingestRideWithDeduplication(gpx, MultiSourceDeduplicator()) is DeduplicationDecision.KeepAsDistinct)
            advanceUntilIdle()
            assertEquals(1, source.currentProjection()?.confirmedNewHexCount(gpx.id))

            // Exact idempotent replay leaves history_version and receipt untouched.
            val revBeforeReplay = bundle.mainDb.mainDatabaseQueries.selectProgressRevisionState().executeAsOne()
            assertTrue(repo.ingestRideWithDeduplication(gpx, MultiSourceDeduplicator()) is DeduplicationDecision.IdempotentUpdate)
            assertEquals(revBeforeReplay, bundle.mainDb.mainDatabaseQueries.selectProgressRevisionState().executeAsOne())
            assertEquals(1, source.currentProjection()?.confirmedNewHexCount(gpx.id))

            // Duplicate FIT replacement cascades loser's receipt and mints NO new receipt for winner.
            val fitDuplicate = ride(provider = SourceProvider.FILE_IMPORT_FIT, startMs = 20_005_000L, hexes = setOf(h2, h3))
            val merge = repo.ingestRideWithDeduplication(fitDuplicate, MultiSourceDeduplicator())
            assertTrue(merge is DeduplicationDecision.MergeDuplicate && merge.upgradedExistingRide)
            advanceUntilIdle()
            assertNull(bundle.mainDb.mainDatabaseQueries.selectRideOpeningDeltaByRideId(gpx.id.value).executeAsOneOrNull())
            assertNull(bundle.mainDb.mainDatabaseQueries.selectRideOpeningDeltaByRideId(fitDuplicate.id.value).executeAsOneOrNull())
            assertNull(source.currentProjection()?.confirmedNewHexCount(fitDuplicate.id))
            assertEquals(ProgressAvailability.PARTIAL, source.currentProjection()?.rideAvailability(fitDuplicate.id))

            // 4. measureOpeningDelta = false (e.g. cold recovery) writes ride without receipt -> null (not 0)
            val rCold = ride(startMs = 30_000_000L, hexes = setOf(h4))
            assertTrue(repo.insertCheckedWalMainRideBlocking(rCold, measureOpeningDelta = false))
            advanceUntilIdle()
            assertNull(bundle.mainDb.mainDatabaseQueries.selectRideOpeningDeltaByRideId(rCold.id.value).executeAsOneOrNull())
            val pCold = assertNotNull(source.currentProjection())
            assertNull(pCold.confirmedNewHexCount(rCold.id))
            assertNull(pCold.confirmedNewHexCountForExport(rCold.id))
            assertEquals(ProgressAvailability.PARTIAL, pCold.rideAvailability(rCold.id))

            // 5. Deleting r1 cascades its receipt, advances history_version = H0 + 1, and r2 stays at 0 (never steals h1/h2!)
            val historyBeforeDelete = bundle.mainDb.mainDatabaseQueries.selectProgressRevisionState().executeAsOne().history_version
            assertTrue(repo.deleteRide(r1.id))
            advanceUntilIdle()

            assertEquals(
                historyBeforeDelete + 1L,
                bundle.mainDb.mainDatabaseQueries.selectProgressRevisionState().executeAsOne().history_version,
            )
            assertNull(bundle.mainDb.mainDatabaseQueries.selectRideOpeningDeltaByRideId(r1.id.value).executeAsOneOrNull())
            val pAfterDelete = assertNotNull(source.currentProjection())
            assertEquals(ProgressAvailability.UNOBSERVABLE, pAfterDelete.rideAvailability(r1.id))
            assertEquals(0, pAfterDelete.confirmedNewHexCount(r2.id))
            assertNull(pAfterDelete.confirmedNewHexCountForExport(r2.id))

            source.closeAndJoin()
        }
    }

    @Test
    fun privacyZoneSaveSetActiveDeleteFenceAndColdRestartContinuity() = runTest {
        val tmpDir = Files.createTempDirectory("traverse-progress-restart")
        try {
            val mainUrl = "jdbc:sqlite:${tmpDir.resolve("main.sqlite")}"
            val hkUrl = "jdbc:sqlite:${tmpDir.resolve("hk.sqlite")}"
            val cacheUrl = "jdbc:sqlite:${tmpDir.resolve("cache.sqlite")}"
            val h1 = HexId(0x8a1f1d48a4c0fffL)
            val h2 = HexId(0x8a1f1d48a4c1fffL)
            val h3 = HexId(0x8a1f1d48a4c2fffL)
            val r1 = ride(startMs = 1_000_000L, hexes = setOf(h1))
            val r2 = ride(startMs = 5_000_000L, hexes = setOf(h2))
            val r3 = ride(startMs = 9_000_000L, hexes = setOf(h3))
            val zone = homeZone(ts = 2_000_000L, active = true)

            JvmStorageFactory.create(mainUrl, hkUrl, cacheUrl).use { bundle ->
                val repo = bundle.repository
                val source = repo.observeMainRideProgress(riderId, this)
                advanceUntilIdle()

                // Commit r1 while activeZones == 0 -> +1
                assertTrue(repo.insertCheckedWalMainRideBlocking(r1, measureOpeningDelta = true))
                advanceUntilIdle()
                assertEquals(1, source.currentProjection()?.confirmedNewHexCount(r1.id))
                assertEquals(1, source.currentProjection()?.confirmedNewHexCountForExport(r1.id))

                // Save active privacy zone -> policy_version = 1, old receipts cleared, projection UNOBSERVABLE
                repo.savePrivacyZone(zone)
                advanceUntilIdle()
                assertEquals(1L, bundle.mainDb.mainDatabaseQueries.selectProgressRevisionState().executeAsOne().policy_version)
                assertTrue(bundle.mainDb.mainDatabaseQueries.selectAllRideOpeningDeltas().executeAsList().isEmpty())
                val blocked = assertNotNull(source.currentProjection())
                assertEquals(ProgressAvailability.UNOBSERVABLE, blocked.availability)
                assertNull(blocked.revision?.policyVersion)
                assertNull(blocked.confirmedRideCount)
                assertNull(blocked.confirmedNewHexCount(r1.id))

                // Commit r2 while activeZones > 0 -> persists ride, mints NO receipt
                repo.saveRide(r2)
                advanceUntilIdle()
                assertNull(bundle.mainDb.mainDatabaseQueries.selectRideOpeningDeltaByRideId(r2.id.value).executeAsOneOrNull())
                assertEquals(ProgressAvailability.UNOBSERVABLE, source.currentProjection()?.availability)

                // Deactivate via setPrivacyZoneActive(false) -> policy_version = 2, A -> B -> A fence
                assertTrue(repo.setPrivacyZoneActive(zone.id, active = false))
                advanceUntilIdle()
                val afterDeactivate = assertNotNull(source.currentProjection())
                assertEquals(2L, afterDeactivate.revision?.policyVersion)
                assertEquals(2, afterDeactivate.confirmedRideCount)
                assertNull(afterDeactivate.confirmedNewHexCount(r1.id))
                assertNull(afterDeactivate.confirmedNewHexCount(r2.id))
                assertEquals(ProgressAvailability.PARTIAL, afterDeactivate.rideAvailability(r1.id))
                assertEquals(ProgressAvailability.PARTIAL, afterDeactivate.rideAvailability(r2.id))

                // Delete zone -> policy_version = 3
                assertTrue(repo.deletePrivacyZone(zone.id))
                assertFalse(repo.deletePrivacyZone(zone.id))
                advanceUntilIdle()
                assertEquals(3L, source.currentProjection()?.revision?.policyVersion)

                // Commit r3 under policy_version = 3 -> +1 receipt persisted
                repo.saveRide(r3)
                advanceUntilIdle()
                assertEquals(1, source.currentProjection()?.confirmedNewHexCount(r3.id))
                assertEquals(1, source.currentProjection()?.confirmedNewHexCountForExport(r3.id))
                source.closeAndJoin()
            }

            // Cold restart: reopen SQLite files and attach a brand-new MainRideProgressSource.
            JvmStorageFactory.create(mainUrl, hkUrl, cacheUrl).use { reopened ->
                val restartedSource = reopened.repository.observeMainRideProgress(riderId, this)
                advanceUntilIdle()

                val proj = assertNotNull(restartedSource.currentProjection())
                assertEquals(3L, proj.revision?.historyVersion)
                assertEquals(3L, proj.revision?.policyVersion)
                assertEquals(3, proj.confirmedRideCount)
                assertNull(proj.confirmedNewHexCount(r1.id))
                assertNull(proj.confirmedNewHexCount(r2.id))
                assertEquals(1, proj.confirmedNewHexCount(r3.id))
                assertEquals(1, proj.confirmedNewHexCountForExport(r3.id))
                restartedSource.closeAndJoin()
            }
        } finally {
            tmpDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun healthKitAndTvbkBackupIsolationAndMatchesCommittedCheckedWalMainRide() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val hHk = HexId(0x8a1f1d48a4d0fffL)
            val hMain = HexId(0x8a1f1d48a4d1fffL)
            val bike = Bike(
                id = id(500L),
                name = "Checked WAL Bike",
                isPrimary = true,
                cumulativeDistanceMeters = 1_000.0,
                createdAtMs = 500L,
            )
            repo.saveBike(bike)

            // 1. HealthKit writes & deletes NEVER touch progress_revision_state or ride_opening_deltas.
            val hkRide = ride(
                provider = SourceProvider.APPLE_HEALTHKIT,
                startMs = 1_000_000L,
                hexes = setOf(hHk),
                externalSourceId = "hk-workout-373",
            )
            assertNotNull(repo.importHealthKitRide(hkRide))
            val revAfterHk = bundle.mainDb.mainDatabaseQueries.selectProgressRevisionState().executeAsOne()
            assertEquals(0L, revAfterHk.history_version)
            assertEquals(0L, revAfterHk.policy_version)
            assertTrue(bundle.mainDb.mainDatabaseQueries.selectAllRideOpeningDeltas().executeAsList().isEmpty())

            // Native ride crossing hHk (HK-only) + hMain credits BOTH hexes because U_before queries main.sqlite only.
            val nativeRide = ride(
                provider = SourceProvider.NATIVE_GPS,
                startMs = 5_000_000L,
                distanceMeters = 15_000.0,
                hexes = setOf(hHk, hMain),
                bikeId = bike.id,
            )
            assertTrue(repo.insertCheckedWalMainRideBlocking(nativeRide, measureOpeningDelta = true))
            val nativeDelta = assertNotNull(
                bundle.mainDb.mainDatabaseQueries.selectRideOpeningDeltaByRideId(nativeRide.id.value).executeAsOneOrNull(),
            )
            assertEquals(2L, nativeDelta.credited_hex_count)

            // Deleting HK data leaves progress_revision_state and ride_opening_deltas completely untouched.
            val revBeforeHkDelete = bundle.mainDb.mainDatabaseQueries.selectProgressRevisionState().executeAsOne()
            repo.deleteAllHealthKitData()
            assertEquals(revBeforeHkDelete, bundle.mainDb.mainDatabaseQueries.selectProgressRevisionState().executeAsOne())
            assertEquals(1, bundle.mainDb.mainDatabaseQueries.selectAllRideOpeningDeltas().executeAsList().size)

            // 2. .tvbk backup excludes ride_opening_deltas & progress_revision_state, and restore never mints receipts.
            val codec = JvmZipArchiveCodec()
            val backupZip = AtlasBackupService(repo, codec).exportBackupZip(exportedAtMs = 9_000_000L)
            val entries = codec.decode(backupZip)
            assertFalse(entries.keys.any { "opening_delta" in it || "progress_revision" in it })
            val allPayload = entries.values.joinToString("\n") { it.decodeToString() }
            assertFalse("ride_opening_deltas" in allPayload)
            assertFalse("progress_revision_state" in allPayload)

            JvmStorageFactory.createInMemory().use { restoredBundle ->
                val summary = AtlasBackupService(restoredBundle.repository, codec).restoreBackupZip(backupZip)
                assertEquals(1, summary.restoredRides)
                assertTrue(restoredBundle.mainDb.mainDatabaseQueries.selectAllRideOpeningDeltas().executeAsList().isEmpty())
                val restoredSource = restoredBundle.repository.observeMainRideProgress(riderId, this)
                advanceUntilIdle()
                assertNull(restoredSource.currentProjection()?.confirmedNewHexCount(nativeRide.id))
                assertEquals(
                    ProgressAvailability.PARTIAL,
                    restoredSource.currentProjection()?.rideAvailability(nativeRide.id),
                )
                restoredSource.closeAndJoin()
            }

            // 3. matchesCommittedCheckedWalMainRide is read-only and ignores subsequent bike odometer changes.
            repo.saveBike(bike.copy(cumulativeDistanceMeters = 999_999.0))
            val revBeforeMatch = bundle.mainDb.mainDatabaseQueries.selectProgressRevisionState().executeAsOne()
            assertTrue(repo.matchesCommittedCheckedWalMainRide(nativeRide))
            assertEquals(revBeforeMatch, bundle.mainDb.mainDatabaseQueries.selectProgressRevisionState().executeAsOne())

            assertFalse(repo.matchesCommittedCheckedWalMainRide(nativeRide.copy(distanceMeters = nativeRide.distanceMeters + 0.01)))
            assertFalse(repo.matchesCommittedCheckedWalMainRide(nativeRide.copy(unlockedHexIds = setOf(hMain))))
            assertFalse(repo.matchesCommittedCheckedWalMainRide(nativeRide.copy(riderId = id(9_999L))))
            assertFalse(repo.matchesCommittedCheckedWalMainRide(nativeRide.copy(provenance = RideProvenance(SourceProvider.FILE_IMPORT_GPX))))
            val missingId = id(8_888L)
            assertFalse(
                repo.matchesCommittedCheckedWalMainRide(
                    nativeRide.copy(id = missingId, track = nativeRide.track?.copy(rideId = missingId)),
                ),
            )
        }
    }

    @Test
    fun largeHexSetOver900AndBlobCodecCorruptionGuards() = runTest {
        // Corrupt blob validation
        assertNull(OpeningDeltaBlobCodec.decodeOrNull(ByteArray(4), 1L))
        assertNull(OpeningDeltaBlobCodec.decodeOrNull(ByteArray(8), -1L))
        val unsorted = OpeningDeltaBlobCodec.encode(setOf(HexId(20L))) + OpeningDeltaBlobCodec.encode(setOf(HexId(10L)))
        assertNull(OpeningDeltaBlobCodec.decodeOrNull(unsorted, 2L))
        val duplicate = OpeningDeltaBlobCodec.encode(setOf(HexId(10L))) + OpeningDeltaBlobCodec.encode(setOf(HexId(10L)))
        assertNull(OpeningDeltaBlobCodec.decodeOrNull(duplicate, 2L))

        // > 900 hexes exercises full selectConfirmedProgressHexIds fallback without SQLite bind limit error.
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val batch1 = (1L..500L).mapTo(LinkedHashSet()) { HexId(0x8a1f1d48a000000L + it) }
            val batch2 = (251L..1200L).mapTo(LinkedHashSet()) { HexId(0x8a1f1d48a000000L + it) }
            val r1 = ride(startMs = 1_000_000L, hexes = batch1)
            val r2 = ride(startMs = 5_000_000L, hexes = batch2)
            repo.saveRide(r1)
            repo.saveRide(r2)

            val source = repo.observeMainRideProgress(riderId, this)
            advanceUntilIdle()
            val proj = assertNotNull(source.currentProjection())
            assertEquals(500, proj.confirmedNewHexCount(r1.id))
            assertEquals(700, proj.confirmedNewHexCount(r2.id))
            assertEquals(700, proj.confirmedNewHexCountForExport(r2.id))
            source.closeAndJoin()
        }
    }
}
