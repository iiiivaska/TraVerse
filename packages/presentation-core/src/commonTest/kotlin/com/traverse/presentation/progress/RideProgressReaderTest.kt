package com.traverse.presentation.progress

import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.territory.AreaCoverage
import com.traverse.domain.territory.ConfirmedProgressRevision
import com.traverse.domain.territory.ConfirmedProgressSnapshot
import com.traverse.domain.territory.ConfirmedRide
import com.traverse.domain.territory.ConfirmedRideOpeningDelta
import com.traverse.domain.territory.InstalledProgressArea
import com.traverse.domain.territory.ProgressAvailability
import com.traverse.presentation.ride.ActiveRideHudEffect
import com.traverse.presentation.summary.PostRideSummaryIntent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RideProgressReaderTest {
    private val a = HexId.fromHexString("8a283082800ffff")
    private val b = HexId.fromHexString("8a283082801ffff")
    private val c = HexId.fromHexString("8a283082802ffff")
    private val ride = Ride(
        id = UuidV7("00000000-0000-7000-8000-000000000001"),
        riderId = UuidV7("00000000-0000-7000-8000-000000000002"),
        startedAtMs = 0,
        endedAtMs = 86_400_000,
        distanceMeters = 1_000.0,
        startH3Res8 = HexId.fromHexString("8828308281fffff"),
        unlockedHexIds = setOf(a, b, c),
        provenance = RideProvenance(SourceProvider.NATIVE_GPS),
    )
    private val confirmation = ConfirmedRide(ride.id, ride.endedAtMs)
    private val before = ConfirmedProgressRevision(1, 1, 1, 1, 1, 10)
    private val after = before.copy(historyVersion = 2, discoveriesVersion = 2)
    private val district = InstalledProgressArea(
        "district-a", 1, 10, AreaCoverage.COMPLETE, listOf(setOf(a, b), setOf(b, c)),
    )
    private val receipt = assertNotNull(ConfirmedRideOpeningDelta.afterDistinctCommit(
        ride.id, before, setOf(a), after, setOf(a, b),
    ))

    @Test
    fun finishAndLoadShareActualCommittedDeltaAndReplaysKeepOneSetOfAchievements() {
        var current = snapshot(before, rides = emptyList(), deltas = emptyList())
        val reader = RideProgressReader { current }
        val load = PostRideSummaryIntent.LoadRide(ride.id)
        val finish = ActiveRideHudEffect.RideFinalized(ride)

        assertNull(assertNotNull(reader.forSummary(load)).confirmedNewHexCount)
        assertEquals(ProgressAvailability.UNOBSERVABLE, reader.forSummary(load)?.availability)
        assertEquals(0, reader.forHistory()?.confirmedRideCount)

        current = snapshot(after, rides = listOf(confirmation, confirmation), deltas = listOf(receipt, receipt))
        val summary = assertNotNull(reader.afterFinalization(finish))
        assertEquals(1, summary.confirmedNewHexCount)
        assertEquals(1, summary.repeatLevel)
        assertEquals(1, reader.afterFinalization(finish)?.confirmedNewHexCount)
        assertEquals(1, reader.forSummary(load)?.confirmedNewHexCount)
        val history = assertNotNull(reader.forHistory())
        assertEquals(ProgressAvailability.READY, history.availability)
        assertEquals(after, history.revision)
        assertEquals(1, history.confirmedNewHexCount(ride.id))
        assertEquals(1, history.confirmedRideCount)
        assertEquals(summary.progress.achievements, history.achievements)
        assertEquals(2, history.achievements.size)
        assertEquals(2, history.areas.single().discoveredCount)
        assertEquals(3, history.areas.single().validDenominator)
    }

    @Test
    fun importUsesDistinctPersistedDecisionAndDeletionRebuildDropsTheRide() {
        val imported = ride.copy(provenance = RideProvenance(SourceProvider.FILE_IMPORT_GPX))
        val distinct = DeduplicationDecision.KeepAsDistinct(imported)
        val repeated = DeduplicationDecision.IdempotentUpdate(imported, imported)
        val merged = DeduplicationDecision.MergeDuplicate(imported, ride, 1.0, false)
        var current = snapshot(after)
        val reader = RideProgressReader { current }
        assertEquals(1, reader.afterImport(distinct)?.confirmedNewHexCount)
        assertNull(reader.afterImport(repeated))
        assertNull(reader.afterImport(merged))

        val deleted = after.copy(historyVersion = 3, discoveriesVersion = 3)
        val prior = assertNotNull(reader.forHistory())
        current = snapshot(deleted, rides = emptyList(), discoveries = setOf(a))
        val rebuilt = assertNotNull(reader.forHistory())
        assertEquals(0, rebuilt.confirmedRideCount)
        assertEquals(emptySet(), rebuilt.achievements)
        assertNull(rebuilt.confirmedNewHexCount(ride.id))
        assertNull(rebuilt.repeatLevelForRide(ride.id))
        assertEquals(1, rebuilt.areas.single().discoveredCount)
        assertNull(prior.forPublication(reader.currentRevision()))
    }

    @Test
    fun missingCoverageOrReceiptIsPartialAndUnknownPolicyWithholdsTheProjection() {
        val missing = InstalledProgressArea("park-a", null, 10, AreaCoverage.MISSING, emptyList())
        val partial = assertNotNull(RideProgressReader {
            snapshot(after, areas = listOf(missing), deltas = emptyList())
        }.forSummary(PostRideSummaryIntent.LoadRide(ride.id)))
        assertEquals(ProgressAvailability.PARTIAL, partial.availability)
        assertEquals(ProgressAvailability.PARTIAL, partial.progress.availability)
        assertNull(partial.confirmedNewHexCount)
        assertNull(partial.progress.areas.single().validDenominator)

        val zeroReceipt = assertNotNull(ConfirmedRideOpeningDelta.afterDistinctCommit(
            ride.id, before, setOf(a, b), after, setOf(a, b),
        ))
        val observedZero = RideProgressReader { snapshot(after, deltas = listOf(zeroReceipt)) }
            .forSummary(PostRideSummaryIntent.LoadRide(ride.id))
        assertEquals(0, observedZero?.confirmedNewHexCount)
        assertEquals(ProgressAvailability.READY, observedZero?.availability)

        val blocked = assertNotNull(RideProgressReader {
            snapshot(after.copy(policyVersion = null))
        }.forHistory())
        assertEquals(ProgressAvailability.UNOBSERVABLE, blocked.availability)
        assertEquals(emptyList(), blocked.areas)
        assertEquals(emptySet(), blocked.achievements)
        assertNull(blocked.confirmedNewHexCount(ride.id))
        assertNull(ConfirmedRideOpeningDelta.afterDistinctCommit(
            ride.id, before, setOf(a), after.copy(policyVersion = 2), setOf(a, b),
        ))
        assertNull(ConfirmedRideOpeningDelta.afterDistinctCommit(ride.id, before, setOf(a), before, setOf(a, b)))
    }

    @Test
    fun staleSnapshotIsDiscardedAndSnapshotDoesNotReadMutatedInputs() {
        val discoveries = mutableSetOf(a, b)
        val rides = mutableListOf(confirmation)
        val fragments = mutableSetOf(a, b, c)
        val area = InstalledProgressArea("district-b", 1, 10, AreaCoverage.COMPLETE, listOf(fragments))
        val original = snapshot(after, discoveries = discoveries, rides = rides, areas = listOf(area))
        discoveries.clear()
        rides.clear()
        fragments.clear()
        val originalProjection = original.project()
        assertEquals(1, originalProjection.confirmedNewHexCount(ride.id))
        assertEquals(3, originalProjection.areas.single().validDenominator)

        val swapped = snapshot(after.copy(installedCoverageVersion = 2))
        val source = listOf(original, swapped).iterator()
        assertNull(RideProgressReader { source.next() }.forHistory())
    }

    @Test
    fun receiptFromLaterCommitOrWithMissingWitnessCannotBecomeAConfirmedZero() {
        var current = snapshot(before)
        val reader = RideProgressReader { current }
        val load = PostRideSummaryIntent.LoadRide(ride.id)

        assertNull(ConfirmedRideOpeningDelta.afterDistinctCommit(ride.id, after, setOf(a, b), before, setOf(a)))
        assertNull(reader.forSummary(load)?.confirmedNewHexCount)
        current = snapshot(after)
        assertEquals(1, reader.forSummary(load)?.confirmedNewHexCount)

        val updated = after.copy(historyVersion = 3, discoveriesVersion = 3)
        current = snapshot(updated, discoveries = setOf(a))
        val partial = assertNotNull(reader.forSummary(load))
        assertNull(partial.confirmedNewHexCount)
        assertEquals(ProgressAvailability.PARTIAL, partial.availability)
        assertEquals(1, partial.repeatLevel)
    }

    @Test
    fun postcardAcceptsOnlyAReceiptForTheRideAndCurrentCommitAndPolicy() {
        var current = snapshot(after, deltas = emptyList())
        val reader = RideProgressReader { current }
        assertNull(reader.confirmedNewHexCountForExport(ride.id, after))

        val zeroReceipt = assertNotNull(ConfirmedRideOpeningDelta.afterDistinctCommit(
            ride.id, before, setOf(a, b), after, setOf(a, b),
        ))
        current = snapshot(after, deltas = listOf(zeroReceipt))
        assertEquals(0, reader.confirmedNewHexCountForExport(ride.id, after))
        assertNull(reader.confirmedNewHexCountForExport(ride.riderId, after))
        assertNull(reader.confirmedNewHexCountForExport(ride.id, before))

        val laterCommit = after.copy(historyVersion = 3)
        current = snapshot(laterCommit, deltas = listOf(zeroReceipt))
        assertEquals(0, reader.forRide(ride.id)?.confirmedNewHexCount)
        assertNull(reader.confirmedNewHexCountForExport(ride.id, laterCommit))
        val revoked = after.copy(policyVersion = null)
        current = snapshot(revoked, deltas = listOf(zeroReceipt))
        assertNull(reader.confirmedNewHexCountForExport(ride.id, revoked))
    }

    @Test
    fun staleRevisionAndPolicyVersionMismatchRejectExportAndDistinguishZeroFromNull() {
        val zeroReceipt = assertNotNull(
            ConfirmedRideOpeningDelta.afterDistinctCommit(
                ride.id, before, setOf(a, b), after, setOf(a, b),
            ),
        )
        var current = snapshot(after, deltas = listOf(zeroReceipt))
        val reader = RideProgressReader { current }

        // Proven 0 is distinct from absent receipt (null).
        assertEquals(0, reader.forRide(ride.id)?.confirmedNewHexCount)
        assertEquals(0, reader.confirmedNewHexCountForExport(ride.id, after))

        // Stale expected revision (observationVersion or historyVersion drift) rejects export.
        assertNull(reader.confirmedNewHexCountForExport(ride.id, after.copy(observationVersion = 99)))
        assertNull(reader.confirmedNewHexCountForExport(ride.id, after.copy(historyVersion = 99)))

        // Policy bump invalidates receipts from prior policyVersion (null, never fabricated 0).
        val newPolicy = after.copy(policyVersion = 2)
        current = snapshot(newPolicy, deltas = listOf(zeroReceipt))
        assertNull(reader.forRide(ride.id)?.confirmedNewHexCount)
        assertEquals(ProgressAvailability.PARTIAL, reader.forRide(ride.id)?.availability)
        assertNull(reader.confirmedNewHexCountForExport(ride.id, newPolicy))
    }

    private fun snapshot(
        revision: ConfirmedProgressRevision,
        rides: List<ConfirmedRide> = listOf(confirmation),
        discoveries: Set<HexId> = setOf(a, b),
        areas: List<InstalledProgressArea> = listOf(district),
        deltas: List<ConfirmedRideOpeningDelta> = listOf(receipt),
    ): ConfirmedProgressSnapshot = ConfirmedProgressSnapshot(revision, discoveries, areas, rides, deltas)
}
