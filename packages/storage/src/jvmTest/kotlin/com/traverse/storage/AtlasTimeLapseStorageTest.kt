package com.traverse.storage

import com.traverse.domain.model.HexId
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.territory.AtlasTimeLapseEngine
import com.traverse.domain.territory.TimeLapseScope
import com.traverse.domain.territory.TimedHexUnlock
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AtlasTimeLapseStorageTest {
    private val rng = Random(20261220)
    private val riderId = UuidV7.generate(1_765_000_000_000L, rng)
    private val startCell = HexId(0x881f1d4a89fffffL)
    private val res7Cell = HexId(0x871f1d4a8ffffffL)

    private fun id(ts: Long, seq: Int? = null): UuidV7 = UuidV7.generate(ts, rng, sequence12Bit = seq)

    private fun ride(
        provider: SourceProvider,
        startMs: Long,
        endMs: Long = startMs + 1_800_000L,
        distanceMeters: Double = 10_000.0,
        hexes: Set<HexId>,
        externalSourceId: String? = if (provider.isHealthKit) "hk-$startMs" else null,
    ): Ride = Ride(
        id = id(startMs),
        riderId = riderId,
        title = "${provider.name}-$startMs",
        startedAtMs = startMs,
        endedAtMs = endMs,
        distanceMeters = distanceMeters,
        startH3Res8 = startCell,
        unlockedHexIds = hexes,
        res7FilterHexIds = setOf(res7Cell),
        provenance = RideProvenance(
            sourceProvider = provider,
            externalSourceId = externalSourceId,
            externalSourceBundleId = if (provider.isHealthKit) "com.apple.workout" else null,
        ),
    )

    @Test
    fun shareSafeUnlockedHexesExcludeHealthKitOnlyAndUseMainTimestampForGraduatedHexes() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository

            val hexHkOnly = HexId(0x8a1f1d48a4b0fffL)
            val hexGraduated = HexId(0x8a1f1d48a4b1fffL)
            val hexMainOnly = HexId(0x8a1f1d48a4b2fffL)

            val tHkEarlier = 1_700_000_000_000L
            val tGpxFirstNonHk = 1_710_000_000_000L
            val tGpsLaterNonHk = 1_720_000_000_000L

            repo.saveRide(
                ride(
                    provider = SourceProvider.APPLE_HEALTHKIT,
                    startMs = tHkEarlier,
                    hexes = setOf(hexHkOnly, hexGraduated),
                ),
            )
            repo.saveRide(
                ride(
                    provider = SourceProvider.FILE_IMPORT_GPX,
                    startMs = tGpxFirstNonHk,
                    hexes = setOf(hexGraduated),
                ),
            )
            repo.saveRide(
                ride(
                    provider = SourceProvider.NATIVE_GPS,
                    startMs = tGpsLaterNonHk,
                    hexes = setOf(hexGraduated, hexMainOnly),
                ),
            )

            // Live cache (personal on-device view) holds all 3 hexes and keeps earliest combined timestamp (HK) for graduated hex
            val liveHexes = repo.getLiveUnlockedHexes().associateBy { it.id }
            assertEquals(setOf(hexHkOnly, hexGraduated, hexMainOnly), liveHexes.keys)
            assertEquals(tHkEarlier, liveHexes.getValue(hexGraduated).firstUnlockedAtMs)

            // Apple 5.1.3 Share-Safe query reads strictly from main.sqlite:
            // - HealthKit-only hex is excluded
            // - Graduated hex uses strictly earliest non-HK timestamp (tGpxFirstNonHk), NEVER tHkEarlier or tGpsLaterNonHk!
            val shareSafeHexes = repo.getShareSafeUnlockedHexes().associateBy { it.id }
            assertEquals(setOf(hexGraduated, hexMainOnly), shareSafeHexes.keys)
            assertFalse(hexHkOnly in shareSafeHexes)
            assertEquals(tGpxFirstNonHk, shareSafeHexes.getValue(hexGraduated).firstUnlockedAtMs)
            assertEquals(tGpsLaterNonHk, shareSafeHexes.getValue(hexMainOnly).firstUnlockedAtMs)
            assertTrue(shareSafeHexes.values.all { it.isSocialAndBackupEligible && !it.isHealthKitOnly })

            // iOS bridge JSON helper returns chronologically sorted TimedHexUnlock strictly from main.sqlite
            val json = repo.shareSafeUnlockedHexTimelineJsonBlocking()
            val decoded = StorageRepository.BRIDGE_JSON.decodeFromString<List<TimedHexUnlock>>(json)
            assertEquals(
                listOf(
                    TimedHexUnlock(hexId = hexGraduated, unlockedAtMs = tGpxFirstNonHk),
                    TimedHexUnlock(hexId = hexMainOnly, unlockedAtMs = tGpsLaterNonHk),
                ),
                decoded,
            )

            // End-to-end AtlasTimeLapseEngine integration with SHARE_SAFE_NON_HEALTHKIT leaks zero HK timestamps/hexes/rides
            val timeline = AtlasTimeLapseEngine.buildTimeline(
                unlockedHexes = repo.getShareSafeUnlockedHexes(),
                rideSummaries = repo.getAllRideSummaries(),
                scope = TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT,
                forExternalShare = true,
            )
            assertEquals(2, timeline.totalHexCount)
            assertEquals(2, timeline.totalRideCount)
            assertEquals(1, timeline.excludedHealthKitRideCount)
            assertEquals(
                listOf(tGpxFirstNonHk, tGpsLaterNonHk),
                timeline.sortedHexes.map { it.unlockedAtMs },
            )
        }
    }

    @Test
    fun graduatedHexRemainsShareSafeWithMainTimestampWhenHealthKitSupersedesGpxDuplicate() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository

            val hexShared = HexId(0x8a1f1d48a4c0fffL)
            val hexHkOnlyExtra = HexId(0x8a1f1d48a4c1fffL)

            val tHkSlightlyEarlier = 1_730_000_000_000L
            val tGpxDuplicate = tHkSlightlyEarlier + 12_000L

            // Ingest HK first, then duplicate GPX (lower priority -> HK stays visual winner, GPX preserved in main.sqlite!)
            repo.ingestRideWithDeduplication(
                ride(
                    provider = SourceProvider.APPLE_HEALTHKIT,
                    startMs = tHkSlightlyEarlier,
                    distanceMeters = 15_000.0,
                    hexes = setOf(hexShared, hexHkOnlyExtra),
                ),
            )
            repo.ingestRideWithDeduplication(
                ride(
                    provider = SourceProvider.FILE_IMPORT_GPX,
                    startMs = tGpxDuplicate,
                    distanceMeters = 15_020.0,
                    hexes = setOf(hexShared),
                ),
            )

            val shareSafe = repo.getShareSafeUnlockedHexes().associateBy { it.id }
            assertEquals(setOf(hexShared), shareSafe.keys)
            assertEquals(tGpxDuplicate, shareSafe.getValue(hexShared).firstUnlockedAtMs)

            // Deleting the non-HK GPX ride removes hexShared from share-safe even though HK still witnesses it
            val mainRideId = repo.getMainRidesOnly().single().id
            assertTrue(repo.deleteRide(mainRideId))
            assertTrue(repo.getShareSafeUnlockedHexes().isEmpty())
            assertEquals("[]", repo.shareSafeUnlockedHexTimelineJsonBlocking())
            // Personal cache still retains both HK hexes
            assertEquals(setOf(hexShared, hexHkOnlyExtra), repo.getLiveUnlockedHexes().map { it.id }.toSet())
        }
    }

    @Test
    fun emptyDatabaseReturnsEmptyShareSafeSetAndEmptyJsonArray() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            assertTrue(bundle.repository.getShareSafeUnlockedHexes().isEmpty())
            assertEquals("[]", bundle.repository.shareSafeUnlockedHexTimelineJsonBlocking())
            assertEquals("[]", bundle.repository.personalUnlockedHexTimelineJson())
        }
    }

    @Test
    fun personalUnlockedHexTimelineIncludesHkWitnessesWhileKeepingMainAndBackupHkFree() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val repo = bundle.repository

            val hexHkOnly = HexId(0x8a1f1d48a4d0fffL)
            val hexGraduated = HexId(0x8a1f1d48a4d1fffL)
            val hexMainOnly = HexId(0x8a1f1d48a4d2fffL)

            val tHk = 1_705_000_000_000L
            val tMain = 1_715_000_000_000L

            repo.saveRide(
                ride(
                    provider = SourceProvider.APPLE_HEALTHKIT,
                    startMs = tHk,
                    hexes = setOf(hexHkOnly, hexGraduated),
                ),
            )
            repo.saveRide(
                ride(
                    provider = SourceProvider.NATIVE_GPS,
                    startMs = tMain,
                    hexes = setOf(hexGraduated, hexMainOnly),
                ),
            )

            val personalJson = repo.personalUnlockedHexTimelineJson()
            val decoded = StorageRepository.BRIDGE_JSON.decodeFromString<List<PersonalTimedHexUnlock>>(personalJson)
            assertEquals(
                listOf(
                    PersonalTimedHexUnlock(hexId = hexHkOnly.raw, unlockedAtMs = tHk, isSocialAndBackupEligible = false),
                    PersonalTimedHexUnlock(hexId = hexGraduated.raw, unlockedAtMs = tHk, isSocialAndBackupEligible = true),
                    PersonalTimedHexUnlock(hexId = hexMainOnly.raw, unlockedAtMs = tMain, isSocialAndBackupEligible = true),
                ),
                decoded,
            )

            // ADR-003 Apple 5.1.3 invariants remain strictly intact:
            assertEquals(1, repo.getMainRidesOnly().size)
            val shareSafeDecoded = StorageRepository.BRIDGE_JSON.decodeFromString<List<TimedHexUnlock>>(
                repo.shareSafeUnlockedHexTimelineJsonBlocking(),
            )
            assertEquals(setOf(hexGraduated, hexMainOnly), shareSafeDecoded.map { it.hexId }.toSet())
            assertEquals(tMain, shareSafeDecoded.first { it.hexId == hexGraduated }.unlockedAtMs)

            val backupEntries = repo.exportAtlasEntries(exportedAtMs = tMain + 60_000L)
            val backupBlob = backupEntries.values.joinToString("\n") { it.decodeToString() }
            assertFalse(backupBlob.contains("APPLE_HEALTHKIT"))
            assertFalse(backupBlob.contains(hexHkOnly.raw.toString()))
        }
    }
}
