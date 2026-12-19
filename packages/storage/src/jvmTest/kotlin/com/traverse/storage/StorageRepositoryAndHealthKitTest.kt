package com.traverse.storage

import app.cash.sqldelight.db.QueryResult
import com.traverse.storage.backup.AtlasBackupService
import com.traverse.storage.backup.JvmZipArchiveCodec
import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.Bike
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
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
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StorageRepositoryAndHealthKitTest {
    private val rng = Random(49)
    private val riderId = UuidV7.generate(1_765_000_000_000L, rng)
    private val startCell = HexId(0x881f1d4a89fffffL)
    private val res7Cell = HexId(0x871f1d4a8ffffffL)

    private fun id(ts: Long): UuidV7 = UuidV7.generate(ts, rng)

    private fun ride(
        provider: SourceProvider,
        startMs: Long,
        endMs: Long = startMs + 1_800_000L,
        distanceMeters: Double = 15_000.0,
        hexes: Set<HexId>,
        bikeId: UuidV7? = null,
        bundleId: String? = null,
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
                            TrackPoint(52.5145, 13.3501, startMs),
                            TrackPoint(52.5200, 13.3600, endMs),
                        ),
                    ),
                ),
            ),
            provenance = RideProvenance(
                sourceProvider = provider,
                externalSourceBundleId = bundleId,
            ),
        )
    }

    @Test
    fun androidRestoresArchiveWrittenByIosSimulator() = runTest {
        val zip = requireNotNull(javaClass.getResourceAsStream("/atlas/ios.zip")).use { it.readBytes() }
        JvmStorageFactory.createInMemory().use { android ->
            val summary = AtlasBackupService(android.repository, JvmZipArchiveCodec()).restoreBackupZip(zip)
            assertEquals(1, summary.restoredRides)
            val ride = android.repository.getMainRidesOnly().single()
            assertEquals(SourceProvider.FILE_IMPORT_GPX, ride.provenance.sourceProvider)
            assertEquals(1, ride.unlockedHexIds.size)
            assertTrue(android.repository.getHealthKitRidesOnly().isEmpty())
        }
    }

    @Test
    fun portableArchivePreservesNewRideAndLocalEditsAcrossCodecs() = runTest {
        JvmStorageFactory.createInMemory().use { archive ->
            JvmStorageFactory.createInMemory().use { live ->
                val old = ride(SourceProvider.FILE_IMPORT_GPX, 1000, hexes = setOf(startCell))
                val later = ride(SourceProvider.NATIVE_GPS, 9_000_000, hexes = setOf(res7Cell))
                val missing = ride(SourceProvider.FILE_IMPORT_TCX, 18_000_000, hexes = setOf(startCell))
                archive.repository.saveRide(old)
                archive.repository.saveRide(missing)
                live.repository.saveRide(old.copy(title = "Edited locally"))
                live.repository.saveRide(later)
                archive.repository.saveQuotaState(QuotaState(maxSeenWallClockMs = 1000))
                val codec = JvmZipArchiveCodec()
                val androidArchive = AtlasBackupService(archive.repository, codec).exportBackupZip(2000)
                val entries = codec.decode(androidArchive)
                live.repository.restoreAtlasEntries(entries)
                assertEquals(1000L, live.repository.getQuotaState().maxSeenWallClockMs)
                live.repository.saveQuotaState(QuotaState(maxSeenWallClockMs = 2000))
                live.repository.restoreAtlasEntries(entries)
                JvmStorageFactory.createInMemory().use { android ->
                    val iosArchive = codec.encode(live.repository.exportAtlasEntries(3000))
                    AtlasBackupService(android.repository, codec).restoreBackupZip(iosArchive)
                    assertEquals(setOf(old.id, later.id, missing.id), android.repository.getMainRidesOnly().map { it.id }.toSet())
                }
                assertEquals(2000L, live.repository.getQuotaState().maxSeenWallClockMs)
                assertEquals(setOf(old.id, later.id, missing.id), live.repository.getMainRidesOnly().map { it.id }.toSet())
                assertEquals("Edited locally", live.repository.getRideById(old.id)?.title)
                assertEquals(live.repository.computeExpectedUnlockedHexesFromWitnesses(), live.repository.getLiveUnlockedHexes())
            }
        }
    }

    @Test
    fun healthKitImportSupersedesGpxWithoutDisclosingItsWitnesses() = runTest {
        JvmStorageFactory.createInMemory().use { live ->
            val gpx = ride(SourceProvider.FILE_IMPORT_GPX, 1000, hexes = setOf(startCell))
            live.repository.saveRide(gpx)
            val hk = ride(SourceProvider.APPLE_HEALTHKIT, 1001, hexes = setOf(startCell, res7Cell))
                .let { it.copy(provenance = it.provenance.copy(externalSourceId = "workout-id")) }
            assertEquals(1, live.repository.importHealthKitRide(hk)?.size)
            assertEquals(null, live.repository.importHealthKitRide(hk))
            assertEquals(listOf(hk.id), live.repository.getAllRides().map { it.id })
            assertEquals(listOf(gpx), live.repository.getMainRidesOnly())
            assertEquals(live.repository.computeExpectedUnlockedHexesFromWitnesses(), live.repository.getLiveUnlockedHexes())
        }
    }

    @Test
    fun strictDatabaseIsolationRoutesHealthKitOnlyToHkDbAndEnforcesSchemaConstraints() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val h1 = HexId(10_001L)
            val h2 = HexId(10_002L)
            val h3 = HexId(10_003L)

            val nativeRide = ride(SourceProvider.NATIVE_GPS, 1_000_000L, hexes = setOf(h1, h2))
            val hkRide = ride(SourceProvider.APPLE_HEALTHKIT, 2_000_000L, hexes = setOf(h2, h3), bundleId = "com.apple.health")

            repo.saveRide(nativeRide)
            repo.saveRide(hkRide)

            assertEquals(listOf(nativeRide.id), repo.getMainRidesOnly().map { it.id })
            assertEquals(listOf(hkRide.id), repo.getHealthKitRidesOnly().map { it.id })
            assertEquals(2, repo.getAllRides().size)

            // Schema CHECK constraint forbids APPLE_HEALTHKIT rows in main.sqlite!
            assertFails {
                bundle.mainDb.mainDatabaseQueries.upsertRide(
                    id = id(3_000_000L).value,
                    rider_id = riderId.value,
                    bike_id = null,
                    quest_id = null,
                    title = "Forged HK",
                    started_at_ms = 3_000_000L,
                    ended_at_ms = 3_100_000L,
                    distance_meters = 1_000.0,
                    start_h3_res8 = startCell.raw,
                    h3_library_version = 4L,
                    hex_set_format_version = 1L,
                    track_json = null,
                    source_provider = "APPLE_HEALTHKIT",
                    device_manufacturer = null,
                    device_model = null,
                    external_source_id = null,
                    external_source_bundle_id = null,
                    integrity_flag = "CLEAN",
                    social_visibility_eligible = 0L,
                    imported_at_ms = null,
                )
            }

            // Schema CHECK constraint forbids Home Privacy Zone < 500 m!
            assertFails {
                bundle.mainDb.mainDatabaseQueries.upsertPrivacyZone(
                    id = id(3_000_000L).value,
                    name = "Too Small Home",
                    kind = "HOME",
                    center_lat_deg = 52.5,
                    center_lon_deg = 13.35,
                    radius_meters = 250.0,
                    jitter_lat_deg = 0.0,
                    jitter_lon_deg = 0.0,
                    created_at_ms = 1_000L,
                    active = 1L,
                )
            }
        }
    }

    @Test
    fun healthKitGraduationAndExplicitDeletionPreserveSharedHexesAndDropHkOnlyHexes() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val hHkOnly = HexId(20_001L)
            val hShared = HexId(20_002L)
            val hNativeOnly = HexId(20_003L)

            // Step 1: HealthKit ride unlocks hHkOnly + hShared at t=1000
            val hkRide = ride(
                provider = SourceProvider.APPLE_HEALTHKIT,
                startMs = 1_000L,
                hexes = setOf(hHkOnly, hShared),
                bundleId = "com.apple.health",
            )
            repo.saveRide(hkRide)

            val afterHk = repo.getLiveUnlockedHexes().associateBy { it.id }
            assertEquals(setOf(hHkOnly, hShared), afterHk.keys)
            assertTrue(afterHk.getValue(hHkOnly).isHealthKitOnly)
            assertTrue(afterHk.getValue(hShared).isHealthKitOnly)
            assertFalse(afterHk.getValue(hShared).isSocialAndBackupEligible)

            // Step 2: Native GPS ride at t=5000 unlocks hShared + hNativeOnly -> hShared GRADUATES!
            val nativeRide = ride(
                provider = SourceProvider.NATIVE_GPS,
                startMs = 5_000L,
                hexes = setOf(hShared, hNativeOnly),
            )
            repo.saveRide(nativeRide)

            val afterGraduation = repo.getLiveUnlockedHexes().associateBy { it.id }
            assertEquals(setOf(hHkOnly, hShared, hNativeOnly), afterGraduation.keys)
            val graduated = afterGraduation.getValue(hShared)
            assertTrue(graduated.hasNativeOrFileWitness)
            assertTrue(graduated.isSocialAndBackupEligible)
            assertFalse(graduated.isHealthKitOnly)
            assertEquals(
                Hex.PROVENANCE_APPLE_HEALTHKIT or Hex.PROVENANCE_NATIVE_GPS,
                graduated.provenanceBitmask,
            )
            assertEquals(1_000L, graduated.firstUnlockedAtMs)

            // Step 3: Explicit HealthKit deletion removes hk.sqlite and drops hHkOnly while preserving graduated hShared!
            repo.deleteAllHealthKitData()

            assertTrue(repo.getHealthKitRidesOnly().isEmpty())
            val afterRevoke = repo.getLiveUnlockedHexes().associateBy { it.id }
            assertEquals(setOf(hShared, hNativeOnly), afterRevoke.keys)
            assertFalse(hHkOnly in afterRevoke)
            assertEquals(Hex.PROVENANCE_NATIVE_GPS, afterRevoke.getValue(hShared).provenanceBitmask)
            assertEquals(5_000L, afterRevoke.getValue(hShared).firstUnlockedAtMs)
            assertEquals(repo.computeExpectedUnlockedHexesFromWitnesses(), repo.getLiveUnlockedHexes())
        }
    }

    @Test
    fun hypothesis3CiIntegrityInvariantRebuildEqualsLiveAcrossAddDeduplicateDeleteAndHkRevoke() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val dedup = MultiSourceDeduplicator()

            suspend fun assertIntegrityInvariant(step: String) {
                val expected = repo.computeExpectedUnlockedHexesFromWitnesses()
                val live = repo.getLiveUnlockedHexes()
                assertEquals(expected, live, "Live cache drifted from witnesses at step: $step")
            }

            val bike = Bike(
                id = id(100L),
                name = "Endurance Road",
                isPrimary = true,
                cumulativeDistanceMeters = 0.0,
                createdAtMs = 100L,
            )
            repo.saveBike(bike)

            // 1. Add GPX ride (10 km, hexes 1..5)
            val gpxHexes = (1L..5L).mapTo(LinkedHashSet()) { HexId(30_000L + it) }
            val gpxRide = ride(
                provider = SourceProvider.FILE_IMPORT_GPX,
                startMs = 10_000_000L,
                endMs = 11_800_000L,
                distanceMeters = 10_000.0,
                hexes = gpxHexes,
                bikeId = bike.id,
            )
            val d1 = repo.ingestRideWithDeduplication(gpxRide, dedup)
            assertTrue(d1 is DeduplicationDecision.KeepAsDistinct)
            assertIntegrityInvariant("after add GPX")
            assertEquals(10_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

            // 2. Duplicate merge: FIT ride (10.1 km, hexes 1..6) upgrades GPX without double-counting Bike mileage
            val fitHexes = (1L..6L).mapTo(LinkedHashSet()) { HexId(30_000L + it) }
            val fitRide = ride(
                provider = SourceProvider.FILE_IMPORT_FIT,
                startMs = 10_015_000L,
                endMs = 11_815_000L,
                distanceMeters = 10_100.0,
                hexes = fitHexes,
                bikeId = bike.id,
            )
            val d2 = repo.ingestRideWithDeduplication(fitRide, dedup)
            assertTrue(d2 is DeduplicationDecision.MergeDuplicate && d2.upgradedExistingRide)
            assertIntegrityInvariant("after FIT upgrades GPX")
            assertEquals(1, repo.getMainRidesOnly().size)
            assertEquals(10_100.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

            // 3. Add distinct HealthKit ride (hexes 5..8)
            val hkHexes = (5L..8L).mapTo(LinkedHashSet()) { HexId(30_000L + it) }
            val hkRide = ride(
                provider = SourceProvider.APPLE_HEALTHKIT,
                startMs = 20_000_000L,
                endMs = 21_800_000L,
                distanceMeters = 8_000.0,
                hexes = hkHexes,
                bikeId = bike.id,
                bundleId = "com.apple.health",
            )
            val d3 = repo.ingestRideWithDeduplication(hkRide, dedup)
            assertTrue(d3 is DeduplicationDecision.KeepAsDistinct)
            assertIntegrityInvariant("after add HK")

            // 4. Add second distinct Native GPS ride (hexes 1..3 + 9)
            val nativeHexes = setOf(HexId(30_001L), HexId(30_002L), HexId(30_003L), HexId(30_009L))
            val nativeRide = ride(
                provider = SourceProvider.NATIVE_GPS,
                startMs = 30_000_000L,
                endMs = 31_800_000L,
                distanceMeters = 5_000.0,
                hexes = nativeHexes,
                bikeId = bike.id,
            )
            repo.ingestRideWithDeduplication(nativeRide, dedup)
            assertIntegrityInvariant("after add Native GPS")

            // 5. Delete FIT ride -> hexes 1..3 remain via Native GPS, 4 drops, 5..6 remain via HK
            assertTrue(repo.deleteRide(fitRide.id))
            assertIntegrityInvariant("after delete FIT ride")

            // 6. Revoke HealthKit -> hexes 5..8 drop, 1..3 + 9 remain via Native GPS
            repo.deleteAllHealthKitData()
            assertIntegrityInvariant("after HK revoke")

            val liveBeforeFinalRebuild = repo.getLiveUnlockedHexes()
            val rebuilt = repo.rebuildUnlockedHexes()
            assertEquals(liveBeforeFinalRebuild, rebuilt)
            assertEquals(nativeHexes, rebuilt.map { it.id }.toSet())
        }
    }

    @Test
    fun persistenceRoundTripForRegionPacksEntitlementsAndQuotas() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val pack = RegionPack(
                packId = "de-berlin",
                name = "Berlin",
                packVersion = "2026.12.1",
                graphEpochId = "epoch-2026-12",
                hexDenominatorVersion = 2,
                valhallaTileIds = listOf("2/000/123", "2/000/124"),
                totalRideableHexCount = 45_000L,
                sizeBytes = 90_000_000L,
                isDownloaded = true,
                isHomePack = true,
                downloadedAtMs = 123_456L,
            )
            val ent = PersistedEntitlementState(
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = 999_000L,
                lastVerifiedOnlineEpochMs = 500_000L,
                maxSeenWallClockMs = 600_000L,
                activeAccountId = "anon-acct-1",
            )
            val quota = QuotaState(
                onboardingFirstQuestUsed = true,
                smartQuestUsageEpochMs = listOf(100_000L, 200_000L),
                homeRegionPackId = "de-berlin",
                lastHomePackSwitchEpochMs = 150_000L,
                maxSeenWallClockMs = 600_000L,
            )
            val zone = PrivacyZone(
                id = id(1_000L),
                name = "Home",
                kind = PrivacyZoneKind.HOME,
                centerLatDeg = 52.5145,
                centerLonDeg = 13.3501,
                radiusMeters = 500.0,
                jitterLatDeg = 0.0007,
                jitterLonDeg = -0.0004,
                createdAtMs = 1_000L,
                active = true,
            )

            repo.saveRegionPack(pack)
            repo.saveEntitlementState(ent)
            repo.saveQuotaState(quota)
            repo.savePrivacyZone(zone)

            assertEquals(listOf(pack), repo.getAllRegionPacks())
            assertEquals(ent, repo.getEntitlementState())
            assertEquals(quota, repo.getQuotaState())
            assertEquals(listOf(zone), repo.getAllPrivacyZones())
            assertNotNull(repo.getAllRegionPacks().single().downloadedAtMs)
        }
    }

    @Test
    fun codexP0HealthKitBikeMileageIsolatedFromMainDbBackupAndClearedOnHkDelete() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bike = Bike(
                id = id(500L),
                name = "Commuter",
                isPrimary = true,
                cumulativeDistanceMeters = 0.0,
                createdAtMs = 500L,
            )
            repo.saveBike(bike)

            val hkRide = ride(
                provider = SourceProvider.APPLE_HEALTHKIT,
                startMs = 50_000_000L,
                endMs = 51_800_000L,
                distanceMeters = 8_000.0,
                hexes = setOf(HexId(70_001L), HexId(70_002L)),
                bikeId = bike.id,
                bundleId = "com.apple.health",
            )
            val d1 = repo.ingestRideWithDeduplication(hkRide)
            assertTrue(d1 is DeduplicationDecision.KeepAsDistinct)

            // main.sqlite Bike MUST have 0 HK-derived km (backup-eligible clean), while display distance shows 8 km.
            assertEquals(0.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)
            assertEquals(8_000.0, repo.getBikeDisplayDistanceMeters(bike.id), 1e-6)

            // Backup .zip must export 0 km for Bike and 0 rides!
            val codec = com.traverse.storage.backup.JvmZipArchiveCodec()
            val backupZip = com.traverse.storage.backup.AtlasBackupService(repo, codec).exportBackupZip(60_000_000L)
            val bikesJson = codec.decode(backupZip).getValue("bikes.json").decodeToString()
            assertFalse("8000" in bikesJson, "HealthKit mileage leaked into bikes.json backup: $bikesJson")

            // Deleting HK data clears display distance back to 0 km as well.
            repo.deleteAllHealthKitData()
            assertEquals(0.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)
            assertEquals(0.0, repo.getBikeDisplayDistanceMeters(bike.id), 1e-6)
        }
    }

    @Test
    fun codexP0CrossDbDedupPreservesNonHkWitnessesInBothImportOrders() = runTest {
        val sharedHexes = (1L..10L).mapTo(LinkedHashSet()) { HexId(80_000L + it) }

        // Order A: GPX first, then matching HealthKit (HK has higher display priority 2 > 1).
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val gpx = ride(SourceProvider.FILE_IMPORT_GPX, 60_000_000L, distanceMeters = 10_000.0, hexes = sharedHexes)
            val hk = ride(
                SourceProvider.APPLE_HEALTHKIT,
                60_010_000L,
                distanceMeters = 10_050.0,
                hexes = sharedHexes,
                bundleId = "com.apple.health",
            )

            assertTrue(repo.ingestRideWithDeduplication(gpx) is DeduplicationDecision.KeepAsDistinct)
            val merge = repo.ingestRideWithDeduplication(hk)
            assertTrue(merge is DeduplicationDecision.MergeDuplicate && merge.upgradedExistingRide)

            // 1 canonical display ride (HK), yet GPX non-HK witnesses remain in main.sqlite -> all hexes graduated!
            assertEquals(listOf(hk.id), repo.getAllRides().map { it.id })
            assertEquals(listOf(gpx.id), repo.getMainRidesOnly().map { it.id })
            assertTrue(repo.getLiveUnlockedHexes().all { it.hasNativeOrFileWitness && it.isSocialAndBackupEligible })
            assertEquals(repo.computeExpectedUnlockedHexesFromWitnesses(), repo.getLiveUnlockedHexes())

            // Deleting HealthKit restores GPX as visible and keeps 100% of GPX hexes intact!
            repo.deleteAllHealthKitData()
            assertEquals(listOf(gpx.id), repo.getAllRides().map { it.id })
            assertEquals(sharedHexes, repo.getLiveUnlockedHexes().map { it.id }.toSet())
            assertEquals(repo.computeExpectedUnlockedHexesFromWitnesses(), repo.getLiveUnlockedHexes())
        }

        // Order B: HealthKit first, then matching GPX -> GPX still records non-HK witnesses (Graduation Rule!).
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val hk = ride(
                SourceProvider.APPLE_HEALTHKIT,
                70_000_000L,
                distanceMeters = 10_050.0,
                hexes = sharedHexes,
                bundleId = "com.apple.health",
            )
            val gpx = ride(SourceProvider.FILE_IMPORT_GPX, 70_010_000L, distanceMeters = 10_000.0, hexes = sharedHexes)

            assertTrue(repo.ingestRideWithDeduplication(hk) is DeduplicationDecision.KeepAsDistinct)
            assertTrue(repo.getLiveUnlockedHexes().all { it.isHealthKitOnly })

            val merge = repo.ingestRideWithDeduplication(gpx)
            assertTrue(merge is DeduplicationDecision.MergeDuplicate && !merge.upgradedExistingRide)

            // Canonical display stays HK, while all hexes graduated via GPX witness in main.sqlite!
            assertEquals(listOf(hk.id), repo.getAllRides().map { it.id })
            assertTrue(repo.getLiveUnlockedHexes().all { it.hasNativeOrFileWitness && !it.isHealthKitOnly })
            assertEquals(repo.computeExpectedUnlockedHexesFromWitnesses(), repo.getLiveUnlockedHexes())

            repo.deleteAllHealthKitData()
            assertEquals(listOf(gpx.id), repo.getAllRides().map { it.id })
            assertEquals(sharedHexes, repo.getLiveUnlockedHexes().map { it.id }.toSet())
            assertEquals(repo.computeExpectedUnlockedHexesFromWitnesses(), repo.getLiveUnlockedHexes())
        }
    }

    @Test
    fun codexP1ReImportingSameRideIdIsIdempotentAndDoesNotDoubleCountBikeDistance() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bike = Bike(
                id = id(900L),
                name = "Gravel",
                isPrimary = true,
                cumulativeDistanceMeters = 0.0,
                createdAtMs = 900L,
            )
            repo.saveBike(bike)

            val fitRide = ride(
                provider = SourceProvider.FILE_IMPORT_FIT,
                startMs = 90_000_000L,
                distanceMeters = 10_000.0,
                hexes = setOf(HexId(90_001L), HexId(90_002L)),
                bikeId = bike.id,
            )
            val first = repo.ingestRideWithDeduplication(fitRide)
            assertTrue(first is DeduplicationDecision.KeepAsDistinct)
            assertEquals(10_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

            // Re-importing the exact same Ride.id must be a clean idempotent no-op!
            val replay = repo.ingestRideWithDeduplication(fitRide)
            assertTrue(replay is DeduplicationDecision.IdempotentUpdate)
            assertEquals(1, repo.getMainRidesOnly().size)
            assertEquals(10_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

            // Updating the same Ride.id with corrected distance adjusts by delta (+500 m -> 10.5 km).
            val updated = fitRide.copy(distanceMeters = 10_500.0)
            val updateDecision = repo.ingestRideWithDeduplication(updated)
            assertTrue(updateDecision is DeduplicationDecision.IdempotentUpdate)
            assertEquals(10_500.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)
        }
    }

    @Test
    fun codexRound2UpdatingHealthKitRidePreservesSupersessionLinkAndDisplayDistance() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bike = Bike(
                id = id(950L),
                name = "All-Road",
                isPrimary = true,
                cumulativeDistanceMeters = 0.0,
                createdAtMs = 950L,
            )
            repo.saveBike(bike)

            val hexes = (1L..10L).mapTo(LinkedHashSet()) { HexId(95_000L + it) }
            val gpx = ride(
                provider = SourceProvider.FILE_IMPORT_GPX,
                startMs = 95_000_000L,
                distanceMeters = 10_000.0,
                hexes = hexes,
                bikeId = bike.id,
            )
            val hk = ride(
                provider = SourceProvider.APPLE_HEALTHKIT,
                startMs = 95_010_000L,
                distanceMeters = 10_100.0,
                hexes = hexes,
                bikeId = bike.id,
                bundleId = "com.apple.health",
            )

            repo.ingestRideWithDeduplication(gpx)
            repo.ingestRideWithDeduplication(hk)
            assertEquals(listOf(hk.id), repo.getAllRides().map { it.id })
            assertEquals(10_100.0, repo.getBikeDisplayDistanceMeters(bike.id), 1e-6)

            // Update the HK ride's title with the same Ride.id -> ON DELETE CASCADE must NOT drop hk_supersedes_main_ride!
            val renamedHk = hk.copy(title = "Renamed HealthKit Ride")
            val replay = repo.ingestRideWithDeduplication(renamedHk)
            assertTrue(replay is DeduplicationDecision.IdempotentUpdate)
            assertEquals(listOf(hk.id), repo.getAllRides().map { it.id })
            assertEquals("Renamed HealthKit Ride", repo.getRideById(hk.id)!!.title)
            assertEquals(10_100.0, repo.getBikeDisplayDistanceMeters(bike.id), 1e-6)
            assertEquals(repo.computeExpectedUnlockedHexesFromWitnesses(), repo.getLiveUnlockedHexes())
        }
    }

    @Test
    fun codexRound2MainDbUpgradeRollsBackAtomicallyOnWriteFailure() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bike = Bike(
                id = id(980L),
                name = "Atomic Test Bike",
                isPrimary = true,
                cumulativeDistanceMeters = 0.0,
                createdAtMs = 980L,
            )
            repo.saveBike(bike)

            val hexes = (1L..10L).mapTo(LinkedHashSet()) { HexId(98_000L + it) }
            val gpx = ride(
                provider = SourceProvider.FILE_IMPORT_GPX,
                startMs = 98_000_000L,
                distanceMeters = 10_000.0,
                hexes = hexes,
                bikeId = bike.id,
            )
            repo.ingestRideWithDeduplication(gpx)
            assertEquals(10_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

            // Install a SQLite trigger that aborts inserting the FIT winner to simulate mid-upgrade failure.
            bundle.mainDriver.execute(
                identifier = null,
                sql = "CREATE TRIGGER fail_fit_insert BEFORE INSERT ON rides WHEN NEW.source_provider = 'FILE_IMPORT_FIT' BEGIN SELECT RAISE(ABORT, 'simulated disk error'); END;",
                parameters = 0,
            )

            val fitWinner = ride(
                provider = SourceProvider.FILE_IMPORT_FIT,
                startMs = 98_010_000L,
                distanceMeters = 10_100.0,
                hexes = hexes,
                bikeId = bike.id,
            )
            assertFails { repo.ingestRideWithDeduplication(fitWinner) }

            // Atomicity check: original GPX ride, witnesses, Bike mileage (10 km), and unlocked_hexes MUST survive intact!
            assertEquals(listOf(gpx.id), repo.getMainRidesOnly().map { it.id })
            assertEquals(10_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)
            assertEquals(hexes, repo.getLiveUnlockedHexes().map { it.id }.toSet())
            assertEquals(repo.computeExpectedUnlockedHexesFromWitnesses(), repo.getLiveUnlockedHexes())
        }
    }

    @Test
    fun codexRound3DeleteRideSubtractsBikeDistanceAndFileBackedFactoryReopensExistingDatabases() = runTest {
        val tmpDir = java.nio.file.Files.createTempDirectory("traverse-storage-reopen")
        try {
            val mainUrl = "jdbc:sqlite:${tmpDir.resolve("main.sqlite")}"
            val hkUrl = "jdbc:sqlite:${tmpDir.resolve("hk.sqlite")}"
            val cacheUrl = "jdbc:sqlite:${tmpDir.resolve("cache.sqlite")}"

            val bike = Bike(
                id = id(1_100L),
                name = "Touring",
                isPrimary = true,
                cumulativeDistanceMeters = 0.0,
                createdAtMs = 1_100L,
            )
            val ride1 = ride(
                provider = SourceProvider.NATIVE_GPS,
                startMs = 110_000_000L,
                distanceMeters = 10_000.0,
                hexes = setOf(HexId(110_001L)),
                bikeId = bike.id,
            )

            // First open: create schemas, save Bike & Ride, delete Ride -> Bike mileage returns to 0, re-import -> 10 km.
            JvmStorageFactory.create(mainUrl, hkUrl, cacheUrl).use { bundle ->
                val repo = bundle.repository
                repo.saveBike(bike)
                repo.ingestRideWithDeduplication(ride1)
                assertEquals(10_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

                assertTrue(repo.deleteRide(ride1.id))
                assertEquals(0.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

                repo.ingestRideWithDeduplication(ride1)
                assertEquals(10_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)
            }

            // Second open on existing SQLite files MUST succeed without "table rides already exists" and retain all data!
            JvmStorageFactory.create(mainUrl, hkUrl, cacheUrl).use { reopened ->
                assertEquals(listOf(ride1.id), reopened.repository.getMainRidesOnly().map { it.id })
                assertEquals(10_000.0, reopened.repository.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)
                assertEquals(setOf(HexId(110_001L)), reopened.repository.getLiveUnlockedHexes().map { it.id }.toSet())
            }

            // Third open with missing/evicted cache.sqlite (simulating OS backup restore per ADR-003 §2.1):
            // factory MUST automatically rebuild unlocked_hexes from main.sqlite + hk.sqlite witnesses!
            java.nio.file.Files.deleteIfExists(tmpDir.resolve("cache.sqlite"))
            JvmStorageFactory.create(mainUrl, hkUrl, cacheUrl).use { recovered ->
                assertEquals(setOf(HexId(110_001L)), recovered.repository.getLiveUnlockedHexes().map { it.id }.toSet())
                assertEquals(
                    recovered.repository.computeExpectedUnlockedHexesFromWitnesses(),
                    recovered.repository.getLiveUnlockedHexes(),
                )
            }
            // Fourth open with stale existing cache.sqlite (simulating crash between mainDb commit and cache update):
            // factory MUST still reconcile unlocked_hexes on open!
            JvmStorageFactory.create(mainUrl, hkUrl, cacheUrl).use { staleSim ->
                staleSim.cacheDb.unlockedHexCacheDatabaseQueries.deleteAllUnlockedHexes()
                assertTrue(staleSim.repository.getLiveUnlockedHexes().isEmpty())
            }
            JvmStorageFactory.create(mainUrl, hkUrl, cacheUrl).use { reconciled ->
                assertEquals(setOf(HexId(110_001L)), reconciled.repository.getLiveUnlockedHexes().map { it.id }.toSet())
            }
        } finally {
            tmpDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun activePrivacyZonesBridgeJsonEncodesDefaultsAndAllSwiftExpectedFields() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val zone = PrivacyZone(
                id = id(1_765_100_000_000L),
                name = "Дом",
                kind = PrivacyZoneKind.HOME,
                centerLatDeg = 55.7512,
                centerLonDeg = 37.6184,
                radiusMeters = 500.0,
                jitterLatDeg = 0.0012,
                jitterLonDeg = -0.0015,
                createdAtMs = 1_765_100_000_000L,
                active = true,
            )
            bundle.repository.savePrivacyZoneBlocking(zone)

            val rawJson = bundle.repository.activePrivacyZonesJsonBlocking()
            assertTrue(rawJson.contains("\"active\":true"), "Bridge JSON must encode default active=true: $rawJson")
            for (key in listOf(
                "\"id\"",
                "\"name\"",
                "\"kind\"",
                "\"centerLatDeg\"",
                "\"centerLonDeg\"",
                "\"radiusMeters\"",
                "\"jitterLatDeg\"",
                "\"jitterLonDeg\"",
                "\"createdAtMs\"",
                "\"active\"",
            )) {
                assertTrue(rawJson.contains(key), "Bridge JSON missing expected key $key: $rawJson")
            }

            val roundTripped = StorageRepository.BRIDGE_JSON.decodeFromString<List<PrivacyZone>>(rawJson)
            assertEquals(listOf(zone), roundTripped)
        }
    }

    @Test
    fun ingestMainRideBlockingDeduplicatesRepeatedImportsAndUpgradesByPriority() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val hexes = setOf(HexId(90_001L), HexId(90_002L), HexId(90_003L))

            val firstGpx = ride(
                provider = SourceProvider.FILE_IMPORT_GPX,
                startMs = 50_000_000L,
                endMs = 51_200_000L,
                distanceMeters = 5_000.0,
                hexes = hexes,
            )
            val duplicateGpx = ride(
                provider = SourceProvider.FILE_IMPORT_GPX,
                startMs = 50_000_000L,
                endMs = 51_200_000L,
                distanceMeters = 5_000.0,
                hexes = hexes,
            )
            val upgradedFit = ride(
                provider = SourceProvider.FILE_IMPORT_FIT,
                startMs = 50_000_000L,
                endMs = 51_200_000L,
                distanceMeters = 5_000.0,
                hexes = hexes,
            )

            assertEquals(firstGpx.id.value, repo.ingestMainRideBlocking(firstGpx))
            assertEquals(firstGpx.id.value, repo.ingestMainRideBlocking(duplicateGpx))
            assertEquals(1, repo.getMainRidesOnly().size)

            assertEquals(upgradedFit.id.value, repo.ingestMainRideBlocking(upgradedFit))
            val mainRides = repo.getMainRidesOnly()
            assertEquals(1, mainRides.size)
            assertEquals(SourceProvider.FILE_IMPORT_FIT, mainRides.single().provenance.sourceProvider)
        }
    }

    @Test
    fun saveBikeIngestRideAndBackupRestorePreserveExtendedGarageColumns() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val driver = bundle.mainDriver
            val repo = bundle.repository

            driver.execute(null, "ALTER TABLE bikes ADD COLUMN valhalla_profile TEXT NOT NULL DEFAULT '';", 0)
            driver.execute(null, "ALTER TABLE bikes ADD COLUMN chain_km_offset REAL NOT NULL DEFAULT 0.0;", 0)
            driver.execute(null, "ALTER TABLE bikes ADD COLUMN chain_km_limit REAL NOT NULL DEFAULT 300.0;", 0)
            driver.execute(null, "ALTER TABLE bikes ADD COLUMN pads_km_offset REAL NOT NULL DEFAULT 0.0;", 0)
            driver.execute(null, "ALTER TABLE bikes ADD COLUMN pads_km_limit REAL NOT NULL DEFAULT 1500.0;", 0)
            driver.execute(null, "ALTER TABLE bikes ADD COLUMN is_default INTEGER NOT NULL DEFAULT 0;", 0)

            val bikeId = id(60_000_000L)
            val bike = Bike(
                id = bikeId,
                name = "Canyon Endurace",
                brand = "ROAD",
                isPrimary = true,
                cumulativeDistanceMeters = 0.0,
                createdAtMs = 60_000_000L,
            )
            repo.saveBike(bike)
            driver.execute(
                null,
                "UPDATE bikes SET valhalla_profile = 'ROAD', chain_km_offset = 42.5, chain_km_limit = 450.0, pads_km_offset = 120.0, pads_km_limit = 1800.0, is_default = 1 WHERE id = ?;",
                1,
            ) {
                bindString(0, bikeId.value)
            }

            // Trigger adjustMainBikeDistanceInCurrentTransaction via ingestMainRideBlocking
            val imported = ride(
                provider = SourceProvider.FILE_IMPORT_GPX,
                startMs = 60_100_000L,
                endMs = 60_700_000L,
                distanceMeters = 12_500.0,
                hexes = setOf(HexId(95_001L)),
                bikeId = bikeId,
            )
            repo.ingestMainRideBlocking(imported)

            // Trigger AtlasBackupService restore over the existing bike row
            val codec = JvmZipArchiveCodec()
            val backupService = AtlasBackupService(repo, codec)
            val zip = backupService.exportBackupZip(60_800_000L)
            backupService.restoreBackupZip(zip)

            // Verify distance updated AND all 6 extended garage columns remained intact!
            val updatedBike = requireNotNull(repo.getBikeById(bikeId))
            assertEquals(12_500.0, updatedBike.cumulativeDistanceMeters)

            val extended = driver.executeQuery(
                identifier = null,
                sql = "SELECT valhalla_profile, chain_km_offset, chain_km_limit, pads_km_offset, pads_km_limit, is_default FROM bikes WHERE id = ?;",
                mapper = { cursor ->
                    assertTrue(cursor.next().value)
                    QueryResult.Value(
                        listOf(
                            cursor.getString(0),
                            cursor.getDouble(1),
                            cursor.getDouble(2),
                            cursor.getDouble(3),
                            cursor.getDouble(4),
                            cursor.getLong(5),
                        ),
                    )
                },
                parameters = 1,
                binders = { bindString(0, bikeId.value) },
            ).value

            assertEquals("ROAD", extended[0])
            assertEquals(42.5, extended[1])
            assertEquals(450.0, extended[2])
            assertEquals(120.0, extended[3])
            assertEquals(1800.0, extended[4])
            assertEquals(1L, extended[5])
        }
    }

    @Test
    fun getDatabaseSummaryAndAssignUnownedMainRidesToBikeWorkTransactionally() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val bike1 = Bike(
                id = id(70_000_000L),
                name = "Gravel One",
                brand = "LIGHT_GRAVEL",
                isPrimary = true,
                cumulativeDistanceMeters = 0.0,
                createdAtMs = 70_000_000L,
            )
            val bike2 = Bike(
                id = id(70_000_100L),
                name = "City Commuter",
                brand = "CITY",
                isPrimary = false,
                cumulativeDistanceMeters = 5_000.0,
                createdAtMs = 70_000_100L,
            )
            repo.saveBike(bike1)
            repo.saveBike(bike2)

            val unowned1 = ride(
                provider = SourceProvider.NATIVE_GPS,
                startMs = 70_100_000L,
                distanceMeters = 10_000.0,
                hexes = setOf(HexId(96_001L), HexId(96_002L)),
                bikeId = null,
            )
            val unowned2 = ride(
                provider = SourceProvider.FILE_IMPORT_GPX,
                startMs = 70_200_000L,
                distanceMeters = 4_500.0,
                hexes = setOf(HexId(96_002L), HexId(96_003L)),
                bikeId = null,
            )
            val owned = ride(
                provider = SourceProvider.FILE_IMPORT_FIT,
                startMs = 70_300_000L,
                distanceMeters = 5_000.0,
                hexes = setOf(HexId(96_004L)),
                bikeId = bike2.id,
            )
            val hkRide = ride(
                provider = SourceProvider.APPLE_HEALTHKIT,
                startMs = 70_400_000L,
                distanceMeters = 8_000.0,
                hexes = setOf(HexId(96_005L)),
                bikeId = null,
            )
            repo.saveRide(unowned1)
            repo.saveRide(unowned2)
            repo.saveRide(owned)
            repo.saveRide(hkRide)

            repo.savePrivacyZone(
                PrivacyZone(
                    id = id(70_500_000L),
                    name = "Home",
                    kind = PrivacyZoneKind.HOME,
                    centerLatDeg = 55.75,
                    centerLonDeg = 37.61,
                    radiusMeters = 500.0,
                    jitterLatDeg = 0.0005,
                    jitterLonDeg = -0.0005,
                    createdAtMs = 70_500_000L,
                    active = true,
                ),
            )
            repo.savePrivacyZone(
                PrivacyZone(
                    id = id(70_500_100L),
                    name = "Paused",
                    kind = PrivacyZoneKind.CUSTOM,
                    centerLatDeg = 55.76,
                    centerLonDeg = 37.62,
                    radiusMeters = 300.0,
                    jitterLatDeg = 0.0004,
                    jitterLonDeg = 0.0004,
                    createdAtMs = 70_500_100L,
                    active = false,
                ),
            )

            // Non-existent bike returns 0 without mutating rides
            assertEquals(0, repo.assignUnownedMainRidesToBike(id(70_999_999L)))

            val assignedCount = repo.assignUnownedMainRidesToBike(bike1.id)
            assertEquals(2, assignedCount)
            // Idempotent second call assigns 0 more
            assertEquals(0, repo.assignUnownedMainRidesToBike(bike1.id))

            val updatedBike1 = requireNotNull(repo.getBikeById(bike1.id))
            assertEquals(14_500.0, updatedBike1.cumulativeDistanceMeters, 1e-6)
            assertEquals(bike1.id, repo.getRideById(unowned1.id)?.bikeId)
            assertEquals(bike1.id, repo.getRideById(unowned2.id)?.bikeId)
            assertEquals(bike2.id, repo.getRideById(owned.id)?.bikeId)
            // HK ride remains untouched in hk.sqlite
            assertEquals(null, repo.getRideById(hkRide.id)?.bikeId)

            val summary = repo.getDatabaseSummary(mainDatabaseSizeBytes = 131_072L)
            assertEquals(3, summary.mainRideCount)
            assertEquals(4, summary.totalRideCount)
            assertEquals(5, summary.unlockedHexCount)
            assertEquals(1, summary.activePrivacyZoneCount)
            assertEquals(2, summary.bikeCount)
            assertEquals(131_072L, summary.mainDatabaseSizeBytes)
        }
    }
}
