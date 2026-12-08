package com.traverse.storage

import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.Bike
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.Clock
import com.traverse.domain.privacy.PrivacyZonePolicy
import com.traverse.storage.backup.AtlasBackupSecurityException
import com.traverse.storage.backup.AtlasBackupService
import com.traverse.storage.backup.JvmZipArchiveCodec
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AtlasBackupAndEndToEndFlowTest {
    private val rng = Random(47)
    private val codec = JvmZipArchiveCodec()

    private fun id(ts: Long): UuidV7 = UuidV7.generate(ts, rng)

    @Test
    fun restorePreservesThreeQuestUsesAtSameTimestampAfterClockRollback() = runTest {
        val highWaterMark = 1_765_000_000_000L
        val engine = EntitlementEngine(Clock { highWaterMark - 60_000L })
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val service = AtlasBackupService(repo, codec)
            var quota = QuotaState(maxSeenWallClockMs = highWaterMark)
            quota = engine.recordQuestGenerationResult(quota, isOnboardingFirstQuest = false, succeeded = true)
            repo.saveQuotaState(quota)
            val oneUseBackup = service.exportBackupZip(exportedAtMs = highWaterMark)
            val oneUse = quota
            repeat(2) {
                quota = engine.recordQuestGenerationResult(quota, isOnboardingFirstQuest = false, succeeded = true)
            }
            repo.saveQuotaState(quota)
            val threeUseBackup = service.exportBackupZip(exportedAtMs = highWaterMark)
            repo.saveQuotaState(oneUse)
            for (backup in listOf(threeUseBackup, threeUseBackup, oneUseBackup)) {
                service.restoreBackupZip(backup)
                val restored = repo.getQuotaState()
                assertEquals(List(3) { highWaterMark }, restored.smartQuestUsageEpochMs)
                assertEquals(0, engine.remainingFreeSmartQuests(restored))
            }
        }
    }

    @Test
    fun restoringOlderQuotaPreservesLaterUsageAndHomePackSwitch() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val service = AtlasBackupService(repo, codec)
            val archived = QuotaState(
                smartQuestUsageEpochMs = listOf(10L, 20L),
                homeRegionPackId = "old",
                lastHomePackSwitchEpochMs = 10L,
                maxSeenWallClockMs = 20L,
            )
            repo.saveQuotaState(archived)
            val backup = service.exportBackupZip(exportedAtMs = 21L)
            val local = QuotaState(
                onboardingFirstQuestUsed = true,
                smartQuestUsageEpochMs = listOf(20L, 30L),
                homeRegionPackId = "new",
                lastHomePackSwitchEpochMs = 30L,
                maxSeenWallClockMs = 40L,
            )
            repo.saveQuotaState(local)
            repeat(2) { service.restoreBackupZip(backup) }
            assertEquals(local.copy(smartQuestUsageEpochMs = listOf(10L, 20L, 30L)), repo.getQuotaState())
        }
    }

    @Test
    fun endToEndFlowBackupZeroHealthKitPhiGraduationAndIdempotentRestore() = runTest {
        val riderId = id(1_765_000_000_000L)
        val hexNativeOnly = HexId(40_001L)
        val hexShared = HexId(40_002L)
        val hexHkOnly = HexId(40_003L)

        val bike = Bike(
            id = id(1_765_000_000_100L),
            name = "Gravel Primary",
            brand = "Specialized",
            model = "Diverge",
            isPrimary = true,
            cumulativeDistanceMeters = 24_500.0,
            createdAtMs = 1_765_000_000_100L,
        )
        val homeZone = PrivacyZonePolicy.createZone(
            id = id(1_765_000_000_200L),
            name = "Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 52.5145,
            centerLonDeg = 13.3501,
            radiusMeters = 500.0,
            createdAtMs = 1_765_000_000_200L,
            random = Random(1234),
        )
        val pack = RegionPack(
            packId = "de-berlin",
            name = "Berlin",
            packVersion = "2026.12.1",
            graphEpochId = "epoch-2026-12",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("2/000/123"),
            totalRideableHexCount = 30_000L,
            sizeBytes = 64_000_000L,
            isDownloaded = true,
            isHomePack = true,
            downloadedAtMs = 1_765_000_000_300L,
        )
        val nativeRideId = id(1_765_000_010_000L)
        val nativeRide = Ride(
            id = nativeRideId,
            riderId = riderId,
            bikeId = bike.id,
            title = "Morning Tiergarten Exploration",
            startedAtMs = 1_765_000_010_000L,
            endedAtMs = 1_765_000_020_000L,
            distanceMeters = 24_500.0,
            startH3Res8 = HexId(0x881f1d4a89fffffL),
            unlockedHexIds = setOf(hexNativeOnly, hexShared),
            res7FilterHexIds = setOf(HexId(0x871f1d4a8ffffffL)),
            track = Track(
                id = id(1_765_000_010_001L),
                rideId = nativeRideId,
                segments = listOf(
                    TrackSegment(
                        index = 0,
                        points = listOf(
                            TrackPoint(52.5145, 13.3501, 1_765_000_010_000L),
                            TrackPoint(52.5210, 13.3700, 1_765_000_020_000L),
                        ),
                    ),
                ),
            ),
            provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
        )
        val hkRideId = id(1_765_000_050_000L)
        val hkRide = Ride(
            id = hkRideId,
            riderId = riderId,
            title = "Apple Watch Ride (HK PHI)",
            startedAtMs = 1_765_000_050_000L,
            endedAtMs = 1_765_000_060_000L,
            distanceMeters = 12_000.0,
            startH3Res8 = HexId(0x881f1d4a89fffffL),
            unlockedHexIds = setOf(hexShared, hexHkOnly),
            provenance = RideProvenance(
                sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                externalSourceBundleId = "com.apple.health",
            ),
        )
        val entState = PersistedEntitlementState(
            planType = PlanType.PRO_ANNUAL,
            paidThroughEpochMs = 1_796_536_000_000L,
            lastVerifiedOnlineEpochMs = 1_765_000_000_000L,
            maxSeenWallClockMs = 1_765_000_060_000L,
            activeAccountId = "acct-e2e",
        )
        val quotaState = QuotaState(
            onboardingFirstQuestUsed = true,
            smartQuestUsageEpochMs = listOf(1_765_000_005_000L),
            homeRegionPackId = "de-berlin",
            maxSeenWallClockMs = 1_765_000_060_000L,
        )

        val backupZip: ByteArray
        JvmStorageFactory.createInMemory().use { sourceBundle ->
            val repo = sourceBundle.repository
            val backupService = AtlasBackupService(repo, codec)

            // 1. Setup Bike, Privacy Zone (500 m), Region Pack, Entitlement/Quota
            repo.saveBike(bike)
            repo.savePrivacyZone(homeZone)
            repo.saveRegionPack(pack)
            repo.saveEntitlementState(entState)
            repo.saveQuotaState(quotaState)

            // 2. Record NATIVE_GPS Ride + import APPLE_HEALTHKIT Ride with overlapping hexes
            repo.saveRide(nativeRide)
            repo.saveRide(hkRide)

            // 3. Verify unlocked_hexes contains all 3 hexes (hShared graduated, hHkOnly HK-only)
            val liveMap = repo.getLiveUnlockedHexes().associateBy { it.id }
            assertEquals(setOf(hexNativeOnly, hexShared, hexHkOnly), liveMap.keys)
            assertTrue(liveMap.getValue(hexShared).hasNativeOrFileWitness)
            assertTrue(liveMap.getValue(hexHkOnly).isHealthKitOnly)
            assertEquals(repo.computeExpectedUnlockedHexesFromWitnesses(), repo.getLiveUnlockedHexes())

            // 4. Export .zip Atlas Backup (Hypothesis 2: 0 HealthKit PHI & 0 HK-only hexes!)
            backupZip = backupService.exportBackupZip(exportedAtMs = 1_765_000_100_000L)
            val backupZipRepeat = backupService.exportBackupZip(exportedAtMs = 1_765_000_100_000L)
            assertContentEquals(backupZip, backupZipRepeat, "Backup .zip output must be deterministic")

            val decodedEntries = codec.decode(backupZip)
            val allText = decodedEntries.values.joinToString("\n") { it.decodeToString() }
            assertFalse("APPLE_HEALTHKIT" in allText, "Backup .zip leaked APPLE_HEALTHKIT string!")
            assertFalse(hkRideId.value in allText, "Backup .zip leaked HealthKit ride ID!")
            assertFalse(hexHkOnly.raw.toString() in allText, "Backup .zip leaked HK-only Hex!")
            assertTrue(nativeRideId.value in allText)

            // 5. Delete local HealthKit data -> shared hex survives (Graduation), HK-only hex disappears
            repo.deleteAllHealthKitData()
            val afterDeleteHk = repo.getLiveUnlockedHexes().associateBy { it.id }
            assertEquals(setOf(hexNativeOnly, hexShared), afterDeleteHk.keys)
            assertFalse(hexHkOnly in afterDeleteHk)
            assertEquals(Hex.PROVENANCE_NATIVE_GPS, afterDeleteHk.getValue(hexShared).provenanceBitmask)
            assertEquals(repo.computeExpectedUnlockedHexesFromWitnesses(), repo.getLiveUnlockedHexes())
        }

        // 6. Restore .zip into a completely empty SQLite database bundle & verify idempotency
        JvmStorageFactory.createInMemory().use { targetBundle ->
            val targetRepo = targetBundle.repository
            val targetBackupService = AtlasBackupService(targetRepo, codec)

            val summary1 = targetBackupService.restoreBackupZip(backupZip)
            assertEquals(1, summary1.restoredRides)
            assertEquals(1, summary1.restoredBikes)
            assertEquals(1, summary1.restoredPrivacyZones)
            assertEquals(1, summary1.restoredRegionPacks)
            assertEquals(2, summary1.rebuiltUnlockedHexCount)

            // Second restore must be 100% idempotent with 0 duplicates
            val summary2 = targetBackupService.restoreBackupZip(backupZip)
            assertEquals(summary1, summary2)

            assertEquals(listOf(nativeRide), targetRepo.getMainRidesOnly())
            assertTrue(targetRepo.getHealthKitRidesOnly().isEmpty())
            assertEquals(listOf(bike), targetRepo.getAllBikes())
            assertEquals(listOf(homeZone), targetRepo.getAllPrivacyZones())
            // Binary Region Pack map/routing files are excluded from backup (ADR-003 §2.1):
            // on a fresh device, metadata restores with isDownloaded = false until actually downloaded locally.
            assertEquals(listOf(pack.copy(isDownloaded = false, downloadedAtMs = null)), targetRepo.getAllRegionPacks())
            assertEquals(entState, targetRepo.getEntitlementState())
            assertEquals(quotaState, targetRepo.getQuotaState())
            assertEquals(setOf(hexNativeOnly, hexShared), targetRepo.getLiveUnlockedHexes().map { it.id }.toSet())
            assertEquals(targetRepo.computeExpectedUnlockedHexesFromWitnesses(), targetRepo.getLiveUnlockedHexes())
        }
    }

    @Test
    fun hypothesis4RestoreRejectsZipSlipAbsolutePathsBackslashesAndForgedHealthKitPhi() = runTest {
        fun rawZip(vararg entries: Pair<String, String>): ByteArray {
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

        val maliciousPaths = listOf(
            "../evil.json",
            "nested/../../evil.json",
            "/etc/passwd",
            "dir\\evil.json",
            "C:evil.json",
            "unexpected_file.json",
        )

        JvmStorageFactory.createInMemory().use { bundle ->
            val backupService = AtlasBackupService(bundle.repository, codec)

            for (badPath in maliciousPaths) {
                val badZip = rawZip(badPath to "{}")
                assertFailsWith<AtlasBackupSecurityException>(
                    message = "Expected zip-slip rejection for '$badPath'",
                ) {
                    backupService.restoreBackupZip(badZip)
                }
            }

            // Crafted backup attempting to smuggle APPLE_HEALTHKIT PHI into main.sqlite must be rejected!
            val hkRide = Ride(
                id = id(1_765_000_000_000L),
                riderId = id(1_765_000_000_001L),
                startedAtMs = 1_000L,
                endedAtMs = 2_000L,
                distanceMeters = 500.0,
                startH3Res8 = HexId(0x881f1d4a89fffffL),
                unlockedHexIds = setOf(HexId(50_001L)),
                provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
            )
            val forgedZip = rawZip(
                AtlasBackupService.ENTRY_MANIFEST to
                    """{"formatVersion":1,"exportedAtMs":1000,"includesHealthKitData":false,"rideCount":1,"bikeCount":0,"privacyZoneCount":0,"regionPackCount":0}""",
                AtlasBackupService.ENTRY_RIDES to AtlasBackupService.BACKUP_JSON.encodeToString(
                    kotlinx.serialization.builtins.ListSerializer(Ride.serializer()),
                    listOf(hkRide),
                ),
            )
            assertFailsWith<AtlasBackupSecurityException> {
                backupService.restoreBackupZip(forgedZip)
            }
            assertTrue(bundle.repository.getAllRides().isEmpty())

            // Corrupt / empty archive bytes must be rejected cleanly
            assertFailsWith<AtlasBackupSecurityException> {
                backupService.restoreBackupZip(byteArrayOf())
            }
            assertFailsWith<AtlasBackupSecurityException> {
                backupService.restoreBackupZip("not-a-zip-archive".encodeToByteArray())
            }
        }
    }

    @Test
    fun codexRound3RestoreOlderBackupOntoNonEmptyDbReconcilesBikeDistanceWithMergedRides() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val backupService = AtlasBackupService(repo, codec)
            val riderId = id(2_000_000L)
            val bike = Bike(
                id = id(2_000_100L),
                name = "Gravel",
                isPrimary = true,
                cumulativeDistanceMeters = 0.0,
                createdAtMs = 2_000_100L,
            )
            repo.saveBike(bike)

            val ride10km = Ride(
                id = id(2_010_000L),
                riderId = riderId,
                bikeId = bike.id,
                startedAtMs = 2_010_000L,
                endedAtMs = 2_020_000L,
                distanceMeters = 10_000.0,
                startH3Res8 = HexId(0x881f1d4a89fffffL),
                unlockedHexIds = setOf(HexId(60_001L)),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            )
            repo.ingestRideWithDeduplication(ride10km)
            assertEquals(10_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

            // Export older backup (Bike = 10 km, Ride1 = 10 km)
            val olderBackup = backupService.exportBackupZip(exportedAtMs = 2_030_000L)

            // Add newer 5 km Ride -> Bike becomes 15 km
            val ride5km = Ride(
                id = id(2_050_000L),
                riderId = riderId,
                bikeId = bike.id,
                startedAtMs = 2_050_000L,
                endedAtMs = 2_060_000L,
                distanceMeters = 5_000.0,
                startH3Res8 = HexId(0x881f1d4a89fffffL),
                unlockedHexIds = setOf(HexId(60_002L)),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            )
            repo.ingestRideWithDeduplication(ride5km)
            assertEquals(15_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

            // Restore older backup onto non-empty DB -> both rides remain and Bike mileage stays 15 km (never regresses to 10 km)!
            backupService.restoreBackupZip(olderBackup)
            assertEquals(2, repo.getMainRidesOnly().size)
            assertEquals(15_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

            // Re-restoring stays 100% idempotent at 15 km
            backupService.restoreBackupZip(olderBackup)
            assertEquals(15_000.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)
        }
    }

    @Test
    fun codexRound4RestoreDeduplicatesOlderGpxBackupAgainstUpgradedFitRide() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository
            val backupService = AtlasBackupService(repo, codec)
            val riderId = id(3_000_000L)
            val bike = Bike(
                id = id(3_000_100L),
                name = "Road",
                isPrimary = true,
                cumulativeDistanceMeters = 0.0,
                createdAtMs = 3_000_100L,
            )
            repo.saveBike(bike)

            val sharedHexes = (1L..10L).mapTo(LinkedHashSet()) { HexId(65_000L + it) }
            val gpx = Ride(
                id = id(3_010_000L),
                riderId = riderId,
                bikeId = bike.id,
                startedAtMs = 3_010_000L,
                endedAtMs = 3_020_000L,
                distanceMeters = 10_000.0,
                startH3Res8 = HexId(0x881f1d4a89fffffL),
                unlockedHexIds = sharedHexes,
                provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_GPX),
            )
            repo.ingestRideWithDeduplication(gpx)
            val gpxBackup = backupService.exportBackupZip(exportedAtMs = 3_030_000L)

            // Upgrade GPX to matching FIT (10.1 km)
            val fit = Ride(
                id = id(3_010_010L),
                riderId = riderId,
                bikeId = bike.id,
                startedAtMs = 3_010_010L,
                endedAtMs = 3_020_010L,
                distanceMeters = 10_100.0,
                startH3Res8 = HexId(0x881f1d4a89fffffL),
                unlockedHexIds = sharedHexes,
                provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_FIT),
            )
            repo.ingestRideWithDeduplication(fit)
            assertEquals(listOf(fit.id), repo.getMainRidesOnly().map { it.id })
            assertEquals(10_100.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)

            // Restoring older GPX backup MUST NOT duplicate GPX next to FIT or double-count Bike mileage!
            backupService.restoreBackupZip(gpxBackup)
            assertEquals(listOf(fit.id), repo.getMainRidesOnly().map { it.id })
            assertEquals(10_100.0, repo.getBikeById(bike.id)!!.cumulativeDistanceMeters, 1e-6)
        }

        // Cross-DB restore: GPX backup restored onto DB that already holds matching APPLE_HEALTHKIT ride
        // -> records GPX witnesses in main.sqlite + hk_supersedes_main_ride in hk.sqlite -> 1 visible Ride & 10.1 km display!
        JvmStorageFactory.createInMemory().use { hkFirstBundle ->
            val repo = hkFirstBundle.repository
            val backupService = AtlasBackupService(repo, codec)
            val riderId = id(4_000_000L)
            val bike = Bike(
                id = id(4_000_100L),
                name = "Cross-DB Bike",
                isPrimary = true,
                cumulativeDistanceMeters = 0.0,
                createdAtMs = 4_000_100L,
            )
            val sharedHexes = (1L..10L).mapTo(LinkedHashSet()) { HexId(66_000L + it) }
            val gpx = Ride(
                id = id(4_010_000L),
                riderId = riderId,
                bikeId = bike.id,
                startedAtMs = 4_010_000L,
                endedAtMs = 4_020_000L,
                distanceMeters = 10_000.0,
                startH3Res8 = HexId(0x881f1d4a89fffffL),
                unlockedHexIds = sharedHexes,
                provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_GPX),
            )

            // Create GPX backup from a separate clean source DB
            val gpxBackup = JvmStorageFactory.createInMemory().use { src ->
                src.repository.saveBike(bike)
                src.repository.ingestRideWithDeduplication(gpx)
                AtlasBackupService(src.repository, codec).exportBackupZip(exportedAtMs = 4_030_000L)
            }

            // Target DB already has the matching HealthKit ride on the same Bike
            repo.saveBike(bike)
            val hk = Ride(
                id = id(4_010_010L),
                riderId = riderId,
                bikeId = bike.id,
                startedAtMs = 4_010_010L,
                endedAtMs = 4_020_010L,
                distanceMeters = 10_100.0,
                startH3Res8 = HexId(0x881f1d4a89fffffL),
                unlockedHexIds = sharedHexes,
                provenance = RideProvenance(
                    sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                    externalSourceBundleId = "com.apple.health",
                ),
            )
            repo.ingestRideWithDeduplication(hk)

            backupService.restoreBackupZip(gpxBackup)
            assertEquals(listOf(hk.id), repo.getAllRides().map { it.id })
            assertEquals(10_100.0, repo.getBikeDisplayDistanceMeters(bike.id), 1e-6)
            assertTrue(repo.getLiveUnlockedHexes().all { it.hasNativeOrFileWitness && it.isSocialAndBackupEligible })
        }
    }

    @Test
    fun codexRound5BackupChunksLargeRideHistoryAndPreservesLocalRegionPackInstallStatus() = runTest {
        val riderId = id(5_000_000L)
        val pack = RegionPack(
            packId = "de-berlin",
            name = "Berlin",
            packVersion = "2026.12.1",
            graphEpochId = "epoch-2026-12",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("2/000/123"),
            totalRideableHexCount = 30_000L,
            sizeBytes = 64_000_000L,
            isDownloaded = true,
            isHomePack = true,
            downloadedAtMs = 5_000_500L,
        )
        val rides = (0 until 6).map { i ->
            val ts = 5_100_000L + i * 3_600_000L
            Ride(
                id = id(ts),
                riderId = riderId,
                title = "Long Exploration Ride #$i " + "x".repeat(250),
                startedAtMs = ts,
                endedAtMs = ts + 1_800_000L,
                distanceMeters = 12_000.0,
                startH3Res8 = HexId(0x881f1d4a89fffffL),
                unlockedHexIds = setOf(HexId(75_000L + i)),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            )
        }

        val chunkedZip = JvmStorageFactory.createInMemory().use { src ->
            src.repository.saveRegionPack(pack)
            rides.forEach { src.repository.saveRide(it) }
            // Small chunk budget (1500 bytes) forces deterministic multi-chunk export (`rides/chunk_0000.json`, ...).
            val chunkedService = AtlasBackupService(src.repository, codec, maxRideChunkBytes = 1_500)
            chunkedService.exportBackupZip(exportedAtMs = 5_900_000L)
        }

        val entryNames = codec.decode(chunkedZip).keys
        val chunkEntries = entryNames.filter { it.startsWith("rides/chunk_") }
        assertTrue(chunkEntries.size >= 2, "Expected multi-chunk ride export, got $entryNames")

        // Restore onto a device where `de-berlin` IS already downloaded locally -> preserves isDownloaded = true!
        JvmStorageFactory.createInMemory().use { localInstalledTarget ->
            localInstalledTarget.repository.saveRegionPack(pack)
            val restoreService = AtlasBackupService(localInstalledTarget.repository, codec)
            val summary = restoreService.restoreBackupZip(chunkedZip)

            assertEquals(rides.size, summary.restoredRides)
            assertEquals(rides.size, localInstalledTarget.repository.getMainRidesOnly().size)
            val restoredPack = localInstalledTarget.repository.getAllRegionPacks().single()
            assertTrue(restoredPack.isDownloaded, "Locally installed Region Pack must remain downloaded after restore")
            assertEquals(5_000_500L, restoredPack.downloadedAtMs)
        }
    }
}
