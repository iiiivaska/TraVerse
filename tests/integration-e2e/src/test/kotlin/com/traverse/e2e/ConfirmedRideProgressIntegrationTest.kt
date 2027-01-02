package com.traverse.e2e

import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.territory.ProgressAvailability
import com.traverse.presentation.progress.RideProgressReader
import com.traverse.presentation.summary.PostRideSummaryIntent
import com.traverse.storage.JvmStorageFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ConfirmedRideProgressIntegrationTest {
    private val a = HexId.fromHexString("8a283082800ffff")
    private val b = HexId.fromHexString("8a283082801ffff")
    private val c = HexId.fromHexString("8a283082802ffff")
    private val rider = id(1)

    @Test
    fun launchImportSupersessionAndDeletionReadCommittedMainFactsWithoutACollector() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val storage = bundle.repository
            val original = ride(2, 1_000L, SourceProvider.FILE_IMPORT_GPX, setOf(a, b))
            val witness = ride(3, 500_000L, SourceProvider.NATIVE_GPS, setOf(b))
            storage.ingestRideWithDeduplication(original)
            storage.ingestRideWithDeduplication(witness)
            storage.ingestRideWithDeduplication(ride(4, 800_000L, SourceProvider.APPLE_HEALTHKIT, setOf(c)))
            storage.ingestRideWithDeduplication(
                ride(5, 1_100_000L, SourceProvider.NATIVE_GPS, setOf(c)).copy(riderId = id(20)),
            )
            val source = storage.observeMainRideProgress(rider, backgroundScope)
            val reader = RideProgressReader(source::currentSnapshot)
            runCurrent()
            val initial = assertNotNull(reader.forHistory())
            assertEquals(2, initial.confirmedRideCount)
            assertEquals(ProgressAvailability.PARTIAL, initial.availability)
            assertTrue(initial.areas.isEmpty())
            // ADR-0008 §1.2: distinct main commits persist opening deltas (+2 for original {a, b}, proven 0 for witness {b}).
            assertEquals(2, reader.forSummary(PostRideSummaryIntent.LoadRide(original.id))?.confirmedNewHexCount)
            assertEquals(0, reader.forSummary(PostRideSummaryIntent.LoadRide(witness.id))?.confirmedNewHexCount)

            val replacement = ride(6, 1_000L, SourceProvider.FILE_IMPORT_FIT, setOf(a, b))
            assertIs<DeduplicationDecision.MergeDuplicate>(storage.ingestRideWithDeduplication(replacement))
            assertIs<DeduplicationDecision.IdempotentUpdate>(storage.ingestRideWithDeduplication(replacement))
            runCurrent()
            assertEquals(2, reader.forHistory()?.confirmedRideCount)
            assertEquals(ProgressAvailability.UNOBSERVABLE, reader.forSummary(PostRideSummaryIntent.LoadRide(original.id))?.availability)
            assertEquals(ProgressAvailability.PARTIAL, reader.forSummary(PostRideSummaryIntent.LoadRide(replacement.id))?.availability)
            assertNull(reader.forSummary(PostRideSummaryIntent.LoadRide(replacement.id))?.confirmedNewHexCount)
            assertEquals(initial.achievements, reader.forHistory()?.achievements)

            assertTrue(storage.deleteRide(replacement.id))
            runCurrent()
            assertEquals(1, reader.forHistory()?.confirmedRideCount)
            // ADR-0008 §1.3: deleting an earlier ride never recalculates surviving receipts (witness stays proven 0, never steals b as +1).
            assertEquals(0, reader.forHistory()?.confirmedNewHexCount(witness.id))
            assertNull(reader.confirmedNewHexCountForExport(witness.id, reader.currentRevision()))
            assertTrue(b in storage.getShareSafeUnlockedHexes().map { it.id })
            assertTrue(a !in storage.getShareSafeUnlockedHexes().map { it.id })
            assertNull(initial.forPublication(reader.currentRevision()))
        }
    }

    @Test
    fun rollbackAndCancelledWorkGiveNoCreditWhileCommittedHistorySurvivesCancellation() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val storage = bundle.repository
            val source = storage.observeMainRideProgress(rider, backgroundScope)
            val reader = RideProgressReader(source::currentSnapshot)
            val attempt = ride(2, 1_000L, SourceProvider.NATIVE_GPS, setOf(a))
            runCurrent()
            val cancelledBeforeCommit = launch { storage.saveRide(attempt) }
            cancelledBeforeCommit.cancel()
            runCurrent()
            assertEquals(0, reader.forHistory()?.confirmedRideCount)

            bundle.mainDb.transaction {
                runBlocking { storage.saveRide(attempt) }
                rollback()
            }
            runCurrent()
            assertEquals(0, reader.forHistory()?.confirmedRideCount)
            assertEquals(0L, reader.currentRevision()?.historyVersion)
            assertNull(reader.forHistory()?.confirmedNewHexCount(attempt.id))

            launch {
                storage.ingestRideWithDeduplication(attempt)
                cancel()
            }
            runCurrent()
            assertEquals(1, reader.forHistory()?.confirmedRideCount)
            // ADR-0008 §1.2: once committed, both the ride and its opening delta receipt survive post-commit cancellation.
            assertEquals(1, reader.forHistory()?.confirmedNewHexCount(attempt.id))
            assertEquals(1, reader.confirmedNewHexCountForExport(attempt.id, reader.currentRevision()))
        }
    }

    @Test
    fun policyCommitInvalidatesThePreviousSnapshotAndExplicitReloadRevisesTheObservation() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val storage = bundle.repository
            val source = storage.observeMainRideProgress(rider, backgroundScope)
            val reader = RideProgressReader(source::currentSnapshot)
            storage.saveRide(ride(2, 1_000L, SourceProvider.NATIVE_GPS, setOf(a)))
            runCurrent()
            val valid = assertNotNull(reader.forHistory())
            assertEquals(1, valid.confirmedRideCount)

            source.requestRefresh()
            assertNull(valid.forPublication(reader.currentRevision()))
            runCurrent()
            assertEquals(1, reader.forHistory()?.confirmedRideCount)
            val zone = PrivacyZone(
                id = id(9), name = "Synthetic", kind = PrivacyZoneKind.HOME,
                centerLatDeg = 0.0, centerLonDeg = 0.0, radiusMeters = 500.0,
                jitterLatDeg = 0.0, jitterLonDeg = 0.0, createdAtMs = 0,
            )
            storage.savePrivacyZone(zone)
            assertNull(valid.forPublication(reader.currentRevision()))
            runCurrent()
            val blocked = assertNotNull(reader.forHistory())
            assertEquals(ProgressAvailability.UNOBSERVABLE, blocked.availability)
            assertNull(blocked.confirmedRideCount)
            assertTrue(blocked.achievements.isEmpty())

            assertTrue(storage.deletePrivacyZone(zone.id))
            runCurrent()
            assertEquals(valid.achievements, reader.forHistory()?.achievements)
            assertNull(valid.forPublication(reader.currentRevision()))
        }
    }

    @Test
    fun queuedWritersSharingAHexKeepBothConfirmedRidesWithoutInventingAttribution() = runTest {
        JvmStorageFactory.createInMemory().use { bundle ->
            val storage = bundle.repository
            val source = storage.observeMainRideProgress(rider, backgroundScope)
            val reader = RideProgressReader(source::currentSnapshot)
            val first = ride(2, 1_000L, SourceProvider.NATIVE_GPS, setOf(a, b))
            val second = ride(3, 500_000L, SourceProvider.FILE_IMPORT_FIT, setOf(b, c))
            launch { storage.ingestRideWithDeduplication(first) }
            launch { storage.ingestRideWithDeduplication(second) }
            runCurrent()
            val history = assertNotNull(reader.forHistory())
            assertEquals(2, history.confirmedRideCount)
            // ADR-0008 §1.2: serialized mainDb writer commits partition shared hex b strictly once (first=+2 {a,b}, second=+1 {c}).
            assertEquals(2, history.confirmedNewHexCount(first.id))
            assertEquals(1, history.confirmedNewHexCount(second.id))
            assertNull(reader.confirmedNewHexCountForExport(first.id, reader.currentRevision()))
            assertEquals(1, reader.confirmedNewHexCountForExport(second.id, reader.currentRevision()))
            assertEquals(setOf(a, b, c), storage.getShareSafeUnlockedHexes().map { it.id }.toSet())
        }
    }

    private fun ride(index: Int, start: Long, provider: SourceProvider, cells: Set<HexId>): Ride = Ride(
        id = id(index), riderId = rider, startedAtMs = start, endedAtMs = start + 30_000L,
        distanceMeters = 1_000.0, startH3Res8 = HexId.fromHexString("8828308281fffff"),
        unlockedHexIds = cells, provenance = RideProvenance(provider),
    )

    private fun id(index: Int): UuidV7 =
        UuidV7("00000000-0000-7000-8000-${index.toString().padStart(12, '0')}")
}
