package com.traverse.adapters.healthkit

import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.Bike
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.StoragePort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HealthKitAdapterTest {
    private val clock = Clock { 1_730_000_000_000L }
    private val uuidGen = UuidV7Generator(clock)
    private val redactor = TraVerseRedactor()
    private val riderId = UuidV7.generate(1_730_000_000_000L)

    @Test
    fun stampsAppleHealthKitProvenanceSkipsSelfWritesAndDeduplicates() = runTest {
        val storage = InMemoryTestStoragePort()
        val hexA = HexId(0x8a1f1d48a25ffffL)
        val hexB = HexId(0x8a1f1d48a26ffffL)
        val workouts = listOf(
            HealthKitWorkoutRecord(
                externalWorkoutId = "hk-self-1",
                sourceBundleId = "com.traverse.app",
                startedAtMs = 1_000L,
                endedAtMs = 61_000L,
                distanceMeters = 1_500.0,
                startH3Res8 = HexId(0x881f1d48a3fffffL),
                unlockedHexIds = setOf(hexA),
                points = listOf(TrackPoint(52.5145, 13.3501, 1_000L)),
            ),
            HealthKitWorkoutRecord(
                externalWorkoutId = "hk-watch-1",
                sourceBundleId = "com.apple.health",
                startedAtMs = 100_000L,
                endedAtMs = 700_000L,
                distanceMeters = 5_000.0,
                startH3Res8 = HexId(0x881f1d48a3fffffL),
                unlockedHexIds = setOf(hexA, hexB),
                points = listOf(TrackPoint(52.5145, 13.3501, 100_000L), TrackPoint(52.5200, 13.3600, 700_000L)),
            ),
            HealthKitWorkoutRecord(
                externalWorkoutId = "hk-watch-dup",
                sourceBundleId = "com.apple.health",
                startedAtMs = 105_000L,
                endedAtMs = 705_000L,
                distanceMeters = 5_010.0,
                startH3Res8 = HexId(0x881f1d48a3fffffL),
                unlockedHexIds = setOf(hexA, hexB),
                points = listOf(TrackPoint(52.5145, 13.3501, 105_000L)),
            ),
        )

        val adapter = HealthKitAdapter(
            client = FakeHealthKitClient(HealthKitFetchResult.Success(workouts)),
            storagePort = storage,
            clock = clock,
            uuidGenerator = uuidGen,
            redactor = redactor,
        )

        val outcome = adapter.importCyclingWorkouts(riderId = riderId)
        assertIs<HealthKitImportOutcome.Completed>(outcome)
        assertEquals(1, outcome.importedCount)
        assertEquals(1, outcome.skippedSelfWriteCount)
        assertEquals(1, outcome.mergedDuplicateCount)
        assertEquals(1, storage.hkRides.size)
        assertEquals(0, storage.mainRides.size)

        val saved = storage.hkRides.single()
        assertEquals(SourceProvider.APPLE_HEALTHKIT, saved.provenance.sourceProvider)
        assertFalse(saved.provenance.socialVisibilityEligible)
    }

    @Test
    fun scrubsAllHealthKitPhiFromErrorsAndHandlesLockedDeviceSafely() = runTest {
        val storage = InMemoryTestStoragePort()
        val diagnostics = ArrayList<String>()
        val failingAdapter = HealthKitAdapter(
            client = object : HealthKitSourceClient {
                override suspend fun fetchCyclingWorkouts(sinceEpochMs: Long?): HealthKitFetchResult {
                    throw SecurityException("HKWorkout denied: heartRate=172 bpm on /Users/alice/TraVerseHealthKit/hk.sqlite")
                }
            },
            storagePort = storage,
            clock = clock,
            uuidGenerator = uuidGen,
            redactor = redactor,
            onDiagnostic = { diagnostics.add(it) },
        )

        val failure = failingAdapter.importCyclingWorkouts(riderId = riderId)
        assertIs<HealthKitImportOutcome.Failed>(failure)
        assertFalse(failure.errorCode.contains("heartRate", ignoreCase = true))
        assertFalse(failure.errorCode.contains("HKWorkout", ignoreCase = true))
        assertFalse(failure.errorCode.contains("hk.sqlite", ignoreCase = true))
        assertTrue(diagnostics.isNotEmpty())
        for (log in diagnostics) {
            assertFalse(log.contains("heartRate", ignoreCase = true), "PHI leaked: $log")
            assertFalse(log.contains("172", ignoreCase = true), "BPM leaked: $log")
            assertFalse(log.contains("HKWorkout", ignoreCase = true), "HK class leaked: $log")
            assertFalse(log.contains("hk.sqlite", ignoreCase = true), "hk.sqlite leaked: $log")
            assertFalse(log.contains("/Users/alice"), "User path leaked: $log")
        }

        val lockedAdapter = HealthKitAdapter(
            client = FakeHealthKitClient(HealthKitFetchResult.DatabaseInaccessible),
            storagePort = storage,
            clock = clock,
            uuidGenerator = uuidGen,
            redactor = redactor,
        )
        assertIs<HealthKitImportOutcome.DeferredDeviceLocked>(lockedAdapter.importCyclingWorkouts(riderId = riderId))

        val phiFailureAdapter = HealthKitAdapter(
            client = FakeHealthKitClient(HealthKitFetchResult.Failure("HKWorkout_heartRate_172bpm")),
            storagePort = storage,
            clock = clock,
            uuidGenerator = uuidGen,
            redactor = redactor,
        )
        val phiFailure = phiFailureAdapter.importCyclingWorkouts(riderId = riderId)
        assertIs<HealthKitImportOutcome.Failed>(phiFailure)
        assertFalse(phiFailure.errorCode.contains("HKWorkout", ignoreCase = true))
        assertFalse(phiFailure.errorCode.contains("heartRate", ignoreCase = true))

        lockedAdapter.purgeLocalHealthKitData()
        assertTrue(storage.purgedHealthKit)
    }

    @Test
    fun reusesRideIdOnRepeatedHealthKitImportEvenWithEmptyHexes() = runTest {
        val storage = InMemoryTestStoragePort()
        val emptyHexWorkout = HealthKitWorkoutRecord(
            externalWorkoutId = "hk-indoor-or-empty-hex-1",
            sourceBundleId = "com.apple.health",
            startedAtMs = 500_000L,
            endedAtMs = 900_000L,
            distanceMeters = 2_000.0,
            startH3Res8 = HexId(0x881f1d48a3fffffL),
            unlockedHexIds = emptySet(),
            points = emptyList(),
        )
        val adapter = HealthKitAdapter(
            client = FakeHealthKitClient(HealthKitFetchResult.Success(listOf(emptyHexWorkout))),
            storagePort = storage,
            clock = clock,
            uuidGenerator = uuidGen,
            redactor = redactor,
        )

        val first = adapter.importCyclingWorkouts(riderId = riderId)
        assertIs<HealthKitImportOutcome.Completed>(first)
        assertEquals(1, first.importedCount)
        assertEquals(1, storage.hkRides.size)
        val initialRideId = storage.hkRides.single().id

        val second = adapter.importCyclingWorkouts(riderId = riderId)
        assertIs<HealthKitImportOutcome.Completed>(second)
        assertEquals(0, second.importedCount)
        assertEquals(1, second.mergedDuplicateCount)
        assertEquals(1, storage.hkRides.size)
        assertEquals(initialRideId, storage.hkRides.single().id)
    }

    @Test
    fun serializesConcurrentHealthKitImportsWithoutDuplicatingEmptyHexWorkout() = runTest {
        val storage = InMemoryTestStoragePort(delayOnHealthKitReadMs = 25L)
        val workout = HealthKitWorkoutRecord(
            externalWorkoutId = "hk-concurrent-empty-hex-1",
            sourceBundleId = "com.apple.health",
            startedAtMs = 500_000L,
            endedAtMs = 900_000L,
            distanceMeters = 2_000.0,
            startH3Res8 = HexId(0x881f1d48a3fffffL),
            unlockedHexIds = emptySet(),
            points = emptyList(),
        )
        val adapter = HealthKitAdapter(
            client = FakeHealthKitClient(HealthKitFetchResult.Success(listOf(workout))),
            storagePort = storage,
            clock = clock,
            uuidGenerator = uuidGen,
            redactor = redactor,
        )

        val outcomes = listOf(
            async { adapter.importCyclingWorkouts(riderId = riderId) },
            async { adapter.importCyclingWorkouts(riderId = riderId) },
        ).awaitAll()

        assertTrue(outcomes.all { it is HealthKitImportOutcome.Completed })
        assertEquals(1, storage.hkRides.size)
        val totalImported = outcomes.sumOf { (it as HealthKitImportOutcome.Completed).importedCount }
        val totalMerged = outcomes.sumOf { (it as HealthKitImportOutcome.Completed).mergedDuplicateCount }
        assertEquals(1, totalImported)
        assertEquals(1, totalMerged)
    }

    @Test
    fun preservesAssignedBikeTitleAndQuestOnRepeatedHealthKitImport() = runTest {
        val storage = InMemoryTestStoragePort()
        val bikeId = UuidV7.generate(1_730_000_000_100L)
        val questId = UuidV7.generate(1_730_000_000_200L)
        val workout = HealthKitWorkoutRecord(
            externalWorkoutId = "hk-bike-preserve-1",
            sourceBundleId = "com.apple.health",
            startedAtMs = 500_000L,
            endedAtMs = 900_000L,
            distanceMeters = 12_000.0,
            startH3Res8 = HexId(0x881f1d48a3fffffL),
            unlockedHexIds = setOf(HexId(0x8a1f1d48a25ffffL)),
            points = listOf(TrackPoint(52.5145, 13.3501, 500_000L)),
        )
        val adapter = HealthKitAdapter(
            client = FakeHealthKitClient(HealthKitFetchResult.Success(listOf(workout))),
            storagePort = storage,
            clock = clock,
            uuidGenerator = uuidGen,
            redactor = redactor,
        )

        assertIs<HealthKitImportOutcome.Completed>(adapter.importCyclingWorkouts(riderId = riderId))
        val imported = storage.hkRides.single()
        storage.saveRide(imported.copy(bikeId = bikeId, questId = questId, title = "Morning Gravel"))

        val second = adapter.importCyclingWorkouts(riderId = riderId)
        assertIs<HealthKitImportOutcome.Completed>(second)
        assertEquals(0, second.importedCount)
        assertEquals(1, second.mergedDuplicateCount)
        val updated = storage.hkRides.single()
        assertEquals(imported.id, updated.id)
        assertEquals(bikeId, updated.bikeId)
        assertEquals(questId, updated.questId)
        assertEquals("Morning Gravel", updated.title)
    }

    @Test
    fun discardsInFlightHealthKitFetchWhenPurgeRunsBeforeFetchCompletes() = runTest {
        val storage = InMemoryTestStoragePort()
        val fetchStarted = CompletableDeferred<Unit>()
        val releaseFetch = CompletableDeferred<Unit>()
        val workout = HealthKitWorkoutRecord(
            externalWorkoutId = "hk-inflight-purge-1",
            sourceBundleId = "com.apple.health",
            startedAtMs = 500_000L,
            endedAtMs = 900_000L,
            distanceMeters = 8_000.0,
            startH3Res8 = HexId(0x881f1d48a3fffffL),
            unlockedHexIds = setOf(HexId(0x8a1f1d48a25ffffL)),
        )
        val adapter = HealthKitAdapter(
            client = object : HealthKitSourceClient {
                override suspend fun fetchCyclingWorkouts(sinceEpochMs: Long?): HealthKitFetchResult {
                    fetchStarted.complete(Unit)
                    releaseFetch.await()
                    return HealthKitFetchResult.Success(listOf(workout))
                }
            },
            storagePort = storage,
            clock = clock,
            uuidGenerator = uuidGen,
            redactor = redactor,
        )

        val inFlight = async { adapter.importCyclingWorkouts(riderId = riderId) }
        fetchStarted.await()
        adapter.purgeLocalHealthKitData()
        releaseFetch.complete(Unit)

        val outcome = inFlight.await()
        assertIs<HealthKitImportOutcome.Completed>(outcome)
        assertEquals(0, outcome.importedCount)
        assertTrue(storage.purgedHealthKit)
        assertTrue(storage.hkRides.isEmpty())
    }

    private class FakeHealthKitClient(private val result: HealthKitFetchResult) : HealthKitSourceClient {
        override suspend fun fetchCyclingWorkouts(sinceEpochMs: Long?): HealthKitFetchResult = result
    }

    private class InMemoryTestStoragePort(
        private val delayOnHealthKitReadMs: Long = 0L,
    ) : StoragePort {
        val mainRides = ArrayList<Ride>()
        val hkRides = ArrayList<Ride>()
        var purgedHealthKit = false

        override suspend fun saveRide(ride: Ride) {
            val target = if (ride.provenance.sourceProvider.isHealthKit) hkRides else mainRides
            val idx = target.indexOfFirst { it.id == ride.id }
            if (idx >= 0) target[idx] = ride else target.add(ride)
        }

        override suspend fun ingestRideWithDeduplication(
            incoming: Ride,
            deduplicator: MultiSourceDeduplicator,
        ): DeduplicationDecision {
            val decision = deduplicator.evaluate(incoming, mainRides + hkRides)
            if (decision is DeduplicationDecision.KeepAsDistinct ||
                decision is DeduplicationDecision.IdempotentUpdate
            ) {
                saveRide(incoming)
            }
            return decision
        }

        override suspend fun getRideById(rideId: UuidV7): Ride? = (mainRides + hkRides).firstOrNull { it.id == rideId }
        override suspend fun getAllRides(): List<Ride> = mainRides + hkRides
        override suspend fun getMainRidesOnly(): List<Ride> = mainRides.toList()
        override suspend fun getHealthKitRidesOnly(): List<Ride> {
            if (delayOnHealthKitReadMs > 0L) delay(delayOnHealthKitReadMs)
            return hkRides.toList()
        }
        override suspend fun deleteRide(rideId: UuidV7): Boolean = false
        override suspend fun saveBike(bike: Bike) {}
        override suspend fun getBikeById(bikeId: UuidV7): Bike? = null
        override suspend fun getAllBikes(): List<Bike> = emptyList()
        override suspend fun deleteBike(bikeId: UuidV7): Boolean = false
        override suspend fun savePrivacyZone(zone: PrivacyZone) {}
        override suspend fun getAllPrivacyZones(): List<PrivacyZone> = emptyList()
        override suspend fun deletePrivacyZone(zoneId: UuidV7): Boolean = false
        override suspend fun saveRegionPack(pack: RegionPack) {}
        override suspend fun getAllRegionPacks(): List<RegionPack> = emptyList()
        override suspend fun saveEntitlementState(state: PersistedEntitlementState) {}
        override suspend fun getEntitlementState(): PersistedEntitlementState = PersistedEntitlementState()
        override suspend fun saveQuotaState(state: QuotaState) {}
        override suspend fun getQuotaState(): QuotaState = QuotaState()
        override suspend fun getLiveUnlockedHexes(): Set<Hex> = emptySet()
        override suspend fun rebuildUnlockedHexes(): Set<Hex> = emptySet()
        override suspend fun deleteAllHealthKitData() {
            hkRides.clear()
            purgedHealthKit = true
        }
    }
}
